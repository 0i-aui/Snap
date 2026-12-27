use app_core::{
    AccentOption, AppError, AppResult, AppSettings, BrowsingHistoryEntry, DownloadStatus,
    DownloadTask, LanguageOption, LocalMediaItem, MediaKind, PlayerOrientation, PlaylistWithCount,
    ThemeMode,
};
use rusqlite::{params, Connection, OptionalExtension};
use std::collections::HashMap;
use std::path::Path;
use std::sync::{Arc, Mutex};

const SCHEMA_SQL: &str = include_str!("schema.sql");

fn now_ms() -> i64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

#[derive(Clone)]
pub struct Database {
    conn: Arc<Mutex<Connection>>,
}

impl Database {
    pub fn open(path: impl AsRef<Path>) -> AppResult<Self> {
        let conn = Connection::open(path)
            .map_err(|e| AppError::Database(format!("Failed opening SQLite DB: {e}")))?;
        Self::init(conn)
    }

    pub fn open_in_memory() -> AppResult<Self> {
        let conn = Connection::open_in_memory()
            .map_err(|e| AppError::Database(format!("Failed opening in-memory SQLite DB: {e}")))?;
        Self::init(conn)
    }

    fn init(conn: Connection) -> AppResult<Self> {
        conn.execute_batch(SCHEMA_SQL)
            .map_err(|e| AppError::Database(format!("Failed executing schema.sql: {e}")))?;
        // Track schema version explicitly for future incremental migrations.
        let version: i64 = conn
            .query_row("PRAGMA user_version;", [], |row| row.get(0))
            .map_err(|e| AppError::Database(format!("Failed reading user_version: {e}")))?;
        if version < 1 {
            conn.execute_batch("PRAGMA user_version = 1;")
                .map_err(|e| AppError::Database(format!("Failed setting user_version: {e}")))?;
        }
        Ok(Self {
            conn: Arc::new(Mutex::new(conn)),
        })
    }

    fn with_conn<T>(&self, f: impl FnOnce(&Connection) -> rusqlite::Result<T>) -> AppResult<T> {
        let guard = self
            .conn
            .lock()
            .map_err(|_| AppError::Database("SQLite mutex poisoned".into()))?;
        f(&guard).map_err(|e| AppError::Database(e.to_string()))
    }

    // --- Downloads ---

