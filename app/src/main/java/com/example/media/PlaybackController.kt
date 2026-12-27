package com.example.media

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.net.Uri
import android.os.Build
import com.example.core.model.AppSettings
import com.example.core.model.LocalMediaItem
import com.example.core.model.PlaybackState
import com.example.core.model.RepeatMode
import com.example.data.database.MediaRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class PlaybackController(
    private val context: Context,
    private val repository: MediaRepository,
    private val settingsProvider: () -> AppSettings,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var mediaPlayer: MediaPlayer? = null
    private var progressJob: Job? = null
    private var focusRequest: AudioFocusRequest? = null

    private val _state = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> pause()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> pause()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> mediaPlayer?.setVolume(0.3f, 0.3f)
            AudioManager.AUDIOFOCUS_GAIN -> mediaPlayer?.setVolume(1.0f, 1.0f)
        }
    }

    fun playTrack(track: LocalMediaItem, queue: List<LocalMediaItem> = listOf(track)) {
        val safeQueue = if (queue.any { it.id == track.id }) queue else listOf(track) + queue
        val idx = safeQueue.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
        val settings = settingsProvider()

        _state.value = _state.value.copy(
            currentTrack = track,
            queue = safeQueue,
            queueIndex = idx,
            isBuffering = true,
            isPlaying = false,
            positionMs = 0L,
            durationMs = track.durationMs,
            speed = settings.defaultPlaybackSpeed,
            error = null,
        )

        releasePlayerOnly()
        if (!requestAudioFocus()) {
            _state.value = _state.value.copy(isBuffering = false, error = "Audio focus unavailable.")
            return
        }

        try {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                if (track.contentUri != null) {
                    setDataSource(context, Uri.parse(track.contentUri))
                } else {
                    setDataSource(track.filePath)
                }
                setOnPreparedListener { player ->
                    val dur = player.duration.toLong().coerceAtLeast(0L)
                    if (settings.rememberPlaybackPosition && track.playbackPositionMs in 2000L until (dur - 4000L)) {
                        runCatching { player.seekTo(track.playbackPositionMs.toInt()) }
                    }
                    applySpeed(player, _state.value.speed)
                    player.start()
                    _state.value = _state.value.copy(
                        isBuffering = false,
                        isPlaying = true,
                        durationMs = dur,
                        positionMs = player.currentPosition.toLong(),
                        error = null,
                    )
                    scope.launch(Dispatchers.IO) {
                        repository.markPlayed(track.id)
                        if (dur > 0L) repository.updateDurationIfMissing(track.id, dur)
                    }
                    startProgressTicker()
                    if (settings.backgroundAudio) {
                        AudioPlaybackService.startOrUpdate(context, track.title, track.artist, true)
                    }
                }
                setOnCompletionListener {
                    handleCompletion()
                }
                setOnErrorListener { _, _, _ ->
                    _state.value = _state.value.copy(
                        isBuffering = false,
                        isPlaying = false,
                        error = "Unable to play this audio file.",
                    )
                    true
                }
                prepareAsync()
            }
            mediaPlayer = mp
        } catch (e: Exception) {
            _state.value = _state.value.copy(
                isBuffering = false,
                isPlaying = false,
                error = e.message ?: "Failed to open media.",
            )
        }
    }

    fun togglePlayPause() {
        val mp = mediaPlayer
        if (mp == null) {
            _state.value.currentTrack?.let { playTrack(it, _state.value.queue) }
            return
        }
        if (mp.isPlaying) pause() else resume()
    }

    fun pause() {
        val mp = mediaPlayer ?: return
        if (mp.isPlaying) {
            runCatching { mp.pause() }
        }
        val pos = runCatching { mp.currentPosition.toLong() }.getOrDefault(_state.value.positionMs)
        _state.value = _state.value.copy(isPlaying = false, positionMs = pos)
        persistCurrentPosition(pos)
        _state.value.currentTrack?.let {
            if (settingsProvider().backgroundAudio) {
                AudioPlaybackService.startOrUpdate(context, it.title, it.artist, false)
            }
        }
    }

    fun resume() {
        val mp = mediaPlayer ?: return
        if (!requestAudioFocus()) return
        runCatching { mp.start() }
        _state.value = _state.value.copy(isPlaying = true)
        startProgressTicker()
        _state.value.currentTrack?.let {
            if (settingsProvider().backgroundAudio) {
                AudioPlaybackService.startOrUpdate(context, it.title, it.artist, true)
            }
        }
    }

    fun seekTo(positionMs: Long) {
        val mp = mediaPlayer ?: return
        val clamped = positionMs.coerceIn(0L, _state.value.durationMs.coerceAtLeast(0L))
        runCatching { mp.seekTo(clamped.toInt()) }
        _state.value = _state.value.copy(positionMs = clamped)
        persistCurrentPosition(clamped)
    }

    fun setSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 2.0f)
        _state.value = _state.value.copy(speed = clamped)
        mediaPlayer?.let { applySpeed(it, clamped) }
    }

    fun toggleShuffle() {
        _state.value = _state.value.copy(isShuffle = !_state.value.isShuffle)
    }

    fun cycleRepeat() {
        val next = when (_state.value.repeatMode) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        _state.value = _state.value.copy(repeatMode = next)
    }

    fun playNext() {
        val st = _state.value
        if (st.queue.isEmpty()) return
        val nextIdx = if (st.isShuffle && st.queue.size > 1) {
            val candidates = st.queue.indices.filter { it != st.queueIndex }
            candidates.random()
        } else {
            (st.queueIndex + 1) % st.queue.size
        }
        playTrack(st.queue[nextIdx], st.queue)
    }

    fun playPrevious() {
        val st = _state.value
        if (st.queue.isEmpty()) return
        if (st.positionMs > 4000L) {
            seekTo(0L)
            return
        }
        val prevIdx = if (st.queueIndex - 1 < 0) st.queue.lastIndex else st.queueIndex - 1
        playTrack(st.queue[prevIdx], st.queue)
    }

    fun removeFromQueue(index: Int) {
        val st = _state.value
        if (index !in st.queue.indices) return
        val updated = st.queue.toMutableList().apply { removeAt(index) }
        val newIdx = when {
            updated.isEmpty() -> -1
            index < st.queueIndex -> st.queueIndex - 1
            index == st.queueIndex -> st.queueIndex.coerceAtMost(updated.lastIndex)
            else -> st.queueIndex
        }
        if (updated.isEmpty()) {
            stop()
        } else {
            _state.value = st.copy(queue = updated, queueIndex = newIdx)
        }
    }

    fun stop() {
        persistCurrentPosition(_state.value.positionMs)
        releasePlayerOnly()
        abandonAudioFocus()
        _state.value = PlaybackState(
            speed = settingsProvider().defaultPlaybackSpeed,
            isShuffle = _state.value.isShuffle,
            repeatMode = _state.value.repeatMode,
        )
        AudioPlaybackService.stop(context)
    }

    private fun handleCompletion() {
        val st = _state.value
        st.currentTrack?.let {
            scope.launch(Dispatchers.IO) { repository.updatePlaybackPosition(it.id, 0L) }
        }
        when {
            st.repeatMode == RepeatMode.ONE && st.currentTrack != null -> playTrack(st.currentTrack, st.queue)
            st.queue.size > 1 && (settingsProvider().autoPlayNext || st.repeatMode == RepeatMode.ALL) -> {
                if (st.repeatMode == RepeatMode.OFF && st.queueIndex == st.queue.lastIndex && !st.isShuffle) {
                    _state.value = st.copy(isPlaying = false, positionMs = st.durationMs)
                    AudioPlaybackService.stop(context)
                } else {
                    playNext()
                }
            }
            else -> {
                _state.value = st.copy(isPlaying = false, positionMs = st.durationMs)
                AudioPlaybackService.stop(context)
            }
        }
    }

    private fun startProgressTicker() {
        progressJob?.cancel()
        var ticks = 0
        progressJob = scope.launch {
            while (isActive) {
                val mp = mediaPlayer ?: break
                if (!mp.isPlaying) break
                val pos = runCatching { mp.currentPosition.toLong() }.getOrDefault(_state.value.positionMs)
                _state.value = _state.value.copy(positionMs = pos)
                ticks++
                if (ticks % 10 == 0) persistCurrentPosition(pos)
                delay(400L)
            }
        }
    }

    private fun persistCurrentPosition(posMs: Long) {
        val track = _state.value.currentTrack ?: return
        if (!settingsProvider().rememberPlaybackPosition) return
        scope.launch(Dispatchers.IO) {
            repository.updatePlaybackPosition(track.id, posMs)
        }
    }

    private fun applySpeed(player: MediaPlayer, speed: Float) {
        runCatching {
            val params: PlaybackParams = player.playbackParams
            params.speed = speed
            player.playbackParams = params
        }
    }

    private fun requestAudioFocus(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setOnAudioFocusChangeListener(focusListener)
                .build()
            focusRequest = req
            audioManager.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                focusListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN,
            ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
    }

    private fun abandonAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(focusListener)
        }
    }

    private fun releasePlayerOnly() {
        progressJob?.cancel()
        progressJob = null
        mediaPlayer?.let { mp ->
            runCatching { if (mp.isPlaying) mp.stop() }
            runCatching { mp.reset() }
            runCatching { mp.release() }
        }
        mediaPlayer = null
    }
}
