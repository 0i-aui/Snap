use app_core::{formatters, AppError, AppResult, LocalMediaItem, MediaKind};
use database::Database;
use std::path::{Path, PathBuf};
use std::process::Stdio;
use storage::StorageManager;
use tokio::io::{AsyncBufReadExt, BufReader};
use tokio::process::Command;
use tokio::sync::watch;
use tokio_util::sync::CancellationToken;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum OutputAudioFormat {
    Mp3,
    M4a,
}

impl OutputAudioFormat {
    pub fn extension(self) -> &'static str {
        match self {
            Self::Mp3 => "mp3",
            Self::M4a => "m4a",
        }
    }

    pub fn mime(self) -> &'static str {
        match self {
            Self::Mp3 => "audio/mpeg",
            Self::M4a => "audio/mp4",
        }
    }
}

pub const SUPPORTED_BITRATES_KBPS: &[u32] = &[96, 128, 192, 256, 320];

#[derive(Debug, Clone)]
pub struct ConversionRequest {
    pub source: LocalMediaItem,
    pub output_format: OutputAudioFormat,
    pub bitrate_kbps: u32,
    pub preserve_original_stream: bool,
}

#[derive(Debug, Clone)]
pub struct ConversionProgress {
    pub progress: f32,
    pub status_text: String,
    pub output_path: Option<String>,
    pub error: Option<String>,
}

/// Abstraction implemented by `android-bridge` so Android runs FFmpeg via shared libraries
/// (`libpulsemedia_ffmpeg.so` over JNI) instead of spawning an executable from writable storage.
pub trait NativeFfmpegInvoker: Send + Sync {
    fn extract_audio_native(
        &self,
        job_id: &str,
        input_path: &str,
        output_path: &str,
        format: &str,
        bitrate_kbps: u32,
        preserve_original: bool,
    ) -> AppResult<()>;

    fn cancel_conversion_native(&self, job_id: &str);
}

/// FFmpeg-backed audio extraction & transcoding engine.
///
/// - On Android, prefer `extract_audio_via_bridge(...)` which invokes `libpulsemedia_ffmpeg.so`
///   (`libavformat`/`libavcodec`/`libswresample`) via JNI (SELinux W^X compliant).
/// - On desktop/host tests, `extract_audio(...)` executes the host `ffmpeg` binary.
pub struct FfmpegMediaEngine {
    ffmpeg_binary: PathBuf,
    storage: StorageManager,
    db: Database,
}

impl FfmpegMediaEngine {
    pub fn new(ffmpeg_binary: impl Into<PathBuf>, storage: StorageManager, db: Database) -> Self {
        Self {
            ffmpeg_binary: ffmpeg_binary.into(),
            storage,
            db,
        }
    }

    pub fn build_ffmpeg_args(&self, req: &ConversionRequest, out_path: &Path) -> Vec<String> {
        let bitrate = if SUPPORTED_BITRATES_KBPS.contains(&req.bitrate_kbps) {
            req.bitrate_kbps
        } else {
            192
        };
        let mut args = vec![
            "-nostdin".to_string(),
            "-y".to_string(),
            "-i".to_string(),
            req.source.file_path.clone(),
            "-vn".to_string(),
            "-progress".to_string(),
            "pipe:1".to_string(),
            "-nostats".to_string(),
        ];

        if req.preserve_original_stream && req.output_format == OutputAudioFormat::M4a {
            args.extend(["-c:a".into(), "copy".into()]);
        } else {
            match req.output_format {
                OutputAudioFormat::Mp3 => {
                    args.extend([
                        "-c:a".into(),
                        "libmp3lame".into(),
                        "-b:a".into(),
                        format!("{bitrate}k"),
                    ]);
                }
                OutputAudioFormat::M4a => {
                    args.extend([
                        "-c:a".into(),
                        "aac".into(),
                        "-b:a".into(),
                        format!("{bitrate}k"),
                    ]);
                }
            }
        }
        args.push(out_path.to_string_lossy().into_owned());
        args
    }

    pub async fn extract_audio(
        &self,
        req: ConversionRequest,
        cancel: CancellationToken,
        progress_tx: watch::Sender<ConversionProgress>,
    ) -> AppResult<LocalMediaItem> {
        let source_path = Path::new(&req.source.file_path);
        if !tokio::fs::try_exists(source_path).await.unwrap_or(false) {
            return Err(AppError::NotFound(format!(
                "Source media file not found: {}",
                req.source.file_path
            )));
        }

        let safe_name = formatters::sanitize_file_name(
            &format!("{}_audio", req.source.title),
            req.output_format.extension(),
        );
        let out_path = self.storage.unique_file_in(&self.storage.extracted_dir, &safe_name);
        let _ = self.storage.ensure_inside_dir(&self.storage.extracted_dir, &out_path)?;

        let applied_bitrate = if SUPPORTED_BITRATES_KBPS.contains(&req.bitrate_kbps) {
            req.bitrate_kbps
        } else {
            192
        };
        let args = self.build_ffmpeg_args(&req, &out_path);
        let mut child = Command::new(&self.ffmpeg_binary)
            .args(&args)
            .stdin(Stdio::null())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped())
            .kill_on_drop(true)
            .spawn()
            .map_err(|e| AppError::MediaProcessing(format!("Failed spawning FFmpeg: {e}")))?;

