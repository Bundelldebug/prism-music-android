package com.oneuibook.prism;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;

/**
 * Spotify Web API client using Authorization Code + PKCE (no client secret on device).
 * The user registers their own app on developer.spotify.com and enters its Client ID in Settings.
 */
final class Spotify {
    private Spotify() {}

    static final String REDIRECT = "prismmusic://callback";
    static final String SCOPES = "user-read-private user-read-email user-read-playback-state user-modify-playback-state "
            + "user-read-currently-playing user-read-recently-played user-top-read user-library-read user-library-modify "
            + "playlist-read-private playlist-read-collaborative playlist-modify-public playlist-modify-private "
            + "ugc-image-upload user-follow-read user-follow-modify streaming";
    static final String API = "https://api.spotify.com/v1";

    static final ExecutorService IO = Executors.newFixedThreadPool(10);
    /** Dedicated lane for playback commands so home/explore/probe traffic never delays first play. */
    static final ExecutorService PLAY_IO = Executors.newSingleThreadExecutor();
    /** Separate lane for external third-party calls (Bandsintown) so they never block Spotify API IO. */
    private static final ExecutorService EVENT_IO = Executors.newFixedThreadPool(2);
    static final Handler MAIN = new Handler(Looper.getMainLooper());
    static SharedPreferences prefs;

    // cached profile
    static String userName, userImage, product, country;

    interface Cb {
        void ok(JSONObject o);
        default void err(int code, String message) {}
    }

    static final class ApiError extends Exception {
        final int code;
        final String reason;
        ApiError(int code, String msg, String reason) { super(msg); this.code = code; this.reason = reason; }
    }

    static void init(SharedPreferences p) {
        prefs = p;
        userName = p.getString("user_name", null);
        userImage = p.getString("user_image", null);
        product = p.getString("user_product", null);
        country = p.getString("user_country", null);
        long savedCool = p.getLong("rate_cooldown_until", 0L);
        if (savedCool > System.currentTimeMillis()) cooldownUntil = savedCool;
        // 9.5.12 migration: clear playlists that earlier builds mistakenly blacklisted during 429 / limit=100 errors
        if (!p.getBoolean("unblock_playlists_9512", false)) {
            p.edit().remove("blocked_playlists").putBoolean("unblock_playlists_9512", true).apply();
        }
    }

    static String clientId() { return prefs.getString("client_id", "").trim(); }
    static boolean configured() { return clientId().length() > 0; }
    static boolean hasScope(String s) { return (" " + prefs.getString("granted_scope", "") + " ").contains(" " + s + " "); }

    static boolean loggedIn() { return SecureVault.has(prefs, "refresh_token"); }

