#!/usr/bin/env bash
set -euo pipefail

# OPTIONAL local Fedora Linux preflight checker for PulseMedia (Rust + Slint).
# NOTE: Fedora is NOT required to build this project. The primary supported build runs
# on GitHub Actions (`ubuntu-24.04`) via `.github/workflows/android-build.yml`.
# Does NOT silently skip missing required dependencies: exits non-zero if any required check fails.
#
# Usage:
#   ./scripts/preflight-fedora.sh [--require-ffmpeg] [--all-abis]
#
# Optional environment variables:
#   ANDROID_HOME / ANDROID_SDK_ROOT
#   ANDROID_NDK_HOME
#   JAVA_HOME
#   FFMPEG_SRC        (path to FFmpeg 6.1 or 7.x source tree)
#   ENABLE_MP3LAME=1  (requires MP3LAME_PREFIX)
#   MP3LAME_PREFIX    (path to cross-compiled libmp3lame prefix)

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
REQUIRED_NDK="27.2.12479018"
REQUIRED_API="35"
REQUIRED_CMAKE="3.22.1"
REQUIRED_RUST_MAJOR=1
REQUIRED_RUST_MINOR=82

REQUIRE_FFMPEG=0
ALL_ABIS=0
for arg in "$@"; do
  case "$arg" in
    --require-ffmpeg) REQUIRE_FFMPEG=1 ;;
    --all-abis) ALL_ABIS=1 ;;
    -h|--help)
      sed -n '3,16p' "$0"
      exit 0
      ;;
    *)
      echo "ERROR: Unknown argument: $arg" >&2
      exit 2
      ;;
  esac
done

FAILS=0
WARNS=0

pass() { printf '[PASS] %s\n' "$1"; }
warn() { printf '[WARN] %s\n' "$1"; WARNS=$((WARNS + 1)); }
fail() { printf '[FAIL] %s\n' "$1" >&2; FAILS=$((FAILS + 1)); }

echo "=== PulseMedia-Rust Fedora Preflight Check ==="
echo "Workspace: $REPO_ROOT"
echo

# 1. Host OS check
if [ -f /etc/fedora-release ]; then
  pass "Host OS: $(cat /etc/fedora-release)"
else
  warn "Host OS is not Fedora (/etc/fedora-release not found). DNF hints may differ."
fi

# 2. Required host CLI / build tools
for tool in git curl unzip tar make gcc clang sed grep awk; do
  if command -v "$tool" >/dev/null 2>&1; then
    pass "Tool '$tool': $(command -v "$tool")"
  else
    fail "Missing required tool '$tool'. Install on Fedora: sudo dnf install -y git curl unzip tar make gcc clang sed grep gawk"
  fi
done

if command -v nasm >/dev/null 2>&1 || command -v yasm >/dev/null 2>&1; then
  pass "Assembler found: $(command -v nasm || command -v yasm)"
else
  warn "Neither 'nasm' nor 'yasm' found (optional for arm64-v8a FFmpeg, useful for x86_64): sudo dnf install -y nasm"
fi

if command -v pkg-config >/dev/null 2>&1; then
  pass "Tool 'pkg-config': $(command -v pkg-config)"
else
  fail "Missing 'pkg-config' (needed by desktop Slint/crate checks). Install: sudo dnf install -y pkgconf-pkg-config"
fi

# Host desktop dev libraries used by `cargo test` / `cargo check` for Slint on Linux
if command -v pkg-config >/dev/null 2>&1; then
  for pc in fontconfig xkbcommon; do
    if pkg-config --exists "$pc" 2>/dev/null; then
      pass "Host library '$pc': $(pkg-config --modversion "$pc" 2>/dev/null || echo ok)"
    else
      warn "Host dev library '$pc' not found (needed for host Slint compile/test): sudo dnf install -y fontconfig-devel libxkbcommon-devel wayland-devel"
    fi
  done
fi

# 3. Rust toolchain & targets
if command -v rustc >/dev/null 2>&1 && command -v cargo >/dev/null 2>&1; then
  RUSTC_VER="$(rustc --version | awk '{print $2}')"
  RUST_MAJ="$(echo "$RUSTC_VER" | cut -d. -f1)"
  RUST_MIN="$(echo "$RUSTC_VER" | cut -d. -f2)"
  if [ "$RUST_MAJ" -gt "$REQUIRED_RUST_MAJOR" ] || { [ "$RUST_MAJ" -eq "$REQUIRED_RUST_MAJOR" ] && [ "$RUST_MIN" -ge "$REQUIRED_RUST_MINOR" ]; }; then
    pass "rustc $RUSTC_VER (>= ${REQUIRED_RUST_MAJOR}.${REQUIRED_RUST_MINOR})"
  else
    fail "rustc $RUSTC_VER is older than required ${REQUIRED_RUST_MAJOR}.${REQUIRED_RUST_MINOR}. Run: rustup update stable"
  fi
  pass "cargo: $(cargo --version)"
