# Setting up Pod — step by step

About 3 minutes. You need:

- an Android **5.0+** phone (tested on a Galaxy A32 4G / Android 13),
- a **Subsonic-compatible** music server on the same Wi-Fi — Navidrome, Subsonic, Gonic, Ampache… — plus its URL, a username and a password.

---

## 1. Get the app

On the phone, open **[Releases](../../releases/latest)** and tap **`pod.apk`** under *Assets*.

Tap the downloaded file. Android will say it isn't allowed to install unknown apps from this source → tap **Settings** → turn on **Allow from this source** → go back → **Install** → **Open**.

> Prefer a cable? `adb install -r pod.apk`

## 2. Tap "Allow" for notifications

Android 13+ asks for notification permission. The lock-screen music widget rides on notifications — tap **Allow**.

![Android asks: Allow Pod to send you notifications?](screenshots/onboarding/1-permission.jpg)

On Android 12 and older there is no dialog; the permission is granted automatically.

## 3. Type in your server

The first-run form: **Server URL**, **Username**, **Password** → **Save & start**.

![Pod setup form: Server URL, Username, Password, Save & start](screenshots/onboarding/2-setup.jpg)

- Example URL: `http://192.168.1.10:4533` — Navidrome's default port is **4533**.
- Leave the `http://` off if you like — it gets added.
- Not sure of your server's address? On the server box run `hostname -I` (or check your router), and use whatever port your server listens on.
- The config stays on the phone, and the password is never sent as-is (Subsonic salted-MD5 auth).

## 4. Make it the home screen (optional)

Press **HOME** → pick **Pod** → **Always**.

If Android doesn't ask, open **Settings → Apps → Choose default apps → Home app** and pick **Pod**:

![Default home app screen: Olauncher, One UI Home, Pod (selected)](screenshots/onboarding/3-home.jpg)

> Or from a computer: `adb shell cmd package set-home-activity com.adil.pod/.MainActivity`

## 5. That's it — you're on the iPod

The root menu: **Music** (Artists / Albums / Songs / Recently Added / Recently Played / Most Played / Starred / Genres / Random Albums), **Cover Flow**, **Playlists**, **Shuffle Songs**, **Now Playing**, **Downloaded**, **Bookmarks**, **Podcasts**, **Radio**, **Settings**. Bookmarks shows the server's saved positions (tap one to resume); pausing a long audio track (over 10 minutes) saves its position automatically. Cover Flow flips through album art with the wheel; tapping the centre opens that album's songs. Songs are cached as they play and appear under **Downloaded** for offline listening. The in-app **Settings** screen has haptics, click sound, scroll speed, body colour (Silver / Graphite), wheel style (Glossy / Classic), a mobile bitrate cap (Off / 128 / 256 kbps on mobile data), a sleep timer, the cache limit, server re-setup and reload library.

![iPod root menu: Music highlighted, click wheel with MENU / prev / next / play](screenshots/onboarding/4-root.jpg)

Pick **Music → Artists** and your library loads:

![Artists list with album counts](screenshots/onboarding/5-artists.jpg)

### How to use the wheel

| Do this | It does |
|---|---|
| **Rotate** your finger along the ring around the wheel | scroll a list (or volume on Now Playing) |
| Tap the **centre** button | select (or play / pause on Now Playing) |
| Tap the **top** of the ring (**MENU**) | back |
| Tap **right** / **left** of the ring | next / previous track |
| Tap the **bottom** of the ring | play / pause |
| **Volume rocker** (side buttons) | scroll lists; real volume on Now Playing |
| **Back** gesture / button | same as MENU |
| Tap the **playing-song banner** under a list | open Now Playing |
| Tap / drag the **progress bar** on Now Playing | seek within the track |
| Hold **centre** on Now Playing, then turn the wheel (slide the finger out or use a second finger) | seek ±5 s per detent |
| Tap the **N of M ›** pill on Now Playing | open **Up Next**; tap a row to jump there |
| Tap **Shuffle** / **Repeat** pills at the bottom of Now Playing | toggle shuffle; cycle repeat Off → All → One |
| Hold **centre** on a song row / album row | add the song / whole album to **On-The-Go** (shows under Playlists) |
| Tap the **star** / five rating stars under the album on Now Playing | favourite / un-favourite; set 1–5 rating (same star clears) |

The wheel has to be **rotated** — drag your finger in a circular arc along the ring, not straight across it. It ticks (haptics) once per row, like the real thing. Spin it fast to skip several rows at once; alphabetical lists show the current letter in a bubble.

## 6. Music keeps playing

Now Playing fills the screen with album art and a progress bar (tap or drag the bar to seek). On list screens a strip under the list shows the current song, artist and a mini progress line — tap it to jump back to Now Playing. Reopening Pod after a restart or reboot restores your queue, track, position and open screen, paused where you left off.

![Now Playing: album art, title, progress](screenshots/onboarding/6-nowplaying.jpg)

And on the lock screen you get the media widget with working play / next / prev buttons — screen off, headphones in:

![Lock screen with the Pod media widget](screenshots/onboarding/7-lockscreen.jpg)

---

## Troubleshooting

| Symptom | Fix |
|---|---|
| "Couldn't reach the server" when you hit Save & start | Phone and server on the same Wi-Fi? Open `http://<server>:<port>` in the phone's browser — you should see Navidrome's page. Check the URL has the right port. |
| No lock-screen widget / no media controls | Allow notifications: **Settings → Apps → Pod → Notifications**. |
| Played the wrong thing / want a different server | In the app: **Settings → Server…** — or **Settings → Apps → Pod → Storage → Clear data**, reopen Pod, and the setup form comes back. |
| It keeps booting to the old launcher | **Settings → Apps → Choose default apps → Home app → Pod**. |
| It won't install | Allow "install unknown apps" for the browser / file manager you downloaded with. |
| Tapping a list doesn't scroll | You have to **rotate** along the wheel ring — a straight swipe does nothing. |

## Phone prep (optional, for a music-only device)

The repo's [`debloat/a32_debloat.sh`](debloat/a32_debloat.sh) removes Google services and Samsung bloat so the phone becomes a pure music player. It's written for a Galaxy A32 4G; on other phones treat it as a reference, not a script to run blind. See the main [README](README.md#phone-prep-optional) for the adb settings that go with it.