    static void login(Activity activity) {
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(beginLogin()));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        activity.startActivity(i);
    }

    /** Prepares a sign-in for this device and returns the page to open, here or on a linked phone. */
    static String beginLogin() {
        String verifier = random(64);
        String state = random(16);
        SecureVault.put(prefs, "pkce_verifier", verifier);
        prefs.edit().putString("pkce_state", state).apply();
        return "https://accounts.spotify.com/authorize?response_type=code"
                + "&client_id=" + enc(clientId())
                + "&scope=" + enc(SCOPES)
                + "&redirect_uri=" + enc(REDIRECT)
                + "&state=" + enc(state)
                + "&code_challenge_method=S256"
                + "&code_challenge=" + enc(challenge(verifier));
    }

    static void logout() {
        prefs.edit().remove("access_token").remove("refresh_token").remove("expires_at")
                .remove("pkce_verifier").remove("pkce_state")
                .remove("user_id").remove("user_name").remove("user_image").remove("user_product").remove("user_country").apply();
        userName = userImage = product = country = null;
        clearAllCache();
    }

    static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) return false;
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Maps the user's Spotify account country (e.g. "KR", "JP", "TW") to the matching Accept-Language header
     * so Spotify Web API returns native localized artist/track/album names instead of English romanization.
     */
    static String acceptLanguageForCountry(String country) {
        String code = country == null ? "" : country.trim().toUpperCase(java.util.Locale.US);
        switch (code) {
            case "KR": return "ko-KR,ko;q=0.9,en-US;q=0.3";
            case "JP": return "ja-JP,ja;q=0.9,en-US;q=0.3";
            case "TW": return "zh-TW,zh-Hant;q=0.9,en-US;q=0.3";
            case "HK": return "zh-HK,zh-Hant;q=0.9,en-US;q=0.3";
            case "CN": return "zh-CN,zh-Hans;q=0.9,en-US;q=0.3";
            case "TH": return "th-TH,th;q=0.9,en-US;q=0.3";
            case "VN": return "vi-VN,vi;q=0.9,en-US;q=0.3";
            case "DE": case "AT": case "CH": return "de-DE,de;q=0.9,en-US;q=0.3";
            case "FR": return "fr-FR,fr;q=0.9,en-US;q=0.3";
            case "ES": case "MX": case "AR": case "CO": case "CL": case "PE": return "es-ES,es;q=0.9,en-US;q=0.3";
            case "BR": case "PT": return "pt-BR,pt;q=0.9,en-US;q=0.3";
            case "IT": return "it-IT,it;q=0.9,en-US;q=0.3";
            case "RU": return "ru-RU,ru;q=0.9,en-US;q=0.3";
            case "ID": return "id-ID,id;q=0.9,en-US;q=0.3";
            case "TR": return "tr-TR,tr;q=0.9,en-US;q=0.3";
            case "PL": return "pl-PL,pl;q=0.9,en-US;q=0.3";
            case "NL": return "nl-NL,nl;q=0.9,en-US;q=0.3";
            case "SE": return "sv-SE,sv;q=0.9,en-US;q=0.3";
            case "US": case "GB": case "CA": case "AU": case "NZ": case "IE": case "SG": return "en-US,en;q=0.9";
            default: {
                java.util.Locale def = java.util.Locale.getDefault();
                String tag = def != null ? def.toLanguageTag() : "";
                if (tag != null && !tag.isEmpty() && !"und".equals(tag)) {
                    String lang = def.getLanguage();
                    return lang != null && !lang.isEmpty() && !tag.equalsIgnoreCase(lang)
                            ? (tag + "," + lang + ";q=0.9,en-US;q=0.3")
                            : (tag + ",en-US;q=0.3");
                }
                return "en-US,en;q=0.9";
            }
        }
    }

    static String acceptLanguage() {
        String cc = country;
        if ((cc == null || cc.isEmpty()) && prefs != null) cc = prefs.getString("user_country", null);
        return acceptLanguageForCountry(cc);
    }

    static boolean isAllowedApiUrl(String url) {
        return url != null && url.startsWith("https://api.spotify.com/");
    }

    /** Handles prismmusic://callback?code=…&state=… */
    static void handleRedirect(Uri uri, Runnable done, java.util.function.Consumer<String> fail) {
        String err = uri.getQueryParameter("error");
        String expectedState = prefs.getString("pkce_state", null);
        String verifier = SecureVault.get(prefs, "pkce_verifier");
        // Immediately consume one-time PKCE state/verifier to prevent replay attacks
        prefs.edit().remove("pkce_verifier").remove("pkce_state").apply();
        if (err != null) { fail.accept(err); return; }
        String code = uri.getQueryParameter("code");
        String state = uri.getQueryParameter("state");
        if (code == null || state == null || verifier == null || verifier.isEmpty() || !constantTimeEquals(state, expectedState)) {
            fail.accept("state mismatch");
            return;
        }
        final String fv = verifier;
        IO.execute(() -> {
            try {
                String body = "grant_type=authorization_code&code=" + enc(code) + "&redirect_uri=" + enc(REDIRECT)
                        + "&client_id=" + enc(clientId()) + "&code_verifier=" + enc(fv);
                JSONObject t = tokenRequest(body);
                storeToken(t);
                loadProfileSync();
                MAIN.post(done);
            } catch (Exception e) {
                MAIN.post(() -> fail.accept(e.getMessage() == null ? e.toString() : e.getMessage()));
            }
        });
    }

    private static JSONObject tokenRequest(String form) throws Exception {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL("https://accounts.spotify.com/api/token").openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setRequestMethod("POST");
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(20000);
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            try (OutputStream o = connection.getOutputStream()) { o.write(form.getBytes(StandardCharsets.UTF_8)); }
            int code = connection.getResponseCode();
            String text = read(code >= 400 ? connection.getErrorStream() : connection.getInputStream());
            if (code >= 400) {
                String reason = "";
                try {
                    JSONObject errJ = new JSONObject(text);
                    reason = errJ.optString("error_description", errJ.optString("error"));
                } catch (Exception ignored) {}
                throw new ApiError(code, "token " + code + " " + reason, reason);
            }
            return new JSONObject(text);
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static void storeToken(JSONObject t) {
        SecureVault.put(prefs, "access_token", t.optString("access_token"));
        if (t.has("refresh_token")) SecureVault.put(prefs, "refresh_token", t.optString("refresh_token"));
        SharedPreferences.Editor e = prefs.edit();
        if (t.has("scope")) e.putString("granted_scope", t.optString("scope"));
        e.putLong("expires_at", System.currentTimeMillis() + t.optLong("expires_in", 3600) * 1000L - 60000L);
        e.apply();
    }

    private static final Object LOCK = new Object();

    static String token() throws Exception {
        synchronized (LOCK) {
            String at = SecureVault.get(prefs, "access_token");
            if (at != null && System.currentTimeMillis() < prefs.getLong("expires_at", 0)) return at;
            String rt = SecureVault.get(prefs, "refresh_token");
            if (rt == null) throw new ApiError(401, "not logged in", "login");
            try {
                JSONObject t = tokenRequest("grant_type=refresh_token&refresh_token=" + enc(rt) + "&client_id=" + enc(clientId()));
                if (!rt.equals(SecureVault.get(prefs, "refresh_token"))) throw new ApiError(401, "not logged in", "login");   // signed out while waiting
                storeToken(t);
                return t.optString("access_token");
            } catch (ApiError ae) {
                String r = (ae.reason + " " + ae.getMessage()).toLowerCase(java.util.Locale.US);
                if (ae.code == 400 && (r.contains("invalid_grant") || r.contains("revoked"))) {
                    prefs.edit().remove("access_token").putLong("expires_at", 0L).apply();
                    throw new ApiError(401, "session expired: please reconnect Spotify", "invalid_grant");
                }
                throw ae;
            }
        }
    }

    /** Synchronous request. Returns an empty object for 204/empty bodies. */
    /** Test seam: when set, answers requests from fixtures instead of the network (UI tests only). */
    static java.util.function.Function<String, JSONObject> fixtures;

    private static final Object PACE_LOCK = new Object();
    private static long nextPaceMs;
    private static volatile long elevatedPaceUntil;
    /** Requests that may go out back to back after a quiet moment; the average rate stays one per interval. */
    private static final int PACE_BURST = 4;
    /** Caps concurrent non-play HTTP connections so parallel screen builds never trigger burst 429s. */
    private static final Semaphore NET_SLOTS = new Semaphore(3, true);

    static boolean isRateLimited() { return System.currentTimeMillis() < cooldownUntil; }

    /** Adaptive pacing: a few at once when it was quiet, then a 260ms baseline, widens to 700ms after any 429, and never bypasses wait on deep queues. */
    private static void paceRequest() throws InterruptedException {
        long wait;
        synchronized (PACE_LOCK) {
            long now = System.currentTimeMillis();
            boolean elevated = now < elevatedPaceUntil;
            long interval = elevated ? 700L : 260L;
            nextPaceMs = Math.max(now, Math.min(nextPaceMs, now + 8000L));
            wait = Math.max(0L, nextPaceMs - now - (elevated ? 0L : (PACE_BURST - 1) * interval));
            nextPaceMs += interval;
        }
        if (wait > 0) Thread.sleep(Math.min(wait, 6000L));
    }

    static JSONObject call(String method, String path, String jsonBody) throws Exception {
        if (fixtures != null) {
            JSONObject f = fixtures.apply(method + " " + path);
            if (f == null) throw new ApiError(404, "no fixture", "");
            return f;
        }
        // Only explicit playback mutations (PUT/POST/DELETE /me/player/*) bypass browsing cooldown;
        // background GET /me/player polls MUST respect cooldownUntil so polling NEVER extends a 429 penalty window!
        final boolean isPlayCmd = path.startsWith("/me/player") && !"GET".equals(method);
        for (int attempt = 0; attempt < 2; attempt++) {
            long until = isPlayCmd ? playCooldownUntil : cooldownUntil;
            long cool = until - System.currentTimeMillis();
            if (cool > 0) {
                if (cool > 2500) throw new ApiError(429, lastRateReason.isEmpty() ? "rate limited" : lastRateReason, "rate");
                Thread.sleep(cool);
            }
            JSONObject answer = callOnce(method, path, jsonBody, isPlayCmd, attempt == 0);
            if (answer != null) return answer;
        }
        throw new ApiError(401, "unauthorized", "");
    }

    /** One request; null = worth one more try (the token was refreshed, or a very short rate limit passed). */
    private static JSONObject callOnce(String method, String path, String jsonBody, boolean isPlayCmd, boolean mayRetry) throws Exception {
        boolean acquired = false;
        HttpURLConnection connection = null;
        try {
            if (!isPlayCmd) {
                NET_SLOTS.acquire();
                acquired = true;
                paceRequest();
            }
            String url = path.startsWith("http") ? path : API + path;
            if (!isAllowedApiUrl(url)) throw new ApiError(403, "disallowed api host", "security");
            connection = (HttpURLConnection) new URL(url).openConnection();
            sendRequest(connection, method, jsonBody);
            int code = connection.getResponseCode();
            if (code == 401 && mayRetry) {
                prefs.edit().putLong("expires_at", 0).apply();
                return null;
            }
            if (code == 429) {
                noteRateLimit(connection, isPlayCmd, mayRetry);
                return null;
            }
            return readAnswer(connection, code);
        } finally {
            if (connection != null) connection.disconnect();
            if (acquired) NET_SLOTS.release();
        }
    }

    private static void sendRequest(HttpURLConnection connection, String method, String jsonBody) throws Exception {
        connection.setInstanceFollowRedirects(false);
        connection.setRequestMethod(method);
        connection.setConnectTimeout(8000);
        connection.setReadTimeout(12000);
        connection.setRequestProperty("Authorization", "Bearer " + token());
        connection.setRequestProperty("Accept", "application/json");
        connection.setRequestProperty("Accept-Language", acceptLanguage());
        if (jsonBody != null || "PUT".equals(method) || "POST".equals(method)) {
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json");
            try (OutputStream o = connection.getOutputStream()) {
                o.write((jsonBody == null ? "" : jsonBody).getBytes(StandardCharsets.UTF_8));
            }
        }
    }

    /** Remembers how long Spotify wants us to wait; throws unless the wait is short enough to try again at once. */
    private static void noteRateLimit(HttpURLConnection connection, boolean isPlayCmd, boolean mayRetry) throws ApiError {
        long wait = 5;
        try {
            String ra = connection.getHeaderField("Retry-After");
            if (ra != null && !ra.trim().isEmpty()) wait = Math.max(1, Long.parseLong(ra.trim()));
        } catch (Exception ignored) {}
        String errBody = "";
        try { errBody = read(connection.getErrorStream()); } catch (Exception ignored) {}
        String reason = "";
        try {
            JSONObject eo = new JSONObject(errBody).optJSONObject("error");
            if (eo != null) reason = eo.optString("reason", "");
        } catch (Exception ignored) {}
        lastRateReason = "QUOTA_EXCEEDED".equalsIgnoreCase(reason)
                ? ("QUOTA_EXCEEDED (" + wait + "s)")
                : ("429 (" + wait + "s)");
        long now = System.currentTimeMillis();
        elevatedPaceUntil = Math.max(elevatedPaceUntil, now + 120_000L);
        // Honor Spotify's full Retry-After (up to 300s browsing, 10s play) and persist across restarts
        // so retrying early never extends Spotify's rolling 429 penalty window!
        long storeWait = isPlayCmd ? Math.min(wait, 10) : Math.min(wait, 300);
        if (isPlayCmd) {
            playCooldownUntil = Math.max(playCooldownUntil, now + storeWait * 1000L);
        } else {
            cooldownUntil = Math.max(cooldownUntil, now + storeWait * 1000L);
            if (prefs != null) prefs.edit().putLong("rate_cooldown_until", cooldownUntil).apply();
        }
        if (wait <= 2 && mayRetry) return;
        throw new ApiError(429, lastRateReason, reason.isEmpty() ? "rate" : reason);
    }

    private static JSONObject readAnswer(HttpURLConnection connection, int code) throws Exception {
        String text = read(code >= 400 ? connection.getErrorStream() : connection.getInputStream());
        if (code >= 400) {
            String msg = "HTTP " + code, reason = "";
            try {
                JSONObject e = new JSONObject(text).optJSONObject("error");
                if (e != null) { msg = e.optString("message", msg); reason = e.optString("reason", ""); }
            } catch (Exception ignored) {}
            throw new ApiError(code, msg, reason);
        }
        if (text == null || text.trim().isEmpty()) return new JSONObject();
        String tr = text.trim();
        if (tr.startsWith("[")) return new JSONObject().put("items", new JSONArray(tr));
        return new JSONObject(tr);
    }

    static void get(String path, Cb cb) { send("GET", path, null, cb); }

    // ---- playable-playlist filter ----
    static boolean isBlocked(String id) { return prefs != null && prefs.getStringSet("blocked_playlists", java.util.Collections.emptySet()).contains(id); }

    static void block(String id) {
        java.util.Set<String> s = new java.util.HashSet<>(prefs.getStringSet("blocked_playlists", java.util.Collections.emptySet()));
        s.add(id);
        prefs.edit().putStringSet("blocked_playlists", s).apply();
    }

    static JSONArray playable(JSONArray in, boolean isUserLibrary) {
        JSONArray out = new JSONArray();
        if (in == null) return out;
        String me = prefs == null ? "" : prefs.getString("user_id", "");
        for (int i = 0; i < in.length(); i++) {
            JSONObject p = in.optJSONObject(i);
            if (p == null) continue;
            if (!"playlist".equals(p.optString("type"))) { out.put(p); continue; }
            String id = p.optString("id");
            JSONObject owner = p.optJSONObject("owner");
            String ownerId = owner == null ? "" : owner.optString("id");
            boolean collaborative = p.optBoolean("collaborative", false);
            boolean mine = !me.isEmpty() && me.equals(ownerId);
            if (!me.isEmpty()) {
                // Keep strictly owned or collaborative playlists (owned playlists kept even if empty so newly created ones appear)
                if (!mine && !collaborative) continue;
                out.put(p);
            } else {
                // Fallback only when user_id hasn't been fetched yet: hide Spotify editorial, empty, and known 403-blocked lists
                if ("spotify".equals(ownerId) || isBlocked(id) || (!isUserLibrary && total(p) == 0)) continue;
                out.put(p);
            }
        }
        return out;
    }

    /** Applies local-only {@link #playable} filter (fetches /me once if user_id was never saved so third-party playlists never leak). */
    static void filterPlaylists(JSONObject json, String path) {
        try {
            if (fixtures == null && prefs != null && prefs.getString("user_id", "").isEmpty() && !isRateLimited()) {
                try { loadProfileSync(); } catch (Exception ignored) {}
            }
            boolean isUserLib = path != null && path.startsWith("/me/playlists");
            JSONObject pl = json.optJSONObject("playlists");
            if (pl != null) pl.put("items", playable(pl.optJSONArray("items"), isUserLib));
            JSONArray items = json.optJSONArray("items");
            if (items != null && items.length() > 0 && items.optJSONObject(0) != null && "playlist".equals(items.optJSONObject(0).optString("type")))
                json.put("items", playable(items, isUserLib));
        } catch (Exception ignored) {}
    }

    static volatile long cooldownUntil;
    static volatile long playCooldownUntil;
    static volatile String lastRateReason = "";

    // ---- Persistent RAM + disk GET cache & in-flight deduplication:
    //      restarts, fold/unfold, tab switches, and revisiting artists/albums reuse cached responses with 0 API calls;
    //      concurrent identical GETs coalesce onto a single HTTP request; stale cache serves as instant fallback on 429 ----
    private static final long STALE_MAX_MS = 24L * 60 * 60 * 1000L;
    private static final Map<String, Object[]> GET_CACHE = java.util.Collections.synchronizedMap(new java.util.LinkedHashMap<String, Object[]>(128, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Object[]> e) { return size() > 360; }
    });
    private static final ConcurrentHashMap<String, CompletableFuture<JSONObject>> IN_FLIGHT = new ConcurrentHashMap<>();
    static final Map<String, Boolean> FOLLOW_CACHE = java.util.Collections.synchronizedMap(new java.util.HashMap<>());

    static long cacheTtlMs(String path) {
        if (path == null) return 5 * 60 * 1000L;
        if (path.startsWith("/me/player/recently-played")) return 2 * 60 * 1000L;
        if (path.startsWith("/me/") || path.startsWith("/playlists/")) return 5 * 60 * 1000L;
        // Catalog endpoints (/artists/*, /albums/*, /search*) stay fresh for 30 minutes across restarts
        return 30 * 60 * 1000L;
    }

    private static File diskCacheDir() {
        if (Img.appContext == null) return null;
        File d = new File(Img.appContext.getCacheDir(), "spotify_http_v2");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private static File diskCacheFile(String path) {
        File d = diskCacheDir();
        if (d == null) return null;
        String prefix = (path != null && (path.startsWith("/me/") || path.startsWith("/playlists/"))) ? "u_" : "c_";
        try {
            byte[] dig = MessageDigest.getInstance("SHA-1").digest(path.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(42).append(prefix);
            for (byte b : dig) sb.append(String.format("%02x", b));
            return new File(d, sb + ".json");
        } catch (Exception e) {
            return new File(d, prefix + Integer.toHexString(path.hashCode()) + "_" + path.length() + ".json");
        }
    }

    private static File legacyDiskCacheFile(String path) {
        File d = diskCacheDir();
        if (d == null || path == null) return null;
        try {
            byte[] dig = MessageDigest.getInstance("SHA-1").digest(path.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(40);
            for (byte b : dig) sb.append(String.format("%02x", b));
            return new File(d, sb + ".json");
        } catch (Exception e) {
            return null;
        }
    }

    private static Object[] readDiskCache(String path) {
        try {
            File f = diskCacheFile(path);
            if (f == null || !f.exists()) f = legacyDiskCacheFile(path);
            if (f == null || !f.exists()) return null;
            JSONObject env = new JSONObject(new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            if (!path.equals(env.optString("p"))) return null;
            long ts = env.optLong("ts", 0L);
            if (System.currentTimeMillis() - ts > STALE_MAX_MS) { f.delete(); return null; }
            JSONObject data = env.optJSONObject("d");
            if (data == null) return null;
            return new Object[]{ts, data};
        } catch (Exception e) { return null; }
    }

    private static void writeDiskCache(String path, long ts, JSONObject data) {
        try {
            File f = diskCacheFile(path);
            if (f == null || data == null) return;
            JSONObject env = new JSONObject().put("p", path).put("ts", ts).put("d", data);
            java.nio.file.Files.write(f.toPath(), env.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {}
    }

    private static Object[] lookupCache(String path) {
        Object[] hit = GET_CACHE.get(path);
        if (hit != null) return hit;
        Object[] disk = readDiskCache(path);
        if (disk != null) GET_CACHE.put(path, disk);
        return disk;
    }

    static void clearAllCache() {
        GET_CACHE.clear();
        FOLLOW_CACHE.clear();
        IO.execute(() -> {
            try {
                File d = diskCacheDir();
                File[] fs = d == null ? null : d.listFiles();
                if (fs != null) for (File f : fs) f.delete();
            } catch (Exception ignored) {}
        });
    }

    /** Evicts only matching prefixes from RAM immediately and deletes matching disk files off the main thread. */
    static void invalidateCachePrefix(String... prefixes) {
        if (prefixes == null || prefixes.length == 0) return;
        final java.util.List<File> toDelete = new java.util.ArrayList<>();
        forgetInMemory(prefixes, toDelete);
        forgetOnDisk(toDelete, prefixes);
    }

    private static void forgetInMemory(String[] prefixes, java.util.List<File> toDelete) {
        synchronized (GET_CACHE) {
            java.util.Iterator<String> it = GET_CACHE.keySet().iterator();
            while (it.hasNext()) {
                String k = it.next();
                for (String p : prefixes) {
                    if (p != null && k.startsWith(p)) {
                        it.remove();
                        File f = diskCacheFile(k);
                        if (f != null) toDelete.add(f);
                        break;
                    }
                }
            }
        }
    }

    private static void forgetOnDisk(java.util.List<File> toDelete, String[] prefixes) {
        IO.execute(() -> {
            for (File f : toDelete) {
                try { if (f.exists()) f.delete(); } catch (Exception ignored) {}
            }
            if (prefixes.length >= 2) {
                try {
                    File d = diskCacheDir();
                    File[] fs = d == null ? null : d.listFiles();
                    if (fs != null) {
                        for (File f : fs) {
                            String name = f.getName();
                            if (name.startsWith("c_")) continue;
                            if (name.startsWith("u_")) {
                                String head = new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
                                for (String p : prefixes) {
                                    if (p != null && (head.contains("\"p\":\"" + p) || head.contains("\"p\":\"" + p.replace("/", "\\/")))) {
                                        f.delete();
                                        break;
                                    }
                                }
                            }
                        }
                    }
                } catch (Exception ignored) {}
            }
        });
    }

    /** Evicts user-mutable cache entries (/me/* and /playlists/*), keeping catalog metadata and performing disk I/O off-thread. */
    static void invalidateUserCache() {
        invalidateCachePrefix("/me/", "/playlists/");
    }

    static boolean cacheable(String method, String path) {
        if (!"GET".equals(method) || path == null || fixtures != null) return false;
        // Allow /me/player/recently-played to cache cleanly (Home & Explore share it!), while excluding live playback endpoints
        if (path.startsWith("/me/player/recently-played")) return true;
        return !path.startsWith("/me/player")
                && !path.startsWith("/me/following/contains")
                && !path.startsWith("/me/library/contains");
    }

    /**
     * Synchronous GET backed by RAM + disk cache AND in-flight request deduplication
     * (concurrent callers for the same path share 1 HTTP request; stale cache falls back seamlessly on 429).
     */
    static JSONObject callCached(String path) throws Exception {
        final boolean cache = cacheable("GET", path);
        final Object[] hit = cache ? lookupCache(path) : null;
        if (hit != null && (System.currentTimeMillis() - (long) hit[0] < cacheTtlMs(path) || isRateLimited())) {
            return (JSONObject) hit[1];
        }
        if (!cache) {
            JSONObject o = call("GET", path, null);
            if (path.startsWith("/me/playlists") || path.startsWith("/search")) filterPlaylists(o, path);
            return o;
        }
        // Coalesce concurrent identical GETs onto a single network flight
        CompletableFuture<JSONObject> mine = new CompletableFuture<>();
        CompletableFuture<JSONObject> existing = IN_FLIGHT.putIfAbsent(path, mine);
        if (existing != null) {
            try {
                return existing.get();
            } catch (java.util.concurrent.ExecutionException ee) {
                if (hit != null) return (JSONObject) hit[1];
                Throwable cause = ee.getCause();
                if (cause instanceof Exception) throw (Exception) cause;
                throw new RuntimeException(cause);
            }
        }
        return fetchShared(path, mine, hit);
    }

    private static JSONObject fetchShared(String path, CompletableFuture<JSONObject> mine, Object[] hit) throws Exception {
        try {
            JSONObject o = call("GET", path, null);
            if (path.startsWith("/me/playlists") || path.startsWith("/search")) filterPlaylists(o, path);
            long now = System.currentTimeMillis();
            GET_CACHE.put(path, new Object[]{now, o});
            writeDiskCache(path, now, o);
            mine.complete(o);
            return o;
        } catch (Exception e) {
            if (hit != null) {
                JSONObject stale = (JSONObject) hit[1];
                mine.complete(stale);
                return stale;
            }
            mine.completeExceptionally(e);
            throw e;
        } finally {
            IN_FLIGHT.remove(path, mine);
        }
    }

    static void sendPlay(String method, String path, String body, Cb cb) {
        PLAY_IO.execute(() -> {
            try {
                JSONObject o = call(method, path, body);
                if (cb != null) MAIN.post(() -> cb.ok(o));
            } catch (Exception e) {
                int code = e instanceof ApiError ? ((ApiError) e).code : 0;
                String msg = String.valueOf(e.getMessage());
                if (cb != null) MAIN.post(() -> cb.err(code, msg));
            }
        });
    }

    /** Refreshes an expired access token ahead of time so the SDK and first play request never block on OAuth. */
    static void prewarm() {
        if (!loggedIn() || fixtures != null) return;
        PLAY_IO.execute(() -> { try { token(); } catch (Exception ignored) {} });
    }

    static void getPlay(String path, Cb cb) { sendPlay("GET", path, null, cb); }

    static void send(String method, String path, String body, Cb cb) {
        final boolean cache = cacheable(method, path);
        if (cache) {
            final Object[] hit = GET_CACHE.get(path);
            if (hit != null && System.currentTimeMillis() - (long) hit[0] < cacheTtlMs(path)) {
                if (cb != null) MAIN.post(() -> cb.ok((JSONObject) hit[1]));
                return;
            }
            IO.execute(() -> {
                try {
                    JSONObject o = callCached(path);
                    if (cb != null) MAIN.post(() -> cb.ok(o));
                } catch (Exception e) {
                    int code = e instanceof ApiError ? ((ApiError) e).code : 0;
                    String msg = String.valueOf(e.getMessage());
                    if (cb != null) MAIN.post(() -> cb.err(code, msg));
                }
            });
            return;
        }
        // Surgical cache invalidation: don't wipe top/recently-played caches when mutating a playlist or like
        if (!"GET".equals(method) && !path.startsWith("/me/player")) {
            if (path.startsWith("/playlists/")) invalidateCachePrefix("/me/playlists", "/playlists/");
            else if (path.contains("library") || path.contains("tracks")) invalidateCachePrefix("/me/tracks", "/me/albums");
            else if (path.contains("following")) invalidateCachePrefix("/me/following");
            else invalidateUserCache();
        }
        IO.execute(() -> {
            try {
                JSONObject o = call(method, path, body);
                if ("GET".equals(method) && (path.startsWith("/me/playlists") || path.startsWith("/search"))) filterPlaylists(o, path);
                if (cb != null) MAIN.post(() -> cb.ok(o));
            } catch (Exception e) {
                int code = e instanceof ApiError ? ((ApiError) e).code : 0;
                String msg = String.valueOf(e.getMessage());
                if (cb != null) MAIN.post(() -> cb.err(code, msg));
            }
        });
    }

    /**
     * Like {@link #get}, but an older saved answer is handed over at once, followed by the fresh one when it differs:
     * {@code cb.ok} may run twice. An error is only reported when there was nothing saved.
     */
    static void getSavedFirst(String path, Cb cb) {
        IO.execute(() -> {
            Object[] saved = lookupCache(path);
            JSONObject old = saved == null ? null : (JSONObject) saved[1];
            if (old != null) MAIN.post(() -> cb.ok(old));
            if (old != null && System.currentTimeMillis() - (long) saved[0] < cacheTtlMs(path)) return;
            try {
                JSONObject fresh = callCached(path);
                if (old == null || (fresh != old && !sameContent(old, fresh))) MAIN.post(() -> cb.ok(fresh));
            } catch (Exception e) {
                int code = e instanceof ApiError ? ((ApiError) e).code : 0;
                if (old == null) MAIN.post(() -> cb.err(code, String.valueOf(e.getMessage())));
            }
        });
    }

    /** A playlist says itself when it changed (snapshot_id); anything else is compared as a whole. */
    private static boolean sameContent(JSONObject a, JSONObject b) {
        String snapshot = a.optString("snapshot_id");
        return snapshot.isEmpty() ? a.toString().equals(b.toString()) : snapshot.equals(b.optString("snapshot_id"));
    }

    /** Tries several endpoints in order (uses cache/dedup and aborts immediately on 429 so rate limits are never amplified). */
    static void getFirst(Cb cb, String... paths) {
        IO.execute(() -> {
            Exception last = null;
            for (String p : paths) {
                try {
                    JSONObject o = callCached(p);
                    MAIN.post(() -> cb.ok(o));
                    return;
                } catch (ApiError ae) {
                    last = ae;
                    if (ae.code == 429) break;
                } catch (Exception e) { last = e; }
            }
            final Exception fe = last;
            MAIN.post(() -> cb.err(fe instanceof ApiError ? ((ApiError) fe).code : 0, fe == null ? "" : String.valueOf(fe.getMessage())));
        });
    }

    static void loadProfileSync() throws Exception {
        JSONObject me = call("GET", "/me", null);
        String prevCountry = country;
        userName = me.optString("display_name", me.optString("id"));
        JSONArray imgs = me.optJSONArray("images");
        userImage = imgs != null && imgs.length() > 0 ? imgs.optJSONObject(0).optString("url") : null;
        product = me.optString("product", null);
        country = me.optString("country", null);
        prefs.edit().putString("user_id", me.optString("id")).apply();
        prefs.edit().putString("user_name", userName).putString("user_image", userImage)
                .putString("user_product", product).putString("user_country", country).apply();
        if (country != null && !country.isEmpty() && !country.equalsIgnoreCase(prevCountry)) {
            clearAllCache();
        }
    }

    static void loadProfile(Runnable done) {
        IO.execute(() -> {
            try { loadProfileSync(); } catch (Exception ignored) {}
            MainActivity.syncOverrideGlobal();
            if (done != null) MAIN.post(done);
        });
    }

    static String userId() { return prefs == null ? "" : prefs.getString("user_id", ""); }

    /** Creates a Spotify playlist (2026 POST /me/playlists first, legacy /users/{uid}/playlists fallback). */
    static void createPlaylist(String name, String description, boolean isPublic, Cb cb) {
        IO.execute(() -> {
            Exception last = null;
            try {
                JSONObject body = new JSONObject()
                        .put("name", name)
                        .put("description", description == null ? "" : description)
                        .put("public", isPublic);
                try {
                    JSONObject o = call("POST", "/me/playlists", body.toString());
                    invalidateUserCache();
                    if (cb != null) MAIN.post(() -> cb.ok(o));
                    return;
                } catch (Exception e1) {
                    last = e1;
                }
                String uid = userId();
                if (uid == null || uid.isEmpty()) {
                    try { loadProfileSync(); } catch (Exception ignored) {}
                    uid = userId();
                }
                if (uid != null && !uid.isEmpty()) {
                    JSONObject o2 = call("POST", "/users/" + enc(uid) + "/playlists", body.toString());
                    invalidateUserCache();
                    if (cb != null) MAIN.post(() -> cb.ok(o2));
                    return;
                }
            } catch (Exception e) { last = e; }
            int code = last instanceof ApiError ? ((ApiError) last).code : 0;
            String msg = last == null ? "" : String.valueOf(last.getMessage());
            if (cb != null) MAIN.post(() -> cb.err(code, msg));
        });
    }

    /** Edits a Spotify playlist's title and description. */
    static void editPlaylist(String playlistId, String name, String description, Cb cb) {
        try {
            JSONObject body = new JSONObject()
                    .put("name", name)
                    .put("description", description == null ? "" : description);
            send("PUT", "/playlists/" + enc(playlistId), body.toString(), new Cb() {
                @Override public void ok(JSONObject o) {
                    invalidateUserCache();
                    if (cb != null) cb.ok(o);
                }
                @Override public void err(int c, String m) {
                    if (cb != null) cb.err(c, m);
                }
            });
        } catch (Exception e) {
            if (cb != null) MAIN.post(() -> cb.err(0, String.valueOf(e.getMessage())));
        }
    }

    /** Center-crops a bitmap to <= 640px square and compresses JPEG so its Base64 stays strictly under Spotify's 256 KB cap. */
    static byte[] encodePlaylistCoverJpeg(android.graphics.Bitmap src) {
        if (src == null) return null;
        int w = src.getWidth(), h = src.getHeight();
        if (w <= 0 || h <= 0) return null;
        int side = Math.min(w, h);
        int sx = (w - side) / 2, sy = (h - side) / 2;
        android.graphics.Bitmap sq = (w == h && side <= 640) ? src
                : android.graphics.Bitmap.createBitmap(src, sx, sy, side, side);
        int target = Math.min(640, side);
        android.graphics.Bitmap scaled = (sq.getWidth() == target) ? sq
                : android.graphics.Bitmap.createScaledBitmap(sq, target, target, true);
        if (sq != src && sq != scaled) sq.recycle();
        byte[] best = null;
        int[] quals = {90, 82, 74, 64, 52, 42, 32};
        for (int q : quals) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, q, bos);
            byte[] data = bos.toByteArray();
            best = data;
            if (data.length <= 185_000) break;
        }
        // If even q=32 exceeds 185 KB, downscale to 400x400
        if (best != null && best.length > 185_000 && scaled.getWidth() > 400) {
            android.graphics.Bitmap small = android.graphics.Bitmap.createScaledBitmap(scaled, 400, 400, true);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            small.compress(android.graphics.Bitmap.CompressFormat.JPEG, 76, bos);
            best = bos.toByteArray();
            small.recycle();
        }
        if (scaled != src) scaled.recycle();
        return best;
    }

    /** Uploads a custom JPEG cover image to a Spotify playlist (PUT /v1/playlists/{id}/images, raw Base64 body). */
    static void uploadPlaylistImage(android.content.Context ctx, String playlistId, Uri imageUri, Cb cb) {
        if (ctx == null || playlistId == null || playlistId.isEmpty() || imageUri == null) {
            if (cb != null) MAIN.post(() -> cb.err(0, "invalid"));
            return;
        }
        IO.execute(() -> {
            try {
                // 1) Safely decode with subsampling to avoid OOM on large camera images
                byte[] b64 = readCover(ctx, imageUri);

                // 2) Send PUT /v1/playlists/{id}/images with Content-Type: image/jpeg and raw Base64 payload
                if (fixtures != null) {
                    JSONObject f = fixtures.apply("PUT /playlists/" + playlistId + "/images");
                    if (f != null) { invalidateUserCache(); if (cb != null) MAIN.post(() -> cb.ok(f)); return; }
                }
                putCover(playlistId, b64, cb);
            } catch (ApiError ae) {
                if (cb != null) MAIN.post(() -> cb.err(ae.code, ae.getMessage()));
            } catch (Exception e) {
                if (cb != null) MAIN.post(() -> cb.err(0, String.valueOf(e.getMessage())));
            }
        });
    }

    private static byte[] readCover(android.content.Context ctx, Uri imageUri) throws Exception {
        android.graphics.BitmapFactory.Options bounds = new android.graphics.BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream in1 = ctx.getContentResolver().openInputStream(imageUri)) {
            if (in1 == null) throw new Exception("cannot open image");
            android.graphics.BitmapFactory.decodeStream(in1, null, bounds);
        }
        int maxDim = Math.max(bounds.outWidth, bounds.outHeight);
        int sample = 1;
        while (maxDim / sample > 1280) sample *= 2;
        android.graphics.BitmapFactory.Options opts = new android.graphics.BitmapFactory.Options();
        opts.inSampleSize = sample;
        android.graphics.Bitmap bmp;
        try (InputStream in2 = ctx.getContentResolver().openInputStream(imageUri)) {
            if (in2 == null) throw new Exception("cannot open image");
            bmp = android.graphics.BitmapFactory.decodeStream(in2, null, opts);
        }
        byte[] jpeg = encodePlaylistCoverJpeg(bmp);
        if (bmp != null) bmp.recycle();
        if (jpeg == null || jpeg.length == 0) throw new Exception("encode failed");
        byte[] b64 = Base64.encode(jpeg, Base64.NO_WRAP);
        return b64;
    }

    private static void putCover(String playlistId, byte[] b64, Spotify.Cb cb) throws Exception {
        for (int attempt = 0; attempt < 2; attempt++) {
            String tok = token();
            if (tok == null) throw new ApiError(401, "not logged in", "");
            paceRequest();
            HttpURLConnection connection = (HttpURLConnection) new URL(API + "/playlists/" + enc(playlistId) + "/images").openConnection();
            connection.setRequestMethod("PUT");
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(20000);
            connection.setRequestProperty("Authorization", "Bearer " + tok);
            connection.setRequestProperty("Content-Type", "image/jpeg");
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(b64.length);
            try (OutputStream out = connection.getOutputStream()) { out.write(b64); }
            int code = connection.getResponseCode();
            if (code == 401 && attempt == 0) {
                prefs.edit().putLong("expires_at", 0).apply();
                continue;
            }
            if (code >= 200 && code < 300) {
                invalidateUserCache();
                if (cb != null) MAIN.post(() -> cb.ok(new JSONObject()));
                return;
            }
            String errText = "";
            try { errText = read(connection.getErrorStream()); } catch (Exception ignored) {}
            throw new ApiError(code, errText.isEmpty() ? ("HTTP " + code) : errText, "");
        }
    }

    /** Adds one or more track URIs to a Spotify playlist (2026 /items first, legacy /tracks fallback). */
    static void addTracksToPlaylist(String playlistId, java.util.List<String> uris, Cb cb) {
        IO.execute(() -> {
            Exception last = null;
            try {
                JSONArray array = new JSONArray();
                for (String u : uris) if (u != null && !u.isEmpty()) array.put(u);
                String body = new JSONObject().put("uris", array).toString();
                for (String suffix : new String[]{"/items", "/tracks"}) {
                    try {
                        JSONObject o = call("POST", "/playlists/" + enc(playlistId) + suffix, body);
                        invalidateUserCache();
                        if (cb != null) MAIN.post(() -> cb.ok(o));
                        return;
                    } catch (ApiError ae) { last = ae; if (ae.code == 429) break; }
                    catch (Exception e) { last = e; }
                }
            } catch (Exception e) { last = e; }
            int code = last instanceof ApiError ? ((ApiError) last).code : 0;
            String msg = last == null ? "" : String.valueOf(last.getMessage());
            if (cb != null) MAIN.post(() -> cb.err(code, msg));
        });
    }

    /** Removes a track URI from a Spotify playlist (2026 /items first, legacy /tracks fallback). */
    static void removeTrackFromPlaylist(String playlistId, String uri, Cb cb) {
        IO.execute(() -> {
            Exception last = null;
            try {
                JSONArray array = new JSONArray().put(new JSONObject().put("uri", uri));
                String bodyItems = new JSONObject().put("items", array).toString();
                String bodyTracks = new JSONObject().put("tracks", array).toString();
                String[][] tries = {
                        {"/items", bodyItems},
                        {"/items", bodyTracks},
                        {"/tracks", bodyTracks}
                };
                for (String[] t : tries) {
                    try {
                        JSONObject o = call("DELETE", "/playlists/" + enc(playlistId) + t[0], t[1]);
                        invalidateUserCache();
                        if (cb != null) MAIN.post(() -> cb.ok(o));
                        return;
                    } catch (ApiError ae) { last = ae; if (ae.code == 429) break; }
                    catch (Exception e) { last = e; }
                }
            } catch (Exception e) { last = e; }
            int code = last instanceof ApiError ? ((ApiError) last).code : 0;
            String msg = last == null ? "" : String.valueOf(last.getMessage());
            if (cb != null) MAIN.post(() -> cb.err(code, msg));
        });
    }

    /** Moves a single track inside a Spotify playlist (2026 /items first, legacy /tracks fallback). */
    static void reorderPlaylistTrack(String playlistId, int from, int insertBefore, Cb cb) {
        IO.execute(() -> {
            Exception last = null;
            try {
                String body = new JSONObject().put("range_start", from).put("insert_before", insertBefore).toString();
                for (String suffix : new String[]{"/items", "/tracks"}) {
                    try {
                        JSONObject o = call("PUT", "/playlists/" + enc(playlistId) + suffix, body);
                        invalidateUserCache();
                        if (cb != null) MAIN.post(() -> cb.ok(o));
                        return;
                    } catch (ApiError ae) { last = ae; if (ae.code == 429) break; }
                    catch (Exception e) { last = e; }
                }
            } catch (Exception e) { last = e; }
            int code = last instanceof ApiError ? ((ApiError) last).code : 0;
            String msg = last == null ? "" : String.valueOf(last.getMessage());
            if (cb != null) MAIN.post(() -> cb.err(code, msg));
        });
    }

    private static volatile int followEndpointMode; // 0 = unknown, 1 = /me/library/contains, 2 = /me/following/contains

    /** Checks whether the signed-in user follows the given artist ID (cached endpoint mode + FOLLOW_CACHE; aborts on 429). */
    static void isFollowingArtist(String artistId, java.util.function.Consumer<Boolean> cb) {
        if (artistId == null || artistId.isEmpty() || !loggedIn()) {
            if (cb != null) MAIN.post(() -> cb.accept(false));
            return;
        }
        Boolean cached = FOLLOW_CACHE.get(artistId);
        if (cached != null) {
            if (cb != null) MAIN.post(() -> cb.accept(cached));
            return;
        }
        if (isRateLimited()) {
            if (cb != null) MAIN.post(() -> cb.accept(false));
            return;
        }
        askFollowing(artistId, cb);
    }

    private static void askFollowing(String artistId, java.util.function.Consumer<Boolean> cb) {
        IO.execute(() -> {
            Boolean res = null;
            boolean rateHit = false;
            String p1 = "/me/library/contains?uris=" + enc("spotify:artist:" + artistId);
            String p2 = "/me/following/contains?type=artist&ids=" + enc(artistId);
            String[] order = followEndpointMode == 2 ? new String[]{p2}
                    : (followEndpointMode == 1 ? new String[]{p1} : new String[]{p1, p2});
            for (String p : order) {
                if (rateHit || isRateLimited()) break;
                try {
                    JSONObject o = call("GET", p, null);
                    JSONArray a = o == null ? null : o.optJSONArray("items");
                    if (a != null && a.length() > 0) {
                        followEndpointMode = p.startsWith("/me/library") ? 1 : 2;
                        res = a.optBoolean(0, false);
                        break;
                    }
                } catch (ApiError ae) {
                    if (ae.code == 429) rateHit = true;
                } catch (Exception ignored) {}
            }
            if (res != null) FOLLOW_CACHE.put(artistId, res);
            else res = FOLLOW_CACHE.getOrDefault(artistId, false);
            final boolean f = res;
            if (cb != null) MAIN.post(() -> cb.accept(f));
        });
    }

    /** Follows or unfollows an artist (2026 /me/library first; aborts immediately on 429). */
    static void setFollowArtist(String artistId, boolean follow, Cb cb) {
        if (artistId == null || artistId.isEmpty()) {
            if (cb != null) MAIN.post(() -> cb.err(400, "missing artist id"));
            return;
        }
        IO.execute(() -> {
            sendFollow(follow, artistId, cb);
        });
    }

    private static void sendFollow(boolean follow, String artistId, Spotify.Cb cb) {
        String method = follow ? "PUT" : "DELETE";
        Exception lastErr = null;
        String artistUri = "spotify:artist:" + artistId;
        try {
            followDone(artistId, follow, call(method, "/me/library?uris=" + enc(artistUri), null), cb);
            return;
        } catch (ApiError ae) {
            lastErr = ae;
            if (failIfRateLimited(ae, cb)) return;
        } catch (Exception e) {
            lastErr = e;
        }
        try {
            String body = new JSONObject().put("uris", new JSONArray().put(artistUri)).toString();
            followDone(artistId, follow, call(method, "/me/library", body), cb);
            return;
        } catch (ApiError ae) {
            if (failIfRateLimited(ae, cb)) return;
        } catch (Exception ignored) {}
        try {
            followDone(artistId, follow, call(method, "/me/following?type=artist&ids=" + enc(artistId), null), cb);
            return;
        } catch (Exception e2) {
            if (lastErr == null) lastErr = e2;
        }
        int code = lastErr instanceof ApiError ? ((ApiError) lastErr).code : 0;
        String msg = lastErr == null ? "" : String.valueOf(lastErr.getMessage());
        if (cb != null) MAIN.post(() -> cb.err(code, msg));
    }

    private static void followDone(String artistId, boolean follow, JSONObject answer, Spotify.Cb cb) {
        FOLLOW_CACHE.put(artistId, follow);
        invalidateUserCache();
        if (cb != null) MAIN.post(() -> cb.ok(answer));
    }

    private static boolean failIfRateLimited(ApiError ae, Spotify.Cb cb) {
        if (ae.code != 429) return false;
        if (cb != null) MAIN.post(() -> cb.err(429, String.valueOf(ae.getMessage())));
        return true;
    }

    /**
     * Fetches upcoming live/offline concerts for an artist via the public Bandsintown REST API
     * on a dedicated background pool so it never slows down Spotify API requests.
     */
    static void fetchArtistEvents(String artistName, java.util.function.Consumer<JSONArray> cb) {
        if (artistName == null || artistName.trim().isEmpty()) {
            if (cb != null) MAIN.post(() -> cb.accept(new JSONArray()));
            return;
        }
        EVENT_IO.execute(() -> {
            JSONArray out = new JSONArray();
            try {
                if (fixtures != null) {
                    JSONObject f = fixtures.apply("EVENTS " + artistName);
                    JSONArray fa = f == null ? null : f.optJSONArray("items");
                    if (fa != null) out = fa;
                } else {
                    String url = "https://rest.bandsintown.com/artists/" + enc(artistName.trim()) + "/events?app_id=prism_music";
                    HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
                    connection.setRequestMethod("GET");
                    connection.setConnectTimeout(4000);
                    connection.setReadTimeout(5000);
                    connection.setRequestProperty("Accept", "application/json");
                    int code = connection.getResponseCode();
                    if (code >= 200 && code < 300) {
                        String txt = read(connection.getInputStream()).trim();
                        if (txt.startsWith("[")) out = new JSONArray(txt);
                    }
                }
            } catch (Exception ignored) {}
            final JSONArray res = out;
            if (cb != null) MAIN.post(() -> cb.accept(res));
        });
    }

    // ---- helpers ----
    static String enc(String s) {
        try { return URLEncoder.encode(s == null ? "" : s, "UTF-8").replace("+", "%20"); } catch (Exception e) { return ""; }
    }

    static String read(InputStream in) throws Exception {
        if (in == null) return "";
        try (InputStream i = in) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = i.read(buf)) > 0) b.write(buf, 0, n);
            return b.toString("UTF-8");
        }
    }

    private static String random(int n) {
        String chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~";
        SecureRandom r = new SecureRandom();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) sb.append(chars.charAt(r.nextInt(chars.length())));
        return sb.toString();
    }

    private static String challenge(String verifier) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.encodeToString(d, Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // ---- JSON model helpers ----
    static String image(JSONObject json, int prefer) {
        if (json == null) return null;
        JSONArray imgs = json.optJSONArray("images");
        if ((imgs == null || imgs.length() == 0) && json.optJSONObject("album") != null) imgs = json.optJSONObject("album").optJSONArray("images");
        if (imgs == null || imgs.length() == 0) return null;
        // images are sorted widest first; pick the smallest that is >= prefer px
        String best = imgs.optJSONObject(0).optString("url", null);
        for (int i = 0; i < imgs.length(); i++) {
            JSONObject im = imgs.optJSONObject(i);
            if (im == null) continue;
            int w = im.optInt("width", 0);
            if (w == 0 || w >= prefer) best = im.optString("url", best);
        }
        return best;
    }

    static String artists(JSONObject track) {
        JSONArray a = track == null ? null : track.optJSONArray("artists");
        if (a == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < a.length(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(a.optJSONObject(i).optString("name"));
        }
        return sb.toString();
    }

    /** Playlist items moved from "track" to "item" in newer API responses; accept both. */
    static JSONObject itemTrack(JSONObject it) {
        if (it == null) return null;
        JSONObject t = it.optJSONObject("item");
        if (t == null) t = it.optJSONObject("track");
        if (t == null && "track".equals(it.optString("type"))) t = it;
        return t;
    }

    static int total(JSONObject playlist) {
        JSONObject t = playlist.optJSONObject("items");
        if (t == null) t = playlist.optJSONObject("tracks");
        return t == null ? -1 : t.optInt("total", -1);
    }

    static boolean isPremium() { return product == null || "premium".equals(product); }
}