    pub fn upsert_download(&self, task: &DownloadTask) -> AppResult<()> {
        self.with_conn(|c| {
            c.execute(
                "INSERT INTO downloads (
                    id, title, url, source_name, thumbnail_url, file_name, local_path, temp_path,
                    mime_type, format, resolution, kind, total_bytes, downloaded_bytes,
                    speed_bytes_per_sec, eta_seconds, supports_range, status, error_message,
                    sha256_checksum, duration_sec, retry_count, created_at, updated_at
                ) VALUES (?1,?2,?3,?4,?5,?6,?7,?8,?9,?10,?11,?12,?13,?14,?15,?16,?17,?18,?19,?20,?21,?22,?23,?24)
                ON CONFLICT(id) DO UPDATE SET
                    status=excluded.status, downloaded_bytes=excluded.downloaded_bytes,
                    total_bytes=excluded.total_bytes, speed_bytes_per_sec=excluded.speed_bytes_per_sec,
                    eta_seconds=excluded.eta_seconds, supports_range=excluded.supports_range,
                    error_message=excluded.error_message, sha256_checksum=excluded.sha256_checksum,
                    retry_count=excluded.retry_count, updated_at=excluded.updated_at",
                params![
                    task.id,
                    task.title,
                    task.url,
                    task.source_name,
                    task.thumbnail_url,
                    task.file_name,
                    task.local_path,
                    task.temp_path,
                    task.mime_type,
                    task.format,
                    task.resolution,
                    task.kind.as_str(),
                    task.total_bytes as i64,
                    task.downloaded_bytes as i64,
                    task.speed_bytes_per_sec as i64,
                    task.eta_seconds as i64,
                    task.supports_range as i32,
                    task.status.as_str(),
                    task.error_message,
                    task.sha256_checksum,
                    task.duration_sec as i64,
                    task.retry_count as i32,
                    task.created_at,
                    task.updated_at,
                ],
            )?;
            Ok(())
        })
    }

    pub fn list_downloads(&self) -> AppResult<Vec<DownloadTask>> {
        self.with_conn(|c| {
            let mut stmt = c.prepare("SELECT * FROM downloads ORDER BY created_at DESC")?;
            let rows = stmt.query_map([], map_download_row)?;
            rows.collect()
        })
    }

    pub fn get_download_by_id(&self, id: &str) -> AppResult<Option<DownloadTask>> {
        self.with_conn(|c| {
            c.query_row("SELECT * FROM downloads WHERE id = ?1 LIMIT 1", [id], map_download_row)
                .optional()
        })
    }

    pub fn find_download_by_url(&self, url: &str) -> AppResult<Option<DownloadTask>> {
        self.with_conn(|c| {
            c.query_row(
                "SELECT * FROM downloads WHERE url = ?1 AND status != 'cancelled' ORDER BY updated_at DESC LIMIT 1",
                [url],
                map_download_row,
            )
            .optional()
        })
    }

    pub fn update_download_status(&self, id: &str, status: DownloadStatus) -> AppResult<()> {
        self.with_conn(|c| {
            c.execute(
                "UPDATE downloads SET status = ?1, speed_bytes_per_sec = 0, eta_seconds = 0, updated_at = ?2 WHERE id = ?3",
                params![status.as_str(), now_ms(), id],
            )?;
            Ok(())
        })
    }

    pub fn update_download_progress(
        &self,
        id: &str,
        downloaded: u64,
        total: u64,
        speed: u64,
        eta: u64,
        supports_range: bool,
        status: DownloadStatus,
    ) -> AppResult<()> {
        self.with_conn(|c| {
            c.execute(
                "UPDATE downloads SET downloaded_bytes = ?1, total_bytes = ?2, speed_bytes_per_sec = ?3,
                    eta_seconds = ?4, supports_range = ?5, status = ?6, updated_at = ?7 WHERE id = ?8",
                params![
                    downloaded as i64,
                    total as i64,
                    speed as i64,
                    eta as i64,
                    supports_range as i32,
                    status.as_str(),
                    now_ms(),
                    id
                ],
            )?;
            Ok(())
        })
    }

    pub fn mark_download_completed(&self, id: &str, total_bytes: u64, checksum: &str, local_path: &str) -> AppResult<()> {
        self.with_conn(|c| {
            c.execute(
                "UPDATE downloads SET status = 'completed', downloaded_bytes = ?1, total_bytes = ?1,
                    speed_bytes_per_sec = 0, eta_seconds = 0, sha256_checksum = ?2, local_path = ?3,
                    error_message = NULL, updated_at = ?4 WHERE id = ?5",
                params![total_bytes as i64, checksum, local_path, now_ms(), id],
            )?;
            Ok(())
        })
    }

    /// Atomically marks a download completed and inserts/updates its media_library entry.
    pub fn complete_download_and_index(
        &self,
        id: &str,
        total_bytes: u64,
        checksum: &str,
        local_path: &str,
        item: &LocalMediaItem,
    ) -> AppResult<()> {
        let mut guard = self
            .conn
            .lock()
            .map_err(|_| AppError::Database("SQLite mutex poisoned".into()))?;
        let tx = guard
            .transaction()
            .map_err(|e| AppError::Database(e.to_string()))?;
        tx.execute(
            "UPDATE downloads SET status = 'completed', downloaded_bytes = ?1, total_bytes = ?1,
                speed_bytes_per_sec = 0, eta_seconds = 0, sha256_checksum = ?2, local_path = ?3,
                error_message = NULL, updated_at = ?4 WHERE id = ?5",
            params![total_bytes as i64, checksum, local_path, now_ms(), id],
        )
        .map_err(|e| AppError::Database(e.to_string()))?;
        tx.execute(
            "INSERT INTO media_library (
                id, title, artist, album, file_path, content_uri, thumbnail_url, source_name,
                mime_type, format, resolution, size_bytes, duration_ms, kind, is_favorite,
                last_played_at, playback_position_ms, added_at, sha256_checksum
            ) VALUES (?1,?2,?3,?4,?5,?6,?7,?8,?9,?10,?11,?12,?13,?14,?15,?16,?17,?18,?19)
            ON CONFLICT(id) DO UPDATE SET
                title=excluded.title, artist=excluded.artist, album=excluded.album,
                file_path=excluded.file_path, size_bytes=excluded.size_bytes,
                sha256_checksum=excluded.sha256_checksum, mime_type=excluded.mime_type,
                format=excluded.format, resolution=excluded.resolution,
                is_favorite=excluded.is_favorite, last_played_at=excluded.last_played_at,
                playback_position_ms=excluded.playback_position_ms, duration_ms=excluded.duration_ms",
            params![
                item.id,
                item.title,
                item.artist,
                item.album,
                item.file_path,
                item.content_uri,
                item.thumbnail_url,
                item.source_name,
                item.mime_type,
                item.format,
                item.resolution,
                item.size_bytes as i64,
                item.duration_ms as i64,
                item.kind.as_str(),
                item.is_favorite as i32,
                item.last_played_at,
                item.playback_position_ms as i64,
                item.added_at,
                item.sha256_checksum,
            ],
        )
        .map_err(|e| AppError::Database(e.to_string()))?;
        tx.commit().map_err(|e| AppError::Database(e.to_string()))
    }

    pub fn mark_download_failed(&self, id: &str, error: &str, retry_count: u32) -> AppResult<()> {
        self.with_conn(|c| {
            c.execute(
                "UPDATE downloads SET status = 'failed', speed_bytes_per_sec = 0, eta_seconds = 0,
                    error_message = ?1, retry_count = ?2, updated_at = ?3 WHERE id = ?4",
                params![error, retry_count as i32, now_ms(), id],
            )?;
            Ok(())
        })
    }

    pub fn recover_interrupted_downloads(&self) -> AppResult<usize> {
        self.with_conn(|c| {
            c.execute(
                "UPDATE downloads SET status = 'paused', speed_bytes_per_sec = 0, eta_seconds = 0, updated_at = ?1
                 WHERE status IN ('downloading', 'queued')",
                params![now_ms()],
            )
        })
    }

    pub fn delete_download(&self, id: &str) -> AppResult<()> {
        self.with_conn(|c| {
            c.execute("DELETE FROM downloads WHERE id = ?1", [id])?;
            Ok(())
        })
    }

    // --- Media Library ---

    pub fn upsert_library_item(&self, item: &LocalMediaItem) -> AppResult<()> {
        self.with_conn(|c| {
            c.execute(
                "INSERT INTO media_library (
                    id, title, artist, album, file_path, content_uri, thumbnail_url, source_name,
                    mime_type, format, resolution, size_bytes, duration_ms, kind, is_favorite,
                    last_played_at, playback_position_ms, added_at, sha256_checksum
                ) VALUES (?1,?2,?3,?4,?5,?6,?7,?8,?9,?10,?11,?12,?13,?14,?15,?16,?17,?18,?19)
                ON CONFLICT(id) DO UPDATE SET
                    title=excluded.title, artist=excluded.artist, album=excluded.album,
                    is_favorite=excluded.is_favorite, last_played_at=excluded.last_played_at,
                    playback_position_ms=excluded.playback_position_ms, duration_ms=excluded.duration_ms",
                params![
                    item.id,
                    item.title,
                    item.artist,
                    item.album,
                    item.file_path,
                    item.content_uri,
                    item.thumbnail_url,
                    item.source_name,
                    item.mime_type,
                    item.format,
                    item.resolution,
                    item.size_bytes as i64,
                    item.duration_ms as i64,
                    item.kind.as_str(),
                    item.is_favorite as i32,
                    item.last_played_at,
                    item.playback_position_ms as i64,
                    item.added_at,
                    item.sha256_checksum,
                ],
            )?;
            Ok(())
        })
    }

    pub fn list_library_items(&self) -> AppResult<Vec<LocalMediaItem>> {
        self.with_conn(|c| {
            let mut stmt = c.prepare("SELECT * FROM media_library ORDER BY added_at DESC")?;
            let rows = stmt.query_map([], map_library_row)?;
            rows.collect()
        })
    }

    pub fn set_favorite(&self, id: &str, favorite: bool) -> AppResult<()> {
        self.with_conn(|c| {
            c.execute(
                "UPDATE media_library SET is_favorite = ?1 WHERE id = ?2",
                params![favorite as i32, id],
            )?;
            Ok(())
        })
    }

    pub fn update_playback_position(&self, id: &str, position_ms: u64) -> AppResult<()> {
        self.with_conn(|c| {
            c.execute(
                "UPDATE media_library SET playback_position_ms = ?1, last_played_at = ?2 WHERE id = ?3",
                params![position_ms as i64, now_ms(), id],
            )?;
            Ok(())
        })
    }

    pub fn delete_library_item(&self, id: &str) -> AppResult<()> {
        self.with_conn(|c| {
            c.execute("DELETE FROM media_library WHERE id = ?1", [id])?;
            Ok(())
        })
    }

    // --- Playlists ---

    pub fn create_playlist(&self, name: &str) -> AppResult<i64> {
        let trimmed = name.trim();
        if trimmed.is_empty() {
            return Err(AppError::Other("Playlist name cannot be empty".into()));
        }
        self.with_conn(|c| {
            c.execute(
                "INSERT INTO playlists (name, created_at) VALUES (?1, ?2)",
                params![trimmed, now_ms()],
            )?;
            Ok(c.last_insert_rowid())
        })
    }

    pub fn list_playlists(&self) -> AppResult<Vec<PlaylistWithCount>> {
        self.with_conn(|c| {
            let mut stmt = c.prepare(
                "SELECT p.id, p.name, p.created_at, COUNT(pt.media_id) AS track_count
                 FROM playlists p LEFT JOIN playlist_tracks pt ON p.id = pt.playlist_id
                 GROUP BY p.id ORDER BY p.created_at DESC",
            )?;
            let rows = stmt.query_map([], |row| {
                Ok(PlaylistWithCount {
                    id: row.get(0)?,
                    name: row.get(1)?,
                    created_at: row.get(2)?,
                    track_count: row.get::<_, i64>(3)? as u64,
                })
            })?;
            rows.collect()
        })
    }

    pub fn add_track_to_playlist(&self, playlist_id: i64, media_id: &str) -> AppResult<()> {
        self.with_conn(|c| {
            c.execute(
                "INSERT OR IGNORE INTO playlist_tracks (playlist_id, media_id, added_at) VALUES (?1, ?2, ?3)",
                params![playlist_id, media_id, now_ms()],
            )?;
            Ok(())
        })
    }

    pub fn remove_track_from_playlist(&self, playlist_id: i64, media_id: &str) -> AppResult<()> {
        self.with_conn(|c| {
            c.execute(
                "DELETE FROM playlist_tracks WHERE playlist_id = ?1 AND media_id = ?2",
                params![playlist_id, media_id],
            )?;
            Ok(())
        })
    }

    pub fn list_playlist_tracks(&self, playlist_id: i64) -> AppResult<Vec<LocalMediaItem>> {
        self.with_conn(|c| {
            let mut stmt = c.prepare(
                "SELECT m.* FROM media_library m
                 INNER JOIN playlist_tracks pt ON m.id = pt.media_id
                 WHERE pt.playlist_id = ?1 ORDER BY pt.added_at DESC",
            )?;
            let rows = stmt.query_map([playlist_id], map_library_row)?;
            rows.collect()
        })
    }

    pub fn delete_playlist(&self, playlist_id: i64) -> AppResult<()> {
        self.with_conn(|c| {
            c.execute("DELETE FROM playlists WHERE id = ?1", [playlist_id])?;
            Ok(())
        })
    }

    // --- History ---

    pub fn record_search(&self, query: &str) -> AppResult<()> {
        let trimmed = query.trim();
        if trimmed.is_empty() {
            return Ok(());
        }
        self.with_conn(|c| {
            c.execute(
                "INSERT INTO search_history (query, timestamp) VALUES (?1, ?2)
                 ON CONFLICT(query) DO UPDATE SET timestamp = excluded.timestamp",
                params![trimmed, now_ms()],
            )?;
            Ok(())
        })
    }

    pub fn list_search_history(&self) -> AppResult<Vec<String>> {
        self.with_conn(|c| {
            let mut stmt = c.prepare("SELECT query FROM search_history ORDER BY timestamp DESC LIMIT 20")?;
            let rows = stmt.query_map([], |row| row.get(0))?;
            rows.collect()
        })
    }

    pub fn record_browsing(&self, entry: &BrowsingHistoryEntry) -> AppResult<()> {
        self.with_conn(|c| {
            c.execute(
                "INSERT INTO browsing_history (url, title, source_name, thumbnail_url, timestamp)
                 VALUES (?1, ?2, ?3, ?4, ?5)
                 ON CONFLICT(url) DO UPDATE SET
                    title=excluded.title, source_name=excluded.source_name,
                    thumbnail_url=excluded.thumbnail_url, timestamp=excluded.timestamp",
                params![entry.url, entry.title, entry.source_name, entry.thumbnail_url, entry.timestamp],
            )?;
            Ok(())
        })
    }

    // --- Preferences ---

    pub fn set_pref(&self, key: &str, value: &str) -> AppResult<()> {
        self.with_conn(|c| {
            c.execute(
                "INSERT INTO app_preferences (key, value) VALUES (?1, ?2)
                 ON CONFLICT(key) DO UPDATE SET value = excluded.value",
                params![key, value],
            )?;
            Ok(())
        })
    }

    pub fn load_settings(&self) -> AppResult<AppSettings> {
        let map: HashMap<String, String> = self.with_conn(|c| {
            let mut stmt = c.prepare("SELECT key, value FROM app_preferences")?;
            let rows = stmt.query_map([], |row| Ok((row.get::<_, String>(0)?, row.get::<_, String>(1)?)))?;
            rows.collect()
        })?;
        let get = |k: &str| map.get(k).map(String::as_str);
        Ok(AppSettings {
            theme_mode: ThemeMode::from_str_lossy(get("theme_mode")),
            accent_option: AccentOption::from_str_lossy(get("accent")),
            language: LanguageOption::from_code(get("language")),
            max_concurrent_downloads: get("max_concurrent")
                .and_then(|v| v.parse::<u32>().ok())
                .map(|v| v.clamp(1, 4))
                .unwrap_or(2),
            wifi_only_downloads: get("wifi_only").and_then(|v| v.parse().ok()).unwrap_or(false),
            download_notifications: get("download_notifications")
                .and_then(|v| v.parse().ok())
                .unwrap_or(true),
            default_format: get("default_format").unwrap_or("MP4").to_string(),
            default_quality: get("default_quality").unwrap_or("720p").to_string(),
            auto_retry_count: get("auto_retry")
                .and_then(|v| v.parse::<u32>().ok())
                .map(|v| v.clamp(0, 5))
                .unwrap_or(2),
            default_playback_speed: get("default_speed")
                .and_then(|v| v.parse::<f32>().ok())
                .map(|v| v.clamp(0.5, 2.0))
                .unwrap_or(1.0),
            remember_playback_position: get("remember_position")
                .and_then(|v| v.parse().ok())
                .unwrap_or(true),
            auto_play_next: get("auto_play_next").and_then(|v| v.parse().ok()).unwrap_or(true),
            background_audio: get("background_audio").and_then(|v| v.parse().ok()).unwrap_or(true),
            default_orientation: PlayerOrientation::from_str_lossy(get("default_orientation")),
        })
    }
}

