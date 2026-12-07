package com.oneuibook.prism;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.SystemClock;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Official TIDAL Developer Platform integration (OAuth 2.1 + PKCE + OpenAPI v2 JSON:API).
 * - User registers a free app at developer.tidal.com and enters its Client ID in Settings.
 * - Tokens are encrypted via Android Keystore (SecureVault), identical to Spotify.java.
 * - Playback is powered by TIDAL's official Web Player SDK inside a hidden WebView (TidalWeb).
 */
final class Tidal {
    private Tidal() {}

    static final String REDIRECT = "prismmusic://tidal-callback";
    static final String AUTH_URL = "https://login.tidal.com/authorize";
    static final String TOKEN_URL = "https://auth.tidal.com/v1/oauth2/token";
    static final String API = "https://openapi.tidal.com/v2";
    static final String SCOPES = "user.read collection.read collection.write playlists.read playlists.write "
            + "search.read playback recommendations.read entitlements.read";

    private static final String PREF_CLIENT_ID = "tidal_client_id";
    private static final String PREF_ACCESS = "tidal_access_token";
    private static final String PREF_REFRESH = "tidal_refresh_token";
    private static final String PREF_EXPIRES = "tidal_expires_at";
    private static final String PREF_PKCE_VER = "tidal_pkce_verifier";
    private static final String PREF_PKCE_STATE = "tidal_pkce_state";
    private static final String PREF_USER_ID = "tidal_user_id";
    private static final String PREF_USER_NAME = "tidal_user_name";
    private static final String PREF_COUNTRY = "tidal_country";

    static final ExecutorService IO = Executors.newFixedThreadPool(4);
    static Context app;
    static SharedPreferences prefs;

    static String userId = "";
    static String userName = "";
    static String country = "US";

    static final List<Player.Track> queue = new ArrayList<>();
    static final List<Player.Track> unshuffled = new ArrayList<>();
    static int index = -1;
    static final Map<String, String> TRACK_QUALITY = Collections.synchronizedMap(new HashMap<>());

    /** Test seam for Robolectric UI tests (returns mock shelves/tracks without network). */
    static java.util.function.Function<String, List<Widgets.Item>> testFixtures;

    static final class DetailData {
        String id = "";
        String type = "tidal_album"; // tidal_album / tidal_playlist / tidal_artist
        String title = "";
        String subtitle = "";
        String meta = "";
        String image = "";
        String artistId = "";
        final List<Widgets.Item> tracks = new ArrayList<>();
        final Map<String, List<Widgets.Item>> shelves = new LinkedHashMap<>();
    }

    static final class SearchBundle {
        Widgets.Item topResult;
        final List<Widgets.Item> tracks = new ArrayList<>();
        final List<Widgets.Item> albums = new ArrayList<>();
        final List<Widgets.Item> artists = new ArrayList<>();
        final List<Widgets.Item> playlists = new ArrayList<>();
        boolean isEmpty() {
            return topResult == null && tracks.isEmpty() && albums.isEmpty()
                    && artists.isEmpty() && playlists.isEmpty();
        }
    }

    static void init(Context c, SharedPreferences p) {
        if (c != null) app = c.getApplicationContext();
        prefs = p;
        if (p == null) return;
        userId = p.getString(PREF_USER_ID, "");
        userName = p.getString(PREF_USER_NAME, "");
        String cc = p.getString(PREF_COUNTRY, "");
        country = cc == null || cc.isEmpty() ? defaultCountry() : cc;
    }

    private static String defaultCountry() {
        String c = Locale.getDefault().getCountry();
        return (c != null && c.length() == 2) ? c.toUpperCase(Locale.US) : "US";
    }

    static SharedPreferences prefs() {
        if (prefs == null && app != null) prefs = MainActivity.prefs(app);
        return prefs;
    }

    static String clientId() {
        SharedPreferences p = prefs();
        return p == null ? "" : p.getString(PREF_CLIENT_ID, "").trim();
    }

    static void setClientId(Context c, String id) {
        SharedPreferences p = c != null ? MainActivity.prefs(c) : prefs();
        if (p == null) return;
        String clean = id == null ? "" : id.trim().replaceAll("[^A-Za-z0-9._-]", "");
        p.edit().putString(PREF_CLIENT_ID, clean).apply();
    }

    static boolean configured() { return clientId().length() >= 4; }

    static boolean loggedIn() {
        SharedPreferences p = prefs();
        return p != null && (SecureVault.has(p, PREF_REFRESH) || SecureVault.has(p, PREF_ACCESS));
    }

    static String userId() {
        if (userId != null && !userId.isEmpty()) return userId;
        SharedPreferences p = prefs();
        return p == null ? "" : p.getString(PREF_USER_ID, "");
    }

    static String accountLabel(Context c) {
        if (userName != null && !userName.isEmpty()) return userName;
        SharedPreferences p = c != null ? MainActivity.prefs(c) : prefs();
        if (p != null) {
            String u = p.getString(PREF_USER_NAME, "");
            if (!u.isEmpty()) return u;
        }
        return c != null ? c.getString(R.string.connected) : "Connected";
    }

    static boolean isTidal(Player.Track t) {
        return t != null && t.uri != null && t.uri.startsWith("tidal:");
    }

    static String trackIdOf(String uriOrId) {
        if (uriOrId == null) return "";
        if (uriOrId.startsWith("tidal:track:")) return uriOrId.substring(12);
        if (uriOrId.startsWith("tidal:")) return uriOrId.substring(6);
        return uriOrId;
    }

    static boolean isAllowedApiUrl(String url) {
        return url != null && url.startsWith("https://openapi.tidal.com/");
    }

    static String buildAuthorizeUrl(String clientId, String state, String verifier) {
        return AUTH_URL + "?response_type=code"
                + "&client_id=" + enc(clientId)
                + "&redirect_uri=" + enc(REDIRECT)
                + "&scope=" + enc(SCOPES)
                + "&state=" + enc(state)
                + "&code_challenge_method=S256"
                + "&code_challenge=" + enc(challenge(verifier));
    }