else
  fail "Missing rustc/cargo. Install: curl --proto '=https' --tlsv1.2 -sSf https://sh.rustup.rs | sh"
fi

if command -v rustup >/dev/null 2>&1; then
  INSTALLED_TARGETS="$(rustup target list --installed)"
  REQ_TARGETS=(aarch64-linux-android)
  if [ "$ALL_ABIS" = "1" ]; then
    REQ_TARGETS+=(armv7-linux-androideabi x86_64-linux-android)
  fi
  for t in "${REQ_TARGETS[@]}"; do
    if echo "$INSTALLED_TARGETS" | grep -qx "$t"; then
      pass "Rust target installed: $t"
    else
      fail "Missing Rust target '$t'. Run: rustup target add $t"
    fi
  done
  if [ "$ALL_ABIS" = "0" ]; then
    for opt_t in armv7-linux-androideabi x86_64-linux-android; do
      if ! echo "$INSTALLED_TARGETS" | grep -qx "$opt_t"; then
        warn "Optional target '$opt_t' missing (listed in rust-toolchain.toml; rustup may auto-download it inside the workspace)."
      fi
    done
  fi
else
  fail "Missing 'rustup'. Install Rust via rustup so Android targets can be managed."
fi

if command -v cargo-ndk >/dev/null 2>&1; then
  pass "cargo-ndk: $(cargo-ndk --version 2>/dev/null || echo installed)"
else
  fail "Missing 'cargo-ndk'. Run: cargo install cargo-ndk"
fi

# 4. JDK 17+
JAVA_BIN=""
if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ]; then
  JAVA_BIN="$JAVA_HOME/bin/java"
elif command -v java >/dev/null 2>&1; then
  JAVA_BIN="$(command -v java)"
fi

if [ -n "$JAVA_BIN" ]; then
  JAVA_VER_LINE="$("$JAVA_BIN" -version 2>&1 | head -n 1)"
  JAVA_MAJOR="$(echo "$JAVA_VER_LINE" | sed -E 's/.*version "([0-9]+).*/\1/')"
  if [ "$JAVA_MAJOR" -ge 17 ] 2>/dev/null; then
    pass "JDK: $JAVA_VER_LINE (${JAVA_HOME:-via PATH})"
    if [ "$JAVA_MAJOR" -gt 21 ]; then
      warn "JDK major version is $JAVA_MAJOR; AGP 8.7.3 + Gradle 8.9 are best verified with JDK 17 or 21."
    fi
  else
    fail "JDK >= 17 required (found: $JAVA_VER_LINE). Install on Fedora: sudo dnf install -y java-17-openjdk-devel"
  fi
else
  fail "Missing JDK 17+. Install on Fedora: sudo dnf install -y java-17-openjdk-devel"
fi

