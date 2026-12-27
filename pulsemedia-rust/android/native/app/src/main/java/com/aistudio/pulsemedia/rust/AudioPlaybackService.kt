package com.aistudio.pulsemedia.rust

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.view.Surface
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.media.app.NotificationCompat.MediaStyle

/**
 * Android 14+ compliant `mediaPlayback` foreground service backing both background audio
 * playback and native video Surface playback (for real Android Picture-in-Picture).
 * Integrates AudioFocus, MediaSessionCompat, lock-screen metadata/controls, and periodic
 * progress updates back into Rust via `PulseBridge.onPlaybackProgress(...)`.
 */
class AudioPlaybackService : Service() {

    private var player: MediaPlayer? = null
    private var audioManager: AudioManager? = null
    private var focusRequest: AudioFocusRequest? = null
    private var mediaSession: MediaSessionCompat? = null
    private val progressHandler = Handler(Looper.getMainLooper())

    private var currentTitle: String = "PulseMedia"
    private var currentArtist: String = ""
    private var currentSpeed: Float = 1.0f
    private var isVideo: Boolean = false
    private var isPrepared: Boolean = false

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> pausePlayback()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> pausePlayback()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> player?.setVolume(0.3f, 0.3f)
            AudioManager.AUDIOFOCUS_GAIN -> player?.setVolume(1.0f, 1.0f)
        }
    }

    private val progressRunnable = object : Runnable {
        override fun run() {
            val mp = player
            if (mp != null && isPrepared) {
                val pos = runCatching { mp.currentPosition.toLong() }.getOrDefault(0L)
                val dur = runCatching { mp.duration.toLong().coerceAtLeast(0L) }.getOrDefault(0L)
                val playing = runCatching { mp.isPlaying }.getOrDefault(false)
                isCurrentlyPlaying = playing
                PulseBridge.onPlaybackProgress(pos, dur, playing)
                updateSessionState(playing, pos)
            }
            progressHandler.postDelayed(this, 500L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        ensureChannel()
        initMediaSession()
        progressHandler.postDelayed(progressRunnable, 500L)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_LOAD_AND_PLAY -> {
                val pathOrUri = intent.getStringExtra(EXTRA_PATH_OR_URI).orEmpty()
                if (pathOrUri.isEmpty()) return START_NOT_STICKY
                currentTitle = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "PulseMedia" }
                currentArtist = intent.getStringExtra(EXTRA_ARTIST).orEmpty()
                val resumeMs = intent.getLongExtra(EXTRA_RESUME_MS, 0L).coerceAtLeast(0L)
                currentSpeed = intent.getFloatExtra(EXTRA_SPEED, 1.0f).coerceIn(0.5f, 2.0f)
                isVideo = intent.getBooleanExtra(EXTRA_IS_VIDEO, false)
                startForegroundWithNotification(isPlaying = false)
                loadAndPlay(pathOrUri, resumeMs)
            }
            ACTION_CONTROL -> {
                val cmd = intent.getStringExtra(EXTRA_COMMAND).orEmpty()
                val arg = intent.getLongExtra(EXTRA_ARG_LONG, 0L)
                when (cmd) {
                    "pause" -> pausePlayback()
                    "resume" -> resumePlayback()
                    "seek" -> if (isPrepared) runCatching { player?.seekTo(arg.toInt()) }
                    "speed" -> {
                        val sp = (arg / 100.0f).coerceIn(0.5f, 2.0f)
                        currentSpeed = sp
                        applySpeed(sp)
                    }
                    "stop" -> stopPlaybackAndSelf()
                }
            }
            ACTION_TRANSPORT_TOGGLE -> {
                PulseBridge.onPlaybackAction("toggle")
                if (isCurrentlyPlaying) pausePlayback() else resumePlayback()
            }
            ACTION_TRANSPORT_PREV -> PulseBridge.onPlaybackAction("previous")
            ACTION_TRANSPORT_NEXT -> PulseBridge.onPlaybackAction("next")
            ACTION_TRANSPORT_STOP -> {
                PulseBridge.onPlaybackAction("stop")
                stopPlaybackAndSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        progressHandler.removeCallbacks(progressRunnable)
        releasePlayer()
        abandonAudioFocus()
        mediaSession?.release()
        mediaSession = null
        if (activeInstance === this) activeInstance = null
        isCurrentlyPlaying = false
        super.onDestroy()
    }

    private fun loadAndPlay(pathOrUri: String, resumeMs: Long) {
        if (!requestAudioFocus()) {
            PulseBridge.onPlaybackProgress(resumeMs, 0L, false)
            return
        }
        releasePlayer()
        isPrepared = false

        val mp = MediaPlayer().apply {
            setWakeMode(applicationContext, PowerManager.PARTIAL_WAKE_LOCK)
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(
                        if (isVideo) AudioAttributes.CONTENT_TYPE_MOVIE else AudioAttributes.CONTENT_TYPE_MUSIC
                    )
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build()
            )
            if (isVideo) {
                pendingVideoSurface?.let { runCatching { setSurface(it) } }
            }
            setOnPreparedListener { ready ->
                isPrepared = true
                if (resumeMs > 0L) {
                    runCatching { ready.seekTo(resumeMs.toInt()) }
                }
                applySpeed(currentSpeed)
                ready.start()
                isCurrentlyPlaying = true
                val dur = ready.duration.toLong().coerceAtLeast(0L)
                updateMetadata(dur)
                updateSessionState(true, resumeMs)
                startForegroundWithNotification(isPlaying = true)
                PulseBridge.onPlaybackProgress(resumeMs, dur, true)
            }
            setOnCompletionListener {
                isCurrentlyPlaying = false
                PulseBridge.onPlaybackAction("next")
            }
            setOnErrorListener { _, _, _ ->
                isCurrentlyPlaying = false
                isPrepared = false
                updateSessionState(false, 0L)
                startForegroundWithNotification(isPlaying = false)
                true
            }
        }

        try {
            if (pathOrUri.startsWith("content://") || pathOrUri.startsWith("http")) {
                mp.setDataSource(applicationContext, Uri.parse(pathOrUri))
            } else {
                mp.setDataSource(pathOrUri)
            }
            player = mp
            mp.prepareAsync()
        } catch (_: Throwable) {
            mp.release()
            player = null
            isCurrentlyPlaying = false
        }
    }

    private fun pausePlayback() {
        runCatching { if (isPrepared && player?.isPlaying == true) player?.pause() }
        isCurrentlyPlaying = false
        val pos = runCatching { player?.currentPosition?.toLong() ?: 0L }.getOrDefault(0L)
        updateSessionState(false, pos)
        startForegroundWithNotification(isPlaying = false)
    }

    private fun resumePlayback() {
        if (!isPrepared) return
        if (!requestAudioFocus()) return
        runCatching { player?.start() }
        isCurrentlyPlaying = true
        val pos = runCatching { player?.currentPosition?.toLong() ?: 0L }.getOrDefault(0L)
        updateSessionState(true, pos)
        startForegroundWithNotification(isPlaying = true)
    }

    private fun applySpeed(speed: Float) {
        if (!isPrepared) return
        runCatching {
            val mp = player ?: return
            mp.playbackParams = mp.playbackParams.setSpeed(speed)
        }
    }

    private fun stopPlaybackAndSelf() {
        releasePlayer()
        abandonAudioFocus()
        isCurrentlyPlaying = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun releasePlayer() {
        isPrepared = false
        player?.run {
            runCatching { stop() }
            runCatching { release() }
        }
        player = null
    }

    private fun initMediaSession() {
        mediaSession = MediaSessionCompat(this, "PulseMediaSession").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() {
                    resumePlayback()
                    PulseBridge.onPlaybackAction("play")
                }
                override fun onPause() {
                    pausePlayback()
                    PulseBridge.onPlaybackAction("pause")
                }
                override fun onSkipToNext() {
                    PulseBridge.onPlaybackAction("next")
                }
                override fun onSkipToPrevious() {
                    PulseBridge.onPlaybackAction("previous")
                }
                override fun onSeekTo(pos: Long) {
                    if (isPrepared) runCatching { player?.seekTo(pos.toInt()) }
                }
                override fun onStop() {
                    PulseBridge.onPlaybackAction("stop")
                    stopPlaybackAndSelf()
                }
            })
            isActive = true
        }
    }

    private fun updateMetadata(durationMs: Long) {
        val meta = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, currentTitle)
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, currentArtist)
            .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, durationMs)
            .build()
        mediaSession?.setMetadata(meta)
    }

    private fun updateSessionState(isPlaying: Boolean, positionMs: Long) {
        val state = if (isPlaying) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED
        val actions = PlaybackStateCompat.ACTION_PLAY or
            PlaybackStateCompat.ACTION_PAUSE or
            PlaybackStateCompat.ACTION_PLAY_PAUSE or
            PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
            PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
            PlaybackStateCompat.ACTION_SEEK_TO or
            PlaybackStateCompat.ACTION_STOP
        mediaSession?.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setActions(actions)
                .setState(state, positionMs, currentSpeed)
                .build()
        )
    }

    private fun startForegroundWithNotification(isPlaying: Boolean) {
        val notification = buildNotification(isPlaying)
        val fgType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgType)
    }

    private fun buildNotification(isPlaying: Boolean): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, PulseMediaActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val prevIntent = serviceIntent(ACTION_TRANSPORT_PREV, 1)
        val toggleIntent = serviceIntent(ACTION_TRANSPORT_TOGGLE, 2)
        val nextIntent = serviceIntent(ACTION_TRANSPORT_NEXT, 3)
        val stopIntent = serviceIntent(ACTION_TRANSPORT_STOP, 4)

        val style = MediaStyle()
            .setMediaSession(mediaSession?.sessionToken)
            .setShowActionsInCompactView(0, 1, 2)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_pulse_notification)
            .setContentTitle(currentTitle)
            .setContentText(currentArtist.ifBlank { if (isVideo) "Video" else "Audio" })
            .setContentIntent(openAppIntent)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setOngoing(isPlaying)
            .addAction(0, getString(R.string.action_previous), prevIntent)
            .addAction(0, getString(if (isPlaying) R.string.action_pause else R.string.action_play), toggleIntent)
            .addAction(0, getString(R.string.action_next), nextIntent)
            .addAction(0, getString(R.string.action_stop), stopIntent)
            .setStyle(style)
            .build()
    }

    private fun serviceIntent(actionName: String, reqCode: Int): PendingIntent =
        PendingIntent.getService(
            this,
            reqCode,
            Intent(this, AudioPlaybackService::class.java).apply { action = actionName },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun requestAudioFocus(): Boolean {
        val am = audioManager ?: return true
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setOnAudioFocusChangeListener(focusChangeListener)
            .build()
        focusRequest = req
        return am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonAudioFocus() {
        val req = focusRequest ?: return
        runCatching { audioManager?.abandonAudioFocusRequest(req) }
        focusRequest = null
    }

    private fun ensureChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.channel_playback_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.channel_playback_desc)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL_ID = "pulsemedia_playback"
        const val NOTIFICATION_ID = 2102

        const val ACTION_LOAD_AND_PLAY = "com.aistudio.pulsemedia.rust.PLAY_LOAD"
        const val ACTION_CONTROL = "com.aistudio.pulsemedia.rust.PLAY_CONTROL"
        const val ACTION_TRANSPORT_TOGGLE = "com.aistudio.pulsemedia.rust.TRANSPORT_TOGGLE"
        const val ACTION_TRANSPORT_PREV = "com.aistudio.pulsemedia.rust.TRANSPORT_PREV"
        const val ACTION_TRANSPORT_NEXT = "com.aistudio.pulsemedia.rust.TRANSPORT_NEXT"
        const val ACTION_TRANSPORT_STOP = "com.aistudio.pulsemedia.rust.TRANSPORT_STOP"

        const val EXTRA_MEDIA_ID = "media_id"
        const val EXTRA_PATH_OR_URI = "path_or_uri"
        const val EXTRA_TITLE = "title"
        const val EXTRA_ARTIST = "artist"
        const val EXTRA_RESUME_MS = "resume_ms"
        const val EXTRA_SPEED = "speed"
        const val EXTRA_IS_VIDEO = "is_video"
        const val EXTRA_COMMAND = "command"
        const val EXTRA_ARG_LONG = "arg_long"

        @Volatile
        var isCurrentlyPlaying: Boolean = false
            private set

        @Volatile
        private var pendingVideoSurface: Surface? = null

        @Volatile
        private var activeInstance: AudioPlaybackService? = null

        fun attachVideoSurface(surface: Surface) {
            pendingVideoSurface = surface
            activeInstance?.let { svc ->
                if (svc.isVideo) {
                    runCatching { svc.player?.setSurface(surface) }
                }
            }
        }

        fun detachVideoSurface() {
            pendingVideoSurface = null
            activeInstance?.let { svc ->
                runCatching { svc.player?.setSurface(null) }
            }
        }
    }
}
