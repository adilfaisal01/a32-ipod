// FILE: ipodapp/src/com/adil/pod/PodView.java  (~430 lines)
// The whole iPod Classic experience: a custom-drawn screen + click wheel.
package com.adil.pod;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.SystemClock;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Camera;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.ToneGenerator;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class PodView extends View {

    // ---------------- screens ----------------
    static class Screen {
        final String kind;      // root | music | artists | albums | artist | album | songs | playlists | playlist | nowplaying
        final String title;
        String ctx;             // artist / album / playlist id
        List<Subsonic.Row> rows = new ArrayList<>();
        int sel = 0;
        boolean loading = false;
        boolean autoPlay = false;
        String err = null;

        Screen(String kind, String title) { this.kind = kind; this.title = title; }
    }

    interface Load { void run() throws Exception; }

    private Subsonic api;
    private final List<Screen> stack = new ArrayList<>();

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Handler ui = new Handler(Looper.getMainLooper());

    /** Process-wide playback state: survives activity recreation so the live player is reused. */
    private static final class Engine {
        final MediaPlayer mp = new MediaPlayer();
        final ExecutorService pool = Executors.newFixedThreadPool(3);
        final Handler ui = new Handler(Looper.getMainLooper());

        List<Subsonic.Row> queue = new ArrayList<>();
        List<Subsonic.Row> baseQueue = new ArrayList<>();
        int qidx = -1;
        boolean prepared = false;
        boolean ended = false;
        boolean shuffleOn = false;
        int repeatMode = 0;   // 0 off, 1 all, 2 one
        String curTitle = "", curArtist = "", curAlbum = "", curCover = null;
        Bitmap art;
        private static class ArtCache extends LinkedHashMap<String, Bitmap> {
            private static final long serialVersionUID = 1L;
            ArtCache() { super(8, 0.75f, true); }
            @Override protected boolean removeEldestEntry(Map.Entry<String, Bitmap> e) { return size() > 12; }
        }
        final Map<String, Bitmap> artCache = new ArtCache();
        final java.util.Set<String> artPending = new java.util.HashSet<>();

        Context appCtx;
        Subsonic api;
        PodView view;
        MediaSession session;
        NotificationManager nm;
        long lastSync;
        long sleepEndsAt;
        int sleepMinutes;
        File cacheDir;
        final Map<String, CacheEntry> index = new LinkedHashMap<>();
        int playToken;
        boolean autoStartPaused;
        int autoSeekMs = -1;
        int pendingStartSeekMs = -1;
        boolean pausedRestore;
        int pendingSeekMs = -1;
        long lastPosSave;
        static class CacheEntry {
            String id, title, artist, album, cover, suffix;
            long size, lastUsed;
        }
        static final String CH = "pod";

        void ensureInit(Context ctx) {
            if (appCtx != null) return;
            appCtx = ctx.getApplicationContext();
            File dir = appCtx.getExternalFilesDir("cache");
            if (dir == null) dir = new File(appCtx.getFilesDir(), "cache");
            if (!dir.exists()) dir.mkdirs();
            cacheDir = dir;
            loadDownloadIndex();
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
            mp.setOnPreparedListener(m -> {
                prepared = true;
                ended = false;
                if (pendingSeekMs >= 0) {
                    int p = pendingSeekMs;
                    pendingSeekMs = -1;
                    try { if (p > 0) m.seekTo(p); } catch (Exception ignored) { }
                }
                if (!pausedRestore) {
                    try { m.start(); } catch (Exception e) { prepared = false; }
                }
                pausedRestore = false;
                notifyChanged(); syncSession();
            });
            mp.setOnCompletionListener(m -> onTrackCompleted());
            mp.setOnErrorListener((m, what, extra) -> { prepared = false; notifyChanged(); return true; });
            mp.setOnSeekCompleteListener(m -> { notifyChanged(); syncSession(); });
            try { mp.setWakeMode(appCtx, android.os.PowerManager.PARTIAL_WAKE_LOCK); } catch (Exception ignored) { }
            setupSession();
        }

        void notifyChanged() { PodView v = view; if (v != null) v.invalidate(); }

        private void setupSession() {
            nm = (NotificationManager) appCtx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && Build.VERSION.SDK_INT >= 26) {
                NotificationChannel c = new NotificationChannel(CH, "Playback", NotificationManager.IMPORTANCE_LOW);
                c.setShowBadge(false);
                nm.createNotificationChannel(c);
            }
            session = new MediaSession(appCtx, "Pod");
            session.setCallback(new MediaSession.Callback() {
                @Override public void onPlay() { sessionPlay(); }
                @Override public void onPause() { sessionPause(); }
                @Override public void onSkipToNext() { skip(1); }
                @Override public void onSkipToPrevious() { skip(-1); }
                @Override public void onSeekTo(long pos) { seekToMs((int) pos); }
            });
            session.setActive(true);
        }

        private void sessionPlay() {
            try { if (!mp.isPlaying() && prepared) mp.start(); } catch (Exception ignored) { }
            notifyChanged(); syncSession();
        }

        private void sessionPause() {
            boolean wasPlaying = isPlaying();
            try { if (wasPlaying) mp.pause(); } catch (Exception ignored) { }
            if (wasPlaying) autoBookmarkIfLong();
            savePosition();
            notifyChanged(); syncSession();
        }

        void sleepTick() {
            if (sleepEndsAt > 0 && SystemClock.elapsedRealtime() >= sleepEndsAt) {
                sleepEndsAt = 0;
                sleepMinutes = 0;
                sessionPause();
            }
        }

        boolean isPlaying() {
            try { return mp.isPlaying(); } catch (Exception ignored) { return false; }
        }

        int durationMs() {
            try { return (prepared || mp.isPlaying()) ? Math.max(0, mp.getDuration()) : 0; }
            catch (Exception e) { return 0; }
        }

        int positionMs() {
            try { return qidx >= 0 ? Math.max(0, mp.getCurrentPosition()) : 0; }
            catch (Exception e) { return 0; }
        }

        @SuppressWarnings("deprecation")
        void syncSession() {
            if (session == null) return;
            lastSync = SystemClock.uptimeMillis();
            boolean playing = isPlaying();
            int dur = durationMs();
            int pos = positionMs();
            if (dur < 0) dur = 0; if (pos < 0) pos = 0;
            MediaMetadata.Builder mb = new MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, curTitle == null ? "" : curTitle)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, curArtist == null ? "" : curArtist)
                    .putString(MediaMetadata.METADATA_KEY_ALBUM, curAlbum == null ? "" : curAlbum)
                    .putLong(MediaMetadata.METADATA_KEY_DURATION, dur);
            if (art != null) mb.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art);
            session.setMetadata(mb.build());
            int state = playing ? PlaybackState.STATE_PLAYING
                    : (prepared ? PlaybackState.STATE_PAUSED : PlaybackState.STATE_STOPPED);
            session.setPlaybackState(new PlaybackState.Builder()
                    .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                            | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT
                            | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SEEK_TO)
                    .setState(state, pos, 1f).build());
            if (nm != null && qidx >= 0) {
                try {
                    Notification.Builder b = Build.VERSION.SDK_INT >= 26
                            ? new Notification.Builder(appCtx, CH)
                            : new Notification.Builder(appCtx);   // pre-8.0: no channels
                    Notification n = b
                            .setSmallIcon(android.R.drawable.ic_media_play)
                            .setContentTitle(curTitle)
                            .setContentText(curArtist)
                            .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()))
                            .setVisibility(Notification.VISIBILITY_PUBLIC)
                            .setOngoing(playing)
                            .build();
                    nm.notify(1, n);
                } catch (Exception ignored) { }
            }
        }

        void playFrom(List<Subsonic.Row> rows, int i) {
            baseQueue = new ArrayList<>(rows);
            if (shuffleOn && !rows.isEmpty()) {
                Subsonic.Row first = rows.get(((i % rows.size()) + rows.size()) % rows.size());
                queue = shuffledWithFirst(rows, first);
                saveQueueState();
                playAt(0);
            } else {
                queue = new ArrayList<>(rows);
                saveQueueState();
                playAt(i);
            }
        }

        void playFromSeek(List<Subsonic.Row> rows, int i, int seekMs) {
            pendingStartSeekMs = Math.max(0, seekMs);
            playFrom(rows, i);
        }

        void saveQueueState() {
            if (appCtx == null) return;
            try {
                SharedPreferences sp = appCtx.getSharedPreferences("pod_state", Context.MODE_PRIVATE);
                sp.edit()
                        .putString("queue", rowsToJson(queue).toString())
                        .putString("base", rowsToJson(baseQueue).toString())
                        .putBoolean("shuffle", shuffleOn)
                        .putInt("repeat", repeatMode)
                        .apply();
            } catch (Exception ignored) { }
        }

        private void savePosLocked(int ms) {
            if (appCtx == null || qidx < 0 || qidx >= queue.size()) return;
            try {
                appCtx.getSharedPreferences("pod_pos", Context.MODE_PRIVATE).edit()
                        .putString("id", queue.get(qidx).id)
                        .putInt("idx", qidx)
                        .putInt("ms", Math.max(0, ms))
                        .apply();
                lastPosSave = SystemClock.uptimeMillis();
            } catch (Exception ignored) { }
        }

        void savePosition() {
            if (qidx < 0 || qidx >= queue.size()) return;
            savePosLocked(positionMs());
        }

        boolean restoreQueueState(SharedPreferences stateSp) {
            try {
                if (!stateSp.contains("queue")) return false;
                JSONArray qa = new JSONArray(stateSp.getString("queue", "[]"));
                if (qa.length() == 0) return false;
                List<Subsonic.Row> q = rowsFromJson(qa);
                JSONArray ba = new JSONArray(stateSp.getString("base", "[]"));
                List<Subsonic.Row> b = ba.length() > 0 ? rowsFromJson(ba) : new ArrayList<>(q);
                int idx = 0;
                SharedPreferences posSp = appCtx.getSharedPreferences("pod_pos", Context.MODE_PRIVATE);
                String savedId = posSp.getString("id", "");
                boolean found = false;
                for (int k = 0; k < q.size(); k++) {
                    if (q.get(k).id.equals(savedId)) { idx = k; found = true; break; }
                }
                if (!found) {
                    idx = stateSp.getInt("qidx", 0);
                    if (idx < 0 || idx >= q.size()) idx = 0;
                }
                int pos = found ? posSp.getInt("ms", 0) : 0;
                shuffleOn = stateSp.getBoolean("shuffle", false);
                repeatMode = stateSp.getInt("repeat", 0);
                if (repeatMode < 0 || repeatMode > 2) repeatMode = 0;
                queue = q;
                baseQueue = new ArrayList<>(b);
                qidx = idx;
                autoStartPaused = true;
                autoSeekMs = Math.max(0, pos);
                playAt(idx);
                return true;
            } catch (Exception e) {
                return false;
            }
        }

        private List<Subsonic.Row> shuffledWithFirst(List<Subsonic.Row> rows, Subsonic.Row first) {
            List<Subsonic.Row> rest = new ArrayList<>(rows);
            rest.remove(first);
            Collections.shuffle(rest);
            List<Subsonic.Row> out = new ArrayList<>(rows.size());
            out.add(first);
            out.addAll(rest);
            return out;
        }

        void toggleShuffle() {
            shuffleOn = !shuffleOn;
            if (queue.isEmpty()) return;
            Subsonic.Row cur = (qidx >= 0 && qidx < queue.size()) ? queue.get(qidx) : null;
            List<Subsonic.Row> base = baseQueue.isEmpty() ? queue : baseQueue;
            if (shuffleOn) {
                List<Subsonic.Row> rest = new ArrayList<>(base);
                if (cur != null) rest.remove(cur);
                Collections.shuffle(rest);
                List<Subsonic.Row> out = new ArrayList<>(base.size());
                if (cur != null) {
                    out.add(cur);
                    qidx = 0;
                }
                out.addAll(rest);
                queue = out;
            } else {
                queue = new ArrayList<>(base);
                if (cur != null) {
                    int idx = -1;
                    for (int k = 0; k < queue.size(); k++) {
                        if (queue.get(k).id.equals(cur.id)) { idx = k; break; }
                    }
                    qidx = idx >= 0 ? idx : 0;
                }
            }
            saveQueueState();
            savePosLocked(0);
        }

        void cycleRepeat() {
            repeatMode = (repeatMode + 1) % 3;
            saveQueueState();
        }

        private void onTrackCompleted() {
            if (queue.isEmpty()) { prepared = false; notifyChanged(); return; }
            if (repeatMode == 2 && qidx >= 0 && qidx < queue.size()) { playAt(qidx); return; }
            if (qidx + 1 < queue.size()) { playAt(qidx + 1); return; }
            if (repeatMode == 1) { playAt(0); return; }
            ended = true;
            prepared = false;
            syncSession();
            notifyChanged();
        }

        // ---------------- offline cache (LRU) ----------------

        private static String safeName(String id) {
            if (id == null || id.isEmpty()) return "x";
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < id.length(); i++) {
                char c = id.charAt(i);
                boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                        || (c >= '0' && c <= '9') || c == '-' || c == '_';
                sb.append(ok ? c : '_');
            }
            return sb.toString();
        }

        private static String extFor(String suffix) {
            String s = suffix == null ? "" : suffix.toLowerCase();
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) sb.append(c);
            }
            return sb.length() == 0 ? "mp3" : sb.toString();
        }

        File cacheFile(String id, String suffix) {
            return new File(cacheDir, safeName(id) + "." + extFor(suffix));
        }

        String playingId() {
            if (qidx >= 0 && qidx < queue.size()) return queue.get(qidx).id;
            return null;
        }

        long cacheCapBytes() {
            int gb = appCtx.getSharedPreferences("pod", Context.MODE_PRIVATE).getInt("cacheGb", 2);
            if (gb < 1) gb = 1;
            return gb * 1024L * 1024L * 1024L;
        }

        /** Mobile-data bitrate cap (kbps): 0 when off or when on Wi-Fi/Ethernet. */
        int effectiveMaxBitRate() {
            if (appCtx == null) return 0;
            int cap = appCtx.getSharedPreferences("pod", Context.MODE_PRIVATE).getInt("mobileBitrate", 0);
            if (cap <= 0) return 0;
            boolean onWifi = false;
            try {
                ConnectivityManager cm = (ConnectivityManager) appCtx.getSystemService(Context.CONNECTIVITY_SERVICE);
                if (cm != null && Build.VERSION.SDK_INT >= 23) {
                    Network n = cm.getActiveNetwork();
                    if (n != null) {
                        NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                        if (nc != null && (nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                                || nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))) onWifi = true;
                    }
                }
            } catch (Exception ignored) { }
            return onWifi ? 0 : cap;
        }

        private static byte[] readAll(File f) throws Exception {
            FileInputStream in = new FileInputStream(f);
            try {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                return bo.toByteArray();
            } finally { in.close(); }
        }

        private void loadDownloadIndex() {
            try {
                File f = new File(cacheDir, "index.json");
                if (!f.isFile()) return;
                JSONArray arr = new JSONArray(new String(readAll(f), "UTF-8"));
                synchronized (this) {
                    index.clear();
                    boolean pruned = false;
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.getJSONObject(i);
                        CacheEntry e = new CacheEntry();
                        e.id = o.optString("id");
                        e.title = o.optString("title", "?");
                        e.artist = o.optString("artist", "");
                        e.album = o.optString("album", "");
                        e.cover = o.optString("cover", null);
                        if (e.cover != null && e.cover.isEmpty()) e.cover = null;
                        e.suffix = o.optString("suffix", "");
                        e.size = o.optLong("size", 0);
                        e.lastUsed = o.optLong("lastUsed", 0);
                        if (e.id == null || e.id.isEmpty()) continue;
                        File c = cacheFile(e.id, e.suffix);
                        if (!c.isFile() || c.length() == 0) { pruned = true; continue; }
                        e.size = c.length();
                        index.put(e.id, e);
                    }
                    if (pruned) saveIndexLocked();
                }
            } catch (Exception ignored) { }
        }

        private void saveIndexLocked() {
            try {
                JSONArray arr = new JSONArray();
                for (CacheEntry e : index.values()) {
                    JSONObject o = new JSONObject();
                    o.put("id", e.id);
                    o.put("title", e.title == null ? "" : e.title);
                    o.put("artist", e.artist == null ? "" : e.artist);
                    o.put("album", e.album == null ? "" : e.album);
                    if (e.cover != null && !e.cover.isEmpty()) o.put("cover", e.cover);
                    o.put("suffix", e.suffix == null ? "" : e.suffix);
                    o.put("size", e.size);
                    o.put("lastUsed", e.lastUsed);
                    arr.put(o);
                }
                File tmp = new File(cacheDir, "index.json.tmp");
                FileOutputStream fo = new FileOutputStream(tmp);
                try { fo.write(arr.toString().getBytes("UTF-8")); } finally { fo.close(); }
                File dst = new File(cacheDir, "index.json");
                if (!tmp.renameTo(dst)) { dst.delete(); tmp.renameTo(dst); }
            } catch (Exception ignored) { }
        }

        private void savePositionOnPlay(int ms) {
            savePosLocked(ms);
        }

        private void touchLocked(String id) {
            CacheEntry ce = index.get(id);
            if (ce != null) {
                ce.lastUsed = System.currentTimeMillis();
                saveIndexLocked();
            }
        }

        private void evictLocked(String keepId) {
            long total = 0;
            for (CacheEntry e : index.values()) total += e.size;
            long cap = cacheCapBytes();
            String playing = playingId();
            while (total > cap) {
                CacheEntry oldest = null;
                for (CacheEntry e : index.values()) {
                    if (e.id.equals(keepId) || e.id.equals(playing)) continue;
                    if (oldest == null || e.lastUsed < oldest.lastUsed) oldest = e;
                }
                if (oldest == null) break;
                cacheFile(oldest.id, oldest.suffix).delete();
                index.remove(oldest.id);
                total -= oldest.size;
            }
        }

        void evictCache() {
            synchronized (this) {
                evictLocked(playingId());
                saveIndexLocked();
            }
        }

        List<Subsonic.Row> downloadedRows() {
            List<Subsonic.Row> out = new ArrayList<>();
            synchronized (this) {
                for (CacheEntry e : index.values()) {
                    if (!cacheFile(e.id, e.suffix).isFile()) continue;
                    Subsonic.Row r = new Subsonic.Row(e.id, e.title, e.artist, e.cover);
                    r.artist = e.artist;
                    r.album = e.album;
                    r.suffix = e.suffix;
                    out.add(r);
                }
            }
            Collections.sort(out, (a, b) -> a.title.compareToIgnoreCase(b.title));
            return out;
        }

        Subsonic.Row currentRow() {
            return (qidx >= 0 && qidx < queue.size()) ? queue.get(qidx) : null;
        }

        void playAt(int i) {
            if (queue.isEmpty()) return;
            qidx = ((i % queue.size()) + queue.size()) % queue.size();
            final Subsonic.Row r = queue.get(qidx);
            curTitle = r.title;
            curArtist = r.artist;
            curAlbum = r.album;
            curCover = r.cover;
            art = curCover == null ? null : artCache.get(curCover);
            if (art == null && curCover != null) loadArt(curCover);
            prepared = false;
            ended = false;
            boolean startPaused = autoStartPaused;
            int startPos = autoSeekMs;
            autoStartPaused = false;
            autoSeekMs = -1;
            pausedRestore = startPaused;
            pendingSeekMs = startPaused ? startPos : -1;
            if (pendingStartSeekMs >= 0) {
                pendingSeekMs = pendingStartSeekMs;
                pendingStartSeekMs = -1;
            }
            savePositionOnPlay(startPaused ? startPos : 0);
            final long token = ++playToken;
            syncSession();
            final int maxBr = effectiveMaxBitRate();
            try { mp.reset(); } catch (Exception ignored) { }
            if (r.externalUrl != null && !r.externalUrl.isEmpty()) {
                try {
                    mp.setDataSource(appCtx, Uri.parse(r.externalUrl));
                    mp.prepareAsync();
                } catch (Exception e) { prepared = false; }
                notifyChanged();
                return;
            }
            if (r.durationMs >= 10 * 60 * 1000) {
                try {
                    mp.setDataSource(appCtx, Uri.parse(api.streamUrl(r.id, maxBr)));
                    mp.prepareAsync();
                } catch (Exception e) { prepared = false; }
                notifyChanged();
                return;
            }
            final File cached = cacheFile(r.id, r.suffix);
            if (cached.isFile() && cached.length() > 0) {
                synchronized (this) { touchLocked(r.id); }
                try {
                    mp.setDataSource(cached.getPath());
                    mp.prepareAsync();
                } catch (Exception e) {
                    synchronized (this) {
                        index.remove(r.id);
                        saveIndexLocked();
                    }
                    cached.delete();
                    try {
                        mp.reset();
                        mp.setDataSource(appCtx, Uri.parse(api.streamUrl(r.id, maxBr)));
                        mp.prepareAsync();
                    } catch (Exception e2) { prepared = false; }
                }
                notifyChanged();
                return;
            }
            final Subsonic apiRef = api;
            pool.execute(() -> {
                boolean ok = false;
                try {
                    apiRef.download(r.id, cached, maxBr);
                    ok = cached.isFile() && cached.length() > 0;
                } catch (Exception e) {
                    ok = false;
                }
                if (ok) {
                    synchronized (this) {
                        CacheEntry ce = new CacheEntry();
                        ce.id = r.id;
                        ce.title = r.title;
                        ce.artist = r.artist;
                        ce.album = r.album;
                        ce.cover = r.cover;
                        ce.suffix = r.suffix;
                        ce.size = cached.length();
                        ce.lastUsed = System.currentTimeMillis();
                        index.put(ce.id, ce);
                        evictLocked(ce.id);
                        saveIndexLocked();
                    }
                } else {
                    cached.delete();
                }
                final boolean downloaded = ok;
                ui.post(() -> {
                    if (token != playToken) return;
                    try {
                        mp.reset();
                        if (downloaded) mp.setDataSource(cached.getPath());
                        else mp.setDataSource(appCtx, Uri.parse(apiRef.streamUrl(r.id, maxBr)));
                        mp.prepareAsync();
                    } catch (Exception e) { prepared = false; notifyChanged(); }
                });
            });
            notifyChanged();
        }

        void loadArt(final String coverId) {
            if (coverId == null || artCache.containsKey(coverId) || artPending.contains(coverId)) return;
            artPending.add(coverId);
            pool.execute(() -> {
                Bitmap b = null;
                try {
                    HttpURLConnection c = (HttpURLConnection) URI.create(api.coverUrl(coverId, 512)).toURL().openConnection();
                    c.setConnectTimeout(8000); c.setReadTimeout(15000);
                    InputStream in = c.getInputStream();
                    b = BitmapFactory.decodeStream(in);
                    in.close();
                } catch (Exception ignored) { }
                final Bitmap fb = b;
                ui.post(() -> {
                    artPending.remove(coverId);
                    if (fb != null) {
                        artCache.put(coverId, fb);
                        if (coverId.equals(curCover)) { art = fb; syncSession(); }
                        notifyChanged();
                    }
                });
            });
        }

        void skip(int dir) {
            if (queue.isEmpty()) return;
            int next = qidx + dir;
            if (repeatMode == 1) {
                next = ((next % queue.size()) + queue.size()) % queue.size();
            } else {
                if (next < 0) next = 0;
                if (next >= queue.size()) next = queue.size() - 1;
            }
            if (next != qidx) playAt(next);
        }

        void toggle() {
            if (qidx < 0) return;
            if (!prepared && ended) { ended = false; playAt(qidx); return; }
            try {
                if (mp.isPlaying()) { mp.pause(); savePosition(); autoBookmarkIfLong(); }
                else if (prepared) mp.start();
            } catch (Exception ignored) { }
            notifyChanged(); syncSession();
        }

        /** Auto-create a server bookmark when pausing a long track (audiobook, podcast, long mix). */
        void autoBookmarkIfLong() {
            if (!prepared || qidx < 0 || qidx >= queue.size()) return;
            try {
                int dur = mp.getDuration();
                int pos = mp.getCurrentPosition();
                if (dur < 10 * 60 * 1000 || pos < 15000) return;
                final Subsonic.Row r = queue.get(qidx);
                if (r.externalUrl != null || api == null) return;
                final Subsonic apiRef = api;
                final int seek = pos;
                pool.execute(() -> { try { apiRef.createBookmark(r.id, seek, "Pod"); } catch (Exception ignored) { } });
            } catch (Exception ignored) { }
        }

        void seekToMs(int ms) {
            int dur = durationMs();
            if (!prepared || dur <= 0) return;
            int target = Math.max(0, Math.min(dur, ms));
            try { mp.seekTo(target); } catch (Exception ignored) { }
            notifyChanged();
            syncSession();
        }
    }
    private static final Engine E = new Engine();

    private float d;
    private float scrL, scrT, scrR, scrB;
    private float stripH, stripTop, barL, barR, barY;
    private float wcx, wcy, wr, winner;

    // settings
    private boolean hapticsOn = true, clickSound = false, darkBody = false;
    private String scrollSpeed = "normal";
    private String wheelStyle = "glossy";
    private int mobileBitrate = 0;
    private ToneGenerator tone;

    // touch state
    private boolean wheelDown, centerDown, rotated, stripTap, scrubbing;
    private int modeTap;
    private int scrubPos = -1;
    private long lastScrubSeek;
    private double lastAng, accum;
    private long lastWheelAt, bubbleUntil;
    private String bubbleLetter = "";
    private boolean centerHeld;
    private int centerPointerId = -1, wheelPointerId = -1;
    private int rateTap = -1;
    private final Runnable centerHold = new Runnable() {
        @Override public void run() {
            if (!centerDown || rotated) return;
            String kind = top().kind;
            if ("nowplaying".equals(kind)) {
                centerHeld = true;
                feedback(HapticFeedbackConstants.LONG_PRESS);
                invalidate();
            } else if (isSongList(kind) && !top().rows.isEmpty()) {
                centerHeld = true;
                feedback(HapticFeedbackConstants.LONG_PRESS);
                addCurrentToOnTheGo();
            } else if (isAlbumList(kind) && !top().rows.isEmpty()) {
                centerHeld = true;
                feedback(HapticFeedbackConstants.LONG_PRESS);
                addAlbumToOnTheGo(top());
            }
        }
    };

    public PodView(Context ctx) {
        super(ctx);
        setFocusable(true);
        SharedPreferences sp = ctx.getSharedPreferences("pod", Context.MODE_PRIVATE);
        hapticsOn = sp.getBoolean("haptics", true);
        clickSound = sp.getBoolean("click", false);
        scrollSpeed = sp.getString("scroll", "normal");
        if (!"slow".equals(scrollSpeed) && !"fast".equals(scrollSpeed)) scrollSpeed = "normal";
        darkBody = "graphite".equals(sp.getString("body", "silver"));
        wheelStyle = sp.getString("wheelStyle", "glossy");
        if (!"classic".equals(wheelStyle)) wheelStyle = "glossy";
        mobileBitrate = sp.getInt("mobileBitrate", 0);
        E.ensureInit(ctx);
    }

    private int bodyBg() { return darkBody ? 0xFF232323 : 0xFFE9E9E9; }
    private int wheelText() { return darkBody ? 0xFFE4E4E4 : 0xFF555555; }

    private static String optStr(JSONObject o, String k) {
        if (o.isNull(k)) return null;
        String v = o.optString(k, null);
        return (v == null || v.isEmpty()) ? null : v;
    }

    private static JSONArray rowsToJson(List<Subsonic.Row> rows) throws Exception {
        JSONArray a = new JSONArray();
        for (Subsonic.Row r : rows) {
            JSONObject o = new JSONObject();
            o.put("id", r.id);
            o.put("title", r.title == null ? "" : r.title);
            if (r.sub != null) o.put("sub", r.sub);
            if (r.cover != null) o.put("cover", r.cover);
            o.put("artist", r.artist == null ? "" : r.artist);
            o.put("album", r.album == null ? "" : r.album);
            o.put("suffix", r.suffix == null ? "" : r.suffix);
            o.put("starred", r.starred);
            o.put("rating", r.rating);
            o.put("durationMs", r.durationMs);
            if (r.bookmarkMs >= 0) o.put("bookmarkMs", r.bookmarkMs);
            if (r.externalUrl != null) o.put("externalUrl", r.externalUrl);
            a.put(o);
        }
        return a;
    }

    private static List<Subsonic.Row> rowsFromJson(JSONArray a) throws Exception {
        List<Subsonic.Row> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            Subsonic.Row r = new Subsonic.Row(o.optString("id"), o.optString("title", ""),
                    optStr(o, "sub"), optStr(o, "cover"));
            r.artist = o.optString("artist", "");
            r.album = o.optString("album", "");
            r.suffix = o.optString("suffix", "");
            r.starred = o.optBoolean("starred", false);
            r.rating = o.optInt("rating", 0);
            r.durationMs = o.optInt("durationMs", 0);
            r.bookmarkMs = o.optInt("bookmarkMs", -1);
            r.externalUrl = optStr(o, "externalUrl");
            out.add(r);
        }
        return out;
    }

    private void saveStackState() {
        try {
            JSONArray arr = new JSONArray();
            for (int i = 1; i < stack.size(); i++) {
                Screen s = stack.get(i);
                JSONObject o = new JSONObject();
                o.put("kind", s.kind);
                o.put("title", s.title == null ? "" : s.title);
                if (s.ctx != null) o.put("ctx", s.ctx);
                o.put("sel", s.sel);
                arr.put(o);
            }
            getContext().getSharedPreferences("pod_state", Context.MODE_PRIVATE).edit()
                    .putString("stack", arr.toString()).apply();
        } catch (Exception ignored) { }
    }

    /** Persist queue, open screens and playback position (called on pause/stop/reboot). */
    public void saveStateNow() {
        saveStackState();
        E.saveQueueState();
        E.savePosition();
    }

    private boolean restoreState() {
        SharedPreferences stateSp = getContext().getSharedPreferences("pod_state", Context.MODE_PRIVATE);
        try {
            if (!stateSp.contains("queue")) return false;
            if (!E.restoreQueueState(stateSp)) return false;
            stack.clear();
            stack.add(rootScreen());
            if (stateSp.contains("stack")) {
                JSONArray arr = new JSONArray(stateSp.getString("stack", "[]"));
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    String kind = o.optString("kind", "");
                    if (kind.isEmpty() || "root".equals(kind)) continue;
                    Screen s = new Screen(kind, o.optString("title", ""));
                    s.ctx = optStr(o, "ctx");
                    s.sel = o.optInt("sel", 0);
                    stack.add(s);
                    restoreScreenData(s);
                }
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void restoreScreenData(final Screen s) {
        switch (s.kind) {
            case "music":
                fillMusic(s);
                break;
            case "settings":
                fillSettings(s);
                break;
            case "downloaded":
                s.rows = E.downloadedRows();
                if (s.rows.isEmpty()) s.err = "No downloaded songs";
                break;
            case "artists":
                load(s, () -> s.rows = api.artists());
                break;
            case "albums":
                load(s, () -> s.rows = api.allAlbums());
                break;
            case "playlists":
                load(s, () -> s.rows = api.playlists());
                break;
            case "songs":
                if ("Shuffle".equals(s.title)) {
                    load(s, () -> {
                        List<Subsonic.Row> r = api.songs();
                        Collections.shuffle(r);
                        s.rows = r;
                    });
                } else {
                    load(s, () -> s.rows = api.songs());
                }
                break;
            case "artist":
                load(s, () -> s.rows = api.artistAlbums(s.ctx));
                break;
            case "album":
                load(s, () -> s.rows = api.albumSongs(s.ctx));
                break;
            case "playlist":
                load(s, () -> s.rows = api.playlistSongs(s.ctx));
                break;
            case "coverflow":
                load(s, () -> s.rows = api.allAlbums());
                break;
            case "recentlyadded":
                load(s, () -> s.rows = api.albums("newest"));
                break;
            case "recentlyplayed":
                load(s, () -> s.rows = api.albums("recent"));
                break;
            case "mostplayed":
                load(s, () -> s.rows = api.albums("frequent"));
                break;
            case "starred":
                load(s, () -> s.rows = api.albums("starred"));
                break;
            case "randomalbums":
                load(s, () -> s.rows = api.albums("random"));
                break;
            case "genres":
                load(s, () -> s.rows = api.genres());
                break;
            case "genre":
                load(s, () -> s.rows = api.albumsByGenre(s.ctx));
                break;
            case "podcasts":
                load(s, () -> s.rows = api.podcasts());
                break;
            case "podcast":
                load(s, () -> s.rows = api.podcastEpisodes(s.ctx));
                break;
            case "radio":
                load(s, () -> s.rows = api.radioStations());
                break;
            case "bookmarks":
                reloadBookmarks(s);
                break;
            case "upnext":
                if (E.qidx >= 0) {
                    for (int i = E.qidx + 1; i < E.queue.size(); i++) s.rows.add(E.queue.get(i));
                }
                if (s.rows.isEmpty()) s.err = "Nothing up next";
                break;
            default:
                break;
        }
    }

    public void start(Subsonic api) {
        E.ensureInit(getContext());
        E.api = api;
        E.view = this;
        this.api = api;
        if (!restoreState()) resetToRoot();
        invalidate();
    }

    private Screen rootScreen() {
        Screen root = new Screen("root", "iPod");
        root.rows.add(new Subsonic.Row("music", "Music", null, null));
        root.rows.add(new Subsonic.Row("coverflow", "Cover Flow", null, null));
        root.rows.add(new Subsonic.Row("playlists", "Playlists", null, null));
        root.rows.add(new Subsonic.Row("shuffle", "Shuffle Songs", null, null));
        root.rows.add(new Subsonic.Row("nowplaying", "Now Playing", null, null));
        root.rows.add(new Subsonic.Row("downloaded", "Downloaded", null, null));
        root.rows.add(new Subsonic.Row("bookmarks", "Bookmarks", null, null));
        root.rows.add(new Subsonic.Row("podcasts", "Podcasts", null, null));
        root.rows.add(new Subsonic.Row("radio", "Radio", null, null));
        root.rows.add(new Subsonic.Row("settings", "Settings", null, null));
        return root;
    }

    private void resetToRoot() {
        stack.clear();
        stack.add(rootScreen());
        saveStackState();
        invalidate();
    }

    private double wheelStepRad() {
        if ("slow".equals(scrollSpeed)) return 0.32;
        if ("fast".equals(scrollSpeed)) return 0.12;
        return 0.20;
    }

    private void feedback(int kind) {
        if (hapticsOn) performHapticFeedback(kind);
        if (clickSound) playClick();
    }

    private void playClick() {
        try {
            if (tone == null) tone = new ToneGenerator(AudioManager.STREAM_SYSTEM, 60);
            tone.startTone(ToneGenerator.TONE_PROP_BEEP, 20);
        } catch (Exception ignored) { }
    }

    private void syncSession() { E.syncSession(); }

    private Screen top() { return stack.get(stack.size() - 1); }

    // ---------------- geometry ----------------
    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        d = getResources().getDisplayMetrics().density;
        float pad = 14 * d;
        scrL = pad; scrR = w - pad; scrT = 26 * d;
        scrB = scrT + (scrR - scrL) * 0.74f;
        stripH = 32 * d;
        stripTop = scrB - stripH;
        barL = scrL + 26 * d; barR = scrR - 26 * d; barY = scrB - 30 * d;
        float top = scrB + 16 * d;
        float avail = h - top - 16 * d;
        wr = Math.min(w * 0.40f, avail / 2f - 6 * d);
        wcx = w / 2f;
        wcy = top + avail / 2f;
        winner = wr * 0.64f;
    }

    // ---------------- drawing ----------------
    @Override protected void onDraw(Canvas c) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(bodyBg());
        c.drawRect(0, 0, getWidth(), getHeight(), p);

        // screen
        p.setStyle(Paint.Style.FILL); p.setColor(Color.WHITE);
        c.drawRect(scrL, scrT, scrR, scrB, p);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2.2f * d); p.setColor(0xFF2B2B2B);
        c.drawRect(scrL, scrT, scrR, scrB, p);

        Screen s = top();
        if ("nowplaying".equals(s.kind)) { drawNowPlaying(c); }
        else if ("coverflow".equals(s.kind)) { drawNowPlayingStrip(c); drawCoverFlow(c); }
        else { drawNowPlayingStrip(c); drawList(c, s); drawLetterBubble(c); }

        drawWheel(c);
    }

    private void drawCoverFlow(Canvas c) {
        Screen s = top();
        float w = scrR - scrL;
        float mid = (scrL + scrR) / 2f;
        float contentTop = scrT;

        p.setStyle(Paint.Style.FILL);
        p.setTypeface(Typeface.DEFAULT_BOLD);
        p.setTextSize(17 * d);
        p.setColor(0xFF111111);
        p.setTextAlign(Paint.Align.CENTER);
        c.drawText("Cover Flow", mid, contentTop + 30 * d, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.5f * d);
        p.setColor(0xFFBBBBBB);
        c.drawLine(scrL, contentTop + 38 * d, scrR, contentTop + 38 * d, p);

        if (s.loading) {
            p.setStyle(Paint.Style.FILL);
            p.setTypeface(Typeface.DEFAULT); p.setTextSize(15 * d); p.setColor(0xFF666666);
            p.setTextAlign(Paint.Align.CENTER);
            c.drawText("Loading…", mid, (contentTop + stripTop) / 2f, p);
            return;
        }
        if (s.err != null) {
            p.setStyle(Paint.Style.FILL);
            p.setTypeface(Typeface.DEFAULT); p.setTextSize(13 * d); p.setColor(0xFFAA2222);
            p.setTextAlign(Paint.Align.CENTER);
            c.drawText(fit(s.err, w - 20 * d), mid, (contentTop + stripTop) / 2f, p);
            return;
        }
        int n = s.rows.size();
        if (n == 0) return;
        s.sel = Math.max(0, Math.min(n - 1, s.sel));
        float listTop = contentTop + 42 * d;
        float availH = stripTop - listTop - 10 * d;
        float card = Math.min(w * 0.42f, availH * 0.72f);
        float cy = listTop + card / 2f + 6 * d;

        c.save();
        c.clipRect(scrL + 2 * d, listTop, scrR - 2 * d, stripTop);
        int[] order = {-2, 2, -1, 1, 0};
        for (int k : order) drawCoverCard(c, s, s.sel + k, k, mid, cy, card);
        c.restore();

        Subsonic.Row r = s.rows.get(s.sel);
        float ty = cy + card / 2f + 28 * d;
        p.setStyle(Paint.Style.FILL);
        p.setTypeface(Typeface.DEFAULT_BOLD); p.setTextSize(15 * d);
        p.setColor(0xFF111111); p.setTextAlign(Paint.Align.CENTER);
        c.drawText(fit(r.title, w - 30 * d), mid, ty, p);
        p.setTypeface(Typeface.DEFAULT); p.setTextSize(12 * d); p.setColor(0xFF777777);
        c.drawText(fit(r.sub == null ? "" : r.sub, w - 30 * d), mid, ty + 18 * d, p);
        p.setTextSize(11 * d); p.setColor(0xFF999999); p.setTextAlign(Paint.Align.RIGHT);
        c.drawText((s.sel + 1) + " of " + n, scrR - 12 * d, contentTop + 16 * d, p);
    }

    private void drawCoverCard(Canvas c, Screen s, int index, int offset, float mid, float cy, float card) {
        if (index < 0 || index >= s.rows.size()) return;
        Subsonic.Row r = s.rows.get(index);
        float scale = offset == 0 ? 1f : (Math.abs(offset) == 1 ? 0.80f : 0.64f);
        float dx = offset * card * 0.84f;
        float ang = offset == 0 ? 0f : (offset < 0 ? 26f : -26f) * (Math.abs(offset) == 1 ? 1f : 0.8f);
        Matrix m = new Matrix();
        if (ang != 0f) {
            Camera cam = new Camera();
            cam.save();
            cam.rotateY(ang);
            cam.getMatrix(m);
            cam.restore();
        }
        m.postScale(scale, scale);
        m.postTranslate(mid + dx, cy);
        c.save();
        c.concat(m);
        float half = card / 2f;
        RectF rect = new RectF(-half, -half, half, half);
        Bitmap art = r.cover == null ? null : E.artCache.get(r.cover);
        p.setStyle(Paint.Style.FILL);
        if (art == null) {
            if (r.cover != null) E.loadArt(r.cover);
            p.setColor(0xFFE6E6E6);
            c.drawRoundRect(rect, 6 * d, 6 * d, p);
            p.setColor(0xFF9A9A9A);
            p.setTypeface(Typeface.DEFAULT);
            p.setTextSize(card * 0.32f);
            p.setTextAlign(Paint.Align.CENTER);
            c.drawText("♪", 0, card * 0.12f, p);
        } else {
            p.setColor(0xFFDDDDDD);
            c.drawRect(rect, p);
            c.drawBitmap(art, null, rect, p);
        }
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2 * d);
        p.setColor(offset == 0 ? 0xFF333333 : 0xFF888888);
        c.drawRoundRect(rect, 6 * d, 6 * d, p);
        c.restore();
    }

    private static boolean isAlphaList(String kind) {
        return "artists".equals(kind) || "albums".equals(kind) || "songs".equals(kind);
    }

    private static String letterFor(Subsonic.Row r) {
        String t = r.title == null ? "" : r.title.trim();
        if (t.isEmpty()) return "#";
        char ch = Character.toUpperCase(t.charAt(0));
        return (ch >= 'A' && ch <= 'Z') ? String.valueOf(ch) : "#";
    }

    private void drawLetterBubble(Canvas c) {
        if (SystemClock.uptimeMillis() >= bubbleUntil) return;
        Screen s = top();
        if (!isAlphaList(s.kind) || s.loading || s.rows.isEmpty() || bubbleLetter.isEmpty()) return;
        float cx = scrR - 38 * d;
        float cy = (scrT + stripTop) / 2f;
        float rr = 26 * d;
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xE6141414);
        c.drawCircle(cx, cy, rr, p);
        p.setColor(0xFFFFFFFF);
        p.setTypeface(Typeface.DEFAULT_BOLD);
        p.setTextSize(28 * d);
        p.setTextAlign(Paint.Align.CENTER);
        c.drawText(bubbleLetter, cx, cy - (p.descent() + p.ascent()) / 2f, p);
    }

    private String fit(String text, float maxW) {
        if (text == null) return "";
        if (p.measureText(text) <= maxW) return text;
        float dotW = p.measureText("…");
        int n = p.breakText(text, true, Math.max(0, maxW - dotW), null);
        return text.substring(0, Math.max(0, n)) + "…";
    }

    private int durationMs() { return E.durationMs(); }

    private int positionMs() { return E.positionMs(); }

    /** Position to display: the drag target while scrubbing, else the player's. */
    private int displayPositionMs() {
        return (scrubbing && scrubPos >= 0) ? scrubPos : positionMs();
    }

    /** Song banner under the list: current song, artist and a mini progress line. */
    private void drawNowPlayingStrip(Canvas c) {
        float x0 = scrL + 28 * d, x1 = scrR - 12 * d;

        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFFF2F2F2);
        c.drawRect(scrL, stripTop, scrR, scrB, p);

        p.setColor(0xFF555555);
        p.setTypeface(Typeface.DEFAULT_BOLD);
        p.setTextSize(14 * d);
        p.setTextAlign(Paint.Align.LEFT);
        c.drawText("♪", scrL + 10 * d, stripTop + 18 * d, p);

        if (E.qidx < 0) {
            p.setTypeface(Typeface.DEFAULT);
            p.setTextSize(11 * d);
            p.setColor(0xFF999999);
            c.drawText("Nothing playing", x0, stripTop + 18 * d, p);
        } else {
            p.setTypeface(Typeface.DEFAULT_BOLD);
            p.setTextSize(12 * d);
            p.setColor(0xFF111111);
            c.drawText(fit(E.curTitle, x1 - x0), x0, stripTop + 14 * d, p);

            p.setTypeface(Typeface.DEFAULT);
            p.setTextSize(9.5f * d);
            p.setColor(0xFF777777);
            c.drawText(fit(E.curArtist, x1 - x0), x0, stripTop + 26 * d, p);

            int dur = durationMs();
            if (dur > 0) {
                int pos = displayPositionMs();
                float f = Math.min(1f, Math.max(0f, pos / (float) dur));
                p.setStyle(Paint.Style.FILL);
                p.setColor(0xFFD0D0D0);
                c.drawRect(x0, stripTop + 28.5f * d, x1, stripTop + 30.5f * d, p);
                p.setColor(0xFF222222);
                c.drawRect(x0, stripTop + 28.5f * d, x0 + (x1 - x0) * f, stripTop + 30.5f * d, p);
            }
        }

        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.5f * d);
        p.setColor(0xFFBBBBBB);
        c.drawLine(scrL, stripTop, scrR, stripTop, p);
    }

    private void drawList(Canvas c, Screen s) {
        float x0 = scrL + 10 * d, x1 = scrR - 10 * d;
        float mid = (scrL + scrR) / 2f;
        float contentTop = scrT;

        p.setStyle(Paint.Style.FILL);
        p.setTypeface(Typeface.DEFAULT_BOLD);
        p.setTextSize(17 * d);
        p.setColor(0xFF111111);
        p.setTextAlign(Paint.Align.CENTER);
        c.drawText(s.title, mid, contentTop + 30 * d, p);
        p.setStrokeWidth(1.5f * d); p.setColor(0xFFBBBBBB);
        c.drawLine(scrL, contentTop + 38 * d, scrR, contentTop + 38 * d, p);

        float listTop = contentTop + 42 * d;
        float rowH = (stripTop - listTop - 4 * d) / 6f;

        if (s.loading) {
            p.setTypeface(Typeface.DEFAULT); p.setTextSize(15 * d); p.setColor(0xFF666666);
            p.setTextAlign(Paint.Align.CENTER);
            c.drawText("Loading…", mid, (contentTop + stripTop) / 2f, p);
            return;
        }
        if (s.err != null) {
            p.setTypeface(Typeface.DEFAULT); p.setTextSize(13 * d); p.setColor(0xFFAA2222);
            p.setTextAlign(Paint.Align.CENTER);
            c.drawText(fit(s.err, scrR - scrL - 20 * d), mid, (contentTop + stripTop) / 2f, p);
            return;
        }
        int n = s.rows.size();
        if (n == 0) {
            p.setTypeface(Typeface.DEFAULT); p.setTextSize(15 * d); p.setColor(0xFF666666);
            p.setTextAlign(Paint.Align.CENTER);
            c.drawText("Nothing here", mid, (contentTop + stripTop) / 2f, p);
            return;
        }
        int first = Math.max(0, Math.min(s.sel - 2, Math.max(0, n - 6)));
        for (int k = 0; k < 6; k++) {
            int i = first + k;
            if (i >= n) break;
            float top = listTop + k * rowH;
            boolean sel = (i == s.sel);
            if (sel) {
                p.setStyle(Paint.Style.FILL); p.setColor(0xFF141414);
                c.drawRect(scrL + 2 * d, top, scrR - 2 * d, top + rowH, p);
            }
            Subsonic.Row r = s.rows.get(i);
            p.setTypeface(Typeface.DEFAULT);
            p.setTextSize(16 * d);
            p.setColor(sel ? 0xFFFFFFFF : 0xFF111111);
            p.setTextAlign(Paint.Align.LEFT);
            float base = top + rowH * 0.66f;
            float reserve = (r.sub != null ? 52 * d : 0) + (r.starred ? 20 * d : 0);
            c.drawText(fit(r.title, (x1 - x0) - reserve), x0, base, p);
            if (r.starred) {
                p.setTextSize(14 * d);
                p.setTextAlign(Paint.Align.RIGHT);
                p.setColor(sel ? 0xFFFFE082 : 0xFFD4A000);
                p.setTypeface(Typeface.DEFAULT);
                c.drawText("★", x1 - (r.sub != null ? 52 * d : 0) - 4 * d, base, p);
                p.setTextSize(16 * d);
            }
            if (r.sub != null && !r.sub.isEmpty()) {
                p.setTextSize(12 * d);
                p.setTextAlign(Paint.Align.RIGHT);
                p.setColor(sel ? 0xFFCCCCCC : 0xFF777777);
                c.drawText(r.sub, x1 - 2 * d, base, p);
            }
        }
    }

    private float npArtSize() {
        float w = scrR - scrL;
        return Math.min(w - 56 * d, (scrB - scrT) * 0.50f);
    }

    private float npStarY() {
        float ay = scrT + 12 * d;
        return ay + npArtSize() + 28 * d + 56 * d;
    }

    private int ratingTapAt(float x, float y) {
        if (!"nowplaying".equals(top().kind) || E.qidx < 0 || E.queue.isEmpty()) return -1;
        float sy = npStarY();
        if (y < sy - 26 * d || y > sy + 12 * d) return -1;
        float mid = (scrL + scrR) / 2f;
        float slot = 18 * d, gap = 14 * d;
        float total = 6 * slot + gap;
        float sx = mid - total / 2f;
        if (x >= sx && x <= sx + slot) return 0;
        float rx = sx + slot + gap;
        for (int k = 1; k <= 5; k++) {
            float x0 = rx + (k - 1) * slot;
            if (x >= x0 && x <= x0 + slot) return k;
        }
        return -1;
    }

    private void drawNowPlaying(Canvas c) {
        float w = scrR - scrL;
        float mid = (scrL + scrR) / 2f;
        float contentTop = scrT;
        float pillTop = contentTop + 6 * d, pillH = 22 * d;
        float artS = npArtSize();
        float ax = mid - artS / 2f, ay = contentTop + 12 * d;

        if (E.art != null) {
            p.setStyle(Paint.Style.FILL);
            p.setShader(null);
            c.drawBitmap(E.art, null, new RectF(ax, ay, ax + artS, ay + artS), p);
            float refH = 14 * d;
            int srcH = Math.max(1, Math.round(E.art.getHeight() * (refH / artS)));
            Rect src = new Rect(0, Math.max(0, E.art.getHeight() - srcH),
                    E.art.getWidth(), E.art.getHeight());
            c.save();
            c.translate(ax, ay + artS);
            c.scale(1f, -1f);
            c.drawBitmap(E.art, src, new RectF(0, -refH, artS, 0), p);
            c.restore();
            p.setShader(new LinearGradient(ax, ay + artS, ax, ay + artS + refH,
                    0x00FFFFFF, 0xFFFFFFFF, Shader.TileMode.CLAMP));
            c.drawRect(ax, ay + artS, ax + artS, ay + artS + refH, p);
            p.setShader(null);
        } else {
            p.setStyle(Paint.Style.FILL); p.setColor(0xFFE6E6E6);
            c.drawRect(ax, ay, ax + artS, ay + artS, p);
            p.setColor(0xFF9A9A9A); p.setTextSize(artS * 0.36f); p.setTextAlign(Paint.Align.CENTER);
            c.drawText("♪", mid, ay + artS * 0.68f, p);
        }

        float ty = ay + artS + 28 * d;
        p.setTypeface(Typeface.DEFAULT_BOLD); p.setTextSize(17 * d);
        p.setColor(0xFF111111); p.setTextAlign(Paint.Align.CENTER);
        c.drawText(fit(E.curTitle, w - 24 * d), mid, ty, p);
        p.setTypeface(Typeface.DEFAULT); p.setTextSize(14 * d);
        p.setColor(0xFF333333);
        c.drawText(fit(E.curArtist, w - 24 * d), mid, ty + 22 * d, p);
        p.setTextSize(12 * d); p.setColor(0xFF777777);
        c.drawText(fit(E.curAlbum, w - 24 * d), mid, ty + 40 * d, p);

        Subsonic.Row cur = E.currentRow();
        if (cur != null) {
            float sy = npStarY();
            float slot = 18 * d, gap = 14 * d;
            float total = 6 * slot + gap;
            float sx = mid - total / 2f;
            p.setStyle(Paint.Style.FILL);
            p.setTypeface(Typeface.DEFAULT_BOLD);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTextSize(14 * d);
            p.setColor(cur.starred ? 0xFFE0A800 : 0xFFAAAAAA);
            c.drawText(cur.starred ? "★" : "☆", sx + slot / 2f, sy, p);
            float rx = sx + slot + gap;
            for (int k = 1; k <= 5; k++) {
                p.setColor(k <= cur.rating ? 0xFFE0A800 : 0xFFAAAAAA);
                c.drawText(k <= cur.rating ? "★" : "☆", rx + (k - 1) * slot + slot / 2f, sy, p);
            }
        }

        drawModePill(c, "Shuffle", scrL + 8 * d, barY + 6 * d, 20 * d, E.shuffleOn, false);
        String repLabel = E.repeatMode == 2 ? "Repeat 1" : E.repeatMode == 1 ? "Repeat All" : "Repeat Off";
        drawModePill(c, repLabel, scrR - 8 * d, barY + 6 * d, 20 * d, E.repeatMode != 0, true);
        if (E.qidx >= 0 && !E.queue.isEmpty()) {
            drawCountPill(c, (E.qidx + 1) + " of " + E.queue.size() + " ›", mid, pillTop, pillH);
        }

        int dur = durationMs();
        int pos = displayPositionMs();
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFFD0D0D0); c.drawRect(barL, barY, barR, barY + 4 * d, p);
        if (dur > 0) {
            float f = Math.min(1f, Math.max(0f, pos / (float) dur));
            p.setColor(0xFF222222);
            c.drawRect(barL, barY, barL + (barR - barL) * f, barY + 4 * d, p);
            p.setColor(scrubbing ? 0xFF000000 : 0xFF222222);
            c.drawCircle(barL + (barR - barL) * f, barY + 2 * d, (scrubbing ? 8f : 6f) * d, p);
        }
        p.setTextSize(11 * d); p.setColor(0xFF666666);
        p.setTextAlign(Paint.Align.LEFT); c.drawText(Subsonic.fmt(pos / 1000), barL, barY - 8 * d, p);
        p.setTextAlign(Paint.Align.RIGHT);
        c.drawText("-" + Subsonic.fmt(Math.max(0, dur - pos) / 1000), barR, barY - 8 * d, p);
        if (centerHeld && E.qidx >= 0) {
            p.setStyle(Paint.Style.FILL);
            p.setTypeface(Typeface.DEFAULT_BOLD);
            p.setTextSize(10.5f * d);
            p.setColor(0xFF141414);
            p.setTextAlign(Paint.Align.CENTER);
            c.drawText("Seek ±5s", mid, barY - 8 * d, p);
        }
    }

    private void drawModePill(Canvas c, String label, float edgeX, float top, float h,
                              boolean active, boolean right) {
        p.setStyle(Paint.Style.FILL);
        p.setTypeface(Typeface.DEFAULT_BOLD);
        p.setTextSize(10.5f * d);
        float tw = p.measureText(label);
        float pillW = tw + 14 * d;
        float left = right ? edgeX - pillW : edgeX;
        RectF r = new RectF(left, top, left + pillW, top + h);
        p.setColor(active ? 0xFF141414 : 0xFFE9E9E9);
        c.drawRoundRect(r, h / 2f, h / 2f, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.2f * d);
        p.setColor(active ? 0xFF141414 : 0xFF9A9A9A);
        c.drawRoundRect(r, h / 2f, h / 2f, p);
        p.setStyle(Paint.Style.FILL);
        p.setColor(active ? 0xFFFFFFFF : 0xFF666666);
        p.setTextAlign(Paint.Align.CENTER);
        float baseY = top + h / 2f - (p.descent() + p.ascent()) / 2f;
        c.drawText(label, left + pillW / 2f, baseY, p);
    }

    private void drawCountPill(Canvas c, String label, float mid, float top, float h) {
        p.setStyle(Paint.Style.FILL);
        p.setTypeface(Typeface.DEFAULT);
        p.setTextSize(11 * d);
        float tw = p.measureText(label);
        float pw = tw + 14 * d;
        RectF r = new RectF(mid - pw / 2f, top, mid + pw / 2f, top + h);
        p.setColor(0xFFE9E9E9);
        c.drawRoundRect(r, h / 2f, h / 2f, p);
        p.setColor(0xFF666666);
        p.setTextAlign(Paint.Align.CENTER);
        c.drawText(label, mid, top + h / 2f - (p.descent() + p.ascent()) / 2f, p);
    }

    private void drawWheel(Canvas c) {
        if ("classic".equals(wheelStyle)) {
            boolean dark = darkBody;
            p.setShader(null);
            p.setStyle(Paint.Style.FILL);
            p.setColor(dark ? 0xFF3A3A3A : 0xFFCFCFCF);
            c.drawCircle(wcx, wcy, wr, p);
            p.setColor(dark ? 0xFF2A2A2A : 0xFFEDEDED);
            c.drawCircle(wcx, wcy, winner - 3 * d, p);
            p.setColor(dark ? 0xFF444444 : 0xFFD9D9D9);
            c.drawCircle(wcx, wcy, winner * 0.60f, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.6f * d);
            p.setColor(dark ? 0xFF1F1F1F : 0xFFB2B2B2);
            c.drawCircle(wcx, wcy, wr, p);
            c.drawCircle(wcx, wcy, winner, p);
            c.drawCircle(wcx, wcy, winner * 0.60f, p);

            float midR = (wr + winner) / 2f;
            p.setStyle(Paint.Style.FILL);
            p.setColor(wheelText());
            p.setTypeface(Typeface.DEFAULT_BOLD);
            p.setTextSize(wr * 0.135f);
            p.setTextAlign(Paint.Align.CENTER);
            c.drawText("MENU", wcx, wcy - midR + wr * 0.05f, p);

            drawTrackIcons(c, midR, true);
            drawTrackIcons(c, midR, false);
            drawPlayPause(c, wcy + midR);
            return;
        }
        // drop shadow
        p.setStyle(Paint.Style.FILL);
        p.setShader(null);
        p.setColor(0x26000000);
        c.drawCircle(wcx, wcy + 5 * d, wr + 2 * d, p);

        // outer ring with radial gloss
        boolean dark = darkBody;
        p.setShader(new RadialGradient(wcx, wcy - wr * 0.38f, wr * 1.35f,
                dark ? new int[]{0xFF5C5C5C, 0xFF3E3E3E, 0xFF262626}
                     : new int[]{0xFFF6F6F6, 0xFFD8D8D8, 0xFFBDBDBD},
                null, Shader.TileMode.CLAMP));
        c.drawCircle(wcx, wcy, wr, p);

        // center button recess
        p.setShader(new RadialGradient(wcx, wcy - winner * 0.35f, winner * 1.3f,
                dark ? new int[]{0xFF666666, 0xFF474747, 0xFF303030}
                     : new int[]{0xFFFFFFFF, 0xFFEEEEEE, 0xFFD2D2D2},
                null, Shader.TileMode.CLAMP));
        c.drawCircle(wcx, wcy, winner - 3 * d, p);

        // select button
        p.setShader(new RadialGradient(wcx, wcy - winner * 0.2f, winner * 0.85f,
                dark ? new int[]{0xFF707070, 0xFF4F4F4F, 0xFF363636}
                     : new int[]{0xFFFDFDFD, 0xFFECECEC, 0xFFD6D6D6},
                null, Shader.TileMode.CLAMP));
        c.drawCircle(wcx, wcy, winner * 0.60f, p);
        p.setShader(null);

        // bevel strokes
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.8f * d);
        p.setColor(dark ? 0xFF181818 : 0xFFA6A6A6);
        c.drawCircle(wcx, wcy, wr, p);
        p.setColor(dark ? 0xFF1F1F1F : 0xFFB2B2B2);
        c.drawCircle(wcx, wcy, winner, p);
        p.setColor(dark ? 0xFF2A2A2A : 0xFFBEBEBE);
        c.drawCircle(wcx, wcy, winner * 0.60f, p);

        // glossy highlight arc near the top of the ring
        p.setColor(dark ? 0x30FFFFFF : 0x88FFFFFF);
        p.setStrokeWidth(5 * d);
        float inset = wr * 0.08f;
        c.drawArc(new RectF(wcx - wr + inset, wcy - wr + inset, wcx + wr - inset, wcy + wr - inset),
                202, 136, false, p);

        // small gloss on select button
        p.setColor(dark ? 0x22FFFFFF : 0xAAFFFFFF);
        p.setStrokeWidth(3.5f * d);
        float ri = winner * 0.60f * 0.55f;
        c.drawArc(new RectF(wcx - ri, wcy - ri, wcx + ri, wcy + ri), 205, 130, false, p);

        float midR = (wr + winner) / 2f;
        p.setStyle(Paint.Style.FILL);
        p.setColor(wheelText());
        p.setTypeface(Typeface.DEFAULT_BOLD);
        p.setTextSize(wr * 0.135f);
        p.setTextAlign(Paint.Align.CENTER);
        c.drawText("MENU", wcx, wcy - midR + wr * 0.05f, p);

        drawTrackIcons(c, midR, true);
        drawTrackIcons(c, midR, false);
        drawPlayPause(c, wcy + midR);
    }

    private void drawTrackIcons(Canvas c, float midR, boolean next) {
        float sgn = next ? 1f : -1f;
        float cx = wcx + sgn * midR, cy = wcy;
        float s = wr * 0.075f;
        p.setStyle(Paint.Style.FILL); p.setColor(wheelText());
        for (int t = 0; t < 2; t++) {
            float bx = cx + sgn * (-s * 0.75f + t * s * 0.95f);
            Path pth = new Path();
            pth.moveTo(bx - sgn * s * 0.45f, cy - s);
            pth.lineTo(bx - sgn * s * 0.45f, cy + s);
            pth.lineTo(bx + sgn * s * 0.45f, cy);
            pth.close();
            c.drawPath(pth, p);
        }
        float barX = cx + sgn * s * 1.28f;
        c.drawRect(Math.min(barX, barX + sgn * s * 0.22f), cy - s, Math.max(barX, barX + sgn * s * 0.22f), cy + s, p);
    }

    private void drawPlayPause(Canvas c, float cy) {
        float s = wr * 0.075f;
        p.setStyle(Paint.Style.FILL); p.setColor(wheelText());
        if (E.isPlaying()) {
            c.drawRect(wcx - s * 0.70f, cy - s, wcx - s * 0.20f, cy + s, p);
            c.drawRect(wcx + s * 0.20f, cy - s, wcx + s * 0.70f, cy + s, p);
        } else {
            Path tri = new Path();
            tri.moveTo(wcx - s * 0.45f, cy - s);
            tri.lineTo(wcx - s * 0.45f, cy + s);
            tri.lineTo(wcx + s * 0.65f, cy);
            tri.close();
            c.drawPath(tri, p);
        }
    }

    // ---------------- touch ----------------
    /** Tap target for the bottom banner; generous vertically because fingers drift on release. */
    private boolean inStrip(float x, float y) {
        return x >= scrL && x <= scrR
                && y >= stripTop - 10 * d && y <= scrB + 8 * d;
    }

    private boolean inSeekBar(float x, float y) {
        return x >= barL - 10 * d && x <= barR + 10 * d
                && y >= barY - 22 * d && y <= barY + 18 * d;
    }

    /** Which Now Playing control was hit: 1 shuffle, 2 repeat, 3 Up Next pill, 0 none. */
    private int modeTapAt(float x, float y) {
        if (!"nowplaying".equals(top().kind)) return 0;
        float mid = (scrL + scrR) / 2f;
        float modeH = 20 * d;
        float modeTop = barY + 6 * d;
        if (y >= modeTop - 8 * d && y <= modeTop + modeH + 8 * d) {
            if (x >= scrL && x < mid - 45 * d) return 1;
            if (x > mid + 45 * d && x <= scrR) return 2;
        }
        if (y >= scrT - 4 * d && y <= scrT + 40 * d
                && x >= mid - 45 * d && x <= mid + 45 * d) return 3;
        return 0;
    }

    /** Move the progress bar to the finger and (throttled) seek the player. */
    private void scrubAt(float x) {
        int dur = durationMs();
        if (dur <= 0 || !E.prepared) return;
        float f = (x - barL) / (barR - barL);
        f = Math.max(0f, Math.min(1f, f));
        int target = Math.round(f * dur);
        if (target == scrubPos) return;
        scrubPos = target;
        long now = SystemClock.uptimeMillis();
        if (now - lastScrubSeek > 150) {
            lastScrubSeek = now;
            try { E.mp.seekTo(target); } catch (Exception ignored) { }
            syncSession();
        }
        invalidate();
    }

    private void openNowPlaying() {
        if (E.qidx < 0 || "nowplaying".equals(top().kind)) return;
        stack.add(new Screen("nowplaying", "Now Playing"));
        invalidate();
    }

    private void openCoverFlow() {
        Screen s = new Screen("coverflow", "Cover Flow");
        stack.add(s);
        load(s, () -> s.rows = api.allAlbums());
        invalidate();
    }

    private void openDownloaded() {
        Screen s = new Screen("downloaded", "Downloaded");
        s.rows = E.downloadedRows();
        if (s.rows.isEmpty()) s.err = "No downloaded songs";
        stack.add(s);
        invalidate();
    }

    private void openUpNext() {
        if (E.queue.isEmpty() || E.qidx < 0) return;
        if ("upnext".equals(top().kind)) return;
        Screen s = new Screen("upnext", "Up Next");
        for (int i = E.qidx + 1; i < E.queue.size(); i++) s.rows.add(E.queue.get(i));
        if (s.rows.isEmpty()) s.err = "Nothing up next";
        stack.add(s);
        saveStackState();
        invalidate();
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        double dx = e.getX() - wcx, dy = e.getY() - wcy;
        double dist = Math.hypot(dx, dy);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                centerHeld = false;
                centerPointerId = -1;
                wheelPointerId = -1;
                ui.removeCallbacks(centerHold);
                rateTap = ratingTapAt(e.getX(), e.getY());
                if (rateTap >= 0) { wheelDown = centerDown = false; return true; }
                modeTap = modeTapAt(e.getX(), e.getY());
                if (modeTap != 0) { wheelDown = centerDown = false; return true; }
                stripTap = !"nowplaying".equals(top().kind) && inStrip(e.getX(), e.getY());
                if (stripTap) { wheelDown = centerDown = false; return true; }
                if ("nowplaying".equals(top().kind) && E.qidx >= 0 && inSeekBar(e.getX(), e.getY())) {
                    scrubbing = true;
                    wheelDown = centerDown = false;
                    lastScrubSeek = 0;
                    scrubAt(e.getX());
                    return true;
                }
                centerDown = dist <= winner * 0.60f;
                wheelDown = !centerDown && dist <= wr * 1.06;
                lastAng = Math.atan2(dy, dx);
                accum = 0; rotated = false;
                if (centerDown) {
                    centerPointerId = e.getPointerId(0);
                    ui.postDelayed(centerHold, 400);
                }
                return true;
            case MotionEvent.ACTION_POINTER_DOWN:
                if (centerDown && "nowplaying".equals(top().kind) && e.getPointerCount() >= 2) {
                    int idx = e.getActionIndex();
                    int pid = e.getPointerId(idx);
                    if (pid != centerPointerId) {
                        wheelPointerId = pid;
                        wheelDown = true;
                        lastAng = Math.atan2(e.getY(idx) - wcy, e.getX(idx) - wcx);
                        accum = 0; rotated = false;
                        centerHeld = true;
                        ui.removeCallbacks(centerHold);
                        feedback(HapticFeedbackConstants.LONG_PRESS);
                        invalidate();
                    }
                }
                return true;
            case MotionEvent.ACTION_MOVE:
                if (scrubbing) { scrubAt(e.getX()); return true; }
                if (centerHeld && "nowplaying".equals(top().kind) && !wheelDown && e.getPointerCount() == 1) {
                    if (dist > winner * 0.90f) {
                        wheelDown = true;
                        lastAng = Math.atan2(dy, dx);
                        accum = 0; rotated = false;
                    }
                }
                if (wheelDown) {
                    int pidx = 0;
                    if (wheelPointerId >= 0) {
                        int fi = e.findPointerIndex(wheelPointerId);
                        if (fi >= 0) pidx = fi;
                    }
                    double mx = e.getX(pidx) - wcx, my = e.getY(pidx) - wcy;
                    double a = Math.atan2(my, mx);
                    double del = a - lastAng;
                    while (del > Math.PI) del -= 2 * Math.PI;
                    while (del < -Math.PI) del += 2 * Math.PI;
                    lastAng = a;
                    accum += del;
                    double step = wheelStepRad();
                    while (Math.abs(accum) > step) {
                        double sg = Math.signum(accum);
                        wheelStep((int) sg);
                        accum -= sg * step;
                        rotated = true;
                    }
                }
                return true;
            case MotionEvent.ACTION_POINTER_UP:
                int upId = e.getPointerId(e.getActionIndex());
                if (upId == centerPointerId) {
                    ui.removeCallbacks(centerHold);
                    centerHeld = false;
                    centerDown = false;
                    if (wheelPointerId >= 0) {
                        wheelDown = false;
                        wheelPointerId = -1;
                    }
                    invalidate();
                } else if (upId == wheelPointerId) {
                    wheelPointerId = -1;
                    wheelDown = false;
                }
                return true;
            case MotionEvent.ACTION_UP:
                ui.removeCallbacks(centerHold);
                if (rateTap >= 0) {
                    int k = rateTap;
                    rateTap = -1;
                    handleRatingTap(k);
                    return true;
                }
                if (modeTap != 0) {
                    int m = modeTap;
                    modeTap = 0;
                    feedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    if (m == 1) E.toggleShuffle();
                    else if (m == 2) E.cycleRepeat();
                    else openUpNext();
                    invalidate();
                    return true;
                }
                if (scrubbing) {
                    scrubAt(e.getX());
                    scrubbing = false;
                    int target = scrubPos;
                    scrubPos = -1;
                    if (target >= 0) {
                        try { E.mp.seekTo(target); } catch (Exception ignored) { }
                        syncSession();
                    }
                    invalidate();
                    return true;
                }
                if (stripTap) {
                    stripTap = false;
                    feedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    openNowPlaying();
                    saveStackState();
                }
                else if (centerDown && !centerHeld) { feedback(HapticFeedbackConstants.VIRTUAL_KEY); centerClick(); }
                else if (wheelDown && !rotated && !centerHeld) { feedback(HapticFeedbackConstants.VIRTUAL_KEY); sectorClick(Math.toDegrees(Math.atan2(dy, dx))); }
                wheelDown = centerDown = false;
                centerHeld = false;
                wheelPointerId = -1;
                centerPointerId = -1;
                return true;
            case MotionEvent.ACTION_CANCEL:
                ui.removeCallbacks(centerHold);
                wheelDown = centerDown = stripTap = false;
                centerHeld = false;
                wheelPointerId = -1;
                centerPointerId = -1;
                modeTap = 0;
                scrubbing = false;
                scrubPos = -1;
                rateTap = -1;
                return true;
        }
        return true;
    }

    private void sectorClick(double deg) {
        if (deg > -135 && deg <= -45) menuClick();                 // top    -> MENU
        else if (deg > -45 && deg <= 45) skip(1);                  // right  -> next
        else if (deg > 45 && deg <= 135) playPauseClick();         // bottom -> play/pause
        else skip(-1);                                             // left   -> prev
    }

    private void wheelStep(int dir) {
        Screen s = top();
        if ("nowplaying".equals(s.kind)) {
            if (centerHeld) {
                if (E.prepared) {
                    E.seekToMs(E.positionMs() + dir * 5000);
                    feedback(HapticFeedbackConstants.CLOCK_TICK);
                    invalidate();
                }
                return;
            }
            AudioManager am = (AudioManager) getContext().getSystemService(Context.AUDIO_SERVICE);
            if (am != null) am.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                    dir > 0 ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER, 0);
            feedback(HapticFeedbackConstants.CLOCK_TICK);
            return;
        }
        if (s.rows.isEmpty()) {
            if (dir != 0) feedback(HapticFeedbackConstants.CLOCK_TICK);
            return;
        }
        int old = s.sel;
        long now = SystemClock.uptimeMillis();
        long dt = now - lastWheelAt;
        lastWheelAt = now;
        int mult = 1;
        if (dir != 0) {
            if (dt < 60) mult = 3;
            else if (dt < 120) mult = 2;
        }
        int step = dir * mult;
        s.sel = Math.max(0, Math.min(s.rows.size() - 1, s.sel + step));
        if (s.sel != old) {
            feedback(HapticFeedbackConstants.CLOCK_TICK);
            saveStackState();
            if (isAlphaList(s.kind)) {
                bubbleLetter = letterFor(s.rows.get(s.sel));
                if (Math.abs(step) > 1) bubbleUntil = now + 800;
            }
        }
        invalidate();
    }

    private void centerClick() {
        if ("nowplaying".equals(top().kind)) playPauseClick();
        else select();
    }

    /** Volume rocker: scrolls lists (physical wheel!) but is real volume on Now Playing. */
    public boolean handleVolumeKey(int dir) {
        Screen s = top();
        if ("nowplaying".equals(s.kind)) return false;   // let the system change volume
        wheelStep(dir);
        return true;
    }

    public void menuClick() {
        if (stack.size() > 1) { stack.remove(stack.size() - 1); invalidate(); saveStackState(); }
    }

    // ---------------- navigation ----------------
    private void select() {
        Screen s = top();
        if (s.loading || s.rows.isEmpty() || s.sel >= s.rows.size()) return;
        Subsonic.Row r = s.rows.get(s.sel);
        switch (s.kind) {
            case "root":
                if ("music".equals(r.id)) {
                    Screen m = new Screen("music", "Music");
                    fillMusic(m);
                    stack.add(m);
                    invalidate();
                } else if ("coverflow".equals(r.id)) openCoverFlow();
                else if ("playlists".equals(r.id)) openPlaylists();
                else if ("shuffle".equals(r.id)) openShuffle();
                else if ("nowplaying".equals(r.id)) openNowPlaying();
                else if ("downloaded".equals(r.id)) openDownloaded();
                else if ("bookmarks".equals(r.id)) openBookmarks();
                else if ("podcasts".equals(r.id)) openPodcasts();
                else if ("radio".equals(r.id)) openRadio();
                else if ("settings".equals(r.id)) openSettings();
                break;
            case "music":
                if ("artists".equals(r.id)) open(new Screen("artists", "Artists"), "artists");
                else if ("albums".equals(r.id)) open(new Screen("albums", "Albums"), "albums");
                else if ("songs".equals(r.id)) open(new Screen("songs", "Songs"), "songs");
                else if ("recentlyadded".equals(r.id)) openAlbumsView("recentlyadded", "Recently Added", "newest");
                else if ("recentlyplayed".equals(r.id)) openAlbumsView("recentlyplayed", "Recently Played", "recent");
                else if ("mostplayed".equals(r.id)) openAlbumsView("mostplayed", "Most Played", "frequent");
                else if ("starred".equals(r.id)) openAlbumsView("starred", "Starred", "starred");
                else if ("randomalbums".equals(r.id)) openAlbumsView("randomalbums", "Random Albums", "random");
                else if ("genres".equals(r.id)) open(new Screen("genres", "Genres"), "genres");
                break;
            case "artists":
                openArtist(r.id);
                break;
            case "albums":
            case "artist":
            case "coverflow":
            case "recentlyadded":
            case "recentlyplayed":
            case "mostplayed":
            case "starred":
            case "randomalbums":
            case "genre":
                openAlbum(r.id);
                break;
            case "genres":
                openGenre(r.id);
                break;
            case "playlists":
                openPlaylist(r.id);
                break;
            case "podcasts":
                openPodcast(r.id, r.title);
                break;
            case "podcast":
            case "radio":
            case "album":
            case "songs":
            case "playlist":
            case "downloaded":
                playFrom(s, s.sel);
                break;
            case "bookmarks":
                if ("__bookmark_add__".equals(r.id)) bookmarkCurrent();
                else if (r.bookmarkMs >= 0) playBookmark(s, s.sel);
                break;
            case "upnext":
                if (!E.queue.isEmpty() && E.qidx >= 0) {
                    int target = E.qidx + 1 + s.sel;
                    if (target < E.queue.size()) {
                        if (!"nowplaying".equals(top().kind)) stack.add(new Screen("nowplaying", "Now Playing"));
                        E.playAt(target);
                    }
                }
                break;
            case "settings":
                handleSetting(s, r.id);
                break;
        }
        saveStackState();
    }

    private void openSettings() {
        Screen s = new Screen("settings", "Settings");
        fillSettings(s);
        stack.add(s);
        invalidate();
    }

    private void fillSettings(Screen s) {
        int sel = s.sel;
        s.rows.clear();
        s.rows.add(new Subsonic.Row("haptics", "Haptics", hapticsOn ? "On" : "Off", null));
        s.rows.add(new Subsonic.Row("click", "Click sound", clickSound ? "On" : "Off", null));
        s.rows.add(new Subsonic.Row("scroll", "Scroll speed", cap(scrollSpeed), null));
        s.rows.add(new Subsonic.Row("body", "Body color", darkBody ? "Graphite" : "Silver", null));
        s.rows.add(new Subsonic.Row("wheel", "Wheel style", "classic".equals(wheelStyle) ? "Classic" : "Glossy", null));
        s.rows.add(new Subsonic.Row("bitrate", "Mobile bitrate", mobileBitrate <= 0 ? "Off" : mobileBitrate + " kbps", null));
        s.rows.add(new Subsonic.Row("sleep", "Sleep timer", sleepLabel(), null));
        s.rows.add(new Subsonic.Row("cache", "Cache limit", cacheCapLabel(), null));
        s.rows.add(new Subsonic.Row("server", "Server…", null, null));
        s.rows.add(new Subsonic.Row("reload", "Reload library", null, null));
        s.rows.add(new Subsonic.Row("android", "Android settings", null, null));
        s.sel = Math.min(sel, s.rows.size() - 1);
    }

    private static String cap(String s) {
        if (s == null || s.isEmpty()) return "";
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private String sleepLabel() {
        if (E.sleepEndsAt <= 0) return "Off";
        long left = Math.max(0L, E.sleepEndsAt - SystemClock.elapsedRealtime());
        return Subsonic.fmt((int) ((left + 999L) / 1000L));
    }

    private String cacheCapLabel() {
        int gb = getContext().getSharedPreferences("pod", Context.MODE_PRIVATE).getInt("cacheGb", 2);
        return gb + " GB";
    }

    private void handleSetting(Screen s, String id) {
        SharedPreferences sp = getContext().getSharedPreferences("pod", Context.MODE_PRIVATE);
        switch (id) {
            case "haptics":
                hapticsOn = !hapticsOn;
                sp.edit().putBoolean("haptics", hapticsOn).apply();
                if (hapticsOn) feedback(HapticFeedbackConstants.VIRTUAL_KEY);
                break;
            case "click":
                clickSound = !clickSound;
                sp.edit().putBoolean("click", clickSound).apply();
                if (clickSound) playClick();
                break;
            case "scroll":
                scrollSpeed = "slow".equals(scrollSpeed) ? "normal"
                        : "normal".equals(scrollSpeed) ? "fast" : "slow";
                sp.edit().putString("scroll", scrollSpeed).apply();
                break;
            case "body":
                darkBody = !darkBody;
                sp.edit().putString("body", darkBody ? "graphite" : "silver").apply();
                break;
            case "wheel":
                wheelStyle = "classic".equals(wheelStyle) ? "glossy" : "classic";
                sp.edit().putString("wheelStyle", wheelStyle).apply();
                break;
            case "bitrate":
                mobileBitrate = mobileBitrate == 0 ? 128 : mobileBitrate == 128 ? 256 : 0;
                sp.edit().putInt("mobileBitrate", mobileBitrate).apply();
                break;
            case "sleep":
                if (E.sleepMinutes == 0) E.sleepMinutes = 15;
                else if (E.sleepMinutes == 15) E.sleepMinutes = 30;
                else if (E.sleepMinutes == 30) E.sleepMinutes = 60;
                else E.sleepMinutes = 0;
                E.sleepEndsAt = E.sleepMinutes == 0 ? 0
                        : SystemClock.elapsedRealtime() + E.sleepMinutes * 60000L;
                break;
            case "cache":
                int gb = getContext().getSharedPreferences("pod", Context.MODE_PRIVATE).getInt("cacheGb", 2);
                gb = gb == 2 ? 4 : gb == 4 ? 8 : gb == 8 ? 1 : 2;
                sp.edit().putInt("cacheGb", gb).apply();
                E.pool.execute(E::evictCache);
                break;
            case "server":
                if (getContext() instanceof MainActivity) ((MainActivity) getContext()).showSetup();
                return;
            case "reload":
                resetToRoot();
                return;
            case "android":
                try {
                    Intent i = new Intent(android.provider.Settings.ACTION_SETTINGS);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    getContext().startActivity(i);
                } catch (Exception ignored) { }
                return;
        }
        fillSettings(s);
        invalidate();
    }

    private void open(Screen s, String what) {
        stack.add(s);
        load(s, () -> {
            if ("artists".equals(what)) s.rows = api.artists();
            else if ("albums".equals(what)) s.rows = api.allAlbums();
            else if ("songs".equals(what)) s.rows = api.songs();
            else if ("playlists".equals(what)) s.rows = api.playlists();
            else if ("genres".equals(what)) s.rows = api.genres();
            else if ("podcasts".equals(what)) s.rows = api.podcasts();
            else if ("radio".equals(what)) s.rows = api.radioStations();
        });
    }

    private void fillMusic(Screen m) {
        m.rows.clear();
        m.rows.add(new Subsonic.Row("artists", "Artists", null, null));
        m.rows.add(new Subsonic.Row("albums", "Albums", null, null));
        m.rows.add(new Subsonic.Row("songs", "Songs", null, null));
        m.rows.add(new Subsonic.Row("recentlyadded", "Recently Added", null, null));
        m.rows.add(new Subsonic.Row("recentlyplayed", "Recently Played", null, null));
        m.rows.add(new Subsonic.Row("mostplayed", "Most Played", null, null));
        m.rows.add(new Subsonic.Row("starred", "Starred", null, null));
        m.rows.add(new Subsonic.Row("genres", "Genres", null, null));
        m.rows.add(new Subsonic.Row("randomalbums", "Random Albums", null, null));
    }

    private void openAlbumsView(String kind, String title, String type) {
        Screen s = new Screen(kind, title);
        stack.add(s);
        load(s, () -> s.rows = api.albums(type));
    }

    private void openGenre(String genre) {
        Screen s = new Screen("genre", genre);
        s.ctx = genre;
        stack.add(s);
        load(s, () -> s.rows = api.albumsByGenre(genre));
    }

    private void openPodcasts() {
        open(new Screen("podcasts", "Podcasts"), "podcasts");
    }

    private void openPodcast(String id, String title) {
        Screen s = new Screen("podcast", title == null || title.isEmpty() ? "Podcast" : title);
        s.ctx = id;
        stack.add(s);
        load(s, () -> s.rows = api.podcastEpisodes(id));
    }

    private void openRadio() {
        open(new Screen("radio", "Radio"), "radio");
    }

    private static String fmtPos(int ms) {
        int sec = Math.max(0, ms / 1000);
        int h = sec / 3600, m = (sec % 3600) / 60, s = sec % 60;
        return h > 0 ? String.format("%d:%02d:%02d", h, m, s) : String.format("%d:%02d", m, s);
    }

    private void openBookmarks() {
        Screen s = new Screen("bookmarks", "Bookmarks");
        stack.add(s);
        reloadBookmarks(s);
    }

    private void reloadBookmarks(final Screen s) {
        load(s, () -> {
            List<Subsonic.Row> rows = api.bookmarks();
            Subsonic.Row cur = E.currentRow();
            if (cur != null) {
                Subsonic.Row add = new Subsonic.Row("__bookmark_add__", "Bookmark current track",
                        fmtPos(E.positionMs()), null);
                rows.add(0, add);
            }
            s.rows = rows;
        });
    }

    private void bookmarkCurrent() {
        final Subsonic.Row cur = E.currentRow();
        if (cur == null || api == null) return;
        final Subsonic apiRef = api;
        final int pos = E.positionMs();
        E.pool.execute(() -> {
            try {
                apiRef.createBookmark(cur.id, pos, "Pod");
                ui.post(() -> {
                    toast("Bookmarked at " + fmtPos(pos));
                    Screen top = top();
                    if ("bookmarks".equals(top.kind)) reloadBookmarks(top);
                });
            } catch (Exception ex) {
                ui.post(() -> toast("Bookmark failed: " + ex.getMessage()));
            }
        });
    }

    private void playBookmark(Screen s, int sel) {
        List<Subsonic.Row> list = new ArrayList<>();
        int idx = -1;
        for (int i = 0; i < s.rows.size(); i++) {
            Subsonic.Row r = s.rows.get(i);
            if (r.bookmarkMs < 0) continue;
            if (i == sel) idx = list.size();
            list.add(r);
        }
        if (idx < 0) return;
        int seek = s.rows.get(sel).bookmarkMs;
        if (!"nowplaying".equals(top().kind)) stack.add(new Screen("nowplaying", "Now Playing"));
        E.playFromSeek(list, idx, seek);
    }

    private void openPlaylists() {
        open(new Screen("playlists", "Playlists"), "playlists");
    }

    private void openArtist(String id) {
        Screen s = new Screen("artist", "Albums");
        s.ctx = id;
        stack.add(s);
        load(s, () -> s.rows = api.artistAlbums(id));
    }

    private static boolean isSongList(String kind) {
        return "songs".equals(kind) || "album".equals(kind) || "playlist".equals(kind)
                || "downloaded".equals(kind) || "upnext".equals(kind);
    }

    private static boolean isAlbumList(String kind) {
        return "albums".equals(kind) || "artist".equals(kind) || "coverflow".equals(kind)
                || "recentlyadded".equals(kind) || "recentlyplayed".equals(kind)
                || "mostplayed".equals(kind) || "starred".equals(kind)
                || "randomalbums".equals(kind) || "genre".equals(kind);
    }

    private void toast(String msg) {
        Toast.makeText(getContext(), msg, Toast.LENGTH_SHORT).show();
    }

    private void addCurrentToOnTheGo() {
        Screen s = top();
        if (s.rows.isEmpty() || s.sel < 0 || s.sel >= s.rows.size()) return;
        final Subsonic.Row r = s.rows.get(s.sel);
        final Subsonic a = api;
        E.pool.execute(() -> {
            try {
                List<String> ids = new ArrayList<>();
                ids.add(r.id);
                a.addToOnTheGo(ids);
                ui.post(() -> toast("Added to On-The-Go"));
            } catch (Exception ex) {
                ui.post(() -> toast("On-The-Go failed: " + ex.getMessage()));
            }
        });
    }

    private void addAlbumToOnTheGo(final Screen s) {
        if (s.rows.isEmpty() || s.sel < 0 || s.sel >= s.rows.size()) return;
        final Subsonic.Row r = s.rows.get(s.sel);
        final Subsonic a = api;
        E.pool.execute(() -> {
            try {
                List<Subsonic.Row> songs = a.albumSongs(r.id);
                List<String> ids = new ArrayList<>();
                for (Subsonic.Row x : songs) ids.add(x.id);
                if (ids.isEmpty()) throw new Exception("no songs");
                a.addToOnTheGo(ids);
                ui.post(() -> toast("Added album to On-The-Go"));
            } catch (Exception ex) {
                ui.post(() -> toast("On-The-Go failed: " + ex.getMessage()));
            }
        });
    }

    private void applySongFlags(String id, boolean starred, int rating) {
        if (id == null) return;
        for (Subsonic.Row r : E.queue) if (id.equals(r.id)) { r.starred = starred; r.rating = rating; }
        for (Subsonic.Row r : E.baseQueue) if (id.equals(r.id)) { r.starred = starred; r.rating = rating; }
        for (Screen s : stack)
            for (Subsonic.Row r : s.rows) if (id.equals(r.id)) { r.starred = starred; r.rating = rating; }
        E.saveQueueState();
        invalidate();
    }

    private void handleRatingTap(final int k) {
        final Subsonic.Row cur = E.currentRow();
        if (cur == null) return;
        final String id = cur.id;
        final boolean oldStar = cur.starred;
        final int oldRating = cur.rating;
        final boolean newStar;
        final int newRating;
        if (k == 0) {
            newStar = !oldStar; newRating = oldRating;
        } else {
            newStar = oldStar; newRating = oldRating == k ? 0 : k;
        }
        feedback(HapticFeedbackConstants.VIRTUAL_KEY);
        applySongFlags(id, newStar, newRating);
        final Subsonic a = api;
        E.pool.execute(() -> {
            try {
                if (k == 0) a.setStar(id, newStar);
                else a.setRating(id, newRating);
            } catch (Exception ex) {
                ui.post(() -> {
                    applySongFlags(id, oldStar, oldRating);
                    toast("Rate failed: " + ex.getMessage());
                });
            }
        });
    }

    private void openAlbum(String id) {
        Screen s = new Screen("album", "Songs");
        s.ctx = id;
        stack.add(s);
        load(s, () -> s.rows = api.albumSongs(id));
    }

    private void openPlaylist(String id) {
        Screen s = new Screen("playlist", "Playlist");
        s.ctx = id;
        stack.add(s);
        load(s, () -> s.rows = api.playlistSongs(id));
    }

    private void openShuffle() {
        Screen s = new Screen("songs", "Shuffle");
        s.autoPlay = true;
        stack.add(s);
        load(s, () -> {
            List<Subsonic.Row> r = api.songs();
            Collections.shuffle(r);
            s.rows = r;
        });
    }

    private void load(final Screen s, final Load work) {
        s.loading = true;
        invalidate();
        E.pool.execute(() -> {
            String err = null;
            try { work.run(); }
            catch (Exception ex) { err = ex.getMessage() == null ? ex.toString() : ex.getMessage(); }
            final String e = err;
            ui.post(() -> {
                s.loading = false; s.err = e;
                if (s.err == null && !s.rows.isEmpty()) {
                    s.sel = Math.max(0, Math.min(s.rows.size() - 1, s.sel));
                } else if (s.rows.isEmpty()) {
                    s.sel = 0;
                }
                if (s.autoPlay && s.err == null && !s.rows.isEmpty()) playFrom(s, 0);
                invalidate();
            });
        });
    }

    // ---------------- playback ----------------
    private void playFrom(Screen s, int i) {
        if (!"nowplaying".equals(top().kind)) stack.add(new Screen("nowplaying", "Now Playing"));
        E.playFrom(s.rows, i);
    }

    private void skip(int dir) { E.skip(dir); }

    private void playPauseClick() { E.toggle(); }

    // ---------------- ticker ----------------
    private class Ticker implements Runnable {
        @Override public void run() {
            if (isAttachedToWindow()) {
                E.sleepTick();
                if ("settings".equals(top().kind) && E.sleepEndsAt > 0) fillSettings(top());
                if (E.qidx >= 0 && E.isPlaying()
                        && SystemClock.uptimeMillis() - E.lastPosSave > 2000) E.savePosition();
                invalidate();
                if (E.qidx >= 0 && SystemClock.uptimeMillis() - E.lastSync > 1000) syncSession();
                ui.postDelayed(this, 500);
            }
        }
    }
    private final Runnable ticker = new Ticker();

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        E.view = this;
        ui.postDelayed(ticker, 500);
    }

    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (E.view == this) E.view = null;
        ui.removeCallbacks(ticker);
        if (tone != null) {
            tone.release();
            tone = null;
        }
    }
}
