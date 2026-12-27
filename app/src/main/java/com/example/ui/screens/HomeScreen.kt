package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.LinearProgressIndicator
import com.example.R
import com.example.core.i18n.LocalAppStrings
import com.example.core.model.DownloadStatus
import com.example.core.model.DownloadTask
import com.example.core.model.MediaItem
import com.example.core.model.UiState
import com.example.data.database.BrowsingHistoryEntity
import com.example.ui.components.ClipboardDetectedBanner
import com.example.ui.components.ErrorStateCard
import com.example.ui.components.LoadingStateBox
import com.example.ui.components.RemoteMediaCard
import com.example.ui.components.SectionHeader

private data class QuickSourceShortcut(
    val labelKey: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val action: QuickSourceAction,
)

private enum class QuickSourceAction { PASTE_URL, ARCHIVE_VIDEO, ARCHIVE_MUSIC, SCIENCE, ANIMATION, PODCASTS }

private val HOME_CATEGORY_KEYS = listOf("All", "Science", "Animation", "Classic", "Tech", "Music", "Classical", "Podcasts")

@Composable
fun HomeScreen(
    trendingVideos: UiState<List<MediaItem>>,
    musicPicks: UiState<List<MediaItem>>,
    downloads: List<DownloadTask>,
    recentViewed: List<BrowsingHistoryEntity>,
    selectedCategory: String?,
    clipboardUrl: String?,
    onSearchBarClick: () -> Unit,
    onPasteUrlClick: () -> Unit,
    onInspectClipboard: () -> Unit,
    onDismissClipboard: () -> Unit,
    onCategoryClick: (String?) -> Unit,
    onItemClick: (MediaItem) -> Unit,
    onInspectUrl: (String) -> Unit,
    onRetryCatalog: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenDiscover: () -> Unit,
    onOpenMusic: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val s = LocalAppStrings.current
    val activeCount = downloads.count { it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED }
    val doneCount = downloads.count { it.status == DownloadStatus.COMPLETED }
    val heroPreviewPainter = if (LocalInspectionMode.current) painterResource(R.drawable.img_hero_discover) else null

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 110.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        // Top App Bar
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 8.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(
                                Brush.linearGradient(
                                    listOf(
                                        MaterialTheme.colorScheme.primary,
                                        MaterialTheme.colorScheme.secondary,
                                    )
                                )
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = s.appName,
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onPasteUrlClick,
                        modifier = Modifier.testTag("home_paste_url_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Link,
                            contentDescription = s.pasteUrlAction,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.testTag("home_settings_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = s.settings,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        // Interactive SnapTube-style Search & Paste Link Bar
        item {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .clickable(onClick = onSearchBarClick)
                    .testTag("home_search_bar"),
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = s.searchPlaceholder,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onPasteUrlClick) {
                        Icon(
                            imageVector = Icons.Rounded.Link,
                            contentDescription = s.pasteUrlAction,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }

        // Clipboard detection banner
        item {
            AnimatedVisibility(visible = clipboardUrl != null) {
                clipboardUrl?.let { url ->
                    ClipboardDetectedBanner(
                        url = url,
                        onInspect = onInspectClipboard,
                        onDismiss = onDismissClipboard,
                    )
                }
            }
        }

        // Atmospheric Hero Banner
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .height(178.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .clickable(onClick = onPasteUrlClick),
            ) {
                AsyncImage(
                    model = R.drawable.img_hero_discover,
                    contentDescription = s.homeHeroTitle,
                    placeholder = heroPreviewPainter,
                    error = heroPreviewPainter,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.horizontalGradient(
                                0.0f to Color(0xEE0A0D14),
                                0.6f to Color(0xA60A0D14),
                                1.0f to Color(0x330A0D14),
                            )
                        )
                )
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(20.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(12.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = s.homeHeroBadge,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                            )
                        }
                    }

                    Column {
                        Text(
                            text = s.homeHeroTitle,
                            style = MaterialTheme.typography.headlineSmall,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = s.homeHeroSubtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFD7DFEF),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = onPasteUrlClick,
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(s.pasteUrlAction, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }

        // Quick Sources Shortcuts (SnapTube-inspired)
        item {
            val shortcuts = listOf(
                QuickSourceShortcut(s.pasteUrlAction, Icons.Rounded.Link, QuickSourceAction.PASTE_URL),
                QuickSourceShortcut(s.videos, Icons.Rounded.Movie, QuickSourceAction.ARCHIVE_VIDEO),
                QuickSourceShortcut(s.music, Icons.Rounded.Audiotrack, QuickSourceAction.ARCHIVE_MUSIC),
                QuickSourceShortcut(s.catScience, Icons.Rounded.Public, QuickSourceAction.SCIENCE),
                QuickSourceShortcut(s.catAnimation, Icons.Rounded.AutoAwesome, QuickSourceAction.ANIMATION),
                QuickSourceShortcut(s.images, Icons.Rounded.Image, QuickSourceAction.PASTE_URL),
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionHeader(title = s.platformShortcuts)
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    items(shortcuts) { sc ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .clickable {
                                    when (sc.action) {
                                        QuickSourceAction.PASTE_URL -> onPasteUrlClick()
                                        QuickSourceAction.ARCHIVE_VIDEO -> onOpenDiscover()
                                        QuickSourceAction.ARCHIVE_MUSIC -> onOpenMusic()
                                        QuickSourceAction.SCIENCE -> onCategoryClick("Science")
                                        QuickSourceAction.ANIMATION -> onCategoryClick("Animation")
                                        QuickSourceAction.PODCASTS -> onCategoryClick("Podcasts")
                                    }
                                }
                                .padding(horizontal = 4.dp, vertical = 4.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(54.dp)
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(MaterialTheme.colorScheme.secondaryContainer),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = sc.icon,
                                    contentDescription = sc.labelKey,
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = sc.labelKey,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onBackground,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }

        // Quick Downloads Status Strip (with live progress when active)
        item {
            val activeDownload = downloads.firstOrNull { it.status == DownloadStatus.DOWNLOADING }
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .clickable(onClick = onOpenDownloads)
                    .testTag("home_quick_downloads"),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primaryContainer),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Download,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = activeDownload?.title ?: s.quickDownloads,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "$activeCount ${s.activeCount} • $doneCount ${s.completedCount}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = s.seeAll,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (activeDownload != null) {
                        LinearProgressIndicator(
                            progress = { activeDownload.progress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant,
                        )
                    }
                }
            }
        }

        // Instant Share Floating Window Tip
        item {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.25f)),
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.tertiary.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Share,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = s.shareOverlayTipTitle,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = s.shareOverlayTipBody,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        // Localized Categories
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionHeader(title = s.popularCategories)
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(HOME_CATEGORY_KEYS) { catKey ->
                        val isAll = catKey == "All"
                        val selected = (isAll && selectedCategory == null) || selectedCategory == catKey
                        val label = when (catKey) {
                            "All" -> s.catAll
                            "Science" -> s.catScience
                            "Animation" -> s.catAnimation
                            "Classic" -> s.catClassic
                            "Tech" -> s.catTech
                            "Music" -> s.catMusic
                            "Classical" -> s.catClassical
                            "Podcasts" -> s.catPodcasts
                            else -> catKey
                        }
                        FilterChip(
                            selected = selected,
                            onClick = { onCategoryClick(if (isAll) null else catKey) },
                            label = { Text(label) },
                            shape = RoundedCornerShape(14.dp),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            ),
                        )
                    }
                }
            }
        }

        // Trending Open Videos
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionHeader(
                    title = s.trendingVideos,
                    actionLabel = s.seeAll,
                    onAction = onOpenDiscover,
                )
                when (trendingVideos) {
                    is UiState.Loading -> LoadingStateBox(s.loadingCatalog)
                    is UiState.Error -> ErrorStateCard(message = trendingVideos.message, onRetry = onRetryCatalog)
                    is UiState.Success -> {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            items(trendingVideos.data, key = { it.id }) { item ->
                                RemoteMediaCard(
                                    item = item,
                                    onClick = { onItemClick(item) },
                                    onDownload = { onItemClick(item) },
                                    compact = true,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Open Music Picks
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionHeader(
                    title = s.musicRecommendations,
                    actionLabel = s.seeAll,
                    onAction = onOpenMusic,
                )
                when (musicPicks) {
                    is UiState.Loading -> LoadingStateBox(s.loadingCatalog)
                    is UiState.Error -> ErrorStateCard(message = musicPicks.message, onRetry = onRetryCatalog)
                    is UiState.Success -> {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            items(musicPicks.data, key = { it.id }) { item ->
                                RemoteMediaCard(
                                    item = item,
                                    onClick = { onItemClick(item) },
                                    onDownload = { onItemClick(item) },
                                    compact = true,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Recently Viewed
        if (recentViewed.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionHeader(title = s.recentlyViewed)
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(recentViewed.take(8), key = { it.url }) { entry ->
                            Surface(
                                modifier = Modifier
                                    .width(200.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable { onInspectUrl(entry.url) },
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.History,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            entry.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            entry.sourceName,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Transparent source footer note
        item {
            Text(
                text = s.openCatalogNotice,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp),
            )
        }
    }
}
