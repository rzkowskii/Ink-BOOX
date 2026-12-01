#!/usr/bin/env bash
# Build Ink and run its unit tests. Installing on a tablet is opt-in.
#
#   scripts/build-and-install.sh [debug|perf|release] [install]
#
#   debug    com.neonboox.ink.debug  debuggable test build, separate data
#   perf     com.neonboox.ink.perf   release-grade code (R8), debug-signed, separate data: use for pen-latency checks
#   release  com.neonboox.ink        the real app; needs android/keystore.properties and the release key
#
# Without "install" nothing touches a device. With it, the APK is installed on the attached tablet and
# only that build's own package is launched (never the real app from a debug or perf build).
#
# Toolchain: JDK 21, the Android SDK with platform 34, and Gradle 8 (8.10.2 is known to work).
# The script looks in the usual places, in this order:
#   JDK          JAVA_HOME, then `/usr/libexec/java_home -v 21` (macOS), then Homebrew openjdk@21
#   Android SDK  ANDROID_HOME, then ANDROID_SDK_ROOT, ~/Library/Android/sdk (macOS), ~/Android/Sdk (Linux)
#   Gradle       GRADLE=/path/to/gradle, then `gradle` on PATH
# GRADLE_USER_HOME reaches Gradle only when you set it. To keep your own paths out of git, put them in
# scripts/toolchain.local.sh (gitignored; start from scripts/toolchain.local.sh.example). It is read first.
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
BUILD_TYPE="${1:-debug}"
DO_INSTALL="${2:-}"

case "$BUILD_TYPE" in
  debug)   TASK=assembleDebug;   PKG=com.neonboox.ink.debug; APK="$ROOT_DIR/android/app/build/outputs/apk/debug/app-debug.apk" ;;
  perf)    TASK=assemblePerf;    PKG=com.neonboox.ink.perf;  APK="$ROOT_DIR/android/app/build/outputs/apk/perf/app-perf.apk" ;;
  release) TASK=assembleRelease; PKG=com.neonboox.ink;       APK="$ROOT_DIR/android/app/build/outputs/apk/release/app-release.apk" ;;
  *) echo "Usage: $0 [debug|perf|release] [install]" >&2; exit 2 ;;
esac

die() { echo "ERROR: $*" >&2; exit 1; }

# Personal toolchain paths (optional, gitignored). It may set JAVA_HOME, ANDROID_HOME, GRADLE,
# GRADLE_USER_HOME or PATH, and add Gradle arguments with INK_GRADLE_ARGS+=(...).
INK_GRADLE_ARGS=()
LOCAL_TOOLCHAIN="$ROOT_DIR/scripts/toolchain.local.sh"
if [ -f "$LOCAL_TOOLCHAIN" ]; then
  # shellcheck source=/dev/null
  . "$LOCAL_TOOLCHAIN"
fi

# JDK 21. macOS ships a /usr/bin/java stub even without a JDK, so `java` on PATH proves nothing.
find_jdk21() {
  local candidate prefix
  if [ -x /usr/libexec/java_home ] && candidate="$(/usr/libexec/java_home -v 21 2>/dev/null)" \
      && [ -x "$candidate/bin/java" ]; then
    echo "$candidate"; return 0
  fi
  for prefix in "$(command -v brew >/dev/null 2>&1 && brew --prefix 2>/dev/null || true)" \
      /opt/homebrew /usr/local /home/linuxbrew/.linuxbrew; do
    [ -n "$prefix" ] || continue
    for candidate in "$prefix/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home" "$prefix/opt/openjdk@21"; do
      if [ -x "$candidate/bin/java" ]; then echo "$candidate"; return 0; fi
    done
  done
  return 1
}
if [ -z "${JAVA_HOME:-}" ]; then
  JAVA_HOME="$(find_jdk21)" || die "JDK 21 not found. Install one (for example: brew install openjdk@21) or set JAVA_HOME, in your shell or in scripts/toolchain.local.sh."
fi
[ -x "$JAVA_HOME/bin/java" ] || die "JAVA_HOME ($JAVA_HOME) has no bin/java. Point it at a JDK 21."
export JAVA_HOME
export PATH="$JAVA_HOME/bin:$PATH"

# Android SDK.
if [ -z "${ANDROID_HOME:-}" ]; then
  for candidate in "${ANDROID_SDK_ROOT:-}" "$HOME/Library/Android/sdk" "$HOME/Android/Sdk"; do
    if [ -n "$candidate" ] && [ -d "$candidate" ]; then ANDROID_HOME="$candidate"; break; fi
  done
fi
[ -n "${ANDROID_HOME:-}" ] || die "Android SDK not found. Install it (Android Studio does this) or set ANDROID_HOME, in your shell or in scripts/toolchain.local.sh."
[ -d "$ANDROID_HOME" ] || die "Android SDK not found at $ANDROID_HOME. Fix ANDROID_HOME."
export ANDROID_HOME
# adb for "install": one already on PATH wins; otherwise the SDK's own.
if [ -d "$ANDROID_HOME/platform-tools" ]; then export PATH="$PATH:$ANDROID_HOME/platform-tools"; fi

# The debug signing key must stay the same or the tablet refuses updates to the debug and perf builds.
export ANDROID_USER_HOME="${ANDROID_USER_HOME:-$HOME/.android}"

# Gradle.
GRADLE_BIN="${GRADLE:-$(command -v gradle 2>/dev/null || true)}"
[ -n "$GRADLE_BIN" ] || die "Gradle not found. Install Gradle 8 (gradle.org/releases) and put it on PATH, or set GRADLE=/path/to/gradle."
[ -x "$GRADLE_BIN" ] || die "GRADLE ($GRADLE_BIN) is not an executable file."
if [ -n "${GRADLE_USER_HOME:-}" ]; then export GRADLE_USER_HOME; fi

echo "JDK:         $JAVA_HOME"
echo "Android SDK: $ANDROID_HOME"
echo "Gradle:      $GRADLE_BIN"

cd "$ROOT_DIR/android"
# The odd expansion keeps an empty INK_GRADLE_ARGS safe under `set -u` in the bash 3.2 that macOS ships.
"$GRADLE_BIN" --no-daemon ${INK_GRADLE_ARGS[@]+"${INK_GRADLE_ARGS[@]}"} "$TASK" testDebugUnitTest

[ -f "$APK" ] || APK="${APK%.apk}-unsigned.apk"
echo "Built APK: $APK"
if command -v shasum >/dev/null 2>&1; then shasum -a 256 "$APK"; else sha256sum "$APK"; fi

if [ "$DO_INSTALL" != "install" ]; then
  echo "Not installed. To install on the attached tablet: $0 $BUILD_TYPE install"
  exit 0
fi

command -v adb >/dev/null 2>&1 || die "adb not found. Install the Android SDK platform-tools or add them to PATH."
if ! adb devices | grep -qw "device"; then
  echo "No ADB device detected. Connect the BOOX with USB debugging enabled." >&2
  exit 1
fi
adb install -r "$APK"
if [ "$BUILD_TYPE" = "perf" ]; then
  # Compile ahead of time so the first strokes after an install already run optimised code.
  adb shell am force-stop "$PKG"
  adb shell cmd package compile -m speed -f "$PKG" || echo "Ahead-of-time compile failed; continuing."
fi
adb shell am start -n "$PKG/com.neonboox.ink.MainActivity"
