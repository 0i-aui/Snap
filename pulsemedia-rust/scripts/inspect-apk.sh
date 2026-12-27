#!/usr/bin/env bash
set -euo pipefail

# Inspects a built PulseMedia-Rust Android APK for:
#   - Zip integrity
#   - Packaged native libraries (`libpulsemedia_ui.so`, `libpulsemedia_ffmpeg.so`, `libav*.so`)
#   - Uncompressed `.so` packaging (Android 15+ `useLegacyPackaging = false`)
#   - 16 KB ELF LOAD segment alignment (required for Android 15+ / Google Play)
#   - Unversioned SONAME / DT_NEEDED entries (required by Android Bionic linker)
#   - Manifest metadata & signature (when `aapt2` / `apksigner` are available)
#
# Usage:
#   ./scripts/inspect-apk.sh [--require-ffmpeg] /path/to/app-debug.apk

REQUIRE_FFMPEG=0
APK=""
for arg in "$@"; do
  case "$arg" in
    --require-ffmpeg) REQUIRE_FFMPEG=1 ;;
    *) APK="$arg" ;;
  esac
done

if [ -z "$APK" ] || [ ! -f "$APK" ]; then
  echo "Usage: $0 [--require-ffmpeg] /path/to/app.apk" >&2
  exit 2
fi

if ! command -v unzip >/dev/null 2>&1; then
  echo "ERROR: 'unzip' is required." >&2
  exit 1
fi

FAILS=0
pass() { printf '[PASS] %s\n' "$1"; }
warn() { printf '[WARN] %s\n' "$1"; }
fail() { printf '[FAIL] %s\n' "$1" >&2; FAILS=$((FAILS + 1)); }

echo "=== Inspecting APK: $APK ==="
ls -lh "$APK"

# 1. Zip integrity
if unzip -t "$APK" >/dev/null 2>&1; then
  pass "APK archive integrity valid"
else
  fail "APK archive failed unzip -t integrity test"
fi

# 2. Check packaged native libraries & compression method
echo
echo "--- Native libraries inside APK ---"
unzip -v "$APK" | awk '/lib\/.*\.so$/ {print}' || true

for req in "lib/arm64-v8a/libpulsemedia_ui.so" "lib/arm64-v8a/libpulsemedia_ffmpeg.so"; do
  LINE="$(unzip -v "$APK" | awk -v target="$req" '$8 == target {print}')"
  if [ -z "$LINE" ]; then
    fail "Missing required native library: $req"
  else
    METHOD="$(echo "$LINE" | awk '{print $2}')"
    if [ "$METHOD" = "Stored" ]; then
      pass "$req packaged uncompressed (Stored)"
    else
      fail "$req is compressed ($METHOD); expected Stored (useLegacyPackaging = false)"
    fi
  fi
done

for fflib in libavutil.so libswresample.so libavcodec.so libavformat.so; do
  if unzip -l "$APK" "lib/arm64-v8a/$fflib" >/dev/null 2>&1; then
    pass "FFmpeg library present: lib/arm64-v8a/$fflib"
  elif [ "$REQUIRE_FFMPEG" = "1" ]; then
    fail "Missing required FFmpeg library: lib/arm64-v8a/$fflib (--require-ffmpeg set)"
  else
    warn "FFmpeg library absent: lib/arm64-v8a/$fflib (expected only in stub FFmpeg mode)"
  fi
done

# 3. Inspect ELF 16 KB page alignment & SONAME/DT_NEEDED
READELF=""
if [ -n "${ANDROID_NDK_HOME:-}" ] && [ -x "$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-readelf" ]; then
  READELF="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-readelf"
elif command -v llvm-readelf >/dev/null 2>&1; then
  READELF="$(command -v llvm-readelf)"
elif command -v readelf >/dev/null 2>&1; then
  READELF="$(command -v readelf)"
fi

if [ -n "$READELF" ]; then
  echo
  echo "--- ELF alignment & dynamic deps ($READELF) ---"
  TMP_DIR="$(mktemp -d)"
  trap 'rm -rf "$TMP_DIR"' EXIT
  unzip -q "$APK" 'lib/arm64-v8a/*.so' -d "$TMP_DIR" || true

  for so in "$TMP_DIR"/lib/arm64-v8a/*.so; do
    [ -f "$so" ] || continue
    BASE="$(basename "$so")"
    ALIGNS="$("$READELF" -lW "$so" 2>/dev/null | awk '$1 == "LOAD" {print $NF}')"
    ALIGN_OK=1
    for a in $ALIGNS; do
      DEC=$((a))
      if [ "$DEC" -lt 16384 ]; then
        ALIGN_OK=0
      fi
    done
    if [ "$ALIGN_OK" = "1" ] && [ -n "$ALIGNS" ]; then
      pass "$BASE LOAD alignment >= 16 KB ($ALIGNS)"
    else
      warn "$BASE has LOAD alignment < 16 KB ($ALIGNS) — review linker flags for Android 15+"
    fi

    VER_REFS="$("$READELF" -d "$so" 2>/dev/null | grep -E '\(SONAME\)|\(NEEDED\)' | grep '\.so\.[0-9]' || true)"
    if [ -n "$VER_REFS" ]; then
      fail "$BASE has versioned SONAME/DT_NEEDED unsupported on Android: $VER_REFS"
    else
      pass "$BASE has unversioned SONAME/DT_NEEDED"
    fi
  done
else
  warn "llvm-readelf / readelf not found; skipping ELF 16 KB alignment and SONAME checks."
fi

# 4. SDK build-tools inspection (aapt2 / apksigner)
SDK_DIR="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
BT_DIR=""
if [ -n "$SDK_DIR" ] && [ -d "$SDK_DIR/build-tools" ]; then
  BT_DIR="$SDK_DIR/build-tools/$(ls -1 "$SDK_DIR/build-tools" | sort -V | tail -n 1)"
fi

echo
echo "--- Manifest & signature ---"
if [ -n "$BT_DIR" ] && [ -x "$BT_DIR/aapt2" ]; then
  "$BT_DIR/aapt2" dump badging "$APK" | grep -E '^(package:|sdkVersion:|targetSdkVersion:|uses-permission:|native-code:)' || true
else
  warn "aapt2 not found; set ANDROID_HOME to dump manifest badging."
fi

if [ -n "$BT_DIR" ] && [ -x "$BT_DIR/apksigner" ]; then
  if "$BT_DIR/apksigner" verify --print-certs "$APK" >/dev/null 2>&1; then
    pass "APK signature verified (apksigner)"
  else
    warn "APK is unsigned or signature verification failed (expected for unsigned release APKs)."
  fi
else
  warn "apksigner not found; skipping signature verification."
fi

echo
if [ "$FAILS" -gt 0 ]; then
  echo "APK inspection FAILED with $FAILS error(s)." >&2
  exit 1
fi
echo "APK inspection PASSED."
