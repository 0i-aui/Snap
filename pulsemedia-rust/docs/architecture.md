# PulseMedia Rust Architecture

## Crate Dependency Graph

```text
                        ┌──────────────────────┐
                        │      crates/ui       │  (Slint UI + Tokio runtime host)
                        └──────────┬───────────┘
        ┌──────────────┬───────────┼───────────┬───────────────┬───────────────┐
        ▼              ▼           ▼           ▼               ▼               ▼
 ┌────────────┐ ┌────────────┐ ┌────────┐ ┌──────────┐ ┌──────────────┐ ┌───────────────┐
 │ downloader │ │provider-api│ │database│ │media-eng.│ │ media-player │ │android-bridge │
 └─────┬──────┘ └─────┬──────┘ └───┬────┘ └────┬─────┘ └──────┬───────┘ └───────┬───────┘
       │              │            │           │              │                 │
       ├──────┬───────┘            │           │              │                 │
       ▼      ▼                    ▼           ▼              ▼                 ▼
 ┌──────────┐ ┌─────────┐    ┌─────────────────────────────────────────────────────┐
 │networking│ │ storage │    │       app-core (models, errors, url, srt)           │
 └────┬─────┘ └────┬────┘    └─────────────────────────────────────────────────────┘
      └────────────┴─────────────────────────▲
                                             │
                                  ┌──────────┴──────────┐
                                  │    localization     │ (en.json / ar.json + RTL)
                                  └─────────────────────┘
```

## Concurrency & Threading Model

- **Slint UI Thread:** Renders all `.slint` components and handles touch/keyboard gestures. Never blocks on network, disk, SQLite, or FFmpeg I/O.
- **Tokio Multi-Thread Runtime:** Owned by the Rust `AppController` in `crates/ui`. Executes:
  - `reqwest` provider searches & HEAD inspections.
  - Concurrent downloads bounded by `tokio::sync::Semaphore` (1–4, configurable).
  - SQLite queries via `tokio::task::spawn_blocking` around `Arc<Mutex<rusqlite::Connection>>`.
  - FFmpeg extraction subprocesses or native `libav*` worker tasks with `CancellationToken`.
- **UI Updates:** Background tasks emit events over a `tokio::sync::mpsc` channel or call `slint::invoke_from_event_loop` with a `Weak<MainWindow>`.

## Security Principles

- `reqwest` configured with `rustls-tls` (strict TLS certificate verification, HTTPS by default).
- Canonical path containment check (`storage::ensure_inside_dir`) before finalizing every download or extraction output file.
- Filename sanitization stripping `..`, `/`, `\`, and reserved filesystem characters.
- Parameterized SQL statements exclusively in `crates/database`.
- No embedded API keys, telemetry SDKs, or WebView script injection.
- Never executes downloaded files automatically.
