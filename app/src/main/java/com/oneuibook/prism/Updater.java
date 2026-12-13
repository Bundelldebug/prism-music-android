package com.oneuibook.prism;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * In-app updates from the project's GitHub releases: checks the latest release, offers it, downloads the APK with
 * the system download manager and hands it to the package installer (the user confirms the install there; Android
 * asks once to allow installs from Prism). Releases are signed with the same key, so they install over this one.
 */
final class Updater {
    private Updater() {}

    static final String REPO = "Bundelldebug/prism-music-android";
    static final String PREF_AUTO = "update_auto";
    private static final long DAY = 24L * 60 * 60 * 1000;

    static final class Release {
        String version, notes, apkUrl, pageUrl;
    }

    interface Cb { void done(Release newer, String error); }

    /** Background check, at most once a day, only if the user leaves automatic checks on. */
    static void autoCheck(Activity a) {
        android.content.SharedPreferences p = MainActivity.prefs(a);
        if (!p.getBoolean(PREF_AUTO, true) || "robolectric".equals(android.os.Build.FINGERPRINT)) return;
        long now = System.currentTimeMillis();
        if (now - p.getLong("update_last", 0) < DAY) return;
        p.edit().putLong("update_last", now).apply();
        check((r, err) -> { if (r != null && !a.isFinishing() && !a.isDestroyed()) offer(a, r); });
    }

    /** Fetches the latest release; calls back on the main thread with it if it is newer than this build. */
    static void check(Cb cb) {
        new Thread(() -> {
            Release r = null;
            String err = null;
            try {
                HttpURLConnection connection = (HttpURLConnection) new URL("https://api.github.com/repos/" + REPO + "/releases/latest").openConnection();
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(8000);
                connection.setReadTimeout(8000);
                connection.setRequestProperty("Accept", "application/vnd.github+json");
                connection.setRequestProperty("User-Agent", "Prism-Android-Updater");
                int code = connection.getResponseCode();
                if (code != 200) throw new Exception("HTTP " + code);
                JSONObject o = new JSONObject(read(connection.getInputStream()));
                String tag = o.optString("tag_name").replaceFirst("^[vV]", "");
                if (newer(tag, MainActivity.version())) {
                    r = new Release();
                    r.version = displayVersion(tag);   // "9.5 A1A1" even when the tag is "v9.5-A1A1"
                    r.notes = o.optString("body");
                    r.pageUrl = o.optString("html_url");
                    JSONArray as = o.optJSONArray("assets");
                    if (as != null) for (int i = 0; i < as.length(); i++) {
                        JSONObject x = as.optJSONObject(i);
                        if (x != null && x.optString("name").toLowerCase().endsWith(".apk")) { r.apkUrl = x.optString("browser_download_url"); break; }
                    }
                }
            } catch (Exception e) {
                err = String.valueOf(e.getMessage());
            }
            final Release fr = r;
            final String fe = err;
            Spotify.MAIN.post(() -> cb.done(fr, fe));
        }, "prism-update").start();
    }

