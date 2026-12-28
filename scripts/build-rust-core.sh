#!/usr/bin/env bash
# Builds libsnapcore.so for the two ABIs Snap ships and drops it where Gradle expects it.
set -euo pipefail

cd "$(dirname "$0")/.."

NDK="${ANDROID_NDK_HOME:-${ANDROID_HOME:-/tmp/sdk}/ndk/27.2.12479018}"
if [ ! -d "$NDK" ]; then
  echo "Android NDK not found at $NDK" >&2
  echo "Set ANDROID_NDK_HOME to an installed NDK (r27 or newer)." >&2
  exit 1
fi

TOOLCHAIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
API=24

build_target() {
  local target="$1" abi="$2" linker="$3"
  echo "== building snapcore for $abi ($target)"
  CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$TOOLCHAIN/aarch64-linux-android${API}-clang" \
  CARGO_TARGET_ARMV7_LINUX_ANDROIDEABI_LINKER="$TOOLCHAIN/armv7a-linux-androideabi${API}-clang" \
  CC_aarch64_linux_android="$TOOLCHAIN/aarch64-linux-android${API}-clang" \
  CC_armv7_linux_androideabi="$TOOLCHAIN/armv7a-linux-androideabi${API}-clang" \
  AR_aarch64_linux_android="$TOOLCHAIN/llvm-ar" \
  AR_armv7_linux_androideabi="$TOOLCHAIN/llvm-ar" \
  cargo build --release --target "$target" --manifest-path rust/snapcore/Cargo.toml
  mkdir -p "app/src/main/jniLibs/$abi"
  cp "rust/snapcore/target/$target/release/libsnapcore.so" "app/src/main/jniLibs/$abi/libsnapcore.so"
  echo "   -> app/src/main/jniLibs/$abi/libsnapcore.so"
}

build_target aarch64-linux-android arm64-v8a aarch64-linux-android
build_target armv7-linux-androideabi armeabi-v7a armv7a-linux-androideabi

echo "== rust core built for arm64-v8a and armeabi-v7a"
