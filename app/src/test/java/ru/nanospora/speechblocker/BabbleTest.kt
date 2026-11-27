package ru.nanospora.speechblocker

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.math.*

class BabbleTest {
    @Test fun articulatedVoiceHasPitchPeriodicityBeyondFilteredNoise() {
        val voice = BabbleVoice(48000, 42, 0)
        val samples = DoubleArray(48000 * 4) { voice.sample() }
        var strongest = 0.0
        // Search voiced 40ms windows, normalized autocorrelation at plausible voice periods.
        for (start in 48000 until samples.size - 1920 step 1920) {
            val energy = (0 until 1920).sumOf { samples[start + it].pow(2) }
            if (energy < .005) continue
            for (lag in 280..470 step 5) {
                var xy = 0.0; var xx = 0.0; var yy = 0.0
                for (i in 0 until 1920 - lag) {
                    val x = samples[start+i]; val y = samples[start+i+lag]
                    xy += x*y; xx += x*x; yy += y*y
                }
                strongest = max(strongest, xy / sqrt(max(1e-20, xx*yy)))
            }
        }
        assertTrue("Expected voiced periodicity, measured $strongest", strongest > .55)
    }
    @Test fun bothModesRenderWithoutClippingAndProduceNonLoopingPreviews() {
        val directory = File("../dist/audio-preview").apply { mkdirs() }
        val results = mutableListOf<FloatArray>()
        for (mode in BabbleMode.entries) {
            val dsp = NoiseDsp(seed = 20261127)
            val profile = Profile(levels = Source.entries.map { if (it == Source.BABBLE) 1f else 0f },
                master = .8f, eq = List(8) { 0f }, babbleMode = mode)
            val block = FloatArray(1024)
            val samples = FloatArray(48000 * 12)
            var offset = 0
            while (offset < samples.size) {
                dsp.render(block, profile, true)
                block.copyInto(samples, offset, 0, min(block.size, samples.size - offset))
                offset += min(block.size, samples.size - offset)
            }
            assertTrue(samples.all { it.isFinite() && abs(it) <= .42f })
            val rms = sqrt(samples.sumOf { it.toDouble().pow(2) } / samples.size)
            assertTrue("Babble RMS=$rms", rms > .002)
            assertFalse(samples.sliceArray(48000..95999).contentEquals(samples.sliceArray(96000..143999)))
            val preview = File(directory, "babble-${mode.name.lowercase()}-robot-1.2.0.wav")
            writeWav(preview, samples)
            val hash = MessageDigest.getInstance("SHA-256").digest(preview.readBytes()).joinToString("") { "%02X".format(it) }
            val previousHash = if (mode == BabbleMode.DENSE) "B1B58620CEDEEF5636BFEDFCA68E65CCD9FC578C54C24C4C84616995D099426F"
                else "4588E91E1FF11F1814A885C3EEDADD7F0C2E571392909C0F66E0B84862C25C67"
            assertEquals("Preserve the exact 1.1.0 robot sound", previousHash, hash)
            results.add(samples)
        }
        assertFalse(results[0].contentEquals(results[1]))
        // Switching timbre while playing must retain the existing peak protection.
        val dsp = NoiseDsp()
        val buffer = FloatArray(1024)
        repeat(200) { index ->
            dsp.render(buffer, Profile(levels = List(Source.entries.size) { 1f }, master = 1f,
                eq = List(8) { 12f }, babbleMode = if (index % 20 < 10) BabbleMode.DENSE else BabbleMode.DISTANT), true)
            assertTrue(buffer.all { it.isFinite() && abs(it) <= .420001f })
        }
    }
    private fun writeWav(file: File, samples: FloatArray) {
        val dataBytes = samples.size * 2
        val b = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()); b.putInt(36 + dataBytes); b.put("WAVEfmt ".toByteArray())
        b.putInt(16); b.putShort(1); b.putShort(1); b.putInt(48000); b.putInt(96000); b.putShort(2); b.putShort(16)
        b.put("data".toByteArray()); b.putInt(dataBytes)
        samples.forEach { b.putShort((it * 32767).roundToInt().toShort()) }
        file.writeBytes(b.array())
    }
}
