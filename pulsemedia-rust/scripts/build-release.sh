#!/usr/bin/env bash
set -euo pipefail

# Reproducible ARM64 Android build workflow for PulseMedia-Rust on Fedora Linux.
#
# Usage:
#   ./scripts/build-release.sh [options]
#
# Options:
#   --mode debug|release     Build variant (default: release)
#   --ffmpeg-src <dir>       Path to FFmpeg 6.1/7.x source (or set FFMPEG_SRC env var)
#   --enable-mp3lame         Enable GPL/libmp3lame MP3 encoding (requires MP3LAME_PREFIX)
#   --skip-ffmpeg            Explicitly allow stub libpulsemedia_ffmpeg.so if prebuilts absent
#   --skip-tests             Skip host Rust unit tests
#   --all-abis               Build arm64-v8a, armeabi-v7a, and x86_64
#   -h, --help               Show this help text
#
# Release signing environment variables (never hardcoded):
#   PULSEMEDIA_KEYSTORE_PATH
#   PULSEMEDIA_KEYSTORE_PASSWORD
#   PULSEMEDIA_KEY_ALIAS
#   PULSEMEDIA_KEY_PASSWORD

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
ANDROID_DIR="$REPO_ROOT/android/native"

MODE="release"
FFMPEG_SRC="${FFMPEG_SRC:-}"
SKIP_FFMPEG=0
SKIP_TESTS=0
ALL_ABIS=0
ENABLE_MP3LAME="${ENABLE_MP3LAME:-0}"

while [ "$#" -gt 0 ]; do
  case "$1" in
    --mode)
      MODE="${2:-}"
      shift 2
      ;;
    --ffmpeg-src)
      FFMPEG_SRC="${2:-}"
      shift 2
      ;;
    --enable-mp3lame)
      ENABLE_MP3LAME=1
      shift
      ;;
    --skip-ffmpeg)
      SKIP_FFMPEG=1
      shift
      ;;
    --skip-tests)
      SKIP_TESTS=1
      shift
      ;;
    --all-abis)
      ALL_ABIS=1
      shift
      ;;
    -h|--help)
      sed -n '3,22p' "$0"
      exit 0
      ;;
    *)
      echo "ERROR: Unknown option: $1" >&2
      exit 2
      ;;
  esac
done

if [ "$MODE" != "debug" ] && [ "$MODE" != "release" ]; then
  echo "ERROR: --mode must be 'debug' or 'release' (got '$MODE')." >&2
  exit 2
fi

export ENABLE_MP3LAME
export FFMPEG_SRC

# 1. Run strict Fedora preflight (never silently skip missing deps)
PREFLIGHT_ARGS=()
if [ "$ALL_ABIS" = "1" ]; then
  PREFLIGHT_ARGS+=(--all-abis)
fi
if [ "$SKIP_FFMPEG" = "0" ] && [ ! -f "$ANDROID_DIR/ffmpeg-build/arm64-v8a/lib/libavformat.so" ]; then
  PREFLIGHT_ARGS+=(--require-ffmpeg)
fi
"$SCRIPT_DIR/preflight-fedora.sh" "${PREFLIGHT_ARGS[@]}"

# Auto-populate ANDROID_NDK_HOME from ANDROID_HOME/ANDROID_SDK_ROOT if unset
SDK_DIR="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
export ANDROID_HOME="${ANDROID_HOME:-$SDK_DIR}"
if [ -z "${ANDROID_NDK_HOME:-}" ] && [ -d "$ANDROID_HOME/ndk/27.2.12479018" ]; then
  export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/27.2.12479018"
fi

# 2. Pure-Rust host unit tests
if [ "$SKIP_TESTS" = "0" ]; then
  echo
  echo "=== Step 1/5: Host Rust unit tests ==="
  (cd "$REPO_ROOT" && cargo test --workspace --exclude android-bridge)
else
  echo "=== Step 1/5: Host Rust unit tests (skipped via --skip-tests) ==="
fi

