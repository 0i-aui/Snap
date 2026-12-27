pub mod direct;
pub mod internet_archive;

use app_core::{formatters, AppError, AppResult, MediaItem, MediaKind, ProviderInfo};
use async_trait::async_trait;
use direct::DirectUrlProvider;
use internet_archive::InternetArchiveProvider;
use reqwest::Client;

#[async_trait]
pub trait MediaProvider: Send + Sync {
    fn info(&self) -> ProviderInfo;
    fn can_handle_url(&self, url: &str) -> bool;
    async fn resolve_url(&self, url: &str) -> AppResult<MediaItem>;
    async fn search(&self, query: &str, kind: Option<MediaKind>, limit: usize) -> AppResult<Vec<MediaItem>>;
    async fn fetch_trending(
        &self,
        kind: MediaKind,
        category: Option<&str>,
        limit: usize,
    ) -> AppResult<Vec<MediaItem>>;
}

pub struct ProviderRegistry {
    pub internet_archive: InternetArchiveProvider,
    pub direct: DirectUrlProvider,
}

impl ProviderRegistry {
    pub fn new(client: Client) -> Self {
        Self {
            internet_archive: InternetArchiveProvider::new(client.clone()),
            direct: DirectUrlProvider::new(client),
        }
    }

    pub fn infos(&self) -> Vec<ProviderInfo> {
        vec![self.internet_archive.info(), self.direct.info()]
    }

    pub async fn resolve_any_url(&self, raw_url: &str, allow_http: bool) -> AppResult<MediaItem> {
        let normalized = formatters::normalize_url(raw_url);
        if !formatters::is_valid_media_url(&normalized, allow_http) {
            return Err(AppError::InvalidUrl(normalized));
        }
        if self.internet_archive.can_handle_url(&normalized) {
            self.internet_archive.resolve_url(&normalized).await
        } else {
            self.direct.resolve_url(&normalized).await
        }
    }

    pub async fn hydrate_item(&self, item: &MediaItem, allow_http: bool) -> AppResult<MediaItem> {
        if !item.formats.is_empty() {
            return Ok(item.clone());
        }
        if item.source_id == "internet_archive" {
            let id = item.id.strip_prefix("ia_").unwrap_or(&item.id);
            self.internet_archive.fetch_item_details(id).await
        } else {
            self.resolve_any_url(&item.page_url, allow_http).await
        }
    }
}
