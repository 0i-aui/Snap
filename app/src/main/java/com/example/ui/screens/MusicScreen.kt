package com.example.ui.screens

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode as AnimRepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.core.i18n.LocalAppStrings
import com.example.core.model.LocalMediaItem
import com.example.core.model.MediaItem
import com.example.core.model.MediaKind
import com.example.core.model.PlaybackState
import com.example.core.model.RepeatMode
import com.example.core.model.UiState
import com.example.core.util.Formatters
import com.example.ui.components.IllustratedEmptyState
import com.example.ui.components.RemoteMediaCard
import com.example.ui.components.SectionHeader
import kotlin.math.sin

private enum class MusicTab { TRACKS, ARTISTS, ALBUMS, FAVORITES, RECENT }

@Composable
fun MusicScreen(
    localItems: List<LocalMediaItem>,
    openMusicPicks: UiState<List<MediaItem>>,
    playback: PlaybackState,
    onPlayTrack: (LocalMediaItem, List<LocalMediaItem>) -> Unit,
    onToggleFavorite: (LocalMediaItem) -> Unit,
    onDiscoverMusic: () -> Unit,
    onInspectRemoteItem: (MediaItem) -> Unit,
) {
    val s = LocalAppStrings.current
    var tab by remember { mutableStateOf(MusicTab.TRACKS) }
    var search by remember { mutableStateOf("") }

    val audioTracks = remember(localItems, search) {
        localItems
            .filter { it.kind == MediaKind.AUDIO }
            .filter {
                search.isBlank() ||
                    it.title.contains(search, true) ||
                    it.artist.contains(search, true) ||
                    it.album.contains(search, true)
            }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 120.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(s.musicTitle, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = { Text(s.searchPlaceholder) },
                    leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    trailingIcon = {
                        if (search.isNotBlank()) {
                            IconButton(onClick = { search = "" }) {
                                Icon(Icons.Rounded.Close, null, modifier = Modifier.size(18.dp))
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        item {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(
                    listOf(
                        MusicTab.TRACKS to s.allTracks,
                        MusicTab.ARTISTS to s.artists,
                        MusicTab.ALBUMS to s.albums,
                        MusicTab.FAVORITES to s.favorites,
                        MusicTab.RECENT to s.recentlyPlayed,
                    )
                ) { (t, label) ->
                    FilterChip(
                        selected = tab == t,
                        onClick = { tab = t },
                        label = { Text(label) },
                    )
                }
            }
        }

        when (tab) {
            MusicTab.TRACKS, MusicTab.FAVORITES, MusicTab.RECENT -> {
                val displayList = when (tab) {
                    MusicTab.FAVORITES -> audioTracks.filter { it.isFavorite }
                    MusicTab.RECENT -> audioTracks.filter { it.lastPlayedAt > 0L }.sortedByDescending { it.lastPlayedAt }
                    else -> audioTracks
                }
                if (displayList.isEmpty()) {
                    item {
                        IllustratedEmptyState(
                            imageRes = R.drawable.img_music_vinyl,
                            title = s.emptyMusicTitle,
                            body = s.emptyMusicBody,
                            actionLabel = s.discoverOpenMusic,
                            onAction = onDiscoverMusic,
                        )
                    }
                } else {
                    items(displayList, key = { it.id }) { track ->
                        TrackRow(
                            track = track,
                            isCurrent = playback.currentTrack?.id == track.id,
                            onPlay = { onPlayTrack(track, displayList) },
                            onToggleFavorite = { onToggleFavorite(track) },
                        )
                    }
                }
            }
            MusicTab.ARTISTS -> {
                val grouped = audioTracks.groupBy { it.artist.ifBlank { "Unknown Artist" } }
                items(grouped.entries.toList(), key = { it.key }) { (artist, tracks) ->
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { tracks.firstOrNull()?.let { onPlayTrack(it, tracks) } },
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                    ) {
                        Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Person, null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(artist, style = MaterialTheme.typography.titleSmall)
                                Text("${tracks.size} tracks", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Icon(Icons.Rounded.PlayArrow, null, tint = MaterialTheme.colorScheme.secondary)
                        }
                    }
                }
            }
            MusicTab.ALBUMS -> {
                val grouped = audioTracks.groupBy { it.album.ifBlank { "Single" } }
                items(grouped.entries.toList(), key = { it.key }) { (album, tracks) ->
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { tracks.firstOrNull()?.let { onPlayTrack(it, tracks) } },
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                    ) {
                        Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Album, null, tint = MaterialTheme.colorScheme.secondary)
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(album, style = MaterialTheme.typography.titleSmall)
                                Text("${tracks.size} tracks", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Icon(Icons.Rounded.PlayArrow, null, tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }

        // Open music discovery shelf
        if (openMusicPicks is UiState.Success && openMusicPicks.data.isNotEmpty()) {
            item {
                Spacer(Modifier.height(6.dp))
                SectionHeader(title = s.musicRecommendations, actionLabel = s.seeAll, onAction = onDiscoverMusic)
            }
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(openMusicPicks.data, key = { it.id }) { item ->
                        RemoteMediaCard(
                            item = item,
                            onClick = { onInspectRemoteItem(item) },
                            onDownload = { onInspectRemoteItem(item) },
                            compact = true,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TrackRow(
    track: LocalMediaItem,
    isCurrent: Boolean,
    onPlay: () -> Unit,
    onToggleFavorite: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onPlay),
        color = if (isCurrent) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f) else MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.dp,
            if (isCurrent) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AsyncImage(
                model = track.thumbnailUrl ?: R.drawable.img_music_vinyl,
                contentDescription = track.title,
                error = painterResource(R.drawable.img_music_vinyl),
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(50.dp)
                    .clip(RoundedCornerShape(12.dp)),
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    track.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${track.artist.ifBlank { track.sourceName }} • ${Formatters.formatDurationMs(track.durationMs)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            IconButton(onClick = onToggleFavorite) {
                Icon(
                    imageVector = if (track.isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = "Favorite",
                    tint = if (track.isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NowPlayingModal(
    playback: PlaybackState,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onPrev: () -> Unit,
    onSeek: (Long) -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onSpeedChange: (Float) -> Unit,
    onSelectQueueTrack: (LocalMediaItem) -> Unit,
    onRemoveFromQueue: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val track = playback.currentTrack ?: return
    val s = LocalAppStrings.current
    var showQueue by remember { mutableStateOf(false) }
    val speeds = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = s.close)
                }
                Text(s.nowPlaying, style = MaterialTheme.typography.titleMedium)
                IconButton(onClick = { showQueue = !showQueue }) {
                    Icon(
                        Icons.Rounded.QueueMusic,
                        contentDescription = s.queue,
                        tint = if (showQueue) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            if (showQueue) {
                Text("${s.queue} (${playback.queue.size})", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(8.dp))
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(280.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(playback.queue.size) { index ->
                        val item = playback.queue[index]
                        val isCurrent = index == playback.queueIndex
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onSelectQueueTrack(item) },
                            color = if (isCurrent) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    item.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(onClick = { onRemoveFromQueue(index) }) {
                                    Icon(Icons.Rounded.Close, contentDescription = s.delete, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            } else {
                AsyncImage(
                    model = track.thumbnailUrl ?: R.drawable.img_music_vinyl,
                    contentDescription = track.title,
                    error = painterResource(R.drawable.img_music_vinyl),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth(0.68f)
                        .aspectRatio(1f)
                        .clip(RoundedCornerShape(28.dp)),
                )
                Spacer(Modifier.height(16.dp))
                SpectrumVisualizer(isPlaying = playback.isPlaying)
                Spacer(Modifier.height(16.dp))
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = track.artist.ifBlank { track.sourceName },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }

            Spacer(Modifier.height(18.dp))
            val dur = playback.durationMs.coerceAtLeast(1L)
            Slider(
                value = (playback.positionMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f),
                onValueChange = { frac -> onSeek((frac * dur).toLong()) },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(Formatters.formatDurationMs(playback.positionMs), style = MaterialTheme.typography.labelSmall)
                Text(Formatters.formatDurationMs(playback.durationMs), style = MaterialTheme.typography.labelSmall)
            }

            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onToggleShuffle) {
                    Icon(
                        Icons.Rounded.Shuffle,
                        contentDescription = s.shuffle,
                        tint = if (playback.isShuffle) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onPrev) {
                    Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous", modifier = Modifier.size(32.dp))
                }
                FilledIconButton(
                    onClick = onTogglePlay,
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.primary),
                    modifier = Modifier
                        .size(64.dp)
                        .testTag("now_playing_toggle"),
                ) {
                    Icon(
                        imageVector = if (playback.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = s.nowPlaying,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(34.dp),
                    )
                }
                IconButton(onClick = onNext) {
                    Icon(Icons.Rounded.SkipNext, contentDescription = "Next", modifier = Modifier.size(32.dp))
                }
                IconButton(onClick = onCycleRepeat) {
                    Icon(
                        imageVector = if (playback.repeatMode == RepeatMode.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                        contentDescription = s.repeat,
                        tint = if (playback.repeatMode != RepeatMode.OFF) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            TextButton(onClick = {
                val nextIdx = (speeds.indexOfFirst { it == playback.speed } + 1) % speeds.size
                onSpeedChange(speeds[nextIdx])
            }) {
                Text("${s.playbackSpeed}: ${playback.speed}x")
            }
        }
    }
}

@Composable
private fun SpectrumVisualizer(isPlaying: Boolean) {
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val inf = rememberInfiniteTransition(label = "spectrum")
    val phase by inf.animateFloat(
        initialValue = 0f,
        targetValue = 6.283f,
        animationSpec = infiniteRepeatable(tween(1800, easing = LinearEasing), AnimRepeatMode.Restart),
        label = "phase",
    )

    Canvas(
        modifier = Modifier
            .fillMaxWidth(0.75f)
            .height(28.dp),
    ) {
        val bars = 24
        val gap = 4.dp.toPx()
        val barWidth = (size.width - gap * (bars - 1)) / bars
        val brush = Brush.horizontalGradient(listOf(primary, secondary))
        for (i in 0 until bars) {
            val factor = if (isPlaying) {
                (0.25f + 0.75f * kotlin.math.abs(sin(phase + i * 0.45f))).coerceIn(0.15f, 1f)
            } else {
                0.2f
            }
            val barH = size.height * factor
            drawRoundRect(
                brush = brush,
                topLeft = Offset(i * (barWidth + gap), (size.height - barH) / 2f),
                size = Size(barWidth, barH),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
            )
        }
    }
}
