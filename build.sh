#!/usr/bin/env bash
# FILE: build.sh — build the Pod APK with raw Android SDK tools (no gradle)
# Needs: JDK 17+, Android SDK with platforms;android-34 + build-tools;35.0.0.
# SDK lookup: $ANDROID_SDK_ROOT, $ANDROID_HOME, ./sdk, ../sdk
set -euo pipefail

APP="$(cd "$(dirname "$0")" && pwd)"
OUT="$APP/build"

SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
if [ -z "${SDK}" ] || [ ! -d "$SDK/build-tools" ]; then
  for d in "$APP/sdk" "$APP/../sdk"; do
    if [ -d "$d/build-tools" ]; then SDK="$d"; break; fi
  done
fi

BT="$SDK/build-tools/35.0.0"
PLAT="$SDK/platforms/android-34/android.jar"
if [ ! -x "$BT/d8" ] || [ ! -f "$PLAT" ]; then
  echo "Android SDK not found (need build-tools;35.0.0 and platforms;android-34)." >&2
  echo "  sdkmanager \"platforms;android-34\" \"build-tools;35.0.0\"" >&2
  echo "  export ANDROID_SDK_ROOT=/path/to/android-sdk" >&2
  exit 1
fi

rm -rf "$OUT"
mkdir -p "$OUT/classes" "$OUT/dex" "$OUT/gen"

"$BT/aapt2" link -I "$PLAT" --manifest "$APP/AndroidManifest.xml" \
  --java "$OUT/gen" -o "$OUT/base.apk"

javac --release 17 -Xlint:-options -classpath "$PLAT" -d "$OUT/classes" \
  $(find "$APP/src" "$OUT/gen" -name '*.java')

"$BT/d8" --min-api 21 --lib "$PLAT" --output "$OUT/dex" \
  $(find "$OUT/classes" -name '*.class')

cp "$OUT/base.apk" "$OUT/app-unsigned.apk"
(cd "$OUT/dex" && zip -q -j ../app-unsigned.apk classes.dex)

"$BT/zipalign" -f 4 "$OUT/app-unsigned.apk" "$OUT/app-aligned.apk"

if [ ! -f "$HOME/.android/debug.keystore" ]; then
  keytool -genkeypair -keystore "$HOME/.android/debug.keystore" -alias androiddebugkey \
    -storepass android -keypass android -dname "CN=Android Debug,O=Android,C=US" \
    -keyalg RSA -keysize 2048 -validity 10000
fi

"$BT/apksigner" sign --ks "$HOME/.android/debug.keystore" \
  --ks-pass pass:android --key-pass pass:android \
  --out "$OUT/pod.apk" "$OUT/app-aligned.apk"

ls -la "$OUT/pod.apk"
