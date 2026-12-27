#!/usr/bin/env bash
set -euo pipefail

# Reference script for cross-compiling FFmpeg shared libraries (`libav*.so`) for Android.
# Supports arm64-v8a, armeabi-v7a, and x86_64 with 16 KB page alignment (Android 15+).
#
# LICENSING NOTICE:
#   - Default build produces LGPL-compatible shared libraries WITHOUT libmp3lame.
#   - To enable MP3 encoding (`-c:a libmp3lame`), cross-compile libmp3lame first,
#     set ENABLE_MP3LAME=1 and MP3LAME_PREFIX=/path/to/lame/<abi>, and review GPL/LGPL
#     compliance requirements before distributing binaries.
#
# ARCHITECTURE NOTE:
#   - `--disable-programs` produces shared `libav*.so` libraries only (no `ffmpeg` CLI).
#     On Android 10+ (API 29+), SELinux W^X blocks execve() from writable app data dirs.
#     Use JNI/FFI against `libavformat`/`libavcodec`/`libavutil` directly in production.
#
# Usage:
#   ./scripts/build-ffmpeg-android.sh /path/to/ffmpeg-source [abi] [api-level]

FFMPEG_SRC="${1:-}"
ABI="${2:-arm64-v8a}"
API="${3:-26}"

if [ -z "$FFMPEG_SRC" ] || [ ! -d "$FFMPEG_SRC" ]; then
  echo "Usage: $0 /path/to/ffmpeg-source [arm64-v8a|armeabi-v7a|x86_64] [api-level]" >&2
  exit 1
fi

if [ -z "${ANDROID_NDK_HOME:-}" ]; then
  echo "ERROR: ANDROID_NDK_HOME is not set." >&2
  exit 1
fi

HOST_OS="$(uname -s | tr '[:upper:]' '[:lower:]')"
case "$HOST_OS" in
  linux*) HOST_TAG="linux-x86_64" ; JOBS="$(nproc)" ;;
  darwin*) HOST_TAG="darwin-x86_64" ; JOBS="$(sysctl -n hw.ncpu)" ;;
  *) echo "ERROR: Unsupported host OS: $HOST_OS" >&2 ; exit 1 ;;
esac

case "$ABI" in
  arm64-v8a)
    ARCH="aarch64"
    TRIPLE="aarch64-linux-android"
    EXTRA_ARCH_FLAGS=""
    ;;
  armeabi-v7a)
    ARCH="arm"
    TRIPLE="armv7a-linux-androideabi"
    EXTRA_ARCH_FLAGS="--cpu=armv7-a"
    ;;
  x86_64)
    ARCH="x86_64"
    TRIPLE="x86_64-linux-android"
    EXTRA_ARCH_FLAGS="--disable-asm"
    ;;
  *)
    echo "ERROR: Unsupported ABI '$ABI' (expected arm64-v8a, armeabi-v7a, or x86_64)" >&2
    exit 1
    ;;
esac

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
TOOLCHAIN="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/$HOST_TAG"
PREFIX="$REPO_ROOT/android/native/ffmpeg-build/$ABI"
JNILIBS_DIR="$REPO_ROOT/android/native/app/src/main/jniLibs/$ABI"
mkdir -p "$PREFIX" "$JNILIBS_DIR"

EXTRA_CFLAGS=""
EXTRA_LDFLAGS="-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384"
CODEC_FLAGS=()
if [ "${ENABLE_MP3LAME:-0}" = "1" ]; then
  if [ -z "${MP3LAME_PREFIX:-}" ] || [ ! -d "$MP3LAME_PREFIX" ]; then
    echo "ERROR: ENABLE_MP3LAME=1 requires MP3LAME_PREFIX pointing to cross-compiled libmp3lame." >&2
    exit 1
  fi
  EXTRA_CFLAGS="-I$MP3LAME_PREFIX/include"
  EXTRA_LDFLAGS="$EXTRA_LDFLAGS -L$MP3LAME_PREFIX/lib"
  CODEC_FLAGS=(--enable-gpl --enable-libmp3lame)
fi

cd "$FFMPEG_SRC"

# Android's Bionic linker expects unversioned shared library names & SONAMEs
# (e.g., libavcodec.so, not libavcodec.so.61). Patch configure idempotently.
if [ ! -f configure.pulsemedia.bak ]; then
  cp -p configure configure.pulsemedia.bak
