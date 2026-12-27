# FFmpeg & Codec Licensing Guide

PulseMedia's native Android audio-extraction bridge (`android/native/app/src/main/cpp/pulsemedia_ffmpeg.c`) dynamically links against prebuilt FFmpeg shared libraries (`libavformat`, `libavcodec`, `libswresample`, `libavutil`). Because FFmpeg's license depends on its configure flags, choose the build configuration intentionally before distributing an APK/AAB.

## 1. Default Build — LGPL 2.1+ (Recommended for Proprietary/Store Distribution)

When `./scripts/build-ffmpeg-android.sh` runs **without** `ENABLE_MP3LAME=1`:

- `--enable-gpl` is **not** passed.
- `--enable-nonfree` is **not** passed.
- `--enable-shared --disable-static` produces dynamically linked `.so` files.
- Supported features in `pulsemedia_ffmpeg.c`:
  - **M4A lossless stream copy** (remuxing AAC/MP4/M4A audio without re-encoding).
  - **AAC transcoding** via FFmpeg's built-in `aac` encoder.
  - **MP3 output** returns a clear runtime error explaining that `libmp3lame` was not enabled in this build.

### LGPL Obligations When Distributing Shared Libraries
1. Include the LGPL 2.1+ license text and a notice stating that the app uses FFmpeg libraries in an in-app "Open Source Licenses" screen or accompanying legal notice.
2. Provide the exact FFmpeg source code version (and any modifications, plus build scripts/flags used) upon request, or host it publicly.
3. Keep FFmpeg dynamically linked (`.so`) so end users can in principle replace the library.
4. Do **not** strip copyright notices or claim authorship of FFmpeg.

## 2. Optional MP3 Build — `libmp3lame` (GPL/LGPL Implications)

When built with `ENABLE_MP3LAME=1` and `MP3LAME_PREFIX=<path>`:

- `scripts/build-ffmpeg-android.sh` passes `--enable-gpl --enable-libmp3lame`.
- `CMakeLists.txt` enables `-DPULSEMEDIA_HAS_MP3LAME=1` when `PULSEMEDIA_ENABLE_MP3LAME=1` (set via `ENABLE_MP3LAME=1` or `-Ppulsemedia.enableMp3Lame=true`).
- Note: Passing `--enable-gpl` makes the resulting FFmpeg build **GPL v2/v3** (or higher). Linking a closed-source app directly against GPL binaries is generally prohibited unless your app is distributed under a GPL-compatible license.
- **Alternative:** `libmp3lame` itself is LGPL 2.0+; if you verify FFmpeg can be configured with `--enable-libmp3lame` **without** `--enable-gpl` on your chosen FFmpeg release, confirm license compatibility with legal counsel before shipping.

## 3. Codec Patent Awareness

Software licenses (LGPL/GPL) do not automatically grant patent licenses for audio/video formats (such as AAC or certain container/codec standards) in every jurisdiction. Verify patent requirements for your target distribution regions before commercial release.

## 4. Safe Fallback Without Prebuilt FFmpeg

If `android/native/ffmpeg-build/<abi>/` does not exist when Gradle runs CMake, `CMakeLists.txt` builds a stub `libpulsemedia_ffmpeg.so` that cleanly reports an unavailable-FFmpeg error instead of crashing the build or executing an unsafe CLI binary from writable app storage.
