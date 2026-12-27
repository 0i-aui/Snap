# Build PulseMedia Android APK with GitHub Actions (Primary Build Guide)

You do **not** need Fedora, Linux, Rust, Android Studio, NDK, CMake, or FFmpeg installed on your computer. Everything builds automatically on GitHub's cloud **Ubuntu 24.04** servers using `.github/workflows/android-build.yml`.

> **Honest Build Status:** This workflow and project configuration were statically verified in an environment without Rust/Cargo/NDK. The first real compilation, unit test run, FFmpeg build, and APK packaging happen when you run the workflow in GitHub Actions.

---

## 1. Create a GitHub Repository

1. Sign in to [github.com](https://github.com) and click **New repository**.
2. Name it (for example, `pulsemedia-rust`).
3. Choose **Private** or **Public**.
4. Leave **"Add a README file"** unchecked (the ZIP already includes `README.md`).
5. Click **Create repository**.

## 2. Upload the Extracted Project

Extract the downloaded ZIP file first. Make sure the repository root contains `.github/`, `Cargo.toml`, `rust-toolchain.toml`, `crates/`, `android/`, `scripts/`, and `docs/` (do **not** nest them inside an extra folder).

**Option A — GitHub Web UI (easiest for beginners):**
- Note: GitHub's web uploader sometimes skips hidden folders like `.github/` if you drag a parent folder. Use **Git command line** below, or create `.github/workflows/android-build.yml` via **Add file → Create new file** and paste its contents.

**Option B — Git CLI (recommended; preserves `.github/` and executable permissions):**
```bash
git init
git branch -M main
git add .
git commit -m "Initial PulseMedia Rust Android project"
git remote add origin https://github.com/<your-username>/<your-repo>.git
git push -u origin main
```

## 3. Trigger the Workflow

- **Automatic:** Pushing to `main` (or opening a pull request targeting `main`) starts a **debug APK** build with **real LGPL FFmpeg 6.1.2** (`arm64-v8a`).
- **Manual (`workflow_dispatch`):**
  1. Open your repository on GitHub and click the **Actions** tab.
  2. Click **Android Build (Rust + Slint)** in the left sidebar.
  3. Click **Run workflow** and choose:
     - `build_mode`: `debug` (default, no secrets needed) or `release` (requires signing secrets below).
     - `ffmpeg_mode`: `lgpl-source` (default — builds real FFmpeg `6.1.2` for M4A remux & AAC transcode) or `stub` (temporary fast build with audio extraction disabled).
     - `all_abis`: `false` (default, `arm64-v8a`) or `true` (`arm64-v8a`, `armeabi-v7a`, `x86_64`).
     - `run_host_tests`: `true` (default) to run `cargo test --workspace --exclude android-bridge`.
  4. Click the green **Run workflow** button.

## 4. Download the Generated APK

1. Open the completed workflow run under **Actions**.
2. Scroll to **Artifacts** at the bottom of the summary page.
3. Click the artifact name:
   - Debug (default): `pulsemedia-rust-debug-lgpl-source-arm64-v8a`
   - Release: `pulsemedia-rust-release-lgpl-source-arm64-v8a`
   - Stub debug: `pulsemedia-rust-debug-stub-arm64-v8a`
4. GitHub downloads a `.zip` file containing `app-debug.apk` (or `app-release.apk`). Extract it on your phone or PC.

## 5. Install on an ARM64 Android Device

1. Copy `app-debug.apk` to your Android phone (USB, cloud drive, or cable).
2. Tap `app-debug.apk` to open the installer.
3. If prompted, allow **Install unknown apps** for your file manager/browser.
4. Tap **Install**, then **Open**.
5. Grant **Notifications** permission on Android 13+ when prompted so download progress and background audio controls appear.

## 6. Inspect Logs If a Build Fails

1. Open the failed run in **Actions** and click **Build Android APK**.
2. Expand the red failed step to read the exact compiler or Gradle error.
3. Scroll to **Print failure diagnostics** (always runs on failure) to see tool versions, `jniLibs/` contents, `ffmpeg-build/` contents, and APK output paths.
4. Tip: The first run compiles Rust, Slint, SQLite, and FFmpeg from scratch (expect ~15–30 minutes). Later runs reuse GitHub Actions caches and are much faster.

---

## Build Modes

### Debug Mode (Default)
- Runs `./gradlew assembleDebug` in `android/native/`.
- No signing secrets required.
- Uses real LGPL FFmpeg `6.1.2` (`ffmpeg_mode: lgpl-source`) unless you explicitly select `stub`.
- Emits `android/native/app/build/outputs/apk/debug/app-debug.apk`.

### Release Mode (Signed Only)
- Fails **immediately** if any of the 4 required GitHub repository secrets is missing (never silently produces an unsigned APK labeled signed).
- Add these secrets under **Settings → Secrets and variables → Actions → New repository secret**:

| Secret Name | Value |
| --- | --- |
| `PULSEMEDIA_KEYSTORE_BASE64` | Base64-encoded contents of your `.jks` release keystore (`base64 -w 0 release.jks`) |
| `PULSEMEDIA_KEYSTORE_PASSWORD` | Keystore password |
| `PULSEMEDIA_KEY_ALIAS` | Key alias inside the keystore |
| `PULSEMEDIA_KEY_PASSWORD` | Key password |

- The workflow decodes the keystore only into `${{ runner.temp }}/release.jks` during the build and deletes it in an `if: always()` cleanup step.
- Emits `android/native/app/build/outputs/apk/release/app-release.apk`.

## Pinned Toolchain & Trusted Actions

- Runner: `ubuntu-24.04`
- Official actions only: `actions/checkout@v4`, `actions/setup-java@v4`, `actions/cache@v4`, `actions/upload-artifact@v4`
- JDK: Eclipse Temurin `17`
- Android SDK: API `35`, Build-Tools `35.0.0`, NDK `27.2.12479018`, CMake `3.22.1`, Ninja
- Rust: `rust-toolchain.toml` (`stable` + `aarch64-linux-android`, `armv7-linux-androideabi`, `x86_64-linux-android`)
- `cargo-ndk`: `4.1.2` (`--locked`)
- FFmpeg: `6.1.2` from `https://ffmpeg.org/releases/ffmpeg-6.1.2.tar.xz` (verified SHA-256 `3b624649725ecdc565c903ca6643d41f33bd49239922e45c9b1442c63dca4e38`)

## FFmpeg & Licensing Summary

- Default CI build (`lgpl-source`) builds **LGPL 2.1+** shared libraries (`libavutil.so`, `libswresample.so`, `libavcodec.so`, `libavformat.so`) with unversioned Android `SONAME`s and 16 KB page alignment — supporting **M4A lossless stream copy** and **AAC transcoding**.
- **MP3 (`libmp3lame`)** is **not** enabled in default CI builds to avoid unintended GPL obligations; see [FFmpeg & Codec Licensing Guide](ffmpeg-licensing.md).
- `stub` mode builds `libpulsemedia_ffmpeg.so` without `libav*.so` (audio extraction returns a clear runtime error) and is strictly for quick smoke tests.

## Related Docs
- [Build & Verification Status](../BUILD_STATUS.md)
- [Physical ARM64 Runtime Test Plan](runtime-testing.md)
- [FFmpeg & Codec Licensing Guide](ffmpeg-licensing.md)
- [Optional Local Cross-Compile Guide](android-build.md)
- [Optional Fedora Guide (Not Required)](fedora-build.md)
