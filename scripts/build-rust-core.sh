#!/usr/bin/env bash
# Builds libsnapcore.so for the two ABIs Snap ships and drops it where Gradle expects it.
set -euo pipefail

cd "$(dirname "$0")/.."

echo "== toolchain check"
command -v cargo >/dev/null || { echo "cargo not on PATH" >&2; exit 1; }
cargo --version
rustc --version

NDK="${ANDROID_NDK_HOME:-}"
if [ -z "$NDK" ] || [ ! -d "$NDK" ]; then
  for candidate in "${ANDROID_HOME:-/tmp/sdk}"/ndk/*; do
    if [ -d "$candidate" ]; then NDK="$candidate"; fi
  done
fi
if [ -z "$NDK" ] || [ ! -d "$NDK" ]; then
  echo "Android NDK not found (ANDROID_NDK_HOME=$NDK, ANDROID_HOME=${ANDROID_HOME:-unset})" >&2
  exit 1
fi
echo "NDK: $NDK"

CLANG_AARCH64="$(find "$NDK" -name 'aarch64-linux-android24-clang' | head -1)"
CLANG_ARMV7="$(find "$NDK" -name 'armv7a-linux-androideabi24-clang' | head -1)"
echo "clang arm64: ${CLANG_AARCH64:-MISSING}"
echo "clang armv7: ${CLANG_ARMV7:-MISSING}"
if [ -z "$CLANG_AARCH64" ] || [ -z "$CLANG_ARMV7" ]; then
  echo "NDK clang wrappers not found under $NDK" >&2
  exit 1
fi
LLVM_AR="$(find "$NDK" -name 'llvm-ar' | head -1)"

build_target() {
  local target="$1" abi="$2" clang="$3"
  local upper
  upper="$(echo "$target" | tr 'a-z-' 'A-Z_')"
  echo "== building snapcore for $abi ($target) with $clang"
  export "CARGO_TARGET_${upper}_LINKER=$clang"
  export "CC_${upper}=$clang"
  export "AR_${upper}=$LLVM_AR"
  cargo build --release --target "$target" --manifest-path rust/snapcore/Cargo.toml
  mkdir -p "app/src/main/jniLibs/$abi"
  cp "rust/snapcore/target/$target/release/libsnapcore.so" "app/src/main/jniLibs/$abi/libsnapcore.so"
  echo "   -> app/src/main/jniLibs/$abi/libsnapcore.so ($(wc -c < "app/src/main/jniLibs/$abi/libsnapcore.so") bytes)"
}

build_target aarch64-linux-android arm64-v8a "$CLANG_AARCH64"
build_target armv7-linux-androideabi armeabi-v7a "$CLANG_ARMV7"

echo "== rust core built for arm64-v8a and armeabi-v7a"