fn map_download_row(row: &rusqlite::Row<'_>) -> rusqlite::Result<DownloadTask> {
    Ok(DownloadTask {
        id: row.get("id")?,
        title: row.get("title")?,
        url: row.get("url")?,
        source_name: row.get("source_name")?,
        thumbnail_url: row.get("thumbnail_url")?,
        file_name: row.get("file_name")?,
        local_path: row.get("local_path")?,
        temp_path: row.get("temp_path")?,
        mime_type: row.get("mime_type")?,
        format: row.get("format")?,
        resolution: row.get("resolution")?,
        kind: MediaKind::from_str_lossy(&row.get::<_, String>("kind")?),
        total_bytes: row.get::<_, i64>("total_bytes")?.max(0) as u64,
        downloaded_bytes: row.get::<_, i64>("downloaded_bytes")?.max(0) as u64,
        speed_bytes_per_sec: row.get::<_, i64>("speed_bytes_per_sec")?.max(0) as u64,
        eta_seconds: row.get::<_, i64>("eta_seconds")?.max(0) as u64,
        supports_range: row.get::<_, i32>("supports_range")? != 0,
        status: DownloadStatus::from_str_lossy(&row.get::<_, String>("status")?),
        error_message: row.get("error_message")?,
        sha256_checksum: row.get("sha256_checksum")?,
        duration_sec: row.get::<_, i64>("duration_sec")?.max(0) as u64,
        retry_count: row.get::<_, i32>("retry_count")?.max(0) as u32,
        created_at: row.get("created_at")?,
        updated_at: row.get("updated_at")?,
    })
}

