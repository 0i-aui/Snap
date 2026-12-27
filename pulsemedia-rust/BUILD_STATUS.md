# PulseMedia-Rust Build & Verification Status

## Executive Summary

This repository is prepared for cloud-based ARM64 Android APK builds via **GitHub Actions (`ubuntu-24.04`)** using `.github/workflows/android-build.yml`.

**Important:** The environment where this archive was prepared does **not** have `rustc`, `cargo`, `cargo-ndk`, `slint-viewer`, Android SDK, or Android NDK installed. Therefore:

- **NO** Rust crates have been compiled yet.
- **NO** `cargo test` unit tests have been executed yet.
- **NO** FFmpeg Android `.so` libraries have been compiled yet.
- **NO** Android APK has been built or installed on a device yet.

The first real build, unit test run, FFmpeg build, and APK inspection occur when you run `.github/workflows/android-build.yml` on GitHub Actions.

---

## What Was Statically Verified

1. **Workspace & Manifests (`tomllib`):**
   - Root `Cargo.toml`, `rust-toolchain.toml`, and all **11** crate `Cargo.toml` manifests parse cleanly with zero broken workspace dependency references.
   - `tracing` enables `features = ["log"]` so `tracing::*` events reach `android_logger` / Android `logcat`.
2. **GitHub Actions Workflow (`.github/workflows/android-build.yml`):**
   - Valid YAML structure; runs on `ubuntu-24.04` with `push`/`pull_request` on `main` and `workflow_dispatch`.
   - Uses only official `actions/*@v4` actions (`checkout`, `setup-java`, `cache`, `upload-artifact`).
   - Pins JDK `17`, Android API `35`, Build-Tools `35.0.0`, NDK `27.2.12479018`, CMake `3.22.1`, `cargo-ndk` `4.1.2`, and FFmpeg `6.1.2` (with SHA-256 verification).
   - Never invokes Fedora-specific scripts or packages.
   - Separates `debug` mode (no signing secrets) and `release` mode (fails loudly if signing secrets are missing; cleans up temporary keystore with `if: always()`).
   - Separates `lgpl-source` FFmpeg mode (default — real `libav*.so` M4A/AAC) and `stub` mode (explicitly warns audio extraction is disabled).
3. **Shell Scripts (`bash -n`):**
   - All scripts under `scripts/` pass `bash -n` syntax validation and have executable permissions (`+x`):
     - `scripts/build-android.sh`
     - `scripts/build-ffmpeg-android.sh` (includes unversioned Android `SONAME` patch & `llvm-readelf` verification)
     - `scripts/build-release.sh` (portable Ubuntu/Linux; Fedora preflight strictly opt-in)
     - `scripts/inspect-apk.sh` (supports `--require-ffmpeg`, checks uncompressed `.so`, 16 KB alignment, `SONAME`/`DT_NEEDED`, manifest, signature)
     - `scripts/preflight-fedora.sh` (kept optional for local Fedora users; never called by CI)
4. **Android Host, JNI, Slint & C Bridge:**
   - All 5 XML resources under `android/native/app/src/main/` are well-formed.
   - `PulseBridge.kt` ↔ `crates/android-bridge/src/android_impl.rs`: **9/9** JNI exports match.
   - `PulsePlatformHost.kt` ↔ `crates/android-bridge/src/android_impl.rs`: **18/18** `@JvmStatic` methods match.
   - `PulseFfmpegBridge.kt` ↔ `android/native/app/src/main/cpp/pulsemedia_ffmpeg.c`: **2/2** JNI exports + `onNativeProgress` callback match.
   - `MainWindow` callbacks in `crates/ui/ui/app.slint` ↔ `crates/ui/src/lib.rs`: **40/40** handlers match.
   - `file_paths.xml` (`downloads/`, `extracted/`) matches `crates/storage/src/lib.rs`.
   - `android/native/gradlew`, `gradle/wrapper/gradle-wrapper.jar`, and `gradle/wrapper/gradle-wrapper.properties` (pinned to Gradle `8.9` for AGP `8.7.3`) are bundled.
   - Zero `todo!`, `unimplemented!`, `panic!`, or `.unwrap()` hits in production Rust code under `crates/`.

---

## What Still Requires Actual GitHub Actions Execution & Device Testing

- First Rust compile (`cargo test --workspace --exclude android-bridge` and `cargo ndk` ARM64 build), including verifying exact `slint 1.9` / `android-activity 0.6` API signatures (`vm_as_ptr()`, `internal_data_path()`).
- First FFmpeg `6.1.2` Android cross-compile and `llvm-readelf` check for unversioned `SONAME`/`DT_NEEDED` and 16 KB `LOAD` alignment.
- First Gradle `assembleDebug` / `assembleRelease` execution with `android/native/gradlew` (note: `gradle-wrapper.jar` was copied from the container's Gradle 9.3.1 distribution while `gradle-wrapper.properties` pins Gradle `8.9`; if GitHub Actions flags a wrapper mismatch, regenerate via `gradle wrapper --gradle-version 8.9`).
- On-device verification per `docs/runtime-testing.md`: `NativeActivity` soft-keyboard/IME UX, inline `SurfaceView` overlay positioning, Arabic RTL glyph shaping (no bundled Arabic `.ttf` font yet), background audio, PiP, SAF imports, pause/resume, and SQLite persistence.

---

## Known Functional Scope Notes
- **FFmpeg mode:** Default CI builds real **LGPL 2.1+ FFmpeg `6.1.2`** (M4A remux + AAC transcode). **MP3 (`libmp3lame`)** is optional and disabled by default to avoid unintended GPL obligations (see `docs/ffmpeg-licensing.md`).
- **SAF imports:** Audio extraction currently requires a local downloaded file path (`content://` URIs return an explicit unsupported message).
- **Playlists:** Create/delete playlists are wired; adding/removing individual tracks via Library UI is not yet exposed.
- **Launcher icon:** `android/native/app/src/main/AndroidManifest.xml` omits `android:icon` (uses default system icon for initial bring-up).
- **Unused Android crate:** `ndk-context` is listed in `crates/android-bridge/Cargo.toml` for Android target (harmless; not imported by `android_impl.rs`).
- **Desktop runner:** `crates/ui` is `cdylib` + `rlib` with no `src/main.rs` desktop binary yet.
