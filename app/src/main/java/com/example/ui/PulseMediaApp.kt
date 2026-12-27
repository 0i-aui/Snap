package com.example.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.i18n.LocalAppStrings
import com.example.core.i18n.stringsFor
import com.example.core.model.DownloadStatus
import com.example.core.model.LocalMediaItem
import com.example.core.model.MediaKind
import com.example.core.model.NavTab
import com.example.ui.components.AudioExtractionSheet
import com.example.ui.components.DownloadOptionsSheet
import com.example.ui.components.PasteUrlDialog
import com.example.ui.components.PersistentMiniPlayer
import com.example.ui.screens.DiscoverScreen
import com.example.ui.screens.DownloadsScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.MusicScreen
import com.example.ui.screens.NowPlayingModal
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.VideoPlayerScreen
import com.example.ui.theme.PulseMediaTheme
import com.example.ui.viewmodel.PulseMediaViewModel

private data class NavItemSpec(
    val tab: NavTab,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
)

@Composable
fun PulseMediaApp(
    viewModel: PulseMediaViewModel,
    isInPipMode: Boolean,
    onEnterPip: () -> Unit,
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val currentTab by viewModel.currentTab.collectAsStateWithLifecycle()
    val showSettings by viewModel.showSettings.collectAsStateWithLifecycle()
    val activeVideo by viewModel.activeVideo.collectAsStateWithLifecycle()
    val videoQueue by viewModel.videoQueue.collectAsStateWithLifecycle()
    val showNowPlaying by viewModel.showNowPlaying.collectAsStateWithLifecycle()

    val downloads by viewModel.downloads.collectAsStateWithLifecycle()
    val libraryItems by viewModel.libraryItems.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val searchHistory by viewModel.searchHistory.collectAsStateWithLifecycle()
    val browsingHistory by viewModel.browsingHistory.collectAsStateWithLifecycle()

    val trendingVideos by viewModel.trendingVideos.collectAsStateWithLifecycle()
    val musicPicks by viewModel.musicPicks.collectAsStateWithLifecycle()
    val discoverQuery by viewModel.discoverQuery.collectAsStateWithLifecycle()
    val searchResults by viewModel.searchResults.collectAsStateWithLifecycle()
    val searchKindFilter by viewModel.searchKindFilter.collectAsStateWithLifecycle()
    val selectedCategory by viewModel.selectedCategory.collectAsStateWithLifecycle()
    val canGoBack by viewModel.canGoBack.collectAsStateWithLifecycle()
    val canGoForward by viewModel.canGoForward.collectAsStateWithLifecycle()
    val clipboardUrl by viewModel.clipboardUrl.collectAsStateWithLifecycle()

    val inspectingItem by viewModel.inspectingItem.collectAsStateWithLifecycle()
    val inspectLoading by viewModel.inspectLoading.collectAsStateWithLifecycle()
    val inspectError by viewModel.inspectError.collectAsStateWithLifecycle()
    val extractTarget by viewModel.extractTarget.collectAsStateWithLifecycle()
    val conversionState by viewModel.conversionState.collectAsStateWithLifecycle()
    val showPasteUrlDialog by viewModel.showPasteUrlDialog.collectAsStateWithLifecycle()
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val storageInfo by viewModel.storageInfo.collectAsStateWithLifecycle()

    val strings = stringsFor(settings.language)
    val snackbarHostState = remember { SnackbarHostState() }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) {}

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        viewModel.events.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    val activeDownloadCount = downloads.count {
        it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED
    }

    PulseMediaTheme(
        themeMode = settings.themeMode,
        accentOption = settings.accentOption,
        isArabic = settings.language.isRtl,
    ) {
        CompositionLocalProvider(LocalAppStrings provides strings) {
            // Fullscreen video player overlays everything (and shrinks seamlessly in PiP)
            val currentVideo = activeVideo
            if (currentVideo != null) {
                VideoPlayerScreen(
                    video = currentVideo,
                    queue = videoQueue,
                    isInPipMode = isInPipMode,
                    defaultSpeed = settings.defaultPlaybackSpeed,
                    rememberPosition = settings.rememberPlaybackPosition,
                    defaultOrientation = settings.defaultOrientation,
                    onSelectVideo = { viewModel.openVideoPlayer(it, videoQueue) },
                    onSavePosition = viewModel::saveVideoPosition,
                    onEnterPip = onEnterPip,
                    onClose = viewModel::closeVideoPlayer,
                )
                return@CompositionLocalProvider
            }

            val navItems = listOf(
                NavItemSpec(NavTab.HOME, strings.navHome, Icons.Rounded.Home, Icons.Outlined.Home),
                NavItemSpec(NavTab.DISCOVER, strings.navDiscover, Icons.Rounded.Explore, Icons.Outlined.Explore),
                NavItemSpec(NavTab.MUSIC, strings.navMusic, Icons.Rounded.LibraryMusic, Icons.Outlined.LibraryMusic),
                NavItemSpec(NavTab.DOWNLOADS, strings.navDownloads, Icons.Rounded.Download, Icons.Outlined.Download),
                NavItemSpec(NavTab.LIBRARY, strings.navLibrary, Icons.Rounded.VideoLibrary, Icons.Outlined.VideoLibrary),
            )

            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val useRail = maxWidth >= 640.dp

                Scaffold(
                    contentWindowInsets = WindowInsets.safeDrawing,
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                    bottomBar = {
                        if (!useRail && !showSettings) {
                            Column {
                                PersistentMiniPlayer(
                                    playback = playbackState,
                                    onTogglePlay = { viewModel.playbackController.togglePlayPause() },
                                    onNext = { viewModel.playbackController.playNext() },
                                    onOpenFullPlayer = viewModel::openNowPlaying,
                                    onClose = { viewModel.playbackController.stop() },
                                )
                                NavigationBar(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                ) {
                                    navItems.forEach { spec ->
                                        val selected = currentTab == spec.tab
                                        NavigationBarItem(
                                            selected = selected,
                                            onClick = { viewModel.selectTab(spec.tab) },
                                            icon = {
                                                if (spec.tab == NavTab.DOWNLOADS && activeDownloadCount > 0) {
                                                    BadgedBox(badge = { Badge { Text("$activeDownloadCount") } }) {
                                                        Icon(
                                                            if (selected) spec.selectedIcon else spec.unselectedIcon,
                                                            contentDescription = spec.label,
                                                        )
                                                    }
                                                } else {
                                                    Icon(
                                                        if (selected) spec.selectedIcon else spec.unselectedIcon,
                                                        contentDescription = spec.label,
                                                    )
                                                }
                                            },
                                            label = { Text(spec.label, maxLines = 1) },
                                            modifier = Modifier.testTag("nav_${spec.tab.name.lowercase()}"),
                                        )
                                    }
                                }
                            }
                        }
                    },
                ) { innerPadding ->
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                    ) {
                        if (useRail && !showSettings) {
                            NavigationRail(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            ) {
                                navItems.forEach { spec ->
                                    val selected = currentTab == spec.tab
                                    NavigationRailItem(
                                        selected = selected,
                                        onClick = { viewModel.selectTab(spec.tab) },
                                        icon = {
                                            Icon(
                                                if (selected) spec.selectedIcon else spec.unselectedIcon,
                                                contentDescription = spec.label,
                                            )
                                        },
                                        label = { Text(spec.label) },
                                    )
                                }
                            }
                        }

                        Box(modifier = Modifier.weight(1f)) {
                            if (showSettings) {
                                SettingsScreen(
                                    settings = settings,
                                    storageInfo = storageInfo,
                                    onBack = viewModel::closeSettings,
                                    onThemeMode = viewModel::setThemeMode,
                                    onAccent = viewModel::setAccentOption,
                                    onLanguage = viewModel::setLanguage,
                                    onMaxConcurrent = viewModel::setMaxConcurrent,
                                    onWifiOnly = viewModel::setWifiOnly,
                                    onDownloadNotifications = viewModel::setDownloadNotifications,
                                    onDefaultFormat = viewModel::setDefaultFormat,
                                    onDefaultQuality = viewModel::setDefaultQuality,
                                    onAutoRetry = viewModel::setAutoRetry,
                                    onDefaultSpeed = viewModel::setDefaultSpeed,
                                    onRememberPosition = viewModel::setRememberPosition,
                                    onAutoPlayNext = viewModel::setAutoPlayNext,
                                    onBackgroundAudio = viewModel::setBackgroundAudio,
                                    onDefaultOrientation = viewModel::setDefaultOrientation,
                                    onClearCache = viewModel::clearTempCache,
                                )
                            } else {
                                Crossfade(targetState = currentTab, label = "tab_fade") { tab ->
                                    when (tab) {
                                        NavTab.HOME -> HomeScreen(
                                            trendingVideos = trendingVideos,
                                            musicPicks = musicPicks,
                                            downloads = downloads,
                                            recentViewed = browsingHistory,
                                            selectedCategory = selectedCategory,
                                            clipboardUrl = clipboardUrl,
                                            onSearchBarClick = { viewModel.selectTab(NavTab.DISCOVER) },
                                            onPasteUrlClick = viewModel::openPasteUrlDialog,
                                            onInspectClipboard = {
                                                clipboardUrl?.let { viewModel.inspectUrl(it) }
                                                viewModel.dismissClipboardBanner()
                                            },
                                            onDismissClipboard = viewModel::dismissClipboardBanner,
                                            onCategoryClick = { viewModel.loadHomeCatalog(it) },
                                            onItemClick = viewModel::inspectItem,
                                            onInspectUrl = viewModel::inspectUrl,
                                            onRetryCatalog = { viewModel.loadHomeCatalog(selectedCategory) },
                                            onOpenDownloads = { viewModel.selectTab(NavTab.DOWNLOADS) },
                                            onOpenDiscover = { viewModel.selectTab(NavTab.DISCOVER) },
                                            onOpenMusic = { viewModel.selectTab(NavTab.MUSIC) },
                                            onOpenSettings = viewModel::openSettings,
                                        )
                                        NavTab.DISCOVER -> DiscoverScreen(
                                            query = discoverQuery,
                                            kindFilter = searchKindFilter,
                                            searchResults = searchResults,
                                            searchHistory = searchHistory,
                                            browsingHistory = browsingHistory,
                                            providers = viewModel.supportedProviders,
                                            canGoBack = canGoBack,
                                            canGoForward = canGoForward,
                                            onQueryChange = viewModel::updateDiscoverQuery,
                                            onSubmitQuery = { viewModel.performDiscoverSearch(it) },
                                            onKindFilterChange = viewModel::setSearchKindFilter,
                                            onBackNav = viewModel::navigateBackUrl,
                                            onForwardNav = viewModel::navigateForwardUrl,
                                            onReloadNav = viewModel::reloadCurrentUrl,
                                            onDeleteSearch = viewModel::deleteSearchEntry,
                                            onClearSearchHistory = viewModel::clearSearchHistory,
                                            onClearBrowsingHistory = viewModel::clearBrowsingHistory,
                                            onItemClick = viewModel::inspectItem,
                                            onInspectUrl = viewModel::inspectUrl,
                                        )
                                        NavTab.MUSIC -> MusicScreen(
                                            localItems = libraryItems,
                                            openMusicPicks = musicPicks,
                                            playback = playbackState,
                                            onPlayTrack = { track, q -> viewModel.playbackController.playTrack(track, q) },
                                            onToggleFavorite = viewModel::toggleFavorite,
                                            onDiscoverMusic = {
                                                viewModel.setSearchKindFilter(MediaKind.AUDIO)
                                                viewModel.performDiscoverSearch("ambient music")
                                            },
                                            onInspectRemoteItem = viewModel::inspectItem,
                                        )
                                        NavTab.DOWNLOADS -> DownloadsScreen(
                                            downloads = downloads,
                                            onPasteUrl = viewModel::openPasteUrlDialog,
                                            onPause = viewModel::pauseDownload,
                                            onResume = viewModel::resumeDownload,
                                            onCancel = viewModel::cancelDownload,
                                            onDelete = viewModel::deleteDownload,
                                            onOpen = { task ->
                                                val local = LocalMediaItem(
                                                    id = "dl_${task.id}",
                                                    title = task.title,
                                                    artist = task.sourceName,
                                                    album = "Downloads",
                                                    filePath = task.localPath,
                                                    contentUri = null,
                                                    thumbnailUrl = task.thumbnailUrl,
                                                    sourceName = task.sourceName,
                                                    mimeType = task.mimeType,
                                                    format = task.format,
                                                    resolution = task.resolution,
                                                    sizeBytes = task.totalBytes,
                                                    durationMs = task.durationSec * 1000L,
                                                    kind = task.kind,
                                                    isFavorite = false,
                                                    lastPlayedAt = 0L,
                                                    playbackPositionMs = 0L,
                                                    addedAt = task.createdAt,
                                                    sha256Checksum = task.sha256Checksum,
                                                )
                                                if (task.kind == MediaKind.VIDEO) {
                                                    viewModel.openVideoPlayer(local)
                                                } else {
                                                    viewModel.playbackController.playTrack(local)
                                                }
                                            },
                                            onShare = { task ->
                                                val local = LocalMediaItem(
                                                    id = "dl_${task.id}",
                                                    title = task.title,
                                                    artist = task.sourceName,
                                                    album = "Downloads",
                                                    filePath = task.localPath,
                                                    contentUri = null,
                                                    thumbnailUrl = task.thumbnailUrl,
                                                    sourceName = task.sourceName,
                                                    mimeType = task.mimeType,
                                                    format = task.format,
                                                    resolution = task.resolution,
                                                    sizeBytes = task.totalBytes,
                                                    durationMs = task.durationSec * 1000L,
                                                    kind = task.kind,
                                                    isFavorite = false,
                                                    lastPlayedAt = 0L,
                                                    playbackPositionMs = 0L,
                                                    addedAt = task.createdAt,
                                                    sha256Checksum = task.sha256Checksum,
                                                )
                                                viewModel.shareMediaItem(local)
                                            },
                                            onExtractAudio = { task ->
                                                val local = LocalMediaItem(
                                                    id = "dl_${task.id}",
                                                    title = task.title,
                                                    artist = task.sourceName,
                                                    album = "Downloads",
                                                    filePath = task.localPath,
                                                    contentUri = null,
                                                    thumbnailUrl = task.thumbnailUrl,
                                                    sourceName = task.sourceName,
                                                    mimeType = task.mimeType,
                                                    format = task.format,
                                                    resolution = task.resolution,
                                                    sizeBytes = task.totalBytes,
                                                    durationMs = task.durationSec * 1000L,
                                                    kind = task.kind,
                                                    isFavorite = false,
                                                    lastPlayedAt = 0L,
                                                    playbackPositionMs = 0L,
                                                    addedAt = task.createdAt,
                                                    sha256Checksum = task.sha256Checksum,
                                                )
                                                viewModel.openExtractSheet(local)
                                            },
                                        )
                                        NavTab.LIBRARY -> LibraryScreen(
                                            items = libraryItems,
                                            playlists = playlists,
                                            onOpenVideo = { vid, q -> viewModel.openVideoPlayer(vid, q) },
                                            onPlayAudio = { tr, q -> viewModel.playbackController.playTrack(tr, q) },
                                            onToggleFavorite = viewModel::toggleFavorite,
                                            onExtractAudio = viewModel::openExtractSheet,
                                            onShare = viewModel::shareMediaItem,
                                            onDelete = viewModel::deleteLibraryItem,
                                            onImportUri = viewModel::importLocalUri,
                                            onCreatePlaylist = viewModel::createPlaylist,
                                            onAddTrackToPlaylist = viewModel::addTrackToPlaylist,
                                            onDeletePlaylist = viewModel::deletePlaylist,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Download Options Sheet
                inspectingItem?.let { item ->
                    DownloadOptionsSheet(
                        item = item,
                        isLoading = inspectLoading,
                        error = inspectError,
                        onStartDownload = { fmt -> viewModel.startDownload(item, fmt) },
                        onRetry = { viewModel.inspectItem(item) },
                        onDismiss = viewModel::dismissInspectSheet,
                    )
                }

                // Paste URL Dialog
                if (showPasteUrlDialog) {
                    PasteUrlDialog(
                        onInspect = { url -> viewModel.inspectUrl(url) },
                        onDismiss = viewModel::closePasteUrlDialog,
                    )
                }

                // Audio Extraction Sheet
                extractTarget?.let { target ->
                    AudioExtractionSheet(
                        target = target,
                        state = conversionState,
                        supportedBitrates = viewModel.audioExtractor.supportedBitratesKbps,
                        onStart = { kbps, preserve -> viewModel.startAudioExtraction(target, kbps, preserve) },
                        onCancel = viewModel::cancelAudioExtraction,
                        onDismiss = viewModel::dismissExtractSheet,
                    )
                }

                // Full Now Playing Audio Modal
                if (showNowPlaying && playbackState.currentTrack != null) {
                    NowPlayingModal(
                        playback = playbackState,
                        onTogglePlay = { viewModel.playbackController.togglePlayPause() },
                        onNext = { viewModel.playbackController.playNext() },
                        onPrev = { viewModel.playbackController.playPrevious() },
                        onSeek = { viewModel.playbackController.seekTo(it) },
                        onToggleShuffle = { viewModel.playbackController.toggleShuffle() },
                        onCycleRepeat = { viewModel.playbackController.cycleRepeat() },
                        onSpeedChange = { viewModel.playbackController.setSpeed(it) },
                        onSelectQueueTrack = { viewModel.playbackController.playTrack(it, playbackState.queue) },
                        onRemoveFromQueue = { viewModel.playbackController.removeFromQueue(it) },
                        onDismiss = viewModel::closeNowPlaying,
                    )
                }
            }
        }
    }
}
