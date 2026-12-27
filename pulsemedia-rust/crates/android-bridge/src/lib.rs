//! Minimal JNI bridge between Rust core logic and Android-only OS APIs:
//! - Picture-in-Picture (`enterPictureInPictureMode`)
//! - Foreground services (`mediaPlayback` & `dataSync`)
//! - ClipboardManager read & `ACTION_SEND` share intake
//! - Scoped Storage SAF `OpenDocument` & `FileProvider` sharing
//! - `ConnectivityManager` Wi-Fi status & `StatFs` storage stats
//! - Native FFmpeg (`libpulsemedia_ffmpeg.so`) audio extraction dispatch
//!
//! All calls are gated behind `#[cfg(target_os = "android")]` so pure-Rust crates
//! compile and test cleanly on Linux/macOS/Windows hosts.

use app_core::{AppError, AppResult};
use networking::ConnectivityProbe;

#[cfg(target_os = "android")]
pub mod android_impl;

#[derive(Debug, Clone, Default)]
pub struct AndroidPaths {
    pub files_dir: String,
    pub cache_dir: String,
}

/// Asynchronous events dispatched from Android Kotlin/JNI callbacks into the Rust app loop.
#[derive(Debug, Clone)]
pub enum AndroidEvent {
    SharedText(String),
    SafFilePicked {
        content_uri: String,
        display_name: String,
        mime_type: String,
        size_bytes: u64,
    },
    DownloadAction {
        action: String,
        download_id: String,
    },
    PlaybackAction(String),
    PlaybackProgress {
        position_ms: u64,
        duration_ms: u64,
        is_playing: bool,
    },
    PipModeChanged(bool),
    LifecycleChanged(String),
    ConversionProgress {
        job_id: String,
        progress: f32,
        status_text: String,
    },
    NetworkStateChanged {
        available: bool,
        is_wifi: bool,
    },
}

/// Platform bridge trait consumed by `crates/ui` and `crates/media-engine`.
pub trait PlatformBridge: Send + Sync {
    fn enter_pip_mode(&self) -> AppResult<()>;
    fn read_clipboard_text(&self) -> Option<String>;
    fn share_file(&self, path: &str, mime_type: &str, title: &str) -> AppResult<()>;
    fn launch_saf_import(&self) -> AppResult<()>;
    fn update_download_notification(
        &self,
        download_id: &str,
        title: &str,
        progress_pct: u32,
        active_count: u32,
        is_paused: bool,
    );
    fn clear_download_notification(&self);
    #[allow(clippy::too_many_arguments)]
    fn start_or_update_playback(
        &self,
        media_id: &str,
        path_or_uri: &str,
        title: &str,
        artist: &str,
        resume_ms: u64,
        speed: f32,
        is_video: bool,
    ) -> AppResult<()>;
    fn control_playback(&self, command: &str, arg_value: i64);
    fn stat_device_storage(&self) -> (u64, u64);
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
    fn request_notification_permission(&self);
    fn set_requested_orientation(&self, mode: &str);
}

/// Fallback implementation for desktop Slint preview / unit tests.
pub struct DesktopBridge;

impl ConnectivityProbe for DesktopBridge {
    fn is_network_available(&self) -> bool {
        true
    }
    fn is_wifi_connected(&self) -> bool {
        true
    }
}

impl PlatformBridge for DesktopBridge {
    fn enter_pip_mode(&self) -> AppResult<()> {
        Err(AppError::Unsupported("PiP is only available on Android".into()))
    }
    fn read_clipboard_text(&self) -> Option<String> {
        None
    }
    fn share_file(&self, _path: &str, _mime_type: &str, _title: &str) -> AppResult<()> {
        Err(AppError::Unsupported("FileProvider share requires Android".into()))
    }
    fn launch_saf_import(&self) -> AppResult<()> {
        Err(AppError::Unsupported("SAF picker requires Android".into()))
    }
    fn update_download_notification(
        &self,
        _download_id: &str,
        _title: &str,
        _progress_pct: u32,
        _active_count: u32,
        _is_paused: bool,
    ) {
    }
    fn clear_download_notification(&self) {}
    fn start_or_update_playback(
        &self,
        _media_id: &str,
        _path_or_uri: &str,
        _title: &str,
        _artist: &str,
        _resume_ms: u64,
        _speed: f32,
        _is_video: bool,
    ) -> AppResult<()> {
        Err(AppError::Unsupported(
            "Native media playback requires Android AudioPlaybackService".into(),
        ))
    }
    fn control_playback(&self, _command: &str, _arg_value: i64) {}
    fn stat_device_storage(&self) -> (u64, u64) {
        (0, 0)
    }
    fn extract_audio_native(
        &self,
        _job_id: &str,
        _input_path: &str,
        _output_path: &str,
        _format: &str,
        _bitrate_kbps: u32,
        _preserve_original: bool,
    ) -> AppResult<()> {
        Err(AppError::Unsupported(
            "Android native FFmpeg JNI bridge is only available on Android".into(),
        ))
    }
    fn cancel_conversion_native(&self, _job_id: &str) {}
    fn request_notification_permission(&self) {}
    fn set_requested_orientation(&self, _mode: &str) {}
}
