use crate::MediaProvider;
use app_core::{AppError, AppResult, MediaFormatOption, MediaItem, MediaKind, ProviderInfo};
use async_trait::async_trait;
use regex::Regex;
use reqwest::Client;
use serde::Deserialize;
use serde_json::Value;
use std::collections::HashSet;
use std::sync::OnceLock;
use url::Url;

pub struct InternetArchiveProvider {
    client: Client,
}

#[derive(Debug, Deserialize)]
struct SearchEnvelope {
    response: Option<SearchResponse>,
}

#[derive(Debug, Deserialize)]
struct SearchResponse {
    docs: Option<Vec<SearchDoc>>,
}

#[derive(Debug, Deserialize)]
struct SearchDoc {
    identifier: Option<String>,
    title: Option<Value>,
    creator: Option<Value>,
    mediatype: Option<String>,
    description: Option<Value>,
    downloads: Option<u64>,
}

#[derive(Debug, Deserialize)]
struct MetadataEnvelope {
    metadata: Option<ItemMetadata>,
    files: Option<Vec<FileEntry>>,
}

#[derive(Debug, Deserialize)]
struct ItemMetadata {
    title: Option<Value>,
    creator: Option<Value>,
    artist: Option<Value>,
    description: Option<Value>,
    licenseurl: Option<String>,
    mediatype: Option<String>,
}

#[derive(Debug, Deserialize)]
struct FileEntry {
    name: Option<String>,
    size: Option<Value>,
    height: Option<Value>,
    length: Option<Value>,
    format: Option<String>,
}

impl InternetArchiveProvider {
    pub fn new(client: Client) -> Self {
        Self { client }
    }

    pub async fn fetch_item_details(&self, identifier: &str) -> AppResult<MediaItem> {
        let endpoint = format!("https://archive.org/metadata/{}", encode_segment(identifier));
        let resp = self
            .client
            .get(endpoint)
            .send()
            .await
            .map_err(|e| AppError::Network(e.to_string()))?;
        if !resp.status().is_success() {
            return Err(AppError::Http {
                status: resp.status().as_u16(),
                message: "Archive metadata error".into(),
            });
        }
        let body = resp.text().await.map_err(|e| AppError::Network(e.to_string()))?;
        parse_item_metadata(identifier, &body)
    }

    async fn execute_search(
        &self,
        lucene: &str,
        limit: usize,
        expected_kind: Option<MediaKind>,
    ) -> AppResult<Vec<MediaItem>> {
        let mut url = Url::parse("https://archive.org/advancedsearch.php")
            .map_err(|e| AppError::Network(e.to_string()))?;
        url.query_pairs_mut()
            .append_pair("q", lucene)
            .append_pair("fl[]", "identifier")
            .append_pair("fl[]", "title")
            .append_pair("fl[]", "creator")
            .append_pair("fl[]", "mediatype")
            .append_pair("fl[]", "downloads")
            .append_pair("fl[]", "description")
            .append_pair("sort[]", "downloads desc")
            .append_pair("rows", &limit.to_string())
            .append_pair("page", "1")
            .append_pair("output", "json");

        let resp = self
            .client
            .get(url)
            .send()
            .await
            .map_err(|e| AppError::Network(e.to_string()))?;
        if !resp.status().is_success() {
            return Err(AppError::Http {
                status: resp.status().as_u16(),
                message: "Archive search error".into(),
            });
        }
        let body = resp.text().await.map_err(|e| AppError::Network(e.to_string()))?;
        parse_search_json(&body, expected_kind)
    }
}

#[async_trait]
impl MediaProvider for InternetArchiveProvider {
    fn info(&self) -> ProviderInfo {
        ProviderInfo {
            id: "internet_archive".into(),
            name: "Internet Archive".into(),
            description: "Documented public-domain & Creative Commons video and audio catalog.".into(),
            license_note: "Open License / Public Domain".into(),
            supports_search: true,
            supports_catalog: true,
            is_implemented: true,
        }
    }

