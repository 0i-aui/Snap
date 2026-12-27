package com.example.data.database

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "downloads")
data class DownloadEntity(
    @PrimaryKey val id: String,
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
    val kind: String,
    val totalBytes: Long,
    val downloadedBytes: Long,
    val speedBytesPerSec: Long,
    val etaSeconds: Long,
    val supportsRange: Boolean,
    val status: String,
    val errorMessage: String?,
    val sha256Checksum: String?,
    val durationSec: Long,
    val retryCount: Int,
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(tableName = "media_library")
data class MediaLibraryEntity(
    @PrimaryKey val id: String,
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
    val kind: String,
    val isFavorite: Boolean,
    val lastPlayedAt: Long,
    val playbackPositionMs: Long,
    val addedAt: Long,
    val sha256Checksum: String?,
)

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val createdAt: Long,
)

@Entity(
    tableName = "playlist_tracks",
    primaryKeys = ["playlistId", "mediaId"],
    foreignKeys = [
        ForeignKey(
            entity = PlaylistEntity::class,
            parentColumns = ["id"],
            childColumns = ["playlistId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = MediaLibraryEntity::class,
            parentColumns = ["id"],
            childColumns = ["mediaId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("mediaId")],
)
data class PlaylistTrackCrossRef(
    val playlistId: Long,
    val mediaId: String,
    val addedAt: Long,
)

@Entity(tableName = "search_history")
data class SearchHistoryEntity(
    @PrimaryKey val query: String,
    val timestamp: Long,
)

@Entity(tableName = "browsing_history")
data class BrowsingHistoryEntity(
    @PrimaryKey val url: String,
    val title: String,
    val sourceName: String,
    val thumbnailUrl: String?,
    val timestamp: Long,
)

@Entity(tableName = "app_preferences")
data class AppPreferenceEntity(
    @PrimaryKey val key: String,
    val value: String,
)
