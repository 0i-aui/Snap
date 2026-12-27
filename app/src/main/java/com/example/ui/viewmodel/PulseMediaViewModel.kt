package com.example.ui.viewmodel

import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.model.AccentOption
import com.example.core.model.AppSettings
import com.example.core.model.ConversionState
import com.example.core.model.DownloadTask
import com.example.core.model.LanguageOption
import com.example.core.model.LocalMediaItem
import com.example.core.model.MediaFormatOption
import com.example.core.model.MediaItem
import com.example.core.model.MediaKind
import com.example.core.model.NavTab
import com.example.core.model.PlaybackState
import com.example.core.model.PlayerOrientation
import com.example.core.model.PlaylistWithCount
import com.example.core.model.ProviderInfo
import com.example.core.model.StorageInfo
import com.example.core.model.ThemeMode
import com.example.core.model.UiState
import com.example.core.util.Formatters
import com.example.data.database.AppDatabase
import com.example.data.database.BrowsingHistoryEntity
import com.example.data.database.MediaRepository
import com.example.data.engine.AudioExtractor
import com.example.data.engine.StorageManager
import com.example.data.network.DownloadEngine
import com.example.data.provider.ProviderRegistry
import com.example.media.PlaybackBridge
import com.example.media.PlaybackController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class PulseMediaViewModel(application: Application) : AndroidViewModel(application) {
    private val db = AppDatabase.getInstance(application)
    val repository = MediaRepository(db)
    private val providers = ProviderRegistry()
    val storageManager = StorageManager(application)
    val audioExtractor = AudioExtractor(application, repository)

    private var cachedSettings = AppSettings()

    val downloadEngine = DownloadEngine(
        context = application,
        repository = repository,
        settingsProvider = { cachedSettings },
    )

    val playbackController = PlaybackController(
        context = application,
        repository = repository,
        settingsProvider = { cachedSettings },
    )

    val settings: StateFlow<AppSettings> = repository.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    val downloads: StateFlow<List<DownloadTask>> = repository.downloads
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val libraryItems: StateFlow<List<LocalMediaItem>> = repository.libraryItems
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val playlists: StateFlow<List<PlaylistWithCount>> = repository.playlists
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val searchHistory: StateFlow<List<String>> = repository.searchHistory
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val browsingHistory: StateFlow<List<BrowsingHistoryEntity>> = repository.browsingHistory
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val playbackState: StateFlow<PlaybackState> = playbackController.state
    val conversionState: StateFlow<ConversionState> = audioExtractor.state

    val supportedProviders: List<ProviderInfo> = providers.providerInfos

    // Navigation & overlays
    private val _currentTab = MutableStateFlow(NavTab.HOME)
    val currentTab: StateFlow<NavTab> = _currentTab.asStateFlow()

    private val _showSettings = MutableStateFlow(false)
    val showSettings: StateFlow<Boolean> = _showSettings.asStateFlow()

    private val _activeVideo = MutableStateFlow<LocalMediaItem?>(null)
    val activeVideo: StateFlow<LocalMediaItem?> = _activeVideo.asStateFlow()

    private val _videoQueue = MutableStateFlow<List<LocalMediaItem>>(emptyList())
    val videoQueue: StateFlow<List<LocalMediaItem>> = _videoQueue.asStateFlow()

    private val _showNowPlaying = MutableStateFlow(false)
    val showNowPlaying: StateFlow<Boolean> = _showNowPlaying.asStateFlow()

    // Catalog & search
    private val _trendingVideos = MutableStateFlow<UiState<List<MediaItem>>>(UiState.Loading)
    val trendingVideos: StateFlow<UiState<List<MediaItem>>> = _trendingVideos.asStateFlow()

    private val _musicPicks = MutableStateFlow<UiState<List<MediaItem>>>(UiState.Loading)
    val musicPicks: StateFlow<UiState<List<MediaItem>>> = _musicPicks.asStateFlow()

    private val _discoverQuery = MutableStateFlow("")
    val discoverQuery: StateFlow<String> = _discoverQuery.asStateFlow()

    private val _selectedCategory = MutableStateFlow<String?>(null)
    val selectedCategory: StateFlow<String?> = _selectedCategory.asStateFlow()

    private val _searchResults = MutableStateFlow<UiState<List<MediaItem>>>(UiState.Success(emptyList()))
    val searchResults: StateFlow<UiState<List<MediaItem>>> = _searchResults.asStateFlow()

    private val _searchKindFilter = MutableStateFlow<MediaKind?>(null)
    val searchKindFilter: StateFlow<MediaKind?> = _searchKindFilter.asStateFlow()

    // Browser-like navigation stack for Discover URL inspector
    private val urlBackStack = mutableListOf<String>()
    private val urlForwardStack = mutableListOf<String>()
    private val _canGoBack = MutableStateFlow(false)
    val canGoBack: StateFlow<Boolean> = _canGoBack.asStateFlow()
    private val _canGoForward = MutableStateFlow(false)
    val canGoForward: StateFlow<Boolean> = _canGoForward.asStateFlow()

    // Clipboard link detection
    private val _clipboardUrl = MutableStateFlow<String?>(null)
    val clipboardUrl: StateFlow<String?> = _clipboardUrl.asStateFlow()
    private var lastDismissedClipboardUrl: String? = null

    // Download options sheet
    private val _inspectingItem = MutableStateFlow<MediaItem?>(null)
    val inspectingItem: StateFlow<MediaItem?> = _inspectingItem.asStateFlow()
    private val _inspectLoading = MutableStateFlow(false)
    val inspectLoading: StateFlow<Boolean> = _inspectLoading.asStateFlow()
    private val _inspectError = MutableStateFlow<String?>(null)
    val inspectError: StateFlow<String?> = _inspectError.asStateFlow()

    // Audio extraction sheet target
    private val _extractTarget = MutableStateFlow<LocalMediaItem?>(null)
    val extractTarget: StateFlow<LocalMediaItem?> = _extractTarget.asStateFlow()

    // Paste URL dialog
    private val _showPasteUrlDialog = MutableStateFlow(false)
    val showPasteUrlDialog: StateFlow<Boolean> = _showPasteUrlDialog.asStateFlow()

    // Storage info
    private val _storageInfo = MutableStateFlow(StorageInfo())
    val storageInfo: StateFlow<StorageInfo> = _storageInfo.asStateFlow()

    // Snackbar messages
    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val events = _events.asSharedFlow()

    init {
        viewModelScope.launch {
            settings.collect { cachedSettings = it }
        }
        viewModelScope.launch(Dispatchers.IO) {
            repository.recoverInterruptedDownloads()
            refreshStorageInfo()
        }
        PlaybackBridge.onTogglePlayPause = { playbackController.togglePlayPause() }
        PlaybackBridge.onNext = { playbackController.playNext() }
        PlaybackBridge.onPrevious = { playbackController.playPrevious() }

        loadHomeCatalog()
    }

    fun selectTab(tab: NavTab) {
        _currentTab.value = tab
        _showSettings.value = false
    }

    fun openSettings() {
        refreshStorageInfo()
        _showSettings.value = true
    }

    fun closeSettings() {
        _showSettings.value = false
    }

    fun openVideoPlayer(item: LocalMediaItem, queue: List<LocalMediaItem> = emptyList()) {
        // Pause background audio when switching to video
        if (playbackState.value.isPlaying) {
            playbackController.pause()
        }
        _videoQueue.value = queue.ifEmpty { listOf(item) }
        _activeVideo.value = item
        viewModelScope.launch(Dispatchers.IO) {
            repository.markPlayed(item.id)
        }
    }

    fun closeVideoPlayer() {
        _activeVideo.value = null
    }

    fun saveVideoPosition(id: String, posMs: Long, durationMs: Long) {
        if (!cachedSettings.rememberPlaybackPosition) return
        viewModelScope.launch(Dispatchers.IO) {
            repository.updatePlaybackPosition(id, posMs)
            if (durationMs > 0L) repository.updateDurationIfMissing(id, durationMs)
        }
    }

    fun openNowPlaying() {
        _showNowPlaying.value = true
    }

    fun closeNowPlaying() {
        _showNowPlaying.value = false
    }

    fun openPasteUrlDialog() {
        _showPasteUrlDialog.value = true
    }

    fun closePasteUrlDialog() {
        _showPasteUrlDialog.value = false
    }

    fun loadHomeCatalog(category: String? = null) {
        _selectedCategory.value = category
        _trendingVideos.value = UiState.Loading
        _musicPicks.value = UiState.Loading

        viewModelScope.launch {
            providers.internetArchive.fetchTrending(MediaKind.VIDEO, category = category, limit = 12)
                .onSuccess { list -> _trendingVideos.value = UiState.Success(list) }
                .onFailure { e -> _trendingVideos.value = UiState.Error(e.message ?: "Failed to load videos.") }
        }
        viewModelScope.launch {
            providers.internetArchive.fetchTrending(MediaKind.AUDIO, category = category, limit = 12)
                .onSuccess { list -> _musicPicks.value = UiState.Success(list) }
                .onFailure { e -> _musicPicks.value = UiState.Error(e.message ?: "Failed to load audio.") }
        }
    }

    fun updateDiscoverQuery(q: String) {
        _discoverQuery.value = q
    }

    fun setSearchKindFilter(kind: MediaKind?) {
        _searchKindFilter.value = kind
        if (_discoverQuery.value.isNotBlank()) {
            performDiscoverSearch(_discoverQuery.value, recordNav = false)
        }
    }

    fun performDiscoverSearch(rawInput: String, recordNav: Boolean = true) {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return
        _discoverQuery.value = trimmed
        _currentTab.value = NavTab.DISCOVER

        val normalized = Formatters.normalizeUrl(trimmed)
        if (Formatters.isValidMediaUrl(normalized)) {
            if (recordNav) pushUrlHistory(normalized)
            inspectUrl(normalized)
            return
        }

        _searchResults.value = UiState.Loading
        viewModelScope.launch {
            repository.recordSearch(trimmed)
            providers.internetArchive.search(trimmed, kind = _searchKindFilter.value, limit = 24)
                .onSuccess { items -> _searchResults.value = UiState.Success(items) }
                .onFailure { e -> _searchResults.value = UiState.Error(e.message ?: "Search failed.") }
        }
    }

    fun navigateBackUrl() {
        if (urlBackStack.size <= 1) return
        val current = urlBackStack.removeAt(urlBackStack.lastIndex)
        urlForwardStack.add(current)
        syncNavFlags()
        inspectUrl(urlBackStack.last())
    }

    fun navigateForwardUrl() {
        if (urlForwardStack.isEmpty()) return
        val next = urlForwardStack.removeAt(urlForwardStack.lastIndex)
        urlBackStack.add(next)
        syncNavFlags()
        inspectUrl(next)
    }

    fun reloadCurrentUrl() {
        urlBackStack.lastOrNull()?.let { inspectUrl(it) }
    }

    private fun pushUrlHistory(url: String) {
        if (urlBackStack.lastOrNull() != url) {
            urlBackStack.add(url)
            urlForwardStack.clear()
            syncNavFlags()
        }
    }

    private fun syncNavFlags() {
        _canGoBack.value = urlBackStack.size > 1
        _canGoForward.value = urlForwardStack.isNotEmpty()
    }

    fun inspectItem(item: MediaItem) {
        _inspectingItem.value = item
        _inspectError.value = null
        _inspectLoading.value = item.formats.isEmpty()

        viewModelScope.launch(Dispatchers.IO) {
            repository.recordBrowsing(item.pageUrl, item.title, item.sourceName, item.thumbnailUrl)
        }

        if (item.formats.isEmpty()) {
            viewModelScope.launch {
                providers.hydrateItem(item)
                    .onSuccess { hydrated ->
                        _inspectingItem.value = hydrated
                        _inspectLoading.value = false
                    }
                    .onFailure { e ->
                        _inspectError.value = e.message ?: "Failed to inspect formats."
                        _inspectLoading.value = false
                    }
            }
        }
    }

    fun inspectUrl(rawUrl: String) {
        val normalized = Formatters.normalizeUrl(rawUrl)
        if (!Formatters.isValidMediaUrl(normalized)) {
            emitMessage("Please enter a valid HTTPS or HTTP media URL.")
            return
        }
        _inspectLoading.value = true
        _inspectError.value = null
        _inspectingItem.value = MediaItem(
            id = "temp_${normalized.hashCode()}",
            title = normalized.substringAfterLast('/').ifBlank { normalized },
            sourceName = "Checking...",
            sourceId = "direct",
            pageUrl = normalized,
            thumbnailUrl = null,
            durationSec = null,
            qualityLabel = null,
            kind = MediaKind.VIDEO,
        )

        viewModelScope.launch {
            providers.resolveAnyUrl(normalized)
                .onSuccess { item ->
                    _inspectingItem.value = item
                    _inspectLoading.value = false
                    repository.recordBrowsing(item.pageUrl, item.title, item.sourceName, item.thumbnailUrl)
                }
                .onFailure { e ->
                    _inspectError.value = e.message ?: "Could not inspect URL."
                    _inspectLoading.value = false
                }
        }
    }

    fun dismissInspectSheet() {
        _inspectingItem.value = null
        _inspectError.value = null
        _inspectLoading.value = false
    }

    fun startDownload(item: MediaItem, format: MediaFormatOption) {
        viewModelScope.launch {
            downloadEngine.enqueue(item, format)
                .onSuccess {
                    dismissInspectSheet()
                    _currentTab.value = NavTab.DOWNLOADS
                    emitMessage("Download queued: ${item.title}")
                }
                .onFailure { e ->
                    emitMessage(e.message ?: "Could not start download.")
                }
        }
    }

    fun pauseDownload(id: String) = viewModelScope.launch { downloadEngine.pause(id) }
    fun resumeDownload(id: String) = viewModelScope.launch { downloadEngine.resume(id) }
    fun cancelDownload(id: String) = viewModelScope.launch { downloadEngine.cancel(id) }
    fun deleteDownload(id: String) = viewModelScope.launch {
        downloadEngine.delete(id)
        refreshStorageInfo()
    }

    fun openExtractSheet(item: LocalMediaItem) {
        _extractTarget.value = item
    }

    fun dismissExtractSheet() {
        _extractTarget.value = null
        if (!conversionState.value.isRunning) {
            audioExtractor.reset()
        }
    }

    fun startAudioExtraction(item: LocalMediaItem, bitrateKbps: Int, preserveOriginal: Boolean) {
        audioExtractor.startExtraction(item, bitrateKbps, preserveOriginal)
    }

    fun cancelAudioExtraction() {
        audioExtractor.cancel()
    }

    fun toggleFavorite(item: LocalMediaItem) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.setFavorite(item.id, !item.isFavorite)
            emitMessage(if (!item.isFavorite) "Added to Favorites" else "Removed from Favorites")
        }
    }

    fun deleteLibraryItem(item: LocalMediaItem) {
        viewModelScope.launch(Dispatchers.IO) {
            if (playbackState.value.currentTrack?.id == item.id) {
                playbackController.stop()
            }
            if (item.filePath.isNotBlank()) {
                runCatching { java.io.File(item.filePath).delete() }
            }
            repository.deleteLibraryItem(item.id)
            refreshStorageInfo()
        }
    }

    fun importLocalUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val item = storageManager.importFromSafUri(uri)
            if (item != null) {
                repository.upsertLibraryItem(item)
                emitMessage("Imported: ${item.title}")
            } else {
                emitMessage("Could not read selected file.")
            }
        }
    }

    fun createPlaylist(name: String) {
        if (name.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            repository.createPlaylist(name)
            emitMessage("Playlist created: $name")
        }
    }

    fun addTrackToPlaylist(playlistId: Long, mediaId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.addTrackToPlaylist(playlistId, mediaId)
            emitMessage("Added to playlist")
        }
    }

    fun deletePlaylist(playlistId: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.deletePlaylist(playlistId)
        }
    }

    fun deleteSearchEntry(q: String) = viewModelScope.launch(Dispatchers.IO) { repository.deleteSearch(q) }
    fun clearSearchHistory() = viewModelScope.launch(Dispatchers.IO) { repository.clearSearchHistory() }
    fun clearBrowsingHistory() = viewModelScope.launch(Dispatchers.IO) { repository.clearBrowsingHistory() }

    fun checkClipboardForUrl() {
        val cm = getApplication<Application>().getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val text = cm?.primaryClip?.getItemAt(0)?.coerceToText(getApplication())?.toString()
        val found = Formatters.extractFirstUrl(text)
        if (found != null && found != lastDismissedClipboardUrl && Formatters.isValidMediaUrl(found)) {
            _clipboardUrl.value = found
        }
    }

    fun dismissClipboardBanner() {
        lastDismissedClipboardUrl = _clipboardUrl.value
        _clipboardUrl.value = null
    }

    fun handleIncomingShareText(sharedText: String?) {
        val found = Formatters.extractFirstUrl(sharedText) ?: return
        if (Formatters.isValidMediaUrl(found)) {
            _currentTab.value = NavTab.DISCOVER
            pushUrlHistory(found)
            inspectUrl(found)
        }
    }

    // Settings updates
    fun setThemeMode(mode: ThemeMode) = savePref("theme_mode", mode.key)
    fun setAccentOption(accent: AccentOption) = savePref("accent", accent.key)
    fun setLanguage(lang: LanguageOption) = savePref("language", lang.code)
    fun setMaxConcurrent(value: Int) = savePref("max_concurrent", value.coerceIn(1, 4).toString())
    fun setWifiOnly(enabled: Boolean) = savePref("wifi_only", enabled.toString())
    fun setDownloadNotifications(enabled: Boolean) = savePref("download_notifications", enabled.toString())
    fun setDefaultFormat(fmt: String) = savePref("default_format", fmt)
    fun setDefaultQuality(quality: String) = savePref("default_quality", quality)
    fun setAutoRetry(count: Int) = savePref("auto_retry", count.coerceIn(0, 5).toString())
    fun setDefaultSpeed(speed: Float) = savePref("default_speed", speed.toString())
    fun setRememberPosition(enabled: Boolean) = savePref("remember_position", enabled.toString())
    fun setAutoPlayNext(enabled: Boolean) = savePref("auto_play_next", enabled.toString())
    fun setBackgroundAudio(enabled: Boolean) = savePref("background_audio", enabled.toString())
    fun setDefaultOrientation(orientation: PlayerOrientation) = savePref("default_orientation", orientation.key)

    private fun savePref(key: String, value: String) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.setPref(key, value)
        }
    }

    fun refreshStorageInfo() {
        viewModelScope.launch(Dispatchers.IO) {
            _storageInfo.value = storageManager.getStorageInfo()
        }
    }

    fun clearTempCache() {
        viewModelScope.launch(Dispatchers.IO) {
            val cleared = storageManager.clearTempCache()
            refreshStorageInfo()
            emitMessage("Cleared ${Formatters.formatBytes(cleared)}")
        }
    }

    fun shareMediaItem(item: LocalMediaItem) {
        runCatching { storageManager.shareMedia(item) }
            .onFailure { emitMessage("Cannot share file: ${it.message}") }
    }

    fun emitMessage(msg: String) {
        _events.tryEmit(msg)
    }

    override fun onCleared() {
        super.onCleared()
        PlaybackBridge.onTogglePlayPause = null
        PlaybackBridge.onNext = null
        PlaybackBridge.onPrevious = null
    }
}
