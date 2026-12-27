package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.core.i18n.LocalAppStrings
import com.example.core.model.LibraryFilter
import com.example.core.model.LocalMediaItem
import com.example.core.model.MediaKind
import com.example.core.model.PlaylistWithCount
import com.example.core.model.SortOrder
import com.example.core.util.Formatters
import com.example.ui.components.AddToPlaylistDialog
import com.example.ui.components.IllustratedEmptyState

@Composable
fun LibraryScreen(
    items: List<LocalMediaItem>,
    playlists: List<PlaylistWithCount>,
    onOpenVideo: (LocalMediaItem, List<LocalMediaItem>) -> Unit,
    onPlayAudio: (LocalMediaItem, List<LocalMediaItem>) -> Unit,
    onToggleFavorite: (LocalMediaItem) -> Unit,
    onExtractAudio: (LocalMediaItem) -> Unit,
    onShare: (LocalMediaItem) -> Unit,
    onDelete: (LocalMediaItem) -> Unit,
    onImportUri: (Uri) -> Unit,
    onCreatePlaylist: (String) -> Unit,
    onAddTrackToPlaylist: (Long, String) -> Unit,
    onDeletePlaylist: (Long) -> Unit,
) {
    val s = LocalAppStrings.current
    var filter by remember { mutableStateOf(LibraryFilter.VIDEOS) }
    var sortOrder by remember { mutableStateOf(SortOrder.DATE_DESC) }
    var isGrid by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    var showSortMenu by remember { mutableStateOf(false) }
    var showCreatePlaylist by remember { mutableStateOf(false) }
    var playlistTarget by remember { mutableStateOf<LocalMediaItem?>(null) }
    var deleteTarget by remember { mutableStateOf<LocalMediaItem?>(null) }
    var previewImage by remember { mutableStateOf<LocalMediaItem?>(null) }

    // Zero-permission Android Storage Access Framework document picker (Play Policy compliant)
    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        uri?.let { onImportUri(it) }
    }

    val filtered = remember(items, filter, sortOrder, search) {
        val base = when (filter) {
            LibraryFilter.VIDEOS -> items.filter { it.kind == MediaKind.VIDEO }
            LibraryFilter.MUSIC -> items.filter { it.kind == MediaKind.AUDIO }
            LibraryFilter.IMAGES -> items.filter { it.kind == MediaKind.IMAGE }
            LibraryFilter.FAVORITES -> items.filter { it.isFavorite }
            LibraryFilter.RECENT_PLAYED -> items.filter { it.lastPlayedAt > 0L }.sortedByDescending { it.lastPlayedAt }
            LibraryFilter.RECENT_DOWNLOADED -> items.sortedByDescending { it.addedAt }
            LibraryFilter.PLAYLISTS -> emptyList()
        }.filter {
            search.isBlank() ||
                it.title.contains(search, true) ||
                it.artist.contains(search, true)
        }
        when (sortOrder) {
            SortOrder.DATE_DESC -> base.sortedByDescending { it.addedAt }
            SortOrder.NAME_ASC -> base.sortedBy { it.title.lowercase() }
            SortOrder.SIZE_DESC -> base.sortedByDescending { it.sizeBytes }
            SortOrder.DURATION_DESC -> base.sortedByDescending { it.durationMs }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Header row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(s.libraryTitle, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(
                    onClick = { importLauncher.launch(arrayOf("video/*", "audio/*", "image/*")) },
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("library_import_button"),
                ) {
                    Icon(Icons.Rounded.FileOpen, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(s.importLocalMedia, style = MaterialTheme.typography.labelLarge)
                }
                Box {
                    IconButton(onClick = { showSortMenu = true }) {
                        Icon(Icons.AutoMirrored.Rounded.Sort, contentDescription = "Sort")
                    }
                    DropdownMenu(expanded = showSortMenu, onDismissRequest = { showSortMenu = false }) {
                        DropdownMenuItem(text = { Text(s.sortDate) }, onClick = { sortOrder = SortOrder.DATE_DESC; showSortMenu = false })
                        DropdownMenuItem(text = { Text(s.sortName) }, onClick = { sortOrder = SortOrder.NAME_ASC; showSortMenu = false })
                        DropdownMenuItem(text = { Text(s.sortSize) }, onClick = { sortOrder = SortOrder.SIZE_DESC; showSortMenu = false })
                        DropdownMenuItem(text = { Text(s.sortDuration) }, onClick = { sortOrder = SortOrder.DURATION_DESC; showSortMenu = false })
                    }
                }
                IconButton(onClick = { isGrid = !isGrid }) {
                    Icon(
                        imageVector = if (isGrid) Icons.AutoMirrored.Rounded.ViewList else Icons.Rounded.GridView,
                        contentDescription = "Toggle layout",
                    )
                }
            }
        }

        // Search
        OutlinedTextField(
            value = search,
            onValueChange = { search = it },
            placeholder = { Text(s.searchPlaceholder) },
            leadingIcon = { Icon(Icons.Rounded.Search, null) },
            trailingIcon = {
                if (search.isNotBlank()) {
                    IconButton(onClick = { search = "" }) { Icon(Icons.Rounded.Close, null, modifier = Modifier.size(18.dp)) }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
        )

        Spacer(Modifier.height(10.dp))

        // Filter Chips
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(
                listOf(
                    LibraryFilter.VIDEOS to s.videos,
                    LibraryFilter.MUSIC to s.music,
                    LibraryFilter.IMAGES to s.images,
                    LibraryFilter.FAVORITES to s.favorites,
                    LibraryFilter.RECENT_PLAYED to s.recentlyPlayed,
                    LibraryFilter.RECENT_DOWNLOADED to s.recentlyDownloaded,
                    LibraryFilter.PLAYLISTS to s.playlists,
                )
            ) { (f, label) ->
                FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(label) })
            }
        }

        Spacer(Modifier.height(10.dp))

        if (filter == LibraryFilter.PLAYLISTS) {
            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 110.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    Button(
                        onClick = { showCreatePlaylist = true },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Rounded.Add, null)
                        Spacer(Modifier.width(6.dp))
                        Text(s.newPlaylist)
                    }
                }
                if (playlists.isEmpty()) {
                    item {
                        IllustratedEmptyState(
                            imageRes = R.drawable.img_empty_library,
                            title = s.playlists,
                            body = s.emptyLibraryBody,
                        )
                    }
                } else {
                    items(playlists, key = { it.id }) { pl ->
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Rounded.QueueMusic, null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(pl.name, style = MaterialTheme.typography.titleSmall)
                                    Text("${pl.trackCount} items", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(onClick = { onDeletePlaylist(pl.id) }) {
                                    Icon(Icons.Rounded.Delete, contentDescription = s.delete, tint = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }
        } else if (filtered.isEmpty()) {
            IllustratedEmptyState(
                imageRes = R.drawable.img_empty_library,
                title = s.emptyLibraryTitle,
                body = s.emptyLibraryBody,
                actionLabel = s.importLocalMedia,
                onAction = { importLauncher.launch(arrayOf("video/*", "audio/*")) },
            )
        } else if (isGrid) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 160.dp),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 110.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(filtered, key = { it.id }) { item ->
                    LibraryGridCard(
                        item = item,
                        onOpen = {
                            when (item.kind) {
                                MediaKind.VIDEO -> onOpenVideo(item, filtered.filter { it.kind == MediaKind.VIDEO })
                                MediaKind.AUDIO -> onPlayAudio(item, filtered.filter { it.kind == MediaKind.AUDIO })
                                MediaKind.IMAGE -> previewImage = item
                            }
                        },
                        onToggleFavorite = { onToggleFavorite(item) },
                    )
                }
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 110.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(filtered, key = { it.id }) { item ->
                    LibraryListRow(
                        item = item,
                        onOpen = {
                            when (item.kind) {
                                MediaKind.VIDEO -> onOpenVideo(item, filtered.filter { it.kind == MediaKind.VIDEO })
                                MediaKind.AUDIO -> onPlayAudio(item, filtered.filter { it.kind == MediaKind.AUDIO })
                                MediaKind.IMAGE -> previewImage = item
                            }
                        },
                        onToggleFavorite = { onToggleFavorite(item) },
                        onExtractAudio = { onExtractAudio(item) },
                        onAddToPlaylist = { playlistTarget = item },
                        onShare = { onShare(item) },
                        onDelete = { deleteTarget = item },
                    )
                }
            }
        }
    }

    if (showCreatePlaylist) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreatePlaylist = false },
            title = { Text(s.newPlaylist) },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    placeholder = { Text(s.playlistNameHint) },
                    singleLine = true,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (name.isNotBlank()) {
                            onCreatePlaylist(name.trim())
                            showCreatePlaylist = false
                        }
                    },
                    enabled = name.isNotBlank(),
                ) { Text(s.create) }
            },
            dismissButton = { TextButton(onClick = { showCreatePlaylist = false }) { Text(s.cancel) } },
        )
    }

    playlistTarget?.let { target ->
        AddToPlaylistDialog(
            playlists = playlists,
            onSelectPlaylist = { plId -> onAddTrackToPlaylist(plId, target.id) },
            onCreatePlaylist = onCreatePlaylist,
            onDismiss = { playlistTarget = null },
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(s.confirmDelete) },
            text = { Text(s.confirmDeleteBody) },
            confirmButton = {
                TextButton(onClick = { onDelete(target); deleteTarget = null }) {
                    Text(s.delete, color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text(s.cancel) } },
        )
    }

    previewImage?.let { img ->
        AlertDialog(
            onDismissRequest = { previewImage = null },
            title = { Text(img.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                AsyncImage(
                    model = if (img.filePath.isNotBlank()) java.io.File(img.filePath) else img.thumbnailUrl,
                    contentDescription = img.title,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(340.dp)
                        .clip(RoundedCornerShape(16.dp)),
                )
            },
            confirmButton = {
                Button(onClick = { onShare(img) }) {
                    Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(s.share)
                }
            },
            dismissButton = {
                TextButton(onClick = { previewImage = null }) { Text(s.close) }
            },
        )
    }
}

