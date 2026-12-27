use crate::models::SubtitleCue;
use regex::Regex;
use std::sync::OnceLock;
use url::Url;

pub fn format_bytes(bytes: u64) -> String {
    if bytes == 0 {
        return "0 B".to_string();
    }
    const UNITS: &[&str] = &["B", "KB", "MB", "GB", "TB"];
    let mut value = bytes as f64;
    let mut idx = 0usize;
    while value >= 1024.0 && idx < UNITS.len() - 1 {
        value /= 1024.0;
        idx += 1;
    }
    if idx == 0 {
        format!("{bytes} B")
    } else {
        format!("{value:.1} {}", UNITS[idx])
    }
}

pub fn format_speed(bytes_per_sec: u64) -> String {
    if bytes_per_sec == 0 {
        "--".to_string()
    } else {
        format!("{}/s", format_bytes(bytes_per_sec))
    }
}

pub fn format_eta(seconds: u64) -> String {
    if seconds == 0 {
        return "--".to_string();
    }
    let h = seconds / 3600;
    let m = (seconds % 3600) / 60;
    let s = seconds % 60;
    if h > 0 {
        format!("{h}h {m:02}m")
    } else if m > 0 {
        format!("{m}m {s:02}s")
    } else {
        format!("{s}s")
    }
}

pub fn format_duration_ms(ms: u64) -> String {
    format_duration_sec(ms / 1000)
}

pub fn format_duration_sec(sec: u64) -> String {
    let h = sec / 3600;
    let m = (sec % 3600) / 60;
    let s = sec % 60;
    if h > 0 {
        format!("{h}:{m:02}:{s:02}")
    } else {
        format!("{m}:{s:02}")
    }
}

/// Validates a media URL strictly allowing HTTPS (and optionally HTTP when configured).
pub fn is_valid_media_url(raw: &str, allow_http: bool) -> bool {
    let trimmed = raw.trim();
    if trimmed.is_empty() || trimmed.len() > 2048 {
        return false;
    }
    let Ok(parsed) = Url::parse(trimmed) else {
        return false;
    };
    let scheme_ok = parsed.scheme() == "https" || (allow_http && parsed.scheme() == "http");
    scheme_ok && parsed.host_str().map(|h| !h.is_empty()).unwrap_or(false)
}

/// Normalizes bare domains to HTTPS.
pub fn normalize_url(raw: &str) -> String {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return String::new();
    }
    if trimmed.starts_with("https://") || trimmed.starts_with("http://") {
        trimmed.to_string()
    } else if trimmed.contains('.') && !trimmed.contains(' ') {
        format!("https://{trimmed}")
    } else {
        trimmed.to_string()
    }
}

