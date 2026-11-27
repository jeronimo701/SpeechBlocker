package ru.nanospora.speechblocker

import android.app.*
import android.content.*
import android.media.*
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.*
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.*
import kotlin.math.abs

class PlaybackService : Service() {
    private val model get() = application as BlockerApp
    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var engine: NoiseEngine
    private lateinit var music: ExoPlayer
    private lateinit var session: MediaSession
    private lateinit var audio: AudioManager
    private lateinit var focus: AudioFocusRequest
    private lateinit var wakeLock: PowerManager.WakeLock
    private var hasFocus = false
    private var resumeOnGain = false
    private var duck = 1f
    private var musicUri = ""
    private var shownName = ""
    private var musicGain = 0f
    private var foreground = false
    private var wakeRenewedAt = 0L
    private val endService = Runnable { stopForeground(STOP_FOREGROUND_REMOVE); foreground = false; stopSelf() }
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) { pause(reason = "headphones disconnected") }
    }
    private val tick = object : Runnable {
        override fun run() {
            val state = model.state.value
            if (state.playing && SystemClock.elapsedRealtime() - wakeRenewedAt > 300000) holdWakeLock()
            if (state.playing && state.timerEnd > 0 && SystemClock.elapsedRealtime() >= state.timerEnd) pause(close = true, reason = "timer")
            val target = if (model.state.value.playing && musicUri.isNotEmpty()) state.profile.master * state.profile.musicVolume * .42f * duck else 0f
            musicGain += (target - musicGain) * .18f
            if (abs(musicGain - target) < .0001f) musicGain = target
            music.volume = musicGain.coerceIn(0f, .42f)
            if (musicGain == 0f && target == 0f && music.isPlaying) music.pause()
            handler.postDelayed(this, if (state.playing || musicGain > 0f) 40 else 1000)
        }
    }
    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("playback", "Воспроизведение", NotificationManager.IMPORTANCE_LOW))
        wakeLock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:audio")
        wakeLock.setReferenceCounted(false)
        engine = NoiseEngine { message -> handler.post { model.update { it.copy(error = message) }; pause(reason = "audio output error") } }
        music = ExoPlayer.Builder(this).build().apply {
            setAudioAttributes(androidx.media3.common.AudioAttributes.Builder().setUsage(androidx.media3.common.C.USAGE_MEDIA)
                .setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_MUSIC).build(), false)
            repeatMode = Player.REPEAT_MODE_ONE
            volume = 0f
            addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    model.update { it.copy(error = "Не удалось открыть аудиофайл. Выберите доступный локальный файл.",
                        profile = it.profile.copy(musicUri = "", musicName = "", musicVolume = 0f)) }
                    model.persist()
                }
            })
        }
        session = MediaSession(this, "SpeechBlocker").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { startPlayback() }
                override fun onPause() { pause() }
                override fun onStop() { pause(close = true) }
            })
            setSessionActivity(activityIntent())
            isActive = true
        }
        audio = getSystemService(AudioManager::class.java)
        focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setOnAudioFocusChangeListener({ change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_LOSS -> { hasFocus = false; pause(reason = "audio focus loss") }
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                        resumeOnGain = model.state.value.playing
                        pause(releaseFocus = false, finish = false, reason = "transient audio focus loss")
                    }
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> { duck = .2f; engine.profile = model.renderProfile().let { it.copy(master = it.master * duck) } }
                    AudioManager.AUDIOFOCUS_GAIN -> {
                        hasFocus = true; duck = 1f; engine.profile = model.renderProfile()
                        if (resumeOnGain) { resumeOnGain = false; startPlayback() }
                    }
                }
            }, handler).build()
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), RECEIVER_NOT_EXPORTED)
        else registerReceiver(noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        scope.launch {
            model.state.collect { state ->
                engine.profile = state.headphones.apply(state.profile).let { it.copy(master = it.master * duck) }
                if (musicUri != state.profile.musicUri) {
                    musicUri = state.profile.musicUri
                    music.stop(); music.clearMediaItems(); musicGain = 0f; music.volume = 0f
                    if (musicUri.isNotEmpty()) {
                        music.setMediaItem(MediaItem.fromUri(musicUri)); music.prepare()
                        music.playWhenReady = state.playing && state.profile.musicVolume > 0f
                    }
                }
                if (state.playing && state.profile.musicVolume > 0f && musicUri.isNotEmpty() && !music.playWhenReady) music.play()
                if (foreground && shownName != state.profile.name) publish()
            }
        }
        handler.post(tick)
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!foreground) { startForeground(1, notification()); foreground = true }
        when (intent?.action) {
            PLAY -> startPlayback()
            PAUSE -> pause()
            STOP -> pause(close = true, reason = "notification stop")
            else -> if (!model.state.value.playing) pause(close = true, reason = "service without play command")
        }
        return START_NOT_STICKY
    }
    private fun startPlayback() {
        handler.removeCallbacks(endService)
        resumeOnGain = false
        if (!foreground) { startForeground(1, notification()); foreground = true }
        if (!hasFocus) hasFocus = audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (!hasFocus) {
            model.update { it.copy(error = "Аудиофокус занят другим приложением") }; pause(); return
        }
        holdWakeLock()
        model.update { it.copy(playing = true, error = null, timerEnd = if (it.timerEnd > 0) it.timerEnd else
            if (it.timerMinutes > 0) SystemClock.elapsedRealtime() + it.timerMinutes * 60000L else 0) }
        engine.profile = model.renderProfile().let { it.copy(master = it.master * duck) }
        engine.audible = true; engine.wake()
        if (musicUri.isNotEmpty() && model.state.value.profile.musicVolume > 0f) music.play()
        handler.removeCallbacks(tick); handler.post(tick)
        publish()
    }
    private fun pause(releaseFocus: Boolean = true, finish: Boolean = true, close: Boolean = false, reason: String = "pause command") {
        // Local lifecycle diagnostics only: no file names, profile contents, or external reporting.
        android.util.Log.i("SpeechBlockerPlayback", "Paused: $reason")
        if (releaseFocus) { resumeOnGain = false; audio.abandonAudioFocusRequest(focus); hasFocus = false }
        engine.audible = false; engine.wake()
        model.update { it.copy(playing = false, timerEnd = if (finish) 0 else it.timerEnd) }
        handler.postDelayed({ if (!model.state.value.playing && wakeLock.isHeld) wakeLock.release() }, 1200)
        model.persist(); publish()
        if (close) { handler.removeCallbacks(endService); handler.postDelayed(endService, 1400) }
    }
    private fun activityIntent() = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    private fun holdWakeLock() { wakeLock.acquire(600000); wakeRenewedAt = SystemClock.elapsedRealtime() }
    private fun actionIntent(action: String) = PendingIntent.getService(this, when (action) { PLAY -> 1; PAUSE -> 2; else -> 3 },
        Intent(this, PlaybackService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    private fun notification(): Notification {
        val playing = model.state.value.playing
        return Notification.Builder(this, "playback").setSmallIcon(R.drawable.ic_wave)
            .setContentTitle("Speech Blocker").setContentText(model.state.value.profile.name).setContentIntent(activityIntent())
            .setOnlyAlertOnce(true).setOngoing(playing).setVisibility(Notification.VISIBILITY_PUBLIC).setDeleteIntent(actionIntent(STOP))
            .addAction(Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this, if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play),
                if (playing) "Пауза" else "Запустить", actionIntent(if (playing) PAUSE else PLAY)).build())
            .addAction(Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
                "Завершить", actionIntent(STOP)).build())
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0)).build()
    }
    private fun publish() {
        val playing = model.state.value.playing
        shownName = model.state.value.profile.name
        session.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, shownName)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, "Speech Blocker").build())
        session.setPlaybackState(PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP)
            .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, 0, if (playing) 1f else 0f).build())
        if (foreground) getSystemService(NotificationManager::class.java).notify(1, notification())
    }
    override fun onBind(intent: Intent?) = null
    override fun onTaskRemoved(rootIntent: Intent?) { if (!model.state.value.playing) stopSelf(); super.onTaskRemoved(rootIntent) }
    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null); scope.cancel()
        engine.close(); music.release(); session.release()
        audio.abandonAudioFocusRequest(focus)
        unregisterReceiver(noisy)
        if (wakeLock.isHeld) wakeLock.release()
        model.update { it.copy(playing = false, timerEnd = 0) }
        super.onDestroy()
    }
    companion object {
        const val PLAY = "ru.nanospora.speechblocker.PLAY"
        const val PAUSE = "ru.nanospora.speechblocker.PAUSE"
        const val STOP = "ru.nanospora.speechblocker.STOP"
        fun command(context: Context, play: Boolean) {
            val intent = Intent(context, PlaybackService::class.java).setAction(if (play) PLAY else PAUSE)
            if (play) context.startForegroundService(intent) else context.startService(intent)
        }
    }
}


