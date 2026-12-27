package com.example.core.model

enum class NavTab {
    HOME,
    DISCOVER,
    MUSIC,
    DOWNLOADS,
    LIBRARY,
}

enum class ThemeMode(val key: String) {
    DARK("dark"),
    LIGHT("light"),
    SYSTEM("system");

    companion object {
        fun fromKey(key: String?): ThemeMode = entries.firstOrNull { it.key == key } ?: DARK
    }
}

enum class AccentOption(val key: String) {
    CORAL("coral"),
    TEAL("teal"),
    AMBER("amber"),
    VIOLET("violet");

    companion object {
        fun fromKey(key: String?): AccentOption = entries.firstOrNull { it.key == key } ?: CORAL
    }
}

enum class LanguageOption(val code: String, val isRtl: Boolean) {
    ENGLISH("en", false),
    ARABIC("ar", true);

    companion object {
        fun fromCode(code: String?): LanguageOption =
            entries.firstOrNull { it.code == code } ?: ENGLISH
    }
}

enum class DownloadStatus(val value: String) {
    QUEUED("queued"),
    DOWNLOADING("downloading"),
    PAUSED("paused"),
    COMPLETED("completed"),
    FAILED("failed"),
    CANCELLED("cancelled");

    companion object {
        fun fromValue(v: String): DownloadStatus =
            entries.firstOrNull { it.value == v } ?: QUEUED
    }
}

enum class MediaKind(val value: String) {
    VIDEO("video"),
    AUDIO("audio"),
    IMAGE("image");

    companion object {
        fun fromValue(v: String): MediaKind =
            entries.firstOrNull { it.value == v } ?: VIDEO
    }
}

enum class RepeatMode {
    OFF,
    ALL,
    ONE,
}

enum class SortOrder {
    DATE_DESC,
    NAME_ASC,
    SIZE_DESC,
    DURATION_DESC,
}

enum class LibraryFilter {
    VIDEOS,
    MUSIC,
    IMAGES,
    FAVORITES,
    RECENT_PLAYED,
    RECENT_DOWNLOADED,
    PLAYLISTS,
}

enum class AspectRatioMode(val label: String) {
    FIT("Fit"),
    FILL("Fill"),
    RATIO_16_9("16:9"),
    RATIO_4_3("4:3"),
}

enum class PlayerOrientation(val key: String) {
    AUTO("auto"),
    LANDSCAPE("landscape"),
    PORTRAIT("portrait");

    companion object {
        fun fromKey(key: String?): PlayerOrientation =
            entries.firstOrNull { it.key == key } ?: AUTO
    }
}

data class DetectedPlatform(
    val id: String,
    val displayName: String,
    val isSocialPlatform: Boolean,
    val supportsPublicOEmbed: Boolean,
)

data class MediaFormatOption(
    val id: String,
    val url: String,
    val format: String,
    val resolution: String?,
    val fileSizeBytes: Long?,
    val videoCodec: String?,
    val audioCodec: String?,
    val frameRate: Int?,
    val hasAudio: Boolean,
    val isAudioOnly: Boolean,
    val isImage: Boolean = false,
    val labelOverride: String? = null,
    val supportsRange: Boolean = false,
)

data class MediaItem(
    val id: String,
    val title: String,
    val sourceName: String,
    val sourceId: String,
    val pageUrl: String,
    val thumbnailUrl: String?,
    val durationSec: Long?,
    val qualityLabel: String?,
    val kind: MediaKind,
    val creator: String = "",
    val description: String = "",
    val license: String = "",
    val downloadsCount: Long = 0L,
    val formats: List<MediaFormatOption> = emptyList(),
    val platformBadge: String? = null,
    val noticeMessage: String? = null,
)

