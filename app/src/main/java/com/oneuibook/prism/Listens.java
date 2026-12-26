package com.oneuibook.prism;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * B1E2: sends the songs heard to the listener's own ListenBrainz account, only after they entered its token. A song
 * counts once half of it or four minutes were heard, as ListenBrainz asks; songs under 30 seconds or without an artist
 * are left out. What cannot be sent now waits on this device. The PC keeps the same rules in listens.js.
 */
final class Listens {
    static final String TOKEN = "listenbrainz_token", USER = "listenbrainz_user";
    private static final String WAITING = "waiting", REFUSED = "refused";
    private static final int MAX_WAITING = 1000, PER_REQUEST = 100;
    private static final long MIN_LENGTH_MS = 30_000L, ENOUGH_MS = 240_000L;
    /** Tests send to a server of their own. */
    static String base = "https://api.listenbrainz.org";

    private static Player.Track song;
    private static long heardMs, playingSince, startedAt;
    private static boolean watching;

    private Listens() {}

    private static final Runnable CHECK = Listens::check;

    static boolean on(Context c) { return SecureVault.has(MainActivity.prefs(c), TOKEN); }

    /** True after ListenBrainz no longer accepted the token. */
    static boolean refused(Context c) { return store(c).getBoolean(REFUSED, false); }

    static int waiting(Context c) { return kept(c).length(); }

    private static SharedPreferences store(Context c) { return c.getSharedPreferences("prism_listens", Context.MODE_PRIVATE); }

    static long needed(long lengthMs) { return Math.min(lengthMs / 2, ENOUGH_MS); }

    /** A song began. */
    static void started(Context c, Player.Track t) {
        Context app = c.getApplicationContext();
        Spotify.MAIN.post(() -> {
            song = null;
            Spotify.MAIN.removeCallbacks(CHECK);
            if (t.duration < MIN_LENGTH_MS || LocalMusic.knownArtist(t.artist).isEmpty() || !on(app)) return;
            song = t;
            heardMs = playingSince = 0;
            startedAt = System.currentTimeMillis() / 1000;
            if (!watching) { watching = true; Player.listeners.add(CHECK); }
            JSONObject now = listen(app, t, 0);
            Spotify.IO.execute(() -> {
                try { post(app, "playing_now", new JSONArray().put(now)); } catch (IOException | JSONException offline) { /* only says what plays at this moment */ }
            });
            check();
        });
    }

    /** Adds up the time really heard: pauses do not count. */
    private static void check() {
        if (song == null) return;
        Spotify.MAIN.removeCallbacks(CHECK);
        long now = SystemClock.elapsedRealtime();
        if (playingSince > 0) heardMs += now - playingSince;
        boolean playing = Player.playing && Player.overrideRemote == null && Player.track != null && song.id.equals(Player.track.id);
        playingSince = playing ? now : 0;
        long left = needed(song.duration) - heardMs;
        if (left <= 0) {
            Player.Track heard = song;
            song = null;
            Context app = LocalMusic.app != null ? LocalMusic.app : Img.appContext;
            if (app != null) keep(app, listen(app, heard, startedAt));
        } else if (playing) Spotify.MAIN.postDelayed(CHECK, left + 20);
    }

    private static JSONObject listen(Context c, Player.Track t, long at) {
        try {
            JSONObject more = new JSONObject().put("media_player", "Prism").put("submission_client", "Prism")
                    .put("submission_client_version", MainActivity.version()).put("duration_ms", t.duration);
            String service = YouTubeMusic.isYtm(t) ? "music.youtube.com" : Tidal.isTidal(t) ? "tidal.com" : LocalMusic.isLocal(t) ? null : "spotify.com";
            if (service != null) more.put("music_service", service);
            JSONObject song = new JSONObject().put("artist_name", LocalMusic.knownArtist(t.artist)).put("track_name", t.name).put("additional_info", more);
            if (t.album != null && !t.album.isEmpty()) song.put("release_name", t.album);
            JSONObject out = new JSONObject().put("track_metadata", song);
            return at > 0 ? out.put("listened_at", at) : out;
        } catch (JSONException e) { throw new IllegalStateException(e); }
    }