    private static String read(InputStream in) throws Exception {
        try (InputStream s = in) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n, total = 0;
            while ((n = s.read(buf)) > 0) {
                total += n;
                if (total > 1024 * 1024) throw new IllegalStateException("Response too large");
                b.write(buf, 0, n);
            }
            return b.toString("UTF-8");
        }
    }

    /** Validates that release download URLs strictly belong to this project's GitHub Releases over HTTPS. */
    static boolean isTrustedReleaseUrl(String url) {
        if (url == null || !url.startsWith("https://")) return false;
        try {
            Uri u = Uri.parse(url);
            String host = u.getHost();
            if (host == null) return false;
            String h = host.toLowerCase(java.util.Locale.ROOT);
            if ("github.com".equals(h)) {
                String p = u.getPath();
                return p != null && p.toLowerCase(java.util.Locale.ROOT).startsWith("/" + REPO.toLowerCase(java.util.Locale.ROOT) + "/");
            }
            return "objects.githubusercontent.com".equals(h) || "release-assets.githubusercontent.com".equals(h);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Verifies downloaded APK package name and signing certificate SHA-256 against the currently installed app. */
    static boolean verifyDownloadedApk(Context app, Uri apkUri, java.io.File fallbackFile) {
        try {
            android.content.pm.PackageManager pm = app.getPackageManager();
            String path = null;
            if (fallbackFile != null && fallbackFile.isFile()) {
                path = fallbackFile.getAbsolutePath();
            } else if (apkUri != null && "file".equals(apkUri.getScheme())) {
                path = apkUri.getPath();
            }
            if (path == null) return false;
            int flags = android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES;
            android.content.pm.PackageInfo arch = pm.getPackageArchiveInfo(path, flags);
            if (arch == null || !app.getPackageName().equals(arch.packageName)) return false;
            android.content.pm.PackageInfo cur = pm.getPackageInfo(app.getPackageName(), flags);
            java.util.Set<String> expected = certDigests(cur);
            java.util.Set<String> actual = certDigests(arch);
            if (expected.isEmpty() || actual.isEmpty()) return false;
            for (String d : actual) {
                if (expected.contains(d)) return true;
            }
            return false;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static java.util.Set<String> certDigests(android.content.pm.PackageInfo pi) {
        java.util.Set<String> out = new java.util.HashSet<>();
        if (pi == null || pi.signingInfo == null) return out;
        android.content.pm.Signature[] sigs = pi.signingInfo.hasMultipleSigners()
                ? pi.signingInfo.getApkContentsSigners()
                : pi.signingInfo.getSigningCertificateHistory();
        if (sigs == null) return out;
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            for (android.content.pm.Signature s : sigs) {
                byte[] d = md.digest(s.toByteArray());
                StringBuilder sb = new StringBuilder();
                for (byte b : d) sb.append(String.format(java.util.Locale.US, "%02x", b & 0xff));
                out.add(sb.toString());
            }
        } catch (Throwable ignored) {}
        return out;
    }

    /*
     * Version names. Up to 9.5.31: "9.5.N". From the release after 9.5.31: "9.5 A1A1", a 4-character code
     * (letter, digit 1-9, letter, digit 1-9) counted from the right:
     *   A1A1 → A1A2 … A1A9 → A1B1 … A1Z9 → A2A1 … A9Z9 → B1A1 …   (what follows Z9Z9 is not decided yet)
     * Every code version is newer than every "9.5.N". Git tags can't hold spaces, so tags may be written
     * "v9.5-A1A1", "9.5_A1A1", "9.5.A1A1" or "9.5A1A1"; all mean "9.5 A1A1".
     */
    private static final Pattern CODE_VER = Pattern.compile("^[vV]?(\\d+)\\.(\\d+)[\\s._\\-]*([A-Za-z])([1-9])([A-Za-z])([1-9])$");
    private static final Pattern NUM_VER = Pattern.compile("^[vV]?(\\d+)\\.(\\d+)(?:\\.(\\d+))?.*$");

    /** {major, minor, kind (0 = 9.5.N, 1 = code), value}; null if unreadable. */
    static long[] parseVersion(String v) {
        if (v == null) return null;
        String s = v.trim();
        Matcher m = CODE_VER.matcher(s);
        if (m.matches()) return new long[]{Long.parseLong(m.group(1)), Long.parseLong(m.group(2)), 1,
                codeOrdinal(m.group(3).charAt(0), m.group(4).charAt(0), m.group(5).charAt(0), m.group(6).charAt(0))};
        m = NUM_VER.matcher(s);
        if (m.matches()) return new long[]{Long.parseLong(m.group(1)), Long.parseLong(m.group(2)), 0,
                m.group(3) == null ? 0 : Long.parseLong(m.group(3))};
        return null;
    }

    /** A1A1 = 0, A1A2 = 1 … A1A9 = 8, A1B1 = 9 … A1Z9 = 233, A2A1 = 234 … A9Z9 = 2105, B1A1 = 2106. */
    static long codeOrdinal(char l1, char d1, char l2, char d2) {
        int a = Character.toUpperCase(l1) - 'A', b = d1 - '1', c = Character.toUpperCase(l2) - 'A', d = d2 - '1';
        return (((long) a * 9 + b) * 26 + c) * 9 + d;
    }

    /** The version after {@code v}: 9.5.31 → 9.5 A1A1, A1A9 → A1B1, A1Z9 → A2A1, A9Z9 → B1A1; null after Z9Z9. */
    static String nextVersion(String v) {
        long[] p = parseVersion(v);
        if (p == null) return null;
        if (p[2] == 0) return p[0] + "." + p[1] + " A1A1";
        long n = p[3] + 1;
        if (n >= 26L * 9 * 26 * 9) return null;   // after Z9Z9: not decided yet
        return p[0] + "." + p[1] + " " + codeOf(n);
    }

    static String codeOf(long n) {
        int d = (int) (n % 9); n /= 9;
        int c = (int) (n % 26); n /= 26;
        int b = (int) (n % 9); n /= 9;
        int a = (int) n;
        return "" + (char) ('A' + a) + (char) ('1' + b) + (char) ('A' + c) + (char) ('1' + d);
    }

    /** "9.5 A1A1", whatever separator the tag used; other names unchanged. */
    static String displayVersion(String v) {
        if (v == null) return "";
        Matcher m = CODE_VER.matcher(v.trim());
        return m.matches() ? m.group(1) + "." + m.group(2) + " " + (m.group(3) + m.group(4) + m.group(5) + m.group(6)).toUpperCase(java.util.Locale.ROOT)
                : v.trim().replaceFirst("^[vV]", "");
    }

    /** a is newer than b: "9.5.31" > "9.5.30", "9.5 A1A1" > "9.5.31", "9.5 A1B1" > "9.5 A1A9". */
    static boolean newer(String a, String b) {
        long[] x = parseVersion(a), y = parseVersion(b);
        if (x == null || y == null) return false;
        for (int i = 0; i < 4; i++) if (x[i] != y[i]) return x[i] > y[i];
        return false;
    }

    /** Converts GitHub release Markdown into clean, styled Android text without raw #, **, `, or [link](url) syntax. */
    static CharSequence formatReleaseNotes(String raw) {
        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder();
        if (raw == null || raw.trim().isEmpty()) return sb;
        String text = raw.replace("\r\n", "\n").replace('\r', '\n').trim();
        if (text.length() > 4000) text = text.substring(0, 4000) + "…";
        String[] lines = text.split("\n");
        boolean lastBlank = true;
        for (String line : lines) {
            String t = line.trim();
            if (t.isEmpty()) {
                if (!lastBlank && sb.length() > 0) { sb.append('\n'); lastBlank = true; }
                continue;
            }
            // Skip horizontal rules (---, ***, ___)
            if (t.matches("^[-*_]{3,}$")) continue;
            if (sb.length() > 0) sb.append('\n');
            lastBlank = false;

            if (appendHeading(sb, t) || appendListItem(sb, line) || appendQuote(sb, t)) continue;

            appendInlineMarkdown(sb, t);
        }
        return sb;
    }

    private static boolean appendHeading(android.text.SpannableStringBuilder sb, String t) {
        // Heading: # / ## / ### / ####
        int hLevel = 0;
        while (hLevel < t.length() && t.charAt(hLevel) == '#') hLevel++;
        if (hLevel > 0 && hLevel < t.length() && t.charAt(hLevel) == ' ') {
            String heading = t.substring(hLevel + 1).trim();
            if (sb.length() > 1 && sb.charAt(sb.length() - 2) != '\n') sb.append('\n');
            int start = sb.length();
            appendInlineMarkdown(sb, heading);
            int end = sb.length();
            if (end > start) {
                sb.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new android.text.style.RelativeSizeSpan(hLevel <= 2 ? 1.12f : 1.05f), start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            return true;
        }
        return false;
    }

    private static boolean appendListItem(android.text.SpannableStringBuilder sb, String line) {
        // Bullet list item: "- ", "* ", "+ " (supports nested indentation)
        int indent = 0;
        while (indent < line.length() && (line.charAt(indent) == ' ' || line.charAt(indent) == '\t')) indent++;
        String afterIndent = line.substring(indent);
        if (afterIndent.length() >= 2
                && (afterIndent.charAt(0) == '-' || afterIndent.charAt(0) == '*' || afterIndent.charAt(0) == '+')
                && afterIndent.charAt(1) == ' ') {
            boolean nested = indent >= 2;
            int start = sb.length();
            sb.append(nested ? "◦  " : "•  ");
            appendInlineMarkdown(sb, afterIndent.substring(2).trim());
            int end = sb.length();
            int lead = Ui.dp(nested ? 18 : 6);
            int rest = Ui.dp(nested ? 28 : 16);
            sb.setSpan(new android.text.style.LeadingMarginSpan.Standard(lead, rest), start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            return true;
        }

        // Numbered list item: "1. ..."
        java.util.regex.Matcher numM = java.util.regex.Pattern.compile("^(\\d+)[.)]\\s+(.*)$").matcher(afterIndent);
        if (numM.matches()) {
            int start = sb.length();
            sb.append(numM.group(1)).append(". ");
            appendInlineMarkdown(sb, numM.group(2).trim());
            int end = sb.length();
            sb.setSpan(new android.text.style.LeadingMarginSpan.Standard(Ui.dp(4), Ui.dp(18)), start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            return true;
        }
        return false;
    }

    private static boolean appendQuote(android.text.SpannableStringBuilder sb, String t) {
        // Blockquote: "> ..."
        if (t.startsWith("> ")) {
            int start = sb.length();
            appendInlineMarkdown(sb, t.substring(2).trim());
            int end = sb.length();
            sb.setSpan(new android.text.style.LeadingMarginSpan.Standard(Ui.dp(12)), start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.ITALIC), start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            return true;
        }
        return false;
    }

    /** Parses inline Markdown (**bold**, __bold__, *italic*, `code`, ~~strike~~, [label](url)) into spans. */
    private static void appendInlineMarkdown(android.text.SpannableStringBuilder sb, String s) {
        int i = 0, n = s.length();
        while (i < n) {
            char ch = s.charAt(i);
            // Escaped punctuation \* \_ \` etc.
            if (ch == '\\' && i + 1 < n) {
                sb.append(s.charAt(i + 1));
                i += 2;
                continue;
            }
            // each of these returns the index after what it consumed, or -1 when the text is not of its kind
            int next = appendLink(sb, s, i);
            if (next < 0) next = appendCode(sb, s, i);
            if (next < 0) next = appendBold(sb, s, i);
            if (next < 0) next = appendStrike(sb, s, i);
            if (next < 0) next = appendItalic(sb, s, i);
            if (next >= 0) { i = next; continue; }
            sb.append(ch);
            i++;
        }
    }

    private static int appendLink(android.text.SpannableStringBuilder sb, String s, int i) {
        char ch = s.charAt(i);
        int n = s.length();
        // Link [label](url) -> label
        if (ch == '[') {
            int closeBr = s.indexOf(']', i + 1);
            if (closeBr > i + 1 && closeBr + 1 < n && s.charAt(closeBr + 1) == '(') {
                int closePar = s.indexOf(')', closeBr + 2);
                if (closePar > closeBr + 2) {
                    int st = sb.length();
                    appendInlineMarkdown(sb, s.substring(i + 1, closeBr));
                    int en = sb.length();
                    if (en > st) sb.setSpan(new android.text.style.UnderlineSpan(), st, en, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    return closePar + 1;
                }
            }
        }
        return -1;
    }

    private static int appendCode(android.text.SpannableStringBuilder sb, String s, int i) {
        char ch = s.charAt(i);
        // Inline code `...`
        if (ch == '`') {
            int end = s.indexOf('`', i + 1);
            if (end > i + 1) {
                int st = sb.length();
                sb.append(s, i + 1, end);
                int en = sb.length();
                sb.setSpan(new android.text.style.TypefaceSpan("monospace"), st, en, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new android.text.style.RelativeSizeSpan(0.92f), st, en, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                return end + 1;
            }
        }
        return -1;
    }

    private static int appendBold(android.text.SpannableStringBuilder sb, String s, int i) {
        char ch = s.charAt(i);
        int n = s.length();
        // Bold **...** or __...__
        if ((ch == '*' || ch == '_') && i + 1 < n && s.charAt(i + 1) == ch) {
            String delim = ch == '*' ? "**" : "__";
            int end = s.indexOf(delim, i + 2);
            if (end > i + 2) {
                int st = sb.length();
                appendInlineMarkdown(sb, s.substring(i + 2, end));
                int en = sb.length();
                if (en > st) sb.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), st, en, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                return end + 2;
            }
        }
        return -1;
    }

    private static int appendStrike(android.text.SpannableStringBuilder sb, String s, int i) {
        char ch = s.charAt(i);
        int n = s.length();
        // Strikethrough ~~...~~
        if (ch == '~' && i + 1 < n && s.charAt(i + 1) == '~') {
            int end = s.indexOf("~~", i + 2);
            if (end > i + 2) {
                int st = sb.length();
                appendInlineMarkdown(sb, s.substring(i + 2, end));
                int en = sb.length();
                if (en > st) sb.setSpan(new android.text.style.StrikethroughSpan(), st, en, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                return end + 2;
            }
        }
        return -1;
    }

    private static int appendItalic(android.text.SpannableStringBuilder sb, String s, int i) {
        char ch = s.charAt(i);
        int n = s.length();
        // Italic *...* (only when not surrounded by spaces)
        if (ch == '*' && i + 1 < n && s.charAt(i + 1) != ' ') {
            int end = s.indexOf('*', i + 1);
            if (end > i + 1 && s.charAt(end - 1) != ' ') {
                int st = sb.length();
                appendInlineMarkdown(sb, s.substring(i + 1, end));
                int en = sb.length();
                if (en > st) sb.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.ITALIC), st, en, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                return end + 1;
            }
        }
        return -1;
    }

    /** "New version" dialog: update now (download + install) or later, with formatted release notes. */
    static void offer(Activity activity, Release r) {
        CharSequence notes = formatReleaseNotes(r.notes);
        android.widget.ScrollView scroll = new android.widget.ScrollView(activity);
        android.widget.TextView tv = new android.widget.TextView(activity);
        tv.setText(notes);
        tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f);
        tv.setLineSpacing(0f, 1.32f);
        tv.setTextColor(Ui.dark ? 0xFFEAEAF0 : 0xFF1C1C1E);
        tv.setPadding(Ui.dp(24), Ui.dp(12), Ui.dp(24), Ui.dp(8));
        scroll.addView(tv);
        new AlertDialog.Builder(activity, Ui.dark ? android.R.style.Theme_DeviceDefault_Dialog_Alert : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle(activity.getString(R.string.upd_available, r.version))
                .setView(scroll)
                .setPositiveButton(R.string.upd_now, (d, w) -> install(activity, r))
                .setNegativeButton(R.string.upd_later, null)
                .show();
    }


    /** Downloads the release APK, verifies package + signing certificate, then opens the system installer. */
    static void install(Activity activity, Release r) {
        if (!isTrustedReleaseUrl(r.apkUrl)) {
            String safePage = isTrustedReleaseUrl(r.pageUrl) ? r.pageUrl : ("https://github.com/" + REPO + "/releases");
            try { activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(safePage))); } catch (Exception ignored) {}
            return;
        }
        if (!activity.getPackageManager().canRequestPackageInstalls()) {
            // Android asks once per app: "allow installs from this source"
            Toast.makeText(activity, R.string.upd_allow, Toast.LENGTH_LONG).show();
            try {
                activity.startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + activity.getPackageName())));
            } catch (Exception ignored) {}
            return;
        }
        final Context app = activity.getApplicationContext();
        Toast.makeText(activity, R.string.upd_downloading, Toast.LENGTH_SHORT).show();
        downloadAndInstall(app, r);
    }

    private static void downloadAndInstall(Context app, Updater.Release r) {
        new Thread(() -> {
            java.io.File dir = new java.io.File(app.getCacheDir(), "updates");
            java.io.File dest = new java.io.File(dir, "Prism-update.apk");
            boolean ok = false;
            try {
                dir.mkdirs();
                java.io.File[] old = dir.listFiles();
                if (old != null) for (java.io.File o : old) o.delete();
                // verified inside app-private storage: the file the installer reads is the file that was checked
                ok = downloadTrusted(r.apkUrl, dest) && verifyDownloadedApk(app, null, dest);
            } catch (Throwable ignored) {}
            final boolean good = ok;
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                if (!good) {
                    try { dest.delete(); } catch (Exception ignored) {}
                    Toast.makeText(app, "업데이트 APK 다운로드 또는 서명 검증에 실패해 설치를 중단했습니다.", Toast.LENGTH_LONG).show();
                    return;
                }
                Intent in = new Intent(Intent.ACTION_VIEW)
                        .setDataAndType(UpdateProvider.uriFor(dest.getName()), "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                try { app.startActivity(in); } catch (Exception e) { Toast.makeText(app, R.string.upd_failed, Toast.LENGTH_LONG).show(); }
            });
        }, "prism-update-dl").start();
    }

    private static final long MAX_APK_BYTES = 200L * 1024 * 1024;

    /** HTTPS download that re-validates every redirect hop against the trusted GitHub hosts (max 5 hops). */
    static boolean downloadTrusted(String url, java.io.File dest) throws Exception {
        String cur = url;
        for (int hop = 0; hop <= 5; hop++) {
            if (!isTrustedReleaseUrl(cur)) return false;
            HttpURLConnection connection = (HttpURLConnection) new URL(cur).openConnection();
            try {
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(15000);
                connection.setReadTimeout(30000);
                int code = connection.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = connection.getHeaderField("Location");
                    if (loc == null || loc.isEmpty()) return false;
                    cur = new URL(new URL(cur), loc).toString();
                    continue;
                }
                if (code != 200) return false;
                long len = connection.getContentLengthLong();
                if (len > MAX_APK_BYTES) return false;
                long total = 0;
                try (InputStream in = connection.getInputStream(); java.io.FileOutputStream out = new java.io.FileOutputStream(dest)) {
                    byte[] buf = new byte[32768];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        total += n;
                        if (total > MAX_APK_BYTES) { out.close(); dest.delete(); return false; }
                        out.write(buf, 0, n);
                    }
                }
                return total > 0;
            } finally {
                connection.disconnect();
            }
        }
        return false;
    }
}