data class DownloadTask(
    val id: String,
    val title: String,
    val url: String,
    val sourceName: String,
    val thumbnailUrl: String?,
    val fileName: String,
    val localPath: String,
    val tempPath: String,
    val mimeType: String,
    val format: String,
    val resolution: String?,
    val kind: MediaKind,
    val totalBytes: Long,
    val downloadedBytes: Long,
    val speedBytesPerSec: Long,
    val etaSeconds: Long,
    val supportsRange: Boolean,
    val status: DownloadStatus,
    val errorMessage: String?,
    val sha256Checksum: String?,
    val durationSec: Long,
    val retryCount: Int,
    val createdAt: Long,
    val updatedAt: Long,
) {
    val progress: Float
        get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

data class LocalMediaItem(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val filePath: String,
    val contentUri: String?,
    val thumbnailUrl: String?,
    val sourceName: String,
    val mimeType: String,
    val format: String,
    val resolution: String?,
    val sizeBytes: Long,
    val durationMs: Long,
    val kind: MediaKind,
    val isFavorite: Boolean,
    val lastPlayedAt: Long,
    val playbackPositionMs: Long,
    val addedAt: Long,
    val sha256Checksum: String?,
)

data class PlaylistWithCount(
    val id: Long,
    val name: String,
    val trackCount: Int,
    val createdAt: Long,
)

data class ConversionState(
    val isRunning: Boolean = false,
    val sourceTitle: String = "",
    val outputFormat: String = "M4A",
    val bitrateKbps: Int = 192,
    val progress: Float = 0f,
    val statusText: String = "",
    val outputPath: String? = null,
    val error: String? = null,
    val modeUsed: String = "",
)

data class PlaybackState(
    val currentTrack: LocalMediaItem? = null,
    val queue: List<LocalMediaItem> = emptyList(),
    val queueIndex: Int = -1,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val speed: Float = 1.0f,
    val isShuffle: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val error: String? = null,
)

data class SubtitleCue(
    val startMs: Long,
    val endMs: Long,
    val text: String,
)

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.DARK,
    val accentOption: AccentOption = AccentOption.CORAL,
    val useDynamicColor: Boolean = true,
    val language: LanguageOption = LanguageOption.ENGLISH,
    val maxConcurrentDownloads: Int = 2,
    val wifiOnlyDownloads: Boolean = false,
    val downloadNotifications: Boolean = true,
    val defaultFormat: String = "MP4",
    val defaultQuality: String = "720p",
    val autoRetryCount: Int = 2,
    val defaultPlaybackSpeed: Float = 1.0f,
    val rememberPlaybackPosition: Boolean = true,
    val autoPlayNext: Boolean = true,
    val backgroundAudio: Boolean = true,
    val defaultOrientation: PlayerOrientation = PlayerOrientation.AUTO,
)

fun DownloadTask.toLocalMediaItem(): LocalMediaItem = LocalMediaItem(
    id = "dl_$id",
    title = title,
    artist = sourceName,
    album = "Downloads",
    filePath = localPath,
    contentUri = null,
    thumbnailUrl = thumbnailUrl,
    sourceName = sourceName,
    mimeType = mimeType,
    format = format,
    resolution = resolution,
    sizeBytes = totalBytes.coerceAtLeast(downloadedBytes),
    durationMs = durationSec * 1000L,
    kind = kind,
    isFavorite = false,
    lastPlayedAt = 0L,
    playbackPositionMs = 0L,
    addedAt = createdAt,
    sha256Checksum = sha256Checksum,
)

data class StorageInfo(
    val usedAppBytes: Long = 0L,
    val cacheTempBytes: Long = 0L,
    val availableDeviceBytes: Long = 0L,
    val totalDeviceBytes: Long = 0L,
    val downloadDirLabel: String = "App Scoped Storage / PulseMedia",
)

data class ProviderInfo(
    val id: String,
    val name: String,
    val description: String,
    val licenseNote: String,
    val supportsSearch: Boolean,
    val supportsCatalog: Boolean,
    val isImplemented: Boolean,
)

sealed class UiState<out T> {
    data object Loading : UiState<Nothing>()
    data class Success<T>(val data: T) : UiState<T>()
    data class Error(val message: String) : UiState<Nothing>()
}