    fn can_handle_url(&self, url: &str) -> bool {
        let lower = url.to_ascii_lowercase();
        lower.contains("archive.org/details/") || lower.contains("archive.org/download/")
    }

    async fn resolve_url(&self, url: &str) -> AppResult<MediaItem> {
        static ID_RE: OnceLock<Regex> = OnceLock::new();
        let re = ID_RE.get_or_init(|| {
            Regex::new(r"(?i)archive\.org/(?:details|download)/([^/?#]+)").expect("valid regex")
        });
        let id = re
            .captures(url)
            .and_then(|c| c.get(1))
            .map(|m| m.as_str())
            .ok_or_else(|| AppError::InvalidUrl("Not an Internet Archive item URL".into()))?;
        self.fetch_item_details(id).await
    }

    async fn search(&self, query: &str, kind: Option<MediaKind>, limit: usize) -> AppResult<Vec<MediaItem>> {
        let clean = sanitize_lucene_query(query);
        if clean.is_empty() {
            return Ok(Vec::new());
        }
        let type_clause = match kind {
            Some(MediaKind::Video) => " AND mediatype:movies",
            Some(MediaKind::Audio) => " AND mediatype:audio",
            None => " AND (mediatype:movies OR mediatype:audio)",
        };
        self.execute_search(&format!("({clean}){type_clause}"), limit, kind).await
    }

    async fn fetch_trending(
        &self,
        kind: MediaKind,
        category: Option<&str>,
        limit: usize,
    ) -> AppResult<Vec<MediaItem>> {
        let media = match kind {
            MediaKind::Video => "movies",
            MediaKind::Audio => "audio",
        };
        let clause = match (kind, category) {
            (MediaKind::Video, Some("Animation")) => "collection:(animationandcartoons OR prelinger)",
            (MediaKind::Video, Some("Science")) => "subject:(science OR space OR nasa OR documentary)",
            (MediaKind::Video, Some("Classic")) => "collection:(feature_films OR prelinger)",
            (MediaKind::Video, Some("Tech")) => "subject:(computer OR technology OR software OR open)",
            (MediaKind::Audio, Some("Classical")) => "subject:(classical OR orchestra OR piano)",
            (MediaKind::Audio, Some("Podcasts")) => "subject:(podcast OR talk OR science)",
            (MediaKind::Video, _) => "collection:(prelinger OR animationandcartoons OR nasa OR opensource_movies)",
            (MediaKind::Audio, _) => "collection:(netlabels OR audio_music OR jamendo OR opensource_audio)",
        };
        self.execute_search(&format!("mediatype:{media} AND {clause}"), limit, Some(kind)).await
    }
}

pub fn parse_search_json(json: &str, expected_kind: Option<MediaKind>) -> AppResult<Vec<MediaItem>> {
    let envelope: SearchEnvelope =
        serde_json::from_str(json).map_err(|e| AppError::Network(format!("Invalid search JSON: {e}")))?;
    let docs = envelope.response.and_then(|r| r.docs).unwrap_or_default();
    let mut items = Vec::with_capacity(docs.len());

    for doc in docs {
        let Some(id) = doc.identifier.filter(|s| !s.trim().is_empty()) else {
            continue;
        };
        let title = first_string(doc.title.as_ref()).unwrap_or_else(|| id.clone());
        let creator = first_string(doc.creator.as_ref()).unwrap_or_else(|| "Internet Archive".into());
        let desc = strip_html(&first_string(doc.description.as_ref()).unwrap_or_default());
        let kind = expected_kind.unwrap_or_else(|| {
            if doc.mediatype.as_deref() == Some("audio") {
                MediaKind::Audio
            } else {
                MediaKind::Video
            }
        });
        let encoded = encode_segment(&id);
        items.push(MediaItem {
            id: format!("ia_{id}"),
            title,
            source_name: "Internet Archive".into(),
            source_id: "internet_archive".into(),
            page_url: format!("https://archive.org/details/{encoded}"),
            thumbnail_url: Some(format!("https://archive.org/services/img/{encoded}")),
            duration_sec: None,
            quality_label: Some(if kind == MediaKind::Audio { "AUDIO".into() } else { "OPEN".into() }),
            kind,
            creator,
            description: desc.chars().take(240).collect(),
            license: "Open Archive".into(),
            downloads_count: doc.downloads.unwrap_or(0),
            formats: Vec::new(),
        });
    }
    Ok(items)
}

