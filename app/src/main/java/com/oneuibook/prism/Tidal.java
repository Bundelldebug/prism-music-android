package com.oneuibook.prism;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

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
 * TIDAL integration (OAuth 2.1 PKCE + OpenAPI v2 JSON:API + dual-mode hidden WebView playback).
 * - Catalog, search, library, and personalized home recommendations use TIDAL OpenAPI v2 with a
 *   user-supplied Client ID from developer.tidal.com; tokens are encrypted via SecureVault.
 * - Full-track playback runs through the user's tidal.com Web Player session inside TidalWeb, with
 *   the official @tidal-music/player Web SDK kept as fallback for Partner-tier keys.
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
    private static final String PREF_AUDIO_QUALITY = "tidal_audio_quality";
    private static final String PREF_WEB_SIGNED_IN = "tidal_web_signed_in";
    private static final String PREF_WEB_QUALITY = "tidal_web_quality";

    static final int COLOR_TIDAL_MAX = 0xFFE5B84B;
    static final String DESKTOP_UA = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    static final String[] AUDIO_QUALITIES = { "HI_RES_LOSSLESS", "LOSSLESS", "HIGH", "LOW" };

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

    static String audioQuality() {
        SharedPreferences p = prefs();
        String q = p == null ? "LOSSLESS" : p.getString(PREF_AUDIO_QUALITY, "LOSSLESS");
        for (String allowed : AUDIO_QUALITIES) {
            if (allowed.equals(q)) return allowed;
        }
        return "LOSSLESS";
    }

    static void setAudioQuality(Context c, String query) {
        String clean = "LOSSLESS";
        if (query != null) {
            for (String allowed : AUDIO_QUALITIES) {
                if (allowed.equals(query)) { clean = allowed; break; }
            }
        }
        SharedPreferences p = c != null ? MainActivity.prefs(c) : prefs();
        if (p != null) p.edit().putString(PREF_AUDIO_QUALITY, clean).apply();
        TidalWeb.setAudioQuality(clean);
    }

    static String audioQualityLabel(Context c, String q) {
        if ("HI_RES_LOSSLESS".equals(q)) return c != null ? c.getString(R.string.tidal_quality_max) : "Max (Hi-Res FLAC)";
        if ("HIGH".equals(q)) return c != null ? c.getString(R.string.tidal_quality_high) : "Normal (AAC 320 kbps)";
        if ("LOW".equals(q)) return c != null ? c.getString(R.string.tidal_quality_low) : "Low (AAC 96 kbps)";
        return c != null ? c.getString(R.string.tidal_quality_lossless) : "High (FLAC 16-bit)";
    }

    static String audioQualityShortLabel(String q) {
        if ("HI_RES_LOSSLESS".equals(q) || "HI_RES".equals(q)) return "Max";
        if ("LOSSLESS".equals(q)) return "High";
        if ("HIGH".equals(q)) return "Normal";
        if ("LOW".equals(q)) return "Low";
        return "";
    }

    static String detectedWebQuality() {
        SharedPreferences p = prefs();
        return p == null ? "" : p.getString(PREF_WEB_QUALITY, "");
    }

    static void setDetectedWebQuality(Context c, String q) {
        if (q == null || q.isEmpty()) return;
        String norm = q.trim().toUpperCase(Locale.US);
        if ("HI_RES".equals(norm)) norm = "HI_RES_LOSSLESS";
        if (!"HI_RES_LOSSLESS".equals(norm) && !"LOSSLESS".equals(norm)
                && !"HIGH".equals(norm) && !"LOW".equals(norm)) return;
        SharedPreferences p = c != null ? MainActivity.prefs(c) : prefs();
        if (p != null) p.edit().putString(PREF_WEB_QUALITY, norm).apply();
    }

    static boolean isMaxQuality() {
        if (webSignedIn()) {
            String wq = detectedWebQuality();
            if (!wq.isEmpty()) return "HI_RES_LOSSLESS".equals(wq) || "HI_RES".equals(wq);
        }
        return "HI_RES_LOSSLESS".equals(audioQuality());
    }

    static int brandColor() {
        return isMaxQuality() ? COLOR_TIDAL_MAX : UnifiedPlaylist.COLOR_TIDAL;
    }

    static boolean configured() { return clientId().length() >= 4; }

    static boolean webSignedIn() {
        SharedPreferences p = prefs();
        return p != null && p.getBoolean(PREF_WEB_SIGNED_IN, false);
    }

    static void setWebSignedIn(Context c, boolean on) {
        SharedPreferences p = c != null ? MainActivity.prefs(c) : prefs();
        if (p != null) p.edit().putBoolean(PREF_WEB_SIGNED_IN, on).apply();
        TidalWeb.stop();
    }

    static void signOutWeb(Context c) {
        setWebSignedIn(c, false);
        SharedPreferences p = c != null ? MainActivity.prefs(c) : prefs();
        if (p != null) p.edit().remove(PREF_WEB_QUALITY).apply();
        try {
            CookieManager cm = CookieManager.getInstance();
            cm.setCookie("https://tidal.com", "sessionId=; Max-Age=0; Path=/");
            cm.setCookie("https://listen.tidal.com", "sessionId=; Max-Age=0; Path=/");
            cm.flush();
        } catch (Throwable ignored) {}
    }

    private static final String DETECT_WEB_QUALITY_JS = "(function(){\n"
            + "try {\n"
            + "  const norm = (s) => {\n"
            + "    const u = String(s || '').toUpperCase();\n"
            + "    if (u.includes('HI_RES') || u.includes('HIRES') || u.includes('24-BIT') || u.includes('MAX')) return 'HI_RES_LOSSLESS';\n"
            + "    if (u.includes('LOSSLESS') || u.includes('16-BIT') || u.includes('FLAC')) return 'LOSSLESS';\n"
            + "    if (u.includes('LOW') || u.includes('96')) return 'LOW';\n"
            + "    if (u.includes('HIGH') || u.includes('320')) return 'HIGH';\n"
            + "    return '';\n"
            + "  };\n"
            + "  try {\n"
            + "    const els = document.body ? document.body.querySelectorAll('*') : [];\n"
            + "    for (let i = 0; i < els.length && i < 400; i++) {\n"
            + "      const fk = Object.keys(els[i]).find(k => k.startsWith('__reactFiber'));\n"
            + "      if (!fk) continue;\n"
            + "      let f = els[i][fk];\n"
            + "      while (f) {\n"
            + "        const st = f.memoizedProps && f.memoizedProps.store;\n"
            + "        if (st && typeof st.getState === 'function') {\n"
            + "          const s = st.getState();\n"
            + "          const cand = JSON.stringify(s.settings || s.userSettings || s.playbackControls || '');\n"
            + "          if (/HI_RES_LOSSLESS|HI_RES/i.test(cand)) return 'HI_RES_LOSSLESS';\n"
            + "          if (/\"LOSSLESS\"/i.test(cand)) return 'LOSSLESS';\n"
            + "          if (/\"HIGH\"/i.test(cand)) return 'HIGH';\n"
            + "          if (/\"LOW\"/i.test(cand)) return 'LOW';\n"
            + "          break;\n"
            + "        }\n"
            + "        f = f.return;\n"
            + "      }\n"
            + "    }\n"
            + "  } catch(_) {}\n"
            + "  const checked = document.querySelectorAll('input[type=\"radio\"]:checked, [role=\"radio\"][aria-checked=\"true\"], button[aria-pressed=\"true\"], [data-test*=\"quality\"][aria-checked=\"true\"]');\n"
            + "  for (let i = 0; i < checked.length; i++) {\n"
            + "    const el = checked[i];\n"
            + "    const box = el.closest('label, [role=\"radio\"], li, div') || el;\n"
            + "    const txt = (el.value || '') + ' ' + (box.innerText || '') + ' ' + (el.getAttribute('data-test') || '');\n"
            + "    const q = norm(txt);\n"
            + "    if (q) return q;\n"
            + "  }\n"
            + "  for (let i = 0; i < localStorage.length; i++) {\n"
            + "    const k = localStorage.key(i) || '';\n"
            + "    if (!/qual|audio|stream/i.test(k)) continue;\n"
            + "    const v = localStorage.getItem(k) || '';\n"
            + "    if (/HI_RES_LOSSLESS|HI_RES/i.test(v)) return 'HI_RES_LOSSLESS';\n"
            + "    if (/LOSSLESS/i.test(v)) return 'LOSSLESS';\n"
            + "    if (/HIGH/i.test(v)) return 'HIGH';\n"
            + "    if (/LOW/i.test(v)) return 'LOW';\n"
            + "  }\n"
            + "} catch(_) {}\n"
            + "return '';\n"
            + "})()";

    /** Opens a full-screen keyboard-safe in-app WebView for tidal.com sign-in, settings, dashboard, or OAuth PKCE. */
    static void showWebSignInDialog(Activity a, Runnable onDone) {
        showInAppBrowser(a, "https://tidal.com/", R.string.tidal_web_player, R.string.tidal_web_done,
                true, false, null, onDone);
    }

    static void showWebSettingsDialog(Activity a, Runnable onDone) {
        showInAppBrowser(a, "https://tidal.com/settings", R.string.tidal_audio_quality, R.string.save,
                false, true, null, onDone);
    }

    static void showDeveloperDashboardDialog(Activity a) {
        showInAppBrowser(a, "https://developer.tidal.com/dashboard", R.string.open_tidal_dashboard, 0,
                false, false, null, null);
    }

    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    private static void showInAppBrowser(Activity activity, String startUrl, int titleRes, int positiveRes,
                                         boolean autoCloseWebLogin, boolean inspectQualityOnSave,
                                         Consumer<Uri> onOAuthCallback, Runnable onDone) {
        if (activity == null) return;
        app = activity.getApplicationContext();
        Dialog dlg = new Dialog(activity,
                Ui.dark ? android.R.style.Theme_DeviceDefault_NoActionBar : android.R.style.Theme_DeviceDefault_Light_NoActionBar);
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.bg());
        padForSystemBars(root);

        LinearLayout bar = newBar(activity);
        addBarTitle(activity, bar, titleRes, dlg);

        final WebView webView = new WebView(activity);
        final boolean[] completed = {false};
        final Runnable completeWebSession = webSessionFinisher(activity, dlg, webView, completed, inspectQualityOnSave, autoCloseWebLogin, onDone);

        addPositiveButton(positiveRes, activity, completeWebSession, bar);
        root.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(52)));

        View sep = new View(activity);
        sep.setBackgroundColor(Ui.separator());
        root.addView(sep, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(0.6f))));

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        applySignInSettings(settings, onOAuthCallback, startUrl, webView, root);

        watchSignInPages(webView, onOAuthCallback, completed, dlg, autoCloseWebLogin, completeWebSession);
        webView.setFocusable(true);
        webView.setFocusableInTouchMode(true);
        webView.setOnTouchListener((v, ev) -> {
            if (!v.hasFocus()) v.requestFocus();
            return false;
        });

        dlg.setContentView(root);
        showSignInDialog(dlg, webView);
        webView.loadUrl(startUrl);
    }

    private static LinearLayout newBar(Activity a) {
        LinearLayout bar = new LinearLayout(a);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(Ui.dp(12), Ui.dp(8), Ui.dp(12), Ui.dp(8));
        return bar;
    }

    private static void padForSystemBars(LinearLayout root) {
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                Insets sys = insets.getInsets(WindowInsets.Type.systemBars());
                Insets ime = insets.getInsets(WindowInsets.Type.ime());
                v.setPadding(sys.left, sys.top, sys.right, Math.max(sys.bottom, ime.bottom));
                return WindowInsets.CONSUMED;
            } else {
                v.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
                return insets.consumeSystemWindowInsets();
            }
        });
    }

    private static void addBarTitle(Activity activity, LinearLayout bar, int titleRes, Dialog dlg) {
        TextView closeBtn = new TextView(activity);
        closeBtn.setText(R.string.cancel);
        closeBtn.setTextSize(15f);
        closeBtn.setTextColor(Ui.text2());
        closeBtn.setPadding(Ui.dp(10), Ui.dp(8), Ui.dp(10), Ui.dp(8));
        closeBtn.setOnClickListener(v -> dlg.dismiss());
        bar.addView(closeBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView titleTv = new TextView(activity);
        titleTv.setText(titleRes);
        titleTv.setTextSize(16f);
        titleTv.setTypeface(Ui.semibold);
        titleTv.setTextColor(Ui.text());
        titleTv.setSingleLine(true);
        titleTv.setEllipsize(TextUtils.TruncateAt.END);
        titleTv.setGravity(Gravity.CENTER);
        bar.addView(titleTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
    }

    /** Runs once, when the user is signed in to the web player: saves the session, closes the page and reports back. */
    private static Runnable webSessionFinisher(Activity activity, Dialog dlg, WebView webView, boolean[] completed, boolean inspectQualityOnSave,
            boolean autoCloseWebLogin, Runnable onDone) {
        return () -> {
            if (completed[0]) return;
            completed[0] = true;
            try { CookieManager.getInstance().flush(); } catch (Throwable ignored) {}
            if (inspectQualityOnSave) {
                webView.evaluateJavascript(DETECT_WEB_QUALITY_JS, raw -> {
                    String q = raw == null ? "" : raw.replace("\"", "").trim();
                    if (!q.isEmpty()) setDetectedWebQuality(activity, q);
                    setWebSignedIn(activity, true);
                    if (dlg.isShowing()) dlg.dismiss();
                    if (onDone != null) activity.runOnUiThread(onDone);
                });
            } else {
                setWebSignedIn(activity, true);
                if (dlg.isShowing()) dlg.dismiss();
                if (autoCloseWebLogin) Toast.makeText(activity, R.string.tidal_web_connected, Toast.LENGTH_SHORT).show();
                if (onDone != null) activity.runOnUiThread(onDone);
            }
        };
    }

    private static void addPositiveButton(int positiveRes, Activity activity, Runnable completeWebSession, LinearLayout bar) {
        if (positiveRes != 0) {
            TextView okBtn = new TextView(activity);
            okBtn.setText(positiveRes);
            okBtn.setTextSize(15f);
            okBtn.setTypeface(Ui.semibold);
            okBtn.setTextColor(Ui.ACCENT);
            okBtn.setPadding(Ui.dp(10), Ui.dp(8), Ui.dp(10), Ui.dp(8));
            okBtn.setOnClickListener(v -> completeWebSession.run());
            bar.addView(okBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        } else {
            View spacer = new View(activity);
            bar.addView(spacer, new LinearLayout.LayoutParams(Ui.dp(44), Ui.dp(1)));
        }
    }

    private static void applySignInSettings(WebSettings settings, Consumer<Uri> onOAuthCallback, String startUrl, WebView webView, LinearLayout root) {
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        if (onOAuthCallback == null && !startUrl.contains("developer.tidal.com")) {
            settings.setUserAgentString(DESKTOP_UA);
        }
        settings.setMediaPlaybackRequiresUserGesture(false);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true);
        root.addView(webView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    private static void watchSignInPages(WebView webView, Consumer<Uri> onOAuthCallback, boolean[] completed, Dialog dlg,
            boolean autoCloseWebLogin, Runnable completeWebSession) {
        webView.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, android.webkit.WebResourceRequest req) {
                Uri u = req == null ? null : req.getUrl();
                if (u == null) return true;
                String sch = u.getScheme();
                if (onOAuthCallback != null && "prismmusic".equalsIgnoreCase(sch)
                        && "tidal-callback".equalsIgnoreCase(u.getHost())) {
                    if (!completed[0]) {
                        completed[0] = true;
                        try { CookieManager.getInstance().flush(); } catch (Throwable ignored) {}
                        if (dlg.isShowing()) dlg.dismiss();
                        onOAuthCallback.accept(u);
                    }
                    return true;
                }
                return !"https".equalsIgnoreCase(sch);
            }

            @Override public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if (!autoCloseWebLogin || completed[0] || url == null) return;
                if (url.startsWith("https://tidal.com/") || url.startsWith("https://listen.tidal.com/")) {
                    view.evaluateJavascript(
                            "(function(){try{return !!(document.querySelector('[data-test^=\"profile-image-button\"],[data-test^=\"header-profile-menu-button\"],#footerPlayer')&&!document.querySelector('a[href*=\"login.tidal.com\"]'));}catch(e){return false;}})()",
                            val -> {
                                if ("true".equals(val)) completeWebSession.run();
                            });
                }
            }
        });
    }

    private static void showSignInDialog(Dialog dlg, WebView webView) {
        dlg.setOnDismissListener(d -> {
            try { webView.destroy(); } catch (Throwable ignored) {}
        });
        Window dw = dlg.getWindow();
        if (dw != null) {
            dw.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            dw.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
            dw.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    | WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
        }
        dlg.show();
    }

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
        login(a, null);
    }

    static void login(Activity activity, Runnable onDone) {
        if (activity == null || !configured()) return;
        openSignIn(activity, beginLogin(activity), callbackUri -> {
            handleRedirect(callbackUri, () -> {
                Toast.makeText(activity, activity.getString(R.string.connected_as, accountLabel(activity)), Toast.LENGTH_SHORT).show();
                if (activity instanceof PlayerHost) {
                    ((PlayerHost) activity).syncOverride();
                    ((PlayerHost) activity).reloadAll();
                }
                if (onDone != null) onDone.run();
            }, err -> Toast.makeText(activity, activity.getString(R.string.login_failed, err), Toast.LENGTH_LONG).show());
        });
    }

    /** Prepares a sign-in for this device and returns the page to open, here or on a linked phone. */
    static String beginLogin(Context c) {
        SharedPreferences p = MainActivity.prefs(c);
        prefs = p;
        String verifier = random(64);
        String state = random(20);
        SecureVault.put(p, PREF_PKCE_VER, verifier);
        p.edit().putString(PREF_PKCE_STATE, state).apply();
        return buildAuthorizeUrl(clientId(), state, verifier);
    }

    /** Shows TIDAL's own sign-in page and hands back the address it returns to. */
    static void openSignIn(Activity activity, String url, Consumer<Uri> onCallback) {
        showInAppBrowser(activity, url, R.string.connect_tidal, 0, false, false, onCallback, null);
    }

    static void logout() {
        SharedPreferences p = prefs();
        if (p != null) {
            SecureVault.remove(p, PREF_ACCESS);
            SecureVault.remove(p, PREF_REFRESH);
            SecureVault.remove(p, PREF_PKCE_VER);
            p.edit().remove(PREF_EXPIRES).remove(PREF_PKCE_STATE)
                    .remove(PREF_USER_ID).remove(PREF_USER_NAME).remove(PREF_COUNTRY)
                    .remove(PREF_WEB_SIGNED_IN).apply();
        }
        userId = "";
        userName = "";
        DETAIL_CACHE.clear();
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
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(TOKEN_URL).openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setRequestMethod("POST");
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(20000);
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            try (OutputStream o = connection.getOutputStream()) { o.write(form.getBytes(StandardCharsets.UTF_8)); }
            int code = connection.getResponseCode();
            String text = readStream(code >= 400 ? connection.getErrorStream() : connection.getInputStream());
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
            if (connection != null) connection.disconnect();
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
        if (!rt.equals(SecureVault.get(p, PREF_REFRESH))) throw new IllegalStateException("TIDAL login required");   // signed out while waiting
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
        String token = validAccessTokenSync();
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setRequestMethod(method);
            connection.setConnectTimeout(14000);
            connection.setReadTimeout(20000);
            connection.setRequestProperty("Authorization", "Bearer " + token);
            connection.setRequestProperty("Accept", "application/vnd.api+json");
            if (jsonBody != null) {
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/vnd.api+json");
                try (OutputStream o = connection.getOutputStream()) { o.write(jsonBody.getBytes(StandardCharsets.UTF_8)); }
            }
            int code = connection.getResponseCode();
            if (code == 204) return new JSONObject();
            String text = readStream(code >= 400 ? connection.getErrorStream() : connection.getInputStream());
            if (code >= 400) throw new IllegalStateException("TIDAL API " + code + ": " + text);
            if (text.trim().isEmpty()) return new JSONObject();
            return new JSONObject(text);
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    /** B1B4: makes a private playlist with these TIDAL track ids (v2 JSON:API); its id. Worker thread, throws on failure. */
    static String createPlaylistSync(String name, String description, List<String> trackIds) throws Exception {
        JSONObject attrs = new JSONObject().put("name", name).put("description", description == null ? "" : description)
                .put("accessType", "UNLISTED");
        JSONObject body = new JSONObject().put("data", new JSONObject().put("type", "playlists").put("attributes", attrs));
        JSONObject res = apiSync("POST", "/playlists?countryCode=" + country, body.toString());
        JSONObject data = res.optJSONObject("data");
        String id = data == null ? "" : data.optString("id", "");
        if (id.isEmpty()) throw new IllegalStateException("TIDAL playlist not created");
        for (int i = 0; i < trackIds.size(); i += 20) {
            JSONArray part = new JSONArray();
            for (String t : trackIds.subList(i, Math.min(trackIds.size(), i + 20)))
                part.put(new JSONObject().put("type", "tracks").put("id", t));
            apiSync("POST", "/playlists/" + id + "/relationships/items?countryCode=" + country,
                    new JSONObject().put("data", part).toString());
        }
        return id;
    }

    static void loadProfileSync() {
        try {
            JSONObject response = apiSync("GET", "/users/me", null);
            JSONObject data = response.optJSONObject("data");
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

    static String resolveArtwork(JSONObject response, Map<String, JSONObject> included, int targetPx) {
        if (response == null) return "";
        JSONObject attr = response.optJSONObject("attributes");
        if (attr != null) {
            String direct = pickImageLinks(attr.optJSONArray("imageLinks"), targetPx);
            if (!direct.isEmpty()) return direct;
            String files = pickArtworkFiles(attr.optJSONArray("files"), targetPx);
            if (!files.isEmpty()) return files;
        }
        JSONObject rels = response.optJSONObject("relationships");
        if (rels != null && included != null) {
            String[] relKeys = {"coverArt", "profileArt", "artworks"};
            for (String rk : relKeys) {
                JSONObject r = rels.optJSONObject(rk);
                if (r == null) continue;
                Object d = r.opt("data");
                if (d instanceof JSONObject) {
                    JSONObject artObj = included.get(((JSONObject) d).optString("type") + ":" + ((JSONObject) d).optString("id"));
                    String u = resolveArtwork(artObj, null, targetPx);
                    if (!u.isEmpty()) return u;
                } else if (d instanceof JSONArray) {
                    JSONArray arr = (JSONArray) d;
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject ref = arr.optJSONObject(i);
                        if (ref == null) continue;
                        JSONObject artObj = included.get(ref.optString("type") + ":" + ref.optString("id"));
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

    private static List<JSONObject> relatedResources(JSONObject response, String relName, Map<String, JSONObject> included) {
        List<JSONObject> out = new ArrayList<>();
        if (response == null || included == null) return out;
        JSONObject rels = response.optJSONObject("relationships");
        JSONObject rel = rels == null ? null : rels.optJSONObject(relName);
        if (rel == null) return out;
        Object d = rel.opt("data");
        if (d instanceof JSONObject) {
            JSONObject ref = (JSONObject) d;
            JSONObject hit = included.get(ref.optString("type") + ":" + ref.optString("id"));
            if (hit != null) out.add(hit);
        } else if (d instanceof JSONArray) {
            JSONArray arr = (JSONArray) d;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject ref = arr.optJSONObject(i);
                if (ref == null) continue;
                JSONObject hit = included.get(ref.optString("type") + ":" + ref.optString("id"));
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

    static Widgets.Item parseTrackItem(JSONObject tr, Map<String, JSONObject> included) {
        if (tr == null) return null;
        String id = tr.optString("id", "");
        JSONObject attr = tr.optJSONObject("attributes");
        if (id.isEmpty() || attr == null) return null;
        String title = fullTitle(attr);
        if (title.isEmpty()) return null;
        List<JSONObject> artists = relatedResources(tr, "artists", included);
        String artistNames = joinNames(artists), firstArtistId = firstId(artists);
        List<JSONObject> albums = relatedResources(tr, "albums", included);
        String albumTitle = "", albumId = "", art = "", artSm = "";
        if (!albums.isEmpty()) {
            JSONObject al = albums.get(0);
            albumId = al.optString("id", "");
            JSONObject ala = al.optJSONObject("attributes");
            albumTitle = ala == null ? "" : ala.optString("title", "");
            art = resolveArtwork(al, included, 640);
            artSm = resolveArtwork(al, included, 160);
        }
        if (albumId.isEmpty()) albumId = relatedAlbumId(tr);
        if (art.isEmpty()) {
            art = resolveArtwork(tr, included, 640);
            artSm = resolveArtwork(tr, included, 160);
        }
        String qBadge = qualityBadgeFromTags(attr.optJSONArray("mediaTags"));
        if (!qBadge.isEmpty()) TRACK_QUALITY.put("tidal:" + id, qBadge);

        Player.Track pt = new Player.Track();
        pt.id = "tidal:" + id;
        pt.uri = "tidal:track:" + id;
        pt.name = title;
        pt.artist = !artistNames.isEmpty() ? artistNames : "TIDAL";
        pt.album = albumTitle;
        pt.albumUri = albumId.isEmpty() ? null : ("tidal:album:" + albumId);
        pt.artistUri = firstArtistId.isEmpty() ? null : ("tidal:artist:" + firstArtistId);
        pt.art = art;
        pt.artSmall = artSm.isEmpty() ? art : artSm;
        pt.duration = parseIsoDurationMs(attr.optString("duration", ""));
        return trackItem(pt, qBadge);
    }

    /** Title plus the version ("Remix", "Live") when the title does not say it already; "" without a title. */
    private static String fullTitle(JSONObject attr) {
        String title = attr.optString("title", "").trim();
        if (title.isEmpty()) return "";
        String version = attr.optString("version", "").trim();
        if (!version.isEmpty() && !title.toLowerCase(Locale.US).contains(version.toLowerCase(Locale.US))) {
            return title + " (" + version + ")";
        }
        return title;
    }

    private static Widgets.Item trackItem(Player.Track pt, String qBadge) {
        Widgets.Item item = new Widgets.Item();
        item.type = "tidal_track";
        item.id = pt.id;
        item.uri = pt.uri;
        item.title = pt.name;
        item.subtitle = pt.artist;
        item.caption = qBadge;
        item.image = pt.art;
        item.track = pt;
        return item;
    }

    private static String joinNames(List<JSONObject> artists) {
        StringBuilder names = new StringBuilder();
        for (JSONObject artist : artists) {
            JSONObject attributes = artist.optJSONObject("attributes");
            String name = attributes == null ? "" : attributes.optString("name", "");
            if (name.isEmpty()) continue;
            if (names.length() > 0) names.append(", ");
            names.append(name);
        }
        return names.toString();
    }

    private static String firstId(List<JSONObject> resources) {
        for (JSONObject resource : resources) {
            String id = resource.optString("id", "");
            if (!id.isEmpty()) return id;
        }
        return "";
    }

    private static String relatedAlbumId(JSONObject tr) {
        JSONObject rels = tr.optJSONObject("relationships");
        JSONObject alRel = rels == null ? null : rels.optJSONObject("albums");
        Object d = alRel == null ? null : alRel.opt("data");
        if (d instanceof JSONObject) {
            return ((JSONObject) d).optString("id", "");
        } else if (d instanceof JSONArray && ((JSONArray) d).length() > 0) {
            JSONObject first = ((JSONArray) d).optJSONObject(0);
            if (first != null) return first.optString("id", "");
        }
        return "";
    }

    static Widgets.Item parseAlbumItem(JSONObject al, Map<String, JSONObject> included) {
        if (al == null) return null;
        String id = al.optString("id", "");
        JSONObject attr = al.optJSONObject("attributes");
        if (id.isEmpty() || attr == null) return null;
        String title = attr.optString("title", "").trim();
        if (title.isEmpty()) return null;
        List<JSONObject> artists = relatedResources(al, "artists", included);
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
        it.image = resolveArtwork(al, included, 640);
        return it;
    }

    static Widgets.Item parseArtistItem(JSONObject ar, Map<String, JSONObject> included) {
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
        it.image = resolveArtwork(ar, included, 480);
        return it;
    }

    static Widgets.Item parsePlaylistItem(JSONObject pl, Map<String, JSONObject> included) {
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
        it.image = resolveArtwork(pl, included, 640);
        return it;
    }

    // ================================================================ High-Level API Queries

    static SearchBundle parseSearchResponse(JSONObject response) {
        SearchBundle b = new SearchBundle();
        if (response == null) return b;
        Map<String, JSONObject> inc = indexIncluded(response);
        JSONObject data = response.optJSONObject("data");
        if (data == null) {
            JSONArray arr = response.optJSONArray("data");
            if (arr != null && arr.length() > 0) data = arr.optJSONObject(0);
        }
        readSearchGroups(data, inc, b);
        readIncluded(b, response, inc);
        return b;
    }

    private static void readSearchGroups(JSONObject data, Map<String, JSONObject> included, Tidal.SearchBundle b) {
        if (data != null) {
            for (JSONObject tr : relatedResources(data, "tracks", included)) {
                Widgets.Item it = parseTrackItem(tr, included);
                if (it != null) b.tracks.add(it);
            }
            for (JSONObject al : relatedResources(data, "albums", included)) {
                Widgets.Item it = parseAlbumItem(al, included);
                if (it != null) b.albums.add(it);
            }
            for (JSONObject ar : relatedResources(data, "artists", included)) {
                Widgets.Item it = parseArtistItem(ar, included);
                if (it != null) b.artists.add(it);
            }
            for (JSONObject pl : relatedResources(data, "playlists", included)) {
                Widgets.Item it = parsePlaylistItem(pl, included);
                if (it != null) b.playlists.add(it);
            }
            List<JSONObject> hits = relatedResources(data, "topHits", included);
            if (!hits.isEmpty()) {
                JSONObject h = hits.get(0);
                String t = h.optString("type");
                if ("tracks".equals(t)) b.topResult = parseTrackItem(h, included);
                else if ("albums".equals(t)) b.topResult = parseAlbumItem(h, included);
                else if ("artists".equals(t)) b.topResult = parseArtistItem(h, included);
                else if ("playlists".equals(t)) b.topResult = parsePlaylistItem(h, included);
            }
        }
    }

    private static void readIncluded(Tidal.SearchBundle b, JSONObject response, Map<String, JSONObject> inc) {
        if (b.tracks.isEmpty() && b.albums.isEmpty() && b.artists.isEmpty() && b.playlists.isEmpty()) {
            JSONArray included = response.optJSONArray("included");
            if (included != null) {
                for (int i = 0; i < included.length(); i++) {
                    JSONObject obj = included.optJSONObject(i);
                    if (obj == null) continue;
                    String t = obj.optString("type");
                    if ("tracks".equals(t)) { Widgets.Item it = parseTrackItem(obj, inc); if (it != null) b.tracks.add(it); }
                    else if ("albums".equals(t)) { Widgets.Item it = parseAlbumItem(obj, inc); if (it != null) b.albums.add(it); }
                    else if ("artists".equals(t)) { Widgets.Item it = parseArtistItem(obj, inc); if (it != null) b.artists.add(it); }
                    else if ("playlists".equals(t)) { Widgets.Item it = parsePlaylistItem(obj, inc); if (it != null) b.playlists.add(it); }
                }
            }
        }
    }

    private static JSONObject searchApiSync(String query, String include) throws Exception {
        String path = "/searchResults?filter[query]=" + encPath(query)
                + "&countryCode=" + enc(country)
                + "&include=" + include;
        return apiSync("GET", path, null);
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
            runSearch(query, cb);
        });
    }

    private static void runSearch(String query, Consumer<Tidal.SearchBundle> cb) {
        SearchBundle b = new SearchBundle();
        String q = query.trim();
        try {
            JSONObject response;
            try {
                response = searchApiSync(q, "topHits,tracks,albums,artists,playlists");
            } catch (Throwable firstErr) {
                response = searchApiSync(q, "tracks,albums,artists,playlists");
            }
            b = parseSearchResponse(response);
            hydrateTrackArtworkSync(b.tracks);
            hydrateAlbumArtworkSync(b.albums);
            hydrateArtistArtworkSync(b.artists);
            hydratePlaylistArtworkSync(b.playlists);
            loadTopResultCover(b);
        } catch (Throwable ignored) {}
        final SearchBundle out = b;
        Spotify.MAIN.post(() -> cb.accept(out));
    }

    private static void loadTopResultCover(Tidal.SearchBundle b) {
        if (b.topResult != null && (b.topResult.image == null || b.topResult.image.isEmpty())) {
            List<Widgets.Item> pool = "tidal_track".equals(b.topResult.type) ? b.tracks
                    : "tidal_album".equals(b.topResult.type) ? b.albums
                    : "tidal_artist".equals(b.topResult.type) ? b.artists
                    : "tidal_playlist".equals(b.topResult.type) ? b.playlists : null;
            boolean matched = false;
            if (pool != null) {
                for (Widgets.Item cand : pool) {
                    if (cand != null && b.topResult.id != null && b.topResult.id.equals(cand.id)) {
                        b.topResult = cand;
                        matched = true;
                        break;
                    }
                }
            }
            if (!matched) {
                List<Widgets.Item> one = new ArrayList<>();
                one.add(b.topResult);
                if ("tidal_track".equals(b.topResult.type)) hydrateTrackArtworkSync(one);
                else if ("tidal_album".equals(b.topResult.type)) hydrateAlbumArtworkSync(one);
                else if ("tidal_artist".equals(b.topResult.type)) hydrateArtistArtworkSync(one);
                else if ("tidal_playlist".equals(b.topResult.type)) hydratePlaylistArtworkSync(one);
                b.topResult = one.get(0);
            }
        }
    }

    private static String buildFilterIds(List<String> ids, int off, int end) {
        StringBuilder sb = new StringBuilder();
        for (int i = off; i < end; i++) {
            if (i > off) sb.append('&');
            sb.append("filter[id]=").append(enc(ids.get(i)));
        }
        return sb.toString();
    }

    private static void hydrateTrackArtworkSync(List<Widgets.Item> tracks) {
        if (tracks == null || tracks.isEmpty()) return;
        // Pass 1: resolve missing artist/albumId via /tracks?filter[id]=...&include=artists,albums
        List<String> missingTrackIds = new ArrayList<>();
        collectMissingIds(tracks, missingTrackIds);
        resolveTrackLinks(missingTrackIds, tracks);
        // Pass 2: batch-fetch /albums?filter[id]=...&include=coverArt for all tracks still missing cover art
        List<String> missingAlbumIds = new ArrayList<>();
        for (Widgets.Item it : tracks) {
            if (it == null || (it.image != null && !it.image.isEmpty())) continue;
            if (it.track == null || it.track.albumUri == null || !it.track.albumUri.startsWith("tidal:album:")) continue;
            String alId = it.track.albumUri.substring("tidal:album:".length());
            if (!alId.isEmpty() && !missingAlbumIds.contains(alId)) missingAlbumIds.add(alId);
            if (missingAlbumIds.size() >= MOST_SONGS) break;
        }
        if (missingAlbumIds.isEmpty()) return;
        Map<String, String> albumArt = new HashMap<>();
        Map<String, String> albumArtSm = new HashMap<>();
        readAlbumCovers(missingAlbumIds, albumArt, albumArtSm);
        if (albumArt.isEmpty()) return;
        applyAlbumCovers(tracks, albumArt, albumArtSm);
    }

    private static void collectMissingIds(List<Widgets.Item> tracks, List<String> missingTrackIds) {
        for (Widgets.Item item : tracks) {
            if (item == null) continue;
            boolean hasArt = item.image != null && !item.image.isEmpty();
            boolean hasAlbum = item.track != null && item.track.albumUri != null && item.track.albumUri.startsWith("tidal:album:");
            boolean hasArtist = item.subtitle != null && !item.subtitle.isEmpty() && !"TIDAL".equals(item.subtitle);
            if (hasArt && hasArtist) continue;
            if (hasAlbum && hasArtist) continue;
            String raw = trackIdOf(item.uri != null ? item.uri : item.id);
            if (!raw.isEmpty() && !missingTrackIds.contains(raw)) missingTrackIds.add(raw);
            if (missingTrackIds.size() >= MOST_SONGS) break;
        }
    }

    private static void resolveTrackLinks(List<String> missingTrackIds, List<Widgets.Item> tracks) {
        for (int off = 0; off < missingTrackIds.size(); off += 20) {
            int end = Math.min(missingTrackIds.size(), off + 20);
            try {
                JSONObject response = apiSync("GET", "/tracks?countryCode=" + enc(country)
                        + "&" + buildFilterIds(missingTrackIds, off, end) + "&include=artists,albums", null);
                Map<String, JSONObject> included = indexIncluded(response);
                JSONArray data = response.optJSONArray("data");
                if (data == null) continue;
                Map<String, Widgets.Item> hydrated = new HashMap<>();
                for (int i = 0; i < data.length(); i++) {
                    Widgets.Item hi = parseTrackItem(data.optJSONObject(i), included);
                    if (hi != null) hydrated.put(hi.id, hi);
                }
                for (int i = 0; i < tracks.size(); i++) {
                    Widgets.Item orig = tracks.get(i);
                    Widgets.Item hi = orig == null ? null : hydrated.get(orig.id);
                    if (hi != null) tracks.set(i, hi);
                }
            } catch (Throwable ignored) {}
        }
    }

    private static void readAlbumCovers(List<String> missingAlbumIds, Map<String, String> albumArt, Map<String, String> albumArtSm) {
        for (int off = 0; off < missingAlbumIds.size(); off += 20) {
            int end = Math.min(missingAlbumIds.size(), off + 20);
            try {
                JSONObject response = apiSync("GET", "/albums?countryCode=" + enc(country)
                        + "&" + buildFilterIds(missingAlbumIds, off, end) + "&include=coverArt", null);
                Map<String, JSONObject> included = indexIncluded(response);
                JSONArray data = response.optJSONArray("data");
                if (data == null) continue;
                for (int i = 0; i < data.length(); i++) {
                    JSONObject al = data.optJSONObject(i);
                    if (al == null) continue;
                    String id = al.optString("id", "");
                    if (id.isEmpty()) continue;
                    String big = resolveArtwork(al, included, 640);
                    String sm = resolveArtwork(al, included, 160);
                    if (!big.isEmpty()) albumArt.put(id, big);
                    if (!sm.isEmpty()) albumArtSm.put(id, sm);
                }
            } catch (Throwable ignored) {}
        }
    }

    private static void applyAlbumCovers(List<Widgets.Item> tracks, Map<String, String> albumArt, Map<String, String> albumArtSm) {
        for (Widgets.Item item : tracks) {
            if (item == null || item.track == null || item.track.albumUri == null) continue;
            if (item.image != null && !item.image.isEmpty()) continue;
            if (!item.track.albumUri.startsWith("tidal:album:")) continue;
            String alId = item.track.albumUri.substring("tidal:album:".length());
            String big = albumArt.get(alId);
            if (big != null && !big.isEmpty()) {
                String sm = albumArtSm.get(alId);
                item.image = big;
                item.track.art = big;
                item.track.artSmall = (sm != null && !sm.isEmpty()) ? sm : big;
            }
        }
    }

    private static void hydrateAlbumArtworkSync(List<Widgets.Item> albums) {
        if (albums == null || albums.isEmpty()) return;
        List<String> missingIds = new ArrayList<>();
        for (Widgets.Item it : albums) {
            if (it == null || (it.image != null && !it.image.isEmpty())) continue;
            if (it.id == null || it.id.isEmpty() || missingIds.contains(it.id)) continue;
            missingIds.add(it.id);
            if (missingIds.size() >= 40) break;
        }
        for (int off = 0; off < missingIds.size(); off += 20) {
            int end = Math.min(missingIds.size(), off + 20);
            try {
                JSONObject response = apiSync("GET", "/albums?countryCode=" + enc(country)
                        + "&" + buildFilterIds(missingIds, off, end) + "&include=artists,coverArt", null);
                Map<String, JSONObject> included = indexIncluded(response);
                JSONArray data = response.optJSONArray("data");
                if (data == null) continue;
                Map<String, Widgets.Item> hydrated = new HashMap<>();
                for (int i = 0; i < data.length(); i++) {
                    Widgets.Item hi = parseAlbumItem(data.optJSONObject(i), included);
                    if (hi != null) hydrated.put(hi.id, hi);
                }
                for (int i = 0; i < albums.size(); i++) {
                    Widgets.Item orig = albums.get(i);
                    Widgets.Item hi = orig == null ? null : hydrated.get(orig.id);
                    if (hi != null) albums.set(i, hi);
                }
            } catch (Throwable ignored) {}
        }
    }

    private static void hydrateArtistArtworkSync(List<Widgets.Item> artists) {
        if (artists == null || artists.isEmpty()) return;
        List<String> missingIds = new ArrayList<>();
        for (Widgets.Item it : artists) {
            if (it == null || (it.image != null && !it.image.isEmpty())) continue;
            if (it.id == null || it.id.isEmpty() || missingIds.contains(it.id)) continue;
            missingIds.add(it.id);
            if (missingIds.size() >= 40) break;
        }
        for (int off = 0; off < missingIds.size(); off += 20) {
            int end = Math.min(missingIds.size(), off + 20);
            try {
                JSONObject response = apiSync("GET", "/artists?countryCode=" + enc(country)
                        + "&" + buildFilterIds(missingIds, off, end) + "&include=profileArt", null);
                Map<String, JSONObject> included = indexIncluded(response);
                JSONArray data = response.optJSONArray("data");
                if (data == null) continue;
                Map<String, Widgets.Item> hydrated = new HashMap<>();
                for (int i = 0; i < data.length(); i++) {
                    Widgets.Item hi = parseArtistItem(data.optJSONObject(i), included);
                    if (hi != null) hydrated.put(hi.id, hi);
                }
                for (int i = 0; i < artists.size(); i++) {
                    Widgets.Item orig = artists.get(i);
                    Widgets.Item hi = orig == null ? null : hydrated.get(orig.id);
                    if (hi != null) artists.set(i, hi);
                }
            } catch (Throwable ignored) {}
        }
    }

    /** Resolves an alternate playable track ID when TIDAL marks a catalog track as replaced. */
    static String resolveReplacementSync(String trackId) {
        if (trackId == null || trackId.isEmpty() || !loggedIn()) return "";
        try {
            JSONObject response = apiSync("GET", "/tracks/" + encPath(trackId)
                    + "?countryCode=" + enc(country) + "&include=replacement", null);
            JSONObject data = response.optJSONObject("data");
            if (data == null) return "";
            JSONObject rels = data.optJSONObject("relationships");
            JSONObject repRel = rels == null ? null : rels.optJSONObject("replacement");
            Object d = repRel == null ? null : repRel.opt("data");
            if (d instanceof JSONObject) return ((JSONObject) d).optString("id", "");
            if (d instanceof JSONArray && ((JSONArray) d).length() > 0) {
                JSONObject first = ((JSONArray) d).optJSONObject(0);
                return first == null ? "" : first.optString("id", "");
            }
            return "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static void hydratePlaylistArtworkSync(List<Widgets.Item> playlists) {
        if (playlists == null || playlists.isEmpty()) return;
        List<String> missingIds = new ArrayList<>();
        for (Widgets.Item it : playlists) {
            if (it == null || (it.image != null && !it.image.isEmpty())) continue;
            if (it.id == null || it.id.isEmpty() || missingIds.contains(it.id)) continue;
            missingIds.add(it.id);
            if (missingIds.size() >= 40) break;
        }
        for (int off = 0; off < missingIds.size(); off += 20) {
            int end = Math.min(missingIds.size(), off + 20);
            try {
                JSONObject response = apiSync("GET", "/playlists?countryCode=" + enc(country)
                        + "&" + buildFilterIds(missingIds, off, end) + "&include=coverArt", null);
                Map<String, JSONObject> included = indexIncluded(response);
                JSONArray data = response.optJSONArray("data");
                if (data == null) continue;
                Map<String, Widgets.Item> hydrated = new HashMap<>();
                for (int i = 0; i < data.length(); i++) {
                    Widgets.Item hi = parsePlaylistItem(data.optJSONObject(i), included);
                    if (hi != null) hydrated.put(hi.id, hi);
                }
                for (int i = 0; i < playlists.size(); i++) {
                    Widgets.Item orig = playlists.get(i);
                    Widgets.Item hi = orig == null ? null : hydrated.get(orig.id);
                    if (hi != null) playlists.set(i, hi);
                }
            } catch (Throwable ignored) {}
        }
    }

    private static List<Widgets.Item> fetchUserMixPlaylistsSync(String endpoint) {
        List<Widgets.Item> out = new ArrayList<>();
        String[] paths = { endpoint + "?include=items,items.coverArt", endpoint + "?include=items" };
        for (String path : paths) {
            try {
                JSONObject response = apiSync("GET", path, null);
                Map<String, JSONObject> included = indexIncluded(response);
                JSONObject data = response.optJSONObject("data");
                JSONObject rels = data == null ? null : data.optJSONObject("relationships");
                JSONObject itemsRel = rels == null ? null : rels.optJSONObject("items");
                JSONArray refs = itemsRel == null ? null : itemsRel.optJSONArray("data");
                if (refs != null) {
                    for (int i = 0; i < refs.length(); i++) {
                        JSONObject ref = refs.optJSONObject(i);
                        if (ref == null) continue;
                        String id = ref.optString("id", "");
                        if (id.isEmpty()) continue;
                        JSONObject obj = included.get(ref.optString("type") + ":" + id);
                        Widgets.Item item = parsePlaylistItem(obj, included);
                        if (item != null) out.add(item);
                        else {
                            Widgets.Item stub = new Widgets.Item();
                            stub.type = "tidal_playlist";
                            stub.id = id;
                            stub.uri = "tidal:playlist:" + id;
                            stub.title = "TIDAL Mix";
                            out.add(stub);
                        }
                    }
                }
                if (!out.isEmpty()) break;
            } catch (Throwable ignored) {}
        }
        hydratePlaylistArtworkSync(out);
        return out;
    }

    private static List<Widgets.Item> fetchPlaylistTracksSync(String playlistId, int limit) {
        List<Widgets.Item> tracks = new ArrayList<>();
        if (playlistId == null || playlistId.isEmpty()) return tracks;
        try {
            JSONObject response = apiSync("GET", "/playlists/" + encPath(playlistId)
                    + "?countryCode=" + enc(country) + "&include=items", null);
            Map<String, JSONObject> included = indexIncluded(response);
            JSONObject data = response.optJSONObject("data");
            if (data != null) {
                for (JSONObject tr : relatedResources(data, "items", included)) {
                    Widgets.Item ti = parseTrackItem(tr, included);
                    if (ti != null) {
                        tracks.add(ti);
                        if (tracks.size() >= limit) break;
                    }
                }
            }
        } catch (Throwable ignored) {}
        if (tracks.isEmpty()) {
            try {
                JSONObject res = apiSync("GET", "/playlists/" + encPath(playlistId)
                        + "/relationships/items?countryCode=" + enc(country) + "&include=items", null);
                Map<String, JSONObject> inc = indexIncluded(res);
                JSONArray refs = res.optJSONArray("data");
                if (refs != null) {
                    for (int i = 0; i < refs.length() && tracks.size() < limit; i++) {
                        JSONObject ref = refs.optJSONObject(i);
                        JSONObject tr = ref == null ? null : inc.get(ref.optString("type") + ":" + ref.optString("id"));
                        Widgets.Item ti = parseTrackItem(tr, inc);
                        if (ti != null) tracks.add(ti);
                    }
                }
            } catch (Throwable ignored) {}
        }
        hydrateTrackArtworkSync(tracks);
        return tracks;
    }

    private static List<Widgets.Item> fetchRecommendedNewTracksSync(List<Widgets.Item> favTracks) {
        List<Widgets.Item> out = new ArrayList<>();
        // 1) Official TIDAL Recommended New Tracks (userNewReleaseMixes/me -> playlist tracks)
        List<Widgets.Item> newRelMixes = fetchUserMixPlaylistsSync("/userNewReleaseMixes/me");
        for (int i = 0; i < newRelMixes.size() && i < 2 && out.size() < 24; i++) {
            for (Widgets.Item ti : fetchPlaylistTracksSync(newRelMixes.get(i).id, 24 - out.size())) {
                out.add(ti);
            }
        }
        // 2) Fallback: Discovery Mix tracks
        if (out.isEmpty()) {
            List<Widgets.Item> discMixes = fetchUserMixPlaylistsSync("/userDiscoveryMixes/me");
            if (!discMixes.isEmpty()) out.addAll(fetchPlaylistTracksSync(discMixes.get(0).id, 24));
        }
        // 3) Fallback: similar tracks from user's favorite tracks
        if (out.isEmpty() && favTracks != null) {
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (int s = 0; s < favTracks.size() && s < 2 && out.size() < 20; s++) {
                String trackId = trackIdOf(favTracks.get(s).uri != null ? favTracks.get(s).uri : favTracks.get(s).id);
                if (trackId.isEmpty()) continue;
                try {
                    JSONObject response = apiSync("GET", "/tracks/" + encPath(trackId)
                            + "/relationships/similarTracks?countryCode=" + enc(country) + "&include=similarTracks", null);
                    Map<String, JSONObject> included = indexIncluded(response);
                    JSONArray refs = response.optJSONArray("data");
                    if (refs != null) {
                        for (int i = 0; i < refs.length() && out.size() < 20; i++) {
                            JSONObject ref = refs.optJSONObject(i);
                            JSONObject tr = ref == null ? null : included.get(ref.optString("type") + ":" + ref.optString("id"));
                            Widgets.Item ti = parseTrackItem(tr, included);
                            if (ti != null && seen.add(ti.id)) out.add(ti);
                        }
                    }
                } catch (Throwable ignored) {}
            }
            hydrateTrackArtworkSync(out);
        }
        return out;
    }

    private static List<Widgets.Item> fetchAlbumsYoullLoveSync(List<Widgets.Item> favAlbums, List<Widgets.Item> seedTracks) {
        List<Widgets.Item> out = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        List<String> seeds = new ArrayList<>();
        collectSeeds(favAlbums, seen, seeds, seedTracks);
        addSimilarAlbums(seeds, out, seen);
        hydrateAlbumArtworkSync(out);
        return out;
    }

    private static void collectSeeds(List<Widgets.Item> favAlbums, java.util.Set<String> seen, List<String> seeds, List<Widgets.Item> seedTracks) {
        if (favAlbums != null) {
            for (Widgets.Item al : favAlbums) {
                if (al == null || al.id == null || al.id.isEmpty()) continue;
                seen.add(al.id);
                if (seeds.size() < 3) seeds.add(al.id);
            }
        }
        if (seeds.size() < 3 && seedTracks != null) {
            for (Widgets.Item tr : seedTracks) {
                if (tr == null || tr.track == null || tr.track.albumUri == null) continue;
                if (!tr.track.albumUri.startsWith("tidal:album:")) continue;
                String alId = tr.track.albumUri.substring("tidal:album:".length());
                if (!alId.isEmpty() && !seeds.contains(alId)) {
                    seeds.add(alId);
                    if (seeds.size() >= 3) break;
                }
            }
        }
    }

    private static void addSimilarAlbums(List<String> seeds, List<Widgets.Item> out, java.util.Set<String> seen) {
        for (String seedId : seeds) {
            if (out.size() >= 16) break;
            try {
                JSONObject response = apiSync("GET", "/albums/" + encPath(seedId)
                        + "/relationships/similarAlbums?countryCode=" + enc(country) + "&include=similarAlbums", null);
                Map<String, JSONObject> included = indexIncluded(response);
                JSONArray refs = response.optJSONArray("data");
                if (refs != null) {
                    for (int i = 0; i < refs.length() && out.size() < 16; i++) {
                        JSONObject ref = refs.optJSONObject(i);
                        JSONObject alObj = ref == null ? null : included.get(ref.optString("type") + ":" + ref.optString("id"));
                        Widgets.Item ai = parseAlbumItem(alObj, included);
                        if (ai != null && seen.add(ai.id)) out.add(ai);
                    }
                }
            } catch (Throwable ignored) {}
        }
    }

    private static List<Widgets.Item> fetchPlaylistsYoullLoveSync(List<Widgets.Item> myPls, List<Widgets.Item> favArtists) {
        List<Widgets.Item> out = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        if (myPls != null) {
            for (Widgets.Item p : myPls) if (p != null && p.id != null) seen.add(p.id);
        }
        // 1) Personalized TIDAL Daily Mixes & Discovery Mixes
        for (Widgets.Item p : fetchUserMixPlaylistsSync("/userDailyMixes/me")) {
            if (p != null && seen.add(p.id)) out.add(p);
        }
        for (Widgets.Item p : fetchUserMixPlaylistsSync("/userDiscoveryMixes/me")) {
            if (p != null && seen.add(p.id)) out.add(p);
        }
        // 2) User / community playlists matching user's favorite artists
        if (favArtists != null) {
            for (int a = 0; a < favArtists.size() && a < 2 && out.size() < 16; a++) {
                String name = favArtists.get(a) == null ? "" : favArtists.get(a).title;
                if (name == null || name.trim().isEmpty()) continue;
                try {
                    JSONObject res = searchApiSync(name.trim(), "playlists");
                    SearchBundle sb = parseSearchResponse(res);
                    for (Widgets.Item pl : sb.playlists) {
                        if (pl != null && seen.add(pl.id)) {
                            out.add(pl);
                            if (out.size() >= 16) break;
                        }
                    }
                } catch (Throwable ignored) {}
            }
        }
        hydratePlaylistArtworkSync(out);
        return out;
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
            loadHome(cb);
        });
    }

    private static void loadHome(Consumer<Map<String, List<Widgets.Item>>> cb) {
        Map<String, List<Widgets.Item>> out = new LinkedHashMap<>();
        if (userId().isEmpty()) loadProfileSync();
        String uid = userId();
        loadPersonalHome(uid, out);
        loadPublicHome(out);
        Spotify.MAIN.post(() -> cb.accept(out));
    }

    private static void loadPersonalHome(String uid, Map<String, List<Widgets.Item>> out) {
        if (!uid.isEmpty()) {
            List<Widgets.Item> favTracks = fetchCollectionSync(uid, "tracks");
            List<Widgets.Item> favAlbums = fetchCollectionSync(uid, "albums");
            List<Widgets.Item> myPls = fetchUserPlaylistsSync(uid);
            List<Widgets.Item> favArtists = fetchCollectionSync(uid, "artists");

            List<Widgets.Item> recTracks = fetchRecommendedNewTracksSync(favTracks);
            List<Widgets.Item> homeTracks = !recTracks.isEmpty() ? recTracks : favTracks;
            if (!homeTracks.isEmpty()) out.put("tracks", homeTracks);

            List<Widgets.Item> albumsLove = fetchAlbumsYoullLoveSync(favAlbums, !recTracks.isEmpty() ? recTracks : favTracks);
            if (!albumsLove.isEmpty()) out.put("albums_love", albumsLove);

            List<Widgets.Item> plsLove = fetchPlaylistsYoullLoveSync(myPls, favArtists);
            if (!plsLove.isEmpty()) out.put("playlists_love", plsLove);

            if (!favAlbums.isEmpty()) out.put("albums", favAlbums);
            if (!myPls.isEmpty()) out.put("playlists", myPls);
            if (!favArtists.isEmpty()) out.put("artists", favArtists);
        }
    }

    private static void loadPublicHome(Map<String, List<Widgets.Item>> out) {
        if (out.isEmpty()) {
            // Graceful fallback to popular catalog tracks/albums when user collection scopes are restricted
            try {
                JSONObject res = searchApiSync("top hits", "tracks,albums,playlists");
                SearchBundle sb = parseSearchResponse(res);
                hydrateTrackArtworkSync(sb.tracks);
                hydrateAlbumArtworkSync(sb.albums);
                hydratePlaylistArtworkSync(sb.playlists);
                if (!sb.tracks.isEmpty()) out.put("tracks", sb.tracks);
                if (!sb.albums.isEmpty()) out.put("albums", sb.albums);
                if (!sb.playlists.isEmpty()) out.put("playlists", sb.playlists);
            } catch (Throwable ignored) {}
        }
    }

    static List<Widgets.Item> fetchCollectionSync(String uid, String kind) {
        List<Widgets.Item> list = new ArrayList<>();
        if (uid == null || uid.isEmpty()) return list;
        // 1) Current TIDAL Open API v2 resource-specific collection endpoints (/userCollection*/me)
        String[] candidates;
        candidates = collectionPaths(kind);
        readCollection(candidates, kind, list);
        if ("tracks".equals(kind)) hydrateTrackArtworkSync(list);
        else if ("albums".equals(kind)) hydrateAlbumArtworkSync(list);
        return list;
    }

    private static String[] collectionPaths(String kind) {
        String[] candidates;
        if ("tracks".equals(kind)) {
            candidates = new String[] {
                    "/userCollectionTracks/me?include=items,items.artists,items.albums,items.albums.coverArt",
                    "/userCollectionTracks/me?include=items,items.artists,items.albums"
            };
        } else if ("albums".equals(kind)) {
            candidates = new String[] {
                    "/userCollectionAlbums/me?include=items,items.artists,items.coverArt"
            };
        } else if ("artists".equals(kind)) {
            candidates = new String[] {
                    "/userCollectionArtists/me?include=items,items.profileArt"
            };
        } else {
            candidates = new String[] {
                    "/userCollectionPlaylists/me?include=items,items.coverArt"
            };
        }
        return candidates;
    }

    private static void readCollection(String[] candidates, String kind, List<Widgets.Item> list) {
        for (String path : candidates) {
            try {
                JSONObject response = apiSync("GET", path, null);
                Map<String, JSONObject> included = indexIncluded(response);
                JSONObject data = response.optJSONObject("data");
                JSONObject rels = data == null ? null : data.optJSONObject("relationships");
                JSONObject itemsRel = rels == null ? null : rels.optJSONObject("items");
                JSONArray refs = itemsRel == null ? null : itemsRel.optJSONArray("data");
                if (refs != null) {
                    for (int i = 0; i < refs.length(); i++) {
                        JSONObject ref = refs.optJSONObject(i);
                        if (ref == null) continue;
                        JSONObject obj = included.get(ref.optString("type") + ":" + ref.optString("id"));
                        if (obj == null) continue;
                        Widgets.Item it = "tracks".equals(kind) ? parseTrackItem(obj, included)
                                : "albums".equals(kind) ? parseAlbumItem(obj, included)
                                : "artists".equals(kind) ? parseArtistItem(obj, included)
                                : parsePlaylistItem(obj, included);
                        if (it != null) list.add(it);
                    }
                }
                if ("tracks".equals(kind)) readMoreSongs(data, list);
                if (!list.isEmpty()) break;
            } catch (Throwable ignored) {}
        }
    }

    static List<Widgets.Item> fetchUserPlaylistsSync(String uid) {
        List<Widgets.Item> list = new ArrayList<>();
        if (uid == null || uid.isEmpty()) return list;
        try {
            String nextPath = "/playlists?countryCode=" + enc(country)
                    + "&filter[owners.id]=" + enc(uid) + "&include=coverArt";
            java.util.Set<String> seenNext = new java.util.HashSet<>();
            for (int page = 0; page < 10 && nextPath != null && !nextPath.isEmpty() && list.size() < 500 && seenNext.add(nextPath); page++) {
                JSONObject response = apiSync("GET", nextPath, null);
                Map<String, JSONObject> included = indexIncluded(response);
                JSONArray data = response.optJSONArray("data");
                int before = list.size();
                if (data != null) {
                    for (int i = 0; i < data.length(); i++) {
                        Widgets.Item it = parsePlaylistItem(data.optJSONObject(i), included);
                        if (it != null) list.add(it);
                    }
                }
                if (list.size() == before) break;
                JSONObject links = response.optJSONObject("links");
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

    private static final java.util.Map<String, Object[]> DETAIL_CACHE = java.util.Collections.synchronizedMap(
            new java.util.LinkedHashMap<String, Object[]>(24, 0.75f, true) {
                @Override protected boolean removeEldestEntry(java.util.Map.Entry<String, Object[]> e) { return size() > 24; }
            });
    private static final long DETAIL_CACHE_MS = 10 * 60_000L;

    static void fetchDetail(String type, String id, Consumer<DetailData> cb) { fetchDetail(type, id, null, cb); }

    /** B1E8: {@code first} (may be null) gets a long list's first songs while the other pages are still read. */
    static void fetchDetail(String type, String id, Consumer<DetailData> first, Consumer<DetailData> cb) {
        if (!loggedIn() || id == null || id.isEmpty()) {
            Spotify.MAIN.post(() -> cb.accept(new DetailData()));
            return;
        }
        final String rawId = id.replaceFirst("^tidal:(?:album|artist|playlist|track):", "").replaceFirst("^tidal:", "").trim();
        if (rawId.isEmpty()) {
            Spotify.MAIN.post(() -> cb.accept(new DetailData()));
            return;
        }
        final String cKey = type + ":" + rawId;
        Object[] hit = DETAIL_CACHE.get(cKey);
        if (hit != null && (SystemClock.elapsedRealtime() - (Long) hit[1]) < DETAIL_CACHE_MS) {
            final DetailData cached = (DetailData) hit[0];
            Spotify.MAIN.post(() -> cb.accept(cached));
            return;
        }
        IO.execute(() -> {
            loadDetail(rawId, type, first, cb);
        });
    }

    /** Off the main thread: hands over a copy of what is there, if more pages follow. */
    private static void showFirst(DetailData d, JSONObject data, Consumer<DetailData> first) {
        JSONObject rels = data == null ? null : data.optJSONObject("relationships");
        if (first == null || d.tracks.isEmpty() || nextPage(rels == null ? null : rels.optJSONObject("items")) == null) return;
        try { hydrateTrackArtworkSync(d.tracks); } catch (Throwable ignored) {}
        DetailData copy = new DetailData();
        copy.id = d.id; copy.type = d.type; copy.title = d.title; copy.subtitle = d.subtitle; copy.meta = d.meta; copy.image = d.image;
        copy.tracks.addAll(d.tracks);
        Spotify.MAIN.post(() -> first.accept(copy));
    }

    private static void loadDetail(String rawId, String type, Consumer<DetailData> first, Consumer<DetailData> cb) {
        DetailData detail = new DetailData();
        detail.id = rawId;
        detail.type = type;
        try {
            if ("tidal_album".equals(type)) {
                loadAlbumDetail(rawId, detail, first);
            } else if ("tidal_playlist".equals(type)) {
                JSONObject response = apiSync("GET", "/playlists/" + encPath(rawId) + "?countryCode=" + enc(country)
                        + "&include=coverArt,items", null);
                Map<String, JSONObject> included = indexIncluded(response);
                JSONObject data = response.optJSONObject("data");
                if (data != null) {
                    Widgets.Item meta = parsePlaylistItem(data, included);
                    if (meta != null) {
                        detail.title = meta.title;
                        detail.subtitle = meta.subtitle;
                        detail.image = meta.image;
                    }
                    for (JSONObject tr : relatedResources(data, "items", included)) {
                        Widgets.Item ti = parseTrackItem(tr, included);
                        if (ti != null) detail.tracks.add(ti);
                    }
                    showFirst(detail, data, first);
                    readMoreSongs(data, detail.tracks);
                }
                hydrateTrackArtworkSync(detail.tracks);
            } else if ("tidal_artist".equals(type)) {
                loadArtistTop(rawId, detail);
                loadArtistInfo(rawId, detail);
                List<Widgets.Item> als = new ArrayList<>();
                loadArtistAlbums(rawId, als);
                hydrateTrackArtworkSync(detail.tracks);
                hydrateAlbumArtworkSync(als);
                if (!als.isEmpty()) {
                    List<Widgets.Item> albumsOnly = new ArrayList<>(), singlesOnly = new ArrayList<>();
                    for (Widgets.Item al : als) {
                        String sub = al.subtitle == null ? "" : al.subtitle.toLowerCase(java.util.Locale.ROOT);
                        if (sub.contains("single") || sub.contains("ep")) singlesOnly.add(al);
                        else albumsOnly.add(al);
                    }
                    if (!albumsOnly.isEmpty()) detail.shelves.put(app != null ? app.getString(R.string.albums) : "Albums", albumsOnly);
                    if (!singlesOnly.isEmpty()) detail.shelves.put(app != null ? app.getString(R.string.singles_and_eps) : "Singles & EPs", singlesOnly);
                    if (albumsOnly.isEmpty() && singlesOnly.isEmpty()) detail.shelves.put(app != null ? app.getString(R.string.albums) : "Albums", als);
                }
            }
        } catch (Throwable ignored) {}
        if (!detail.tracks.isEmpty() || !detail.shelves.isEmpty()) {
            DETAIL_CACHE.put(type + ":" + rawId, new Object[]{detail, SystemClock.elapsedRealtime()});
        }
        Spotify.MAIN.post(() -> cb.accept(detail));
    }

    private static void loadAlbumDetail(String rawId, DetailData d, Consumer<DetailData> first) throws Exception {
        JSONObject res = apiSync("GET", "/albums/" + encPath(rawId) + "?countryCode=" + enc(country)
                + "&include=artists,coverArt,items", null);
        Map<String, JSONObject> inc = indexIncluded(res);
        JSONObject data = res.optJSONObject("data");
        readAlbumData(data, inc, d);
        readAlbumItems(d, rawId);
        showFirst(d, data, first);
        readMoreSongs(data, d.tracks);
        for (Widgets.Item it : d.tracks) {
            if (it.image != null && !it.image.isEmpty()) continue;
            it.image = d.image;
            if (it.track != null) it.track.art = it.track.artSmall = d.image;
        }
        hydrateTrackArtworkSync(d.tracks);
    }

    private static final int MOST_SONGS = 300;

    /** B1E7: an album, playlist or collection answers with its first songs only; the rest follow page by page. */
    private static void readMoreSongs(JSONObject data, List<Widgets.Item> songs) {
        JSONObject rels = data == null ? null : data.optJSONObject("relationships");
        String next = nextPage(rels == null ? null : rels.optJSONObject("items"));
        java.util.Set<String> seen = new java.util.HashSet<>();
        while (next != null && songs.size() < MOST_SONGS && seen.add(next)) {
            try {
                JSONObject page = apiSync("GET", next, null);
                Map<String, JSONObject> included = indexIncluded(page);
                JSONArray refs = page.optJSONArray("data");
                for (int i = 0; refs != null && i < refs.length(); i++) {
                    JSONObject ref = refs.optJSONObject(i);
                    Widgets.Item it = ref == null ? null : parseTrackItem(included.get(ref.optString("type") + ":" + ref.optString("id")), included);
                    if (it != null) songs.add(it);
                }
                next = nextPage(page);
            } catch (Throwable t) { return; }
        }
    }

    static String nextPage(JSONObject part) {
        JSONObject links = part == null ? null : part.optJSONObject("links");
        String next = links == null || links.isNull("next") ? "" : links.optString("next", "");
        if (next.isEmpty()) return null;
        if (!next.contains("include=")) next += (next.contains("?") ? "&" : "?") + "include=items";
        return next.startsWith("http") || next.startsWith("/") ? next : "/" + next;
    }

    private static void readAlbumData(JSONObject data, Map<String, JSONObject> included, Tidal.DetailData detail) {
        if (data != null) {
            Widgets.Item meta = parseAlbumItem(data, included);
            if (meta != null) {
                detail.title = meta.title;
                detail.subtitle = meta.subtitle;
                detail.image = meta.image;
            }
            JSONObject attr = data.optJSONObject("attributes");
            if (attr != null) {
                String rd = attr.optString("releaseDate", "");
                int n = attr.optInt("numberOfItems", 0);
                detail.meta = (rd.length() >= 4 ? rd.substring(0, 4) : rd) + (n > 0 ? (" · " + n + " tracks") : "");
            }
            for (JSONObject tr : relatedResources(data, "items", included)) {
                Widgets.Item ti = parseTrackItem(tr, included);
                if (ti != null) {
                    if (ti.image == null || ti.image.isEmpty()) {
                        ti.image = detail.image;
                        if (ti.track != null) { ti.track.art = detail.image; ti.track.artSmall = detail.image; }
                    }
                    detail.tracks.add(ti);
                }
            }
        }
    }

    private static void readAlbumItems(Tidal.DetailData detail, String rawId) throws Exception {
        if (detail.tracks.isEmpty()) {
            JSONObject itRes = apiSync("GET", "/albums/" + encPath(rawId) + "/relationships/items?countryCode=" + enc(country)
                    + "&include=items", null);
            Map<String, JSONObject> inc2 = indexIncluded(itRes);
            JSONArray array = itRes.optJSONArray("data");
            if (array != null) {
                for (int i = 0; i < array.length(); i++) {
                    JSONObject ref = array.optJSONObject(i);
                    JSONObject tr = ref == null ? null : inc2.get(ref.optString("type") + ":" + ref.optString("id"));
                    Widgets.Item ti = parseTrackItem(tr, inc2);
                    if (ti != null) {
                        if (ti.image == null || ti.image.isEmpty()) {
                            ti.image = detail.image;
                            if (ti.track != null) { ti.track.art = detail.image; ti.track.artSmall = detail.image; }
                        }
                        detail.tracks.add(ti);
                    }
                }
            }
        }
    }

    private static void loadArtistTop(String rawId, Tidal.DetailData detail) {
        try {
            JSONObject response = apiSync("GET", "/artists/" + encPath(rawId) + "?countryCode=" + enc(country)
                    + "&include=profileArt", null);
            Map<String, JSONObject> included = indexIncluded(response);
            JSONObject data = response.optJSONObject("data");
            if (data != null) {
                Widgets.Item meta = parseArtistItem(data, included);
                if (meta != null) {
                    detail.title = meta.title;
                    detail.subtitle = "TIDAL";
                    detail.image = meta.image;
                }
            }
        } catch (Throwable ignored) {}
    }

    private static void loadArtistInfo(String rawId, Tidal.DetailData detail) {
        try {
            JSONObject trRes = apiSync("GET", "/artists/" + encPath(rawId)
                    + "/relationships/tracks?collapseBy=FINGERPRINT&countryCode=" + enc(country)
                    + "&include=tracks", null);
            Map<String, JSONObject> included = indexIncluded(trRes);
            JSONArray refs = trRes.optJSONArray("data");
            if (refs != null) {
                for (int i = 0; i < refs.length() && detail.tracks.size() < 20; i++) {
                    JSONObject ref = refs.optJSONObject(i);
                    JSONObject tr = ref == null ? null : included.get(ref.optString("type") + ":" + ref.optString("id"));
                    Widgets.Item ti = parseTrackItem(tr, included);
                    if (ti != null) detail.tracks.add(ti);
                }
            }
        } catch (Throwable ignored) {}
    }

    private static void loadArtistAlbums(String rawId, List<Widgets.Item> als) {
        try {
            JSONObject alRes = apiSync("GET", "/artists/" + encPath(rawId)
                    + "/relationships/albums?countryCode=" + enc(country)
                    + "&include=albums", null);
            Map<String, JSONObject> included = indexIncluded(alRes);
            JSONArray refs = alRes.optJSONArray("data");
            if (refs != null) {
                for (int i = 0; i < refs.length() && als.size() < 24; i++) {
                    JSONObject ref = refs.optJSONObject(i);
                    JSONObject al = ref == null ? null : included.get(ref.optString("type") + ":" + ref.optString("id"));
                    Widgets.Item ai = parseAlbumItem(al, included);
                    if (ai != null) als.add(ai);
                }
            }
        } catch (Throwable ignored) {}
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
                            "/userCollectionTracks/me/relationships/items?countryCode=" + enc(country),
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
        Player.restoredPending = false;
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

    /** The sleep timer ended with the previous song: the current one is shown but opens only when asked to play. */
    private static boolean heldBySleep;

    static void startCurrent(long seekMs) {
        heldBySleep = false;
        if (index < 0 || index >= queue.size()) return;
        Player.Track t = queue.get(index);
        if (t == null) return;
        boolean changed = Player.track == null || !t.id.equals(Player.track.id);
        Player.track = t;
        // Wait for TidalWeb SDK PLAYING confirmation so the seekbar never advances when playback hasn't started
        Player.playing = false;
        Player.progress = seekMs;
        Player.stamp = SystemClock.elapsedRealtime();
        loadTrackCover(t);
        Player.hasDevice = true;
        Player.deviceName = "TIDAL";
        Player.deviceType = "Smartphone";
        Player.deviceId = "tidal_web";
        if (changed) {
            Boolean cachedLike = Player.LIKED_CACHE.get(t.id);
            Player.liked = cachedLike != null && cachedLike;
            heldBySleep = TrackActions.announceTrack();
        }
        Player.notifyAll0();
        if (app != null) {
            LocalMusic.PlaybackService.claimControl(app);
            if (!heldBySleep) Recap.recordPlay(app, t);
        }
        if (heldBySleep) { TidalWeb.pause(); return; }
        openInWeb(t, seekMs);
    }

    private static void openInWeb(Player.Track t, long seekMs) {
        Activity act = Player.activity;
        Context ctx = act != null ? act : app;
        android.view.ViewGroup host = (act instanceof PlayerHost) ? ((PlayerHost) act).playerRoot() : null;
        String alId = (t.albumUri != null && t.albumUri.startsWith("tidal:album:"))
                ? t.albumUri.substring("tidal:album:".length()) : "";
        TidalWeb.playTrack(ctx, host, trackIdOf(t.uri != null ? t.uri : t.id), alId, seekMs);
    }

    private static void loadTrackCover(Player.Track t) {
        if ((t.art == null || t.art.isEmpty()) && t.albumUri != null && t.albumUri.startsWith("tidal:album:")) {
            final String alId = t.albumUri.substring("tidal:album:".length());
            IO.execute(() -> {
                try {
                    JSONObject response = apiSync("GET", "/albums/" + encPath(alId) + "?countryCode=" + enc(country) + "&include=coverArt", null);
                    Map<String, JSONObject> included = indexIncluded(response);
                    String big = resolveArtwork(response.optJSONObject("data"), included, 640);
                    String sm = resolveArtwork(response.optJSONObject("data"), included, 160);
                    if (!big.isEmpty()) {
                        t.art = big;
                        t.artSmall = sm.isEmpty() ? big : sm;
                        Spotify.MAIN.post(() -> {
                            if (Player.track == t) {
                                for (Runnable r : new ArrayList<>(Player.trackListeners)) r.run();
                                Player.notifyAll0();
                                if (app != null) LocalMusic.PlaybackService.update(app);
                            }
                        });
                    }
                } catch (Throwable ignored) {}
            });
        }
    }

    static void sync() {
        if (!isTidal(Player.track)) return;
        Player.stamp = SystemClock.elapsedRealtime();
        Player.notifyAll0();
        if (app != null) LocalMusic.PlaybackService.update(app);
    }

    static void toggle() {
        if (!isTidal(Player.track)) return;
        if (heldBySleep) { startCurrent(Player.progress); return; }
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
        Player.Track current = (index >= 0 && index < queue.size()) ? queue.get(index) : null;
        if (on) {
            List<Player.Track> rest = new ArrayList<>(queue);
            if (current != null) rest.remove(current);
            Collections.shuffle(rest, new Random());
            queue.clear();
            if (current != null) queue.add(current);
            queue.addAll(rest);
            index = 0;
        } else if (!unshuffled.isEmpty()) {
            queue.clear();
            queue.addAll(unshuffled);
            index = current == null ? 0 : Math.max(0, queue.indexOf(current));
        }
    }

    static void onTrackEnded() {
        if (TrackActions.sleepAtSongEnd()) { Player.playing = false; Player.progress = 0; sync(); return; }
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

    static void moveQueue(int from, int to) {
        int n = queue.size();
        if (from < 0 || from >= n || to < 0 || to >= n || from == to) return;
        Player.Track moved = queue.remove(from);
        queue.add(to, moved);
        if (index == from) index = to;
        else if (from < index && to >= index) index--;
        else if (from > index && to <= index) index++;
        QueueOrder.arranged(unshuffled, queue);
        if (LocalMusic.app != null) SessionState.saveSoon(LocalMusic.app);
    }

    static void enqueue(List<Player.Track> songs, boolean next) {
        QueueOrder.insert(unshuffled, queue, index, songs, next);
        if (LocalMusic.app != null) SessionState.saveSoon(LocalMusic.app);
    }

    static void clearUpcoming() {
        QueueOrder.clearAfter(unshuffled, queue, index);
        if (LocalMusic.app != null) SessionState.saveSoon(LocalMusic.app);
    }

    static void removeFromQueue(int at) {
        int n = queue.size();
        if (at < 0 || at >= n || at == index) return;
        QueueOrder.removed(unshuffled, queue, queue.remove(at));
        if (at < index) index--;
        if (LocalMusic.app != null) SessionState.saveSoon(LocalMusic.app);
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
