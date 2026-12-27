package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.rounded.AddLink
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.core.i18n.LocalAppStrings
import com.example.core.model.DownloadStatus
import com.example.core.model.DownloadTask
import com.example.core.model.MediaKind
import com.example.core.util.Formatters
import com.example.ui.components.FileDetailsDialog
import com.example.ui.components.IllustratedEmptyState
import com.example.ui.components.QualityBadge
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusInfo
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning

@Composable
fun DownloadsScreen(
    downloads: List<DownloadTask>,
    onPasteUrl: () -> Unit,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onCancel: (String) -> Unit,
    onDelete: (String) -> Unit,
    onOpen: (DownloadTask) -> Unit,
    onShare: (DownloadTask) -> Unit,
    onExtractAudio: (DownloadTask) -> Unit,
) {
    val s = LocalAppStrings.current
    var selectedStatus by remember { mutableStateOf<DownloadStatus?>(null) }
    var detailsTask by remember { mutableStateOf<DownloadTask?>(null) }
    var deleteConfirmTask by remember { mutableStateOf<DownloadTask?>(null) }

    val filters = listOf(
        null to s.tabAll,
        DownloadStatus.DOWNLOADING to s.tabDownloading,
        DownloadStatus.COMPLETED to s.tabCompleted,
        DownloadStatus.PAUSED to s.tabPaused,
        DownloadStatus.FAILED to s.tabFailed,
        DownloadStatus.CANCELLED to s.tabCancelled,
    )

    val filtered = remember(downloads, selectedStatus) {
        when (selectedStatus) {
            null -> downloads
            DownloadStatus.DOWNLOADING -> downloads.filter {
                it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED
            }
            else -> downloads.filter { it.status == selectedStatus }
        }
    }

    Scaffold(
        containerColor = Color.Transparent,
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onPasteUrl,
                icon = { Icon(Icons.Rounded.AddLink, contentDescription = null) },
                text = { Text(s.pasteUrlAction) },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier
                    .padding(bottom = 8.dp)
                    .testTag("downloads_fab_paste"),
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            Text(
                text = s.navDownloads,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            )

            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(filters) { (status, label) ->
                    FilterChip(
                        selected = selectedStatus == status,
                        onClick = { selectedStatus = status },
                        label = { Text(label) },
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            if (filtered.isEmpty()) {
                IllustratedEmptyState(
                    imageRes = R.drawable.img_empty_downloads,
                    title = s.emptyDownloadsTitle,
                    body = s.emptyDownloadsBody,
                    actionLabel = s.pasteAuthorizedUrl,
                    onAction = onPasteUrl,
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 120.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(filtered, key = { it.id }) { task ->
                        DownloadTaskCard(
                            task = task,
                            onPause = { onPause(task.id) },
                            onResume = { onResume(task.id) },
                            onCancel = { onCancel(task.id) },
                            onOpen = { onOpen(task) },
                            onShare = { onShare(task) },
                            onExtractAudio = { onExtractAudio(task) },
                            onDetails = { detailsTask = task },
                            onDelete = { deleteConfirmTask = task },
                        )
                    }
                }
            }
        }
    }

    detailsTask?.let { t ->
        FileDetailsDialog(task = t, onDismiss = { detailsTask = null })
    }

    deleteConfirmTask?.let { t ->
        AlertDialog(
            onDismissRequest = { deleteConfirmTask = null },
            title = { Text(s.confirmDelete) },
            text = { Text(s.confirmDeleteBody) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDelete(t.id)
                        deleteConfirmTask = null
                    }
                ) { Text(s.delete, color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirmTask = null }) { Text(s.cancel) }
            },
        )
    }
}