pub fn parse_item_metadata(identifier: &str, json: &str) -> AppResult<MediaItem> {
    let env: MetadataEnvelope =
        serde_json::from_str(json).map_err(|e| AppError::Network(format!("Invalid metadata JSON: {e}")))?;
    let meta = env.metadata.unwrap_or(ItemMetadata {
        title: None,
        creator: None,
        artist: None,
        description: None,
        licenseurl: None,
        mediatype: None,
    });
    let title = first_string(meta.title.as_ref()).unwrap_or_else(|| identifier.to_string());
    let creator = first_string(meta.creator.as_ref())
        .or_else(|| first_string(meta.artist.as_ref()))
        .unwrap_or_else(|| "Archive Contributor".into());
    let description = strip_html(&first_string(meta.description.as_ref()).unwrap_or_default())
        .chars()
        .take(400)
        .collect();
    let license = meta.licenseurl.unwrap_or_else(|| "Public Domain / Open Archive".into());
    let encoded_id = encode_segment(identifier);

    let mut formats = Vec::new();
    let mut seen = HashSet::new();
    let mut max_duration = None::<u64>;

    for (idx, file) in env.files.unwrap_or_default().into_iter().enumerate() {
        let Some(name) = file.name.filter(|n| !n.is_empty() && !n.starts_with('_')) else {
            continue;
        };
        if name.to_ascii_lowercase().contains("thumb") {
            continue;
        }
        let Some((_, raw_ext)) = name.rsplit_once('.') else {
            continue;
        };
        let ext = raw_ext.to_ascii_lowercase();
        if !matches!(ext.as_str(), "mp4" | "webm" | "mkv" | "mp3" | "m4a" | "ogg" | "wav") {
            continue;
        }
        let size = parse_u64(file.size.as_ref()).unwrap_or(0);
        if size < 10_000 {
            continue;
        }
        let is_audio = matches!(ext.as_str(), "mp3" | "m4a" | "ogg" | "wav");
        let height = parse_u64(file.height.as_ref());
        let resolution = if is_audio {
            None
        } else {
            height.and_then(|h| match h {
                2000.. => Some("2160p".into()),
                1400.. => Some("1440p".into()),
                1000.. => Some("1080p".into()),
                700.. => Some("720p".into()),
                460.. => Some("480p".into()),
                340.. => Some("360p".into()),
                220.. => Some("240p".into()),
                120.. => Some("144p".into()),
                _ => None,
            })
        };
        let key = format!("{ext}_{resolution:?}_{is_audio}");
        if !seen.insert(key) {
            continue;
        }
        if let Some(d) = parse_length(file.length.as_ref()) {
            max_duration = Some(max_duration.map_or(d, |cur| cur.max(d)));
        }
        let encoded_path = name.split('/').map(encode_segment).collect::<Vec<_>>().join("/");
        formats.push(MediaFormatOption {
            id: format!("{identifier}_{idx}_{ext}"),
            url: format!("https://archive.org/download/{encoded_id}/{encoded_path}"),
            format: ext.to_ascii_uppercase(),
            resolution,
            file_size_bytes: Some(size),
            video_codec: if is_audio { None } else { file.format.clone() },
            audio_codec: if is_audio { file.format.clone() } else { Some("AAC/Included".into()) },
            frame_rate: None,
            has_audio: true,
            is_audio_only: is_audio,
            supports_range: true,
        });
    }

    // Sort video formats before audio, preferring higher resolution and larger streams.
    formats.sort_by(|a, b| {
        a.is_audio_only
            .cmp(&b.is_audio_only)
            .then_with(|| resolution_rank(b.resolution.as_deref()).cmp(&resolution_rank(a.resolution.as_deref())))
            .then_with(|| b.file_size_bytes.unwrap_or(0).cmp(&a.file_size_bytes.unwrap_or(0)))
    });

    let is_audio_item = meta.mediatype.as_deref() == Some("audio")
        || (!formats.is_empty() && formats.iter().all(|f| f.is_audio_only));
    let quality = formats
        .iter()
        .find(|f| !f.is_audio_only)
        .and_then(|f| f.resolution.clone())
        .or_else(|| formats.first().map(|f| f.format.clone()));

    Ok(MediaItem {
        id: format!("ia_{identifier}"),
        title,
        source_name: "Internet Archive".into(),
        source_id: "internet_archive".into(),
        page_url: format!("https://archive.org/details/{encoded_id}"),
        thumbnail_url: Some(format!("https://archive.org/services/img/{encoded_id}")),
        duration_sec: max_duration,
        quality_label: quality,
        kind: if is_audio_item { MediaKind::Audio } else { MediaKind::Video },
        creator,
        description,
        license,
        downloads_count: 0,
        formats,
    })
}

