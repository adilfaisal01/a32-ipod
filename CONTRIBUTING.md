# Contributing to a32-ipod

Thanks for helping make Pod better. This is a small, dependency-free Android
app: plain Java, one `Activity`, one custom `View`, no gradle and no AndroidX.

## Before you start

Read these first:

- [README.md](README.md) — what the app does, controls, build/install steps.
- [ONBOARDING.md](ONBOARDING.md) — the user-facing first-run flow.
- [AGENTS.md](AGENTS.md) — the project rules and the traps learned the hard way.
- [CHANGELOG.md](CHANGELOG.md) — release history.

## Build and checks

Requirements: JDK 17+ and an Android SDK with `platforms;android-34` and
`build-tools;35.0.0`.

```bash
sdkmanager "platforms;android-34" "build-tools;35.0.0"
export ANDROID_SDK_ROOT=/path/to/android-sdk   # or use ./sdk
./check.sh                                      # device-free JVM checks
./build.sh                                      # -> build/pod.apk
```

`check.sh` compiles `Subsonic.java` with `check/SubsonicCheck.java` and runs
plain `java` (no JUnit, no device). `CI` (`.github/workflows/build.yml`) runs
both on every push and pull request.

If you have a phone attached: `adb install -r build/pod.apk`, then drive the
UI with `adb shell input` and grab screenshots with
`adb exec-out screencap -p > shot.png`.

## Code rules

- Plain Java only. No gradle, no AndroidX, no third-party libraries
  (`org.json` from `android.jar` is the only JSON dependency).
- One activity (`MainActivity`) and one custom `View` (`PodView`); all UI is
  drawn on canvas, no XML layouts or resources.
- Keep `minSdkVersion 21`; guard newer APIs with `Build.VERSION.SDK_INT`.
- Source files start with a `// FILE: <repo-relative path>` comment.
- `org.json` throws checked `JSONException`: keep `throws Exception` on
  helpers that touch it (see `Subsonic`).
- Do not add dependencies the task does not need; keep the APK small.
- Do not commit `build/`, `pod.conf` (credentials), or the `sdk` symlink.

Run the lint command from [AGENTS.md](AGENTS.md) before opening a PR:

```bash
SDK=/path/to/android-sdk
javac --release 17 -Xlint:all -Xlint:-options \
  -classpath "$SDK/platforms/android-34/android.jar" -d /tmp/pod-lint \
  $(find src build/gen -name '*.java')
```

## Documentation

User-visible changes need a doc update in the same change:

- a feature bullet (and controls-table row, if a gesture changed) in
  `README.md`;
- the first-run / controls wording in `ONBOARDING.md` when the flow changes;
- an entry under `## Unreleased` in `CHANGELOG.md`.

## Commits and pull requests

- Use lowercase conventional commit prefixes: `feat: ...`, `fix: ...`,
  `docs: ...`, `build: ...`, `chore: ...`.
- Keep one coherent change set per commit; avoid unrelated refactors.
- Never commit a release bump or tag yourself unless you are cutting a
  release (maintainers use `./release.sh`).
- In PRs, say what you changed, what you tested (build, `check.sh`, device
  checks), and any platform/device limits you hit.

## Releases

Maintainers only, from a clean `main`:

```bash
./release.sh v1.2 -m "Short release notes"
```

`release.sh` bumps `versionCode`/`versionName`, builds, commits
`chore: release vX.Y`, tags, pushes, and publishes the GitHub release with
`pod.apk`. On tag `v*`, GitHub Actions also builds and attaches the APK to the
release (or creates the release if one does not exist yet).

## Issues

Use the templates under `.github/ISSUE_TEMPLATE/` for bug reports and feature
requests. For bugs, include phone model, Android version, app version, server
(Navidrome/Subsonic version) and any crash log:

```bash
adb logcat -d -b crash
```
