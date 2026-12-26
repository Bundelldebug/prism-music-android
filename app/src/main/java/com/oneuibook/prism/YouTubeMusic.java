package com.oneuibook.prism;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.MutableContextWrapper;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * YouTube Music integration inspired by Square (https://github.com/Lelonio/Square):
 * - Full third music source ("ytm") alongside Local & Spotify: Home Quick Picks, Charts, Search (songs/videos/albums/artists),
 *   optional Google Sign-In via standard WebView cookies (SAPISIDHASH) for personal playlists/likes/official Recap.
 * - Playback powered by YouTube's official HTML5 mobile web player inside a hidden Android WebView (same proven architecture
 *   as SpotifyWeb), eliminating the ~1 MiB (~60s) HTTP 403 cutoff on unofficial InnerTube stream URLs while sharing the user's
 *   Google/YouTube Premium session cookies natively.
 */
final class YouTubeMusic {
    private YouTubeMusic() {}

    static final String ORIGIN = "https://music.youtube.com";
    static final String API_BASE = "https://music.youtube.com/youtubei/v1/";
    private static final String PREF_COOKIE = "ytm_cookie";
    private static final String PREF_ACCOUNT = "ytm_account";
    private static final String PREF_ACCOUNT_HANDLE = "ytm_account_handle";
    static final String PREF_ADBLOCK = "ytm_adblock";

    static boolean adBlockEnabled(Context c) {
        Context ctx = c != null ? c : app;
        return ctx == null || MainActivity.prefs(ctx).getBoolean(PREF_ADBLOCK, true);
    }

