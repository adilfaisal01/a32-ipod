# a32-ipod

Turn a spare **Galaxy A32 4G** into a music-only iPod Classic: strip the phone down to bare essentials, then make a custom **click-wheel app** the home screen and stream from your own Navidrome / Subsonic library.

| Menu | Now Playing | Cover Flow | Lock screen |
|---|---|---|---|
| ![menu](screenshots/menu.jpg) | ![now playing](screenshots/now-playing.jpg) | ![cover flow](screenshots/cover-flow.jpg) | ![lock screen](screenshots/lock-screen.jpg) |

**New here? → [ONBOARDING.md](ONBOARDING.md) — step-by-step setup with pictures.**

## Features

- **iPod Classic UI** — a custom-drawn screen and click wheel in one `View`: no XML layouts, no AndroidX, one activity, plain Java (~29 KB APK).
- **The wheel is the whole interface** — rotate to scroll, centre to select, top = MENU, left/right = previous/next track, bottom = play/pause. A haptic tick per detent.
- **Wheel acceleration + A–Z bubble** — spin fast to skip several rows per detent; alphabetical lists (Artists, Albums, Songs) show the current letter in a bubble while fast-spinning.
- **Volume rocker = a physical scroll wheel** in list screens, and real volume again on Now Playing.
- **Now-playing banner** under the list — current song, artist and a mini progress line; tap it to jump to Now Playing.
- **Seek** — tap or drag the progress bar on Now Playing to jump anywhere in the track; or hold the centre button and turn the wheel to seek ±5 s per detent.
- **Up Next** — tap the **N of M ›** pill at the top of Now Playing to see the upcoming queue; tap a row to jump to it.
- **Playback modes** — tap **Shuffle** and **Repeat** pills at the bottom of Now Playing (under the progress bar): shuffle reorders the queue (and restores album order when switched off); repeat cycles Off → All → One. A finished track restarts on play.
- **Cover Flow** — pure-Canvas 3D carousel of every album: rotate the wheel to flip through covers, centre opens that album's songs.
- **On-The-Go playlist** — hold the centre button on a song row to append it to **On-The-Go**; hold centre on an album row (Albums, an artist's albums, Cover Flow) to append the whole album. The playlist lives on Navidrome as a normal playlist and appears under **Playlists**.
- **Star & rate** — on Now Playing tap the star to favourite/unfavourite and the five rating stars to set 1–5 (tap the same star again to clear). Starred songs show ★ in lists; both sync to the server.
- **More library views** — under Music: Recently Added, Recently Played, Most Played, Starred, Genres (→ albums in that genre) and Random Albums.
- **Podcasts & Internet radio** — root menu **Podcasts** (channels → episodes, streamed like songs) and **Radio** (stations stream directly from their URL). Podcasts need a server that implements `getPodcasts`; Navidrome 0.65 reports 501 and the app says so instead of failing silently.
- **Mobile bitrate cap** — **Settings → Mobile bitrate** (Off / 128 kbps / 256 kbps): when off Wi-Fi/Ethernet, streams and downloads pass `maxBitRate=<kbps>` so the server caps the quality; on Wi-Fi the original is played.
- **Bookmarks & resume** — root **Bookmarks** lists the server's bookmarks with their saved position; select one to resume from there. The top row **Bookmark current track** saves the current position manually, and pausing any track longer than 10 minutes auto-saves a bookmark. Long tracks (10 min+) stream directly instead of being downloaded into the cache so resuming is instant.
- **Navidrome / Subsonic** — Artists, Albums, Songs, Playlists, Shuffle Songs, album art, streaming.
- **Offline cache** — each played track is downloaded to `Android/data/com.adil.pod/files/cache` and played from there; a **Downloaded** list on the root menu plays them offline. LRU budget set in Settings (default 2 GB).
- **Now Playing on the lock screen** via MediaSession + a MediaStyle notification (One UI media widget, headset/media keys work).
- **Screen-off playback** (wake lock), and HOME press keeps your place (`singleInstance`).
- **Remembers where you were** — queue, current track, playback position, shuffle/repeat and the open screen survive app restart / reboot (restored paused; press play to resume).
- **In-app Settings** — haptics, iPod click sound, scroll speed, body colour (Silver / Graphite), wheel style (Glossy / Classic), mobile bitrate cap, sleep timer, offline cache limit, change server, reload library; an *Android settings* row (and hardware BACK from the root) reaches the system Settings.
- **Visual polish** — glossy gradient click wheel with highlight arcs, album-art reflection under Now Playing cover art, and a Silver or Graphite body.
- **Music-only device** — HOME + LAUNCHER intent filters.

## Controls

| Gesture | Action |
|---|---|
| Drag along the ring around the wheel (**circular**, not straight) | scroll list / volume on Now Playing |
| Spin the wheel fast | skip several rows per detent (letter bubble in A–Z lists) |
| Tap centre button | select / play-pause on Now Playing |
| Tap top of ring | MENU (back) |
| Tap right / left of ring | next / previous track |
| Tap bottom of ring | play / pause |
| Volume rocker | scroll lists; volume on Now Playing |
| Hardware BACK | same as MENU |
| Tap the playing-song banner under a list | open Now Playing |
| Tap / drag the progress bar on Now Playing | seek within the track |
| Hold centre on Now Playing, then turn the wheel (one finger slides out / two fingers) | seek ±5 s per detent |
| Tap the **N of M ›** pill on Now Playing | open the **Up Next** queue; tap a row to jump |
| Cover Flow: rotate the wheel / tap centre | flip through album art / open that album's songs |
| Hold centre on a song row / album row | add the song / whole album to **On-The-Go** |
| Tap the star / rating stars under the album name on Now Playing | favourite / un-favourite; set 1–5 rating (same star clears) |
| Tap **Shuffle** / **Repeat** pills at the bottom of Now Playing | toggle shuffle / cycle repeat Off → All → One |

Rotation step is 0.20 rad by default (≈ 11.5°, about 70 px of arc; Slow 0.32 / Fast 0.12 in Settings) — a straight radial swipe does nothing; it has to be rotation, like the real wheel. Geometry is computed from the view's size and density, so it scales to the screen (designed around the A32's 1080×2400 @ 420 dpi).