        let stdout = child
            .stdout
            .take()
            .ok_or_else(|| AppError::MediaProcessing("Missing FFmpeg stdout pipe".into()))?;
        let stderr = child.stderr.take();
        // Drain stderr concurrently so FFmpeg never deadlocks on a full OS pipe buffer.
        let stderr_task = tokio::spawn(async move {
            let mut tail = String::new();
            if let Some(err_stream) = stderr {
                let mut lines = BufReader::new(err_stream).lines();
                while let Ok(Some(line)) = lines.next_line().await {
                    if !tail.is_empty() {
                        tail.push('\n');
                    }
                    tail.push_str(&line);
                    if tail.len() > 1024 {
                        let start = tail.len() - 512;
                        let cut = tail
                            .char_indices()
                            .find(|(i, _)| *i >= start)
                            .map(|(i, _)| i)
                            .unwrap_or(0);
                        tail.drain(..cut);
                    }
                }
            }
            tail
        });

        let mut reader = BufReader::new(stdout).lines();
        let total_us = (req.source.duration_ms as f64) * 1000.0;

        loop {
            tokio::select! {
                _ = cancel.cancelled() => {
                    let _ = child.kill().await;
                    let _ = child.wait().await;
                    stderr_task.abort();
                    let _ = tokio::fs::remove_file(&out_path).await;
                    return Err(AppError::Cancelled);
                }
                line = reader.next_line() => {
                    match line {
                        Ok(Some(text)) => {
                            if let Some(us_str) = text.strip_prefix("out_time_us=") {
                                if let Ok(us) = us_str.trim().parse::<f64>() {
                                    let p = if total_us > 0.0 {
                                        (us / total_us).clamp(0.0, 0.99) as f32
                                    } else {
                                        0.5
                                    };
                                    let _ = progress_tx.send(ConversionProgress {
                                        progress: p,
                                        status_text: format!("Converting... {:.0}%", p * 100.0),
                                        output_path: None,
                                        error: None,
                                    });
                                }
                            }
                        }
                        Ok(None) => break,
                        Err(e) => {
                            let _ = child.kill().await;
                            stderr_task.abort();
                            let _ = tokio::fs::remove_file(&out_path).await;
                            return Err(AppError::MediaProcessing(e.to_string()));
                        }
                    }
                }
            }
        }

        let status = child
            .wait()
            .await
            .map_err(|e| AppError::MediaProcessing(e.to_string()))?;
        let stderr_tail = stderr_task.await.unwrap_or_default();
        if !status.success() {
            let _ = tokio::fs::remove_file(&out_path).await;
            let detail = if stderr_tail.is_empty() {
                format!("FFmpeg exited with code {:?}", status.code())
            } else {
                format!("FFmpeg exited with code {:?}: {stderr_tail}", status.code())
            };
            return Err(AppError::MediaProcessing(detail));
        }

        let size_bytes = tokio::fs::metadata(&out_path)
            .await
            .map(|m| m.len())
            .map_err(|e| AppError::Storage(e.to_string()))?;

        let resolution_label = if req.preserve_original_stream && req.output_format == OutputAudioFormat::M4a {
            "Lossless Copy".to_string()
        } else {
            format!("{applied_bitrate} kbps")
        };

