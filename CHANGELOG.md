# Changelog

All notable changes to Pod are listed here. Versions follow the tags in git
(`v1.1`, `v1.1.1`, ...) and the `versionName` in `AndroidManifest.xml`;
`release.sh` increments `versionCode` for every release.

## v1.1.15 — 2026-12-30

### Added
- GitHub Actions CI: build the APK, run the JVM checks, upload the APK artifact, and attach it to a GitHub Release on `v*` tags.
- `check.sh` + `check/SubsonicCheck.java`: device-free JVM checks for MD5 vectors, URL shapes and bookmark formatting.
- `ipodify.sh`: one-command phone provisioning (verifier settings, immersive confirmations, home activity, DND, animation scales, optional A32 debloat) with `--dry-run`.
- `CONTRIBUTING.md` and GitHub issue templates.
- Settings → Wheel style: switch the wheel between the glossy gradient look and the original flat Classic look.

### Documentation
- `CHANGELOG.md` seeded with the v1.0–v1.1.14 history.

### Changed

- Moved the Shuffle and Repeat pills on Now Playing to the bottom, under the progress bar, leaving the top for the Up Next count pill.

## v1.1.14 — 2026-12-30

### Added
- Mobile bitrate cap in Settings (Off / 128 kbps / 256 kbps); adds `maxBitRate` to stream and download URLs when off Wi-Fi/Ethernet.
- Bookmarks screen on the root menu: resume a saved server bookmark, bookmark the current track manually, and auto-bookmark on pause for tracks over 10 minutes.
- Long tracks (10 min+) stream directly instead of downloading into the offline cache, so resuming is instant.

### Fixed
- Request `ACCESS_NETWORK_STATE`, required for detecting Wi-Fi vs mobile data.

## v1.1.13 — 2026-12-30

### Added
- More library views under Music: Recently Added, Recently Played, Most Played, Starred, Genres and Random Albums.
- Podcasts (channels → episodes) and Internet Radio (external stream URLs) on the root menu; unsupported servers report a clear message.

## v1.1.11 — 2026-12-30

### Added
- Star and 1–5 rating on Now Playing, synced to the server; starred songs show ★ in lists.

## v1.1.10 — 2026-12-30

### Added
- On-The-Go playlist: hold the centre button on a song or album to append it to the server playlist.

## v1.1.9 — 2026-12-30

### Added
- Visual polish: glossy gradient click wheel with highlight arcs, album-art reflection, and a Silver / Graphite body colour setting.

## v1.1.8 — 2026-12-30

### Added
- Cover Flow album carousel screen.

## v1.1.7 — 2026-12-30

### Added
- Now Playing hold-to-seek (hold centre and turn the wheel) and the Up Next queue screen.

## v1.1.6 — 2026-12-30

### Added
- Wheel acceleration for fast spins and an A–Z letter bubble in alphabetical lists.

## v1.1.5 — 2026-12-30

### Added
- Remember queue, current track, playback position, shuffle/repeat and the open screen across restarts.

## v1.1.4 — 2026-12-30

### Added
- Shuffle and repeat playback modes on Now Playing.

## v1.1.3 — 2026-12-30

### Added
- Offline track cache with an LRU budget and a Downloaded list on the root menu.

## v1.1.2 — 2026-12-30

### Added
- In-app Settings screen: haptics, click sound, scroll speed, sleep timer, cache limit, server re-setup, reload library.

## v1.1.1 — 2026-12-30

### Fixed
- Keep playback state across HOME presses and activity recreation.

## v1.1 — 2026-12-30

### Added
- Tap/drag seek bar and now-playing banner under list screens.
- `release.sh` for version bumping, tagging and publishing releases.
- Editor and pi-lens Android classpath configuration.

## v1.0 — 2026-12-30

### Added
- Initial Pod app: iPod Classic UI, click wheel, Subsonic/Navidrome streaming, first-run setup form, onboarding guide and debug-signed APK release.