fn map_library_row(row: &rusqlite::Row<'_>) -> rusqlite::Result<LocalMediaItem> {
    Ok(LocalMediaItem {
        id: row.get("id")?,
        title: row.get("title")?,
        artist: row.get("artist")?,
        album: row.get("album")?,
        file_path: row.get("file_path")?,
        content_uri: row.get("content_uri")?,
        thumbnail_url: row.get("thumbnail_url")?,
        source_name: row.get("source_name")?,
        mime_type: row.get("mime_type")?,
        format: row.get("format")?,
        resolution: row.get("resolution")?,
        size_bytes: row.get::<_, i64>("size_bytes")?.max(0) as u64,
        duration_ms: row.get::<_, i64>("duration_ms")?.max(0) as u64,
        kind: MediaKind::from_str_lossy(&row.get::<_, String>("kind")?),
        is_favorite: row.get::<_, i32>("is_favorite")? != 0,
        last_played_at: row.get("last_played_at")?,
        playback_position_ms: row.get::<_, i64>("playback_position_ms")?.max(0) as u64,
        added_at: row.get("added_at")?,
        sha256_checksum: row.get("sha256_checksum")?,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn recovers_interrupted_downloads_and_persists_prefs() {
        let db = Database::open_in_memory().unwrap();
        let task = DownloadTask {
            id: "d1".into(),
            title: "Sample".into(),
            url: "https://example.com/a.mp4".into(),
            source_name: "Direct".into(),
            thumbnail_url: None,
            file_name: "a.mp4".into(),
            local_path: "/tmp/a.mp4".into(),
            temp_path: "/tmp/a.part".into(),
            mime_type: "video/mp4".into(),
            format: "MP4".into(),
            resolution: Some("720p".into()),
            kind: MediaKind::Video,
            total_bytes: 1000,
            downloaded_bytes: 500,
            speed_bytes_per_sec: 50,
            eta_seconds: 10,
            supports_range: true,
            status: DownloadStatus::Downloading,
            error_message: None,
            sha256_checksum: None,
            duration_sec: 60,
            retry_count: 0,
            created_at: 1,
            updated_at: 1,
        };
        db.upsert_download(&task).unwrap();
        assert_eq!(db.recover_interrupted_downloads().unwrap(), 1);
        let recovered = db.get_download_by_id("d1").unwrap().unwrap();
        assert_eq!(recovered.status, DownloadStatus::Paused);

        db.set_pref("language", "ar").unwrap();
        db.set_pref("max_concurrent", "4").unwrap();
        let s = db.load_settings().unwrap();
        assert_eq!(s.language, LanguageOption::Arabic);
        assert_eq!(s.max_concurrent_downloads, 4);
    }
}
