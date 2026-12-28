package com.snap.downloader.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.snap.downloader.data.TrendingVideo
import com.snap.downloader.download.DownloadItem
import com.snap.downloader.download.EngineState
import com.snap.downloader.i18n.Strings
import com.snap.downloader.ui.formatDuration

private data class SiteShortcut(val name: String, val url: String)

private val SITES = listOf(
    SiteShortcut("YouTube", "https://m.youtube.com"),
    SiteShortcut("Instagram", "https://www.instagram.com"),
    SiteShortcut("TikTok", "https://www.tiktok.com"),
    SiteShortcut("Facebook", "https://m.facebook.com"),
    SiteShortcut("X", "https://x.com"),
    SiteShortcut("SoundCloud", "https://soundcloud.com"),
    SiteShortcut("Vimeo", "https://vimeo.com"),
    SiteShortcut("Reddit", "https://www.reddit.com"),
    SiteShortcut("Dailymotion", "https://www.dailymotion.com")
)

@Composable
fun HomeScreen(
    strings: Strings,
    engineState: EngineState,
    link: String,
    onLinkChange: (String) -> Unit,
    onFetch: () -> Unit,
    onClear: () -> Unit,
    onBrowse: () -> Unit,
    probing: Boolean,
    recent: List<DownloadItem>,
    onOpenSite: (String) -> Unit,
    onOpenDownloads: () -> Unit,
    trending: List<TrendingVideo>,
    trendingLoading: Boolean,
    onTrendingTap: (TrendingVideo) -> Unit,
    onRetryTrending: () -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp)
    ) {
        item {
            Spacer(Modifier.height(16.dp))
            Text(strings.appName, style = MaterialTheme.typography.headlineSmall)
            Text(
                strings.tagline,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))
            EngineChip(strings = strings, state = engineState)
            Spacer(Modifier.height(20.dp))
        }

        item {
            OutlinedTextField(
                value = link,
                onValueChange = onLinkChange,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(strings.linkHint) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (link.isNotEmpty()) {
                        IconButton(onClick = onClear) {
                            Icon(Icons.Filled.Clear, contentDescription = strings.clear)
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(16.dp)
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onFetch,
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp),
                    enabled = link.isNotBlank() && !probing && engineState == EngineState.READY,
                    shape = RoundedCornerShape(16.dp)
                ) {
                    if (probing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(strings.readingLink)
                    } else {
                        Text(strings.fetch)
                    }
                }
                OutlinedButton(
                    onClick = onBrowse,
                    modifier = Modifier.height(52.dp),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text(strings.browse)
                }
            }
            Spacer(Modifier.height(26.dp))
            Text(strings.shortcuts, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(10.dp))
        }

        SITES.chunked(3).forEach { row ->
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    row.forEach { site ->
                        SiteTile(
                            label = site.name,
                            onClick = { onOpenSite(site.url) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
                Spacer(Modifier.height(10.dp))
            }
        }

        if (recent.isNotEmpty()) {
            item {
                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(strings.recent, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onOpenDownloads) { Text(strings.downloads) }
                }
                Spacer(Modifier.height(4.dp))
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(recent) { item ->
                        RecentTile(item = item, onClick = onOpenDownloads)
                    }
                }
            }
        }

        item {
            Spacer(Modifier.height(22.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(strings.trending, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.weight(1f))
                if (!trendingLoading && trending.isEmpty()) {
                    TextButton(onClick = onRetryTrending) { Text(strings.refresh) }
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        if (trendingLoading) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(80.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                }
            }
        } else if (trending.isEmpty()) {
            item {
                Text(
                    strings.trendingUnavailable,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            items(trending) { video ->
                TrendingRow(
                    video = video,
                    onClick = { onTrendingTap(video) }
                )
            }
        }

        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun EngineChip(strings: Strings, state: EngineState) {
    val label = when (state) {
        EngineState.READY -> strings.engineReady
        EngineState.STARTING -> strings.engineStarting
        EngineState.FAILED -> strings.engineFailed
    }
    val color = when (state) {
        EngineState.READY -> MaterialTheme.colorScheme.primary
        EngineState.STARTING -> MaterialTheme.colorScheme.onSurfaceVariant
        EngineState.FAILED -> MaterialTheme.colorScheme.error
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .background(color, RoundedCornerShape(50))
        )
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = color)
    }
}

@Composable
private fun SiteTile(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.height(56.dp),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 6.dp)
            )
        }
    }
}

@Composable
private fun RecentTile(item: DownloadItem, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.width(170.dp),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Column(
            Modifier
                .clickable(onClick = onClick)
                .padding(12.dp)
        ) {
            Text(
                item.title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(6.dp))
            Text(
                item.formatLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun TrendingRow(video: TrendingVideo, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(116.dp)
                .height(66.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        ) {
            if (video.thumbnail != null) {
                AsyncImage(
                    model = video.thumbnail,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            Icon(
                Icons.Filled.PlayArrow,
                contentDescription = null,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(26.dp),
                tint = MaterialTheme.colorScheme.primary
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                video.title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (video.durationSeconds > 0) {
                Spacer(Modifier.height(2.dp))
                Text(
                    formatDuration(video.durationSeconds),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
