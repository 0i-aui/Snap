use app_core::{
    formatters, AppError, AppResult, AppSettings, DownloadStatus, DownloadTask, LocalMediaItem,
    MediaFormatOption, MediaItem, MediaKind,
};
use database::Database;
use futures_util::StreamExt;
use networking::ConnectivityProbe;
use reqwest::Client;
use sha2::{Digest, Sha256};
use std::collections::HashMap;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex, MutexGuard};
use std::time::{Duration, Instant};
use storage::StorageManager;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::sync::{mpsc, watch, RwLock, Semaphore};
use tokio_util::sync::CancellationToken;

#[derive(Debug, Clone)]
pub enum DownloadEvent {
    Updated(DownloadTask),
    Completed(DownloadTask),
    Failed { id: String, error: String },
}

struct ActiveTask {
    run_id: u64,
    token: CancellationToken,
    intent: DownloadStatus,
    done_rx: watch::Receiver<bool>,
}

#[derive(Clone)]
pub struct DownloadEngine {
    client: Client,
    db: Database,
    storage: StorageManager,
    connectivity: Arc<dyn ConnectivityProbe>,
    settings: Arc<RwLock<AppSettings>>,
    semaphore: Arc<RwLock<Arc<Semaphore>>>,
    tokens: Arc<Mutex<HashMap<String, ActiveTask>>>,
    next_run_id: Arc<AtomicU64>,
    allow_http: bool,
    events_tx: Option<mpsc::UnboundedSender<DownloadEvent>>,
}

struct ProgressSnapshot {
    downloaded: u64,
    total_bytes: u64,
    accept_ranges: bool,
}

enum TransferOutcome {
    Completed,
    Cancelled(ProgressSnapshot),
}

impl DownloadEngine {
    pub fn new(
        client: Client,
        db: Database,
        storage: StorageManager,
        connectivity: Arc<dyn ConnectivityProbe>,
        initial_settings: AppSettings,
        events_tx: Option<mpsc::UnboundedSender<DownloadEvent>>,
    ) -> Self {
        let max_c = initial_settings.max_concurrent_downloads.clamp(1, 4) as usize;
        Self {
            client,
            db,
            storage,
            connectivity,
            settings: Arc::new(RwLock::new(initial_settings)),
            semaphore: Arc::new(RwLock::new(Arc::new(Semaphore::new(max_c)))),
            tokens: Arc::new(Mutex::new(HashMap::new())),
            next_run_id: Arc::new(AtomicU64::new(1)),
            allow_http: false,
            events_tx,
        }
    }

    pub fn with_allow_http(mut self, allow_http: bool) -> Self {
        self.allow_http = allow_http;
        self
    }

