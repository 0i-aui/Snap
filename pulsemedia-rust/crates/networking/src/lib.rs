use app_core::{AppError, AppResult};
use reqwest::redirect::Policy;
use reqwest::Client;
use std::time::Duration;

pub const USER_AGENT: &str = "PulseMedia-Rust/0.1 (Android; OpenMediaClient)";

/// Platform connectivity callback (injected by Android JNI bridge on mobile).
pub trait ConnectivityProbe: Send + Sync {
    fn is_network_available(&self) -> bool;
    fn is_wifi_connected(&self) -> bool;
}

/// Default permissive probe for desktop unit tests and development.
pub struct DefaultConnectivityProbe;

impl ConnectivityProbe for DefaultConnectivityProbe {
    fn is_network_available(&self) -> bool {
        true
    }

    fn is_wifi_connected(&self) -> bool {
        true
    }
}

pub fn build_http_client() -> AppResult<Client> {
    Client::builder()
        .user_agent(USER_AGENT)
        .connect_timeout(Duration::from_secs(20))
        .read_timeout(Duration::from_secs(60))
        .redirect(Policy::limited(8))
        .build()
        .map_err(|e| AppError::Network(format!("Failed initializing HTTP client: {e}")))
}

#[derive(Debug, Clone)]
pub struct HeadProbeResult {
    pub content_type: Option<String>,
    pub content_length: Option<u64>,
    pub accept_ranges: bool,
    pub content_disposition: Option<String>,
}

pub async fn probe_head(client: &Client, url: &str) -> AppResult<HeadProbeResult> {
    let resp = client
        .head(url)
        .send()
        .await
        .map_err(|e| AppError::Network(e.to_string()))?;

    let status = resp.status();
    if !status.is_success() && status.as_u16() != 405 && status.as_u16() != 403 {
        return Err(AppError::Http {
            status: status.as_u16(),
            message: status.canonical_reason().unwrap_or("Error").to_string(),
        });
    }

    let headers = resp.headers();
    let content_type = headers
        .get(reqwest::header::CONTENT_TYPE)
        .and_then(|v| v.to_str().ok())
        .map(|s| s.split(';').next().unwrap_or("").trim().to_ascii_lowercase());
    let content_length = headers
        .get(reqwest::header::CONTENT_LENGTH)
        .and_then(|v| v.to_str().ok())
        .and_then(|s| s.parse::<u64>().ok());
    let accept_ranges = headers
        .get(reqwest::header::ACCEPT_RANGES)
        .and_then(|v| v.to_str().ok())
        .map(|s| s.eq_ignore_ascii_case("bytes"))
        .unwrap_or(false);
    let content_disposition = headers
        .get(reqwest::header::CONTENT_DISPOSITION)
        .and_then(|v| v.to_str().ok())
        .map(ToOwned::to_owned);

    Ok(HeadProbeResult {
        content_type,
        content_length,
        accept_ranges,
        content_disposition,
    })
}
