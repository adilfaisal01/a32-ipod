# AGENTS.md

## Read these before changing anything

- `README.md` — what the app is, build/install steps, controls, and the "Gotchas learned the hard way" list.
- `ONBOARDING.md` — the user-facing first-run flow (setup form → home screen → wheel).
- `CONTRIBUTING.md` — code rules, checks, commit style, doc/CHANGELOG expectations.

There is no gradle project; `build.sh`, `AndroidManifest.xml`, `check.sh` and `.github/workflows/build.yml` are the whole build/test/CI definition.

## Verify before claiming

No device test suite — compilation and the JVM checks are the gate:

```bash
./check.sh          # device-free Subsonic checks (JDK 17 + platform android-34)
./build.sh          # → build/pod.apk; needs JDK 17+ and an Android SDK
```

`build.sh` finds the SDK via `$ANDROID_SDK_ROOT`, `$ANDROID_HOME`, `./sdk`, then `../sdk`, and requires `platforms/android-34/android.jar` and `build-tools/35.0.0`. On a phone: `adb install -r build/pod.apk`.

Lint/typecheck: `javac -Xlint:all` against `android.jar` is clean — `javac --release 17 -Xlint:all -Xlint:-options -classpath "$SDK/platforms/android-34/android.jar" -d <tmp> $(find src <gen-from-aapt2> -name '*.java')`. Editor diagnostics: `.zed/settings.json` gives Zed's jdtls `java.project.sourcePaths: ["src"]` and `referencedLibraries: ["sdk/platforms/android-34/android.jar"]`; the path resolves through the gitignored `./sdk` symlink (`ln -sfn <Android SDK> sdk`). `.pi-lens.json` disables pi-lens's classpath-less `javac` runner, which otherwise emits bogus "package android does not exist" errors on this no-gradle project. Restart the language server after changing `.zed/settings.json`.

## Rules

- Plain Java only: no gradle, no AndroidX, no third-party libraries (the only JSON dependency is `org.json` from `android.jar`). APK stays ~29 KB.
- One activity, one custom `View`: all UI is drawn in `PodView`; no XML layouts or resources.
- Keep `minSdkVersion 21`: guard newer APIs with `Build.VERSION.SDK_INT` (see `>= 26` for notification channels, `>= 33` for the permission request in `MainActivity`).
- Source files open with a `// FILE: <repo-relative path>` comment; match it.
- Commit subjects use a lowercase conventional prefix: `feat: …`, `docs: …`, `build: …`, `chore: …`.
- `pod.conf` is gitignored (credentials); `pod.conf.example` is the template. `build/` is generated — never edit or commit it.

## Traps

- `build.sh` hardcodes `build-tools/35.0.0`; do not lower it — `build-tools/34.0.0/d8` crashes on any class with an inner class, and the app has several. It runs `rm -rf build` and signs with `$HOME/.android/debug.keystore` (created via `keytool` on first run).
- `org.json` throws checked `JSONException`: `Subsonic.call`, every list method, and the `Load` interface in `PodView` declare `throws Exception`. Don't narrow those.
- `MediaPlayer.setWakeMode` needs `WAKE_LOCK` in the manifest or `start()` throws `SecurityException`.
- `android:launchMode="singleInstance"` is load-bearing: without it HOME spawns a new instance and wipes the play queue.
- The wheel only responds to rotation along the ring: `onTouchEvent` accumulates angle at 0.20 rad per step, so a straight radial swipe does nothing. Wheel geometry comes from fields set in `onSizeChanged`; drawing and touch must both use them.
- `PodView` draws a song banner (`stripTop = scrB - stripH`, `drawNowPlayingStrip`) at the bottom of list screens only; it is hidden on Now Playing (where it would collide with the seek bar, and the song is already on screen). `drawList` rows stop at `stripTop`. The banner is tappable (`inStrip`, `openNowPlaying`): the tap is decided at ACTION_DOWN with generous margins, so release drift doesn't cancel it, and it is gated to non-nowplaying screens. On Now Playing the progress bar (fields `barL`, `barR`, `barY`) supports tap/drag seek (`scrubAt`/`seekToMs`), and `MediaSession` advertises `ACTION_SEEK_TO` (One UI's media widget shows no scrubber for it). Wheel rotation on Now Playing still adjusts volume.
- `PodView.java`'s header comment is stale (path `ipodapp/src/...`, "~430 lines" vs ~822 actual). Trust the code.
- On-device testing via `adb shell input`: the app window starts 80 px below the display top on the A32 (status bar area stays black), so `input tap/swipe` coordinates are display coordinates, not view coordinates — subtract 80 from view y (e.g. the bottom banner at view y≈729–813 is display y≈809–893; the seek bar at view y≈734 is display y≈814). Real finger touches are unaffected.
- `debloat/a32_debloat.sh` is Galaxy A32 (SM-A325F) specific and drives a live device via `A32_SERIAL`. After removing GMS, `adb install` hangs unless the package verifier is disabled (see README "Phone prep").