    fn lock_tokens(&self) -> MutexGuard<'_, HashMap<String, ActiveTask>> {
        self.tokens.lock().unwrap_or_else(|e| e.into_inner())
    }

    pub async fn update_settings(&self, new_settings: AppSettings) {
        let max_c = new_settings.max_concurrent_downloads.clamp(1, 4) as usize;
        *self.settings.write().await = new_settings;
        *self.semaphore.write().await = Arc::new(Semaphore::new(max_c));
    }

    pub async fn enqueue(&self, item: &MediaItem, format: &MediaFormatOption) -> AppResult<DownloadTask> {
        let settings = self.settings.read().await.clone();
        if !formatters::is_valid_media_url(&format.url, self.allow_http) {
            return Err(AppError::InvalidUrl(format.url.clone()));
        }
        if settings.wifi_only_downloads && !self.connectivity.is_wifi_connected() {
            return Err(AppError::WifiRequired);
        }
        if let Some(existing) = self.db.find_download_by_url(&format.url)? {
            if existing.status != DownloadStatus::Failed {
                return Err(AppError::Duplicate(existing.url));
            }
            // Replace previous failed entry cleanly instead of accumulating duplicate rows.
            let _ = std::fs::remove_file(&existing.temp_path);
            let _ = self.db.delete_download(&existing.id);
        }

        let id = uuid::Uuid::new_v4().to_string();
        let ext = format.format.to_ascii_lowercase();
        let raw_name = match &format.resolution {
            Some(r) => format!("{}_{}", item.title, r),
            None => format!("{}_{}", item.title, format.format),
        };
        let safe_name = formatters::sanitize_file_name(&raw_name, &ext);
        let final_path = self.storage.unique_file_in(&self.storage.downloads_dir, &safe_name);
        let part_path = self.storage.temp_dir.join(format!("{id}.part"));
        let now = chrono::Utc::now().timestamp_millis();
        let kind = if format.is_audio_only || formatters::is_audio_extension(&ext) {
            MediaKind::Audio
        } else {
            MediaKind::Video
        };

        let task = DownloadTask {
            id: id.clone(),
            title: item.title.clone(),
            url: format.url.clone(),
            source_name: item.source_name.clone(),
            thumbnail_url: item.thumbnail_url.clone(),
            file_name: final_path
                .file_name()
                .and_then(|s| s.to_str())
                .unwrap_or(&safe_name)
                .to_string(),
            local_path: final_path.to_string_lossy().into_owned(),
            temp_path: part_path.to_string_lossy().into_owned(),
            mime_type: formatters::guess_mime_from_extension(&ext).to_string(),
            format: format.format.clone(),
            resolution: format.resolution.clone(),
            kind,
            total_bytes: format.file_size_bytes.unwrap_or(0),
            downloaded_bytes: 0,
            speed_bytes_per_sec: 0,
            eta_seconds: 0,
            supports_range: format.supports_range,
            status: DownloadStatus::Queued,
            error_message: None,
            sha256_checksum: None,
            duration_sec: item.duration_sec.unwrap_or(0),
            retry_count: 0,
            created_at: now,
            updated_at: now,
        };

        self.db.upsert_download(&task)?;
        self.emit(DownloadEvent::Updated(task.clone()));
        self.spawn_task(id);
        Ok(task)
    }

    pub fn spawn_task(&self, id: String) {
        let token = CancellationToken::new();
        let (done_tx, done_rx) = watch::channel(false);
        let run_id = self.next_run_id.fetch_add(1, Ordering::Relaxed);
        let prev_done_rx = {
            let mut map = self.lock_tokens();
            if let Some(existing) = map.get(&id) {
                if !existing.token.is_cancelled() {
                    return;
                }
                let prev = existing.done_rx.clone();
                map.insert(
                    id.clone(),
                    ActiveTask {
                        run_id,
                        token: token.clone(),
                        intent: DownloadStatus::Downloading,
                        done_rx,
                    },
                );
                Some(prev)
            } else {
                map.insert(
                    id.clone(),
                    ActiveTask {
                        run_id,
                        token: token.clone(),
                        intent: DownloadStatus::Downloading,
                        done_rx,
                    },
                );
                None
            }
        };

        let engine = self.clone();
        tokio::spawn(async move {
            if let Some(mut prev_rx) = prev_done_rx {
                tokio::select! {
                    _ = prev_rx.wait_for(|&done| done) => {}
                    _ = token.cancelled() => {
                        engine.finish_cancelled(&id, run_id, None).await;
                        engine.remove_active_if_matches(&id, run_id);
                        let _ = done_tx.send(true);
                        return;
                    }
                }
            }

            let sem = engine.semaphore.read().await.clone();
            let permit = match sem.acquire_owned().await {
                Ok(p) => p,
                Err(_) => {
                    engine.remove_active_if_matches(&id, run_id);
                    let _ = done_tx.send(true);
                    return;
                }
            };

            engine.execute_download(&id, run_id, &token).await;
            drop(permit);
            engine.remove_active_if_matches(&id, run_id);
            let _ = done_tx.send(true);
        });
    }

    fn remove_active_if_matches(&self, id: &str, run_id: u64) {
        let mut map = self.lock_tokens();
        if map.get(id).map(|t| t.run_id) == Some(run_id) {
            map.remove(id);
        }
    }

    fn active_intent_if_current(&self, id: &str, run_id: u64) -> Option<DownloadStatus> {
        let map = self.lock_tokens();
        map.get(id)
            .filter(|t| t.run_id == run_id)
            .map(|t| t.intent)
    }

    pub fn pause(&self, id: &str) -> AppResult<()> {
        let has_active = {
            let mut map = self.lock_tokens();
            if let Some(entry) = map.get_mut(id) {
                entry.intent = DownloadStatus::Paused;
                entry.token.cancel();
                true
            } else {
                false
            }
        };
        if !has_active {
            self.db.update_download_status(id, DownloadStatus::Paused)?;
            if let Some(t) = self.db.get_download_by_id(id)? {
                self.emit(DownloadEvent::Updated(t));
            }
        }
        Ok(())
    }

    pub async fn resume(&self, id: &str) -> AppResult<()> {
        let settings = self.settings.read().await.clone();
        if settings.wifi_only_downloads && !self.connectivity.is_wifi_connected() {
            return Err(AppError::WifiRequired);
        }
        self.db.update_download_status(id, DownloadStatus::Queued)?;
        if let Some(t) = self.db.get_download_by_id(id)? {
            self.emit(DownloadEvent::Updated(t));
        }
        self.spawn_task(id.to_string());
        Ok(())
    }

    pub fn cancel(&self, id: &str) -> AppResult<()> {
        let has_active = {
            let mut map = self.lock_tokens();
            if let Some(entry) = map.get_mut(id) {
                entry.intent = DownloadStatus::Cancelled;
                entry.token.cancel();
                true
            } else {
                false
            }
        };
        // When an active task exists, let the worker drop its file handle and remove `.part`
        // inside finish_cancelled() to avoid writing to an unlinked inode or racing finalization.
        if !has_active {
            if let Some(task) = self.db.get_download_by_id(id)? {
                let _ = std::fs::remove_file(&task.temp_path);
            }
            self.db.update_download_status(id, DownloadStatus::Cancelled)?;
            if let Some(task) = self.db.get_download_by_id(id)? {
                self.emit(DownloadEvent::Updated(task));
            }
        }
        Ok(())
    }

    pub fn delete(&self, id: &str) -> AppResult<()> {
        let _ = self.cancel(id);
        if let Some(task) = self.db.get_download_by_id(id)? {
            let _ = std::fs::remove_file(&task.temp_path);
            let _ = std::fs::remove_file(&task.local_path);
        }
        self.db.delete_download(id)?;
        Ok(())
    }

    async fn finish_cancelled(&self, id: &str, run_id: u64, snapshot: Option<ProgressSnapshot>) {
        // If a newer run already superseded this one, leave DB and `.part` untouched.
        let Some(intent) = self.active_intent_if_current(id, run_id) else {
            return;
        };
        match intent {
            DownloadStatus::Cancelled => {
                if let Ok(Some(task)) = self.db.get_download_by_id(id) {
                    let _ = tokio::fs::remove_file(&task.temp_path).await;
                }
                let _ = self.db.update_download_status(id, DownloadStatus::Cancelled);
            }
            _ => {
                if let Some(snap) = snapshot {
                    let _ = self.db.update_download_progress(
                        id,
                        snap.downloaded,
                        snap.total_bytes,
                        0,
                        0,
                        snap.accept_ranges,
                        DownloadStatus::Paused,
                    );
                } else {
                    let _ = self.db.update_download_status(id, DownloadStatus::Paused);
                }
            }
        }
        if let Ok(Some(updated)) = self.db.get_download_by_id(id) {
            self.emit(DownloadEvent::Updated(updated));
        }
    }

    async fn execute_download(&self, id: &str, run_id: u64, token: &CancellationToken) {
        let Ok(Some(task)) = self.db.get_download_by_id(id) else {
            return;
        };
        let settings = self.settings.read().await.clone();
        let max_retries = settings.auto_retry_count.clamp(0, 5);
        let mut attempt = 0u32;
        let mut if_range_validator: Option<String> = None;

        loop {
            match self
                .attempt_transfer(&task, &settings, token, &mut if_range_validator)
                .await
            {
                Ok(TransferOutcome::Completed) => return,
                Ok(TransferOutcome::Cancelled(snap)) => {
                    self.finish_cancelled(id, run_id, Some(snap)).await;
                    return;
                }
                Err(AppError::Cancelled) => {
                    self.finish_cancelled(id, run_id, None).await;
                    return;
                }
                Err(e) => {
                    if token.is_cancelled() {
                        self.finish_cancelled(id, run_id, None).await;
                        return;
                    }
                    attempt += 1;
                    if !is_retryable_error(&e) || attempt > max_retries {
                        let msg = e.to_string();
                        let _ = self
                            .db
                            .mark_download_failed(id, &msg, task.retry_count + attempt);
                        self.emit(DownloadEvent::Failed {
                            id: id.to_string(),
                            error: msg,
                        });
                        return;
                    }
                    tokio::select! {
                        _ = tokio::time::sleep(Duration::from_millis(1500 * attempt as u64)) => {}
                        _ = token.cancelled() => {
                            self.finish_cancelled(id, run_id, None).await;
                            return;
                        }
                    }
                }
            }
        }
    }

    async fn attempt_transfer(
        &self,
        task: &DownloadTask,
        settings: &AppSettings,
        token: &CancellationToken,
        if_range_validator: &mut Option<String>,
    ) -> AppResult<TransferOutcome> {
        if token.is_cancelled() {
            return Err(AppError::Cancelled);
        }
        if settings.wifi_only_downloads && !self.connectivity.is_wifi_connected() {
            return Err(AppError::WifiRequired);
        }

        let part_path = Path::new(&task.temp_path);
        let existing_bytes = tokio::fs::metadata(part_path)
            .await
            .map(|m| m.len())
            .unwrap_or(0);

        let mut req = self.client.get(&task.url);
        if existing_bytes > 0 {
            req = req.header(reqwest::header::RANGE, format!("bytes={existing_bytes}-"));
            if let Some(validator) = if_range_validator.as_deref() {
                req = req.header(reqwest::header::IF_RANGE, validator);
            }
        }

        let _ = self
            .db
            .update_download_status(&task.id, DownloadStatus::Downloading);
        let resp = req
            .send()
            .await
            .map_err(|e| AppError::Network(e.to_string()))?;

        let status = resp.status();
        if status.as_u16() == 416 {
            let content_range_total = resp
                .headers()
                .get(reqwest::header::CONTENT_RANGE)
                .and_then(|v| v.to_str().ok())
                .and_then(parse_content_range_total);
            if let Some(total) = content_range_total {
                if total > 0 && existing_bytes == total {
                    self.finalize_download(task, part_path, token).await?;
                    return Ok(TransferOutcome::Completed);
                }
            }
            // Corrupt or mismatched `.part` file: remove and restart cleanly.
            let _ = tokio::fs::remove_file(part_path).await;
            let _ = self.db.update_download_progress(
                &task.id,
                0,
                task.total_bytes,
                0,
                0,
                false,
                DownloadStatus::Queued,
            );
            *if_range_validator = None;
            return Err(AppError::Network(
                "HTTP 416 range mismatch; restarting download from byte 0".into(),
            ));
        }
        if !status.is_success() && status.as_u16() != 206 {
            return Err(AppError::Http {
                status: status.as_u16(),
                message: status.canonical_reason().unwrap_or("Error").to_string(),
            });
        }

        // Capture ETag (preferred) or Last-Modified for safe subsequent Range resumes.
        let validator = resp
            .headers()
            .get(reqwest::header::ETAG)
            .or_else(|| resp.headers().get(reqwest::header::LAST_MODIFIED))
            .and_then(|v| v.to_str().ok())
            .filter(|s| !s.is_empty() && !s.starts_with("W/"))
            .map(ToOwned::to_owned);
        if validator.is_some() {
            *if_range_validator = validator;
        }

        let is_partial = status.as_u16() == 206;
        if is_partial {
            if let Some(cr) = resp
                .headers()
                .get(reqwest::header::CONTENT_RANGE)
                .and_then(|v| v.to_str().ok())
            {
                if let Some(start) = parse_content_range_start(cr) {
                    if start != existing_bytes {
                        let _ = tokio::fs::remove_file(part_path).await;
                        let _ = self.db.update_download_progress(
                            &task.id,
                            0,
                            task.total_bytes,
                            0,
                            0,
                            true,
                            DownloadStatus::Queued,
                        );
                        *if_range_validator = None;
                        return Err(AppError::Network(format!(
                            "Content-Range start mismatch (expected {existing_bytes}, got {start})"
                        )));
                    }
                }
            }
        }

        let accept_ranges = is_partial
            || resp
                .headers()
                .get(reqwest::header::ACCEPT_RANGES)
                .and_then(|v| v.to_str().ok())
                .map(|s| s.eq_ignore_ascii_case("bytes"))
                .unwrap_or(false);

        let content_len = resp.content_length().unwrap_or(0);
        let content_range_total = resp
            .headers()
            .get(reqwest::header::CONTENT_RANGE)
            .and_then(|v| v.to_str().ok())
            .and_then(parse_content_range_total);
        let total_bytes = if is_partial {
            content_range_total.unwrap_or(existing_bytes + content_len)
        } else if content_len > 0 {
            content_len
        } else {
            task.total_bytes
        };

        let mut file = if is_partial {
            tokio::fs::OpenOptions::new()
                .create(true)
                .append(true)
                .open(part_path)
                .await
                .map_err(|e| AppError::Storage(e.to_string()))?
        } else {
            if existing_bytes > 0 {
                // Server ignored Range and sent 200 OK: reset persisted offset immediately.
                let _ = self.db.update_download_progress(
                    &task.id,
                    0,
                    total_bytes,
                    0,
                    0,
                    accept_ranges,
                    DownloadStatus::Downloading,
                );
            }
            tokio::fs::File::create(part_path)
                .await
                .map_err(|e| AppError::Storage(e.to_string()))?
        };

        let mut downloaded = if is_partial { existing_bytes } else { 0 };
        let mut stream = resp.bytes_stream();
        let mut last_report = Instant::now();
        let mut bytes_since_report = 0u64;

        loop {
            tokio::select! {
                _ = token.cancelled() => {
                    let _ = file.flush().await;
                    drop(file);
                    return Ok(TransferOutcome::Cancelled(ProgressSnapshot {
                        downloaded,
                        total_bytes,
                        accept_ranges,
                    }));
                }
                chunk = stream.next() => {
                    match chunk {
                        Some(Ok(bytes)) => {
                            file.write_all(&bytes).await.map_err(|e| AppError::Storage(e.to_string()))?;
                            downloaded += bytes.len() as u64;
                            bytes_since_report += bytes.len() as u64;

                            let elapsed = last_report.elapsed();
                            if elapsed >= Duration::from_millis(450) {
                                let secs = elapsed.as_secs_f64().max(0.001);
                                let speed = (bytes_since_report as f64 / secs) as u64;
                                let eta = if total_bytes > downloaded && speed > 0 {
                                    (total_bytes - downloaded) / speed
                                } else {
                                    0
                                };
                                let _ = self.db.update_download_progress(
                                    &task.id,
                                    downloaded,
                                    total_bytes,
                                    speed,
                                    eta,
                                    accept_ranges,
                                    DownloadStatus::Downloading,
                                );
                                if let Ok(Some(updated)) = self.db.get_download_by_id(&task.id) {
                                    self.emit(DownloadEvent::Updated(updated));
                                }
                                last_report = Instant::now();
                                bytes_since_report = 0;
                            }
                        }
                        Some(Err(e)) => return Err(AppError::Network(e.to_string())),
                        None => break,
                    }
                }
            }
        }

        file.flush()
            .await
            .map_err(|e| AppError::Storage(e.to_string()))?;
        drop(file);
        self.finalize_download(task, part_path, token).await?;
        Ok(TransferOutcome::Completed)
    }

    async fn finalize_download(
        &self,
        task: &DownloadTask,
        part_path: &Path,
        token: &CancellationToken,
    ) -> AppResult<()> {
        // Compute full SHA-256 on the temp file before moving it into downloads_dir.
        let checksum = compute_sha256(part_path).await?;
        if token.is_cancelled() {
            return Err(AppError::Cancelled);
        }

        let storage = self.storage.clone();
        let part_buf: PathBuf = part_path.to_path_buf();
        let target_buf: PathBuf = PathBuf::from(&task.local_path);
        let final_size = tokio::task::spawn_blocking(move || {
            storage.finalize_part_file(&part_buf, &target_buf)
        })
        .await
        .map_err(|e| AppError::Storage(format!("Finalize task join error: {e}")))??;

        let library_item = LocalMediaItem {
            id: format!("dl_{}", task.id),
            title: task.title.clone(),
            artist: task.source_name.clone(),
            album: "Downloads".into(),
            file_path: task.local_path.clone(),
            content_uri: None,
            thumbnail_url: task.thumbnail_url.clone(),
            source_name: task.source_name.clone(),
            mime_type: task.mime_type.clone(),
            format: task.format.clone(),
            resolution: task.resolution.clone(),
            size_bytes: final_size,
            duration_ms: task.duration_sec * 1000,
            kind: task.kind,
            is_favorite: false,
            last_played_at: 0,
            playback_position_ms: 0,
            added_at: chrono::Utc::now().timestamp_millis(),
            sha256_checksum: Some(checksum.clone()),
        };

        self.db.complete_download_and_index(
            &task.id,
            final_size,
            &checksum,
            &task.local_path,
            &library_item,
        )?;

        if let Ok(Some(done)) = self.db.get_download_by_id(&task.id) {
            self.emit(DownloadEvent::Completed(done));
        }
        Ok(())
    }

    fn emit(&self, event: DownloadEvent) {
        if let Some(tx) = &self.events_tx {
            let _ = tx.send(event);
        }
    }
}