## Compatibility

Any **Android 5.0+** phone (minSdk 21). There is no Samsung or A32-specific code in the app: the layout is computed from the view's size and density, so the wheel scales to any screen.

What varies by device:

- **Android 13+** prompts for the notification permission on first launch (the lock-screen media widget needs it); older versions don't need it.
- **Becoming the home screen**: `adb shell cmd package set-home-activity com.adil.pod/.MainActivity`, or pick Pod + "Always" in the HOME chooser (some OEM skins gate third-party launchers in Settings → Default apps).
- **Only the debloat script is A32-specific** — its package list is for SM-A325F / One UI 5.1; everything else is stock-API Android.
- Tested on a Galaxy A32 4G (Android 13 / One UI 5.1). Below 8.0 the notification-channel path is skipped (pre-O builder) — untested there.

## Build

Needs JDK 17+ and an Android SDK with `platforms;android-34` and `build-tools;35.0.0`:

```bash
sdkmanager "platforms;android-34" "build-tools;35.0.0"
export ANDROID_SDK_ROOT=/path/to/android-sdk      # or put the SDK at ./sdk
./build.sh                                        # → build/pod.apk
```

`build.sh` runs `aapt2 link` → `javac --release 17` → `d8 --min-api 21` → `zipalign` → `apksigner` with the debug keystore (`~/.android/debug.keystore`, created on first run if missing).

Device-free checks: `./check.sh` compiles `Subsonic.java` with `check/SubsonicCheck.java` and runs plain `java` (no JUnit, no phone). GitHub Actions runs checks and the build on every push/PR (`.github/workflows/build.yml`).

## Release

```bash
./release.sh v1.2                                          # auto-generated notes
./release.sh v1.2 -m "Now-playing banner, seek, and fixes"  # custom notes
```

`release.sh` requires a clean `main` checkout, an available Android SDK and an authenticated `gh` CLI. It increments `versionCode` and sets `versionName` in `AndroidManifest.xml`, commits the bump (`chore: release vX.Y`), runs `./build.sh`, creates tag `vX.Y`, pushes `main` + the tag, and publishes a GitHub release with `pod.apk` attached. On tag `v*`, GitHub Actions also builds and attaches the APK to the release (or creates the release if missing). See [CHANGELOG.md](CHANGELOG.md) for the release history.

## Install

**Easiest — no build needed:** download `pod.apk` from [Releases](../../releases) (debug-signed), install it on the phone, open it, and fill in the first-run form (server URL, username, password) → **Save & start**.

