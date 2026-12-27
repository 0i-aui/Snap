#!/usr/bin/env bash
set -euo pipefail

# Cross-compiles the PulseMedia Rust/Slint shared library (`libpulsemedia_ui.so`)
# for Android ABIs using cargo-ndk with 16 KB ELF page-size alignment (Android 15+).
#
# Defaults to primary ABI `arm64-v8a` with `--features android-activity`.
# Pass `--all-abis` to also build `armeabi-v7a` and `x86_64`.
#
# Prerequisites:
#   - rustup target add aarch64-linux-android (plus armv7-linux-androideabi x86_64-linux-android for --all-abis)
#   - cargo install cargo-ndk
#   - ANDROID_NDK_HOME pointing to NDK r27+ (recommended for 16 KB page alignment)
#
# Usage:
#   ./scripts/build-android.sh [out-dir] [--all-abis]

if ! command -v cargo-ndk >/dev/null 2>&1; then
  echo "ERROR: cargo-ndk is not installed. Run: cargo install cargo-ndk" >&2
  exit 1
fi

if [ -z "${ANDROID_NDK_HOME:-}" ]; then
  echo "ERROR: ANDROID_NDK_HOME is not set." >&2
  exit 1
fi

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
OUT_DIR="$REPO_ROOT/android/native/app/src/main/jniLibs"
ALL_ABIS=0
for arg in "$@"; do
  case "$arg" in
    --all-abis) ALL_ABIS=1 ;;
    *) OUT_DIR="$arg" ;;
  esac
done

if [ "$ALL_ABIS" = "1" ]; then
  ABIS=(arm64-v8a armeabi-v7a x86_64)
  TARGETS=(aarch64-linux-android armv7-linux-androideabi x86_64-linux-android)
else
  ABIS=(arm64-v8a)
  TARGETS=(aarch64-linux-android)
fi

if command -v rustup >/dev/null 2>&1; then
  INSTALLED="$(rustup target list --installed)"
  for target in "${TARGETS[@]}"; do
    if ! echo "$INSTALLED" | grep -qx "$target"; then
      echo "ERROR: Missing rustup target '$target'. Run: rustup target add $target" >&2
      exit 1
    fi
  done
fi

mkdir -p "$OUT_DIR"

export RUSTFLAGS="${RUSTFLAGS:-} -C link-arg=-Wl,-z,max-page-size=16384 -C link-arg=-Wl,-z,common-page-size=16384"

ABI_ARGS=()
for abi in "${ABIS[@]}"; do
  ABI_ARGS+=(-t "$abi")
done

(
  cd "$REPO_ROOT"
  cargo ndk \
    "${ABI_ARGS[@]}" \
    -o "$OUT_DIR" \
    build --release -p pulsemedia-ui --features android-activity
)

echo "Built libpulsemedia_ui.so (${ABIS[*]}) into $OUT_DIR"
