package ru.nanospora.speechblocker

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process

class NoiseEngine(private val onError: (String) -> Unit) {
    @Volatile var profile = Profile()
    @Volatile var audible = false
    @Volatile private var alive = true
    private val monitor = Object()
    private val thread = Thread({ runAudio() }, "SpeechBlocker-PCM").apply { start() }
    fun wake() { synchronized(monitor) { monitor.notifyAll() } }
    private fun runAudio() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        var track: AudioTrack? = null
        try {
            val rate = 48000
            val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
            require(min > 0) { "PCM-вывод недоступен" }
            val output = AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT).build())
                .setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(maxOf(min * 2, 8192)).build()
            track = output
            check(output.state == AudioTrack.STATE_INITIALIZED)
            val dsp = NoiseDsp(rate)
            val buffer = FloatArray(1024)
            var silentFrames = 0
            var started = false
            while (alive) {
                if (!audible && silentFrames > rate) {
                    if (started) { output.pause(); output.flush(); started = false }
                    synchronized(monitor) { if (alive && !audible) monitor.wait() }
                    continue
                }
                if (!started) { output.play(); started = true }
                if (audible) silentFrames = 0 else silentFrames += buffer.size
                dsp.render(buffer, profile, audible)
                var offset = 0
                while (offset < buffer.size && alive) {
                    val written = output.write(buffer, offset, buffer.size - offset, AudioTrack.WRITE_BLOCKING)
                    check(written > 0) { "Ошибка аудиоустройства: $written" }
                    offset += written
                }
            }
        } catch (e: Exception) { if (alive) onError(e.message ?: "Ошибка звукового движка") }
        finally { runCatching { track?.stop() }; track?.release() }
    }
    fun close() { alive = false; wake(); thread.join(1500) }
}