fn is_retryable_error(err: &AppError) -> bool {
    match err {
        AppError::Network(_) => true,
        AppError::Http { status, .. } => matches!(*status, 408 | 429 | 500..=599),
        _ => false,
    }
}

fn parse_content_range_total(header: &str) -> Option<u64> {
    let (_, total_part) = header.trim().rsplit_once('/')?;
    if total_part == "*" {
        None
    } else {
        total_part.trim().parse::<u64>().ok()
    }
}

fn parse_content_range_start(header: &str) -> Option<u64> {
    let rest = header.trim().strip_prefix("bytes ")?;
    let (range_part, _) = rest.split_once('/')?;
    let (start_part, _) = range_part.split_once('-')?;
    start_part.trim().parse::<u64>().ok()
}

async fn compute_sha256(path: &Path) -> AppResult<String> {
    let mut file = tokio::fs::File::open(path)
        .await
        .map_err(|e| AppError::Storage(e.to_string()))?;
    let mut hasher = Sha256::new();
    let mut buf = vec![0u8; 32 * 1024];
    loop {
        let n = file
            .read(&mut buf)
            .await
            .map_err(|e| AppError::Storage(e.to_string()))?;
        if n == 0 {
            break;
        }
        hasher.update(&buf[..n]);
    }
    Ok(hex::encode(hasher.finalize()))
}
