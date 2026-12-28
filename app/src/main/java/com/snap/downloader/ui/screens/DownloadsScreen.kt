package com.snap.downloader.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.snap.downloader.download.DownloadItem
import com.snap.downloader.download.DownloadState
import com.snap.downloader.i18n.Strings
import com.snap.downloader.ui.formatBytes
import com.snap.downloader.ui.formatEta

@Composable
fun DownloadsScreen(
    strings: Strings,
    items: List<DownloadItem>,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onCancel: (String) -> Unit,
    onRemove: (String) -> Unit
) {
    if (items.isEmpty()) {
        EmptyState(text = strings.emptyDownloads)
        return
    }
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item { Spacer(Modifier.height(8.dp)) }
        items(items, key = { it.id }) { item ->
            DownloadRow(
                strings = strings,
                item = item,
                onPause = { onPause(item.id) },
                onResume = { onResume(item.id) },
                onCancel = { onCancel(item.id) },
                onRemove = { onRemove(item.id) }
            )
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun DownloadRow(
    strings: Strings,
    item: DownloadItem,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onRemove: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(
                item.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    item.formatLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.weight(1f))
                Text(
                    strings.stateLabel(item.state.name),
                    style = MaterialTheme.typography.labelSmall,
                    color = when (item.state) {
                        DownloadState.FAILED -> MaterialTheme.colorScheme.error
                        DownloadState.DONE -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }

            if (item.state == DownloadState.RUNNING || item.state == DownloadState.PAUSED) {
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = { item.progress },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                Row {
                    Text(
                        "${(item.progress * 100).toInt()}%",
                        style = MaterialTheme.typography.labelSmall
                    )
                    if (item.etaSeconds > 0) {
                        Spacer(Modifier.weight(1f))
                        Text(
                            formatEta(item.etaSeconds),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (item.state == DownloadState.DONE && !item.filePath.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    item.filePath,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (item.state == DownloadState.FAILED && !item.error.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    item.error,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                when (item.state) {
                    DownloadState.RUNNING -> {
                        TextButton(onClick = onPause) { Text(strings.pause) }
                        TextButton(onClick = onCancel) { Text(strings.cancel) }
                    }
                    DownloadState.PAUSED, DownloadState.QUEUED -> {
                        TextButton(onClick = onResume) { Text(strings.resume) }
                        TextButton(onClick = onCancel) { Text(strings.cancel) }
                    }
                    DownloadState.DONE, DownloadState.FAILED, DownloadState.CANCELED -> {
                        TextButton(onClick = onRemove) { Text(strings.remove) }
                    }
                }
            }
        }
    }
}
