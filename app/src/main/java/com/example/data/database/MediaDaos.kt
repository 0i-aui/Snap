package com.example.data.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadDao {
    @Query("SELECT * FROM downloads ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): DownloadEntity?

    @Query("SELECT * FROM downloads WHERE url = :url AND status != 'cancelled' LIMIT 1")
    suspend fun findByUrl(url: String): DownloadEntity?

    @Query("SELECT * FROM downloads WHERE status IN ('downloading', 'queued')")
    suspend fun getActiveSync(): List<DownloadEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: DownloadEntity)

    @Query("UPDATE downloads SET status = :status, speedBytesPerSec = 0, etaSeconds = 0, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateStatus(id: String, status: String, updatedAt: Long)

    @Query(
        "UPDATE downloads SET downloadedBytes = :downloaded, totalBytes = :total, " +
            "speedBytesPerSec = :speed, etaSeconds = :eta, supportsRange = :supportsRange, " +
            "status = :status, updatedAt = :updatedAt WHERE id = :id"
    )
    suspend fun updateProgress(
        id: String,
        downloaded: Long,
        total: Long,
        speed: Long,
        eta: Long,
        supportsRange: Boolean,
        status: String,
        updatedAt: Long,
    )

    @Query(
        "UPDATE downloads SET status = 'completed', downloadedBytes = :totalBytes, totalBytes = :totalBytes, " +
            "speedBytesPerSec = 0, etaSeconds = 0, sha256Checksum = :checksum, localPath = :localPath, " +
            "errorMessage = NULL, updatedAt = :updatedAt WHERE id = :id"
    )
    suspend fun markCompleted(id: String, totalBytes: Long, checksum: String, localPath: String, updatedAt: Long)

    @Query(
        "UPDATE downloads SET status = 'failed', speedBytesPerSec = 0, etaSeconds = 0, " +
            "errorMessage = :error, retryCount = :retryCount, updatedAt = :updatedAt WHERE id = :id"
    )
    suspend fun markFailed(id: String, error: String, retryCount: Int, updatedAt: Long)

    @Query("DELETE FROM downloads WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface MediaLibraryDao {
    @Query("SELECT * FROM media_library ORDER BY addedAt DESC")
    fun observeAll(): Flow<List<MediaLibraryEntity>>

    @Query("SELECT * FROM media_library WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): MediaLibraryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: MediaLibraryEntity)

    @Query("UPDATE media_library SET isFavorite = :favorite WHERE id = :id")
    suspend fun setFavorite(id: String, favorite: Boolean)

    @Query("UPDATE media_library SET lastPlayedAt = :timestamp WHERE id = :id")
    suspend fun markPlayed(id: String, timestamp: Long)

    @Query("UPDATE media_library SET playbackPositionMs = :positionMs, lastPlayedAt = :timestamp WHERE id = :id")
    suspend fun updatePlaybackPosition(id: String, positionMs: Long, timestamp: Long)

    @Query("UPDATE media_library SET durationMs = :durationMs WHERE id = :id AND durationMs <= 0")
    suspend fun updateDurationIfMissing(id: String, durationMs: Long)

    @Query("DELETE FROM media_library WHERE id = :id")
    suspend fun deleteById(id: String)
}

data class PlaylistRow(
    val id: Long,
    val name: String,
    val createdAt: Long,
    val trackCount: Int,
)

@Dao
interface PlaylistDao {
    @Query(
        "SELECT p.id, p.name, p.createdAt, COUNT(pt.mediaId) AS trackCount " +
            "FROM playlists p LEFT JOIN playlist_tracks pt ON p.id = pt.playlistId " +
            "GROUP BY p.id ORDER BY p.createdAt DESC"
    )
    fun observePlaylists(): Flow<List<PlaylistRow>>

    @Query(
        "SELECT m.* FROM media_library m " +
            "INNER JOIN playlist_tracks pt ON m.id = pt.mediaId " +
            "WHERE pt.playlistId = :playlistId ORDER BY pt.addedAt DESC"
    )
    fun observeTracksForPlaylist(playlistId: Long): Flow<List<MediaLibraryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylist(entity: PlaylistEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addTrackToPlaylist(ref: PlaylistTrackCrossRef)

    @Query("DELETE FROM playlist_tracks WHERE playlistId = :playlistId AND mediaId = :mediaId")
    suspend fun removeTrackFromPlaylist(playlistId: Long, mediaId: String)

    @Query("DELETE FROM playlists WHERE id = :playlistId")
    suspend fun deletePlaylist(playlistId: Long)
}

@Dao
interface HistoryDao {
    @Query("SELECT * FROM search_history ORDER BY timestamp DESC LIMIT 20")
    fun observeSearchHistory(): Flow<List<SearchHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun recordSearch(entry: SearchHistoryEntity)

    @Query("DELETE FROM search_history WHERE query = :query")
    suspend fun deleteSearch(query: String)

    @Query("DELETE FROM search_history")
    suspend fun clearSearchHistory()

    @Query("SELECT * FROM browsing_history ORDER BY timestamp DESC LIMIT 30")
    fun observeBrowsingHistory(): Flow<List<BrowsingHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun recordBrowsing(entry: BrowsingHistoryEntity)

    @Query("DELETE FROM browsing_history")
    suspend fun clearBrowsingHistory()
}

@Dao
interface PreferencesDao {
    @Query("SELECT * FROM app_preferences")
    fun observeAll(): Flow<List<AppPreferenceEntity>>

    @Query("SELECT value FROM app_preferences WHERE `key` = :key LIMIT 1")
    suspend fun getValue(key: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setValue(entity: AppPreferenceEntity)
}