fn encode_segment(s: &str) -> String {
    url::form_urlencoded::byte_serialize(s.as_bytes()).collect::<String>().replace('+', "%20")
}

fn first_string(v: Option<&Value>) -> Option<String> {
    match v? {
        Value::String(s) if !s.trim().is_empty() => Some(s.trim().to_string()),
        Value::Array(arr) => arr.iter().find_map(|x| x.as_str().map(|s| s.trim().to_string())),
        _ => None,
    }
}

fn parse_u64(v: Option<&Value>) -> Option<u64> {
    match v? {
        Value::Number(n) => n.as_u64(),
        Value::String(s) => s.parse::<u64>().ok(),
        _ => None,
    }
}

fn sanitize_lucene_query(raw: &str) -> String {
    raw.chars()
        .map(|c| {
            if matches!(
                c,
                '+' | '-' | '&' | '|' | '!' | '(' | ')' | '{' | '}' | '[' | ']' | '^' | '"' | '~' | '*' | '?' | ':' | '\\' | '/'
            ) {
                ' '
            } else {
                c
            }
        })
        .collect::<String>()
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
}

fn resolution_rank(res: Option<&str>) -> u32 {
    res.and_then(|s| s.strip_suffix('p'))
        .and_then(|n| n.parse::<u32>().ok())
        .unwrap_or(0)
}

fn parse_length(v: Option<&Value>) -> Option<u64> {
    let raw = first_string(v)?;
    if let Ok(secs) = raw.parse::<f64>() {
        if secs.is_finite() && secs >= 0.0 {
            return Some(secs as u64);
        }
        return None;
    }
    let parts: Vec<u64> = raw.split(':').filter_map(|p| p.parse().ok()).collect();
    match parts.as_slice() {
        [h, m, s] => Some(h * 3600 + m * 60 + s),
        [m, s] => Some(m * 60 + s),
        [s] => Some(*s),
        _ => None,
    }
}

fn strip_html(input: &str) -> String {
    static TAG_RE: OnceLock<Regex> = OnceLock::new();
    let re = TAG_RE.get_or_init(|| Regex::new(r"<[^>]+>").expect("valid regex"));
    re.replace_all(input, " ").split_whitespace().collect::<Vec<_>>().join(" ")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_archive_metadata_formats() {
        let sample = r#"{
            "metadata": {"title": "NASA Clip", "mediatype": "movies", "creator": "NASA"},
            "files": [
                {"name": "clip.mp4", "size": "500000", "height": "720", "length": "01:30", "format": "h.264"},
                {"name": "clip.mp3", "size": "120000", "length": "90.0", "format": "VBR MP3"}
            ]
        }"#;
        let item = parse_item_metadata("nasa_clip", sample).unwrap();
        assert_eq!(item.title, "NASA Clip");
        assert_eq!(item.formats.len(), 2);
        assert_eq!(item.formats[0].resolution.as_deref(), Some("720p"));
        assert_eq!(item.duration_sec, Some(90));
    }
}
