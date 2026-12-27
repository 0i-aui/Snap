# Android Cross-Compilation & FFmpeg Build Guide (Optional Local Reference)

> **Primary Build Method:** Local cross-compilation is **optional**. Use **GitHub Actions on Ubuntu 24.04** ([GitHub Actions Cloud Build Guide](github-actions-build.md)) if you do not want to install Rust, NDK, or FFmpeg locally.
>
> **Notice:** None of the commands below have been executed in the AI Studio cloud container because `rustc`, `cargo`, `cargo-ndk`, and the Android NDK are not installed there.

## 1. Prerequisites

- **Rust stable (`>= 1.82`):**
  ```bash
  curl --proto '=https' --tlsv1.2 -sSf https://sh.rustup.rs | sh
  rustup target add aarch64-linux-android
  # Optional for --all-abis:
  # rustup target add armv7-linux-androideabi x86_64-linux-android
  cargo install cargo-ndk
  ```
- **Android SDK & NDK (`r27+`):**
  Install via Android Studio SDK Manager (`SDK Platforms` API 35, `NDK (Side by side)` `27.2.12479018`, `CMake` `3.22.1`). Export:
  ```bash
  export ANDROID_HOME="$HOME/Android/Sdk"
  export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/27.2.12479018"
  ```
- **JDK 17** for Gradle APK packaging.

## 2. Cross-Compiling FFmpeg (Primary ABI: `arm64-v8a`)

See `scripts/build-ffmpeg-android.sh` and [FFmpeg Licensing Guide](ffmpeg-licensing.md).

```bash
cd pulsemedia-rust
# LGPL default (M4A lossless remux + AAC transcode, no MP3 encoder):
./scripts/build-ffmpeg-android.sh /path/to/ffmpeg-source arm64-v8a 26

# Optional GPL/libmp3lame build for MP3 encoding:
# ENABLE_MP3LAME=1 MP3LAME_PREFIX=/path/to/lame/arm64-v8a \
#   ./scripts/build-ffmpeg-android.sh /path/to/ffmpeg-source arm64-v8a 26
```

- **Architecture:** `--disable-programs` produces shared `libav*.so` libraries only (no `ffmpeg` CLI) to respect Android 10+ W^X restrictions. CMake (`android/native/app/src/main/cpp/CMakeLists.txt`) links `libpulsemedia_ffmpeg.so` against `android/native/ffmpeg-build/<abi>/lib/`.
- **Stub fallback:** If prebuilt FFmpeg libs are absent when Gradle runs, CMake builds a safe stub `libpulsemedia_ffmpeg.so` that reports an unavailable-FFmpeg error at extraction time.
- **16 KB page alignment:** Flags `-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384` are set in both `build-ffmpeg-android.sh` and `CMakeLists.txt`.

## 3. Building the Rust Native Library (`libpulsemedia_ui.so`)

```bash
cd pulsemedia-rust
./scripts/build-android.sh              # Primary ABI: arm64-v8a (--features android-activity)
# Or all ABIs:
# ./scripts/build-android.sh --all-abis # arm64-v8a, armeabi-v7a, x86_64
```

This invokes `cargo ndk` with Slint's `backend-android-activity-06` (`NativeActivity`) backend and writes `libpulsemedia_ui.so` into `android/native/app/src/main/jniLibs/<abi>/`.

## 4. Packaging the Debug / Release APK

```bash
cd pulsemedia-rust/android/native

# Debug APK (primary arm64-v8a ABI)
./gradlew assembleDebug

# Optional multi-ABI build (after running both scripts for armeabi-v7a and x86_64)
./gradlew assembleDebug -Ppulsemedia.allAbis=true

# Signed Release APK (configure credentials via environment variables — never commit secrets)
export PULSEMEDIA_KEYSTORE_PATH=/path/to/release.jks
export PULSEMEDIA_KEYSTORE_PASSWORD=...
export PULSEMEDIA_KEY_ALIAS=...
export PULSEMEDIA_KEY_PASSWORD=...
./gradlew assembleRelease
```

Optional MP3 LAME flag for CMake when `ENABLE_MP3LAME=1` was used above:
`-Ppulsemedia.enableMp3Lame=true`.

## 5. Architecture Notes

- **Activity backend:** `PulseMediaActivity` subclasses `android.app.NativeActivity` (matching `slint/backend-android-activity-06`'s default `native-activity` feature; mutually exclusive with `game-activity`).
- **Foreground services:** `DownloadService` (`dataSync`) and `AudioPlaybackService` (`mediaPlayback` with `MediaSessionCompat`, `AudioFocusRequest`, and PiP `Surface` attachment).
- **Slint Arabic RTL shaping:** Bundle `Cairo` or `Noto Sans Arabic` under `crates/ui/ui/fonts/` and verify connected glyphs, bidi reordering, and mirrored icons on a real Android device.

## 6. Common Troubleshooting

- **Missing `clang` / `llvm-ar`:** Verify `ANDROID_NDK_HOME` points to the exact NDK directory containing `toolchains/llvm/prebuilt/`.
- **SQLite linker error:** Ensure `rusqlite` keeps `features = ["bundled"]`.
- **OpenSSL errors:** Keep `reqwest` on `rustls-tls`; do not add `native-tls`.
- **Android 14+ foreground service crashes:** Confirm `POST_NOTIFICATIONS` is granted and `foregroundServiceType` matches (`dataSync` / `mediaPlayback`).
- **First-run `gradlew` wrapper:** `android/native/gradle/wrapper/gradle-wrapper.properties` pins Gradle `8.9` (for AGP `8.7.3`), though the binary `gradle-wrapper.jar` is not committed; run `gradle wrapper --gradle-version 8.9` once or open `pulsemedia-rust/android/native/` in Android Studio.
- **Fedora workflow & physical device testing:** See [Fedora Linux ARM64 Build Guide](fedora-build.md) and [Physical ARM64 Runtime Test Plan](runtime-testing.md).