    static void login(Activity a) {
        if (a == null || !configured()) return;
        SharedPreferences p = MainActivity.prefs(a);
        prefs = p;
        String verifier = random(64);
        String state = random(20);
        SecureVault.put(p, PREF_PKCE_VER, verifier);
        p.edit().putString(PREF_PKCE_STATE, state).apply();
        String url = buildAuthorizeUrl(clientId(), state, verifier);
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        a.startActivity(i);
    }

    static void logout() {
        SharedPreferences p = prefs();
        if (p != null) {
            SecureVault.remove(p, PREF_ACCESS);
            SecureVault.remove(p, PREF_REFRESH);
            SecureVault.remove(p, PREF_PKCE_VER);
            p.edit().remove(PREF_EXPIRES).remove(PREF_PKCE_STATE)
                    .remove(PREF_USER_ID).remove(PREF_USER_NAME).remove(PREF_COUNTRY).apply();
        }
        userId = "";
        userName = "";
        stopForOther();
        TidalWeb.stop();
    }

    static void handleRedirect(Uri uri, Runnable done, Consumer<String> fail) {
        SharedPreferences p = prefs();
        if (p == null) { if (fail != null) fail.accept("not initialized"); return; }
        String err = uri.getQueryParameter("error");
        String expectedState = p.getString(PREF_PKCE_STATE, null);
        String verifier = SecureVault.get(p, PREF_PKCE_VER);
        SecureVault.remove(p, PREF_PKCE_VER);
        p.edit().remove(PREF_PKCE_STATE).apply();
        if (err != null && !err.isEmpty()) {
            if (fail != null) fail.accept(err);
            return;
        }
        String code = uri.getQueryParameter("code");
        String state = uri.getQueryParameter("state");
        if (code == null || code.isEmpty() || state == null || verifier == null || verifier.isEmpty()
                || !Spotify.constantTimeEquals(state, expectedState)) {
            if (fail != null) fail.accept("state mismatch");
            return;
        }
        final String fv = verifier;
        IO.execute(() -> {
            try {
                String body = "grant_type=authorization_code"
                        + "&client_id=" + enc(clientId())
                        + "&code=" + enc(code)
                        + "&redirect_uri=" + enc(REDIRECT)
                        + "&code_verifier=" + enc(fv);
                JSONObject tok = tokenRequest(body);
                storeToken(tok);
                loadProfileSync();
                if (done != null) Spotify.MAIN.post(done);
            } catch (Exception e) {
                String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                if (fail != null) Spotify.MAIN.post(() -> fail.accept(msg));
            }
        });
    }

    private static JSONObject tokenRequest(String form) throws Exception {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(TOKEN_URL).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setRequestMethod("POST");
            c.setConnectTimeout(15000);
            c.setReadTimeout(20000);
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            try (OutputStream o = c.getOutputStream()) { o.write(form.getBytes(StandardCharsets.UTF_8)); }
            int code = c.getResponseCode();
            String text = readStream(code >= 400 ? c.getErrorStream() : c.getInputStream());
            if (code >= 400) {
                String reason = "";
                try {
                    JSONObject j = new JSONObject(text);
                    reason = j.optString("error_description", j.optString("error", ""));
                } catch (Exception ignored) {}
                throw new IllegalStateException("TIDAL token " + code + (reason.isEmpty() ? "" : ": " + reason));
            }
            return new JSONObject(text);
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private static void storeToken(JSONObject t) {
        SharedPreferences p = prefs();
        if (p == null || t == null) return;
        String at = t.optString("access_token");
        if (!at.isEmpty()) SecureVault.put(p, PREF_ACCESS, at);
        String rt = t.optString("refresh_token");
        if (!rt.isEmpty()) SecureVault.put(p, PREF_REFRESH, rt);
        long expSec = t.optLong("expires_in", 3600L);
        p.edit().putLong(PREF_EXPIRES, System.currentTimeMillis() + Math.max(60L, expSec - 60L) * 1000L).apply();
        JSONObject usr = t.optJSONObject("user");
        if (usr != null) {
            String uid = usr.optString("userId", usr.optString("id", ""));
            String un = usr.optString("username", usr.optString("email", ""));
            String cc = usr.optString("countryCode", "");
            if (!uid.isEmpty()) { userId = uid; p.edit().putString(PREF_USER_ID, uid).apply(); }
            if (!un.isEmpty()) { userName = un; p.edit().putString(PREF_USER_NAME, un).apply(); }
            if (cc.length() == 2) { country = cc.toUpperCase(Locale.US); p.edit().putString(PREF_COUNTRY, country).apply(); }
        }
    }

    static synchronized String validAccessTokenSync() throws Exception {
        SharedPreferences p = prefs();
        if (p == null) throw new IllegalStateException("Not initialized");
        String at = SecureVault.get(p, PREF_ACCESS);
        long exp = p.getLong(PREF_EXPIRES, 0L);
        if (at != null && !at.isEmpty() && System.currentTimeMillis() < exp) return at;
        String rt = SecureVault.get(p, PREF_REFRESH);
        if (rt == null || rt.isEmpty()) {
            if (at != null && !at.isEmpty()) return at;
            throw new IllegalStateException("TIDAL login required");
        }
        String body = "grant_type=refresh_token&refresh_token=" + enc(rt) + "&client_id=" + enc(clientId());
        JSONObject tok = tokenRequest(body);
        storeToken(tok);
        String fresh = SecureVault.get(p, PREF_ACCESS);
        if (fresh == null || fresh.isEmpty()) throw new IllegalStateException("No access token");
        return fresh;
    }

    static long tokenExpiresAt() {
        SharedPreferences p = prefs();
        return p == null ? 0L : p.getLong(PREF_EXPIRES, 0L);
    }

    static JSONObject apiSync(String method, String pathAndQuery, String jsonBody) throws Exception {
        String url = pathAndQuery.startsWith("https://") ? pathAndQuery : (API + pathAndQuery);
        if (!isAllowedApiUrl(url)) throw new IllegalArgumentException("Disallowed TIDAL URL");
        String tok = validAccessTokenSync();
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setRequestMethod(method);
            c.setConnectTimeout(14000);
            c.setReadTimeout(20000);
            c.setRequestProperty("Authorization", "Bearer " + tok);
            c.setRequestProperty("Accept", "application/vnd.api+json");
            if (jsonBody != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/vnd.api+json");
                try (OutputStream o = c.getOutputStream()) { o.write(jsonBody.getBytes(StandardCharsets.UTF_8)); }
            }
            int code = c.getResponseCode();
            if (code == 204) return new JSONObject();
            String text = readStream(code >= 400 ? c.getErrorStream() : c.getInputStream());
            if (code >= 400) throw new IllegalStateException("TIDAL API " + code + ": " + text);
            if (text.trim().isEmpty()) return new JSONObject();
            return new JSONObject(text);
        } finally {
            if (c != null) c.disconnect();
        }
    }

