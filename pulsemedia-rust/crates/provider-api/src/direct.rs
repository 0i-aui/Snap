use crate::MediaProvider;
use app_core::{formatters, AppError, AppResult, MediaFormatOption, MediaItem, MediaKind, ProviderInfo};
use async_trait::async_trait;
use networking::probe_head;
use regex::Regex;
use reqwest::Client;
use std::sync::OnceLock;
use url::Url;

pub struct DirectUrlProvider {
    client: Client,
    allow_http: bool,
}

impl DirectUrlProvider {
    pub fn new(client: Client) -> Self {
        Self {
            client,
            allow_http: false,
        }
    }

    pub fn with_allow_http(mut self, allow_http: bool) -> Self {
        self.allow_http = allow_http;
        self
    }
}

#[async_trait]
impl MediaProvider for DirectUrlProvider {
    fn info(&self) -> ProviderInfo {
        ProviderInfo {
            id: "direct".into(),
            name: "Direct Media URL".into(),
            description: "Authorized HTTPS direct links to MP4, WebM, MKV, MP3, M4A, OGG, or WAV.".into(),
            license_note: "User-authorized content only".into(),
            supports_search: false,
            supports_catalog: false,
            is_implemented: true,
        }
    }

    fn can_handle_url(&self, url: &str) -> bool {
        formatters::is_valid_media_url(url, self.allow_http)
    }

    async fn resolve_url(&self, url: &str) -> AppResult<MediaItem> {
        let normalized = formatters::normalize_url(url);
        if !formatters::is_valid_media_url(&normalized, self.allow_http) {
            return Err(AppError::InvalidUrl(normalized));
        }

        let head = probe_head(&self.client, &normalized).await?;
        let parsed = Url::parse(&normalized).map_err(|e| AppError::InvalidUrl(e.to_string()))?;
        let host = parsed.host_str().unwrap_or("Direct").trim_start_matches("www.").to_string();

        static DISP_RE: OnceLock<Regex> = OnceLock::new();
        let disp_re = DISP_RE.get_or_init(|| {
            Regex::new(r#"(?i)filename="?([^";]+)"?"#).expect("valid regex")
        });
        let name_from_disp = head
            .content_disposition
            .as_deref()
            .and_then(|d| disp_re.captures(d))
            .and_then(|c| c.get(1))
            .map(|m| m.as_str().to_string());
        let path_tail = parsed
            .path_segments()
            .and_then(|mut segs| segs.next_back())
            .filter(|s| !s.is_empty())
            .map(ToOwned::to_owned);
        let raw_name = name_from_disp.or(path_tail).unwrap_or_else(|| "media_file".into());
        let ext_guess = raw_name
            .rsplit_once('.')
            .map(|(_, e)| e.to_ascii_lowercase())
            .unwrap_or_default();
        let mime = head.content_type.clone().unwrap_or_default();

        let ext = match ext_guess.as_str() {
            "mp4" | "webm" | "mkv" | "mov" | "mp3" | "m4a" | "aac" | "ogg" | "wav" | "flac" => {
                ext_guess.clone()
            }
            _ if mime.contains("webm") => "webm".into(),
            _ if mime.contains("matroska") => "mkv".into(),
            _ if mime.contains("mpeg") => "mp3".into(),
            _ if mime.starts_with("audio/") && mime.contains("mp4") => "m4a".into(),
            _ if mime.contains("ogg") => "ogg".into(),
            _ if mime.contains("wav") => "wav".into(),
            _ => "mp4".into(),
        };

        let is_audio = mime.starts_with("audio/") || formatters::is_audio_extension(&ext);
        let clean_title = raw_name
            .rsplit_once('.')
            .map(|(stem, _)| stem)
            .unwrap_or(&raw_name)
            .replace(['_', '-'], " ")
            .trim()
            .to_string();
        let title = if clean_title.is_empty() { host.clone() } else { clean_title };

        let format = MediaFormatOption {
            id: format!("direct_{ext}"),
            url: normalized.clone(),
            format: ext.to_ascii_uppercase(),
            resolution: None,
            file_size_bytes: head.content_length.filter(|&n| n > 0),
            video_codec: if is_audio { None } else { head.content_type.clone() },
            audio_codec: if is_audio { head.content_type.clone() } else { Some("Included".into()) },
            frame_rate: None,
            has_audio: true,
            is_audio_only: is_audio,
            supports_range: head.accept_ranges,
        };

        Ok(MediaItem {
            id: format!("direct_{}", format_hash(&normalized)),
            title,
            source_name: host.clone(),
            source_id: "direct".into(),
            page_url: normalized,
            thumbnail_url: None,
            duration_sec: None,
            quality_label: Some(if is_audio {
                ext.to_ascii_uppercase()
            } else {
                format!("Direct {}", ext.to_ascii_uppercase())
            }),
            kind: if is_audio { MediaKind::Audio } else { MediaKind::Video },
            creator: host,
            description: head.content_type.map(|m| format!("MIME: {m}")).unwrap_or_default(),
            license: "Authorized Direct URL".into(),
            downloads_count: 0,
            formats: vec![format],
        })
    }

    async fn search(&self, _query: &str, _kind: Option<MediaKind>, _limit: usize) -> AppResult<Vec<MediaItem>> {
        Ok(Vec::new())
    }

    async fn fetch_trending(
        &self,
        _kind: MediaKind,
        _category: Option<&str>,
        _limit: usize,
    ) -> AppResult<Vec<MediaItem>> {
        Ok(Vec::new())
    }
}

fn format_hash(input: &str) -> u64 {
    // Deterministic 64-bit FNV-1a hash so direct URL item IDs stay stable across restarts.
    const OFFSET_BASIS: u64 = 0xcbf29ce484222325;
    const PRIME: u64 = 0x100000001b3;
    let mut hash = OFFSET_BASIS;
    for byte in input.as_bytes() {
        hash ^= u64::from(*byte);
        hash = hash.wrapping_mul(PRIME);
    }
    hash
}