Make it the home screen: press HOME, pick **Pod** → *Always* — or `adb shell cmd package set-home-activity com.adil.pod/.MainActivity`.

**From source** (see [Build](#build)):

```bash
adb install -r build/pod.apk
adb shell pm grant com.adil.pod android.permission.POST_NOTIFICATIONS   # Android 13+: the app also prompts
adb shell cmd package set-home-activity com.adil.pod/.MainActivity      # make Pod the home screen
```

Pre-seeding the connection instead of typing it: `adb push pod.conf /sdcard/Android/data/com.adil.pod/files/pod.conf` (see `pod.conf.example`) — it is read on first launch if nothing is saved yet.

The package name is `com.adil.pod` — if you want your own, rename the `src/com/adil/pod` directory (e.g. `git mv`) and update `package=`/`android:name` in `AndroidManifest.xml` and the Java `package` lines.

## Config

On first run (or after clearing app data) you fill in the phone's form: server URL (`http://192.168.1.10:4533`), username, password. It is stored in SharedPreferences and also written to `pod.conf` in the app's external files dir (`/sdcard/Android/data/com.adil.pod/files/pod.conf`) — plain `key=value`:

```
server=http://192.168.1.10:4533
user=<subsonic user>
pass=<subsonic password>
```

To change servers later: **Settings → Server…** in the app (or Android Settings → Apps → Pod → Storage → **Clear data**, then relaunch — the form is back).

Auth is Subsonic salted-MD5 (`t = md5(pass + salt)`) — the password itself is never sent.

## Phone prep (optional)

One command turns a fresh phone into a music-only Pod (`--dry-run` prints every adb command first):

```bash
./ipodify.sh --dry-run          # preview the settings it will apply
./ipodify.sh                    # verifier off, immersive confirmed, Pod home, DND, animations off
./ipodify.sh --debloat          # also run debloat/a32_debloat.sh (Galaxy A32 SM-A325F ONLY!)
```

`--debloat` calls `debloat/a32_debloat.sh`, which removes Google services and Samsung bloat with `pm uninstall --user 0` (reversible: `restore <pkg>` or `restore-all`; `list` shows progress). Its package list is **Galaxy A32 (SM-A325F / One UI 5.1) specific** — use it only on that model. Usage: `A32_SERIAL=<serial> debloat/a32_debloat.sh apply|list|restore-all`.

After GMS is gone, disable the package verifier or `adb install` hangs forever, and pre-confirm immersive mode (these are part of `ipodify.sh`):

```bash
adb shell settings put global verifier_verify_adb_installs 0
adb shell settings put global package_verifier_enable 0
adb shell settings put secure immersive_mode_confirmations confirmed
```

## Layout

```
src/com/adil/pod/MainActivity.java   immersive fullscreen, first-run setup form, config, hardware keys
src/com/adil/pod/PodView.java        drawn screen + click wheel + navigation + MediaPlayer + MediaSession
src/com/adil/pod/Subsonic.java       Subsonic REST client (md5 token auth, org.json)
AndroidManifest.xml
build.sh                             raw SDK build (no gradle)
check.sh                             device-free JVM checks (check/SubsonicCheck.java)
release.sh                           bump version, build, tag, push, publish GitHub release
ipodify.sh                           one-command phone provisioning (--dry-run)
debloat/a32_debloat.sh               reversible de-Google / de-Samsung package list
.github/workflows/build.yml          CI: checks, APK build, artifact, release attach on v*
CHANGELOG.md                         release history
CONTRIBUTING.md                      code rules, checks, commit and doc conventions
pod.conf.example
screenshots/
```

## Gotchas learned the hard way

- `build-tools/34.0.0/d8` crashes on any class with an inner class — use **35.0.0+**.
- Android's `org.json` throws a checked `JSONException` — helpers that touch it need `throws Exception`.
- `MediaPlayer.setWakeMode` needs the **WAKE_LOCK** permission or `start()` throws `SecurityException`.
- `launchMode="singleInstance"` — otherwise pressing HOME spawns a new instance and wipes the queue.
- Without a MediaSession **and** a MediaStyle notification, Android 13 shows no lock-screen media widget.

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md) for build/check commands, code rules, commit style and the issue templates in `.github/ISSUE_TEMPLATE/`.

## License

MIT — see [LICENSE](LICENSE).
