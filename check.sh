#!/usr/bin/env bash
# FILE: check.sh — compile and run the device-free JVM checks (no JUnit, no phone)
# Needs: JDK 17+ and an Android SDK with platforms;android-34.
set -euo pipefail

APP="$(cd "$(dirname "$0")" && pwd)"

SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
if [ -z "${SDK}" ] || [ ! -d "$SDK/platforms" ]; then
  for d in "$APP/sdk" "$APP/../sdk"; do
    if [ -d "$d/platforms" ]; then SDK="$d"; break; fi
  done
fi

PLAT="$SDK/platforms/android-34/android.jar"
if [ ! -f "$PLAT" ]; then
  echo "Android SDK not found (need platforms;android-34)." >&2
  echo "  sdkmanager \"platforms;android-34\"" >&2
  echo "  export ANDROID_SDK_ROOT=/path/to/android-sdk" >&2
  exit 1
fi

OUT="$APP/build/check"
rm -rf "$OUT"
mkdir -p "$OUT"

javac --release 17 -Xlint:-options -classpath "$PLAT" -d "$OUT" \
  "$APP/src/com/adil/pod/Subsonic.java" "$APP/check/SubsonicCheck.java"

java -cp "$OUT:$PLAT" com.adil.pod.SubsonicCheck
