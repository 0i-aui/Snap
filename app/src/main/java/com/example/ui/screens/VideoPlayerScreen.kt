package com.example.ui.screens

import android.app.Activity
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.net.Uri
import android.view.Gravity
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.core.i18n.LocalAppStrings
import com.example.core.model.AspectRatioMode
import com.example.core.model.LocalMediaItem
import com.example.core.model.PlayerOrientation
import com.example.core.model.SubtitleCue
import com.example.core.util.Formatters
import kotlinx.coroutines.delay
import java.io.File

@Composable
fun VideoPlayerScreen(
    video: LocalMediaItem,
    queue: List<LocalMediaItem>,
    isInPipMode: Boolean,
    defaultSpeed: Float,
    rememberPosition: Boolean,
    defaultOrientation: PlayerOrientation,
    onSelectVideo: (LocalMediaItem) -> Unit,
    onSavePosition: (id: String, posMs: Long, durationMs: Long) -> Unit,
    onEnterPip: () -> Unit,
    onClose: () -> Unit,
) {
    val s = LocalAppStrings.current
    val context = LocalContext.current
    val activity = context as? Activity
    val audioManager = remember { context.getSystemService(android.content.Context.AUDIO_SERVICE) as AudioManager }

    var videoViewRef by remember { mutableStateOf<VideoView?>(null) }
    var mediaPlayerRef by remember { mutableStateOf<MediaPlayer?>(null) }
    var isPlaying by remember(video.id) { mutableStateOf(false) }
    var positionMs by remember(video.id) { mutableLongStateOf(0L) }
    var durationMs by remember(video.id) { mutableLongStateOf(video.durationMs) }
    var showControls by remember { mutableStateOf(true) }
    var speed by remember { mutableFloatStateOf(defaultSpeed) }
    var aspectMode by remember { mutableStateOf(AspectRatioMode.FIT) }
    var isLandscape by remember { mutableStateOf(defaultOrientation == PlayerOrientation.LANDSCAPE) }
    var subtitleCues by remember(video.id) { mutableStateOf<List<SubtitleCue>>(emptyList()) }
    var showSliders by remember { mutableStateOf(false) }
    var brightness by remember { mutableFloatStateOf(0.7f) }
    val maxVol = remember { audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }
    var currentVol by remember { mutableIntStateOf(audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)) }
    var resumedHint by remember(video.id) { mutableStateOf<String?>(null) }

    val subtitleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        uri?.let {
            val text = runCatching {
                context.contentResolver.openInputStream(it)?.bufferedReader()?.use { r -> r.readText() }
            }.getOrNull()
            if (!text.isNullOrBlank()) {
                subtitleCues = Formatters.parseSubtitles(text)
            }
        }
    }

    val currentIndex = queue.indexOfFirst { it.id == video.id }
    val hasPrev = currentIndex > 0
    val hasNext = currentIndex in 0 until queue.lastIndex

    BackHandler { onClose() }

    // Orientation handling
    DisposableEffect(isLandscape) {
        activity?.requestedOrientation = if (isLandscape) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        onDispose {
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    // Save position on exit
    DisposableEffect(video.id) {
        onDispose {
            onSavePosition(video.id, positionMs, durationMs)
            runCatching { videoViewRef?.stopPlayback() }
        }
    }

    // Progress ticker
    LaunchedEffect(video.id, isPlaying) {
        while (isPlaying) {
            val vv = videoViewRef
            if (vv != null) {
                positionMs = runCatching { vv.currentPosition.toLong() }.getOrDefault(positionMs)
                if (durationMs <= 0L) {
                    durationMs = runCatching { vv.duration.toLong() }.getOrDefault(0L)
                }
            }
            delay(350L)
        }
    }

    // Active subtitle cue
    val activeSubtitle = remember(positionMs, subtitleCues) {
        subtitleCues.firstOrNull { positionMs in it.startMs..it.endMs }?.text
    }

    val videoUri = remember(video) {
        if (video.contentUri != null) Uri.parse(video.contentUri) else Uri.fromFile(File(video.filePath))
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { if (!isInPipMode) showControls = !showControls },
    ) {
        val aspectModifier = when (aspectMode) {
            AspectRatioMode.FIT -> Modifier.fillMaxSize()
            AspectRatioMode.FILL -> Modifier.fillMaxSize()
            AspectRatioMode.RATIO_16_9 -> Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .align(Alignment.Center)
            AspectRatioMode.RATIO_4_3 -> Modifier
                .fillMaxWidth()
                .aspectRatio(4f / 3f)
                .align(Alignment.Center)
        }

        AndroidView(
            factory = { ctx ->
                FrameLayout(ctx).apply {
                    val vv = VideoView(ctx).apply {
                        layoutParams = FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            Gravity.CENTER,
                        )
                        setOnPreparedListener { mp ->
                            mediaPlayerRef = mp
                            val dur = mp.duration.toLong().coerceAtLeast(0L)
                            durationMs = dur
                            if (rememberPosition && video.playbackPositionMs in 2000L until (dur - 3000L)) {
                                runCatching { mp.seekTo(video.playbackPositionMs.toInt()) }
                                resumedHint = "${s.resumedFrom} ${Formatters.formatDurationMs(video.playbackPositionMs)}"
                            }
                            runCatching {
                                val params = mp.playbackParams ?: PlaybackParams()
                                params.speed = speed
                                mp.playbackParams = params
                            }
                            start()
                            isPlaying = true
                        }
                        setOnCompletionListener {
                            isPlaying = false
                            onSavePosition(video.id, 0L, durationMs)
                            if (hasNext) {
                                onSelectVideo(queue[currentIndex + 1])
                            }
                        }
                        setOnErrorListener { _, _, _ ->
                            isPlaying = false
                            true
                        }
                    }
                    addView(vv)
                    videoViewRef = vv
                    vv.tag = video.id
                    vv.setVideoURI(videoUri)
                }
            },
            update = { frame ->
                val vv = frame.getChildAt(0) as? VideoView
                if (vv != null && vv.tag != video.id) {
                    vv.tag = video.id
                    vv.setVideoURI(videoUri)
                }
            },
            modifier = aspectModifier,
        )

        // Subtitle overlay
        activeSubtitle?.let { text ->
            Surface(
                color = Color(0xAA000000),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = if (showControls && !isInPipMode) 120.dp else 28.dp, start = 20.dp, end = 20.dp),
            ) {
                Text(
                    text = text,
                    color = Color.White,
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }

        // Controls overlay (hidden inside PiP window)
        AnimatedVisibility(
            visible = showControls && !isInPipMode,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color(0xCC000000),
                            0.25f to Color.Transparent,
                            0.72f to Color.Transparent,
                            1.0f to Color(0xDD000000),
                        )
                    )
                    .systemBarsPadding(),
            ) {
                // Top bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp)
                        .align(Alignment.TopCenter),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onClose, modifier = Modifier.testTag("player_back_button")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = s.back, tint = Color.White)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            video.title,
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        resumedHint?.let {
                            Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                        }
                    }
                    IconButton(onClick = { subtitleLauncher.launch(arrayOf("*/*")) }) {
                        Icon(Icons.Rounded.Subtitles, contentDescription = s.loadSubtitles, tint = Color.White)
                    }
                    IconButton(onClick = { showSliders = !showSliders }) {
                        Icon(Icons.Rounded.Brightness6, contentDescription = s.brightness, tint = Color.White)
                    }
                    IconButton(onClick = onEnterPip, modifier = Modifier.testTag("player_pip_button")) {
                        Icon(Icons.Rounded.PictureInPictureAlt, contentDescription = s.pipMode, tint = Color.White)
                    }
                }

                // Optional Brightness / Volume quick panel
                if (showSliders) {
                    Surface(
                        color = Color(0xBB10131C),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 64.dp, end = 16.dp)
                            .width(220.dp),
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.Brightness6, null, tint = Color.White, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Slider(
                                    value = brightness,
                                    onValueChange = { b ->
                                        brightness = b
                                        activity?.window?.attributes = activity?.window?.attributes?.apply {
                                            screenBrightness = b.coerceIn(0.05f, 1.0f)
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.AutoMirrored.Rounded.VolumeUp, null, tint = Color.White, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Slider(
                                    value = currentVol.toFloat() / maxVol.toFloat(),
                                    onValueChange = { frac ->
                                        val next = (frac * maxVol).toInt().coerceIn(0, maxVol)
                                        currentVol = next
                                        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0)
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }

                // Center playback controls
                Row(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { if (hasPrev) onSelectVideo(queue[currentIndex - 1]) }, enabled = hasPrev) {
                        Icon(
                            Icons.Rounded.SkipPrevious,
                            contentDescription = if (s.isArabic) "السابق" else "Previous",
                            tint = if (hasPrev) Color.White else Color.White.copy(alpha = 0.35f),
                            modifier = Modifier.size(34.dp),
                        )
                    }
                    IconButton(onClick = {
                        val next = (positionMs - 10_000L).coerceAtLeast(0L)
                        videoViewRef?.seekTo(next.toInt())
                        positionMs = next
                    }) {
                        Icon(Icons.Rounded.Replay10, contentDescription = "-10s", tint = Color.White, modifier = Modifier.size(34.dp))
                    }
                    val playPauseLabel = if (isPlaying) s.pause else if (s.isArabic) "تشغيل" else "Play"
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.92f),
                        modifier = Modifier
                            .size(68.dp)
                            .testTag("player_play_pause")
                            .semantics {
                                role = Role.Button
                                contentDescription = playPauseLabel
                            }
                            .clickable {
                                val vv = videoViewRef ?: return@clickable
                                if (vv.isPlaying) {
                                    vv.pause()
                                    isPlaying = false
                                    onSavePosition(video.id, positionMs, durationMs)
                                } else {
                                    vv.start()
                                    isPlaying = true
                                }
                            },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(38.dp),
                            )
                        }
                    }
                    IconButton(onClick = {
                        val next = (positionMs + 10_000L).coerceAtMost(durationMs.coerceAtLeast(positionMs))
                        videoViewRef?.seekTo(next.toInt())
                        positionMs = next
                    }) {
                        Icon(Icons.Rounded.Forward10, contentDescription = "+10s", tint = Color.White, modifier = Modifier.size(34.dp))
                    }
                    IconButton(onClick = { if (hasNext) onSelectVideo(queue[currentIndex + 1]) }, enabled = hasNext) {
                        Icon(
                            Icons.Rounded.SkipNext,
                            contentDescription = if (s.isArabic) "التالي" else "Next",
                            tint = if (hasNext) Color.White else Color.White.copy(alpha = 0.35f),
                            modifier = Modifier.size(34.dp),
                        )
                    }
                }

                // Bottom bar: progress, speed, aspect, rotate
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    val safeDur = durationMs.coerceAtLeast(1L)
                    Slider(
                        value = (positionMs.toFloat() / safeDur.toFloat()).coerceIn(0f, 1f),
                        onValueChange = { frac ->
                            val target = (frac * safeDur).toLong()
                            positionMs = target
                            videoViewRef?.seekTo(target.toInt())
                        },
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.primary,
                            activeTrackColor = MaterialTheme.colorScheme.primary,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "${Formatters.formatDurationMs(positionMs)} / ${Formatters.formatDurationMs(durationMs)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = {
                                val speeds = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
                                val next = speeds[(speeds.indexOfFirst { it == speed } + 1) % speeds.size]
                                speed = next
                                runCatching {
                                    mediaPlayerRef?.let { mp ->
                                        val p = mp.playbackParams ?: PlaybackParams()
                                        p.speed = next
                                        mp.playbackParams = p
                                    }
                                }
                            }) { Text("${speed}x", color = Color.White) }
                            IconButton(onClick = {
                                val values = AspectRatioMode.entries
                                aspectMode = values[(values.indexOf(aspectMode) + 1) % values.size]
                            }) {
                                Icon(Icons.Rounded.AspectRatio, contentDescription = s.aspectRatio, tint = Color.White)
                            }
                            IconButton(onClick = { isLandscape = !isLandscape }) {
                                Icon(Icons.Rounded.ScreenRotation, contentDescription = s.fullscreen, tint = Color.White)
                            }
                        }
                    }
                }
            }
        }
    }

    // Keep screen on during playback
    DisposableEffect(isPlaying) {
        if (isPlaying) {
            activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
}
