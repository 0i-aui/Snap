# Fedora Linux ARM64 Build Guide (Optional / Not Required)

> **Optional Local Guide:** **Fedora is NOT required** to build PulseMedia. The primary, supported build method runs exclusively on **GitHub Actions (`ubuntu-24.04`)** — see [GitHub Actions Cloud Build Guide](github-actions-build.md).
>
> **Build Verification Notice:** All commands below are optional local instructions for users who explicitly choose a **Fedora Linux x86_64** workstation. **None of these builds, tests, or APK inspections have been executed in the AI Studio cloud container** (no `rustc`, `cargo`, `cargo-ndk`, or Android NDK is available there).

## 1. Install Fedora System Dependencies

```bash
sudo dnf install -y \
  git curl unzip tar make gcc clang sed grep gawk \
  pkgconf-pkg-config cmake nasm \
  java-17-openjdk-devel \
  fontconfig-devel libxkbcommon-devel wayland-devel
```

- `fontconfig-devel`, `libxkbcommon-devel`, and `wayland-devel` enable host `cargo check` / `cargo test` for `pulsemedia-ui` (Slint desktop backend).
- `java-17-openjdk-devel` matches `JavaVersion.VERSION_17` and AGP `8.7.3`.

## 2. Install Rust Toolchain & `cargo-ndk`

```bash
curl --proto '=https' --tlsv1.2 -sSf https://sh.rustup.rs | sh
source "$HOME/.cargo/env"

rustup toolchain install stable --component rustfmt --component clippy
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
cargo install cargo-ndk
```

> `rust-toolchain.toml` pins `channel = "stable"` with `rustfmt`, `clippy`, and all three Android targets (`aarch64-linux-android`, `armv7-linux-androideabi`, `x86_64-linux-android`). Primary builds target **`arm64-v8a` only**.

## 3. Install Android SDK, NDK `27.2.12479018`, CMake `3.22.1`, API 35

Install Android Studio **or** the command-line tools into `$HOME/Android/Sdk`:

```bash
export ANDROID_HOME="$HOME/Android/Sdk"
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/27.2.12479018"
export JAVA_HOME="$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")"
export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$PATH"

sdkmanager --licenses
sdkmanager \
  "platform-tools" \
  "platforms;android-35" \
  "build-tools;35.0.0" \
  "ndk;27.2.12479018" \
  "cmake;3.22.1"
```

## 4. Run Preflight Check (Mandatory Before Building)

```bash
cd pulsemedia-rust
export FFMPEG_SRC=/path/to/ffmpeg-6.1.x   # or ffmpeg-7.x
./scripts/preflight-fedora.sh --require-ffmpeg
```

Preflight fails fast (non-zero exit) if any required tool, SDK platform, NDK compiler, JDK, CMake, or target is missing. It never silently skips required dependencies.

## 5. Separate Verification & Build Commands

### A. Rust Unit Tests (Pure-Rust Workspace Crates)
```bash
cd pulsemedia-rust
cargo test --workspace --exclude android-bridge
```

### B. Rust Desktop Checks (Compilation + Clippy)
> **Note:** `crates/ui` is currently a `cdylib` + `rlib` library crate (no `src/main.rs` desktop binary yet), so use `cargo check` rather than `cargo run -p pulsemedia-ui`.
```bash
cd pulsemedia-rust
cargo check --workspace --exclude android-bridge
cargo clippy --workspace --exclude android-bridge --all-targets
```

### C. FFmpeg Shared-Library Compilation (ARM64)
Download FFmpeg **6.1 LTS** (recommended) or **7.x** source first.

```bash
cd pulsemedia-rust
# LGPL default (M4A lossless remux + AAC transcode; NO libmp3lame):
./scripts/build-ffmpeg-android.sh /path/to/ffmpeg-source arm64-v8a 26

# Optional GPL/libmp3lame build (enables MP3 encoding; review docs/ffmpeg-licensing.md):
# ENABLE_MP3LAME=1 MP3LAME_PREFIX=/path/to/lame/arm64-v8a \
#   ./scripts/build-ffmpeg-android.sh /path/to/ffmpeg-source arm64-v8a 26
```

The script automatically:
- Patches FFmpeg's `configure` to emit **unversioned** Android `.so` filenames & `SONAME`s (`libavcodec.so`, `libavformat.so`, `libavutil.so`, `libswresample.so`).
- Enables `--enable-pic` and 16 KB page-size linker flags.
- Verifies with `llvm-readelf -d` that no versioned `.so.[0-9]` `SONAME` or `DT_NEEDED` remains.

### D. ARM64 Android Rust Compilation (`libpulsemedia_ui.so`)
```bash
cd pulsemedia-rust
./scripts/build-android.sh
# Outputs: android/native/app/src/main/jniLibs/arm64-v8a/libpulsemedia_ui.so
```