pub fn extract_first_url(text: &str) -> Option<String> {
    static URL_RE: OnceLock<Regex> = OnceLock::new();
    let re = URL_RE.get_or_init(|| Regex::new(r#"(?i)https?://[^\s<>"']+"#).expect("valid regex"));
    re.find(text)
        .map(|m| m.as_str().trim_end_matches(['.', ',', ')', ']']).to_string())
}

/// Sanitizes a filename to prevent path traversal, shell metacharacters, and excessive length.
pub fn sanitize_file_name(raw_name: &str, fallback_ext: &str) -> String {
    static CLEAN_RE: OnceLock<Regex> = OnceLock::new();
    let clean_re = CLEAN_RE.get_or_init(|| Regex::new(r"[^A-Za-z0-9._\-\u{0600}-\u{06FF} ]").expect("valid regex"));

    let tail = raw_name
        .rsplit(['/', '\\'])
        .next()
        .unwrap_or(raw_name);
    let mut cleaned = clean_re.replace_all(tail, "_").replace("..", "_");
    cleaned = cleaned.trim().trim_matches('.').replace(' ', "_");
    if cleaned.is_empty() {
        cleaned = format!("pulsemedia_{}", chrono::Utc::now().timestamp_millis());
    }
    let truncated: String = cleaned.chars().take(96).collect();
    let has_ext = truncated
        .rsplit_once('.')
        .map(|(_, ext)| (2..=5).contains(&ext.len()))
        .unwrap_or(false);
    let ext: String = fallback_ext
        .to_ascii_lowercase()
        .chars()
        .filter(|c| c.is_ascii_alphanumeric())
        .collect();
    let ext = if ext.is_empty() { "bin".to_string() } else { ext };

    if has_ext {
        truncated
    } else {
        format!("{truncated}.{ext}")
    }
}

pub fn is_audio_extension(ext: &str) -> bool {
    matches!(
        ext.trim_start_matches('.').to_ascii_lowercase().as_str(),
        "mp3" | "m4a" | "aac" | "ogg" | "opus" | "wav" | "flac"
    )
}

pub fn guess_mime_from_extension(ext: &str) -> &'static str {
    match ext.trim_start_matches('.').to_ascii_lowercase().as_str() {
        "mp4" | "m4v" => "video/mp4",
        "webm" => "video/webm",
        "mkv" => "video/x-matroska",
        "mov" => "video/quicktime",
        "mp3" => "audio/mpeg",
        "m4a" | "aac" => "audio/mp4",
        "ogg" | "opus" => "audio/ogg",
        "wav" => "audio/wav",
        "flac" => "audio/flac",
        _ => "application/octet-stream",
    }
}

pub fn parse_subtitles(content: &str) -> Vec<SubtitleCue> {
    static TIME_RE: OnceLock<Regex> = OnceLock::new();
    static TAG_RE: OnceLock<Regex> = OnceLock::new();
    let time_re = TIME_RE.get_or_init(|| {
        Regex::new(r"(\d{1,2}:)?(\d{2}):(\d{2})[,.](\d{3})\s*-->\s*(\d{1,2}:)?(\d{2}):(\d{2})[,.](\d{3})")
            .expect("valid regex")
    });
    let tag_re = TAG_RE.get_or_init(|| Regex::new(r"<[^>]+>").expect("valid regex"));

    let to_ms = |h: Option<&str>, m: &str, s: &str, ms: &str| -> u64 {
        let hours = h
            .and_then(|v| v.trim_end_matches(':').parse::<u64>().ok())
            .unwrap_or(0);
        let mins = m.parse::<u64>().unwrap_or(0);
        let secs = s.parse::<u64>().unwrap_or(0);
        let millis = ms.parse::<u64>().unwrap_or(0);
        hours * 3_600_000 + mins * 60_000 + secs * 1_000 + millis
    };

    let normalized = content.replace("\r\n", "\n");
    let mut cues = Vec::new();
    for block in normalized.split("\n\n") {
        let lines: Vec<&str> = block.lines().map(str::trim).filter(|l| !l.is_empty()).collect();
        let Some(idx) = lines.iter().position(|l| time_re.is_match(l)) else {
            continue;
        };
        let Some(caps) = time_re.captures(lines[idx]) else {
            continue;
        };
        let start_ms = to_ms(
            caps.get(1).map(|m| m.as_str()),
            &caps[2],
            &caps[3],
            &caps[4],
        );
        let end_ms = to_ms(
            caps.get(5).map(|m| m.as_str()),
            &caps[6],
            &caps[7],
            &caps[8],
        );
        let raw_text = lines[idx + 1..].join("\n");
        let text = tag_re.replace_all(&raw_text, "").into_owned();
        if !text.trim().is_empty() && end_ms > start_ms {
            cues.push(SubtitleCue {
                start_ms,
                end_ms,
                text,
            });
        }
    }
    cues
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn url_validation_enforces_scheme() {
        assert!(is_valid_media_url("https://archive.org/download/demo/video.mp4", false));
        assert!(!is_valid_media_url("http://example.com/video.mp4", false));
        assert!(is_valid_media_url("http://example.com/video.mp4", true));
        assert!(!is_valid_media_url("file:///etc/passwd", true));
        assert!(!is_valid_media_url("javascript:alert(1)", true));
    }

    #[test]
    fn sanitize_blocks_path_traversal() {
        let clean = sanitize_file_name("../../evil/video:name?.mp4", "mp4");
        assert!(!clean.contains(".."));
        assert!(!clean.contains('/'));
        assert!(!clean.contains(':'));
        assert!(clean.ends_with(".mp4"));
    }

    #[test]
    fn parses_srt_blocks() {
        let srt = "1\n00:00:01,000 --> 00:00:04,500\nHello PulseMedia\n\n2\n00:00:05,000 --> 00:00:08,000\nSecond";
        let cues = parse_subtitles(srt);
        assert_eq!(cues.len(), 2);
        assert_eq!(cues[0].start_ms, 1000);
        assert_eq!(cues[0].text, "Hello PulseMedia");
    }

    #[test]
    fn formats_units() {
        assert_eq!(format_bytes(0), "0 B");
        assert_eq!(format_bytes(1024), "1.0 KB");
        assert_eq!(format_duration_sec(65), "1:05");
        assert_eq!(format_eta(125), "2m 05s");
    }
}