    /** Matches standard ad-network hosts & YouTube ad-only endpoints (never blocks actual playback/player endpoints). */
    static boolean isAdUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.isEmpty()) return false;
        String u = rawUrl.toLowerCase(Locale.US);
        if (u.contains("googlevideo.com/videoplayback")) return false;
        if (u.contains("/youtubei/v1/player") || u.contains("/youtubei/v1/next") || u.contains("/youtubei/v1/browse")) return false;
        return u.contains("doubleclick.net")
                || u.contains("googlesyndication.com")
                || u.contains("googleadservices.com")
                || u.contains("adservice.google.");
    }

    static final ExecutorService IO = Executors.newFixedThreadPool(4);
    static Context app;

    /** Test seam for Robolectric UI tests (returns mock shelves/tracks without network). */
    static java.util.function.Function<String, List<Widgets.Item>> testFixtures;

    static final class OfficialRecap {
        boolean fromOfficial;
        String headline = "YouTube Music 리캡";
        String periodLabel = "전체 기간";
        String statSummary = "";
        final List<Widgets.Item> topTracks = new ArrayList<>();
        final List<Widgets.Item> topArtists = new ArrayList<>();
        final List<Widgets.Item> topAlbums = new ArrayList<>();
        final List<Widgets.Item> playlists = new ArrayList<>();
    }

    static final class DetailData {
        String browseId;
        String type; // ytm_album / ytm_playlist / ytm_artist
        String title = "";
        String subtitle = "";
        String meta = "";
        String image = "";
        String artistBrowseId = "";
        /** B1A2: artist / channel subscribe button (null when the page has none). */
        String channelId;
        Boolean subscribed;
        String subscriberText = "";
        /** B1E5: songs the service counts, songs it sent, and whether all of its pages were read. */
        int told, sent;
        boolean complete;
        /** The page that shows this, told once the last page was read. */
        Runnable onComplete;

        /** YouTube Music leaves out songs it will not play for this account or country, but still counts them. */
        boolean hides() { return complete && browseId != null && browseId.startsWith("VL") && told > sent; }

        final List<Widgets.Item> tracks = new ArrayList<>();
        final Map<String, List<Widgets.Item>> shelves = new LinkedHashMap<>();
    }

    static final class SearchBundle {
        Widgets.Item topResult;
        final List<Widgets.Item> tracks = new ArrayList<>();
        final List<Widgets.Item> videos = new ArrayList<>();
        final List<Widgets.Item> artists = new ArrayList<>();
        final List<Widgets.Item> albums = new ArrayList<>();
        final List<Widgets.Item> playlists = new ArrayList<>();
        boolean geoBlocked;
        String geoReason = "";
        boolean isEmpty() {
            return topResult == null && tracks.isEmpty() && videos.isEmpty()
                    && artists.isEmpty() && albums.isEmpty() && playlists.isEmpty();
        }
    }

    static volatile String lastHomeGeoReason = "";
    /** True when we sent a saved sign-in but YouTube Music answered as if nobody were signed in. */
    static volatile boolean lastHomeLoginExpired;

    /** Reads the "logged_in" flag the service reports with every response; false when it says "0". */
    static boolean answeredSignedOut(JSONObject response) {
        JSONObject rc = response == null ? null : response.optJSONObject("responseContext");
        JSONArray services = rc == null ? null : rc.optJSONArray("serviceTrackingParams");
        for (int i = 0; services != null && i < services.length(); i++) {
            JSONObject s = services.optJSONObject(i);
            JSONArray params = s == null ? null : s.optJSONArray("params");
            for (int j = 0; params != null && j < params.length(); j++) {
                JSONObject p = params.optJSONObject(j);
                if (p != null && "logged_in".equals(p.optString("key"))) return "0".equals(p.optString("value"));
            }
        }
        return false;
    }

    static boolean isYtm(Player.Track t) {
        return t != null && t.uri != null && t.uri.startsWith("ytm:");
    }

    static String videoIdOf(String uriOrId) {
        if (uriOrId == null) return "";
        if (uriOrId.startsWith("ytm:track:")) return uriOrId.substring(10);
        if (uriOrId.startsWith("ytm:video:")) return uriOrId.substring(10);
        if (uriOrId.startsWith("ytm:")) return uriOrId.substring(4);
        return uriOrId;
    }

    static boolean signedIn(Context c) {
        String ck = cookie(c);
        return ck != null && (ck.contains("SAPISID=") || ck.contains("__Secure-3PAPISID="));
    }

    static String cookie(Context c) {
        Context ctx = c != null ? c : app;
        if (ctx == null) return "";
        String v = SecureVault.get(MainActivity.prefs(ctx), PREF_COOKIE);
        return v == null ? "" : v;
    }

    static boolean isTrustedGoogleOrYouTubeUrl(String url) {
        if (url == null || !url.startsWith("https://")) return false;
        try {
            android.net.Uri u = android.net.Uri.parse(url);
            String host = u.getHost();
            if (host == null) return false;
            String h = host.toLowerCase(Locale.ROOT);
            return "youtube.com".equals(h) || h.endsWith(".youtube.com")
                    || "google.com".equals(h) || h.endsWith(".google.com")
                    || "gstatic.com".equals(h) || h.endsWith(".gstatic.com")
                    || "googleapis.com".equals(h) || h.endsWith(".googleapis.com");
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void hardenWebSettings(WebSettings ws) {
        ws.setAllowFileAccess(false);
        ws.setAllowContentAccess(false);
        ws.setAllowFileAccessFromFileURLs(false);
        ws.setAllowUniversalAccessFromFileURLs(false);
        ws.setSaveFormData(false);
        ws.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
    }

    static String accountLabel(Context c) {
        Context ctx = c != null ? c : app;
        if (ctx == null) return "";
        String lbl = MainActivity.prefs(ctx).getString(PREF_ACCOUNT, "");
        return lbl.isEmpty() ? (signedIn(ctx) ? ctx.getString(R.string.ytm_signed_in) : "") : lbl;
    }

    static List<String> overrideAccountKeys(Context c) {
        List<String> out = new ArrayList<>();
        Context ctx = c != null ? c : app;
        if (ctx == null || !signedIn(ctx)) return out;
        SharedPreferences sp = MainActivity.prefs(ctx);
        String[] cands = { sp.getString(PREF_ACCOUNT_HANDLE, ""), sp.getString(PREF_ACCOUNT, "") };
        for (String raw : cands) {
            if (raw == null) continue;
            String clean = raw.trim().replaceAll("^@+", "").toLowerCase(Locale.US);
            if (!clean.isEmpty() && !out.contains("ytm:" + clean)) out.add("ytm:" + clean);
        }
        return out;
    }

    private static JSONObject findFirstKey(Object node, String target) {
        if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            JSONObject hit = obj.optJSONObject(target);
            if (hit != null) return hit;
            java.util.Iterator<String> keys = obj.keys();
            while (keys.hasNext()) {
                JSONObject sub = findFirstKey(obj.opt(keys.next()), target);
                if (sub != null) return sub;
            }
        } else if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject sub = findFirstKey(arr.opt(i), target);
                if (sub != null) return sub;
            }
        }
        return null;
    }

    static void refreshAccountHandle(Context c, Runnable done) {
        Context ctx = c != null ? c : app;
        if (ctx == null || !signedIn(ctx)) return;
        IO.execute(() -> {
            try {
                JSONObject j = postJson(API_BASE + "account/account_menu?prettyPrint=false",
                        new JSONObject().put("context", webRemixContext()), null, true);
                JSONObject hdr = findFirstKey(j, "activeAccountHeaderRenderer");
                if (hdr != null) {
                    String handle = extractText(hdr.opt("channelHandle"));
                    String name = extractText(hdr.opt("accountName"));
                    String idKey = !handle.isEmpty() ? handle : name;
                    if (!idKey.isEmpty()) {
                        SharedPreferences.Editor ed = MainActivity.prefs(ctx).edit().putString(PREF_ACCOUNT_HANDLE, idKey);
                        if (!name.isEmpty()) ed.putString(PREF_ACCOUNT, name);
                        ed.apply();
                        if (done != null) Spotify.MAIN.post(done);
                    }
                }
            } catch (Throwable ignored) {}
        });
    }

    static void signOut(Context c) {
        Context ctx = c != null ? c : app;
        if (ctx == null) return;
        MainActivity.prefs(ctx).edit().remove(PREF_COOKIE).remove(PREF_ACCOUNT).remove(PREF_ACCOUNT_HANDLE).apply();
        try {
            CookieManager cm = CookieManager.getInstance();
            cm.removeAllCookies(null);
            cm.flush();
        } catch (Throwable ignored) {}
        app = ctx.getApplicationContext();
        forgetSaved();
        Spotify.MAIN.post(YouTubeMusic::stopWeb);
    }

    /** The signed-in session, for one of the user's own devices to take over after both sides agreed. */
    static JSONObject exportAccount(Context c) throws org.json.JSONException {
        SharedPreferences sp = MainActivity.prefs(c);
        String cookie = SecureVault.get(sp, PREF_COOKIE);
        if (cookie == null || cookie.isEmpty()) return null;
        return new JSONObject().put("cookie", cookie).put("name", sp.getString(PREF_ACCOUNT, ""))
                .put("handle", sp.getString(PREF_ACCOUNT_HANDLE, ""));
    }

    static void importAccount(Context c, JSONObject account) {
        String cookie = account.optString("cookie");
        if (cookie.isEmpty() || cookie.indexOf('\n') >= 0 || cookie.indexOf('\r') >= 0) return;
        SharedPreferences sp = MainActivity.prefs(c);
        SecureVault.put(sp, PREF_COOKIE, cookie);
        sp.edit().putString(PREF_ACCOUNT, account.optString("name")).putString(PREF_ACCOUNT_HANDLE, account.optString("handle")).apply();
        app = c.getApplicationContext();
        // the web player reads the session from the browser's own cookie store (a watch has no browser)
        if (!FormFactor.isWatch(c)) {
            try {
                CookieManager cm = CookieManager.getInstance();
                cm.setAcceptCookie(true);
                for (String part : cookie.split(";")) {
                    if (part.trim().isEmpty()) continue;
                    String value = part.trim() + "; Path=/; Secure; SameSite=None; Max-Age=31536000";
                    boolean hostOnly = part.trim().startsWith("__Host-");
                    if (hostOnly) cm.setCookie("https://music.youtube.com", value);
                    else cm.setCookie("https://www.youtube.com", value + "; Domain=.youtube.com");
                }
                cm.flush();
            } catch (Throwable ignored) {}
            Spotify.MAIN.post(YouTubeMusic::stopWeb);
        }
        forgetSaved();
    }

    /** Opens a standard user-driven Google sign-in WebView for YouTube Music library sync. */
    static void showSignInDialog(Activity activity, Runnable onDone) {
        if (activity == null) return;
        app = activity.getApplicationContext();
        FrameLayout box = new FrameLayout(activity);
        WebView webView = new WebView(activity);
        WebSettings settings = webView.getSettings();
        hardenWebSettings(settings);
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true);
        box.addView(webView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(500)));
        final AlertDialog[] dlg = new AlertDialog[1];
        final boolean[] completed = {false};
        watchSignIn(webView, completed, activity, dlg, onDone);
        webView.setFocusable(true);
        webView.setFocusableInTouchMode(true);
        webView.setOnTouchListener((v, ev) -> {
            if (!v.hasFocus()) v.requestFocus();
            return false;
        });
        webView.loadUrl("https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fmusic.youtube.com%2F");
        dlg[0] = new AlertDialog.Builder(activity,
                Ui.dark ? android.R.style.Theme_DeviceDefault_Dialog_Alert : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle(R.string.ytm_sign_in)
                .setView(box)
                .setNegativeButton(R.string.cancel, null)
                .show();
        showKeyboardInDialog(dlg, webView);
    }

    private static void watchSignIn(WebView webView, boolean[] completed, Activity activity, AlertDialog[] dlg, Runnable onDone) {
        webView.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, android.webkit.WebResourceRequest req) {
                String u = req != null && req.getUrl() != null ? req.getUrl().toString() : null;
                return !isTrustedGoogleOrYouTubeUrl(u);
            }
            @Override public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if (completed[0]) return;
                try {
                    CookieManager.getInstance().flush();
                    String merged = mergeCookies(
                            CookieManager.getInstance().getCookie("https://music.youtube.com"),
                            CookieManager.getInstance().getCookie("https://www.youtube.com"));
                    if (merged.contains("SAPISID=") || merged.contains("__Secure-1PAPISID=") || merged.contains("__Secure-3PAPISID=")) {
                        completed[0] = true;
                        SharedPreferences sp = MainActivity.prefs(activity);
                        SecureVault.put(sp, PREF_COOKIE, merged);
                        sp.edit().putString(PREF_ACCOUNT, activity.getString(R.string.ytm_signed_in)).apply();
                        stopWeb();
                        forgetSaved();
                        refreshAccountHandle(activity, MainActivity::syncOverrideGlobal);
                        if (dlg[0] != null && dlg[0].isShowing()) dlg[0].dismiss();
                        Toast.makeText(activity, R.string.ytm_signed_in, Toast.LENGTH_SHORT).show();
                        if (onDone != null) activity.runOnUiThread(onDone);
                    }
                } catch (Throwable ignored) {}
            }
        });
    }

    private static void showKeyboardInDialog(AlertDialog[] dlg, WebView webView) {
        // Critical Android fix: AlertDialog sets FLAG_ALT_FOCUSABLE_IM when it has no EditText child,
        // which blocks the soft keyboard (IME) from ever opening inside a WebView input field.
        android.view.Window dw = dlg[0].getWindow();
        if (dw != null) {
            dw.clearFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | android.view.WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
            dw.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    | android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        }
        webView.requestFocus(android.view.View.FOCUS_DOWN);
    }

    static String mergeCookies(String... sources) {
        Map<String, String> jar = new LinkedHashMap<>();
        if (sources != null) {
            for (String src : sources) {
                if (src == null || src.trim().isEmpty()) continue;
                for (String part : src.split(";")) {
                    String p = part.trim();
                    int eq = p.indexOf('=');
                    if (eq <= 0) continue;
                    String k = p.substring(0, eq).trim();
                    String v = p.substring(eq + 1).trim();
                    if (!k.isEmpty()) jar.put(k, v);
                }
            }
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : jar.entrySet()) {
            if (sb.length() > 0) sb.append("; ");
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        return sb.toString();
    }

    private static String sapisidHashPart(String scheme, String sid, long ts) throws Exception {
        if (sid == null || sid.isEmpty()) return null;
        String raw = ts + " " + sid + " " + ORIGIN;
        byte[] dig = MessageDigest.getInstance("SHA-1").digest(raw.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder(40);
        for (byte b : dig) sb.append(String.format(Locale.US, "%02x", b));
        return scheme + " " + ts + "_" + sb;
    }

    static String sapisidHash(String cookieStr) {
        if (cookieStr == null || cookieStr.isEmpty()) return null;
        try {
            long ts = System.currentTimeMillis() / 1000L;
            String s0 = extractCookie(cookieStr, "SAPISID");
            String s1 = extractCookie(cookieStr, "__Secure-1PAPISID");
            String s3 = extractCookie(cookieStr, "__Secure-3PAPISID");
            StringBuilder out = new StringBuilder();
            String h0 = sapisidHashPart("SAPISIDHASH", s0 != null ? s0 : s3, ts);
            String h1 = sapisidHashPart("SAPISID1PHASH", s1, ts);
            String h3 = sapisidHashPart("SAPISID3PHASH", s3, ts);
            if (h0 != null) out.append(h0);
            if (h1 != null) { if (out.length() > 0) out.append(' '); out.append(h1); }
            if (h3 != null) { if (out.length() > 0) out.append(' '); out.append(h3); }
            return out.length() == 0 ? null : out.toString();
        } catch (Exception e) {
            return null;
        }
    }

    static String extractCookie(String all, String name) {
        if (all == null || name == null) return null;
        for (String part : all.split(";")) {
            String p = part.trim();
            int eq = p.indexOf('=');
            if (eq > 0 && p.substring(0, eq).trim().equals(name)) {
                return p.substring(eq + 1).trim();
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- InnerTube requests
    private static JSONObject webRemixContext() throws Exception {
        String hl = Locale.getDefault().getLanguage();
        String gl = YtmVpn.effectiveGl(app);
        if (hl == null || hl.isEmpty()) hl = "ko";
        if (gl == null || gl.isEmpty()) gl = "KR";
        return new JSONObject()
                .put("client", new JSONObject()
                        .put("clientName", "WEB_REMIX")
                        .put("clientVersion", "1.20260301.01.00")
                        .put("hl", hl)
                        .put("gl", gl));
    }

    private static volatile long rateLimitedUntilMs = 0L;

    private static JSONObject postJson(String url, JSONObject body, String userAgent, boolean sendAuth) throws Exception {
        if (SystemClock.elapsedRealtime() < rateLimitedUntilMs) return null;
        return postJsonInner(url, body, userAgent, sendAuth, true);
    }

    private static JSONObject postJsonInner(String url, JSONObject body, String userAgent, boolean sendAuth, boolean allowRetry) throws Exception {
        HttpURLConnection connection = YtmVpn.openConnection(url);
        try {
            setRequestHeaders(connection, userAgent);
            String ckUsed = "";
            if (sendAuth && app != null) {
                ckUsed = cookie(app);
                if (!ckUsed.isEmpty()) {
                    connection.setRequestProperty("Cookie", ckUsed);
                    connection.setRequestProperty("X-Goog-AuthUser", "0");
                    String auth = sapisidHash(ckUsed);
                    if (auth != null) connection.setRequestProperty("Authorization", auth);
                }
            }
            byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = connection.getOutputStream()) { os.write(bytes); }
            int code = connection.getResponseCode();
            InputStream in = code >= 400 ? connection.getErrorStream() : connection.getInputStream();
            String txt = in == null ? "" : Spotify.read(in);
            if (code == 429) {
                rateLimitedUntilMs = SystemClock.elapsedRealtime() + 60_000L;
                return null;
            }
            if ((code == 401 || code == 403) && sendAuth && allowRetry) {
                if (app != null && refreshCookie(ckUsed)) {
                    try { return postJsonInner(url, body, userAgent, true, false); } catch (Throwable ignored) {}
                }
                if (url.contains("browse") || url.contains("search")) {
                    return postJsonInner(url, body, userAgent, false, false);
                }
            }
            if (code < 400 && (url.contains("/like/") || url.contains("/subscription/"))) forgetDetails();
            if (code >= 400 || txt.isEmpty()) return null;
            return new JSONObject(txt);
        } finally {
            connection.disconnect();
        }
    }

    /** Stores the WebView's newer session cookie; false when there is none. */
    private static boolean refreshCookie(String ckUsed) {
        try {
            CookieManager cm = CookieManager.getInstance();
            String fresh = mergeCookies(ckUsed, cm.getCookie("https://music.youtube.com"), cm.getCookie("https://www.youtube.com"));
            if (!fresh.isEmpty() && !fresh.equals(ckUsed)) {
                SecureVault.put(MainActivity.prefs(app), PREF_COOKIE, fresh);
                return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private static void setRequestHeaders(HttpURLConnection connection, String userAgent) throws java.net.ProtocolException {
        connection.setInstanceFollowRedirects(false);
        connection.setRequestMethod("POST");
        connection.setConnectTimeout(7000);
        connection.setReadTimeout(12000);
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
        connection.setRequestProperty("Origin", ORIGIN);
        connection.setRequestProperty("X-Origin", ORIGIN);
        connection.setRequestProperty("Referer", ORIGIN + "/");
        connection.setRequestProperty("X-YouTube-Client-Name", "67");
        connection.setRequestProperty("X-YouTube-Client-Version", "1.20260301.01.00");
        if (userAgent != null) connection.setRequestProperty("User-Agent", userAgent);
    }

    // ---------------------------------------------------------------- Catalog: Home / Charts / Search
    static void fetchHome(Consumer<Map<String, List<Widgets.Item>>> cb) {
        Map<String, List<Widgets.Item>> all = new LinkedHashMap<>();
        fetchHomeSteps(all::putAll, () -> cb.accept(all));
    }

    /** {@code step} gets the new sections of each page as it arrives, {@code done} runs after the last one (main thread). */
    static void fetchHomeSteps(Consumer<Map<String, List<Widgets.Item>>> step, Runnable done) {
        if (testFixtures != null) {
            Map<String, List<Widgets.Item>> m = new LinkedHashMap<>();
            m.put("quick", testFixtures.apply("home_quick"));
            m.put("charts", testFixtures.apply("home_charts"));
            Spotify.MAIN.post(() -> { step.accept(m); done.run(); });
            return;
        }
        IO.execute(() -> {
            java.util.Set<String> sent = new java.util.HashSet<>();
            lastHomeGeoReason = "";
            lastHomeLoginExpired = false;
            try {
                JSONObject response = browse("FEmusic_home", true);
                if (response != null) {
                    lastHomeGeoReason = YtmVpn.extractGeoBlockReason(response);
                    lastHomeLoginExpired = app != null && signedIn(app) && answeredSignedOut(response);
                    if (sendSections(response, sent, step) && lastHomeGeoReason.isEmpty() && !lastHomeLoginExpired) saveHome(response);
                    followHome(findContinuationToken(response), sent, step);
                }
                // Supplement with Explore (New releases, Moods, Charts) when Home has few shelves
                if (sent.size() < 5) sendSections(browse("FEmusic_explore", true), sent, step);
                if (sent.isEmpty()) sendSections(browse("FEmusic_charts", false), sent, step);
            } catch (Exception ignored) {}
            Spotify.MAIN.post(done);
        });
    }

    /** Up to 2 Home continuation pages so YTM Home is rich like Spotify Home. */
    private static void followHome(String firstToken, java.util.Set<String> sent, Consumer<Map<String, List<Widgets.Item>>> step) {
        String token = firstToken;
        for (int page = 0; page < 2 && !token.isEmpty() && sent.size() < 10; page++) {
            JSONObject res = browseNext(token);
            if (res == null) return;
            sendSections(res, sent, step);
            String next = findContinuationToken(res);
            if (next.equals(token)) return;
            token = next;
        }
    }

    /** Hands over the sections of {@code res} that were not sent yet; false when there were none. */
    private static boolean sendSections(JSONObject res, java.util.Set<String> sent, Consumer<Map<String, List<Widgets.Item>>> step) {
        if (res == null) return false;
        Map<String, List<Widgets.Item>> sections = new LinkedHashMap<>();
        extractShelves(res, sections);
        sections.keySet().removeAll(sent);
        if (sections.isEmpty()) return false;
        sent.addAll(sections.keySet());
        Spotify.MAIN.post(() -> step.accept(sections));
        return true;
    }

    private static JSONObject browse(String browseId, boolean sendAuth) {
        try {
            JSONObject req = new JSONObject().put("context", webRemixContext()).put("browseId", browseId);
            return postJson(API_BASE + "browse?prettyPrint=false", req, null, sendAuth);
        } catch (Exception e) { return null; }
    }

    private static JSONObject browseNext(String token) {
        try {
            JSONObject req = new JSONObject().put("context", webRemixContext());
            return postJson(API_BASE + "browse?ctoken=" + Spotify.enc(token) + "&continuation=" + Spotify.enc(token)
                    + "&type=next&prettyPrint=false", req, null, true);
        } catch (Exception e) { return null; }
    }

    // ---- the last home page, shown at once the next time while the new one loads
    private static final long SAVED_HOME_MS = 24 * 60 * 60_000L;

    private static java.io.File homeFile() { return app == null ? null : new java.io.File(app.getCacheDir(), "ytm_home.json"); }

    /** Whose home page it is: another account or region must not see it. */
    private static String homeOwner() {
        return MainActivity.prefs(app).getString(PREF_ACCOUNT_HANDLE, "") + "|" + signedIn(app) + "|" + YtmVpn.effectiveGl(app)
                + "|" + Locale.getDefault().getLanguage();
    }

    private static void saveHome(JSONObject res) {
        try {
            JSONObject box = new JSONObject().put("owner", homeOwner()).put("at", System.currentTimeMillis()).put("res", res);
            java.nio.file.Files.write(homeFile().toPath(), box.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {}
    }

    /** The saved home page, or an empty map (main thread). */
    static void savedHome(Consumer<Map<String, List<Widgets.Item>>> cb) {
        if (testFixtures != null || app == null) return;
        YtmDirect.LOOKUP_IO.execute(() -> {
            Map<String, List<Widgets.Item>> sections = new LinkedHashMap<>();
            try {
                java.io.File f = homeFile();
                if (f.exists()) {
                    JSONObject box = new JSONObject(new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
                    boolean recent = System.currentTimeMillis() - box.optLong("at") < SAVED_HOME_MS;
                    if (recent && homeOwner().equals(box.optString("owner"))) extractShelves(box.optJSONObject("res"), sections);
                }
            } catch (Exception ignored) {}
            Spotify.MAIN.post(() -> cb.accept(sections));
        });
    }

    /** The account changed: nothing saved may be shown. */
    private static void forgetSaved() {
        forgetDetails();
        java.io.File f = homeFile();
        if (f != null) f.delete();
    }

    private static String findContinuationToken(Object node) {
        if (node instanceof JSONObject) {
            JSONObject json = (JSONObject) node;
            JSONObject ncd = json.optJSONObject("nextContinuationData");
            if (ncd != null) {
                String c = ncd.optString("continuation", "");
                if (!c.isEmpty()) return c;
            }
            JSONObject cc = json.optJSONObject("continuationCommand");
            if (cc != null) {
                String c = cc.optString("token", "");
                if (!c.isEmpty()) return c;
            }
            java.util.Iterator<String> it = json.keys();
            while (it.hasNext()) {
                String k = it.next();
                if ("header".equals(k) || "menu".equals(k)) continue;
                String f = findContinuationToken(json.opt(k));
                if (!f.isEmpty()) return f;
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                String f = findContinuationToken(a.opt(i));
                if (!f.isEmpty()) return f;
            }
        }
        return "";
    }

    /** Fetches a YouTube Music browse endpoint (Library playlists/albums/artists/liked songs/history or playlist tracks). */
    static void fetchBrowseList(String browseId, Consumer<List<Widgets.Item>> cb) { fetchBrowseList(browseId, cb, null); }

    /** With {@code more}, {@code cb} gets the first page at once and {@code more} each further one. */
    static void fetchBrowseList(String browseId, Consumer<List<Widgets.Item>> cb, Consumer<List<Widgets.Item>> more) {
        if (testFixtures != null) {
            List<Widgets.Item> list = testFixtures.apply("browse:" + browseId);
            if (list == null || list.isEmpty()) list = testFixtures.apply("charts");
            final List<Widgets.Item> resList = list != null ? list : Collections.emptyList();
            Spotify.MAIN.post(() -> cb.accept(resList));
            return;
        }
        IO.execute(() -> {
            List<Widgets.Item> all = new ArrayList<>();
            if (more == null) {
                collectBrowseList(browseId, 2000, all, null);
                Spotify.MAIN.post(() -> cb.accept(all));
                return;
            }
            boolean[] first = {true};
            collectBrowseList(browseId, 2000, all, batch -> {
                Consumer<List<Widgets.Item>> target = first[0] ? cb : more;
                first[0] = false;
                Spotify.MAIN.post(() -> target.accept(batch));
            });
            if (first[0]) Spotify.MAIN.post(() -> cb.accept(Collections.emptyList()));
        });
    }

    static List<Widgets.Item> fetchBrowseListSync(String browseId, int limit) {
        List<Widgets.Item> out = new ArrayList<>();
        collectBrowseList(browseId, limit, out, null);
        return out;
    }

    /** Reads a list page by page into {@code out}; {@code onPage} (may be null) gets a copy of what each page added. */
    private static void collectBrowseList(String browseId, int limit, List<Widgets.Item> out, Consumer<List<Widgets.Item>> onPage) {
        if (browseId == null || browseId.isEmpty()) return;
        java.util.Set<String> followed = new java.util.HashSet<>();
        JSONObject response = browse(browseId, true);
        for (int page = 0; response != null; page++) {
            int before = out.size();
            extractAnyItemsRecursive(response, out, limit);
            if (out.size() > before && onPage != null) onPage.accept(new ArrayList<>(out.subList(before, out.size())));
            if (page > 0 && out.size() == before) return;
            String token = findContinuationToken(response);
            if (page >= 25 || token.isEmpty() || out.size() >= limit || !followed.add(token)) return;
            response = browseNext(token);
        }
    }

    /**
     * Fetches official YouTube Music Recap via authenticated InnerTube endpoints:
     * 1) FEmusic_listening_review (official seasonal/yearly Recap page)
     * 2) FEmusic_liked_playlists (official generated Recap playlists)
     * 3) FEmusic_history (official server-side listening history for top songs/artists)
     */
    static void fetchOfficialRecap(Consumer<OfficialRecap> cb) {
        if (testFixtures != null) {
            OfficialRecap r = new OfficialRecap();
            List<Widgets.Item> fix = testFixtures.apply("recap_official");
            if (fix != null && !fix.isEmpty()) {
                r.fromOfficial = true;
                r.headline = "YouTube Music 공식 리캡";
                r.statSummary = fix.size() + "곡 · 공식 기록";
                r.topTracks.addAll(fix);
            }
            Spotify.MAIN.post(() -> cb.accept(r));
            return;
        }
        IO.execute(() -> {
            loadOfficialRecap(cb);
        });
    }

    private static void loadOfficialRecap(Consumer<YouTubeMusic.OfficialRecap> cb) {
        OfficialRecap out = new OfficialRecap();
        if (!signedIn(app)) {
            Spotify.MAIN.post(() -> cb.accept(out));
            return;
        }
        readRecapPage(out);

        // 2) Official Recap playlists inside user's playlists (e.g. "2026 Recap", "2025 Recap", "가을 리캡")
        readRecapPlaylists(out);

        // 3) Supplement with official server-side YouTube Music History (FEmusic_history)
        readHistoryTracks(out);

        // Synthesize top artists from official topTracks if artist shelf wasn't provided separately
        countTopArtists(out);
        if (out.fromOfficial) {
            out.statSummary = out.topTracks.size() + "곡 · 공식 YouTube Music";
        }
        Spotify.MAIN.post(() -> cb.accept(out));
    }

    private static void readRecapPage(YouTubeMusic.OfficialRecap out) {
        try {
            // 1) Official YouTube Music Listening Review (Recap)
            JSONObject req = new JSONObject().put("context", webRemixContext()).put("browseId", "FEmusic_listening_review");
            JSONObject response = postJson(API_BASE + "browse?prettyPrint=false", req, null, true);
            if (response != null) {
                Map<String, List<Widgets.Item>> shelves = new LinkedHashMap<>();
                extractShelvesAny(response, shelves);
                for (Map.Entry<String, List<Widgets.Item>> e : shelves.entrySet()) {
                    String k = e.getKey().toLowerCase(Locale.ROOT);
                    for (Widgets.Item item : e.getValue()) {
                        if ("ytm_playlist".equals(item.type)) {
                            if (!containsId(out.playlists, item.id)) out.playlists.add(item);
                        } else if ("ytm_artist".equals(item.type) || k.contains("artist") || k.contains("아티스트")) {
                            if (!containsId(out.topArtists, item.id)) out.topArtists.add(item);
                        } else if ("ytm_album".equals(item.type) || k.contains("album") || k.contains("앨범")) {
                            if (!containsId(out.topAlbums, item.id)) out.topAlbums.add(item);
                        } else if (item.track != null) {
                            if (!containsId(out.topTracks, item.id)) out.topTracks.add(item);
                        }
                    }
                }
                if (!out.topTracks.isEmpty() || !out.topArtists.isEmpty() || !out.playlists.isEmpty()) {
                    out.fromOfficial = true;
                    out.headline = "YouTube Music 공식 리캡";
                }
            }
        } catch (Exception ignored) {}
    }

    private static void readRecapPlaylists(YouTubeMusic.OfficialRecap out) {
        try {
            List<Widgets.Item> pls = fetchBrowseListSync("FEmusic_liked_playlists", 40);
            for (Widgets.Item pl : pls) {
                String tl = pl.title == null ? "" : pl.title.toLowerCase(Locale.ROOT);
                if (tl.contains("recap") || tl.contains("리캡")) {
                    if (!containsId(out.playlists, pl.id)) out.playlists.add(pl);
                }
            }
            if (out.topTracks.isEmpty() && !out.playlists.isEmpty()) {
                Widgets.Item firstRecap = out.playlists.get(0);
                String bid = firstRecap.uri != null && firstRecap.uri.startsWith("ytm:browse:")
                        ? firstRecap.uri.substring(11) : firstRecap.id;
                List<Widgets.Item> tracks = fetchBrowseListSync(bid, 30);
                for (Widgets.Item tr : tracks) {
                    if (tr.track != null && !containsId(out.topTracks, tr.id)) out.topTracks.add(tr);
                }
                if (!out.topTracks.isEmpty()) {
                    out.fromOfficial = true;
                    out.headline = firstRecap.title;
                }
            }
        } catch (Exception ignored) {}
    }

    private static void readHistoryTracks(YouTubeMusic.OfficialRecap out) {
        if (out.topTracks.isEmpty()) {
            try {
                List<Widgets.Item> hist = fetchBrowseListSync("FEmusic_history", 40);
                for (Widgets.Item tr : hist) {
                    if (tr.track != null && !containsId(out.topTracks, tr.id)) out.topTracks.add(tr);
                }
                if (!out.topTracks.isEmpty()) {
                    out.fromOfficial = true;
                    out.headline = "YouTube Music 공식 감상 기록";
                }
            } catch (Exception ignored) {}
        }
    }

    private static void countTopArtists(YouTubeMusic.OfficialRecap out) {
        if (out.topArtists.isEmpty() && !out.topTracks.isEmpty()) {
            Map<String, Widgets.Item> arMap = new LinkedHashMap<>();
            for (Widgets.Item tr : out.topTracks) {
                if (tr.track == null || tr.track.artist == null || tr.track.artist.isEmpty() || "YouTube Music".equals(tr.track.artist)) continue;
                String an = tr.track.artist;
                if (!arMap.containsKey(an)) {
                    Widgets.Item ai = new Widgets.Item();
                    ai.type = "artist";
                    ai.id = "ytm_ar:" + an;
                    ai.title = an;
                    ai.subtitle = "YouTube Music";
                    ai.image = tr.image;
                    arMap.put(an, ai);
                }
                if (arMap.size() >= 10) break;
            }
            out.topArtists.addAll(arMap.values());
        }
    }

    static void fetchExploreCharts(Consumer<List<Widgets.Item>> cb) {
        if (testFixtures != null) {
            List<Widgets.Item> list = testFixtures.apply("charts");
            Spotify.MAIN.post(() -> cb.accept(list));
            return;
        }
        IO.execute(() -> {
            List<Widgets.Item> out = new ArrayList<>();
            try {
                JSONObject req = new JSONObject()
                        .put("context", webRemixContext())
                        .put("browseId", "FEmusic_charts");
                JSONObject res = postJson(API_BASE + "browse?prettyPrint=false", req, null, false);
                if (res != null) {
                    Map<String, List<Widgets.Item>> map = new LinkedHashMap<>();
                    extractShelves(res, map);
                    for (List<Widgets.Item> v : map.values()) out.addAll(v);
                }
            } catch (Exception ignored) {}
            Spotify.MAIN.post(() -> cb.accept(out));
        });
    }

    /** YouTube Music official InnerTube search filter for Songs (ATV audio tracks). */
    private static final String SEARCH_PARAMS_SONGS = "EgWKAQIIAWoMEAMQBBAJEAoQBRAV";

    /**
     * Full YouTube Music search with proper YTM ranking:
     * 1) Runs unfiltered search (capturing Top Result musicCardShelfRenderer + Songs / Videos / Artists / Albums / Playlists shelves)
     * 2) Runs dedicated Songs-filtered search in parallel so official songs populate first instead of random YouTube videos
     * 3) Separates Music Videos from official Songs and excludes podcasts/episodes/profiles.
     */
    static void searchAll(String query, Consumer<SearchBundle> cb) {
        if (query == null || query.trim().isEmpty()) {
            Spotify.MAIN.post(() -> cb.accept(new SearchBundle()));
            return;
        }
        final String cleanQ = query.trim();
        if (testFixtures != null) {
            SearchBundle b = new SearchBundle();
            List<Widgets.Item> list = testFixtures.apply("search:" + cleanQ);
            if (list != null) {
                for (Widgets.Item it : list) classifyIntoBundle(it, b, false);
            }
            Spotify.MAIN.post(() -> cb.accept(b));
            return;
        }
        IO.execute(() -> {
            runSearchAll(cleanQ, cb);
        });
    }

    private static void runSearchAll(String cleanQ, Consumer<YouTubeMusic.SearchBundle> cb) {
        SearchBundle bundle = new SearchBundle();
        boolean useAuth = signedIn(app);
        java.util.concurrent.Future<JSONObject> fAll = IO.submit(() -> {
            try {
                JSONObject req = new JSONObject().put("context", webRemixContext()).put("query", cleanQ);
                JSONObject r = postJson(API_BASE + "search?prettyPrint=false", req, null, useAuth);
                if (r == null && useAuth) r = postJson(API_BASE + "search?prettyPrint=false", req, null, false);
                return r;
            } catch (Exception e) { return null; }
        });
        java.util.concurrent.Future<JSONObject> fSongs = IO.submit(() -> {
            try {
                JSONObject req = new JSONObject()
                        .put("context", webRemixContext())
                        .put("query", cleanQ)
                        .put("params", SEARCH_PARAMS_SONGS);
                JSONObject r = postJson(API_BASE + "search?prettyPrint=false", req, null, useAuth);
                if (r == null && useAuth) r = postJson(API_BASE + "search?prettyPrint=false", req, null, false);
                return r;
            } catch (Exception e) { return null; }
        });
        JSONObject allRes = null, songsRes = null;
        try { allRes = fAll.get(12, java.util.concurrent.TimeUnit.SECONDS); } catch (Exception ignored) {}
        try { songsRes = fSongs.get(12, java.util.concurrent.TimeUnit.SECONDS); } catch (Exception ignored) {}

        mergeSearchResults(allRes, bundle, songsRes);
        Spotify.MAIN.post(() -> cb.accept(bundle));
    }

    private static void mergeSearchResults(JSONObject allRes, YouTubeMusic.SearchBundle bundle, JSONObject songsRes) {
        if (allRes != null) {
            String geo = YtmVpn.extractGeoBlockReason(allRes);
            if (!geo.isEmpty()) { bundle.geoBlocked = true; bundle.geoReason = geo; }
            parseSearchResponse(allRes, bundle, false);
        }
        if (songsRes != null) {
            parseSearchResponse(songsRes, bundle, true);
        }
        // If songs are still empty but videos were found, promote videos into tracks so playback is never dead
        if (bundle.tracks.isEmpty() && !bundle.videos.isEmpty()) {
            bundle.tracks.addAll(bundle.videos);
            bundle.videos.clear();
        }
        if (bundle.isEmpty() && !bundle.geoBlocked && YtmVpn.isKoreaIpRestriction(app, "")) {
            bundle.geoBlocked = true;
        }
    }

    /** Shelf-aware YouTube Music search parser (handles Top Result card + Songs / Videos / Artists / Albums / Playlists). */
    static void parseSearchResponse(JSONObject response, SearchBundle bundle, boolean songsOnly) {
        if (response == null || bundle == null) return;
        if (!songsOnly) {
            readTopResult(response, bundle);
        }

        // 2) Walk each musicShelfRenderer using its actual section title so Songs & Videos never mix!
        List<JSONObject> shelves = new ArrayList<>();
        collectByKey(response, "musicShelfRenderer", shelves);
        if (readSearchShelves(shelves, songsOnly, bundle)) return;
        // Fallback if InnerTube omitted musicShelfRenderer wrappers
        List<Widgets.Item> flat = new ArrayList<>();
        extractAnyItemsRecursive(response, flat, songsOnly ? 18 : 35);
        for (Widgets.Item it : flat) {
            if (!songsOnly || it.track != null) classifyIntoBundle(it, bundle, false);
        }
    }

    private static void readTopResult(JSONObject response, YouTubeMusic.SearchBundle bundle) {
        // 1) Parse Top Result card (musicCardShelfRenderer) — previously dropped completely!
        List<JSONObject> cards = new ArrayList<>();
        collectByKey(response, "musicCardShelfRenderer", cards);
        for (JSONObject card : cards) {
            Widgets.Item top = parseTopResultCard(card);
            if (top != null && bundle.topResult == null) {
                bundle.topResult = top;
                classifyIntoBundle(top, bundle, false);
            }
            // Top result often embeds 2-3 official top songs inside card.contents
            JSONArray sub = card.optJSONArray("contents");
            if (sub != null) {
                List<Widgets.Item> subItems = new ArrayList<>();
                extractAnyItemsRecursive(sub, subItems, 6);
                for (Widgets.Item si : subItems) classifyIntoBundle(si, bundle, false);
            }
        }
    }

    private static boolean readSearchShelves(List<JSONObject> shelves, boolean songsOnly, YouTubeMusic.SearchBundle bundle) {
        if (!shelves.isEmpty()) {
            for (JSONObject shelf : shelves) {
                String stitle = extractText(shelf.optJSONObject("title")).toLowerCase(Locale.ROOT);
                if (!songsOnly && isNonMusicShelf(stitle)) continue;
                boolean isVideoShelf = !songsOnly && isVideoShelfTitle(stitle);
                boolean isSongShelf = songsOnly || isSongShelfTitle(stitle);
                List<Widgets.Item> shelfItems = new ArrayList<>();
                extractAnyItemsRecursive(shelf.optJSONArray("contents"), shelfItems, songsOnly ? 18 : 15);
                for (Widgets.Item item : shelfItems) {
                    if (songsOnly) {
                        if (item.track != null && bundle.tracks.size() < 20) classifyIntoBundle(item, bundle, false);
                    } else if (isVideoShelf) {
                        classifyIntoBundle(item, bundle, true);
                    } else if (isSongShelf) {
                        classifyIntoBundle(item, bundle, false);
                    } else {
                        classifyIntoBundle(item, bundle, false);
                    }
                }
            }
            return true;
        }
        return false;
    }

    private static boolean isSongShelfTitle(String low) {
        return low.equals("노래") || low.equals("곡") || low.equals("songs") || low.equals("tracks")
                || low.contains("인기 곡") || low.contains("top songs");
    }

    private static boolean isVideoShelfTitle(String low) {
        return low.equals("동영상") || low.equals("뮤직비디오") || low.equals("videos") || low.contains("video");
    }

    private static boolean isNonMusicShelf(String low) {
        return low.contains("에피소드") || low.contains("팟캐스트") || low.contains("프로필")
                || low.contains("episodes") || low.contains("podcasts") || low.contains("profiles");
    }

    /** Parses YouTube Music's #1 "Top Result" card (musicCardShelfRenderer). */
    static Widgets.Item parseTopResultCard(JSONObject card) {
        if (card == null) return null;
        String title = extractText(card.optJSONObject("title"));
        String sub = extractText(card.optJSONObject("subtitle"));
        if (title.isEmpty()) return null;
        String thumb = extractBestThumb(card, "");
        JSONObject onTap = card.optJSONObject("onTap");
        if (onTap == null) onTap = firstRunNavEndpoint(card.optJSONObject("title"));
        if (onTap != null) {
            JSONObject be = onTap.optJSONObject("browseEndpoint");
            if (be != null) {
                String bid = be.optString("browseId", "");
                String pt = pageTypeOf(be);
                if (!bid.isEmpty() && !bid.startsWith("FE") && !isPodcastOrEpisodePageType(pt, bid)) {
                    return buildBrowseItem(bid, pt, title, sub, thumb);
                }
            }
            JSONObject we = onTap.optJSONObject("watchEndpoint");
            if (we != null) {
                String vid = we.optString("videoId", "");
                if (!vid.isEmpty()) {
                    Widgets.Item it = buildItem(vid, title, cleanSubtitleArtist(sub), "", thumb, parseDurationFromText(sub));
                    enrichTrackLinks(card.optJSONObject("subtitle"), it.track);
                    enrichTrackLinks(card.optJSONObject("menu"), it.track);
                    return it;
                }
            }
        }
        return null;
    }

    private static void classifyIntoBundle(Widgets.Item item, SearchBundle bundle, boolean asVideo) {
        if (item == null) return;
        if (item.track != null || "ytm_track".equals(item.type)) {
            if (asVideo) {
                if (!containsId(bundle.tracks, item.id) && !containsId(bundle.videos, item.id)) bundle.videos.add(item);
            } else {
                if (!containsId(bundle.tracks, item.id)) bundle.tracks.add(item);
                // Remove duplicate from videos if official song version was added
                bundle.videos.removeIf(v -> item.id != null && item.id.equals(v.id));
            }
        } else if ("ytm_artist".equals(item.type)) {
            if (!containsId(bundle.artists, item.id)) bundle.artists.add(item);
        } else if ("ytm_album".equals(item.type)) {
            if (!containsId(bundle.albums, item.id)) bundle.albums.add(item);
        } else if ("ytm_playlist".equals(item.type)) {
            if (!containsId(bundle.playlists, item.id)) bundle.playlists.add(item);
        }
    }

    /** Resolves an artist's public YouTube Music channel browseId (UC...) by name when a track lacks artistUri. */
    static void resolveArtistBrowseId(String artistName, Consumer<String> cb) {
        if (artistName == null || artistName.trim().isEmpty()) {
            Spotify.MAIN.post(() -> cb.accept(""));
            return;
        }
        final String clean = artistName.split(",|&|feat\\.|ft\\.")[0].trim();
        if (testFixtures != null) {
            List<Widgets.Item> list = testFixtures.apply("search:" + clean);
            String found = "";
            if (list != null) {
                for (Widgets.Item it : list) {
                    if ("ytm_artist".equals(it.type) && it.id != null && !it.id.isEmpty()) { found = it.id; break; }
                }
            }
            final String out = found;
            Spotify.MAIN.post(() -> cb.accept(out));
            return;
        }
        IO.execute(() -> {
            findArtist(clean, cb);
        });
    }

    private static void findArtist(String clean, Consumer<String> cb) {
        String found = "";
        found = searchArtistId(clean, found);
        final String out = found;
        Spotify.MAIN.post(() -> cb.accept(out));
    }

    private static String searchArtistId(String clean, String found) {
        try {
            JSONObject req = new JSONObject()
                    .put("context", webRemixContext())
                    .put("query", clean)
                    .put("params", "EgWKAQIgAWoKEAMQBBAJEAoQBQ==");
            JSONObject response = postJson(API_BASE + "search?prettyPrint=false", req, null, false);
            if (response == null) {
                JSONObject req2 = new JSONObject().put("context", webRemixContext()).put("query", clean);
                response = postJson(API_BASE + "search?prettyPrint=false", req2, null, false);
            }
            if (response != null) {
                List<Widgets.Item> all = new ArrayList<>();
                extractAnyItemsRecursive(response, all, 20);
                for (Widgets.Item it : all) {
                    if ("ytm_artist".equals(it.type) && it.id != null && !it.id.isEmpty()) {
                        found = normalizeArtistBrowseId(it.id);
                        break;
                    }
                }
                if (found.isEmpty()) {
                    for (Widgets.Item it : all) {
                        if (it.track != null && it.track.artistUri != null && it.track.artistUri.startsWith("ytm:browse:")) {
                            found = normalizeArtistBrowseId(it.track.artistUri.substring(11));
                            break;
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
        return found;
    }

    /** Strips library-only MPLA prefix (MPLAUC...) so artist pages load the FULL public channel (albums, singles, related). */
    static String normalizeArtistBrowseId(String bid) {
        if (bid == null) return "";
        if (bid.startsWith("MPLA") && bid.length() > 6) return bid.substring(4);
        return bid;
    }

    /**
     * {@code more} (may be null) gets the songs after the first page as each further page arrives, so a long playlist
     * shows after one request. Without it {@code cb} waits for the complete list.
     */
    static void fetchDetail(String rawBrowseId, String fallbackTitle, String fallbackSubtitle, String fallbackImage, String fallbackType,
                            Consumer<DetailData> cb, Consumer<List<Widgets.Item>> more) {
        if (rawBrowseId == null || rawBrowseId.isEmpty()) {
            Spotify.MAIN.post(() -> cb.accept(null));
            return;
        }
        final String resolvedType = fallbackType != null ? fallbackType : typeFromBrowseId(rawBrowseId, null);
        final String browseId = "ytm_artist".equals(resolvedType) ? normalizeArtistBrowseId(rawBrowseId) : rawBrowseId;
        if (testFixtures != null) {
            detailFromFixture(browseId, resolvedType, fallbackTitle, fallbackSubtitle, fallbackImage, cb);
            return;
        }
        Object[] saved = DETAILS.get(browseId);
        if (saved != null && SystemClock.elapsedRealtime() - (long) saved[1] < DETAIL_MS) {
            DetailData copy = copyOf((DetailData) saved[0]);
            Spotify.MAIN.post(() -> cb.accept(copy));
            return;
        }
        IO.execute(() -> {
            loadDetail(browseId, resolvedType, fallbackTitle, fallbackSubtitle, fallbackImage, more, cb);
        });
    }

    private static void detailFromFixture(String browseId, String resolvedType, String fallbackTitle, String fallbackSubtitle,
            String fallbackImage, Consumer<YouTubeMusic.DetailData> cb) {
        DetailData detail = new DetailData();
        detail.browseId = browseId;
        detail.type = resolvedType;
        detail.title = fallbackTitle != null ? fallbackTitle : "";
        detail.subtitle = fallbackSubtitle != null ? fallbackSubtitle : "";
        detail.image = fallbackImage != null ? fallbackImage : "";
        List<Widgets.Item> list = testFixtures.apply("browse:" + browseId);
        if (list == null || list.isEmpty()) list = testFixtures.apply("charts");
        if (list != null) {
            for (Widgets.Item it : list) {
                if (it.track != null) detail.tracks.add(it);
                else {
                    List<Widgets.Item> alb = detail.shelves.computeIfAbsent("앨범", k -> new ArrayList<>());
                    alb.add(it);
                }
            }
        }
        Spotify.MAIN.post(() -> cb.accept(detail));
        return;
    }

    private static void loadDetail(String browseId, String resolvedType, String fallbackTitle, String fallbackSubtitle,
            String fallbackImage, Consumer<List<Widgets.Item>> more, Consumer<YouTubeMusic.DetailData> cb) {
        DetailData detail = new DetailData();
        detail.browseId = browseId;
        detail.type = resolvedType;
        detail.title = fallbackTitle != null ? fallbackTitle : "";
        detail.subtitle = fallbackSubtitle != null ? fallbackSubtitle : "";
        detail.image = fallbackImage != null ? fallbackImage : "";
        String continuation = "";
        try {
            JSONObject req = new JSONObject().put("context", webRemixContext()).put("browseId", browseId);
            JSONObject res = postJson(API_BASE + "browse?prettyPrint=false", req, null, true);
            if (res != null) {
                parseDetailResponse(res, detail);
                if (!"ytm_artist".equals(detail.type)) continuation = findContinuationToken(res);
            }
            if (more == null) fetchRemainingSongs(detail, continuation, null);
            if ("ytm_artist".equals(detail.type) && detail.shelves.isEmpty() && detail.title != null && !detail.title.isEmpty()) addShelvesFromSearch(detail);
        } catch (Exception ignored) {}
        if (more == null) { rememberDetail(detail); Spotify.MAIN.post(() -> cb.accept(detail)); return; }
        // the page shows d from here on, so the further pages are gathered in a copy
        DetailData rest = copyOf(detail);
        Spotify.MAIN.post(() -> cb.accept(detail));
        if (fetchRemainingSongs(rest, continuation, more)) rememberDetail(rest);
        Spotify.MAIN.post(() -> {
            detail.sent = rest.sent;
            detail.complete = rest.complete;
            if (detail.onComplete != null) detail.onComplete.run();
        });
    }

    /** Albums, playlists and artists opened in the last minutes: going back to one shows it without a request. */
    private static final Map<String, Object[]> DETAILS = Collections.synchronizedMap(new LinkedHashMap<String, Object[]>(32, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Object[]> e) { return size() > 24; }
    });
    private static final long DETAIL_MS = 10 * 60_000L;

    static void forgetDetails() { DETAILS.clear(); }

    private static void rememberDetail(DetailData d) {
        if (d.tracks.isEmpty() && d.shelves.isEmpty()) return;
        DETAILS.put(d.browseId, new Object[]{d, SystemClock.elapsedRealtime()});
    }

    private static DetailData copyOf(DetailData from) {
        DetailData detail = new DetailData();
        detail.browseId = from.browseId;
        detail.type = from.type;
        detail.title = from.title;
        detail.subtitle = from.subtitle;
        detail.image = from.image;
        detail.artistBrowseId = from.artistBrowseId;
        detail.channelId = from.channelId;
        detail.subscribed = from.subscribed;
        detail.meta = from.meta;
        detail.told = from.told;
        detail.sent = from.sent;
        detail.complete = from.complete;
        detail.subscriberText = from.subscriberText;
        detail.tracks.addAll(from.tracks);
        detail.shelves.putAll(from.shelves);
        return detail;
    }

    /** Follows a long playlist's continuation links; every page is added to {@code d} and, if given, handed to {@code more}.
     *  False when a page could not be loaded, so the list is cut short. */
    private static boolean fetchRemainingSongs(DetailData detail, String firstToken, Consumer<List<Widgets.Item>> more) {
        java.util.Set<String> followed = new java.util.HashSet<>();
        String token = firstToken;
        try {
            for (int page = 0; page < 25 && !token.isEmpty() && detail.tracks.size() < 2500 && followed.add(token); page++) {
                int before = detail.tracks.size();
                JSONObject res = browseNext(token);
                if (res == null) return false;
                parseDetailContinuationTracks(res, detail);
                if (detail.tracks.size() == before) return true;
                if (more != null) {
                    List<Widgets.Item> batch = new ArrayList<>(detail.tracks.subList(before, detail.tracks.size()));
                    Spotify.MAIN.post(() -> more.accept(batch));
                }
                token = findContinuationToken(res);
            }
            detail.complete = token.isEmpty();
            return true;
        } catch (Exception e) { return false; }
    }

    /** An artist page without albums / singles shelves (e.g. a topic channel) gets them from a search for the name. */
    private static void addShelvesFromSearch(DetailData detail) {
        try {
            JSONObject req = new JSONObject().put("context", webRemixContext()).put("query", detail.title);
            JSONObject response = postJson(API_BASE + "search?prettyPrint=false", req, null, false);
            if (response == null) return;
            List<Widgets.Item> found = new ArrayList<>(), albums = new ArrayList<>(), playlists = new ArrayList<>();
            extractAnyItemsRecursive(response, found, 40);
            for (Widgets.Item it : found) {
                if ("ytm_album".equals(it.type) && !containsId(albums, it.id)) albums.add(it);
                else if ("ytm_playlist".equals(it.type) && !containsId(playlists, it.id)) playlists.add(it);
            }
            if (!albums.isEmpty()) detail.shelves.put("앨범", albums);
            if (!playlists.isEmpty()) detail.shelves.put("재생목록", playlists);
        } catch (Exception ignored) {}
    }

    static void parseDetailResponse(JSONObject response, DetailData detail) {
        if (response == null || detail == null) return;
        // 1) Header metadata (include musicVisualHeaderRenderer used by YTM Artist pages!)
        List<JSONObject> hdrs = new ArrayList<>();
        collectByKey(response, "musicResponsiveHeaderRenderer", hdrs);
        if (hdrs.isEmpty()) collectByKey(response, "musicDetailHeaderRenderer", hdrs);
        if (hdrs.isEmpty()) collectByKey(response, "musicImmersiveHeaderRenderer", hdrs);
        if (hdrs.isEmpty()) collectByKey(response, "musicVisualHeaderRenderer", hdrs);
        String headerArtist = "";
        headerArtist = readHeader(hdrs, detail, headerArtist);
        // subscribe button of an artist / channel header
        readSubscribeButton(response, detail);
        if ("ytm_artist".equals(detail.type) && detail.artistBrowseId.isEmpty() && detail.browseId != null) {
            detail.artistBrowseId = normalizeArtistBrowseId(detail.browseId);
        }
        if (headerArtist.isEmpty() || "YouTube Music".equals(headerArtist)) {
            if ("ytm_artist".equals(detail.type)) headerArtist = detail.title;
            else headerArtist = cleanSubtitleArtist(detail.subtitle);
        }

        // 2) Extract shelves & tracks
        Map<String, List<Widgets.Item>> rawShelves = new LinkedHashMap<>();
        extractShelvesAny(response, rawShelves);
        boolean isArtist = "ytm_artist".equals(detail.type);
        readShelf(rawShelves, detail, isArtist, headerArtist);
        // Fallback: album pages sometimes place tracks directly in musicShelfRenderer without shelf headers
        readLooseTracks(detail, response, headerArtist);
    }

    private static final java.util.regex.Pattern SONG_COUNT = java.util.regex.Pattern.compile(
            "(?:트랙\\s*)([\\d,]+)\\s*개|([\\d,]+)\\s*(?:곡|曲|(?:songs?|tracks?)\\b)", java.util.regex.Pattern.CASE_INSENSITIVE);

    /** The number in "… • 50곡", "트랙 61개", "61 songs" or "50 曲"; 0 when there is none. Same rule as on the PC. */
    static int songCount(String text) {
        java.util.regex.Matcher hit = SONG_COUNT.matcher(text == null ? "" : text);
        if (!hit.find()) return 0;
        String n = (hit.group(1) != null ? hit.group(1) : hit.group(2)).replace(",", "");
        try { return Integer.parseInt(n); } catch (NumberFormatException e) { return 0; }
    }

    private static String readHeader(List<JSONObject> hdrs, YouTubeMusic.DetailData detail, String headerArtist) {
        if (!hdrs.isEmpty()) {
            JSONObject h = hdrs.get(0);
            String ht = extractText(h.optJSONObject("title"));
            if (!ht.isEmpty()) detail.title = ht;
            String hs = extractText(h.optJSONObject("subtitle"));
            String strap = extractText(h.optJSONObject("straplineTextOne"));
            // Extract artist browseId from header strapline/subtitle so album tracks inherit clickable artistUri
            String foundArBid = extractArtistBrowseIdFromRuns(h.optJSONObject("straplineTextOne"));
            if (foundArBid.isEmpty()) foundArBid = extractArtistBrowseIdFromRuns(h.optJSONObject("subtitle"));
            if (!foundArBid.isEmpty()) detail.artistBrowseId = normalizeArtistBrowseId(foundArBid);
            if (!strap.isEmpty()) {
                headerArtist = cleanSubtitleArtist(strap);
                detail.subtitle = hs.isEmpty() ? strap : (strap + " · " + hs);
            } else if (!hs.isEmpty()) {
                detail.subtitle = hs;
                headerArtist = cleanSubtitleArtist(hs);
            }
            String sec = extractText(h.optJSONObject("secondSubtitle"));
            if (sec.isEmpty()) sec = extractText(h.optJSONObject("description"));
            if (!sec.isEmpty()) detail.meta = sec;
            detail.told = songCount(extractText(h.optJSONObject("secondSubtitle")));
            if (detail.told == 0) detail.told = songCount(hs);
            // Strictly read the primary header "thumbnail" first so straplineThumbnail (artist avatar) NEVER overwrites album cover!
            String img = extractDirectThumb(h.optJSONObject("thumbnail"));
            if (img.isEmpty() && "ytm_artist".equals(detail.type)) {
                img = extractDirectThumb(h.optJSONObject("foregroundThumbnail"));
            }
            if (img.isEmpty()) img = extractBestThumb(h, "");
            if (!img.isEmpty() && !img.endsWith("/hqdefault.jpg")) detail.image = img;
        }
        return headerArtist;
    }

    private static void readSubscribeButton(JSONObject response, YouTubeMusic.DetailData detail) {
        List<JSONObject> subs = new ArrayList<>();
        collectByKey(response, "subscribeButtonRenderer", subs);
        if (!subs.isEmpty()) {
            JSONObject sb = subs.get(0);
            String cid = sb.optString("channelId", "");
            if (cid.isEmpty() && detail.browseId != null && detail.browseId.startsWith("UC")) cid = detail.browseId;
            if (!cid.isEmpty()) {
                detail.channelId = cid;
                detail.subscribed = sb.optBoolean("subscribed", false);
                detail.subscriberText = extractText(sb.optJSONObject("subscriberCountText"));
                if (detail.subscriberText.isEmpty()) detail.subscriberText = extractText(sb.optJSONObject("shortSubscriberCountText"));
            }
        }
    }

    private static void readShelf(Map<String, List<Widgets.Item>> rawShelves, YouTubeMusic.DetailData detail, boolean isArtist, String headerArtist) {
        for (Map.Entry<String, List<Widgets.Item>> e : rawShelves.entrySet()) {
            List<Widgets.Item> tracksInShelf = new ArrayList<>();
            List<Widgets.Item> entitiesInShelf = new ArrayList<>();
            for (Widgets.Item it : e.getValue()) {
                if (it.track != null) tracksInShelf.add(it);
                else entitiesInShelf.add(it);
            }
            if (!entitiesInShelf.isEmpty()) {
                List<Widgets.Item> bucket = detail.shelves.get(e.getKey());
                if (bucket == null) detail.shelves.put(e.getKey(), entitiesInShelf);
                else for (Widgets.Item x : entitiesInShelf) if (!containsId(bucket, x.id)) bucket.add(x);
            }
            detail.sent += tracksInShelf.size();
            if (!tracksInShelf.isEmpty()) {
                if (detail.tracks.isEmpty() || !isArtist) {
                    for (Widgets.Item tr : tracksInShelf) {
                        decorateAlbumTrack(tr, detail, headerArtist);
                        if (!containsId(detail.tracks, tr.id)) detail.tracks.add(tr);
                    }
                } else {
                    // Secondary track/video shelves on Artist page (e.g. Videos / Live performances)
                    for (Widgets.Item tr : tracksInShelf) decorateAlbumTrack(tr, detail, headerArtist);
                    detail.shelves.put(e.getKey(), tracksInShelf);
                }
            }
        }
    }

    private static void readLooseTracks(YouTubeMusic.DetailData detail, JSONObject response, String headerArtist) {
        if (detail.tracks.isEmpty()) {
            List<Widgets.Item> all = new ArrayList<>();
            extractAnyItemsRecursive(response, all, 500);
            for (Widgets.Item it : all) {
                if (it.track != null) {
                    detail.sent++;
                    decorateAlbumTrack(it, detail, headerArtist);
                    if (!containsId(detail.tracks, it.id)) detail.tracks.add(it);
                }
            }
        }
    }

    static void parseDetailContinuationTracks(JSONObject response, DetailData detail) {
        if (response == null || detail == null) return;
        String headerArtist = cleanSubtitleArtist(detail.subtitle);
        List<Widgets.Item> all = new ArrayList<>();
        extractAnyItemsRecursive(response, all, 500);
        for (Widgets.Item it : all) {
            if (it.track != null) {
                detail.sent++;
                decorateAlbumTrack(it, detail, headerArtist);
                if (!containsId(detail.tracks, it.id)) detail.tracks.add(it);
            }
        }
    }

    private static String extractArtistBrowseIdFromRuns(JSONObject textNode) {
        if (textNode == null) return "";
        JSONArray runs = textNode.optJSONArray("runs");
        if (runs == null) return "";
        for (int i = 0; i < runs.length(); i++) {
            JSONObject r = runs.optJSONObject(i);
            if (r == null) continue;
            JSONObject nav = r.optJSONObject("navigationEndpoint");
            JSONObject be = nav == null ? null : nav.optJSONObject("browseEndpoint");
            if (be == null) continue;
            String bid = be.optString("browseId", "");
            String pt = pageTypeOf(be);
            if ("MUSIC_PAGE_TYPE_ARTIST".equals(pt) || bid.startsWith("UC") || bid.startsWith("MPLA")) {
                return bid;
            }
        }
        return "";
    }

    private static void decorateAlbumTrack(Widgets.Item item, DetailData detail, String headerArtist) {
        if (item == null || item.track == null) return;
        Player.Track t = item.track;
        if ((t.artist == null || t.artist.isEmpty() || "YouTube Music".equals(t.artist))
                && headerArtist != null && !headerArtist.isEmpty() && !"YouTube Music".equals(headerArtist)) {
            t.artist = headerArtist;
            item.subtitle = headerArtist;
        }
        if ((t.artistUri == null || t.artistUri.isEmpty()) && detail.artistBrowseId != null && !detail.artistBrowseId.isEmpty()) {
            t.artistUri = "ytm:browse:" + detail.artistBrowseId;
        }
        if ("ytm_album".equals(detail.type)) {
            if (t.album == null || t.album.isEmpty()) t.album = detail.title;
            if (t.albumUri == null || t.albumUri.isEmpty()) t.albumUri = "ytm:browse:" + detail.browseId;
            if (detail.image != null && !detail.image.isEmpty()
                    && (t.art == null || t.art.isEmpty() || t.art.contains("i.ytimg.com/vi/"))) {
                t.art = detail.image;
                t.artSmall = detail.image;
                item.image = detail.image;
            }
        }
    }

    /** Real-time autocomplete suggestions via YouTube Music native InnerTube API (with Google Suggest fallback). */
    static void fetchSuggestions(String query, Consumer<List<String>> cb) {
        if (query == null || query.trim().isEmpty()) {
            Spotify.MAIN.post(() -> cb.accept(Collections.emptyList()));
            return;
        }
        final String q = query.trim();
        IO.execute(() -> {
            loadSuggestions(q, cb);
        });
    }

    private static void loadSuggestions(String q, Consumer<List<String>> cb) {
        List<String> out = new ArrayList<>();
        // 1) Native YouTube Music search suggestions (music-specific, excludes generic YouTube vlogs/shorts)
        readYtmSuggestions(q, out);
        // 2) Fallback: Google/YouTube Suggest API if native YTM returned empty
        readGoogleSuggestions(out, q);
        Spotify.MAIN.post(() -> cb.accept(out));
    }

    private static void readYtmSuggestions(String q, List<String> out) {
        try {
            JSONObject req = new JSONObject()
                    .put("context", webRemixContext())
                    .put("input", q);
            JSONObject response = postJson(API_BASE + "music/get_search_suggestions?prettyPrint=false", req, null, signedIn(app));
            if (response != null) {
                List<JSONObject> srs = new ArrayList<>();
                collectByKey(response, "searchSuggestionRenderer", srs);
                collectByKey(response, "historySuggestionRenderer", srs);
                for (JSONObject sr : srs) {
                    String text = extractText(sr.optJSONObject("suggestion"));
                    if (text.isEmpty()) {
                        JSONObject nav = sr.optJSONObject("navigationEndpoint");
                        JSONObject se = nav == null ? null : nav.optJSONObject("searchEndpoint");
                        if (se != null) text = se.optString("query", "").trim();
                    }
                    if (!text.isEmpty() && !out.contains(text)) out.add(text);
                    if (out.size() >= 8) break;
                }
            }
        } catch (Exception ignored) {}
    }

    private static void readGoogleSuggestions(List<String> out, String query) {
        if (out.isEmpty()) {
            try {
                String hl = Locale.getDefault().getLanguage();
                String url = "https://suggestqueries.google.com/complete/search?client=firefox&ds=yt&hl="
                        + Spotify.enc(hl.isEmpty() ? "ko" : hl) + "&q=" + Spotify.enc(query);
                HttpURLConnection h = YtmVpn.openConnection(url);
                h.setConnectTimeout(3500);
                h.setReadTimeout(4500);
                try {
                    if (h.getResponseCode() == 200) {
                        String body = Spotify.read(h.getInputStream());
                        JSONArray root = new JSONArray(body);
                        if (root.length() >= 2) {
                            JSONArray arr = root.optJSONArray(1);
                            if (arr != null) {
                                for (int i = 0; i < Math.min(8, arr.length()); i++) {
                                    String s = arr.optString(i, "").trim();
                                    if (!s.isEmpty() && !out.contains(s)) out.add(s);
                                }
                            }
                        }
                    }
                } finally { h.disconnect(); }
            } catch (Exception ignored) {}
        }
    }

    // ---------------------------------------------------------------- JSON shelf/track extraction
    private static void extractShelves(JSONObject root, Map<String, List<Widgets.Item>> out) {
        extractShelvesAny(root, out);
    }

    /** Extracts ONLY the shelf's clean title (ignoring strapline account name and moreContentButton "더보기"/"모두 재생"). */
    static String extractShelfTitle(JSONObject shelf) {
        if (shelf == null) return "";
        JSONObject hdr = shelf.optJSONObject("header");
        String title = "";
        if (hdr != null) {
            JSONObject basic = hdr.optJSONObject("musicCarouselShelfBasicHeaderRenderer");
            if (basic != null) title = extractText(basic.optJSONObject("title"));
            if (title.isEmpty()) {
                JSONObject gridH = hdr.optJSONObject("gridHeaderRenderer");
                if (gridH != null) title = extractText(gridH.optJSONObject("title"));
            }
            if (title.isEmpty()) title = extractText(hdr.optJSONObject("title"));
        }
        if (title.isEmpty()) title = extractText(shelf.optJSONObject("title"));
        title = title.replaceAll("\\s*(더보기|모두 재생|모두 보기|More|Play all|See all)$", "").trim();
        return title;
    }

    private static void extractShelvesAny(JSONObject root, Map<String, List<Widgets.Item>> out) {
        List<JSONObject> shelves = new ArrayList<>();
        collectByKey(root, "musicCarouselShelfRenderer", shelves);
        collectByKey(root, "musicShelfRenderer", shelves);
        collectByKey(root, "gridRenderer", shelves);
        for (JSONObject shelf : shelves) {
            String title = extractShelfTitle(shelf);
            if (title.isEmpty()) title = "YouTube Music";
            List<Widgets.Item> items = new ArrayList<>();
            extractAnyItemsRecursive(shelf, items, 25);
            if (!items.isEmpty()) {
                List<Widgets.Item> existing = out.get(title);
                if (existing == null) out.put(title, items);
                else for (Widgets.Item x : items) if (!containsId(existing, x.id)) existing.add(x);
            }
        }
    }

    private static void extractAnyItemsRecursive(Object node, List<Widgets.Item> out, int limit) {
        if (out.size() >= limit || node == null) return;
        if (node instanceof JSONObject) {
            JSONObject json = (JSONObject) node;
            JSONObject rli = json.optJSONObject("musicResponsiveListItemRenderer");
            if (rli != null) {
                Widgets.Item it = parseListItemAny(rli);
                if (it != null && !containsId(out, it.id)) out.add(it);
                return;
            }
            JSONObject two = json.optJSONObject("musicTwoRowItemRenderer");
            if (two != null) {
                Widgets.Item it = parseTwoRowItemAny(two);
                if (it != null && !containsId(out, it.id)) out.add(it);
                return;
            }
            java.util.Iterator<String> it = json.keys();
            while (it.hasNext() && out.size() < limit) extractAnyItemsRecursive(json.opt(it.next()), out, limit);
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length() && out.size() < limit; i++) extractAnyItemsRecursive(a.opt(i), out, limit);
        }
    }

    /** Extracts browseEndpoint's pageType (e.g. MUSIC_PAGE_TYPE_ALBUM / ARTIST / PLAYLIST). */
    private static String pageTypeOf(JSONObject browseEndpoint) {
        if (browseEndpoint == null) return "";
        JSONObject cfg = browseEndpoint.optJSONObject("browseEndpointContextSupportedConfigs");
        JSONObject mc = cfg == null ? null : cfg.optJSONObject("browseEndpointContextMusicConfig");
        return mc == null ? "" : mc.optString("pageType", "");
    }

    private static String typeFromBrowseId(String browseId, String pageType) {
        if (pageType != null && !pageType.isEmpty()) {
            if ("MUSIC_PAGE_TYPE_ALBUM".equals(pageType)) return "ytm_album";
            if ("MUSIC_PAGE_TYPE_ARTIST".equals(pageType) || "MUSIC_PAGE_TYPE_USER_CHANNEL".equals(pageType)) return "ytm_artist";
            if ("MUSIC_PAGE_TYPE_PLAYLIST".equals(pageType)) return "ytm_playlist";
        }
        if (browseId == null) return "ytm_playlist";
        if (browseId.startsWith("MPREb_") || browseId.startsWith("OLAK")) return "ytm_album";
        if (browseId.startsWith("UC") || browseId.startsWith("MPLA")) return "ytm_artist";
        return "ytm_playlist";
    }

    private static boolean isPodcastOrEpisodePageType(String pageType, String browseId) {
        if ("MUSIC_PAGE_TYPE_NON_MUSIC_AUDIO_TRACK_PAGE".equals(pageType)
                || "MUSIC_PAGE_TYPE_PODCAST_SHOW_DETAIL_PAGE".equals(pageType)
                || "MUSIC_PAGE_TYPE_USER_CHANNEL".equals(pageType) && browseId != null && browseId.startsWith("MPSP")) {
            return true;
        }
        return browseId != null && (browseId.startsWith("MPED") || browseId.startsWith("MPSP"));
    }

    /**
     * Parses a musicResponsiveListItemRenderer with browseEndpoint checked FIRST so albums, playlists, and artists
     * never get misclassified as tracks when they contain a quick-play overlay or menu videoId.
     */
    static Widgets.Item parseListItemAny(JSONObject rli) {
        if (rli == null) return null;
        JSONObject nav = rli.optJSONObject("navigationEndpoint");
        JSONObject be = nav == null ? null : nav.optJSONObject("browseEndpoint");
        JSONArray cols = rli.optJSONArray("flexColumns");
        if (be == null && cols != null && cols.length() > 0) {
            JSONObject c0Nav = firstRunNavEndpoint(cols.optJSONObject(0));
            if (c0Nav != null) be = c0Nav.optJSONObject("browseEndpoint");
        }
        if (be != null) {
            String bid = be.optString("browseId", "");
            String pt = pageTypeOf(be);
            if (isPodcastOrEpisodePageType(pt, bid)) return null;
            if (!bid.isEmpty() && !bid.startsWith("FE")) {
                String title = cols != null && cols.length() > 0 ? extractText(cols.optJSONObject(0)) : "";
                String sub = cols != null && cols.length() > 1 ? extractText(cols.optJSONObject(1)) : "";
                if (!title.isEmpty()) {
                    return buildBrowseItem(bid, pt, title, sub, extractBestThumb(rli, ""));
                }
            }
        }
        Widgets.Item tr = parseListItem(rli);
        if (tr != null) return tr;
        String bid = findBrowseId(rli);
        if (bid.isEmpty() || isPodcastOrEpisodePageType("", bid)) return null;
        String title = cols != null && cols.length() > 0 ? extractText(cols.optJSONObject(0)) : "";
        String sub = cols != null && cols.length() > 1 ? extractText(cols.optJSONObject(1)) : "";
        if (title.isEmpty()) return null;
        return buildBrowseItem(bid, "", title, sub, extractBestThumb(rli, ""));
    }

    /**
     * Parses a musicTwoRowItemRenderer (Home/Explore/Recap/Library cards) checking its primary navigationEndpoint
     * FIRST so album/playlist/artist cards open their detail screen instead of playing an embedded preview videoId!
     */
    static Widgets.Item parseTwoRowItemAny(JSONObject two) {
        if (two == null) return null;
        JSONObject nav = two.optJSONObject("navigationEndpoint");
        JSONObject be = nav == null ? null : nav.optJSONObject("browseEndpoint");
        if (be == null) {
            JSONObject tNav = firstRunNavEndpoint(two.optJSONObject("title"));
            if (tNav != null) be = tNav.optJSONObject("browseEndpoint");
        }
        if (be != null) {
            String bid = be.optString("browseId", "");
            String pt = pageTypeOf(be);
            if (isPodcastOrEpisodePageType(pt, bid)) return null;
            if (!bid.isEmpty() && !bid.startsWith("FE")) {
                String title = extractText(two.optJSONObject("title"));
                String sub = extractText(two.optJSONObject("subtitle"));
                if (!title.isEmpty()) {
                    return buildBrowseItem(bid, pt, title, sub, extractBestThumb(two, ""));
                }
            }
        }
        Widgets.Item tr = parseTwoRowItem(two);
        if (tr != null) return tr;
        String bid = findBrowseId(two);
        if (bid.isEmpty() || isPodcastOrEpisodePageType("", bid)) return null;
        String title = extractText(two.optJSONObject("title"));
        String sub = extractText(two.optJSONObject("subtitle"));
        if (title.isEmpty()) return null;
        return buildBrowseItem(bid, "", title, sub, extractBestThumb(two, ""));
    }

    private static JSONObject firstRunNavEndpoint(JSONObject node) {
        if (node == null) return null;
        JSONObject textObj = node.optJSONObject("text");
        if (textObj == null) {
            JSONObject fcr = node.optJSONObject("musicResponsiveListItemFlexColumnRenderer");
            if (fcr != null) textObj = fcr.optJSONObject("text");
        }
        if (textObj == null) textObj = node;
        JSONArray runs = textObj.optJSONArray("runs");
        if (runs == null || runs.length() == 0) return null;
        JSONObject r0 = runs.optJSONObject(0);
        return r0 == null ? null : r0.optJSONObject("navigationEndpoint");
    }

    private static Widgets.Item buildBrowseItem(String browseId, String pageType, String title, String subtitle, String thumb) {
        Widgets.Item it = new Widgets.Item();
        it.type = typeFromBrowseId(browseId, pageType);
        it.id = browseId;
        it.uri = "ytm:browse:" + browseId;
        it.title = title;
        it.subtitle = subtitle == null ? "" : subtitle;
        it.image = thumb;
        return it;
    }

    private static String findBrowseId(Object node) {
        if (node instanceof JSONObject) {
            JSONObject json = (JSONObject) node;
            String b = json.optString("browseId", "");
            if (b.length() >= 4 && !b.startsWith("FE")) return b;
            if (b.equals("VLLM") || b.startsWith("VL")) return b;
            java.util.Iterator<String> it = json.keys();
            while (it.hasNext()) {
                String k = it.next();
                if ("menu".equals(k)) continue;
                String f = findBrowseId(json.opt(k));
                if (!f.isEmpty()) return f;
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                String f = findBrowseId(a.opt(i));
                if (!f.isEmpty()) return f;
            }
        }
        return "";
    }

    private static void collectByKey(Object node, String key, List<JSONObject> out) {
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            if (o.has(key) && o.optJSONObject(key) != null) out.add(o.optJSONObject(key));
            java.util.Iterator<String> it = o.keys();
            while (it.hasNext()) collectByKey(o.opt(it.next()), key, out);
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) collectByKey(a.opt(i), key, out);
        }
    }

    private static boolean containsId(List<Widgets.Item> list, String id) {
        if (id == null) return false;
        for (Widgets.Item x : list) if (id.equals(x.id)) return true;
        return false;
    }

    /** Extracts linked artist & album browseIds/names from track subtitle runs so "Go to album/artist" works on YTM. */
    private static void enrichTrackLinks(Object node, Player.Track tr) {
        if (node == null || tr == null) return;
        if (node instanceof JSONObject) {
            enrichFromObject(node, tr);
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) enrichTrackLinks(a.opt(i), tr);
        }
    }

    private static void enrichFromObject(Object node, Player.Track tr) {
        JSONObject json = (JSONObject) node;
        JSONArray runs = json.optJSONArray("runs");
        if (enrichFromRuns(runs, tr)) return;
        // Also check menuNavigationItemRenderer (e.g., "Go to artist" / "Go to album" in YTM track menu)
        JSONObject mni = json.optJSONObject("menuNavigationItemRenderer");
        if (enrichFromMenu(mni, tr)) return;
        java.util.Iterator<String> it = json.keys();
        while (it.hasNext()) {
            String k = it.next();
            if ("overlay".equals(k) || "thumbnailOverlay".equals(k)) continue;
            enrichTrackLinks(json.opt(k), tr);
        }
    }

    private static boolean enrichFromRuns(JSONArray runs, Player.Track track) {
        if (runs != null) {
            for (int i = 0; i < runs.length(); i++) {
                JSONObject r = runs.optJSONObject(i);
                if (r == null) continue;
                JSONObject nav = r.optJSONObject("navigationEndpoint");
                JSONObject be = nav == null ? null : nav.optJSONObject("browseEndpoint");
                if (be == null) continue;
                String bid = be.optString("browseId", "");
                String pt = pageTypeOf(be);
                String txt = r.optString("text", "").trim();
                if (bid.isEmpty() || txt.isEmpty()) continue;
                if ("MUSIC_PAGE_TYPE_ALBUM".equals(pt) || bid.startsWith("MPREb_")) {
                    if (track.albumUri == null || track.albumUri.isEmpty()) {
                        track.albumUri = "ytm:browse:" + bid;
                        if (track.album == null || track.album.isEmpty()) track.album = txt;
                    }
                } else if ("MUSIC_PAGE_TYPE_ARTIST".equals(pt) || bid.startsWith("UC") || bid.startsWith("MPLA")) {
                    if (track.artistUri == null || track.artistUri.isEmpty()) {
                        track.artistUri = "ytm:browse:" + normalizeArtistBrowseId(bid);
                    }
                }
            }
            return true;
        }
        return false;
    }

    private static boolean enrichFromMenu(JSONObject mni, Player.Track track) {
        if (mni != null) {
            JSONObject nav = mni.optJSONObject("navigationEndpoint");
            JSONObject be = nav == null ? null : nav.optJSONObject("browseEndpoint");
            if (be != null) {
                String bid = be.optString("browseId", "");
                String pt = pageTypeOf(be);
                if (("MUSIC_PAGE_TYPE_ALBUM".equals(pt) || bid.startsWith("MPREb_"))
                        && (track.albumUri == null || track.albumUri.isEmpty())) {
                    track.albumUri = "ytm:browse:" + bid;
                } else if (("MUSIC_PAGE_TYPE_ARTIST".equals(pt) || bid.startsWith("UC") || bid.startsWith("MPLA"))
                        && (track.artistUri == null || track.artistUri.isEmpty())) {
                    track.artistUri = "ytm:browse:" + normalizeArtistBrowseId(bid);
                }
            }
            return true;
        }
        return false;
    }

    private static Widgets.Item parseListItem(JSONObject rli) {
        String vid = "";
        JSONObject pid = rli.optJSONObject("playlistItemData");
        if (pid != null) vid = pid.optString("videoId", "");
        JSONArray cols = rli.optJSONArray("flexColumns");
        if (vid.isEmpty() && cols != null && cols.length() > 0) {
            JSONObject c0Nav = firstRunNavEndpoint(cols.optJSONObject(0));
            JSONObject we = c0Nav == null ? null : c0Nav.optJSONObject("watchEndpoint");
            if (we != null) vid = we.optString("videoId", "");
        }
        if (vid.isEmpty()) vid = findVideoId(rli);
        if (vid.isEmpty()) return null;
        String title = cols != null && cols.length() > 0 ? extractText(cols.optJSONObject(0)) : "";
        String sub = cols != null && cols.length() > 1 ? extractText(cols.optJSONObject(1)) : "";
        if (title.isEmpty()) return null;
        String artist = cleanSubtitleArtist(sub);
        long durMs = parseDurationFromText(sub);
        if (durMs <= 0) {
            String fixed = extractText(rli.optJSONArray("fixedColumns"));
            durMs = parseDurationFromText(fixed);
        }
        String thumb = extractBestThumb(rli, vid);
        Widgets.Item it = buildItem(vid, title, artist, "", thumb, durMs);
        enrichTrackLinks(cols, it.track);
        enrichTrackLinks(rli.optJSONObject("menu"), it.track);
        return it;
    }

    private static Widgets.Item parseTwoRowItem(JSONObject two) {
        String vid = "";
        JSONObject nav = two.optJSONObject("navigationEndpoint");
        JSONObject we = nav == null ? null : nav.optJSONObject("watchEndpoint");
        if (we != null) vid = we.optString("videoId", "");
        if (vid.isEmpty()) vid = findVideoId(two);
        if (vid.isEmpty()) return null;
        String title = extractText(two.optJSONObject("title"));
        String sub = extractText(two.optJSONObject("subtitle"));
        if (title.isEmpty()) return null;
        String artist = cleanSubtitleArtist(sub);
        String thumb = extractBestThumb(two, vid);
        Widgets.Item it = buildItem(vid, title, artist, "", thumb, 0);
        enrichTrackLinks(two.optJSONObject("subtitle"), it.track);
        enrichTrackLinks(two.optJSONObject("menu"), it.track);
        return it;
    }

    static Widgets.Item buildItem(String videoId, String title, String artist, String album, String thumb, long durationMs) {
        Player.Track tr = new Player.Track();
        tr.id = "ytm:" + videoId;
        tr.uri = "ytm:track:" + videoId;
        tr.name = title == null ? "" : title;
        tr.artist = (artist == null || artist.isEmpty()) ? "YouTube Music" : artist;
        tr.album = album == null ? "" : album;
        tr.art = (thumb == null || thumb.isEmpty()) ? ("https://i.ytimg.com/vi/" + videoId + "/hqdefault.jpg") : thumb;
        tr.artSmall = tr.art;
        tr.duration = durationMs > 0 ? durationMs : UNKNOWN_LENGTH;

        Widgets.Item it = new Widgets.Item();
        it.type = "ytm_track";
        it.id = tr.id;
        it.uri = tr.uri;
        it.title = tr.name;
        it.subtitle = tr.artist;
        it.image = tr.art;
        it.track = tr;
        return it;
    }

    private static String findVideoId(Object node) {
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            String v = o.optString("videoId", "");
            if (v.length() == 11) return v;
            java.util.Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String f = findVideoId(o.opt(it.next()));
                if (!f.isEmpty()) return f;
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                String f = findVideoId(a.opt(i));
                if (!f.isEmpty()) return f;
            }
        }
        return "";
    }

    /** Extracts the highest-resolution thumbnail strictly inside a single thumbnail node (never crossing into straplineThumbnail). */
    private static String extractDirectThumb(JSONObject thumbNode) {
        if (thumbNode == null) return "";
        JSONObject mtr = thumbNode.optJSONObject("musicThumbnailRenderer");
        JSONObject th = mtr != null ? mtr.optJSONObject("thumbnail") : thumbNode.optJSONObject("thumbnail");
        JSONArray array = th != null ? th.optJSONArray("thumbnails") : thumbNode.optJSONArray("thumbnails");
        if (array == null) return "";
        String best = "";
        int bestW = 0;
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item == null) continue;
            int w = item.optInt("width", 0);
            String u = item.optString("url", "");
            if (!u.isEmpty() && w >= bestW) { bestW = w; best = u; }
        }
        return best.isEmpty() ? "" : best.replaceAll("=w\\d+-h\\d+", "=w544-h544");
    }

    private static void collectThumbRenderersSafe(Object node, List<JSONObject> out) {
        if (node instanceof JSONObject) {
            JSONObject json = (JSONObject) node;
            if (json.has("musicThumbnailRenderer") && json.optJSONObject("musicThumbnailRenderer") != null) {
                out.add(json.optJSONObject("musicThumbnailRenderer"));
            }
            java.util.Iterator<String> it = json.keys();
            while (it.hasNext()) {
                String k = it.next();
                // Skip artist strapline avatars / menu / badge thumbnails so album covers are never overwritten!
                if ("straplineThumbnail".equals(k) || "menu".equals(k) || "badges".equals(k) || "thumbnailOverlay".equals(k)) continue;
                collectThumbRenderersSafe(json.opt(k), out);
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) collectThumbRenderersSafe(a.opt(i), out);
        }
    }

    private static String extractBestThumb(JSONObject json, String videoId) {
        if (json != null) {
            String direct = extractDirectThumb(json.optJSONObject("thumbnailRenderer"));
            if (direct.isEmpty()) direct = extractDirectThumb(json.optJSONObject("thumbnail"));
            if (!direct.isEmpty()) return direct;
        }
        List<JSONObject> tList = new ArrayList<>();
        collectThumbRenderersSafe(json, tList);
        String best = "";
        int bestW = 0;
        for (JSONObject t : tList) {
            JSONObject th = t.optJSONObject("thumbnail");
            JSONArray arr = th == null ? null : th.optJSONArray("thumbnails");
            if (arr == null) continue;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject item = arr.optJSONObject(i);
                if (item == null) continue;
                int w = item.optInt("width", 0);
                String u = item.optString("url", "");
                if (!u.isEmpty() && w >= bestW) { bestW = w; best = u; }
            }
        }
        if (best.isEmpty()) return videoId == null || videoId.isEmpty() ? "" : ("https://i.ytimg.com/vi/" + videoId + "/hqdefault.jpg");
        // Upscale Google LH3 thumbnails for crisp full-screen artwork
        return best.replaceAll("=w\\d+-h\\d+", "=w544-h544");
    }

    private static String extractText(Object node) {
        if (node == null) return "";
        StringBuilder sb = new StringBuilder();
        collectRuns(node, sb);
        return sb.toString().trim();
    }

    private static void collectRuns(Object node, StringBuilder sb) {
        if (node instanceof JSONObject) {
            JSONObject json = (JSONObject) node;
            JSONArray runs = json.optJSONArray("runs");
            if (runs != null) {
                for (int i = 0; i < runs.length(); i++) {
                    JSONObject r = runs.optJSONObject(i);
                    if (r != null) sb.append(r.optString("text", ""));
                }
                return;
            }
            if (json.has("simpleText")) { sb.append(json.optString("simpleText", "")); return; }
            java.util.Iterator<String> it = json.keys();
            while (it.hasNext()) {
                String k = it.next();
                if ("accessibility".equals(k) || "navigationEndpoint".equals(k) || "menu".equals(k)) continue;
                collectRuns(json.opt(k), sb);
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) collectRuns(a.opt(i), sb);
        }
    }

    private static String cleanSubtitleArtist(String sub) {
        if (sub == null || sub.isEmpty()) return "YouTube Music";
        String[] parts = sub.split("•|·");
        for (String p : parts) {
            String t = p.trim();
            if (t.isEmpty()) continue;
            if (t.matches("\\d+:\\d+(?::\\d+)?")) continue;
            if (t.equalsIgnoreCase("Song") || t.equalsIgnoreCase("Video") || t.equals("노래") || t.equals("동영상")) continue;
            if (t.contains("views") || t.contains("조회") || t.contains("plays") || t.contains("재생")) continue;
            return t;
        }
        return sub.trim();
    }

    private static long parseDurationFromText(String sub) {
        if (sub == null) return 0;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+):(\\d{2})(?::(\\d{2}))?").matcher(sub);
        if (!m.find()) return 0;
        try {
            if (m.group(3) != null) {
                return (Long.parseLong(m.group(1)) * 3600 + Long.parseLong(m.group(2)) * 60 + Long.parseLong(m.group(3))) * 1000L;
            }
            return (Long.parseLong(m.group(1)) * 60 + Long.parseLong(m.group(2))) * 1000L;
        } catch (Exception e) { return 0; }
    }

    // ---------------------------------------------------------------- Official YouTube HTML5 WebView Audio Engine
    static YtmWebView web;
    private static MutableContextWrapper webCtx;
    private static boolean webPageReady;
    static final List<Player.Track> queue = new ArrayList<>();
    static final List<Player.Track> original = new ArrayList<>();
    static int index;
    static int playGen;
    private static volatile boolean wantPlaying;
    private static volatile String activeVideoId = "";
    private static volatile double pendingSeekSec;
    private static volatile int everStartedGen = -1;
    private static volatile int endedHandledGen = -1;
    private static volatile long loadStampMs;
    private static volatile boolean loadRetryDone;
    private static volatile long preservePlayUntilMs;
    private static volatile boolean ytmWebFallback;

    /**
     * Hidden WebView hosting YouTube's official mobile HTML5 player (m.youtube.com/watch?v=...).
     * Keeps visibility reported as VISIBLE while actively playing so screen-off / foldable fold-unfold
     * / background audio stays uninterrupted.
     */
    static final class YtmWebView extends WebView {
        YtmWebView(Context c) { super(c); }

        @Override protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged((Player.ytm() && (wantPlaying || SystemClock.elapsedRealtime() < preservePlayUntilMs))
                    ? View.VISIBLE : visibility);
        }

        @Override protected void onVisibilityChanged(View changedView, int visibility) {
            super.onVisibilityChanged(changedView, (Player.ytm() && (wantPlaying || SystemClock.elapsedRealtime() < preservePlayUntilMs))
                    ? View.VISIBLE : visibility);
        }

        @Override public void onPause() {
            if (Player.ytm() && (wantPlaying || SystemClock.elapsedRealtime() < preservePlayUntilMs)) return;
            super.onPause();
        }

        @Override public boolean onTouchEvent(MotionEvent event) { return false; }
        @Override public boolean onInterceptTouchEvent(MotionEvent ev) { return false; }
    }

    private static final String BRIDGE_JS = "(function(){"
            + "if(window.__prismYtmHooked){return;}"
            + "window.__prismYtmHooked=true;"
            + "var __prismN='__PRISM_YTM_NONCE__';"
            + "window.__prismTargetVid='';"
            + "window.__prismGen=0;"
            + "window.__prismWantPlay=false;"
            + "window.__prismPendingSeek=0;"
            + "window.__prismSawTarget=false;"
            + "window.__prismEndedGen=-1;"
            + "window.__prismErrGen=-1;"
            + "window.__prismNudgeLeft=0;"
            + "window.__prismSwitchUntil=0;"
            + "window.__prismVol=100;"
            + "window.__prismPan=0;"
            + "window.__prismLastVol=-1;"
            + "window.__prismLastPan=-99;"
            + "window.__prismQualGen=-1;"
            + "window.__prismAdBlock=__PRISM_YTM_ADBLOCK__;"
            + "window.__prismWasAd=false;"
            // B1A5: drop the ad schedule (adPlacements/playerAds/adSlots) from player responses so no ad is queued;
            // the mute/skip/16x code below stays as a fallback for anything that still slips through
            + "(function(){"
            + " if(window.__prismPrune)return; window.__prismPrune=1;"
            + " var K=['adPlacements','playerAds','adSlots','adBreakHeartbeatParams'];"
            + " function on(){return !!(window.__pAdBlock||window.__prismAdBlock);}"
            + " function prune(o){"
            + "  if(!o||typeof o!=='object')return o;"
            + "  for(var i=0;i<K.length;i++){if(K[i] in o){try{delete o[K[i]];}catch(e){}}}"
            + "  if(o.playerResponse)prune(o.playerResponse);"
            + "  return o;"
            + " }"
            + " window.__prismPruneAds=prune;"
            + " var of=window.fetch;"
            + " if(of){window.fetch=function(input,init){"
            + "  var url='';try{url=(input&&input.url)||String(input||'');}catch(e){}"
            + "  var pr=of.apply(this,arguments);"
            + "  if(url.indexOf('/youtubei/v1/player')<0)return pr;"
            + "  return pr.then(function(r){"
            + "   if(!on()||!r||!r.ok)return r;"
            + "   return r.clone().text().then(function(t){"
            + "    try{var j=JSON.parse(t);var had=false;for(var i=0;i<K.length;i++)if(K[i] in j)had=true;"
            + "     if(!had)return r;prune(j);"
            + "     return new Response(JSON.stringify(j),{status:r.status,statusText:r.statusText,headers:r.headers});"
            + "    }catch(e){return r;}"
            + "   },function(){return r;});"
            + "  });"
            + " };}"
            + " var ip;try{Object.defineProperty(window,'ytInitialPlayerResponse',{configurable:true,get:function(){return ip;},set:function(v){ip=on()?prune(v):v;}});}catch(e){}"
            + "})();"
            + "window.__prismPageBootAt=Date.now();"
            + "window.__prismFbGen=-1;"
            + "function suppressMS(){"
            + "  try{if(navigator.mediaSession&&"
            + "    (navigator.mediaSession.metadata!==null||navigator.mediaSession.playbackState!=='none')){"
            + "    navigator.mediaSession.metadata=null;"
            + "    navigator.mediaSession.playbackState='none';"
            + "  }}catch(e){}"
            + "}"
            + "function isVisibleEl(el){"
            + "  if(!el||el.offsetParent===null)return false;"
            + "  try{var r=el.getBoundingClientRect();return r.width>1&&r.height>1;}catch(e){return false;}"
            + "}"
            + "function isUnsupportedYtmPage(){"
            + "  try{"
            + "    if(location.hostname!=='music.youtube.com')return false;"
            + "    if(document.querySelector('a[href*=\"google.com/chrome\"]'))return true;"
            + "    var txt=(document.body&&document.body.innerText)||'';"
            + "    return txt.indexOf('최적화되지 않았')>=0||txt.indexOf('not optimized')>=0||txt.indexOf('unsupported browser')>=0||txt.indexOf('Get the app')>=0||txt.indexOf('YouTube Music 앱')>=0;"
            + "  }catch(e){return false;}"
            + "}"
            + "function getP(){return document.getElementById('movie_player')||document.querySelector('.html5-video-player');}"
            + "function getV(){return document.querySelector('video.html5-main-video')||document.querySelector('video');}"
            + "function isAd(p){"
            + "  if(p&&(p.classList.contains('ad-showing')||p.classList.contains('ad-interrupting')))return true;"
            + "  var mp=document.querySelector('.html5-video-player');"
            + "  if(mp&&(mp.classList.contains('ad-showing')||mp.classList.contains('ad-interrupting')))return true;"
            + "  var ov=document.querySelector('.ytp-ad-player-overlay,.ytp-ad-player-overlay-layout');"
            + "  if(isVisibleEl(ov)&&((ov.textContent&&ov.textContent.trim().length>0)||ov.querySelector('button,a')))return true;"
            + "  var barAd=document.querySelector('ytmusic-player-bar[is-advertisement]');"
            + "  if(barAd){var cur='';try{if(p&&p.getVideoData)cur=(p.getVideoData()&&p.getVideoData().video_id)||'';}catch(e){} if(cur&&window.__prismTargetVid&&cur!==window.__prismTargetVid)return true;}"
            + "  return false;"
            + "}"
            + "function tryClickSkip(){"
            + "  try{"
            + "    var sels='.ytp-skip-ad-button,.ytp-ad-skip-button,.ytp-ad-skip-button-modern,.ytp-ad-skip-button-slot button,button[id^=\"skip-button\"],.ytp-skip-ad-button__text';"
            + "    var list=document.querySelectorAll(sels);"
            + "    for(var i=0;i<list.length;i++){"
            + "      var sb=list[i];if(!sb||sb.disabled)continue;"
            + "      var cs=window.getComputedStyle?getComputedStyle(sb):null;"
            + "      if(cs&&(cs.display==='none'||cs.visibility==='hidden'))continue;"
            + "      var btn=sb.closest('button')||sb;"
            + "      if(btn&&!btn.disabled){btn.click();}"
            + "    }"
            + "    var cb=document.querySelector('.ytp-ad-overlay-close-button');"
            + "    if(cb&&cb.offsetParent!==null)cb.click();"
            + "  }catch(e){}"
            + "}"
            + "function enforceAdMute(p,v){"
            + "  if(!window.__prismAdBlock||!isAd(p))return false;"
            + "  window.__prismWasAd=true;"
            + "  try{if(v)v.muted=true;if(p&&p.mute)p.mute();}catch(e){}"
            + "  tryClickSkip();"
            + "  try{"
            + "    var now=Date.now();"
            + "    var mp=document.querySelector('.html5-video-player');"
            + "    var mpAd=!!((p&&(p.classList.contains('ad-showing')||p.classList.contains('ad-interrupting')))||(mp&&(mp.classList.contains('ad-showing')||mp.classList.contains('ad-interrupting'))));"
            + "    if(mpAd&&v){"
            + "      try{if(v.playbackRate!==16)v.playbackRate=16;}catch(e){}"
            + "      if(v.readyState>=1&&isFinite(v.duration)&&v.duration>0.5&&v.duration<86400&&isFinite(v.currentTime)&&v.currentTime<v.duration-0.25&&now-(window.__pLastAdSeek||0)>450){"
            + "        window.__pLastAdSeek=now;"
            + "        v.currentTime=Math.max(v.currentTime,v.duration-0.15);"
            + "        tryClickSkip();"
            + "      }"
            + "    }"
            + "  }catch(e){}"
            + "  return true;"
            + "}"
            + "function applyPan(force){"
            + "  try{"
            + "    var p=getP(),v=getV();"
            + "    if(enforceAdMute(p,v))return;"
            + "    var vol=window.__prismVol,pan=window.__prismPan||0;"
            + "    if(!force&&vol===window.__prismLastVol&&Math.abs(pan-window.__prismLastPan)<0.005)return;"
            + "    window.__prismLastVol=vol;window.__prismLastPan=pan;"
            + "    if(p&&p.setVolume)p.setVolume(vol);"
            + "    if(v)v.volume=Math.max(0,Math.min(1,vol/100));"
            + "    if(window.__prismPanner){window.__prismPanner.pan.value=pan;return;}"
            + "    if(Math.abs(pan)>0.02&&v&&v.currentSrc&&v.currentSrc.indexOf('blob:')===0&&!v.__prismPanWired){"
            + "      var AC=window.AudioContext||window.webkitAudioContext;"
            + "      if(AC){var ac=new AC({latencyHint:'playback'});var src=ac.createMediaElementSource(v);"
            + "        var pn=ac.createStereoPanner();pn.pan.value=pan;src.connect(pn);pn.connect(ac.destination);"
            + "        window.__prismAc=ac;window.__prismPanner=pn;v.__prismPanWired=true;ac.resume();}"
            + "    }"
            + "  }catch(e){}"
            + "}"
            // 9.5 B1A6: in the background nobody sees the video, but the forced-visible player kept decoding and
            // downloading it at up to 720p (battery). Hidden: smallest video; back on screen: the usual quality.
            + "function preferHighAudio(p){"
            + "  try{"
            + "    if(!p)return;"
            + "    if(window.__prismBg){"
            + "      if(window.__prismQualBgGen===window.__prismGen)return;"
            + "      window.__prismQualBgGen=window.__prismGen;window.__prismQualGen=-1;"
            + "      if(p.setPlaybackQualityRange)p.setPlaybackQualityRange('tiny','tiny');"
            + "      else if(p.setPlaybackQuality)p.setPlaybackQuality('tiny');"
            + "      return;"
            + "    }"
            + "    if(window.__prismQualBgGen===window.__prismGen){"
            + "      window.__prismQualBgGen=-1;window.__prismQualGen=window.__prismGen;"
            + "      if(p.setPlaybackQualityRange)p.setPlaybackQualityRange('large','hd720');"
            + "      else if(p.setPlaybackQuality)p.setPlaybackQuality('hd720');"
            + "      return;"
            + "    }"
            + "    if(window.__prismQualGen===window.__prismGen)return;"
            + "    var q=p.getPlaybackQuality?p.getPlaybackQuality():'';"
            + "    if(q==='tiny'||q==='small'||q==='medium'){"
            + "      window.__prismQualGen=window.__prismGen;"
            + "      if(p.setPlaybackQualityRange)p.setPlaybackQualityRange('large','hd720');"
            + "      else if(p.setPlaybackQuality)p.setPlaybackQuality('hd720');"
            + "    }else if(q){window.__prismQualGen=window.__prismGen;}"
            + "  }catch(e){}"
            + "}"
            + "window.__prismSetBalance=function(volPct,pan){window.__prismVol=volPct;window.__prismPan=pan;applyPan(true);};"
            + "window.__prismSetAdBlock=function(on){"
            + "  window.__prismAdBlock=!!on;"
            + "  var p=getP(),v=getV();"
            + "  if(isAd(p)){"
            + "    if(window.__prismAdBlock){enforceAdMute(p,v);}"
            + "    else{"
            + "      window.__prismWasAd=false;"
            + "      try{if(v){v.muted=false;v.volume=Math.max(0,Math.min(1,window.__prismVol/100));}}catch(e){}"
            + "      try{if(p&&p.unMute)p.unMute();if(p&&p.setVolume)p.setVolume(window.__prismVol);}catch(e){}"
            + "    }"
            + "  }"
            + "};"
            + "window.__prismSkipAd=function(){"
            + "  try{"
            + "    var b=document.querySelector('.ytp-skip-ad-button,.ytp-ad-skip-button,.ytp-ad-skip-button-modern');"
            + "    if(b&&b.offsetParent!==null&&!b.disabled){b.click();return true;}"
            + "  }catch(e){}"
            + "  return false;"
            + "};"
            + "window.__prismSyncTarget=function(vid,startSec,gen,want){"
            + "  window.__prismTargetVid=vid||'';"
            + "  window.__prismGen=gen||0;"
            + "  window.__prismWantPlay=!!want;"
            + "  window.__prismPendingSeek=startSec||0;"
            + "  window.__prismSawTarget=false;"
            + "  window.__prismEndedGen=-1;"
            + "  window.__prismFbGen=-1;"
            + "  window.__prismNudgeLeft=want?20:0;"
            + "  window.__prismSwitchUntil=Date.now()+3500;"
            + "  suppressMS();"
            + "};"
            + "window.__prismLoad=function(vid,startSec,gen){"
            + "  window.__prismSyncTarget(vid,startSec,gen,true);"
            + "  if(location.hostname==='music.youtube.com')return 'NEED_NAV';"
            + "  var p=getP(),v=getV();"
            + "  if(p&&typeof p.loadVideoById==='function'){"
            + "    try{"
            + "      p.loadVideoById({videoId:vid,startSeconds:startSec||0});"
            + "      if(!enforceAdMute(p,v)){"
            + "        if(p.unMute)p.unMute();"
            + "        if(p.setVolume)p.setVolume(window.__prismVol);"
            + "      }"
            + "      if(p.playVideo)p.playVideo();"
            + "      return 'SPA';"
            + "    }catch(e){}"
            + "  }"
            + "  return 'NEED_NAV';"
            + "};"
            + "window.__prismPlay=function(){"
            + "  window.__prismWantPlay=true;window.__prismNudgeLeft=10;"
            + "  var p=getP(),v=getV();"
            + "  var adMuted=enforceAdMute(p,v);"
            + "  try{if(!adMuted&&p&&p.unMute)p.unMute();if(!adMuted&&p&&p.setVolume)p.setVolume(window.__prismVol);if(p&&p.playVideo)p.playVideo();}catch(e){}"
            + "  try{if(v){if(!adMuted)v.muted=false;v.play().catch(function(){});}}catch(e){}"
            + "  if(window.__prismAc)try{window.__prismAc.resume();}catch(e){}"
            + "  if(window.__prismSchedule)window.__prismSchedule(80);"
            + "};"
            + "window.__prismPause=function(){"
            + "  window.__prismWantPlay=false;window.__prismNudgeLeft=0;"
            + "  var p=getP(),v=getV();"
            + "  try{if(p&&p.pauseVideo)p.pauseVideo();}catch(e){}"
            + "  try{if(v)v.pause();}catch(e){}"
            + "};"
            + "window.__prismSeek=function(sec){"
            + "  window.__prismPendingSeek=0;"
            + "  window.__prismSeekGuardUntil=Date.now()+950;"
            + "  var p=getP(),v=getV();"
            + "  try{if(p&&p.seekTo)p.seekTo(sec,true);}catch(e){}"
            + "  try{if(v&&isFinite(v.duration)&&v.duration>0)v.currentTime=Math.max(0,Math.min(sec,v.duration-0.4));else if(v)v.currentTime=sec;}catch(e){}"
            + "};"
            + "function fireEnded(){"
            + "  if(window.__prismEndedGen===window.__prismGen)return;"
            + "  window.__prismEndedGen=window.__prismGen;"
            + "  window.__prismWantPlay=false;"
            + "  var p=getP(),v=getV();"
            + "  try{if(p&&p.pauseVideo)p.pauseVideo();if(v)v.pause();}catch(e){}"
            + "  try{PrismYtm.onEnded(__prismN,window.__prismGen);}catch(e){}"
            + "}"
            + "function hookVideo(v){"
            + "  if(!v||v.__prismEvents)return;"
            + "  v.__prismEvents=true;"
            + "  var onEv=function(){enforceAdMute(getP(),v);};"
            + "  v.addEventListener('play',function(){onEv();if(window.__prismSchedule)window.__prismSchedule(80);});"
            + "  v.addEventListener('playing',function(){onEv();if(window.__prismSchedule)window.__prismSchedule(80);});"
            + "  v.addEventListener('volumechange',onEv);"
            + "  v.addEventListener('loadedmetadata',onEv);"
            + "  v.addEventListener('durationchange',onEv);"
            + "  v.addEventListener('timeupdate',onEv);"
            + "  v.addEventListener('ended',function(){"
            + "    var p=getP();"
            + "    var ad=isAd(p);"
            + "    if(!ad&&window.__prismSawTarget&&isFinite(v.duration)&&v.duration>5){fireEnded();}"
            + "  });"
            + "}"
            + "try{"
            + "  if(typeof MutationObserver==='function'&&document.documentElement){"
            + "    new MutationObserver(function(){"
            + "      if(!window.__prismAdBlock)return;"
            + "      var v=getV();if(v)hookVideo(v);"
            + "      if(!window.__prismWantPlay&&(!v||v.paused))return;"
            + "      enforceAdMute(getP(),v);"
            + "    }).observe(document.documentElement,{attributes:true,attributeFilter:['class'],childList:true,subtree:true});"
            + "  }"
            + "}catch(e){}"
            + "function tick(){"
            + "  suppressMS();"
            + "  var p=getP(),v=getV();"
            + "  hookVideo(v);"
            + "  if(!p&&!v){"
            + "    if(window.__prismWantPlay&&window.__prismTargetVid&&window.__prismFbGen!==window.__prismGen){"
            + "      var unsup=isUnsupportedYtmPage();"
            + "      if(unsup||(location.hostname==='music.youtube.com'&&Date.now()-window.__prismPageBootAt>4500)){"
            + "        window.__prismFbGen=window.__prismGen;"
            + "        try{PrismYtm.onFallback(__prismN,window.__prismGen,unsup?'unsupported_browser':'no_player');}catch(e){}"
            + "      }"
            + "    }"
            + "    return;"
            + "  }"
            + "  var ad=isAd(p);"
            + "  var curVid='';"
            + "  try{if(p&&p.getVideoData)curVid=(p.getVideoData()&&p.getVideoData().video_id)||'';}catch(e){}"
            + "  var pState=-99,pDur=0,pCt=0;"
            + "  try{if(p&&p.getPlayerState)pState=p.getPlayerState();}catch(e){}"
            + "  try{if(p&&p.getDuration)pDur=p.getDuration()||0;}catch(e){}"
            + "  try{if(p&&p.getCurrentTime)pCt=p.getCurrentTime()||0;}catch(e){}"
            + "  var vDur=(v&&isFinite(v.duration))?v.duration:0;"
            + "  var vCt=(v&&isFinite(v.currentTime))?v.currentTime:0;"
            + "  var adRem=ad&&vDur>0?Math.max(0,Math.ceil(vDur-vCt)):0;"
            + "  var skipBtn=ad?document.querySelector('.ytp-skip-ad-button,.ytp-ad-skip-button,.ytp-ad-skip-button-modern'):null;"
            + "  var canSkip=!!(skipBtn&&skipBtn.offsetParent!==null&&!skipBtn.disabled);"
            + "  if(ad){"
            + "    window.__prismWasAd=true;"
            + "    if(window.__prismAdBlock){enforceAdMute(p,v);}"
            + "  }else{"
            + "    if(window.__prismWasAd){"
            + "      window.__prismWasAd=false;"
            + "      try{if(v){v.playbackRate=1;v.muted=false;v.volume=Math.max(0,Math.min(1,window.__prismVol/100));}}catch(e){}"
            + "      try{if(p&&p.unMute)p.unMute();if(p&&p.setVolume)p.setVolume(window.__prismVol);}catch(e){}"
            + "    }"
            + "    if(window.__prismWantPlay){"
            + "      try{if(v){if(v.playbackRate!==1)v.playbackRate=1;if(v.muted&&window.__prismVol>0)v.muted=false;var tv=Math.max(0,Math.min(1,window.__prismVol/100));if(tv>0&&v.volume<0.01)v.volume=tv;}}catch(e){}"
            + "      try{if(p&&window.__prismVol>0&&p.isMuted&&p.isMuted()){if(p.unMute)p.unMute();if(p.setVolume)p.setVolume(window.__prismVol);}}catch(e){}"
            + "    }"
            + "  }"
            + "  if(window.__prismWantPlay){"
            + "    try{"
            + "      var dlg=document.querySelector('yt-confirm-dialog-renderer #confirm-button button,yt-confirm-dialog-renderer yt-button-renderer#confirm-button button');"
            + "      if(dlg&&dlg.offsetParent!==null)dlg.click();"
            + "    }catch(e){}"
            + "  }"
            + "  var target=window.__prismTargetVid;"
            + "  if(window.__prismWantPlay&&window.__prismNudgeLeft>0){"
            + "    if((v&&(v.paused||(!ad&&v.muted)))||pState===-1||pState===5||pState===2){"
            + "      try{if(!ad&&p&&p.unMute)p.unMute();if(!ad&&p&&p.setVolume)p.setVolume(window.__prismVol);if(p&&p.playVideo)p.playVideo();}catch(e){}"
            + "      try{if(v){if(!ad)v.muted=false;if(v.paused)v.play().catch(function(){});}}catch(e){}"
            + "      try{"
            + "        var pbs=document.querySelectorAll('.ytp-large-play-button,.ytp-play-button,ytmusic-player-bar #play-pause-button');"
            + "        for(var bi=0;bi<pbs.length;bi++){"
            + "          var b=pbs[bi];if(!isVisibleEl(b))continue;"
            + "          var lbl=(b.getAttribute('aria-label')||b.getAttribute('title')||'').toLowerCase();"
            + "          if(lbl.indexOf('pause')>=0||lbl.indexOf('일시')>=0)continue;"
            + "          b.click();break;"
            + "        }"
            + "      }catch(e){}"
            + "      window.__prismNudgeLeft--;"
            + "    }else if(!ad&&v&&!v.paused&&vCt>0.15){"
            + "      window.__prismNudgeLeft=0;"
            + "      preferHighAudio(p);"
            + "    }"
            + "  }"
            + "  if(!ad&&target&&curVid===target){"
            + "    if((v&&!v.paused&&vCt>0.05)||pState===1||pCt>0.2){"
            + "      var firstStart=!window.__prismSawTarget;"
            + "      window.__prismSawTarget=true;"
            + "      preferHighAudio(p);"
            + "      if(firstStart){applyPan(true);}"
            + "      if(window.__prismPendingSeek>1){"
            + "        var sk=window.__prismPendingSeek;window.__prismPendingSeek=0;"
            + "        try{if(p&&p.seekTo)p.seekTo(sk,true);else if(v)v.currentTime=sk;}catch(e){}"
            + "      }"
            + "    }"
            + "  }"
            + "  if(!ad&&window.__prismSawTarget&&curVid&&target&&curVid!==target&&Date.now()>(window.__prismSwitchUntil||0)){"
            + "    fireEnded();return;"
            + "  }"
            + "  var dur=pDur>0?pDur:vDur;"
            + "  var ct=(!ad&&pCt>0)?pCt:vCt;"
            + "  var playing=!!(v&&!v.paused&&!v.ended)||pState===1;"
            + "  if(!playing&&window.__prismWantPlay&&window.__prismErrGen!==window.__prismGen){"
            + "    var errMsg='';"
            + "    try{"
            + "      if(location.pathname.indexOf('music_premium')>=0||location.pathname.indexOf('/premium')===0){errMsg='YouTube Music Premium required in this region';}"
            + "      var er=document.querySelector('.ytp-error-content-wrap-reason,.ytp-error-content-wrap-subreason,.ytm-playability-error-supported-renderers');"
            + "      if(!errMsg&&er&&er.textContent&&er.textContent.trim().length>3){errMsg=er.textContent.trim();}"
            + "      if(!errMsg&&window.ytInitialPlayerResponse&&window.ytInitialPlayerResponse.playabilityStatus){"
            + "        var ps=window.ytInitialPlayerResponse.playabilityStatus;"
            + "        if(ps.status&&ps.status!=='OK'){errMsg=(ps.reason||ps.status||'');}"
            + "      }"
            + "    }catch(e){}"
            + "    if(errMsg){window.__prismErrGen=window.__prismGen;try{PrismYtm.onPlayError(__prismN,window.__prismGen,errMsg);}catch(e){}}"
            + "  }"
            + "  if(!ad&&window.__prismSawTarget&&(pState===0||(v&&v.ended&&dur>5)||(dur>10&&ct>=dur-0.35&&playing))){"
            + "    fireEnded();return;"
            + "  }"
            + "  if(Date.now()<(window.__prismSeekGuardUntil||0)){return;}"
            + "  try{PrismYtm.onState(__prismN,window.__prismGen,playing,Math.round(ct*1000),Math.round(dur*1000),ad,adRem,canSkip);if(!ad)PrismYtm.onFormat(__prismN,window.__prismGen,streamFormat(p,curVid));}catch(e){}"
            + "}"
            + "function streamFormat(p, vid){\n"
            + "if(window.__pFmtVid === vid && Date.now() - window.__pFmtAt < 5000) return window.__pFmt;\n"
            + "window.__pFmtVid = vid; window.__pFmtAt = Date.now(); window.__pFmt = '';\n"
            + "try {\n"
            + "var s = p && p.getStatsForNerds ? p.getStatsForNerds() : null;\n"
            + "var m = /(opus|mp4a|vorbis)[^(\\/]*\\((\\d+)\\)/i.exec((s && s.codecs) || '');\n"
            + "if(!m) return '';\n"
            + "var out = [{ opus: 'Opus', mp4a: 'AAC', vorbis: 'Vorbis' }[m[1].toLowerCase()]];\n"
            + "var r = p.getPlayerResponse ? p.getPlayerResponse() : null;\n"
            + "((r && r.streamingData && r.streamingData.adaptiveFormats) || []).some(function(f){\n"
            + "if(String(f.itag) !== m[2]) return false;\n"
            + "var rate = f.averageBitrate || f.bitrate || 0;\n"
            + "if(rate) out.push(Math.round(rate / 1000) + 'kbps');\n"
            + "if(f.audioSampleRate) out.push(Math.round(f.audioSampleRate / 100) / 10 + 'kHz');\n"
            + "return true;\n"
            + "});\n"
            + "window.__pFmt = out.join(' · ');\n"
            + "} catch(e){}\n"
            + "return window.__pFmt;\n"
            + "}\n"
            + "enforceAdMute(getP(),getV());"
            + "var __prismTid=0;"
            + "function scheduleTick(ms){"
            + "  if(__prismTid){clearTimeout(__prismTid);__prismTid=0;}"
            + "  if(typeof ms!=='number'){"
            + "    var v=getV();var active=window.__prismWantPlay||(v&&!v.paused&&!v.ended);"
            + "    ms=active?(window.__prismBg?1500:500):4000;"
            + "  }"
            + "  __prismTid=setTimeout(function(){__prismTid=0;tick();scheduleTick();},ms);"
            + "}"
            + "window.__prismSchedule=scheduleTick;"
            + "tick();"
            + "scheduleTick();"
            + "})();";

    static String bridgeJsForTest() { return BRIDGE_JS; }

    static String sanitizeVideoId(String raw) {
        if (raw == null) return "";
        StringBuilder sb = new StringBuilder(16);
        for (int i = 0; i < raw.length() && sb.length() < 16; i++) {
            char ch = raw.charAt(i);
            if ((ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9') || ch == '-' || ch == '_') {
                sb.append(ch);
            }
        }
        return sb.toString();
    }

    static void setBackground(boolean bg) {
        if (web != null) {
            try {
                web.evaluateJavascript("window.__prismBg=" + (bg ? "true" : "false") + ";", null);
                if (bg && !wantPlaying) web.onPause();
                else if (!bg) { web.onResume(); web.resumeTimers(); }
            } catch (Throwable ignored) {}
        }
    }

    static void wakeForBackground() {
        wantPlaying = true;
        preservePlayUntilMs = SystemClock.elapsedRealtime() + 15_000L;
        ensureWeb();
        if (web != null) {
            try {
                web.onResume();
                web.resumeTimers();
            } catch (Throwable ignored) {}
        }
    }

    /** Re-attaches an already running YTM WebView into a newly created Activity (survives rotation / fold / unfold). */
    static void attachWeb(Activity activity, ViewGroup root) {
        if (web == null || activity == null || root == null) return;
        final boolean shouldResume = wantPlaying || SystemClock.elapsedRealtime() < preservePlayUntilMs;
        if (webCtx != null) webCtx.setBaseContext(activity);
        if (web.getParent() instanceof ViewGroup) ((ViewGroup) web.getParent()).removeView(web);
        root.addView(web, 0, new FrameLayout.LayoutParams(Ui.dp(360), Ui.dp(220)));
        try {
            web.onResume();
            web.resumeTimers();
        } catch (Throwable ignored) {}
        if (shouldResume && Player.ytm()) {
            resumeAfterAttach();
        }
    }

    private static void resumeAfterAttach() {
        wantPlaying = true;
        preservePlayUntilMs = SystemClock.elapsedRealtime() + 4000L;
        web.evaluateJavascript("window.__prismPlay&&window.__prismPlay();", null);
        final int g = playGen;
        if (everStartedGen != g && !activeVideoId.isEmpty()) {
            Spotify.MAIN.postDelayed(() -> {
                if (g == playGen && wantPlaying && everStartedGen != g && !Player.adPlaying && web != null) {
                    String u = web.getUrl();
                    if (!isYouTubeHttpsUrl(u)) {
                        webPageReady = false;
                        web.loadUrl(watchUrlFor(activeVideoId, ytmWebFallback));
                        scheduleEarlyBridgeInject(g);
                    } else {
                        injectBridgeAndSync(web);
                    }
                }
            }, 2500L);
        }
        Spotify.MAIN.postDelayed(() -> {
            if (g == playGen && wantPlaying && web != null) {
                web.evaluateJavascript("window.__prismPlay&&window.__prismPlay();", null);
            }
        }, 260L);
        Spotify.MAIN.postDelayed(() -> {
            if (g == playGen && wantPlaying && web != null) {
                web.evaluateJavascript("window.__prismPlay&&window.__prismPlay();", null);
            }
        }, 850L);
    }

    /** Detaches from a dying Activity without stopping playback (Recents swipe / fold / rotation). */
    static void detachWeb(Activity activity) {
        if (web == null) return;
        if (wantPlaying || (Player.ytm() && Player.playing)) {
            wantPlaying = true;
            preservePlayUntilMs = SystemClock.elapsedRealtime() + 5000L;
            try {
                web.evaluateJavascript("window.__prismWantPlay=true;window.__prismNudgeLeft=24;", null);
            } catch (Throwable ignored) {}
        }
        if (webCtx != null && webCtx.getBaseContext() == activity) webCtx.setBaseContext(activity.getApplicationContext());
        if (web.getParent() instanceof ViewGroup && ((ViewGroup) web.getParent()).getContext() == activity) {
            ((ViewGroup) web.getParent()).removeView(web);
        }
    }

    /** Completely destroys the hidden WebView (used on sign-in/out cookie change or full shutdown when paused). */
    static void stopWeb() {
        webPageReady = false;
        ytmWebFallback = false;
        if (web == null) return;
        try {
            if (web.getParent() instanceof ViewGroup) ((ViewGroup) web.getParent()).removeView(web);
            web.stopLoading();
            web.loadUrl("about:blank");
            web.destroy();
        } catch (Throwable ignored) {}
        web = null;
        webCtx = null;
    }

    static boolean isYouTubeHttpsUrl(String url) {
        if (url == null || url.isEmpty()) return false;
        try {
            android.net.Uri u = android.net.Uri.parse(url);
            if (!"https".equalsIgnoreCase(u.getScheme())) return false;
            String host = u.getHost();
            if (host == null) return false;
            String h = host.toLowerCase(Locale.US);
            return "youtube.com".equals(h) || h.endsWith(".youtube.com");
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static volatile String webBridgeNonce = newNonceHex();

    private static String newNonceHex() {
        byte[] b = new byte[16];
        new java.security.SecureRandom().nextBytes(b);
        StringBuilder sb = new StringBuilder(32);
        for (byte x : b) sb.append(String.format(Locale.US, "%02x", x & 0xff));
        return sb.toString();
    }

    private static boolean validWebNonce(String nonce) {
        if (nonce == null || webBridgeNonce == null) return false;
        return java.security.MessageDigest.isEqual(
                nonce.getBytes(StandardCharsets.UTF_8),
                webBridgeNonce.getBytes(StandardCharsets.UTF_8));
    }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    private static void ensureWeb() {
        if (FormFactor.isWatch(app)) return;   // Wear OS has no WebView
        Activity a = Player.activity;
        ViewGroup root = (a instanceof PlayerHost) ? ((PlayerHost) a).playerRoot() : null;
        if (web != null) {
            if (a != null && root != null && web.getParent() != root) attachWeb(a, root);
            return;
        }
        Context base = a != null ? a : app;
        if (base == null) return;
        webCtx = new MutableContextWrapper(base);
        web = new YtmWebView(webCtx);
        WebSettings settings = web.getSettings();
        hardenWebSettings(settings);
        applyPlayerSettings(settings, base);
        watchPlayerPages();
        watchPlayerChrome();
        webBridgeNonce = newNonceHex();
        web.addJavascriptInterface(new WebBridge(), "PrismYtm");
        try {
            web.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false);
        } catch (Throwable ignored) {}
        // Keep active dimensions behind the opaque backdrop so YouTube's HTML5 player & MSE timers initialize cleanly
        web.setAlpha(0.01f);
        web.setTranslationX(0f);
        web.setClickable(false);
        web.setFocusable(false);
        web.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        if (root != null) {
            root.addView(web, 0, new FrameLayout.LayoutParams(Ui.dp(360), Ui.dp(220)));
        }
    }

    private static void applyPlayerSettings(WebSettings settings, Context base) {
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setBlockNetworkImage(false);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        try {
            CookieManager cm = CookieManager.getInstance();
            cm.setAcceptCookie(true);
            cm.setAcceptThirdPartyCookies(web, true);
            String savedCk = cookie(app != null ? app : base);
            if (!savedCk.isEmpty()) {
                String curMusic = cm.getCookie("https://music.youtube.com");
                if (curMusic == null || (!curMusic.contains("SAPISID=") && !curMusic.contains("__Secure-3PAPISID="))) {
                    for (String part : savedCk.split(";")) {
                        String t = part.trim();
                        if (!t.isEmpty() && t.indexOf('=') > 0) {
                            cm.setCookie("https://music.youtube.com", t + "; Path=/; Secure");
                            cm.setCookie("https://www.youtube.com", t + "; Path=/; Secure");
                            cm.setCookie("https://m.youtube.com", t + "; Path=/; Secure");
                        }
                    }
                    cm.flush();
                }
            }
        } catch (Throwable ignored) {}
    }

    private static void watchPlayerPages() {
        web.setWebViewClient(new WebViewClient() {
            @Override public android.webkit.WebResourceResponse shouldInterceptRequest(WebView view, android.webkit.WebResourceRequest request) {
                if (request != null && request.getUrl() != null && adBlockEnabled(app) && isAdUrl(request.getUrl().toString())) {
                    return new android.webkit.WebResourceResponse("text/plain", "utf-8", new java.io.ByteArrayInputStream(new byte[0]));
                }
                return super.shouldInterceptRequest(view, request);
            }

            @Override public boolean shouldOverrideUrlLoading(WebView view, android.webkit.WebResourceRequest request) {
                if (request == null || request.getUrl() == null) return true;
                String u = request.getUrl().toString();
                // Allow trusted HTTPS YouTube / Google auth & consent redirects; block intent:// / external schemes / untrusted hosts
                return !isTrustedGoogleOrYouTubeUrl(u);
            }

            @Override public void onPageCommitVisible(WebView view, String url) {
                super.onPageCommitVisible(view, url);
                if (view != web || url == null) return;
                if (isYouTubeHttpsUrl(url)) {
                    injectBridgeAndSync(view);
                }
            }

            @Override public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if (view != web || url == null) return;
                if (isYouTubeHttpsUrl(url)) {
                    webPageReady = true;
                    injectBridgeAndSync(view);
                }
            }
        });
    }

    private static void watchPlayerChrome() {
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onPermissionRequest(PermissionRequest r) {
                if (r == null) return;
                android.net.Uri origin = r.getOrigin();
                if (origin == null || !isYouTubeHttpsUrl(origin.toString())) { r.deny(); return; }
                List<String> ok = new ArrayList<>();
                for (String res : r.getResources()) {
                    if (PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID.equals(res)) ok.add(res);
                }
                if (ok.isEmpty()) r.deny(); else r.grant(ok.toArray(new String[0]));
            }
        });
    }

    private static void injectBridgeAndSync(WebView view) {
        if (view == null) return;
        final String videoId = sanitizeVideoId(activeVideoId);
        final int g = playGen;
        final double sk = pendingSeekSec;
        final boolean wp = wantPlaying;
        final boolean ab = adBlockEnabled(app);
        view.evaluateJavascript(BRIDGE_JS
                .replace("__PRISM_YTM_NONCE__", webBridgeNonce)
                .replace("__PRISM_YTM_ADBLOCK__", ab ? "true" : "false")
                + "window.__prismSetAdBlock&&window.__prismSetAdBlock(" + ab + ");"
                + "window.__prismSyncTarget&&window.__prismSyncTarget('" + videoId + "'," + sk + "," + g + "," + wp + ");", null);
        applyChannelBalance();
    }

    private static void scheduleEarlyBridgeInject(final int gen) {
        final long[] delays = {100L, 350L, 850L, 1800L};
        for (long d : delays) {
            Spotify.MAIN.postDelayed(() -> {
                if (gen != playGen || web == null || webPageReady) return;
                String u = web.getUrl();
                if (isYouTubeHttpsUrl(u)) injectBridgeAndSync(web);
            }, d);
        }
    }

    static void syncAdBlock() {
        final boolean ab = adBlockEnabled(app);
        Spotify.MAIN.post(() -> {
            if (web != null) {
                web.evaluateJavascript("window.__prismSetAdBlock&&window.__prismSetAdBlock(" + ab + ");", null);
            }
        });
    }

    static void skipAd() {
        Spotify.MAIN.post(() -> {
            if (web != null) {
                web.evaluateJavascript("window.__prismSkipAd&&window.__prismSkipAd();", null);
            }
        });
    }

    static final class WebBridge {
        @JavascriptInterface public void onState(String nonce, int gen, boolean isPlaying, long posMs, long durMs, boolean adShowing, int adRemainSec, boolean adSkippable) {
            if (!validWebNonce(nonce)) return;
            Spotify.MAIN.post(() -> handleWebState(gen, isPlaying, posMs, durMs, adShowing, adRemainSec, adSkippable));
        }

        @JavascriptInterface public void onFormat(String nonce, int gen, String text) {
            if (!validWebNonce(nonce)) return;
            Spotify.MAIN.post(() -> { if (gen == playGen && isYtm(Player.track)) SongFormat.playing(Player.track, text); });
        }

        @JavascriptInterface public void onEnded(String nonce, int gen) {
            if (!validWebNonce(nonce)) return;
            Spotify.MAIN.post(() -> handleWebEnded(gen));
        }

        @JavascriptInterface public void onPlayError(String nonce, int gen, String reason) {
            if (!validWebNonce(nonce)) return;
            Spotify.MAIN.post(() -> handleWebError(gen, reason));
        }

        @JavascriptInterface public void onFallback(String nonce, int gen, String reason) {
            if (!validWebNonce(nonce)) return;
            Spotify.MAIN.post(() -> handleWebFallback(gen, reason));
        }
    }

    static String watchUrlFor(String vid, boolean fallback) {
        String clean = sanitizeVideoId(vid);
        return (fallback ? "https://m.youtube.com/watch?v=" : "https://music.youtube.com/watch?v=") + clean;
    }

    static void handleWebFallback(int gen, String reason) {
        if (gen != playGen || !wantPlaying || ytmWebFallback || web == null) return;
        String vid = sanitizeVideoId(activeVideoId);
        if (vid.isEmpty()) return;
        ytmWebFallback = true;
        webPageReady = false;
        web.loadUrl(watchUrlFor(vid, true));
        scheduleEarlyBridgeInject(gen);
    }

    /** Handles YouTube player error / geo-block reported from YtmWebView, diagnosing KR IP accurately. */
    static void handleWebError(int gen, String reason) {
        if (gen != playGen || !isYtm(Player.track)) return;
        final String msg = reason == null ? "" : reason.trim();
        YtmVpn.diagnosePlaybackFailure(app, msg, krBlocked -> {
            if (gen != playGen) return;
            if (krBlocked) {
                wantPlaying = false;
                Player.playing = false;
                Player.notifyAll0();
                if (Player.activity != null) {
                    YtmVpn.showKoreaIpDialog(Player.activity, msg, () -> start(0));
                } else {
                    Player.toast(R.string.ytm_kr_block_title);
                }
            }
        });
    }

    /** Convenience overload for tests and callers without ad countdown metadata. */
    static void handleWebState(int gen, boolean isPlaying, long posMs, long durMs, boolean adShowing) {
        handleWebState(gen, isPlaying, posMs, durMs, adShowing, 0, false);
    }

    /** Package-visible state handler (also directly exercised by Robolectric regression tests). */
    static void handleWebState(int gen, boolean isPlaying, long posMs, long durMs, boolean adShowing, int adRemainSec, boolean adSkippable) {
        if (gen != playGen || !isYtm(Player.track)) return;
        boolean adChanged = (Player.adPlaying != adShowing)
                || (adShowing && (Player.adRemainSec != Math.max(0, adRemainSec) || Player.adSkippable != adSkippable));
        Player.adPlaying = adShowing;
        Player.adRemainSec = adShowing ? Math.max(0, adRemainSec) : 0;
        Player.adSkippable = adShowing && adSkippable;
        if (!adShowing && durMs > 1000L && Player.track != null) {
            Player.track.duration = durMs;
        }
        if (noteProgress(adShowing, adChanged, isPlaying, posMs, gen)) return;
        boolean preserving = SystemClock.elapsedRealtime() < preservePlayUntilMs && wantPlaying;
        if (preserving && !isPlaying) {
            if (web != null) web.evaluateJavascript("window.__prismPlay&&window.__prismPlay();", null);
            if (!Player.playing) { Player.playing = true; Player.notifyAll0(); }
            return;
        }
        boolean allowPauseSync = !preserving && ((everStartedGen == gen) || !wantPlaying || (SystemClock.elapsedRealtime() - loadStampMs > 12000L));
        boolean newPlaying = isPlaying || (!allowPauseSync && wantPlaying);
        if (!isPlaying && allowPauseSync) wantPlaying = false;
        long prevPos = Player.position();
        boolean changed = adChanged || (newPlaying != Player.playing) || (posMs >= 0 && Math.abs(posMs - prevPos) > 1200L);
        Player.playing = newPlaying;
        if (posMs >= 0) {
            Player.progress = posMs;
            Player.stamp = SystemClock.elapsedRealtime();
        }
        if (changed) {
            Player.notifyAll0();
            if (app != null) LocalMusic.PlaybackService.update(app);
        }
    }

    private static boolean noteProgress(boolean adShowing, boolean adChanged, boolean isPlaying, long posMs, int gen) {
        if (adShowing) {
            if (adChanged) {
                Player.notifyAll0();
                if (app != null) LocalMusic.PlaybackService.update(app);
            }
            return true;
        }
        if (isPlaying && posMs > 100L) {
            if (everStartedGen != gen) {
                everStartedGen = gen;
                prepareNext();
                Player.endLoading();
                if (app != null) LocalMusic.PlaybackService.claimControl(app);
                applyChannelBalance();
            }
        }
        return false;
    }

    /** Package-visible track-end handler (advances Prism queue / repeat instead of YouTube's own autoplay). */
    static void handleWebEnded(int gen) {
        if (gen != playGen || endedHandledGen == gen || !isYtm(Player.track)) return;
        endedHandledGen = gen;
        onComplete();
    }

    static void play(List<Player.Track> list, int idx, String sourceTitle) {
        play(list, idx, null, sourceTitle, 0L);
    }

    static void play(List<Player.Track> list, int idx, String sourceUri, String sourceTitle) {
        play(list, idx, sourceUri, sourceTitle, 0L);
    }

    static void play(List<Player.Track> list, int idx, String sourceUri, String sourceTitle, long seekMs) {
        play(list, idx, sourceUri, sourceTitle, seekMs, false);
    }

    static void playRestored(List<Player.Track> list, int idx, long seekMs) {
        play(list, idx, null, null, seekMs, true);
    }

    private static void play(List<Player.Track> list, int idx, String sourceUri, String sourceTitle, long seekMs, boolean preserveOrder) {
        if (list == null || list.isEmpty()) return;
        Player.restoredPending = false;
        Player.clearOverrideRemote();
        UnifiedPlaylist.clearActive();
        if (!Player.local() && !Player.ytm() && Player.playing && Spotify.loggedIn()) {
            Spotify.send("PUT", "/me/player/pause", null, null);
        }
        LocalMusic.stopForOther();
        Tidal.stopForOther();
        Player.playingSourceUri = (sourceUri != null && !sourceUri.isEmpty()) ? sourceUri : "ytm:queue";
        Player.playingSourceTitle = (sourceTitle == null || sourceTitle.isEmpty()) ? "YouTube Music" : sourceTitle;
        original.clear();
        original.addAll(list);
        queue.clear();
        queue.addAll(list);
        index = Math.max(0, Math.min(idx, list.size() - 1));
        if (!preserveOrder && Player.shuffle) shuffleRest();
        start(Math.max(0L, seekMs));
    }

    // ---------------------------------------------------------------- B1A1: Lyrics tab of the playing video
    /** The video's own YouTube Music lyrics (timed as LRC when the answer carries timing, else plain text). Worker thread. */
    static String lyricsText(String videoId) throws Exception {
        if (videoId == null || !videoId.matches("[A-Za-z0-9_-]{11}")) return null;
        JSONObject next = postJson(API_BASE + "next?prettyPrint=false", new JSONObject()
                .put("context", webRemixContext()).put("videoId", videoId).put("isAudioOnly", true), null, true);
        if (next == null) return null;
        String browseId = null, params = null;
        java.util.List<JSONObject> tabs = new java.util.ArrayList<>();
        collectKey(next, "tabRenderer", tabs);
        for (JSONObject tab : tabs) {
            JSONObject be = findFirstKey(tab, "browseEndpoint");
            if (be == null) continue;
            String id = be.optString("browseId", "");
            if (id.startsWith("MPLY")) { browseId = id; params = be.optString("params", null); break; }
        }
        if (browseId == null) return null;
        JSONObject req = new JSONObject().put("context", webRemixContext()).put("browseId", browseId);
        if (params != null && !params.isEmpty()) req.put("params", params);
        JSONObject response = postJson(API_BASE + "browse?prettyPrint=false", req, null, true);
        if (response == null) return null;
        JSONArray td = findArrayKey(response, "timedLyricsData");
        if (td != null && td.length() > 0) {
            StringBuilder lrc = new StringBuilder();
            for (int i = 0; i < td.length(); i++) {
                JSONObject l = td.optJSONObject(i);
                if (l == null) continue;
                String text = l.optString("lyricLine", "").trim();
                JSONObject cue = l.optJSONObject("cueRange");
                if (text.isEmpty() || cue == null) continue;
                long ms = cue.optLong("startTimeMilliseconds", -1);
                if (ms < 0) continue;
                lrc.append(String.format(Locale.US, "[%02d:%02d.%02d]%s%n", ms / 60000, (ms / 1000) % 60, (ms % 1000) / 10, text));
            }
            if (lrc.length() > 0) return lrc.toString();
        }
        return plainLyrics(response);
    }

    private static String plainLyrics(JSONObject response) {
        JSONObject shelf = findFirstKey(response, "musicDescriptionShelfRenderer");
        if (shelf == null) return null;
        JSONObject desc = shelf.optJSONObject("description");
        if (desc == null) return null;
        StringBuilder b = new StringBuilder();
        JSONArray runs = desc.optJSONArray("runs");
        if (runs != null) for (int i = 0; i < runs.length(); i++) b.append(runs.optJSONObject(i) == null ? "" : runs.optJSONObject(i).optString("text"));
        String plain = b.toString().trim();
        return plain.isEmpty() ? null : plain;
    }

    private static void collectKey(Object node, String key, java.util.List<JSONObject> out) {
        if (out == null) return;
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            java.util.Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String k = it.next();
                Object v = o.opt(k);
                if (k.equals(key) && v instanceof JSONObject) out.add((JSONObject) v);
                collectKey(v, key, out);
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) collectKey(a.opt(i), key, out);
        }
    }

    private static JSONArray findArrayKey(Object node, String key) {
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            Object direct = o.opt(key);
            if (direct instanceof JSONArray) return (JSONArray) direct;
            java.util.Iterator<String> it = o.keys();
            while (it.hasNext()) {
                JSONArray r = findArrayKey(o.opt(it.next()), key);
                if (r != null) return r;
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                JSONArray r = findArrayKey(a.opt(i), key);
                if (r != null) return r;
            }
        }
        return null;
    }

    private static void shuffleRest() {
        if (queue.isEmpty()) return;
        Player.Track cur = queue.get(index);
        List<Player.Track> rest = new ArrayList<>(queue);
        rest.remove(cur);
        Collections.shuffle(rest, new Random());
        queue.clear();
        queue.add(cur);
        queue.addAll(rest);
        index = 0;
    }

    static void setShuffle(boolean on) {
        if (queue.isEmpty()) return;
        Player.Track cur = queue.get(index);
        if (on) shuffleRest();
        else { queue.clear(); queue.addAll(original); index = Math.max(0, queue.indexOf(cur)); }
    }

    private static void start(long seekTo) {
        if (queue.isEmpty() || index < 0 || index >= queue.size()) return;
        final int gen = ++playGen;
        heldBySleep = false;
        final Player.Track t = queue.get(index);
        final String videoId = sanitizeVideoId(videoIdOf(t.uri));
        wantPlaying = true;
        activeVideoId = videoId;
        pendingSeekSec = Math.max(0L, seekTo) / 1000.0;
        everStartedGen = -1;
        endedHandledGen = -1;
        loadStampMs = SystemClock.elapsedRealtime();
        loadRetryDone = false;

        boolean changed = Player.track == null || !t.id.equals(Player.track.id);
        if (showStarting(t, seekTo, changed)) { holdSong(); return; }
        if (app != null) LocalMusic.PlaybackService.claimControl(app);

        if (videoId.isEmpty()) {
            wantPlaying = false;
            Player.playing = false;
            Player.notifyAll0();
            Player.toast(R.string.playback_failed);
            return;
        }
        if (testFixtures != null) return; // Robolectric UI tests do not hit live YouTube pages

        // B1A1: try the app-client stream first (BitChord way); the official web player stays as the fallback
        YtmDirect.stop();
        if (YtmDirect.enabled(app) || YtmDirect.isDownloaded(app, videoId)) {
            Player.holdLoading();
            startFastest(gen, videoId, Math.max(0L, seekTo));
            return;
        }
        startWeb(gen, videoId);
    }

    /** The sleep timer ended with the previous song: the current one is shown but opens only when asked to play. */
    private static boolean heldBySleep;

    private static void holdSong() {
        stopForOther();
        heldBySleep = true;
        Player.playing = false;
        sync();
    }

    /** True when the song must stay silent because the sleep timer ended with the one before it. */
    private static boolean showStarting(Player.Track t, long seekTo, boolean changed) {
        Player.clearAdState();
        Player.track = t;
        Player.playing = true;
        Player.progress = seekTo;
        Player.stamp = SystemClock.elapsedRealtime();
        Player.deviceName = app == null ? "YouTube Music" : app.getString(R.string.this_device);
        Player.liked = Boolean.TRUE.equals(Player.LIKED_CACHE.get(t.id));
        if (changed) {
            Recap.recordPlay(app, t);
            if (TrackActions.announceTrack()) return true;
        }
        Player.notifyAll0();
        return false;
    }

    /** How long the look-up of a direct stream may keep the listener waiting before the web player starts instead. */
    private static final long DIRECT_DEADLINE_MS = 1200L;

    private static void startFastest(int gen, String videoId, long seekMs) {
        final boolean[] decided = {false};
        YtmDirect.LOOKUP_IO.execute(() -> {
            YtmDirect.Stream s = YtmDirect.resolve(app, videoId);
            Spotify.MAIN.post(() -> {
                if (gen != playGen || decided[0]) return;
                decided[0] = true;
                if (s != null) startDirect(gen, s, seekMs);
                else startWeb(gen, videoId);
            });
        });
        if (FormFactor.isWatch(app)) return;   // no web player to fall back to: wait for the look-up
        Spotify.MAIN.postDelayed(() -> {
            if (gen != playGen || decided[0]) return;
            decided[0] = true;
            startWeb(gen, videoId);
        }, DIRECT_DEADLINE_MS);
    }

    /** Looks up the following song's stream while this one plays, so that it can start without a pause. */
    private static void prepareNext() {
        if (index + 1 >= queue.size() || !YtmDirect.enabled(app)) return;
        String next = sanitizeVideoId(videoIdOf(queue.get(index + 1).uri));
        if (!next.isEmpty()) YtmDirect.LOOKUP_IO.execute(() -> YtmDirect.resolve(app, next));
    }

    /** Whether the playing song comes from {@link YtmDirect} (true) or the hidden web player. */
    static boolean direct() { return YtmDirect.active(); }

    private static void startDirect(final int gen, YtmDirect.Stream s, long seekMs) {
        if (web != null) web.evaluateJavascript("window.__prismPause&&window.__prismPause();", null);
        Player.Track t = Player.track;
        if (t != null && s.durationMs > 0) t.duration = s.durationMs;
        float[] lr = app == null ? new float[]{1f, 1f} : BitPerfect.channelGains(app);
        YtmDirect.start(app, s, seekMs, lr[0], lr[1], new YtmDirect.Listener() {
            @Override public void onStarted() {
                if (gen != playGen) return;
                everStartedGen = gen;
                prepareNext();
                if (!wantPlaying) YtmDirect.pause();
                Player.playing = wantPlaying;
                Player.progress = seekMs;
                Player.stamp = SystemClock.elapsedRealtime();
                Player.endLoading();
                int sid = YtmDirect.sessionId();
                if (app != null && sid != 0) {
                    try { Eq.attach(app, sid); } catch (Throwable ignored) {}
                    try { NpuAudio.attachLocalSession(app, sid); } catch (Throwable ignored) {}
                    LocalMusic.PlaybackService.claimControl(app);
                }
                Player.notifyAll0();
            }
            @Override public void onEnded() {
                if (gen != playGen) return;
                onComplete();
            }
            @Override public void onFailed() {
                if (gen != playGen) return;
                // the stream stopped answering: carry on from here in the web player
                long at = Math.max(0L, YtmDirect.active() ? YtmDirect.position() : Player.position());
                YtmDirect.stop();
                YtmDirect.forget(s.videoId);
                pendingSeekSec = at / 1000.0;
                startWeb(gen, s.videoId);
            }
        });
    }

    private static void startWeb(final int gen, final String videoId) {
        ensureWeb();
        if (web == null) {
            wantPlaying = false;
            Player.playing = false;
            Player.endLoading();
            Player.notifyAll0();
            Player.toast(FormFactor.isWatch(app) ? R.string.watch_no_stream : R.string.playback_failed);
            return;
        }
        try {
            web.onResume();
            web.resumeTimers();
        } catch (Throwable ignored) {}
        final String watchUrl = watchUrlFor(videoId, ytmWebFallback);
        final boolean ab = adBlockEnabled(app);
        loadInPage(ab, videoId, gen, watchUrl);

        // If music.youtube.com fails to start a player (mobile browser wall / timeout), fall back seamlessly to m.youtube.com
        scheduleRetries(gen, videoId);
    }

    private static void loadInPage(boolean ab, String videoId, int gen, String watchUrl) {
        if (webPageReady) {
            web.evaluateJavascript(
                    "(function(){if(window.__prismSetAdBlock)window.__prismSetAdBlock(" + ab + ");"
                            + "return window.__prismLoad?window.__prismLoad('" + videoId + "'," + pendingSeekSec + "," + gen + "):'NEED_NAV';})()",
                    res -> {
                        if (gen != playGen || web == null) return;
                        if (res == null || !res.contains("SPA")) {
                            webPageReady = false;
                            web.loadUrl(watchUrl);
                            scheduleEarlyBridgeInject(gen);
                        }
                    });
        } else {
            web.loadUrl(watchUrl);
            scheduleEarlyBridgeInject(gen);
        }
    }

    private static void scheduleRetries(int gen, String videoId) {
        Spotify.MAIN.postDelayed(() -> {
            if (!ytmWebFallback && gen == playGen && wantPlaying && everStartedGen != gen && !Player.adPlaying && web != null) {
                handleWebFallback(gen, "timeout");
            }
        }, 6000L);

        // Single safety reload if the official mobile web player hasn't begun playback within 12 seconds
        Spotify.MAIN.postDelayed(() -> {
            if (gen != playGen || !wantPlaying || everStartedGen == gen || loadRetryDone || Player.adPlaying || web == null) return;
            loadRetryDone = true;
            webPageReady = false;
            web.loadUrl(watchUrlFor(videoId, ytmWebFallback));
        }, 12000L);
    }

    static void applyChannelBalance() {
        if (app != null && YtmDirect.active()) { float[] g = BitPerfect.channelGains(app); YtmDirect.setVolume(g[0], g[1]); }
        if (web == null || app == null) return;
        float[] lr = BitPerfect.channelGains(app);
        int volPct = Math.max(0, Math.min(100, Math.round(Math.max(lr[0], lr[1]) * 100f)));
        float pan = Math.max(-1f, Math.min(1f, lr[1] - lr[0]));
        Spotify.MAIN.post(() -> {
            if (web != null) {
                web.evaluateJavascript("window.__prismSetBalance&&window.__prismSetBalance(" + volPct + "," + pan + ");", null);
            }
        });
    }

    private static void onComplete() {
        if (TrackActions.sleepAtSongEnd()) { wantPlaying = false; Player.playing = false; Player.progress = 0; sync(); return; }
        if (UnifiedPlaylist.onBackendTrackEnded()) return;
        if ("track".equals(Player.repeat)) { start(0); return; }
        if (index + 1 < queue.size()) { index++; start(0); }
        else if ("context".equals(Player.repeat) && !queue.isEmpty()) { index = 0; start(0); }
        else if (automix(app) && Player.track != null && isYtm(Player.track)) {
            // queue ran out: carry on with the last song's radio instead of stopping
            final Player.Track last = Player.track;
            startRadio(last, () -> {
                if (queue.size() > index + 1) { index++; start(0); }
                else { wantPlaying = false; Player.playing = false; Player.progress = 0; sync(); }
            });
        }
        else { wantPlaying = false; Player.playing = false; Player.progress = 0; sync(); }
    }

    static void stopForOther() {
        playGen++;
        wantPlaying = false;
        YtmDirect.stop();
        Player.clearAdState();
        if (web != null) {
            web.evaluateJavascript("window.__prismPause&&window.__prismPause();", null);
        }
    }

    static void sync() {
        if (!isYtm(Player.track)) return;
        Player.stamp = SystemClock.elapsedRealtime();
        Player.notifyAll0();
        if (app != null) LocalMusic.PlaybackService.update(app);
    }

    static void toggle() {
        if (heldBySleep) { start(Player.progress); return; }
        if (YtmDirect.active()) {
            wantPlaying = !Player.playing;
            if (wantPlaying) YtmDirect.resume(); else YtmDirect.pause();
            Player.progress = everStartedGen == playGen ? YtmDirect.position() : Player.progress;
            Player.playing = wantPlaying;
            Player.stamp = SystemClock.elapsedRealtime();
            Player.notifyAll0();
            if (app != null) {
                if (wantPlaying) LocalMusic.PlaybackService.claimControl(app);
                else LocalMusic.PlaybackService.update(app);
            }
            return;
        }
        if (web == null && testFixtures == null) {
            if (!queue.isEmpty()) start(Player.progress);
            return;
        }
        wantPlaying = !Player.playing;
        Player.progress = Player.position();
        Player.playing = wantPlaying;
        Player.stamp = SystemClock.elapsedRealtime();
        if (web != null) {
            web.evaluateJavascript(wantPlaying
                    ? "window.__prismPlay&&window.__prismPlay();"
                    : "window.__prismPause&&window.__prismPause();", null);
        }
        Player.notifyAll0();
        if (app != null) {
            if (wantPlaying) LocalMusic.PlaybackService.claimControl(app);
            else LocalMusic.PlaybackService.update(app);
        }
    }

    static void next() {
        if (queue.isEmpty()) return;
        index = (index + 1) % queue.size();
        start(0);
    }

    static void prev() {
        if (queue.isEmpty()) return;
        if (Player.position() > 3000) { seek(0); return; }
        index = (index - 1 + queue.size()) % queue.size();
        start(0);
    }

    static void seek(long ms) {
        if (Player.adPlaying) return;
        long clamped = Math.max(0L, ms);
        pendingSeekSec = clamped / 1000.0;
        Player.progress = clamped;
        Player.stamp = SystemClock.elapsedRealtime();
        if (YtmDirect.active()) { YtmDirect.seek(clamped); sync(); return; }
        if (web != null) {
            web.evaluateJavascript("window.__prismSeek&&window.__prismSeek(" + (clamped / 1000.0) + ");", null);
        }
        sync();
    }

    static List<Player.Track> fullQueue() {
        return new ArrayList<>(queue);
    }

    static int currentIndex() {
        return index;
    }

    static void jumpTo(int absIndex) {
        if (absIndex < 0 || absIndex >= queue.size()) return;
        index = absIndex;
        start(0);
    }

    static void moveQueue(int from, int to) {
        int n = queue.size();
        if (from < 0 || from >= n || to < 0 || to >= n || from == to) return;
        Player.Track moved = queue.remove(from);
        queue.add(to, moved);
        if (index == from) index = to;
        else if (from < index && to >= index) index--;
        else if (from > index && to <= index) index++;
        QueueOrder.arranged(original, queue);
        if (app != null) SessionState.saveSoon(app);
    }

    static void clearUpcoming() {
        QueueOrder.clearAfter(original, queue, index);
        if (app != null) SessionState.saveSoon(app);
    }

    static void removeFromQueue(int at) {
        int n = queue.size();
        if (at < 0 || at >= n || at == index) return;
        QueueOrder.removed(original, queue, queue.remove(at));
        if (at < index) index--;
        if (app != null) SessionState.saveSoon(app);
    }

    // ---------------------------------------------------------------- B1A1: more-menu actions
    /** Like / dislike / clear on the signed-in account ({@code action}: "like", "dislike", "removelike"). Worker thread. */
    static boolean rate(String videoId, String action) {
        if (videoId == null || videoId.isEmpty() || app == null || !signedIn(app)) return false;
        try {
            JSONObject body = new JSONObject()
                    .put("context", webRemixContext())
                    .put("target", new JSONObject().put("videoId", videoId));
            JSONObject res = postJson(API_BASE + "like/" + action + "?prettyPrint=false", body, null, true);
            return res != null;
        } catch (Throwable t) {
            return false;
        }
    }

    /** B1A2: subscribe to / unsubscribe from an artist or channel on the signed-in account. Worker thread. */
    static boolean subscribe(String channelId, boolean on) {
        if (channelId == null || channelId.isEmpty() || app == null || !signedIn(app)) return false;
        try {
            JSONObject body = new JSONObject()
                    .put("context", webRemixContext())
                    .put("channelIds", new JSONArray().put(channelId));
            JSONObject res = postJson(API_BASE + "subscription/" + (on ? "subscribe" : "unsubscribe") + "?prettyPrint=false", body, null, true);
            return res != null;
        } catch (Throwable t) {
            return false;
        }
    }

    /** B1B4: makes a private playlist on the signed-in account with these songs; its id, or null. Worker thread. */
    static String createPlaylistSync(String title, String description, List<String> videoIds) {
        if (app == null || !signedIn(app) || title == null || title.trim().isEmpty()) return null;
        try {
            JSONArray ids = new JSONArray();
            for (String v : videoIds) if (v != null && v.length() == 11) ids.put(v);
            JSONObject body = new JSONObject()
                    .put("context", webRemixContext())
                    .put("title", title.trim())
                    .put("description", description == null ? "" : description)
                    .put("privacyStatus", "PRIVATE")
                    .put("videoIds", ids);
            JSONObject res = postJson(API_BASE + "playlist/create?prettyPrint=false", body, null, true);
            String id = res == null ? "" : res.optString("playlistId", "");
            return id.isEmpty() ? null : id;
        } catch (Throwable t) {
            return null;
        }
    }

    /** The song's radio ("RDAMVM" + id): YouTube Music's own endless mix of similar songs. Worker thread. */
    static List<Player.Track> radio(String videoId) {
        List<Player.Track> out = new ArrayList<>();
        if (videoId == null || videoId.isEmpty()) return out;
        try {
            JSONObject body = new JSONObject()
                    .put("context", webRemixContext())
                    .put("videoId", videoId)
                    .put("playlistId", "RDAMVM" + videoId)
                    .put("isAudioOnly", true)
                    .put("enablePersistentPlaylistPanel", true);
            JSONObject response = postJson(API_BASE + "next?prettyPrint=false", body, null, app != null && signedIn(app));
            if (response == null) return out;
            List<JSONObject> rows = new ArrayList<>();
            collectKey(response, "playlistPanelVideoRenderer", rows);
            java.util.HashSet<String> seen = new java.util.HashSet<>();
            for (JSONObject r : rows) {
                String vid = r.optString("videoId", "");
                if (vid.isEmpty() || !seen.add(vid)) continue;
                String title = extractText(r.opt("title"));
                // "Artist • Album • 2024"
                String by = extractText(r.opt("longBylineText"));
                if (by.isEmpty()) by = extractText(r.opt("shortBylineText"));
                String[] parts = by.split("\\s*\u2022\\s*");
                String artist = parts.length > 0 ? parts[0] : "";
                String album = parts.length > 2 ? parts[1] : "";
                long dur = parseDurationFromText(extractText(r.opt("lengthText")));
                String thumb = extractBestThumb(r, vid);
                Widgets.Item it = buildItem(vid, title, artist, album, thumb, dur);
                if (it.track != null) out.add(it.track);
            }
        } catch (Throwable ignored) {}
        return out;
    }

    // ---------------------------------------------------------------- B1E6: lengths the home screen does not tell
    /** What a song without a known length is given (buildItem). */
    static final long UNKNOWN_LENGTH = 210_000L;
    private static final java.util.Set<String> askedLengths = new java.util.HashSet<>();
    private static final int ALONE_AT_ONCE = 12;

    /** Fills in the real length of the songs that have none; {@code done} runs when some were found. Main thread. */
    static void askLengths(List<Player.Track> songs, Runnable done) {
        List<Player.Track> open = new ArrayList<>();
        java.util.LinkedHashSet<String> ids = new java.util.LinkedHashSet<>();
        for (Player.Track t : songs) {
            if (t == null || !isYtm(t) || t.duration != UNKNOWN_LENGTH || askedLengths.contains(videoIdOf(t.uri))) continue;
            open.add(t);
            ids.add(videoIdOf(t.uri));
        }
        if (ids.isEmpty()) return;
        askedLengths.addAll(ids);
        List<String> all = new ArrayList<>(ids);
        IO.execute(() -> {
            java.util.Map<String, Long> lengths = new java.util.HashMap<>();
            for (int i = 0; i < all.size(); i += 50) {
                List<String> some = all.subList(i, Math.min(all.size(), i + 50));
                try {
                    lengths.putAll(readLengths(postJson(API_BASE + "music/get_queue?prettyPrint=false",
                            new JSONObject().put("context", webRemixContext()).put("videoIds", new JSONArray(some)), null, app != null && signedIn(app))));
                } catch (Throwable offline) { Spotify.MAIN.post(() -> askedLengths.removeAll(some)); }
            }
            Spotify.MAIN.post(() -> { if (putLengths(open, lengths) > 0) done.run(); });
            all.removeAll(lengths.keySet());
            java.util.Map<String, Long> alone = lengthsOneByOne(all);
            if (!alone.isEmpty()) Spotify.MAIN.post(() -> { if (putLengths(open, alone) > 0) done.run(); });
        });
    }

    /** Songs the list request answers without a length ("not available here"): the watch page of each one still tells it. A few per call. */
    private static java.util.Map<String, Long> lengthsOneByOne(List<String> ids) {
        java.util.Map<String, Long> out = new java.util.HashMap<>();
        for (int i = 0; i < ids.size(); i++) {
            String id = ids.get(i);
            try {
                if (i >= ALONE_AT_ONCE) throw new IllegalStateException("next time");
                out.putAll(readLengths(postJson(API_BASE + "next?prettyPrint=false", new JSONObject().put("context", webRemixContext())
                        .put("videoId", id).put("isAudioOnly", true).put("enablePersistentPlaylistPanel", true), null, app != null && signedIn(app))));
            } catch (Throwable later) { Spotify.MAIN.post(() -> askedLengths.remove(id)); }
        }
        return out;
    }

    static java.util.Map<String, Long> readLengths(JSONObject response) {
        java.util.Map<String, Long> out = new java.util.HashMap<>();
        List<JSONObject> rows = new ArrayList<>();
        if (response != null) collectKey(response, "playlistPanelVideoRenderer", rows);
        for (JSONObject r : rows) {
            long ms = parseDurationFromText(extractText(r.opt("lengthText")));
            if (ms > 0) out.put(r.optString("videoId"), ms);
        }
        return out;
    }

    static int putLengths(List<Player.Track> songs, java.util.Map<String, Long> lengths) {
        int found = 0;
        for (Player.Track t : songs) {
            Long ms = lengths.get(videoIdOf(t.uri));
            if (ms == null) continue;
            t.duration = ms;
            found++;
        }
        return found;
    }

    static void enqueue(List<Player.Track> songs, boolean next) {
        QueueOrder.insert(original, queue, index, songs, next);
        if (app != null) SessionState.saveSoon(app);
    }

    /** The playing song's radio replaces what comes after it (the song keeps playing). */
    static void startRadio(Player.Track seed, Runnable done) {
        final String videoId = videoIdOf(seed == null ? null : seed.uri);
        IO.execute(() -> {
            List<Player.Track> list = radio(videoId);
            Spotify.MAIN.post(() -> {
                if (list.isEmpty()) { Player.toast(R.string.action_failed); if (done != null) done.run(); return; }
                Player.Track current = Player.track;
                if (current != null && isYtm(current) && !queue.isEmpty() && index >= 0 && index < queue.size()
                        && java.util.Objects.equals(queue.get(index).id, current.id)) {
                    while (queue.size() > index + 1) queue.remove(queue.size() - 1);
                    for (Player.Track t : list) if (!java.util.Objects.equals(t.id, current.id)) queue.add(t);
                    original.clear();
                    original.addAll(queue);
                    Player.playingSourceUri = "ytm:radio:" + videoId;
                    Player.playingSourceTitle = app == null ? "Radio" : app.getString(R.string.radio_of, current.name);
                    Player.notifyAll0();
                } else {
                    play(list, 0, "ytm:radio:" + videoId, app == null ? "Radio" : app.getString(R.string.radio_of, seed == null ? "" : seed.name));
                }
                Player.toast(R.string.radio_started);
                if (done != null) done.run();
            });
        });
    }

    /** "Automix": when the queue runs out, YouTube Music carries on with the last song's radio. */
    static boolean automix(Context c) {
        Context ctx = c != null ? c : app;
        return ctx != null && MainActivity.prefs(ctx).getBoolean("ytm_automix", true);
    }
}