    static void loadProfileSync() {
        try {
            JSONObject res = apiSync("GET", "/users/me", null);
            JSONObject data = res.optJSONObject("data");
            if (data != null) {
                String uid = data.optString("id", "");
                JSONObject attr = data.optJSONObject("attributes");
                String un = attr == null ? "" : attr.optString("username", attr.optString("email", ""));
                String cc = attr == null ? "" : attr.optString("country", attr.optString("countryCode", ""));
                SharedPreferences p = prefs();
                if (!uid.isEmpty()) { userId = uid; if (p != null) p.edit().putString(PREF_USER_ID, uid).apply(); }
                if (!un.isEmpty()) { userName = un; if (p != null) p.edit().putString(PREF_USER_NAME, un).apply(); }
                if (cc.length() == 2) { country = cc.toUpperCase(Locale.US); if (p != null) p.edit().putString(PREF_COUNTRY, country).apply(); }
            }
        } catch (Throwable ignored) {}
    }

    static void loadProfile(Runnable done) {
        if (!loggedIn()) { if (done != null) done.run(); return; }
        IO.execute(() -> {
            loadProfileSync();
            if (done != null) Spotify.MAIN.post(done);
        });
    }

    // ================================================================ JSON:API v2 Parsers

    private static final Pattern ISO_DUR = Pattern.compile("PT(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+(?:\\.\\d+)?)S)?");

    static long parseIsoDurationMs(String iso) {
        if (iso == null || iso.isEmpty()) return 0L;
        Matcher m = ISO_DUR.matcher(iso.trim().toUpperCase(Locale.US));
        if (!m.matches()) {
            try { return Long.parseLong(iso.trim()) * 1000L; } catch (Throwable ignored) { return 0L; }
        }
        long h = m.group(1) == null ? 0L : Long.parseLong(m.group(1));
        long min = m.group(2) == null ? 0L : Long.parseLong(m.group(2));
        double sec = m.group(3) == null ? 0.0 : Double.parseDouble(m.group(3));
        return (long) ((h * 3600L + min * 60L) * 1000L + sec * 1000.0);
    }

    static Map<String, JSONObject> indexIncluded(JSONObject doc) {
        Map<String, JSONObject> map = new HashMap<>();
        if (doc == null) return map;
        JSONArray inc = doc.optJSONArray("included");
        if (inc == null) return map;
        for (int i = 0; i < inc.length(); i++) {
            JSONObject o = inc.optJSONObject(i);
            if (o == null) continue;
            String t = o.optString("type");
            String id = o.optString("id");
            if (!t.isEmpty() && !id.isEmpty()) map.put(t + ":" + id, o);
        }
        return map;
    }