### E. Android APK Assembly
```bash
cd pulsemedia-rust/android/native

# First time only (gradle-wrapper.jar is not checked in; gradle-wrapper.properties pins 8.9):
gradle wrapper --gradle-version 8.9

# Debug APK (arm64-v8a)
./gradlew assembleDebug

# Signed Release APK (credentials via env vars only — never hardcode secrets)
export PULSEMEDIA_KEYSTORE_PATH=/path/to/release.jks
export PULSEMEDIA_KEYSTORE_PASSWORD='...'
export PULSEMEDIA_KEY_ALIAS='...'
export PULSEMEDIA_KEY_PASSWORD='...'
./gradlew assembleRelease
# Add -Ppulsemedia.enableMp3Lame=true (or ENABLE_MP3LAME=1) if FFmpeg was built with libmp3lame.
```

### F. APK Inspection
```bash
cd pulsemedia-rust
./scripts/inspect-apk.sh android/native/app/build/outputs/apk/debug/app-debug.apk
```
Checks zip integrity, uncompressed `.so` storage (`Stored`), presence of `libpulsemedia_ui.so` / `libpulsemedia_ffmpeg.so` / `libav*.so`, 16 KB ELF `LOAD` alignment, unversioned `SONAME`/`DT_NEEDED`, manifest badging (`aapt2`), and signature (`apksigner`).

### G. One-Command Reproducible Build Workflow
```bash
cd pulsemedia-rust
./scripts/build-release.sh --mode debug --ffmpeg-src /path/to/ffmpeg-source
# Release build with MP3 LAME:
# MP3LAME_PREFIX=/path/to/lame/arm64-v8a ./scripts/build-release.sh --mode release --ffmpeg-src /path/to/ffmpeg-source --enable-mp3lame
# Quick UI/bridge test APK without FFmpeg (stub mode):
# ./scripts/build-release.sh --mode debug --skip-ffmpeg
```

## 6. Dependency Compatibility Matrix (Phase 4 Audit)

| Component | Selected Version | MSRV / Requirement | Compatibility Notes |
| --- | --- | --- | --- |
| Rust | `stable` (`>= 1.82`) | `edition = "2021"` | Matches all crates; `rust-toolchain.toml` includes all 3 Android targets |
| `slint` / `slint-build` | `1.9` | `backend-android-activity-06` | Uses `native-activity` by default; `PulseMediaActivity` subclasses `NativeActivity` (mutually exclusive with `game-activity`) |
| `android-activity` | `0.6` (via Slint) | API 26+ | Re-exported as `slint::android::AndroidApp`; verify `vm_as_ptr()` and `internal_data_path()` on first compile |
| `jni` | `0.21` | `JavaVM::from_raw` | Compatible with `android_logger 0.14` and `ndk-context 0.1` (`ndk-context` currently unused by `android_impl.rs`) |
| `tokio` | `1.42` | Rust `>= 1.63` | Pure-Rust async runtime; works on `aarch64-linux-android` |
| `reqwest` | `0.12` | Rust `>= 1.64` | Uses `default-features = false` + `rustls-tls` (no OpenSSL cross-compile) |
| `rusqlite` | `0.32` | Rust `>= 1.77.2` | `features = ["bundled"]` compiles SQLite from C via NDK clang |
| `thiserror` | `2.0` | Rust `>= 1.77` | Compatible with workspace MSRV `1.82` |
| `tracing` | `0.1` (`log`) | `android_logger 0.14` | Phase 4 enabled `features = ["log"]` so `tracing::*` emits to Android `logcat` |
| FFmpeg | `6.1` (LTS) or `7.x` | `LIBAVUTIL_VERSION_MAJOR >= 57` | `pulsemedia_ffmpeg.c` uses `AVChannelLayout` + `swr_alloc_set_opts2`; FFmpeg 7.1 emits deprecation warning on `encoder->sample_fmts` (non-fatal) |
| AGP / Gradle | `8.7.3` / `8.9` | JDK 17 | Verified pairing; `gradle-wrapper.properties` pinned to `8.9` |
| Kotlin | `2.0.21` | `jvmTarget = "17"` | Compatible with AGP `8.7.3` and AndroidX dependencies |
| Android NDK | `27.2.12479018` | `compileSdk = 35`, `minSdk = 26` | Supports 16 KB ELF page alignment (`-Wl,-z,max-page-size=16384`) |

## 7. Known Build Caveats
- **First compile may generate `Cargo.lock`:** Commit `Cargo.lock` after the first passing Fedora build so subsequent builds are reproducible.
- **No `src/main.rs` desktop runner yet:** Desktop validation uses `cargo check` / `cargo test`, not `cargo run`.
- **Android launcher icon:** `android/native/app/src/main/AndroidManifest.xml` omits `android:icon` and uses the system default icon for this first host bring-up.
- **NDK `ndk-context` crate:** Listed in `crates/android-bridge/Cargo.toml` for Android target, currently unused (harmless).
