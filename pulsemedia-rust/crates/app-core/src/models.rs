use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum NavTab {
    Home,
    Discover,
    Music,
    Downloads,
    Library,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ThemeMode {
    Dark,
    Light,
    System,
}

impl ThemeMode {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Dark => "dark",
            Self::Light => "light",
            Self::System => "system",
        }
    }

    pub fn from_str_lossy(value: Option<&str>) -> Self {
        match value {
            Some("light") => Self::Light,
            Some("system") => Self::System,
            _ => Self::Dark,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum AccentOption {
    Coral,
    Teal,
    Amber,
    Violet,
}

impl AccentOption {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Coral => "coral",
            Self::Teal => "teal",
            Self::Amber => "amber",
            Self::Violet => "violet",
        }
    }

    pub fn from_str_lossy(value: Option<&str>) -> Self {
        match value {
            Some("teal") => Self::Teal,
            Some("amber") => Self::Amber,
            Some("violet") => Self::Violet,
            _ => Self::Coral,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum LanguageOption {
    English,
    Arabic,
}

impl LanguageOption {
    pub fn code(self) -> &'static str {
        match self {
            Self::English => "en",
            Self::Arabic => "ar",
        }
    }

    pub fn is_rtl(self) -> bool {
        matches!(self, Self::Arabic)
    }

    pub fn from_code(value: Option<&str>) -> Self {
        match value {
            Some("ar") => Self::Arabic,
            _ => Self::English,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum DownloadStatus {
    Queued,
    Downloading,
    Paused,
    Completed,
    Failed,
    Cancelled,
}

impl DownloadStatus {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Queued => "queued",
            Self::Downloading => "downloading",
            Self::Paused => "paused",
            Self::Completed => "completed",
            Self::Failed => "failed",
            Self::Cancelled => "cancelled",
        }
    }

    pub fn from_str_lossy(value: &str) -> Self {
        match value {
            "downloading" => Self::Downloading,
            "paused" => Self::Paused,
            "completed" => Self::Completed,
            "failed" => Self::Failed,
            "cancelled" => Self::Cancelled,
            _ => Self::Queued,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum MediaKind {
    Video,
    Audio,
}

impl MediaKind {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Video => "video",
            Self::Audio => "audio",
        }
    }

    pub fn from_str_lossy(value: &str) -> Self {
        match value {
            "audio" => Self::Audio,
            _ => Self::Video,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum RepeatMode {
    Off,
    All,
    One,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum SortOrder {
    DateDesc,
    NameAsc,
    SizeDesc,
    DurationDesc,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum PlayerOrientation {
    Auto,
    Landscape,
    Portrait,
}

impl PlayerOrientation {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Auto => "auto",
            Self::Landscape => "landscape",
            Self::Portrait => "portrait",
        }
    }

    pub fn from_str_lossy(value: Option<&str>) -> Self {
        match value {
            Some("landscape") => Self::Landscape,
            Some("portrait") => Self::Portrait,
            _ => Self::Auto,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum AspectRatioMode {
    Fit,
    Fill,
    Ratio16x9,
    Ratio4x3,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct MediaFormatOption {
    pub id: String,
    pub url: String,
    pub format: String,
    pub resolution: Option<String>,
    pub file_size_bytes: Option<u64>,
    pub video_codec: Option<String>,
    pub audio_codec: Option<String>,
    pub frame_rate: Option<u32>,
    pub has_audio: bool,
    pub is_audio_only: bool,
    pub supports_range: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct MediaItem {
    pub id: String,
    pub title: String,
    pub source_name: String,
    pub source_id: String,
    pub page_url: String,
    pub thumbnail_url: Option<String>,
    pub duration_sec: Option<u64>,
    pub quality_label: Option<String>,
    pub kind: MediaKind,
    pub creator: String,
    pub description: String,
    pub license: String,
    pub downloads_count: u64,
    pub formats: Vec<MediaFormatOption>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DownloadTask {
    pub id: String,
    pub title: String,
    pub url: String,
    pub source_name: String,
    pub thumbnail_url: Option<String>,
    pub file_name: String,
    pub local_path: String,
    pub temp_path: String,
    pub mime_type: String,
    pub format: String,
    pub resolution: Option<String>,
    pub kind: MediaKind,
    pub total_bytes: u64,
    pub downloaded_bytes: u64,
    pub speed_bytes_per_sec: u64,
    pub eta_seconds: u64,
    pub supports_range: bool,
    pub status: DownloadStatus,
    pub error_message: Option<String>,
    pub sha256_checksum: Option<String>,
    pub duration_sec: u64,
    pub retry_count: u32,
    pub created_at: i64,
    pub updated_at: i64,
}

impl DownloadTask {
    pub fn progress(&self) -> f32 {
        if self.total_bytes > 0 {
            (self.downloaded_bytes as f32 / self.total_bytes as f32).clamp(0.0, 1.0)
        } else {
            0.0
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct LocalMediaItem {
    pub id: String,
    pub title: String,
    pub artist: String,
    pub album: String,
    pub file_path: String,
    pub content_uri: Option<String>,
    pub thumbnail_url: Option<String>,
    pub source_name: String,
    pub mime_type: String,
    pub format: String,
    pub resolution: Option<String>,
    pub size_bytes: u64,
    pub duration_ms: u64,
    pub kind: MediaKind,
    pub is_favorite: bool,
    pub last_played_at: i64,
    pub playback_position_ms: u64,
    pub added_at: i64,
    pub sha256_checksum: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PlaylistWithCount {
    pub id: i64,
    pub name: String,
    pub track_count: u64,
    pub created_at: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct BrowsingHistoryEntry {
    pub url: String,
    pub title: String,
    pub source_name: String,
    pub thumbnail_url: Option<String>,
    pub timestamp: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SubtitleCue {
    pub start_ms: u64,
    pub end_ms: u64,
    pub text: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ProviderInfo {
    pub id: String,
    pub name: String,
    pub description: String,
    pub license_note: String,
    pub supports_search: bool,
    pub supports_catalog: bool,
    pub is_implemented: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct StorageInfo {
    pub used_app_bytes: u64,
    pub cache_temp_bytes: u64,
    pub available_device_bytes: u64,
    pub total_device_bytes: u64,
    pub download_dir_label: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AppSettings {
    pub theme_mode: ThemeMode,
    pub accent_option: AccentOption,
    pub language: LanguageOption,
    pub max_concurrent_downloads: u32,
    pub wifi_only_downloads: bool,
    pub download_notifications: bool,
    pub default_format: String,
    pub default_quality: String,
    pub auto_retry_count: u32,
    pub default_playback_speed: f32,
    pub remember_playback_position: bool,
    pub auto_play_next: bool,
    pub background_audio: bool,
    pub default_orientation: PlayerOrientation,
}

impl Default for AppSettings {
    fn default() -> Self {
        Self {
            theme_mode: ThemeMode::Dark,
            accent_option: AccentOption::Coral,
            language: LanguageOption::English,
            max_concurrent_downloads: 2,
            wifi_only_downloads: false,
            download_notifications: true,
            default_format: "MP4".to_string(),
            default_quality: "720p".to_string(),
            auto_retry_count: 2,
            default_playback_speed: 1.0,
            remember_playback_position: true,
            auto_play_next: true,
            background_audio: true,
            default_orientation: PlayerOrientation::Auto,
        }
    }
}