    static String resolveArtwork(JSONObject res, Map<String, JSONObject> inc, int targetPx) {
        if (res == null) return "";
        JSONObject attr = res.optJSONObject("attributes");
        if (attr != null) {
            String direct = pickImageLinks(attr.optJSONArray("imageLinks"), targetPx);
            if (!direct.isEmpty()) return direct;
            String files = pickArtworkFiles(attr.optJSONArray("files"), targetPx);
            if (!files.isEmpty()) return files;
        }
        JSONObject rels = res.optJSONObject("relationships");
        if (rels != null && inc != null) {
            String[] relKeys = {"coverArt", "profileArt", "artworks"};
            for (String rk : relKeys) {
                JSONObject r = rels.optJSONObject(rk);
                if (r == null) continue;
                Object d = r.opt("data");
                if (d instanceof JSONObject) {
                    JSONObject artObj = inc.get(((JSONObject) d).optString("type") + ":" + ((JSONObject) d).optString("id"));
                    String u = resolveArtwork(artObj, null, targetPx);
                    if (!u.isEmpty()) return u;
                } else if (d instanceof JSONArray) {
                    JSONArray arr = (JSONArray) d;
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject ref = arr.optJSONObject(i);
                        if (ref == null) continue;
                        JSONObject artObj = inc.get(ref.optString("type") + ":" + ref.optString("id"));
                        String u = resolveArtwork(artObj, null, targetPx);
                        if (!u.isEmpty()) return u;
                    }
                }
            }
        }
        return "";
    }

    private static String pickImageLinks(JSONArray links, int targetPx) {
        if (links == null || links.length() == 0) return "";
        String best = "";
        int bestDiff = Integer.MAX_VALUE;
        for (int i = 0; i < links.length(); i++) {
            JSONObject l = links.optJSONObject(i);
            if (l == null) continue;
            String href = l.optString("href", "");
            if (!href.startsWith("https://")) continue;
            JSONObject meta = l.optJSONObject("meta");
            int w = meta == null ? 640 : meta.optInt("width", 640);
            int diff = Math.abs(w - targetPx);
            if (best.isEmpty() || diff < bestDiff) { best = href; bestDiff = diff; }
        }
        return best;
    }

    private static String pickArtworkFiles(JSONArray files, int targetPx) {
        if (files == null || files.length() == 0) return "";
        String best = "";
        int bestDiff = Integer.MAX_VALUE;
        for (int i = 0; i < files.length(); i++) {
            JSONObject f = files.optJSONObject(i);
            if (f == null) continue;
            String href = f.optString("href", "");
            if (!href.startsWith("https://")) continue;
            JSONObject meta = f.optJSONObject("meta");
            int w = meta == null ? 640 : meta.optInt("width", 640);
            int diff = Math.abs(w - targetPx);
            if (best.isEmpty() || diff < bestDiff) { best = href; bestDiff = diff; }
        }
        return best;
    }

    private static List<JSONObject> relatedResources(JSONObject res, String relName, Map<String, JSONObject> inc) {
        List<JSONObject> out = new ArrayList<>();
        if (res == null || inc == null) return out;
        JSONObject rels = res.optJSONObject("relationships");
        JSONObject rel = rels == null ? null : rels.optJSONObject(relName);
        if (rel == null) return out;
        Object d = rel.opt("data");
        if (d instanceof JSONObject) {
            JSONObject ref = (JSONObject) d;
            JSONObject hit = inc.get(ref.optString("type") + ":" + ref.optString("id"));
            if (hit != null) out.add(hit);
        } else if (d instanceof JSONArray) {
            JSONArray arr = (JSONArray) d;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject ref = arr.optJSONObject(i);
                if (ref == null) continue;
                JSONObject hit = inc.get(ref.optString("type") + ":" + ref.optString("id"));
                if (hit != null) out.add(hit);
            }
        }
        return out;
    }

    static String qualityBadgeFromTags(JSONArray mediaTags) {
        if (mediaTags == null) return "";
        boolean hiRes = false, lossless = false, atmos = false;
        for (int i = 0; i < mediaTags.length(); i++) {
            String tag = mediaTags.optString(i, "").toUpperCase(Locale.US);
            if (tag.contains("HIRES_LOSSLESS") || tag.contains("HI_RES")) hiRes = true;
            else if (tag.contains("LOSSLESS")) lossless = true;
            else if (tag.contains("DOLBY_ATMOS")) atmos = true;
        }
        if (hiRes) return "TIDAL MAX · Hi-Res FLAC";
        if (atmos) return "TIDAL · Dolby Atmos";
        if (lossless) return "TIDAL · FLAC 16-bit";
        return "";
    }

    static Widgets.Item parseTrackItem(JSONObject tr, Map<String, JSONObject> inc) {
        if (tr == null) return null;
        String id = tr.optString("id", "");
        JSONObject attr = tr.optJSONObject("attributes");
        if (id.isEmpty() || attr == null) return null;
        String title = attr.optString("title", "").trim();
        if (title.isEmpty()) return null;
        String version = attr.optString("version", "").trim();
        if (!version.isEmpty() && !title.toLowerCase(Locale.US).contains(version.toLowerCase(Locale.US))) {
            title = title + " (" + version + ")";
        }
        List<JSONObject> artists = relatedResources(tr, "artists", inc);
        StringBuilder artNames = new StringBuilder();
        String firstArtistId = "";
        for (JSONObject a : artists) {
            JSONObject aa = a.optJSONObject("attributes");
            String nm = aa == null ? "" : aa.optString("name", "");
            if (!nm.isEmpty()) {
                if (artNames.length() > 0) artNames.append(", ");
                artNames.append(nm);
            }
            if (firstArtistId.isEmpty()) firstArtistId = a.optString("id", "");
        }
        List<JSONObject> albums = relatedResources(tr, "albums", inc);
        String albumTitle = "", albumId = "", art = "", artSm = "";
        if (!albums.isEmpty()) {
            JSONObject al = albums.get(0);
            albumId = al.optString("id", "");
            JSONObject ala = al.optJSONObject("attributes");
            albumTitle = ala == null ? "" : ala.optString("title", "");
            art = resolveArtwork(al, inc, 640);
            artSm = resolveArtwork(al, inc, 160);
        }
        if (art.isEmpty()) {
            art = resolveArtwork(tr, inc, 640);
            artSm = resolveArtwork(tr, inc, 160);
        }
        String qBadge = qualityBadgeFromTags(attr.optJSONArray("mediaTags"));
        if (!qBadge.isEmpty()) TRACK_QUALITY.put("tidal:" + id, qBadge);

        Player.Track pt = new Player.Track();
        pt.id = "tidal:" + id;
        pt.uri = "tidal:track:" + id;
        pt.name = title;
        pt.artist = artNames.length() > 0 ? artNames.toString() : "TIDAL";
        pt.album = albumTitle;
        pt.albumUri = albumId.isEmpty() ? null : ("tidal:album:" + albumId);
        pt.artistUri = firstArtistId.isEmpty() ? null : ("tidal:artist:" + firstArtistId);
        pt.art = art;
        pt.artSmall = artSm.isEmpty() ? art : artSm;
        pt.duration = parseIsoDurationMs(attr.optString("duration", ""));

        Widgets.Item it = new Widgets.Item();
        it.type = "tidal_track";
        it.id = pt.id;
        it.uri = pt.uri;
        it.title = pt.name;
        it.subtitle = pt.artist;
        it.caption = qBadge;
        it.image = pt.art;
        it.track = pt;
        return it;
    }

    static Widgets.Item parseAlbumItem(JSONObject al, Map<String, JSONObject> inc) {
        if (al == null) return null;
        String id = al.optString("id", "");
        JSONObject attr = al.optJSONObject("attributes");
        if (id.isEmpty() || attr == null) return null;
        String title = attr.optString("title", "").trim();
        if (title.isEmpty()) return null;
        List<JSONObject> artists = relatedResources(al, "artists", inc);
        StringBuilder artNames = new StringBuilder();
        for (JSONObject a : artists) {
            JSONObject aa = a.optJSONObject("attributes");
            String nm = aa == null ? "" : aa.optString("name", "");
            if (!nm.isEmpty()) {
                if (artNames.length() > 0) artNames.append(", ");
                artNames.append(nm);
            }
        }
        Widgets.Item it = new Widgets.Item();
        it.type = "tidal_album";
        it.id = id;
        it.uri = "tidal:album:" + id;
        it.title = title;
        it.subtitle = artNames.length() > 0 ? artNames.toString() : attr.optString("releaseDate", "");
        it.image = resolveArtwork(al, inc, 640);
        return it;
    }

    static Widgets.Item parseArtistItem(JSONObject ar, Map<String, JSONObject> inc) {
        if (ar == null) return null;
        String id = ar.optString("id", "");
        JSONObject attr = ar.optJSONObject("attributes");
        if (id.isEmpty() || attr == null) return null;
        String name = attr.optString("name", "").trim();
        if (name.isEmpty()) return null;
        Widgets.Item it = new Widgets.Item();
        it.type = "tidal_artist";
        it.id = id;
        it.uri = "tidal:artist:" + id;
        it.title = name;
        it.subtitle = "TIDAL";
        it.image = resolveArtwork(ar, inc, 480);
        return it;
    }

    static Widgets.Item parsePlaylistItem(JSONObject pl, Map<String, JSONObject> inc) {
        if (pl == null) return null;
        String id = pl.optString("id", "");
        JSONObject attr = pl.optJSONObject("attributes");
        if (id.isEmpty() || attr == null) return null;
        String name = attr.optString("name", "").trim();
        if (name.isEmpty()) return null;
        Widgets.Item it = new Widgets.Item();
        it.type = "tidal_playlist";
        it.id = id;
        it.uri = "tidal:playlist:" + id;
        it.title = name;
        int n = attr.optInt("numberOfItems", 0);
        it.subtitle = n > 0 ? (n + " tracks") : attr.optString("description", "");
        it.image = resolveArtwork(pl, inc, 640);
        return it;
    }

    // ================================================================ High-Level API Queries

    static SearchBundle parseSearchResponse(JSONObject res) {
        SearchBundle b = new SearchBundle();
        if (res == null) return b;
        Map<String, JSONObject> inc = indexIncluded(res);
        JSONObject data = res.optJSONObject("data");
        if (data != null) {
            for (JSONObject tr : relatedResources(data, "tracks", inc)) {
                Widgets.Item it = parseTrackItem(tr, inc);
                if (it != null) b.tracks.add(it);
            }
            for (JSONObject al : relatedResources(data, "albums", inc)) {
                Widgets.Item it = parseAlbumItem(al, inc);
                if (it != null) b.albums.add(it);
            }
            for (JSONObject ar : relatedResources(data, "artists", inc)) {
                Widgets.Item it = parseArtistItem(ar, inc);
                if (it != null) b.artists.add(it);
            }
            for (JSONObject pl : relatedResources(data, "playlists", inc)) {
                Widgets.Item it = parsePlaylistItem(pl, inc);
                if (it != null) b.playlists.add(it);
            }
            List<JSONObject> hits = relatedResources(data, "topHits", inc);
            if (!hits.isEmpty()) {
                JSONObject h = hits.get(0);
                String t = h.optString("type");
                if ("tracks".equals(t)) b.topResult = parseTrackItem(h, inc);
                else if ("albums".equals(t)) b.topResult = parseAlbumItem(h, inc);
                else if ("artists".equals(t)) b.topResult = parseArtistItem(h, inc);
                else if ("playlists".equals(t)) b.topResult = parsePlaylistItem(h, inc);
            }
        }
        return b;
    }

    static void search(String query, Consumer<SearchBundle> cb) {
        if (testFixtures != null) {
            SearchBundle b = new SearchBundle();
            List<Widgets.Item> fix = testFixtures.apply("search:" + query);
            if (fix != null) b.tracks.addAll(fix);
            Spotify.MAIN.post(() -> cb.accept(b));
            return;
        }
        if (query == null || query.trim().isEmpty() || !loggedIn()) {
            Spotify.MAIN.post(() -> cb.accept(new SearchBundle()));
            return;
        }
        IO.execute(() -> {
            SearchBundle b = new SearchBundle();
            try {
                String path = "/searchResults/" + encPath(query.trim())
                        + "?countryCode=" + enc(country)
                        + "&include=topHits,tracks,albums,artists,playlists";
                JSONObject res = apiSync("GET", path, null);
                b = parseSearchResponse(res);
                hydrateTrackArtworkSync(b.tracks);
                hydrateAlbumArtworkSync(b.albums);
            } catch (Throwable ignored) {}
            final SearchBundle out = b;
            Spotify.MAIN.post(() -> cb.accept(out));
        });
    }

    private static void hydrateTrackArtworkSync(List<Widgets.Item> tracks) {
        if (tracks == null || tracks.isEmpty()) return;
        StringBuilder ids = new StringBuilder();
        int count = 0;
        for (Widgets.Item it : tracks) {
            if (it == null || (it.image != null && !it.image.isEmpty() && !"TIDAL".equals(it.subtitle))) continue;
            String raw = trackIdOf(it.uri != null ? it.uri : it.id);
            if (raw.isEmpty()) continue;
            if (count > 0) ids.append(',');
            ids.append(raw);
            if (++count >= 20) break;
        }
        if (count == 0) return;
        try {
            JSONObject res = apiSync("GET", "/tracks?countryCode=" + enc(country)
                    + "&filter[id]=" + enc(ids.toString()) + "&include=artists,albums,albums.coverArt", null);
            Map<String, JSONObject> inc = indexIncluded(res);
            JSONArray data = res.optJSONArray("data");
            if (data == null) return;
            Map<String, Widgets.Item> hydrated = new HashMap<>();
            for (int i = 0; i < data.length(); i++) {
                Widgets.Item hi = parseTrackItem(data.optJSONObject(i), inc);
                if (hi != null) hydrated.put(hi.id, hi);
            }
            for (int i = 0; i < tracks.size(); i++) {
                Widgets.Item orig = tracks.get(i);
                Widgets.Item hi = orig == null ? null : hydrated.get(orig.id);
                if (hi != null) tracks.set(i, hi);
            }
        } catch (Throwable ignored) {}
    }

    private static void hydrateAlbumArtworkSync(List<Widgets.Item> albums) {
        if (albums == null || albums.isEmpty()) return;
        StringBuilder ids = new StringBuilder();
        int count = 0;
        for (Widgets.Item it : albums) {
            if (it == null || (it.image != null && !it.image.isEmpty())) continue;
            if (it.id == null || it.id.isEmpty()) continue;
            if (count > 0) ids.append(',');
            ids.append(it.id);
            if (++count >= 20) break;
        }
        if (count == 0) return;
        try {
            JSONObject res = apiSync("GET", "/albums?countryCode=" + enc(country)
                    + "&filter[id]=" + enc(ids.toString()) + "&include=artists,coverArt", null);
            Map<String, JSONObject> inc = indexIncluded(res);
            JSONArray data = res.optJSONArray("data");
            if (data == null) return;
            Map<String, Widgets.Item> hydrated = new HashMap<>();
            for (int i = 0; i < data.length(); i++) {
                Widgets.Item hi = parseAlbumItem(data.optJSONObject(i), inc);
                if (hi != null) hydrated.put(hi.id, hi);
            }
            for (int i = 0; i < albums.size(); i++) {
                Widgets.Item orig = albums.get(i);
                Widgets.Item hi = orig == null ? null : hydrated.get(orig.id);
                if (hi != null) albums.set(i, hi);
            }
        } catch (Throwable ignored) {}
    }

    static void fetchHome(Consumer<Map<String, List<Widgets.Item>>> cb) {
        if (testFixtures != null) {
            Map<String, List<Widgets.Item>> m = new LinkedHashMap<>();
            List<Widgets.Item> fix = testFixtures.apply("home");
            if (fix != null && !fix.isEmpty()) m.put("TIDAL", fix);
            Spotify.MAIN.post(() -> cb.accept(m));
            return;
        }
        if (!loggedIn()) {
            Spotify.MAIN.post(() -> cb.accept(Collections.emptyMap()));
            return;
        }
        IO.execute(() -> {
            Map<String, List<Widgets.Item>> out = new LinkedHashMap<>();
            if (userId().isEmpty()) loadProfileSync();
            String uid = userId();
            if (!uid.isEmpty()) {
                List<Widgets.Item> favTracks = fetchCollectionSync(uid, "tracks");
                if (!favTracks.isEmpty()) out.put("tracks", favTracks);
                List<Widgets.Item> favAlbums = fetchCollectionSync(uid, "albums");
                if (!favAlbums.isEmpty()) out.put("albums", favAlbums);
                List<Widgets.Item> myPls = fetchUserPlaylistsSync(uid);
                if (!myPls.isEmpty()) out.put("playlists", myPls);
                List<Widgets.Item> favArtists = fetchCollectionSync(uid, "artists");
                if (!favArtists.isEmpty()) out.put("artists", favArtists);
            }
            if (out.isEmpty()) {
                // Graceful fallback to popular catalog tracks/albums when user collection scopes are restricted
                try {
                    JSONObject res = apiSync("GET", "/searchResults/" + encPath("top hits")
                            + "?countryCode=" + enc(country) + "&include=tracks,albums,playlists", null);
                    SearchBundle sb = parseSearchResponse(res);
                    hydrateTrackArtworkSync(sb.tracks);
                    hydrateAlbumArtworkSync(sb.albums);
                    if (!sb.tracks.isEmpty()) out.put("tracks", sb.tracks);
                    if (!sb.albums.isEmpty()) out.put("albums", sb.albums);
                    if (!sb.playlists.isEmpty()) out.put("playlists", sb.playlists);
                } catch (Throwable ignored) {}
            }
            Spotify.MAIN.post(() -> cb.accept(out));
        });
    }

    static List<Widgets.Item> fetchCollectionSync(String uid, String kind) {
        List<Widgets.Item> list = new ArrayList<>();
        if (uid == null || uid.isEmpty()) return list;
        try {
            String incParam = "tracks".equals(kind) ? "tracks,tracks.artists,tracks.albums,tracks.albums.coverArt"
                    : "albums".equals(kind) ? "albums,albums.artists,albums.coverArt"
                    : "artists".equals(kind) ? "artists,artists.profileArt"
                    : "playlists,playlists.coverArt";
            String nextPath = "/userCollections/" + encPath(uid) + "/relationships/" + kind
                    + "?countryCode=" + enc(country) + "&include=" + enc(incParam);
            java.util.Set<String> seenNext = new java.util.HashSet<>();
            for (int page = 0; page < 20 && nextPath != null && !nextPath.isEmpty() && list.size() < 1500 && seenNext.add(nextPath); page++) {
                JSONObject res = apiSync("GET", nextPath, null);
                Map<String, JSONObject> inc = indexIncluded(res);
                JSONArray data = res.optJSONArray("data");
                int before = list.size();
                if (data != null) {
                    for (int i = 0; i < data.length(); i++) {
                        JSONObject ref = data.optJSONObject(i);
                        if (ref == null) continue;
                        JSONObject obj = inc.get(ref.optString("type") + ":" + ref.optString("id"));
                        if (obj == null) continue;
                        Widgets.Item it = "tracks".equals(kind) ? parseTrackItem(obj, inc)
                                : "albums".equals(kind) ? parseAlbumItem(obj, inc)
                                : "artists".equals(kind) ? parseArtistItem(obj, inc)
                                : parsePlaylistItem(obj, inc);
                        if (it != null) list.add(it);
                    }
                }
                if (list.size() == before) break;
                JSONObject links = res.optJSONObject("links");
                String nxt = links == null ? "" : links.optString("next", "");
                nextPath = nxt.isEmpty() || "null".equals(nxt) ? null : (nxt.startsWith("http") || nxt.startsWith("/") ? nxt : ("/" + nxt));
            }
        } catch (Throwable ignored) {}
        return list;
    }

    static List<Widgets.Item> fetchUserPlaylistsSync(String uid) {
        List<Widgets.Item> list = new ArrayList<>();
        if (uid == null || uid.isEmpty()) return list;
        try {
            String nextPath = "/playlists?countryCode=" + enc(country)
                    + "&filter[owners.id]=" + enc(uid) + "&include=coverArt";
            java.util.Set<String> seenNext = new java.util.HashSet<>();
            for (int page = 0; page < 10 && nextPath != null && !nextPath.isEmpty() && list.size() < 500 && seenNext.add(nextPath); page++) {
                JSONObject res = apiSync("GET", nextPath, null);
                Map<String, JSONObject> inc = indexIncluded(res);
                JSONArray data = res.optJSONArray("data");
                int before = list.size();
                if (data != null) {
                    for (int i = 0; i < data.length(); i++) {
                        Widgets.Item it = parsePlaylistItem(data.optJSONObject(i), inc);
                        if (it != null) list.add(it);
                    }
                }
                if (list.size() == before) break;
                JSONObject links = res.optJSONObject("links");
                String nxt = links == null ? "" : links.optString("next", "");
                nextPath = nxt.isEmpty() || "null".equals(nxt) ? null : (nxt.startsWith("http") || nxt.startsWith("/") ? nxt : ("/" + nxt));
            }
        } catch (Throwable ignored) {}
        return list;
    }

    static void fetchCollection(String kind, Consumer<List<Widgets.Item>> cb) {
        if (testFixtures != null) {
            List<Widgets.Item> fix = testFixtures.apply("col:" + kind);
            Spotify.MAIN.post(() -> cb.accept(fix == null ? Collections.emptyList() : fix));
            return;
        }
        if (!loggedIn()) { Spotify.MAIN.post(() -> cb.accept(Collections.emptyList())); return; }
        IO.execute(() -> {
            if (userId().isEmpty()) loadProfileSync();
            List<Widgets.Item> res = "playlists".equals(kind)
                    ? fetchUserPlaylistsSync(userId())
                    : fetchCollectionSync(userId(), kind);
            Spotify.MAIN.post(() -> cb.accept(res));
        });
    }

    static void fetchDetail(String type, String id, Consumer<DetailData> cb) {
        if (!loggedIn() || id == null || id.isEmpty()) {
            Spotify.MAIN.post(() -> cb.accept(new DetailData()));
            return;
        }
        IO.execute(() -> {
            DetailData d = new DetailData();
            d.id = id;
            d.type = type;
            try {
                if ("tidal_album".equals(type)) {
                    JSONObject res = apiSync("GET", "/albums/" + encPath(id) + "?countryCode=" + enc(country)
                            + "&include=artists,coverArt,items", null);
                    Map<String, JSONObject> inc = indexIncluded(res);
                    JSONObject data = res.optJSONObject("data");
                    if (data != null) {
                        Widgets.Item meta = parseAlbumItem(data, inc);
                        if (meta != null) {
                            d.title = meta.title;
                            d.subtitle = meta.subtitle;
                            d.image = meta.image;
                        }
                        JSONObject attr = data.optJSONObject("attributes");
                        if (attr != null) {
                            String rd = attr.optString("releaseDate", "");
                            int n = attr.optInt("numberOfItems", 0);
                            d.meta = (rd.length() >= 4 ? rd.substring(0, 4) : rd) + (n > 0 ? (" · " + n + " tracks") : "");
                        }
                        for (JSONObject tr : relatedResources(data, "items", inc)) {
                            Widgets.Item ti = parseTrackItem(tr, inc);
                            if (ti != null) {
                                if (ti.image == null || ti.image.isEmpty()) {
                                    ti.image = d.image;
                                    if (ti.track != null) { ti.track.art = d.image; ti.track.artSmall = d.image; }
                                }
                                d.tracks.add(ti);
                            }
                        }
                    }
                    if (d.tracks.isEmpty()) {
                        JSONObject itRes = apiSync("GET", "/albums/" + encPath(id) + "/relationships/items?countryCode=" + enc(country)
                                + "&include=items", null);
                        Map<String, JSONObject> inc2 = indexIncluded(itRes);
                        JSONArray arr = itRes.optJSONArray("data");
                        if (arr != null) {
                            for (int i = 0; i < arr.length(); i++) {
                                JSONObject ref = arr.optJSONObject(i);
                                JSONObject tr = ref == null ? null : inc2.get(ref.optString("type") + ":" + ref.optString("id"));
                                Widgets.Item ti = parseTrackItem(tr, inc2);
                                if (ti != null) {
                                    if (ti.image == null || ti.image.isEmpty()) {
                                        ti.image = d.image;
                                        if (ti.track != null) { ti.track.art = d.image; ti.track.artSmall = d.image; }
                                    }
                                    d.tracks.add(ti);
                                }
                            }
                        }
                    }
                    hydrateTrackArtworkSync(d.tracks);
                } else if ("tidal_playlist".equals(type)) {
                    JSONObject res = apiSync("GET", "/playlists/" + encPath(id) + "?countryCode=" + enc(country)
                            + "&include=coverArt,items", null);
                    Map<String, JSONObject> inc = indexIncluded(res);
                    JSONObject data = res.optJSONObject("data");
                    if (data != null) {
                        Widgets.Item meta = parsePlaylistItem(data, inc);
                        if (meta != null) {
                            d.title = meta.title;
                            d.subtitle = meta.subtitle;
                            d.image = meta.image;
                        }
                        for (JSONObject tr : relatedResources(data, "items", inc)) {
                            Widgets.Item ti = parseTrackItem(tr, inc);
                            if (ti != null) d.tracks.add(ti);
                        }
                    }
                    hydrateTrackArtworkSync(d.tracks);
                } else if ("tidal_artist".equals(type)) {
                    JSONObject res = apiSync("GET", "/artists/" + encPath(id) + "?countryCode=" + enc(country)
                            + "&include=profileArt,albums,tracks", null);
                    Map<String, JSONObject> inc = indexIncluded(res);
                    JSONObject data = res.optJSONObject("data");
                    if (data != null) {
                        Widgets.Item meta = parseArtistItem(data, inc);
                        if (meta != null) {
                            d.title = meta.title;
                            d.subtitle = "TIDAL";
                            d.image = meta.image;
                        }
                        for (JSONObject tr : relatedResources(data, "tracks", inc)) {
                            Widgets.Item ti = parseTrackItem(tr, inc);
                            if (ti != null) d.tracks.add(ti);
                        }
                        List<Widgets.Item> als = new ArrayList<>();
                        for (JSONObject al : relatedResources(data, "albums", inc)) {
                            Widgets.Item ai = parseAlbumItem(al, inc);
                            if (ai != null) als.add(ai);
                        }
                        hydrateTrackArtworkSync(d.tracks);
                        hydrateAlbumArtworkSync(als);
                        if (!als.isEmpty()) d.shelves.put("Albums", als);
                    }
                }
            } catch (Throwable ignored) {}
            Spotify.MAIN.post(() -> cb.accept(d));
        });
    }

    static void toggleSaveTrack(String trackId, boolean save, Consumer<Boolean> cb) {
        if (!loggedIn() || trackId == null || trackId.isEmpty()) {
            if (cb != null) Spotify.MAIN.post(() -> cb.accept(false));
            return;
        }
        String raw = trackIdOf(trackId);
        IO.execute(() -> {
            boolean ok = false;
            try {
                if (userId().isEmpty()) loadProfileSync();
                String uid = userId();
                if (!uid.isEmpty()) {
                    JSONObject body = new JSONObject().put("data", new JSONArray()
                            .put(new JSONObject().put("type", "tracks").put("id", raw)));
                    apiSync(save ? "POST" : "DELETE",
                            "/userCollections/" + encPath(uid) + "/relationships/tracks?countryCode=" + enc(country),
                            body.toString());
                    ok = true;
                }
            } catch (Throwable ignored) {}
            final boolean res = ok;
            if (cb != null) Spotify.MAIN.post(() -> cb.accept(res));
        });
    }

    // ================================================================ Playback & Queue Engine

    static void play(List<Player.Track> list, int idx, String sourceUri, String sourceTitle) {
        play(list, idx, sourceUri, sourceTitle, 0L);
    }

    static void play(List<Player.Track> list, int idx, String sourceUri, String sourceTitle, long seekMs) {
        if (list == null || list.isEmpty()) return;
        Player.overrideHandedOff = false;
        Player.overrideRemote = null;
        Player.clearAdState();
        LocalMusic.stopForOther();
        YouTubeMusic.stopForOther();
        if (SpotifyWeb.web != null) SpotifyWeb.pause();

        queue.clear();
        queue.addAll(list);
        unshuffled.clear();
        unshuffled.addAll(list);
        index = Math.max(0, Math.min(queue.size() - 1, idx));
        Player.playingSourceUri = sourceUri;
        Player.playingSourceTitle = sourceTitle != null && !sourceTitle.isEmpty() ? sourceTitle : "TIDAL";
        startCurrent(Math.max(0L, seekMs));
    }

    static void startCurrent(long seekMs) {
        if (index < 0 || index >= queue.size()) return;
        Player.Track t = queue.get(index);
        if (t == null) return;
        boolean changed = Player.track == null || !t.id.equals(Player.track.id);
        Player.track = t;
        Player.playing = true;
        Player.progress = seekMs;
        Player.stamp = SystemClock.elapsedRealtime();
        Player.hasDevice = true;
        Player.deviceName = "TIDAL";
        Player.deviceType = "Smartphone";
        Player.deviceId = "tidal_web";
        if (changed) {
            Boolean cachedLike = Player.LIKED_CACHE.get(t.id);
            Player.liked = cachedLike != null && cachedLike;
            for (Runnable r : new ArrayList<>(Player.trackListeners)) r.run();
        }
        Player.notifyAll0();
        if (app != null) {
            LocalMusic.PlaybackService.claimControl(app);
            Recap.recordPlay(app, t);
        }
        Activity act = Player.activity;
        Context ctx = act != null ? act : app;
        android.view.ViewGroup host = (act instanceof MainActivity) ? ((MainActivity) act).root : null;
        TidalWeb.playTrack(ctx, host, trackIdOf(t.uri != null ? t.uri : t.id), seekMs);
    }

    static void sync() {
        if (!isTidal(Player.track)) return;
        Player.stamp = SystemClock.elapsedRealtime();
        Player.notifyAll0();
        if (app != null) LocalMusic.PlaybackService.update(app);
    }

    static void toggle() {
        if (!isTidal(Player.track)) return;
        if (Player.playing) {
            Player.progress = Player.position();
            Player.playing = false;
            TidalWeb.pause();
        } else {
            Player.playing = true;
            TidalWeb.play();
        }
        sync();
    }

    static void next() {
        if (queue.isEmpty()) return;
        index = (index + 1) % queue.size();
        startCurrent(0L);
    }

    static void prev() {
        if (queue.isEmpty()) return;
        if (Player.position() > 3000L) { seek(0L); return; }
        index = (index - 1 + queue.size()) % queue.size();
        startCurrent(0L);
    }

    static void seek(long ms) {
        long clamped = Math.max(0L, ms);
        Player.progress = clamped;
        Player.stamp = SystemClock.elapsedRealtime();
        TidalWeb.seek(clamped);
        sync();
    }

    static void setShuffle(boolean on) {
        if (queue.isEmpty()) return;
        Player.Track cur = (index >= 0 && index < queue.size()) ? queue.get(index) : null;
        if (on) {
            List<Player.Track> rest = new ArrayList<>(queue);
            if (cur != null) rest.remove(cur);
            Collections.shuffle(rest, new Random());
            queue.clear();
            if (cur != null) queue.add(cur);
            queue.addAll(rest);
            index = 0;
        } else if (!unshuffled.isEmpty()) {
            queue.clear();
            queue.addAll(unshuffled);
            index = cur == null ? 0 : Math.max(0, queue.indexOf(cur));
        }
    }

    static void onTrackEnded() {
        if (UnifiedPlaylist.onBackendTrackEnded()) return;
        if ("track".equals(Player.repeat)) { startCurrent(0L); return; }
        if (index + 1 < queue.size()) { index++; startCurrent(0L); }
        else if ("context".equals(Player.repeat) && !queue.isEmpty()) { index = 0; startCurrent(0L); }
        else { Player.playing = false; Player.progress = 0; sync(); }
    }

    static void stopForOther() {
        TidalWeb.pause();
    }

    static List<Player.Track> fullQueue() { return new ArrayList<>(queue); }
    static int currentIndex() { return index; }

    static void jumpTo(int absIndex) {
        if (absIndex < 0 || absIndex >= queue.size()) return;
        index = absIndex;
        startCurrent(0L);
    }

    static List<Player.Track> upNext() {
        List<Player.Track> l = new ArrayList<>();
        for (int i = index + 1; i < queue.size() && l.size() < 50; i++) l.add(queue.get(i));
        return l;
    }

    // ================================================================ Utils

    private static String random(int len) {
        String chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~";
        SecureRandom r = new SecureRandom();
        StringBuilder sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) sb.append(chars.charAt(r.nextInt(chars.length())));
        return sb.toString();
    }

    private static String challenge(String verifier) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.encodeToString(d, Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    static String enc(String s) {
        try { return URLEncoder.encode(s == null ? "" : s, "UTF-8"); }
        catch (Exception e) { return ""; }
    }

    static String encPath(String s) {
        return enc(s).replace("+", "%20");
    }

    private static String readStream(InputStream in) throws Exception {
        if (in == null) return "";
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n, total = 0;
        while ((n = in.read(buf)) > 0) {
            total += n;
            if (total > 4 * 1024 * 1024) break;
            o.write(buf, 0, n);
        }
        return o.toString("UTF-8");
    }
}