@Composable
private fun DownloadTaskCard(
    task: DownloadTask,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onExtractAudio: () -> Unit,
    onDetails: () -> Unit,
    onDelete: () -> Unit,
) {
    val s = LocalAppStrings.current
    var menuExpanded by remember { mutableStateOf(false) }

    val (statusLabel, statusColor) = when (task.status) {
        DownloadStatus.QUEUED -> s.statusQueued to StatusInfo
        DownloadStatus.DOWNLOADING -> s.statusDownloading to MaterialTheme.colorScheme.primary
        DownloadStatus.PAUSED -> s.statusPaused to StatusWarning
        DownloadStatus.COMPLETED -> s.statusCompleted to StatusSuccess
        DownloadStatus.FAILED -> s.statusFailed to StatusError
        DownloadStatus.CANCELLED -> s.statusCancelled to MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AsyncImage(
                    model = task.thumbnailUrl ?: R.drawable.img_music_vinyl,
                    contentDescription = task.title,
                    error = painterResource(R.drawable.img_music_vinyl),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(58.dp)
                        .clip(RoundedCornerShape(12.dp)),
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = task.title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        QualityBadge(
                            text = statusLabel,
                            containerColor = statusColor.copy(alpha = 0.16f),
                            contentColor = statusColor,
                        )
                        Text(
                            text = listOfNotNull(task.format, task.resolution).joinToString(" • "),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Box {
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(Icons.Rounded.MoreVert, contentDescription = s.details)
                    }
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                        if (task.status == DownloadStatus.COMPLETED) {
                            DropdownMenuItem(
                                text = { Text(s.open) },
                                leadingIcon = { Icon(Icons.Rounded.PlayArrow, null) },
                                onClick = { menuExpanded = false; onOpen() },
                            )
                            DropdownMenuItem(
                                text = { Text(s.share) },
                                leadingIcon = { Icon(Icons.Rounded.Share, null) },
                                onClick = { menuExpanded = false; onShare() },
                            )
                            if (task.kind == MediaKind.VIDEO) {
                                DropdownMenuItem(
                                    text = { Text(s.extractAudio) },
                                    leadingIcon = { Icon(Icons.Rounded.GraphicEq, null) },
                                    onClick = { menuExpanded = false; onExtractAudio() },
                                )
                            }
                        }
                        DropdownMenuItem(
                            text = { Text(s.details) },
                            leadingIcon = { Icon(Icons.Rounded.Info, null) },
                            onClick = { menuExpanded = false; onDetails() },
                        )
                        DropdownMenuItem(
                            text = { Text(s.delete, color = MaterialTheme.colorScheme.error) },
                            leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = MaterialTheme.colorScheme.error) },
                            onClick = { menuExpanded = false; onDelete() },
                        )
                    }
                }
            }

            if (task.status == DownloadStatus.DOWNLOADING || task.status == DownloadStatus.PAUSED || task.status == DownloadStatus.QUEUED) {
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = { task.progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    color = statusColor,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                )
            }

            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val stats = buildString {
                    append(Formatters.formatBytes(task.downloadedBytes))
                    if (task.totalBytes > 0L) {
                        append(" / ")
                        append(Formatters.formatBytes(task.totalBytes))
                    }
                    if (task.status == DownloadStatus.DOWNLOADING && task.speedBytesPerSec > 0L) {
                        append(" • ${Formatters.formatSpeed(task.speedBytesPerSec)}")
                        if (task.etaSeconds > 0L) {
                            append(" • ${Formatters.formatEta(task.etaSeconds)}")
                        }
                    }
                }
                Text(
                    text = stats,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Row {
                    when (task.status) {
                        DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED -> {
                            IconButton(onClick = onPause) {
                                Icon(Icons.Rounded.Pause, contentDescription = s.pause, tint = MaterialTheme.colorScheme.primary)
                            }
                            IconButton(onClick = onCancel) {
                                Icon(Icons.Rounded.Cancel, contentDescription = s.cancel, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        DownloadStatus.PAUSED -> {
                            IconButton(onClick = onResume) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = s.resume, tint = MaterialTheme.colorScheme.primary)
                            }
                            IconButton(onClick = onCancel) {
                                Icon(Icons.Rounded.Cancel, contentDescription = s.cancel, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        DownloadStatus.FAILED, DownloadStatus.CANCELLED -> {
                            IconButton(onClick = onResume) {
                                Icon(Icons.Rounded.Refresh, contentDescription = s.retry, tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                        DownloadStatus.COMPLETED -> {
                            IconButton(onClick = onOpen) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = s.open, tint = MaterialTheme.colorScheme.secondary)
                            }
                        }
                    }
                }
            }

            task.errorMessage?.takeIf { task.status == DownloadStatus.FAILED }?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}