fi
sed -i \
  -e "s/SLIBNAME_WITH_MAJOR='\$(SLIBNAME)\.\$(LIBMAJOR)'/SLIBNAME_WITH_MAJOR='\$(SLIBNAME)'/g" \
  -e "s/SLIBNAME_WITH_MAJOR=\"\$(SLIBNAME)\.\$(LIBMAJOR)\"/SLIBNAME_WITH_MAJOR=\"\$(SLIBNAME)\"/g" \
  -e "s/SLIB_INSTALL_NAME='\$(SLIBNAME_WITH_VERSION)'/SLIB_INSTALL_NAME='\$(SLIBNAME)'/g" \
  -e "s/SLIB_INSTALL_NAME=\"\$(SLIBNAME_WITH_VERSION)\"/SLIB_INSTALL_NAME=\"\$(SLIBNAME)\"/g" \
  -e "s/SLIB_INSTALL_LINKS='\$(SLIBNAME_WITH_MAJOR) \$(SLIBNAME)'/SLIB_INSTALL_LINKS=''/g" \
  -e "s/SLIB_INSTALL_LINKS=\"\$(SLIBNAME_WITH_MAJOR) \$(SLIBNAME)\"/SLIB_INSTALL_LINKS=\"\"/g" \
  -e "s/LIB_INSTALL_EXTRA_CMD='\$\$(RANLIB) \"\$(LIBDIR)\/\$(LIBNAME)\"'/LIB_INSTALL_EXTRA_CMD=''/g" \
  configure

# Clean previous build outputs if switching ABIs inside the same source tree.
if [ -f ffbuild/config.mak ]; then
  make distclean >/dev/null 2>&1 || true
fi

./configure \
  --prefix="$PREFIX" \
  --target-os=android \
  --arch="$ARCH" \
  $EXTRA_ARCH_FLAGS \
  --enable-cross-compile \
  --enable-pic \
  --cc="$TOOLCHAIN/bin/${TRIPLE}${API}-clang" \
  --cxx="$TOOLCHAIN/bin/${TRIPLE}${API}-clang++" \
  --ar="$TOOLCHAIN/bin/llvm-ar" \
  --ranlib="$TOOLCHAIN/bin/llvm-ranlib" \
  --strip="$TOOLCHAIN/bin/llvm-strip" \
  --sysroot="$TOOLCHAIN/sysroot" \
  --extra-cflags="$EXTRA_CFLAGS" \
  --extra-ldflags="$EXTRA_LDFLAGS" \
  --enable-shared \
  --disable-static \
  --disable-doc \
  --disable-programs \
  --disable-avdevice \
  --disable-postproc \
  --enable-small \
  "${CODEC_FLAGS[@]}"

make -j"$JOBS"
make install

for lib in libavutil.so libswresample.so libavcodec.so libavformat.so; do
  if [ ! -f "$PREFIX/lib/$lib" ]; then
    echo "ERROR: Expected FFmpeg library missing: $PREFIX/lib/$lib" >&2
    exit 1
  fi
  cp -f "$PREFIX/lib/$lib" "$JNILIBS_DIR/$lib"
  if [ -x "$TOOLCHAIN/bin/llvm-readelf" ]; then
    if "$TOOLCHAIN/bin/llvm-readelf" -d "$JNILIBS_DIR/$lib" | grep -E '\(SONAME\)|\(NEEDED\)' | grep -q '\.so\.[0-9]'; then
      echo "ERROR: Versioned SONAME/DT_NEEDED detected in $lib (unsupported on Android)." >&2
      "$TOOLCHAIN/bin/llvm-readelf" -d "$JNILIBS_DIR/$lib" | grep -E '\(SONAME\)|\(NEEDED\)' >&2
      exit 1
    fi
  fi
done

if [ "${ENABLE_MP3LAME:-0}" = "1" ] && [ -f "$MP3LAME_PREFIX/lib/libmp3lame.so" ]; then
  cp -f "$MP3LAME_PREFIX/lib/libmp3lame.so" "$JNILIBS_DIR/libmp3lame.so"
fi

echo "FFmpeg $ABI shared libraries installed under $PREFIX/lib and copied to $JNILIBS_DIR"