        let new_item = LocalMediaItem {
            id: format!("ext_{}", uuid::Uuid::new_v4()),
            title: format!("{} (Audio)", req.source.title),
            artist: req.source.artist.clone(),
            album: "Extracted".into(),
            file_path: out_path.to_string_lossy().into_owned(),
            content_uri: None,
            thumbnail_url: req.source.thumbnail_url.clone(),
            source_name: "PulseMedia FFmpeg".into(),
            mime_type: req.output_format.mime().into(),
            format: req.output_format.extension().to_ascii_uppercase(),
            resolution: Some(resolution_label),
            size_bytes,
            duration_ms: req.source.duration_ms,
            kind: MediaKind::Audio,
            is_favorite: false,
            last_played_at: 0,
            playback_position_ms: 0,
            added_at: chrono::Utc::now().timestamp_millis(),
            sha256_checksum: None,
        };
        self.db.upsert_library_item(&new_item)?;
        let _ = progress_tx.send(ConversionProgress {
            progress: 1.0,
            status_text: "Complete".into(),
            output_path: Some(new_item.file_path.clone()),
            error: None,
        });
        Ok(new_item)
    }

    /// Runs audio extraction through an Android native JNI bridge (`libpulsemedia_ffmpeg.so`)
    /// without executing any binary from writable app storage (SELinux W^X compliant).
    pub async fn extract_audio_via_bridge(
        storage: &StorageManager,
        db: &Database,
        invoker: std::sync::Arc<dyn NativeFfmpegInvoker>,
        req: ConversionRequest,
        job_id: String,
    ) -> AppResult<LocalMediaItem> {
        let source_path = Path::new(&req.source.file_path);
        if !tokio::fs::try_exists(source_path).await.unwrap_or(false) {
            return Err(AppError::NotFound(format!(
                "Source media file not found: {}",
                req.source.file_path
            )));
        }

        let safe_name = formatters::sanitize_file_name(
            &format!("{}_audio", req.source.title),
            req.output_format.extension(),
        );
        let out_path = storage.unique_file_in(&storage.extracted_dir, &safe_name);
        let _ = storage.ensure_inside_dir(&storage.extracted_dir, &out_path)?;

        let applied_bitrate = if SUPPORTED_BITRATES_KBPS.contains(&req.bitrate_kbps) {
            req.bitrate_kbps
        } else {
            192
        };
        let input_str = req.source.file_path.clone();
        let output_str = out_path.to_string_lossy().into_owned();
        let fmt_str = req.output_format.extension().to_string();
        let preserve = req.preserve_original_stream && req.output_format == OutputAudioFormat::M4a;

        let res = tokio::task::spawn_blocking(move || {
            invoker.extract_audio_native(
                &job_id,
                &input_str,
                &output_str,
                &fmt_str,
                applied_bitrate,
                preserve,
            )
        })
        .await
        .map_err(|e| AppError::MediaProcessing(format!("Native FFmpeg worker join error: {e}")))?;

        if let Err(err) = res {
            let _ = tokio::fs::remove_file(&out_path).await;
            return Err(err);
        }

        let size_bytes = tokio::fs::metadata(&out_path)
            .await
            .map(|m| m.len())
            .map_err(|e| AppError::Storage(e.to_string()))?;

        let resolution_label = if preserve {
            "Lossless Copy".to_string()
        } else {
            format!("{applied_bitrate} kbps")
        };

        let new_item = LocalMediaItem {
            id: format!("ext_{}", uuid::Uuid::new_v4()),
            title: format!("{} (Audio)", req.source.title),
            artist: req.source.artist.clone(),
            album: "Extracted".into(),
            file_path: out_path.to_string_lossy().into_owned(),
            content_uri: None,
            thumbnail_url: req.source.thumbnail_url.clone(),
            source_name: "PulseMedia FFmpeg".into(),
            mime_type: req.output_format.mime().into(),
            format: req.output_format.extension().to_ascii_uppercase(),
            resolution: Some(resolution_label),
            size_bytes,
            duration_ms: req.source.duration_ms,
            kind: MediaKind::Audio,
            is_favorite: false,
            last_played_at: 0,
            playback_position_ms: 0,
            added_at: chrono::Utc::now().timestamp_millis(),
            sha256_checksum: None,
        };
        db.upsert_library_item(&new_item)?;
        Ok(new_item)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn builds_mp3_and_lossless_m4a_args() {
        let dir = tempfile::tempdir().unwrap();
        let storage = StorageManager::new(dir.path(), dir.path()).unwrap();
        let db = Database::open_in_memory().unwrap();
        let eng = FfmpegMediaEngine::new("ffmpeg", storage, db);
        let src = LocalMediaItem {
            id: "1".into(),
            title: "Demo".into(),
            artist: "".into(),
            album: "".into(),
            file_path: "/tmp/in.mp4".into(),
            content_uri: None,
            thumbnail_url: None,
            source_name: "".into(),
            mime_type: "video/mp4".into(),
            format: "MP4".into(),
            resolution: None,
            size_bytes: 0,
            duration_ms: 60_000,
            kind: MediaKind::Video,
            is_favorite: false,
            last_played_at: 0,
            playback_position_ms: 0,
            added_at: 0,
            sha256_checksum: None,
        };
        let mp3_args = eng.build_ffmpeg_args(
            &ConversionRequest {
                source: src.clone(),
                output_format: OutputAudioFormat::Mp3,
                bitrate_kbps: 192,
                preserve_original_stream: false,
            },
            Path::new("/tmp/out.mp3"),
        );
        assert!(mp3_args.contains(&"libmp3lame".to_string()));
        assert!(mp3_args.contains(&"192k".to_string()));

        let copy_args = eng.build_ffmpeg_args(
            &ConversionRequest {
                source: src,
                output_format: OutputAudioFormat::M4a,
                bitrate_kbps: 192,
                preserve_original_stream: true,
            },
            Path::new("/tmp/out.m4a"),
        );
        assert!(copy_args.contains(&"copy".to_string()));
    }
}