    private static synchronized JSONArray kept(Context c) {
        try { return new JSONArray(store(c).getString(WAITING, "[]")); } catch (JSONException e) { return new JSONArray(); }
    }

    private static synchronized void keep(Context c, JSONObject listen) {
        JSONArray all = kept(c).put(listen);
        while (all.length() > MAX_WAITING) all.remove(0);
        store(c).edit().putString(WAITING, all.toString()).apply();
        Spotify.IO.execute(() -> send(c));
    }

    private static synchronized void drop(Context c, int count) {
        JSONArray all = kept(c);
        for (int i = 0; i < count && all.length() > 0; i++) all.remove(0);
        store(c).edit().putString(WAITING, all.toString()).apply();
    }

    private static final Object SENDING = new Object();

    /** Oldest first; stops at the first failure and goes on with the next song heard. */
    static void send(Context c) {
        synchronized (SENDING) {
            try {
                for (JSONArray all = kept(c); all.length() > 0 && on(c); all = kept(c)) {
                    JSONArray part = new JSONArray();
                    for (int i = 0; i < Math.min(PER_REQUEST, all.length()); i++) part.put(all.get(i));
                    int code = post(c, part.length() == 1 ? "single" : "import", part);
                    if (code == 401) { store(c).edit().putBoolean(REFUSED, true).apply(); return; }
                    if (code != 200 && code != 400) return;   // 400: this part will never be taken
                    drop(c, part.length());
                }
            } catch (IOException | JSONException offline) { /* they wait for the next song */ }
        }
    }

    private static int post(Context c, String type, JSONArray listens) throws IOException, JSONException {
        String token = SecureVault.get(MainActivity.prefs(c), TOKEN);
        if (token == null || token.isEmpty()) return 0;
        HttpURLConnection h = open("/1/submit-listens", token);
        try {
            h.setDoOutput(true);
            h.setRequestMethod("POST");
            h.setRequestProperty("Content-Type", "application/json");
            byte[] body = new JSONObject().put("listen_type", type).put("payload", listens).toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream o = h.getOutputStream()) { o.write(body); }
            return h.getResponseCode();
        } finally { h.disconnect(); }
    }

    private static HttpURLConnection open(String path, String token) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(base + path).openConnection();
        h.setInstanceFollowRedirects(false);
        h.setConnectTimeout(8000);
        h.setReadTimeout(15000);
        h.setRequestProperty("Authorization", "Token " + token);
        h.setRequestProperty("User-Agent", "Prism/9.5 (Android)");
        return h;
    }

    /** Worker thread: the account name, "" when the token is not valid. */
    static String nameOf(String token) throws Exception {
        if (!token.matches("[\\x21-\\x7e]+")) return "";
        HttpURLConnection h = open("/1/validate-token", token);
        try {
            int code = h.getResponseCode();
            if (code == 400 || code == 401) return "";
            if (code != 200) throw new IOException("HTTP " + code);
            JSONObject o = new JSONObject(Spotify.read(h.getInputStream()));
            return o.optBoolean("valid") ? o.optString("user_name") : "";
        } finally { h.disconnect(); }
    }

    static void connect(Context c, String token, String user) {
        SecureVault.put(MainActivity.prefs(c), TOKEN, token);
        MainActivity.prefs(c).edit().putString(USER, user).apply();
        store(c).edit().remove(REFUSED).apply();
        Spotify.IO.execute(() -> send(c.getApplicationContext()));
    }

    /** Also forgets what still waited: it belonged to that account. */
    static void disconnect(Context c) {
        song = null;
        SecureVault.remove(MainActivity.prefs(c), TOKEN);
        MainActivity.prefs(c).edit().remove(USER).apply();
        store(c).edit().clear().apply();
    }
}
