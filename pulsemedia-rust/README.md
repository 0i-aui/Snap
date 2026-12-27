# PulseMedia (Rust + Slint Android Workspace)

> **Build & Verification Status:**  
> This workspace was generated inside an environment **without `rustc`, `cargo`, `cargo-ndk`, or the Android NDK installed**.  
> **NO Rust crate has been compiled or tested yet, and NO Rust-based APK has been generated.**  
> The existing Kotlin/Jetpack Compose app at the repository root remains untouched as the functional reference.

## Overview

PulseMedia-Rust is a modular Rust implementation preserving the PulseMedia feature specification:

- **UI:** Slint (`crates/ui`) with Dark/Light themes, 4 accent palettes, LTR/RTL awareness, PiP chrome-hiding, and 7 screens (Home, Discover, Music, Downloads, Library, Settings, Video Player).
- **Async Runtime:** Tokio (`rt-multi-thread`, `CancellationToken`, `Semaphore`).
- **Networking:** `reqwest` with `rustls-tls` (HTTPS by default, no OpenSSL cross-compile pain).
- **Database:** `rusqlite` with `bundled` SQLite (`schema.sql` mirrors the 7 Room tables from the Kotlin reference).
- **Providers:** Modular `MediaProvider` trait implementing **Direct Media URLs** and **Internet Archive** public API.
- **Download Engine:** Concurrent async downloader with HTTP `Range` pause/resume, `.part` temp files, canonical path-traversal defense, SHA-256 verification, retries, and SQLite persistence.
- **Media Engine:** W^X-safe native FFmpeg C/JNI bridge (`android/native/app/src/main/cpp/pulsemedia_ffmpeg.c`) over prebuilt `libavformat`/`libavcodec`/`libswresample`/`libavutil` for M4A remux, AAC transcode, and optional `libmp3lame` MP3 encoding (plus stub fallback when prebuilt FFmpeg is absent).
- **Media Player:** Pure-Rust queue/shuffle/repeat/speed/resume state machine wired to `AudioPlaybackService` (`mediaPlayback` foreground service, `AudioFocusRequest`, `MediaSessionCompat`, and PiP video `Surface` attachment).
- **Localization:** JSON-backed English (`en`) and Arabic (`ar`) localization with RTL layout flag.
- **Android Host & Bridge:** Complete Gradle host project under `android/native/` (`PulseMediaActivity` extending `NativeActivity` for `slint/backend-android-activity-06`, `DownloadService`, `AudioPlaybackService`, `PulsePlatformHost`, `PulseBridge`, `PulseFfmpegBridge`) paired with `crates/android-bridge` JNI implementation.

## Documentation

- [GitHub Actions Cloud Build Guide (Primary)](docs/github-actions-build.md)
- [Build & Verification Status](BUILD_STATUS.md)
- [Physical ARM64 Runtime Test Plan](docs/runtime-testing.md)
- [FFmpeg & Codec Licensing Guide](docs/ffmpeg-licensing.md)
- [Migration Map (Kotlin → Rust)](docs/migration-map.md)
- [Architecture & Threading Model](docs/architecture.md)
- [Supported Providers & Legal Policy](docs/supported-providers.md)
- [Android Cross-Compilation Reference (Optional)](docs/android-build.md)
- [Fedora Local Guide (Optional / Not Required)](docs/fedora-build.md)

## Build Android APK with GitHub Actions

You do **not** need Rust, Android SDK, NDK, FFmpeg, or Fedora installed locally. GitHub Actions builds the APK in the cloud on **Ubuntu 24.04**.

1. **Create a GitHub repository:** Sign in to GitHub, click **New repository**, choose Private or Public, leave *Add a README file* unchecked, and click **Create repository**.
2. **Upload the project:** Extract the ZIP and push its contents so `.github/workflows/android-build.yml`, `Cargo.toml`, `crates/`, and `android/` are at the repository root (prefer Git CLI so the hidden `.github/` folder is included):
   ```bash
   git init && git branch -M main
   git add . && git commit -m "Initial PulseMedia Rust Android project"
   git remote add origin https://github.com/<your-username>/<your-repo>.git
   git push -u origin main
   ```
3. **Trigger the workflow:** Pushing to `main` automatically starts a debug ARM64 build with real LGPL FFmpeg 6.1.2. You can also open **Actions → Android Build (Rust + Slint) → Run workflow** to pick `debug` / `release`, `lgpl-source` / `stub`, or `all_abis`.
4. **Download the APK:** After the run finishes, scroll to **Artifacts** on the run page and download `pulsemedia-rust-debug-lgpl-source-arm64-v8a` (a ZIP containing `app-debug.apk`).
5. **Install on Android:** Copy `app-debug.apk` to your ARM64 Android phone, tap it, allow *Install unknown apps* if asked, and install.
6. **Inspect logs if it fails:** Open the failed run → **Build Android APK**, expand the red failed step, and check **Print failure diagnostics** at the bottom.

For signed release builds and required GitHub secrets, see [docs/github-actions-build.md](docs/github-actions-build.md).
