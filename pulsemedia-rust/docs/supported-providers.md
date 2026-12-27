# Supported Providers & Policy Boundaries

## Implemented Providers

| Provider | Crate Module | Capabilities | License / Scope |
|---|---|---|---|
| **Direct Media URL** | `provider-api/src/direct.rs` | HTTP `HEAD` inspection for MIME type, size, filename, and `Accept-Ranges` on MP4, WebM, MKV, MP3, M4A, OGG, WAV, FLAC. | User-authorized URLs only |
| **Internet Archive** | `provider-api/src/internet_archive.rs` | Live search (`archive.org/advancedsearch.php`), category browsing, item details & downloadable file listing (`archive.org/metadata/<id>`). | Public Domain & Creative Commons |

## Explicitly Unsupported

PulseMedia does **not** implement undocumented website scraping, DRM bypass, paywall circumvention, or unauthorized extractors for proprietary streaming services (e.g., YouTube, Spotify, Netflix). New authorized providers can be added by implementing the `provider_api::MediaProvider` trait and registering them in `ProviderRegistry`.
