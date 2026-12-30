// FILE: src/com/adil/pod/Subsonic.java
// Tiny Subsonic API client for the Pod app. No third-party deps (org.json is in android.jar).
package com.adil.pod;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

public class Subsonic {

    /** One row in any list screen. */
    public static class Row {
        public final String id, title, sub, cover;
        public String artist = "", album = "", suffix = "";
        public boolean starred;
        public int rating;
        /** Track duration in ms when known (0 otherwise). */
        public int durationMs;
        /** Bookmark position in ms for bookmark rows (-1 otherwise). */
        public int bookmarkMs = -1;
        /** Non-null for internet radio: an external stream URL not hosted by the Subsonic server. */
        public String externalUrl;
        public Row(String id, String title, String sub, String cover) {
            this.id = id; this.title = title; this.sub = sub; this.cover = cover;
        }
    }

    private final String base, user, token;
    private final String salt = "p0d";

    public Subsonic(String base, String user, String pass) {
        this.base = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
        this.user = user;
        // Subsonic API auth: t = md5(password + salt) is required by the protocol.
        this.token = md5(pass + salt);
    }

    static String md5(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] d = md.digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) { return ""; }
    }

    static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    private String auth() {
        return "u=" + enc(user) + "&t=" + token + "&s=" + salt + "&v=1.16.1&c=Pod";
    }

    public String url(String endpoint, String... kv) {
        StringBuilder sb = new StringBuilder(base).append("/rest/").append(endpoint);
        sb.append("?").append(auth()).append("&f=json");
        for (int i = 0; i + 1 < kv.length; i += 2)
            sb.append("&").append(kv[i]).append("=").append(enc(kv[i + 1]));
        return sb.toString();
    }

    public String streamUrl(String id) {
        return streamUrl(id, 0);
    }

    /** Stream URL; when maxBitRateKbps > 0, asks the server to transcode/cap the stream. */
    public String streamUrl(String id, int maxBitRateKbps) {
        String u = base + "/rest/stream?id=" + enc(id) + "&" + auth();
        if (maxBitRateKbps > 0) u += "&maxBitRate=" + maxBitRateKbps;
        return u;
    }

    public String coverUrl(String id, int size) {
        return base + "/rest/getCoverArt?id=" + enc(id) + "&size=" + size + "&" + auth();
    }

    /** Fetch a track's stream into {@code out} (written via a sibling .part file, then renamed). */
    public void download(String id, File out) throws Exception {
        download(id, out, 0);
    }

    public void download(String id, File out, int maxBitRateKbps) throws Exception {
        HttpURLConnection c = (HttpURLConnection) URI.create(streamUrl(id, maxBitRateKbps)).toURL().openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(30000);
        if (c.getResponseCode() >= 400) throw new Exception("HTTP " + c.getResponseCode());
        File tmp = new File(out.getPath() + "." + System.nanoTime() + ".part");
        InputStream in = null;
        FileOutputStream fo = null;
        try {
            in = c.getInputStream();
            fo = new FileOutputStream(tmp);
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) fo.write(buf, 0, n);
            fo.flush();
            fo.close(); fo = null;
            in.close(); in = null;
            if (!tmp.renameTo(out)) throw new Exception("cannot rename download");
        } catch (Exception e) {
            if (fo != null) try { fo.close(); } catch (Exception ignored) { }
            if (in != null) try { in.close(); } catch (Exception ignored) { }
            tmp.delete();
            throw e;
        } finally {
            c.disconnect();
        }
    }

    private JSONObject call(String endpoint, String... kv) throws Exception {
        HttpURLConnection c = (HttpURLConnection) URI.create(url(endpoint, kv)).toURL().openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(20000);
        int code = c.getResponseCode();
        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        if (in != null) {
            byte[] buf = new byte[8192]; int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
        }
        JSONObject r;
        String body = new String(bo.toByteArray(), "UTF-8");
        try {
            r = new JSONObject(body).getJSONObject("subsonic-response");
        } catch (Exception ex) {
            if (code >= 400) throw new Exception("Server returned HTTP " + code + " for " + endpoint);
            throw ex;
        }
        if (!"ok".equals(r.optString("status"))) throw new Exception("API: " + r.optString("error", "error " + code));
        return r;
    }

    static JSONArray arr(JSONObject o, String key) {
        if (o == null) return new JSONArray();
        Object v = o.opt(key);
        if (v == null) return new JSONArray();
        if (v instanceof JSONArray) return (JSONArray) v;
        return new JSONArray().put(v);
    }

    public List<Row> artists() throws Exception {
        JSONArray idx = arr(call("getArtists").getJSONObject("artists"), "index");
        List<Row> out = new ArrayList<>();
        for (int i = 0; i < idx.length(); i++) {
            JSONArray a = arr(idx.getJSONObject(i), "artist");
            for (int j = 0; j < a.length(); j++) {
                JSONObject o = a.getJSONObject(j);
                out.add(new Row(o.optString("id"), o.optString("name"),
                        o.optInt("albumCount", 0) + " albums", o.optString("coverArt", null)));
            }
        }
        return out;
    }

    public List<Row> allAlbums() throws Exception {
        JSONObject r = call("getAlbumList2", "type", "alphabeticalByName", "size", "500");
        return albumRows(arr(r.optJSONObject("albumList2"), "album"));
    }

    /** Album list by Subsonic type: newest, recent, frequent, starred, random, byGenre… */
    public List<Row> albums(String type) throws Exception {
        int size = "random".equals(type) ? 50 : 500;
        JSONObject r = call("getAlbumList2", "type", type, "size", String.valueOf(size));
        return albumRows(arr(r.optJSONObject("albumList2"), "album"));
    }

    public List<Row> albumsByGenre(String genre) throws Exception {
        JSONObject r = call("getAlbumList2", "type", "byGenre", "genre", genre, "size", "500");
        return albumRows(arr(r.optJSONObject("albumList2"), "album"));
    }

    public List<Row> genres() throws Exception {
        JSONObject r = call("getGenres");
        JSONArray a = arr(r.optJSONObject("genres"), "genre");
        List<Row> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            String name = o.optString("value", "");
            if (name.isEmpty()) continue;
            int ac = o.optInt("albumCount", 0);
            int sc = o.optInt("songCount", 0);
            String sub = ac > 0 ? ac + " albums" : sc + " songs";
            out.add(new Row(name, name, sub, null));
        }
        return out;
    }

    public List<Row> podcasts() throws Exception {
        JSONObject r;
        try { r = call("getPodcasts"); }
        catch (Exception ex) { throw new Exception("Podcasts are not supported by this server"); }
        JSONArray a = arr(r.optJSONObject("podcasts"), "channel");
        List<Row> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            String id = o.optString("id", "");
            if (id.isEmpty()) continue;
            int eps = arr(o, "episode").length();
            Row row = new Row(id, o.optString("title", "Podcast"),
                    eps + (eps == 1 ? " episode" : " episodes"), o.optString("coverArt", null));
            row.artist = "Podcast";
            row.album = "Podcast";
            out.add(row);
        }
        return out;
    }

    public List<Row> podcastEpisodes(String channelId) throws Exception {
        JSONObject r;
        try { r = call("getPodcasts"); }
        catch (Exception ex) { throw new Exception("Podcasts are not supported by this server"); }
        JSONArray ch = arr(r.optJSONObject("podcasts"), "channel");
        List<Row> out = new ArrayList<>();
        for (int i = 0; i < ch.length(); i++) {
            JSONObject o = ch.getJSONObject(i);
            if (!channelId.equals(o.optString("id"))) continue;
            String channelTitle = o.optString("title", "");
            JSONArray eps = arr(o, "episode");
            for (int j = 0; j < eps.length(); j++) {
                JSONObject e = eps.getJSONObject(j);
                String sid = e.optString("streamId", "");
                if (sid.isEmpty()) sid = e.optString("id", "");
                if (sid.isEmpty()) continue;
                Row row = new Row(sid, e.optString("title", "Episode"),
                        fmt(e.optInt("duration", 0)), e.optString("coverArt", null));
                row.artist = channelTitle;
                row.album = channelTitle;
                row.suffix = e.optString("suffix", "");
                row.durationMs = e.optInt("duration", 0) * 1000;
                row.starred = isStarred(e.opt("starred"));
                row.rating = e.optInt("userRating", 0);
                out.add(row);
            }
        }
        return out;
    }

    public List<Row> radioStations() throws Exception {
        JSONObject r = call("getInternetRadioStations");
        JSONArray a = arr(r.optJSONObject("internetRadioStations"), "internetRadioStation");
        List<Row> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            String url = o.optString("streamUrl", "");
            if (url.isEmpty()) continue;
            Row row = new Row(o.optString("id", url), o.optString("name", "Radio"), "Radio", null);
            row.externalUrl = url;
            row.artist = "Internet Radio";
            row.album = "Internet Radio";
            out.add(row);
        }
        return out;
    }

    public static String fmtPos(int ms) {
        int sec = Math.max(0, ms / 1000);
        int h = sec / 3600, m = (sec % 3600) / 60, s = sec % 60;
        return h > 0 ? String.format("%d:%02d:%02d", h, m, s) : String.format("%d:%02d", m, s);
    }

    public List<Row> bookmarks() throws Exception {
        JSONObject r = call("getBookmarks");
        JSONArray a = arr(r.optJSONObject("bookmarks"), "bookmark");
        List<Row> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject b = a.getJSONObject(i);
            JSONObject e = b.optJSONObject("entry");
            if (e == null) continue;
            String sid = e.optString("streamId", "");
            if (sid.isEmpty()) sid = e.optString("id", "");
            if (sid.isEmpty()) continue;
            int pos = b.optInt("position", 0);
            Row row = new Row(sid, e.optString("title", "?"), fmtPos(pos), e.optString("coverArt", null));
            row.artist = e.optString("artist", "");
            row.album = e.optString("album", "");
            row.suffix = e.optString("suffix", "");
            row.durationMs = e.optInt("duration", 0) * 1000;
            row.starred = isStarred(e.opt("starred"));
            row.rating = e.optInt("userRating", 0);
            row.bookmarkMs = Math.max(0, pos);
            out.add(row);
        }
        return out;
    }

    public void createBookmark(String id, int positionMs, String comment) throws Exception {
        int pos = Math.max(0, positionMs);
        if (comment != null && !comment.isEmpty())
            call("createBookmark", "id", id, "position", String.valueOf(pos), "comment", comment);
        else
            call("createBookmark", "id", id, "position", String.valueOf(pos));
    }

    public List<Row> artistAlbums(String artistId) throws Exception {
        JSONObject r = call("getArtist", "id", artistId);
        return albumRows(arr(r.optJSONObject("artist"), "album"));
    }

    private List<Row> albumRows(JSONArray a) throws Exception {
        List<Row> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            out.add(new Row(o.optString("id"), o.optString("name"),
                    o.optString("year", ""), o.optString("coverArt", null)));
        }
        return out;
    }

    public List<Row> albumSongs(String albumId) throws Exception {
        JSONObject r = call("getAlbum", "id", albumId);
        return songRows(arr(r.optJSONObject("album"), "song"));
    }

    public List<Row> songs() throws Exception {
        JSONObject r = call("search3", "query", "", "songCount", "500", "artistCount", "0", "albumCount", "0");
        JSONArray a = arr(r.optJSONObject("searchResult3"), "song");
        if (a.length() == 0) {
            JSONObject rr = call("getRandomSongs", "size", "500");
            a = arr(rr.optJSONObject("randomSongs"), "song");
        }
        return songRows(a);
    }

    public List<Row> playlists() throws Exception {
        JSONObject r = call("getPlaylists");
        JSONArray a = arr(r.optJSONObject("playlists"), "playlist");
        List<Row> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            out.add(new Row(o.optString("id"), o.optString("name"), o.optInt("songCount", 0) + " songs", null));
        }
        return out;
    }

    public List<Row> playlistSongs(String id) throws Exception {
        JSONObject r = call("getPlaylist", "id", id);
        return songRows(arr(r.optJSONObject("playlist"), "entry"));
    }

    /** Append songs to the Navidrome "On-The-Go" playlist, creating it on first use. */
    public void addToOnTheGo(List<String> songIds) throws Exception {
        if (songIds == null || songIds.isEmpty()) return;
        String pid = null;
        JSONObject r = call("getPlaylists");
        JSONArray a = arr(r.optJSONObject("playlists"), "playlist");
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            if ("On-The-Go".equals(o.optString("name"))) { pid = o.optString("id"); break; }
        }
        if (pid == null || pid.isEmpty()) {
            String[] kv = new String[2 + songIds.size() * 2];
            kv[0] = "name"; kv[1] = "On-The-Go";
            for (int i = 0; i < songIds.size(); i++) {
                kv[2 + i * 2] = "songId";
                kv[3 + i * 2] = songIds.get(i);
            }
            call("createPlaylist", kv);
        } else {
            String[] kv = new String[2 + songIds.size() * 2];
            kv[0] = "playlistId"; kv[1] = pid;
            for (int i = 0; i < songIds.size(); i++) {
                kv[2 + i * 2] = "songIdToAdd";
                kv[3 + i * 2] = songIds.get(i);
            }
            call("updatePlaylist", kv);
        }
    }

    /** Subsonic returns `starred` as an ISO timestamp string (or true/false); treat any non-empty value as starred. */
    private static boolean isStarred(Object v) {
        if (v instanceof Boolean) return (Boolean) v;
        return v instanceof String && !((String) v).isEmpty();
    }

    /** Star or unstar a song on the server. */
    public void setStar(String id, boolean starred) throws Exception {
        call(starred ? "star" : "unstar", "id", id);
    }

    /** Set a song's 1-5 user rating (0 clears it). */
    public void setRating(String id, int rating) throws Exception {
        call("setRating", "id", id, "rating", String.valueOf(rating));
    }

    private List<Row> songRows(JSONArray a) throws Exception {
        List<Row> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            int tr = o.optInt("track", 0);
            String title = o.optString("title", "?");
            if (tr > 0) title = tr + ". " + title;
            Row r = new Row(o.optString("id"), title, fmt(o.optInt("duration", 0)), o.optString("coverArt", null));
            r.artist = o.optString("artist", "");
            r.album = o.optString("album", "");
            r.suffix = o.optString("suffix", "");
            r.durationMs = o.optInt("duration", 0) * 1000;
            r.starred = isStarred(o.opt("starred"));
            r.rating = o.optInt("userRating", 0);
            out.add(r);
        }
        return out;
    }

    static String fmt(int sec) {
        if (sec < 0) sec = 0;
        return String.format("%d:%02d", sec / 60, sec % 60);
    }
}
