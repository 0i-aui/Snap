package com.example.data.database

import com.example.core.model.AccentOption
import com.example.core.model.AppSettings
import com.example.core.model.DownloadStatus
import com.example.core.model.DownloadTask
import com.example.core.model.LanguageOption
import com.example.core.model.LocalMediaItem
import com.example.core.model.MediaKind
import com.example.core.model.PlayerOrientation
import com.example.core.model.PlaylistWithCount
import com.example.core.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class MediaRepository(private val db: AppDatabase) {
    private val downloadDao = db.downloadDao()
    private val libraryDao = db.mediaLibraryDao()
    private val playlistDao = db.playlistDao()
    private val historyDao = db.historyDao()
    private val prefsDao = db.preferencesDao()

    val downloads: Flow<List<DownloadTask>> = downloadDao.observeAll().map { rows ->
        rows.map { it.toDomain() }
    }

    val libraryItems: Flow<List<LocalMediaItem>> = libraryDao.observeAll().map { rows ->
        rows.map { it.toDomain() }
    }

    val playlists: Flow<List<PlaylistWithCount>> = playlistDao.observePlaylists().map { rows ->
        rows.map { PlaylistWithCount(it.id, it.name, it.trackCount, it.createdAt) }
    }

    val searchHistory: Flow<List<String>> = historyDao.observeSearchHistory().map { rows ->
        rows.map { it.query }
    }

    val browsingHistory: Flow<List<BrowsingHistoryEntity>> = historyDao.observeBrowsingHistory()

    val settings: Flow<AppSettings> = prefsDao.observeAll().map { entries ->
        val map = entries.associate { it.key to it.value }
        AppSettings(
            themeMode = ThemeMode.fromKey(map["theme_mode"]),
            accentOption = AccentOption.fromKey(map["accent"]),
            useDynamicColor = map["use_dynamic_color"]?.toBooleanStrictOrNull() ?: true,
            language = LanguageOption.fromCode(map["language"]),
            maxConcurrentDownloads = map["max_concurrent"]?.toIntOrNull()?.coerceIn(1, 4) ?: 2,
            wifiOnlyDownloads = map["wifi_only"]?.toBooleanStrictOrNull() ?: false,
            downloadNotifications = map["download_notifications"]?.toBooleanStrictOrNull() ?: true,
            defaultFormat = map["default_format"] ?: "MP4",
            defaultQuality = map["default_quality"] ?: "720p",
            autoRetryCount = map["auto_retry"]?.toIntOrNull()?.coerceIn(0, 5) ?: 2,
            defaultPlaybackSpeed = map["default_speed"]?.toFloatOrNull()?.coerceIn(0.5f, 2.0f) ?: 1.0f,
            rememberPlaybackPosition = map["remember_position"]?.toBooleanStrictOrNull() ?: true,
            autoPlayNext = map["auto_play_next"]?.toBooleanStrictOrNull() ?: true,
            backgroundAudio = map["background_audio"]?.toBooleanStrictOrNull() ?: true,
            defaultOrientation = PlayerOrientation.fromKey(map["default_orientation"]),
        )
    }

    suspend fun getDownloadById(id: String): DownloadTask? = downloadDao.getById(id)?.toDomain()
    suspend fun findDownloadByUrl(url: String): DownloadTask? = downloadDao.findByUrl(url)?.toDomain()
    suspend fun getActiveDownloadsSync(): List<DownloadTask> = downloadDao.getActiveSync().map { it.toDomain() }

    suspend fun upsertDownload(task: DownloadTask) = downloadDao.upsert(task.toEntity())
    suspend fun updateDownloadStatus(id: String, status: DownloadStatus) =
        downloadDao.updateStatus(id, status.value, System.currentTimeMillis())

    suspend fun updateDownloadProgress(
        id: String,
        downloaded: Long,
        total: Long,
        speed: Long,
        eta: Long,
        supportsRange: Boolean,
        status: DownloadStatus,
    ) = downloadDao.updateProgress(id, downloaded, total, speed, eta, supportsRange, status.value, System.currentTimeMillis())

    suspend fun markDownloadCompleted(id: String, totalBytes: Long, checksum: String, localPath: String) =
        downloadDao.markCompleted(id, totalBytes, checksum, localPath, System.currentTimeMillis())

    suspend fun markDownloadFailed(id: String, error: String, retryCount: Int) =
        downloadDao.markFailed(id, error, retryCount, System.currentTimeMillis())

    suspend fun deleteDownload(id: String) = downloadDao.deleteById(id)

    suspend fun upsertLibraryItem(item: LocalMediaItem) = libraryDao.upsert(item.toEntity())
    suspend fun getLibraryItemById(id: String): LocalMediaItem? = libraryDao.getById(id)?.toDomain()
    suspend fun setFavorite(id: String, favorite: Boolean) = libraryDao.setFavorite(id, favorite)
    suspend fun markPlayed(id: String) = libraryDao.markPlayed(id, System.currentTimeMillis())
    suspend fun updatePlaybackPosition(id: String, positionMs: Long) =
        libraryDao.updatePlaybackPosition(id, positionMs.coerceAtLeast(0L), System.currentTimeMillis())
    suspend fun updateDurationIfMissing(id: String, durationMs: Long) =
        libraryDao.updateDurationIfMissing(id, durationMs)
    suspend fun deleteLibraryItem(id: String) = libraryDao.deleteById(id)

    fun observeTracksForPlaylist(playlistId: Long): Flow<List<LocalMediaItem>> =
        playlistDao.observeTracksForPlaylist(playlistId).map { list -> list.map { it.toDomain() } }

    suspend fun createPlaylist(name: String): Long =
        playlistDao.insertPlaylist(PlaylistEntity(name = name.trim(), createdAt = System.currentTimeMillis()))

    suspend fun addTrackToPlaylist(playlistId: Long, mediaId: String) =
        playlistDao.addTrackToPlaylist(PlaylistTrackCrossRef(playlistId, mediaId, System.currentTimeMillis()))

    suspend fun removeTrackFromPlaylist(playlistId: Long, mediaId: String) =
        playlistDao.removeTrackFromPlaylist(playlistId, mediaId)

    suspend fun deletePlaylist(playlistId: Long) = playlistDao.deletePlaylist(playlistId)

    suspend fun recordSearch(query: String) {
        val clean = query.trim()
        if (clean.isNotEmpty()) {
            historyDao.recordSearch(SearchHistoryEntity(clean, System.currentTimeMillis()))
        }
    }

    suspend fun deleteSearch(query: String) = historyDao.deleteSearch(query)
    suspend fun clearSearchHistory() = historyDao.clearSearchHistory()

    suspend fun recordBrowsing(url: String, title: String, sourceName: String, thumbnailUrl: String?) {
        historyDao.recordBrowsing(
            BrowsingHistoryEntity(
                url = url,
                title = title,
                sourceName = sourceName,
                thumbnailUrl = thumbnailUrl,
                timestamp = System.currentTimeMillis(),
            )
        )
    }

    suspend fun clearBrowsingHistory() = historyDao.clearBrowsingHistory()

    suspend fun setPref(key: String, value: String) = prefsDao.setValue(AppPreferenceEntity(key, value))

    suspend fun recoverInterruptedDownloads() {
        val active = downloadDao.getActiveSync()
        val now = System.currentTimeMillis()
        for (item in active) {
            downloadDao.updateStatus(item.id, DownloadStatus.PAUSED.value, now)
        }
    }
}