@Composable
private fun LibraryListRow(
    item: LocalMediaItem,
    onOpen: () -> Unit,
    onToggleFavorite: () -> Unit,
    onExtractAudio: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    val s = LocalAppStrings.current
    var menuOpen by remember { mutableStateOf(false) }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onOpen),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            ) {
                AsyncImage(
                    model = item.thumbnailUrl ?: R.drawable.img_music_vinyl,
                    contentDescription = item.title,
                    error = painterResource(R.drawable.img_music_vinyl),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                Icon(
                    imageVector = when (item.kind) {
                        MediaKind.VIDEO -> Icons.Rounded.Videocam
                        MediaKind.AUDIO -> Icons.Rounded.MusicNote
                        MediaKind.IMAGE -> Icons.Rounded.Image
                    },
                    contentDescription = null,
                    tint = androidx.compose.ui.graphics.Color.White,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(3.dp)
                        .size(14.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val meta = buildList {
                    add(item.format)
                    if (item.durationMs > 0L) add(Formatters.formatDurationMs(item.durationMs))
                    if (item.sizeBytes > 0L) add(Formatters.formatBytes(item.sizeBytes))
                }.joinToString(" • ")
                Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            IconButton(onClick = onToggleFavorite) {
                Icon(
                    imageVector = if (item.isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = s.favorites,
                    tint = if (item.isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Box {
                IconButton(onClick = { menuOpen = true }) { Icon(Icons.Rounded.MoreVert, contentDescription = s.details) }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    if (item.kind == MediaKind.VIDEO) {
                        DropdownMenuItem(
                            text = { Text(s.extractAudio) },
                            leadingIcon = { Icon(Icons.Rounded.GraphicEq, null) },
                            onClick = { menuOpen = false; onExtractAudio() },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(s.addToPlaylist) },
                        leadingIcon = { Icon(Icons.Rounded.PlaylistAdd, null) },
                        onClick = { menuOpen = false; onAddToPlaylist() },
                    )
                    DropdownMenuItem(
                        text = { Text(s.share) },
                        leadingIcon = { Icon(Icons.Rounded.Share, null) },
                        onClick = { menuOpen = false; onShare() },
                    )
                    DropdownMenuItem(
                        text = { Text(s.delete, color = MaterialTheme.colorScheme.error) },
                        leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = MaterialTheme.colorScheme.error) },
                        onClick = { menuOpen = false; onDelete() },
                    )
                }
            }
        }
    }
}

@Composable
private fun LibraryGridCard(
    item: LocalMediaItem,
    onOpen: () -> Unit,
    onToggleFavorite: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onOpen),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
    ) {
        Column {
            AsyncImage(
                model = item.thumbnailUrl ?: R.drawable.img_music_vinyl,
                contentDescription = item.title,
                error = painterResource(R.drawable.img_music_vinyl),
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 10f),
            )
            Row(
                modifier = Modifier.padding(start = 10.dp, end = 2.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(item.format, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val s = LocalAppStrings.current
                IconButton(onClick = onToggleFavorite) {
                    Icon(
                        imageVector = if (item.isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = s.favorites,
                        tint = if (item.isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}