# 3. FFmpeg cross-compilation (ARM64 default, optional all ABIs)
ABIS=(arm64-v8a)
if [ "$ALL_ABIS" = "1" ]; then
  ABIS=(arm64-v8a armeabi-v7a x86_64)
fi

echo
echo "=== Step 2/5: FFmpeg shared libraries ==="
if [ -n "$FFMPEG_SRC" ]; then
  for abi in "${ABIS[@]}"; do
    echo "Building FFmpeg for $abi (ENABLE_MP3LAME=$ENABLE_MP3LAME)..."
    "$SCRIPT_DIR/build-ffmpeg-android.sh" "$FFMPEG_SRC" "$abi" 26
  done
elif [ -f "$ANDROID_DIR/ffmpeg-build/arm64-v8a/lib/libavformat.so" ]; then
  echo "Reusing existing prebuilt FFmpeg libs under android/native/ffmpeg-build/."
elif [ "$SKIP_FFMPEG" = "1" ]; then
  echo "WARNING: Proceeding with stub libpulsemedia_ffmpeg.so (--skip-ffmpeg set). Audio extraction will return an unavailable error." >&2
fi

# 4. Rust Android native library (`libpulsemedia_ui.so`)
echo
echo "=== Step 3/5: Rust/Slint native library (libpulsemedia_ui.so) ==="
RUST_BUILD_ARGS=()
if [ "$ALL_ABIS" = "1" ]; then
  RUST_BUILD_ARGS+=(--all-abis)
fi
"$SCRIPT_DIR/build-android.sh" "${RUST_BUILD_ARGS[@]}"

# 5. Ensure Gradle wrapper and package APK
echo
echo "=== Step 4/5: Gradle APK packaging ($MODE) ==="
cd "$ANDROID_DIR"
if [ ! -x "./gradlew" ] || [ ! -f "gradle/wrapper/gradle-wrapper.jar" ]; then
  if command -v gradle >/dev/null 2>&1; then
    echo "Generating Gradle 8.9 wrapper..."
    gradle wrapper --gradle-version 8.9
  else
    echo "ERROR: gradlew/gradle-wrapper.jar missing and system 'gradle' not found." >&2
    exit 1
  fi
fi

GRADLE_PROPS=()
if [ "$ALL_ABIS" = "1" ]; then
  GRADLE_PROPS+=("-Ppulsemedia.allAbis=true")
fi
if [ "$ENABLE_MP3LAME" = "1" ]; then
  GRADLE_PROPS+=("-Ppulsemedia.enableMp3Lame=true")
fi

if [ "$MODE" = "release" ]; then
  if [ -z "${PULSEMEDIA_KEYSTORE_PATH:-}" ] || [ -z "${PULSEMEDIA_KEYSTORE_PASSWORD:-}" ] || \
     [ -z "${PULSEMEDIA_KEY_ALIAS:-}" ] || [ -z "${PULSEMEDIA_KEY_PASSWORD:-}" ]; then
    if [ "$REQUIRE_SIGNING" = "1" ]; then
      echo "ERROR: Release signing env vars are required (--require-signing). Never ship an unsigned release APK labeled as signed." >&2
      exit 1
    fi
    echo "WARNING: Release signing env vars not fully set; Gradle will emit an UNSIGNED release APK (not installable until signed)." >&2
  fi
  ./gradlew assembleRelease "${GRADLE_PROPS[@]}"
  APK_PATH="$(find app/build/outputs/apk/release -maxdepth 1 -name '*.apk' | head -n 1 || true)"
else
  ./gradlew assembleDebug "${GRADLE_PROPS[@]}"
  APK_PATH="$(find app/build/outputs/apk/debug -maxdepth 1 -name '*.apk' | head -n 1 || true)"
fi

if [ -z "$APK_PATH" ] || [ ! -f "$APK_PATH" ]; then
  echo "ERROR: Expected APK not found under app/build/outputs/apk/$MODE." >&2
  exit 1
fi

echo
echo "=== Step 5/5: Inspecting built APK ==="
"$SCRIPT_DIR/inspect-apk.sh" "$ANDROID_DIR/$APK_PATH"
echo
echo "Build complete: $ANDROID_DIR/$APK_PATH"