private fun DownloadEntity.toDomain() = DownloadTask(
    id = id,
    title = title,
    url = url,
    sourceName = sourceName,
    thumbnailUrl = thumbnailUrl,
    fileName = fileName,
    localPath = localPath,
    tempPath = tempPath,
    mimeType = mimeType,
    format = format,
    resolution = resolution,
    kind = MediaKind.fromValue(kind),
    totalBytes = totalBytes,
    downloadedBytes = downloadedBytes,
    speedBytesPerSec = speedBytesPerSec,
    etaSeconds = etaSeconds,
    supportsRange = supportsRange,
    status = DownloadStatus.fromValue(status),
    errorMessage = errorMessage,
    sha256Checksum = sha256Checksum,
    durationSec = durationSec,
    retryCount = retryCount,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

private fun DownloadTask.toEntity() = DownloadEntity(
    id = id,
    title = title,
    url = url,
    sourceName = sourceName,
    thumbnailUrl = thumbnailUrl,
    fileName = fileName,
    localPath = localPath,
    tempPath = tempPath,
    mimeType = mimeType,
    format = format,
    resolution = resolution,
    kind = kind.value,
    totalBytes = totalBytes,
    downloadedBytes = downloadedBytes,
    speedBytesPerSec = speedBytesPerSec,
    etaSeconds = etaSeconds,
    supportsRange = supportsRange,
    status = status.value,
    errorMessage = errorMessage,
    sha256Checksum = sha256Checksum,
    durationSec = durationSec,
    retryCount = retryCount,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

private fun MediaLibraryEntity.toDomain() = LocalMediaItem(
    id = id,
    title = title,
    artist = artist,
    album = album,
    filePath = filePath,
    contentUri = contentUri,
    thumbnailUrl = thumbnailUrl,
    sourceName = sourceName,
    mimeType = mimeType,
    format = format,
    resolution = resolution,
    sizeBytes = sizeBytes,
    durationMs = durationMs,
    kind = MediaKind.fromValue(kind),
    isFavorite = isFavorite,
    lastPlayedAt = lastPlayedAt,
    playbackPositionMs = playbackPositionMs,
    addedAt = addedAt,
    sha256Checksum = sha256Checksum,
)

private fun LocalMediaItem.toEntity() = MediaLibraryEntity(
    id = id,
    title = title,
    artist = artist,
    album = album,
    filePath = filePath,
    contentUri = contentUri,
    thumbnailUrl = thumbnailUrl,
    sourceName = sourceName,
    mimeType = mimeType,
    format = format,
    resolution = resolution,
    sizeBytes = sizeBytes,
    durationMs = durationMs,
    kind = kind.value,
    isFavorite = isFavorite,
    lastPlayedAt = lastPlayedAt,
    playbackPositionMs = playbackPositionMs,
    addedAt = addedAt,
    sha256Checksum = sha256Checksum,
)