if ! command -v javac >/dev/null 2>&1 && ! { [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/javac" ]; }; then
  fail "Missing 'javac' (JRE installed without JDK?). Install: sudo dnf install -y java-17-openjdk-devel"
fi

# 5. Android SDK detection
SDK_DIR="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -z "$SDK_DIR" ]; then
  for candidate in "$HOME/Android/Sdk" "$HOME/android-sdk" "/opt/android-sdk"; do
    if [ -d "$candidate" ]; then
      SDK_DIR="$candidate"
      break
    fi
  done
fi

if [ -n "$SDK_DIR" ] && [ -d "$SDK_DIR" ]; then
  pass "Android SDK: $SDK_DIR"
  if [ -d "$SDK_DIR/platforms/android-$REQUIRED_API" ]; then
    pass "Android platform API $REQUIRED_API installed"
  else
    fail "Missing Android platform 'platforms;android-$REQUIRED_API'. Run: sdkmanager \"platforms;android-$REQUIRED_API\""
  fi
  if [ -d "$SDK_DIR/build-tools" ] && [ -n "$(ls -A "$SDK_DIR/build-tools" 2>/dev/null)" ]; then
    LATEST_BT="$(ls -1 "$SDK_DIR/build-tools" | sort -V | tail -n 1)"
    pass "Android build-tools: $LATEST_BT"
  else
    fail "Missing Android build-tools. Run: sdkmanager \"build-tools;35.0.0\""
  fi
else
  fail "Android SDK not found. Set ANDROID_HOME and install Android command-line tools (API $REQUIRED_API)."
fi

# 6. Android NDK detection
NDK_DIR="${ANDROID_NDK_HOME:-}"
if [ -z "$NDK_DIR" ] && [ -n "$SDK_DIR" ] && [ -d "$SDK_DIR/ndk/$REQUIRED_NDK" ]; then
  NDK_DIR="$SDK_DIR/ndk/$REQUIRED_NDK"
fi

if [ -n "$NDK_DIR" ] && [ -d "$NDK_DIR" ]; then
  NDK_VER="$(basename "$NDK_DIR")"
  if [ "$NDK_VER" = "$REQUIRED_NDK" ]; then
    pass "Android NDK: $NDK_DIR (matches app/build.gradle.kts)"
  else
    warn "Android NDK at $NDK_DIR differs from pinned ndkVersion=$REQUIRED_NDK in app/build.gradle.kts."
  fi
  if [ -x "$NDK_DIR/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android26-clang" ]; then
    pass "NDK ARM64 clang compiler found (API 26)"
  else
    fail "Missing NDK ARM64 clang compiler under $NDK_DIR/toolchains/llvm/prebuilt/linux-x86_64/bin/"
  fi
  if [ -x "$NDK_DIR/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-readelf" ]; then
    pass "NDK llvm-readelf found (for 16 KB ELF & SONAME inspection)"
  else
    warn "NDK llvm-readelf not found; APK ELF inspection will be limited."
  fi
else
  fail "Android NDK $REQUIRED_NDK not found. Set ANDROID_NDK_HOME or run: sdkmanager \"ndk;$REQUIRED_NDK\""
fi

# 7. CMake detection (SDK preferred, system fallback)
CMAKE_BIN=""
if [ -n "$SDK_DIR" ] && [ -x "$SDK_DIR/cmake/$REQUIRED_CMAKE/bin/cmake" ]; then
  CMAKE_BIN="$SDK_DIR/cmake/$REQUIRED_CMAKE/bin/cmake"
elif command -v cmake >/dev/null 2>&1; then
  CMAKE_BIN="$(command -v cmake)"
fi

if [ -n "$CMAKE_BIN" ]; then
  CMAKE_VER="$("$CMAKE_BIN" --version | head -n 1)"
  pass "CMake: $CMAKE_VER ($CMAKE_BIN)"
  if [ -n "$SDK_DIR" ] && [ ! -d "$SDK_DIR/cmake/$REQUIRED_CMAKE" ]; then
    warn "Android SDK cmake;$REQUIRED_CMAKE not found (Gradle expects version $REQUIRED_CMAKE). Run: sdkmanager \"cmake;$REQUIRED_CMAKE\""
  fi
else
  fail "Missing CMake $REQUIRED_CMAKE. Run: sdkmanager \"cmake;$REQUIRED_CMAKE\" (or sudo dnf install -y cmake)"
fi

# 8. Gradle / wrapper check
if [ -x "$REPO_ROOT/android/native/gradlew" ] && [ -f "$REPO_ROOT/android/native/gradle/wrapper/gradle-wrapper.jar" ]; then
  pass "Gradle wrapper ready at android/native/gradlew"
elif command -v gradle >/dev/null 2>&1; then
  warn "gradle-wrapper.jar not yet generated; system 'gradle' found ($(gradle --version 2>/dev/null | grep '^Gradle ' || echo ok)). Run 'cd android/native && gradle wrapper --gradle-version 8.9'."
else
  fail "Neither android/native/gradlew(+jar) nor system 'gradle' found. Install Gradle 8.9+ or generate wrapper via Android Studio."
fi

# 9. FFmpeg source & optional libmp3lame check
if [ -n "${FFMPEG_SRC:-}" ]; then
  if [ -x "$FFMPEG_SRC/configure" ] && [ -d "$FFMPEG_SRC/libavformat" ]; then
    pass "FFmpeg source tree: $FFMPEG_SRC"
  else
    fail "FFMPEG_SRC ($FFMPEG_SRC) does not look like a valid FFmpeg source directory."
  fi
elif [ "$REQUIRE_FFMPEG" = "1" ]; then
  fail "FFMPEG_SRC is not set (--require-ffmpeg was specified). Point FFMPEG_SRC to FFmpeg 6.1 or 7.x source."
elif [ -f "$REPO_ROOT/android/native/ffmpeg-build/arm64-v8a/lib/libavformat.so" ]; then
  pass "Prebuilt FFmpeg arm64-v8a libs already present under android/native/ffmpeg-build/arm64-v8a/"
else
  warn "FFMPEG_SRC not set and no prebuilt FFmpeg libs found. Build will fall back to stub libpulsemedia_ffmpeg.so (no audio extraction)."
fi

if [ "${ENABLE_MP3LAME:-0}" = "1" ]; then
  if [ -n "${MP3LAME_PREFIX:-}" ] && [ -d "$MP3LAME_PREFIX/include" ] && [ -d "$MP3LAME_PREFIX/lib" ]; then
    pass "ENABLE_MP3LAME=1 and MP3LAME_PREFIX valid: $MP3LAME_PREFIX"
  else
    fail "ENABLE_MP3LAME=1 requires MP3LAME_PREFIX pointing to cross-compiled libmp3lame (with include/ and lib/)."
  fi
fi

# 10. Summary
echo
echo "=== Summary: $FAILS failure(s), $WARNS warning(s) ==="
if [ "$FAILS" -gt 0 ]; then
  echo "Preflight FAILED. Resolve the [FAIL] items above before building." >&2
  exit 1
fi
echo "Preflight PASSED."
