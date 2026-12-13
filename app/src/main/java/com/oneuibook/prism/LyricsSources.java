package com.oneuibook.prism;

import org.json.JSONArray;
import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * B1A1: extra lyrics providers (the set BitChord uses), written for Prism's own Lyrics.Result model.
 *
 *  - lrc.red        Apple Music TTML filed by ISRC (word / syllable timing)
 *  - BiniLyrics     the same Apple catalogue matched on the recording, reports the ISRC
 *  - BetterLyrics   Apple Music TTML through the BetterLyrics backend
 *  - BL Portato     QQ Music karaoke timing through BetterLyrics
 *  - LyricsPlus     YouLy+ backend on volunteer mirrors (first mirror that answers wins)
 *  - Unison         community-submitted lyrics (TTML / LRC / plain)
 *  - YouTube Music  the playing video's own Lyrics tab (WEB_REMIX, plain text)
 *  - Genius         plain text fallback from the song page
 *
 * Every request goes through {@link Lyrics#getText} (HTTPS only, 4 MB cap, short timeouts) and identifies itself as
 * Prism — never as a browser.
 */
final class LyricsSources {
    private LyricsSources() {}

    // ------------------------------------------------------------------ matching (title / version / artist / length)
    private static final Pattern BRACKETED = Pattern.compile("[(\\[][^)\\]]*[)\\]]");
    private static final Pattern MARKS = Pattern.compile("\\p{Mn}+");
    private static final Pattern ARTIST_SEP = Pattern.compile(
            "\\s*(?:,|&|;|/|\\s+and\\s+|\\s+x\\s+|\\s+with\\s+|\\s+feat\\.?\\s+|\\s+ft\\.?\\s+)\\s*", Pattern.CASE_INSENSITIVE);
    private static final Set<String> VERSION_WORDS = new HashSet<>(java.util.Arrays.asList(
            "live", "remix", "remixed", "mix", "acoustic", "unplugged", "instrumental", "karaoke", "cappella", "acapella",
            "demo", "edit", "version", "cover", "sped", "slowed", "reverb", "nightcore", "lofi", "orchestral", "extended"));
    private static final Pattern ISRC = Pattern.compile("[A-Z]{2}[A-Z0-9]{3}\\d{7}");

    static String normalized(String v) {
        if (v == null) return "";
        String s = MARKS.matcher(Normalizer.normalize(v, Normalizer.Form.NFD)).replaceAll("").toLowerCase(Locale.ROOT);
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            b.append(Character.isLetterOrDigit(ch) ? ch : ' ');
        }
        return b.toString().replaceAll("\\s+", " ").trim();
    }

    static String coreOf(String title) {
        String t = title == null ? "" : title;
        String s = BRACKETED.matcher(t).replaceAll(" ");
        int dash = s.indexOf(" - ");
        if (dash >= 0) s = s.substring(0, dash);
        String n = normalized(s);
        return n.isEmpty() ? normalized(t) : n;
    }

    static Set<String> versionOf(String title) {
        Set<String> out = new HashSet<>();
        if (title == null) return out;
        StringBuilder extras = new StringBuilder();
        Matcher m = BRACKETED.matcher(title);
        while (m.find()) extras.append(' ').append(m.group());
        int dash = title.indexOf(" - ");
        if (dash >= 0) extras.append(' ').append(title.substring(dash + 3));
        for (String w : normalized(extras.toString()).split(" ")) if (VERSION_WORDS.contains(w)) out.add(w);
        return out;
    }

    static Set<String> artistsOf(String artist) {
        Set<String> out = new HashSet<>();
        if (artist == null) return out;
        for (String a : ARTIST_SEP.split(artist)) {
            String n = normalized(a);
            if (!n.isEmpty()) out.add(n);
        }
        return out;
    }

    /** True when a catalogue hit is this recording (title core + version words + a shared artist + length within 3 s). */
    static boolean sameRecording(String wantTitle, String wantArtist, long durMs, String hitTitle, String hitArtist, double hitSec) {
        if (hitTitle == null || hitTitle.isEmpty()) return false;
        if (!coreOf(wantTitle).equals(coreOf(hitTitle))) return false;
        if (!versionOf(wantTitle).equals(versionOf(hitTitle))) return false;
        Set<String> wa = artistsOf(wantArtist);
        if (!wa.isEmpty()) {
            boolean shared = false;
            for (String a : artistsOf(hitArtist)) if (wa.contains(a)) { shared = true; break; }
            if (!shared) return false;
        }
        return durMs <= 0 || hitSec <= 0 || Math.abs(hitSec - durMs / 1000.0) <= 3.0;
    }

    private static String q(String s) { return Spotify.enc(s == null ? "" : s); }

    // ------------------------------------------------------------------ lrc.red
    /** ISRC → recording found by BiniLyrics in this session (videoId / track id → ISRC). */
    private static final Map<String, String> ISRCS = new HashMap<>();

    static String isrcFor(String trackId) { synchronized (ISRCS) { return ISRCS.get(trackId); } }
    private static void rememberIsrc(String trackId, String isrc) {
        if (trackId == null || isrc == null || isrc.isEmpty()) return;
        synchronized (ISRCS) { if (ISRCS.size() > 200) ISRCS.clear(); ISRCS.put(trackId, isrc); }
    }

    static Lyrics.Result lrcRed(String trackId, String title, String artist, long durMs) {
        try {
            String isrc = isrcFor(trackId);
            if (isrc != null && ISRC.matcher(isrc).matches()) {
                Lyrics.Result r = ttmlFrom("https://lrc.red/s/" + isrc + ".ttml");
                if (r != null) { r.source = "lrc.red"; return r; }
            }
            String body = Lyrics.getText("https://lrc.red/search.json?q=" + q((title + " " + artist).trim()), 5500);
            if (body == null) return null;
            JSONArray hits = new JSONObject(body).optJSONArray("hits");
            if (hits == null) return null;
            JSONObject best = null;
            double bestD = Double.MAX_VALUE;
            for (int i = 0; i < hits.length(); i++) {
                JSONObject h = hits.optJSONObject(i);
                if (h == null) continue;
                String hi = h.optString("isrc", "").trim().toUpperCase(Locale.ROOT);
                if (!ISRC.matcher(hi).matches()) continue;
                double sec = h.optDouble("duration", 0);
                if (!sameRecording(title, artist, durMs, h.optString("title"), h.optString("artist"), sec)) continue;
                double d = durMs > 0 && sec > 0 ? Math.abs(sec - durMs / 1000.0) : 0;
                if (d < bestD) { bestD = d; best = h; }
            }
            if (best == null) return null;
            String hi = best.optString("isrc").trim().toUpperCase(Locale.ROOT);
            rememberIsrc(trackId, hi);
            Lyrics.Result r = ttmlFrom("https://lrc.red/s/" + hi + ".ttml");
            if (r != null) r.source = "lrc.red";
            return r;
        } catch (Exception ignored) { return null; }
    }

    // ------------------------------------------------------------------ BiniLyrics
    static Lyrics.Result bini(String trackId, String title, String artist, String album, long durMs) {
        try {
            StringBuilder u = new StringBuilder("https://lyrics-api.binimum.org/?");
            String known = isrcFor(trackId);
            if (known != null) u.append("isrc=").append(q(known));
            else {
                u.append("track=").append(q(title)).append("&artist=").append(q(artist));
                if (album != null && !album.isEmpty()) u.append("&album=").append(q(album));
                if (durMs > 0) u.append("&duration=").append(durMs / 1000L);
            }
            String body = Lyrics.getText(u.toString(), 5500);
            if (body == null) return null;
            JSONArray res = new JSONObject(body).optJSONArray("results");
            if (res == null) return null;
            JSONObject hit = null;
            for (int i = 0; i < res.length(); i++) {
                JSONObject h = res.optJSONObject(i);
                if (h == null) continue;
                if (known != null || sameRecording(title, artist, durMs, h.optString("track_name"), h.optString("artist_name"), h.optDouble("duration", 0))) {
                    hit = h;
                    break;
                }
            }
            if (hit == null) return null;
            rememberIsrc(trackId, hit.optString("isrc", "").trim().toUpperCase(Locale.ROOT));
            String url = hit.optString("lyricsUrl", "");
            if (!url.startsWith("https://")) return null;
            Lyrics.Result r = ttmlFrom(url);
            if (r != null) r.source = "BiniLyrics";
            return r;
        } catch (Exception ignored) { return null; }
    }

    // ------------------------------------------------------------------ BetterLyrics (+ Portato)
    static Lyrics.Result betterLyrics(String title, String artist, String album, long durMs, boolean portato) {
        try {
            String base = portato ? "https://lyrics-api.boidu.dev/qq/getLyrics" : "https://lyrics-api.boidu.dev/getLyrics";
            StringBuilder u = new StringBuilder(base).append("?s=").append(q(title)).append("&a=").append(q(artist));
            if (durMs > 0) u.append("&d=").append(durMs / 1000L);
            if (album != null && !album.isEmpty()) u.append("&al=").append(q(album));
            String body = Lyrics.getText(u.toString(), 6000);
            Lyrics.Result r = parseAny(body);
            if (r != null) r.source = portato ? "BetterLyrics Portato" : "BetterLyrics";
            return r;
        } catch (Exception ignored) { return null; }
    }

    // ------------------------------------------------------------------ LyricsPlus (mirrors raced in parallel)
    private static final String[] LP_MIRRORS = {
            "https://lyricsplus.prjktla.my.id", "https://lyricsplus.atomix.one", "https://lyricsplus.binimum.org",
            "https://lyricsplus.prjktla.workers.dev", "https://lyricsplus-seven.vercel.app", "https://lyrics-plus-backend.vercel.app"};
    private static volatile String lpLastGood;
    private static final java.util.concurrent.ExecutorService LP_POOL = java.util.concurrent.Executors.newCachedThreadPool();

    static Lyrics.Result lyricsPlus(String trackId, String title, String artist, String album, long durMs) {
        List<String> hosts = new ArrayList<>();
        if (lpLastGood != null) hosts.add(lpLastGood);
        for (String h : LP_MIRRORS) if (!h.equals(lpLastGood)) hosts.add(h);
        StringBuilder qs = new StringBuilder("/v2/lyrics/get?title=").append(q(title)).append("&artist=").append(q(artist));
        if (durMs > 0) qs.append("&duration=").append(durMs / 1000L);
        if (album != null && !album.isEmpty()) qs.append("&album=").append(q(album));
        String isrc = isrcFor(trackId);
        if (isrc != null) qs.append("&isrc=").append(q(isrc));
        java.util.concurrent.ExecutorCompletionService<Object[]> ecs = new java.util.concurrent.ExecutorCompletionService<>(LP_POOL);
        List<java.util.concurrent.Future<Object[]>> fs = new ArrayList<>();
        askMirrors(hosts, fs, ecs, qs);
        long deadline = System.currentTimeMillis() + 7000;
        try {
            for (int i = 0; i < fs.size(); i++) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) break;
                java.util.concurrent.Future<Object[]> f = ecs.poll(left, java.util.concurrent.TimeUnit.MILLISECONDS);
                if (f == null) break;
                try {
                    Object[] o = f.get();
                    if (o != null && o[1] != null) {
                        lpLastGood = (String) o[0];
                        Lyrics.Result r = (Lyrics.Result) o[1];
                        r.source = "LyricsPlus";
                        return r;
                    }
                } catch (Exception ignored) {}
            }
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        } finally {
            for (java.util.concurrent.Future<Object[]> f : fs) f.cancel(true);
        }
        return null;
    }

    private static void askMirrors(List<String> hosts, List<java.util.concurrent.Future<Object[]>> fs,
            java.util.concurrent.ExecutorCompletionService<Object[]> ecs, StringBuilder qs) {
        for (String h : hosts) {
            final String host = h;
            fs.add(ecs.submit(() -> {
                String body = Lyrics.getText(host + qs, 6000);
                return new Object[]{host, body == null ? null : parseLyricsPlus(new JSONObject(body))};
            }));
        }
    }

    static Lyrics.Result parseLyricsPlus(JSONObject json) {
        JSONArray ls = json == null ? null : json.optJSONArray("lyrics");
        if (ls == null || ls.length() == 0) return null;
        Lyrics.Result result = new Lyrics.Result();
        for (int i = 0; i < ls.length(); i++) {
            JSONObject l = ls.optJSONObject(i);
            if (l == null || !l.has("time")) continue;
            long t = l.optLong("time");
            long dur = l.optLong("duration", 0);
            JSONArray syl = l.optJSONArray("syllabus");
            List<Lyrics.Word> words = new ArrayList<>();
            StringBuilder text = new StringBuilder();
            if (syl != null) {
                for (int k = 0; k < syl.length(); k++) {
                    JSONObject s = syl.optJSONObject(k);
                    if (s == null || !s.has("time")) continue;
                    String st = s.optString("text", "");
                    if (st.isEmpty()) continue;
                    if (s.optBoolean("isBackground", false)) continue;
                    words.add(new Lyrics.Word(s.optLong("time"), Math.max(1L, s.optLong("duration", 1)), st));
                    text.append(st);
                }
            }
            String line = text.length() > 0 ? text.toString().trim() : l.optString("text", "").trim();
            if (line.isEmpty()) continue;
            long start = words.isEmpty() ? t : Math.min(t, words.get(0).start);
            result.lines.add(new Lyrics.Line(start, dur > 0 ? t + dur : 0, line, words.isEmpty() ? null : words));
        }
        result.lines.sort((a, b) -> Long.compare(a.time, b.time));
        result.synced = !result.lines.isEmpty();
        return result.synced ? result : null;
    }

    // ------------------------------------------------------------------ Unison
    static Lyrics.Result unison(String title, String artist, String album, long durMs) {
        try {
            StringBuilder u = new StringBuilder("https://unison.boidu.dev/lyrics?song=").append(q(title)).append("&artist=").append(q(artist));
            if (album != null && !album.isEmpty()) u.append("&album=").append(q(album));
            if (durMs > 0) u.append("&duration=").append(durMs / 1000L);
            String body = Lyrics.getText(u.toString(), 5500);
            if (body == null) return null;
            JSONObject json = new JSONObject(body);
            if (!json.optBoolean("success", false)) return null;
            JSONObject d = json.optJSONObject("data");
            if (d == null) return null;
            String text = d.optString("lyrics", "");
            if (text.trim().isEmpty()) return null;
            Lyrics.Result r;
            if ("ttml".equalsIgnoreCase(d.optString("format"))) r = parseTtml(text);
            else if ("plain".equalsIgnoreCase(d.optString("syncType"))) r = Lyrics.parse("", text);
            else r = Lyrics.parse(text, "");
            if (r != null) r.source = "Unison";
            return r;
        } catch (Exception ignored) { return null; }
    }

    // ------------------------------------------------------------------ YouTube Music lyrics tab
    static Lyrics.Result youtubeMusic(Player.Track track) {
        if (track == null || !YouTubeMusic.isYtm(track)) return null;
        String vid = YouTubeMusic.videoIdOf(track.uri != null ? track.uri : track.id);
        if (vid == null || !vid.matches("[A-Za-z0-9_-]{11}")) return null;
        try {
            String text = YouTubeMusic.lyricsText(vid);
            if (text == null || text.trim().isEmpty()) return null;
            Lyrics.Result r = Lyrics.parse("", text);
            if (r != null) r.source = "YouTube Music";
            return r;
        } catch (Exception ignored) { return null; }
    }

    // ------------------------------------------------------------------ Genius (plain text)
    static Lyrics.Result genius(String title, String artist) {
        try {
            String clean = Lyrics.cleanTitle(title);
            String body = Lyrics.getText("https://genius.com/api/search/multi?q=" + q((artist + " " + clean).trim()), 6000);
            if (body == null) return null;
            JSONArray sections = new JSONObject(body).optJSONObject("response").optJSONArray("sections");
            if (sections == null) return null;
            String url = null;
            int bestScore = 0;
            String nt = clean.toLowerCase(Locale.ROOT), na = artist.toLowerCase(Locale.ROOT);
            for (int i = 0; i < sections.length(); i++) {
                JSONObject s = sections.optJSONObject(i);
                if (s == null || !"song".equals(s.optString("type"))) continue;
                JSONArray hits = s.optJSONArray("hits");
                if (hits == null) continue;
                for (int k = 0; k < hits.length(); k++) {
                    JSONObject res = hits.optJSONObject(k) == null ? null : hits.optJSONObject(k).optJSONObject("result");
                    if (res == null) continue;
                    String ht = res.optString("title").toLowerCase(Locale.ROOT), ha = res.optString("artist_names").toLowerCase(Locale.ROOT);
                    boolean tm = !nt.isEmpty() && (ht.equals(nt) || ht.contains(nt) || nt.contains(ht));
                    boolean am = !na.isEmpty() && (ha.equals(na) || ha.contains(na) || na.contains(ha));
                    if (!tm || !am) continue;
                    int score = (ht.equals(nt) ? 50 : 25) + (ha.equals(na) ? 40 : 20);
                    String path = res.optString("path");
                    if (path.contains("translation")) score -= 40;
                    if (score > bestScore) { bestScore = score; url = res.optString("url"); }
                }
            }
            if (url == null || !url.startsWith("https://genius.com/")) return null;
            String html = Lyrics.getText(url, 7000);
            List<String> lines = geniusLines(html);
            if (lines.isEmpty()) return null;
            StringBuilder sb = new StringBuilder();
            for (String l : lines) sb.append(l).append('\n');
            Lyrics.Result r = Lyrics.parse("", sb.toString());
            if (r != null) r.source = "Genius";
            return r;
        } catch (Exception ignored) { return null; }
    }

    /** Text of every {@code data-lyrics-container} div (nested divs counted), header / annotation blocks removed. */
    static List<String> geniusLines(String html) {
        List<String> out = new ArrayList<>();
        if (html == null) return out;
        int from = 0;
        while (true) {
            int at = html.indexOf("data-lyrics-container=\"true\"", from);
            if (at < 0) break;
            int open = html.lastIndexOf("<div", at);
            int end = matchingDivEnd(html, open);
            if (open < 0 || end < 0) break;
            String block = html.substring(html.indexOf('>', at) + 1, end);
            block = removeExcluded(block);
            block = block.replaceAll("(?i)<br\\s*/?>", "\n").replaceAll("<[^>]+>", "");
            for (String s : decode(block).split("\n")) {
                String t = s.trim();
                if (!t.isEmpty()) out.add(t);
            }
            from = end;
        }
        return out;
    }

    private static String removeExcluded(String block) {
        while (true) {
            int at = block.indexOf("data-exclude-from-selection=\"true\"");
            if (at < 0) return block;
            int open = block.lastIndexOf("<div", at);
            if (open < 0) return block;
            int end = matchingDivEnd(block, open);
            if (end < 0) return block.substring(0, open);
            block = block.substring(0, open) + block.substring(Math.min(block.length(), end + 6));
        }
    }

    /** Index of the {@code </div>} closing the div that opens at {@code open}, or -1. */
    private static int matchingDivEnd(String s, int open) {
        if (open < 0) return -1;
        int depth = 0, i = open;
        while (i < s.length()) {
            int o = s.indexOf("<div", i), c = s.indexOf("</div>", i);
            if (c < 0) return -1;
            if (o >= 0 && o < c) { depth++; i = o + 4; }
            else { depth--; if (depth == 0) return c; i = c + 6; }
        }
        return -1;
    }

    static String decode(String s) {
        return s.replace("&amp;", "&").replace("&quot;", "\"").replace("&#x27;", "'").replace("&#39;", "'")
                .replace("&apos;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ");
    }

    // ------------------------------------------------------------------ wire formats
    private static final String[] CONTENT_KEYS = {"ttml", "ttmlContent", "lyrics", "lrc", "content", "text", "plainLyrics",
            "syncedLyrics", "lyric", "data", "result", "response"};
    private static final Pattern QRC_LINE = Pattern.compile("^\\[(\\d{1,8}),(\\d{1,8})](.*)$");
    private static final Pattern QRC_SUFFIX = Pattern.compile("([^()]*)\\((\\d{1,8}),(\\d{1,8})(?:,\\d{1,8})?\\)");

    /** TTML / QRC / YRC / LRC / plain, possibly wrapped in one or two JSON envelopes. */
    static Lyrics.Result parseAny(String raw) {
        String v = unwrap(raw);
        if (v == null || v.trim().isEmpty()) return null;
        if (v.contains("&lt;tt")) v = decode(v);
        if (v.contains("<tt") || v.contains("http://www.w3.org/ns/ttml")) return parseTtml(v);
        Lyrics.Result k = parseKaraoke(v);
        if (k != null) return k;
        if (v.trim().startsWith("<")) return null;
        return Lyrics.parse(v, v.contains("[") ? "" : v);
    }

    private static String unwrap(String raw) {
        if (raw == null) return null;
        String v = raw.replace("\uFEFF", "").trim();
        for (int depth = 0; depth < 3 && (v.startsWith("{") || v.startsWith("[") || v.startsWith("\"")); depth++) {
            try {
                Object o = new org.json.JSONTokener(v).nextValue();
                if (o instanceof String) { v = ((String) o).trim(); continue; }
                if (o instanceof JSONObject) {
                    JSONObject jo = (JSONObject) o;
                    if (jo.optBoolean("isError", false) || (jo.has("ok") && !jo.optBoolean("ok", true))) return null;
                    String found = null;
                    for (String k : CONTENT_KEYS) {
                        Object x = jo.opt(k);
                        if (x instanceof String && !((String) x).trim().isEmpty()) { found = (String) x; break; }
                        if (x instanceof JSONObject || x instanceof JSONArray) { found = x.toString(); break; }
                    }
                    if (found == null) return null;
                    v = found.trim();
                    continue;
                }
                if (o instanceof JSONArray) {
                    JSONArray a = (JSONArray) o;
                    StringBuilder b = new StringBuilder();
                    for (int i = 0; i < a.length(); i++) if (a.opt(i) instanceof String) b.append(a.optString(i)).append('\n');
                    v = b.toString().trim();
                    continue;
                }
            } catch (Exception e) { break; }
            break;
        }
        return v;
    }

    /** QRC (text(start,dur)) and YRC ((start,dur,0)text) karaoke lines. */
    static Lyrics.Result parseKaraoke(String v) {
        Lyrics.Result yrc = null;
        boolean any = false;
        for (String line : v.split("\n")) {
            Matcher m = QRC_LINE.matcher(line.trim());
            if (m.matches() && m.group(3).contains("(")) { any = true; break; }
        }
        if (!any) return null;
        if (v.contains(",0)") || v.matches("(?s).*\\]\\(\\d+,\\d+,\\d+\\).*")) yrc = Lyrics.parseYrc(v);
        if (yrc != null && !yrc.lines.isEmpty() && yrc.lines.get(0).words != null) return yrc;
        Lyrics.Result result = new Lyrics.Result();
        for (String line : v.split("\n")) {
            Matcher m = QRC_LINE.matcher(line.trim());
            if (!m.matches()) continue;
            long ls = Long.parseLong(m.group(1)), ld = Long.parseLong(m.group(2));
            Matcher w = QRC_SUFFIX.matcher(m.group(3));
            List<Lyrics.Word> words = new ArrayList<>();
            StringBuilder text = new StringBuilder();
            while (w.find()) {
                String t = w.group(1);
                if (t.isEmpty()) continue;
                words.add(new Lyrics.Word(Long.parseLong(w.group(2)), Long.parseLong(w.group(3)), t));
                text.append(t);
            }
            String s = text.toString().trim();
            if (s.isEmpty()) continue;
            result.lines.add(new Lyrics.Line(words.isEmpty() ? ls : Math.min(ls, words.get(0).start), ls + ld, s, words.isEmpty() ? null : words));
        }
        result.lines.sort((a, b) -> Long.compare(a.time, b.time));
        result.synced = !result.lines.isEmpty();
        return result.synced ? result : yrc;
    }

    private static Lyrics.Result ttmlFrom(String url) throws Exception {
        String body = Lyrics.getText(url, 6000);
        return body == null ? null : parseTtml(body);
    }

    /**
     * Apple-style TTML: {@code <p begin end>} lines with timed {@code <span>} syllables (spacing between spans is the
     * word boundary), line-only {@code <p>} text, background-vocal spans ({@code ttm:role="x-bg"}) left out, and the
     * {@code <translations>} / {@code <transliterations>} blocks in the head mapped onto lines by {@code itunes:key}.
     */
    static Lyrics.Result parseTtml(String xml) {
        if (xml == null || xml.isEmpty()) return null;
        try {
            return new TtmlReader(xml).read();
        } catch (Exception e) {
            return null;
        }
    }

    /** Walks one TTML document: body lines with their words, plus the translations / transliterations in its head. */
    private static final class TtmlReader {
        private final XmlPullParser p;
        private final Lyrics.Result r = new Lyrics.Result();
        private final List<String> keys = new ArrayList<>();
        private final Map<String, String> trans = new HashMap<>(), roman = new HashMap<>();
        private final String appLang = Locale.getDefault().getLanguage();
        // the line being read
        private boolean inP;
        private long pBegin, pEnd;
        private String pKey;
        private final StringBuilder lineText = new StringBuilder();
        private List<Lyrics.Word> words = new ArrayList<>();
        private int spanDepth, bgDepth;
        private long spanBegin = -1, spanEnd = -1;
        private final StringBuilder spanText = new StringBuilder();
        // head: translations / transliterations
        private int metaMode; // 1 translation (matching language), 2 transliteration, 3 translation (other language)
        private String metaFor;
        private final StringBuilder metaText = new StringBuilder();

        TtmlReader(String xml) throws Exception {
            p = android.util.Xml.newPullParser();
            p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
            p.setInput(new java.io.StringReader(xml));
        }

        Lyrics.Result read() throws Exception {
            int ev;
            while ((ev = p.next()) != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG) startTag(local(p.getName()));
                else if (ev == XmlPullParser.TEXT) text(p.getText());
                else if (ev == XmlPullParser.END_TAG) endTag(local(p.getName()));
            }
            if (r.lines.isEmpty()) return null;
            applyTtmlTranslations(r, keys, trans, roman);
            boolean anyTime = false;
            for (Lyrics.Line l : r.lines) if (l.time > 0 || l.words != null) { anyTime = true; break; }
            r.synced = anyTime;
            if (!anyTime) for (int i = 0; i < r.lines.size(); i++) {
                Lyrics.Line l = r.lines.get(i);
                r.lines.set(i, new Lyrics.Line(-1, l.text));
            }
            r.lines.sort((a, b) -> Long.compare(a.time, b.time));
            return r;
        }

        private void startTag(String name) {
            if ("translation".equals(name)) {
                String lang = attr(p, "lang");
                metaMode = lang != null && lang.toLowerCase(Locale.ROOT).startsWith(appLang) ? 1 : 3;
            } else if ("transliteration".equals(name)) {
                metaMode = 2;
            } else if ("text".equals(name) && metaMode != 0) {
                metaFor = attr(p, "for");
                metaText.setLength(0);
            } else if ("p".equals(name)) {
                beginLine();
            } else if ("span".equals(name) && inP) {
                spanDepth++;
                String role = attr(p, "role");
                if (bgDepth > 0 || (role != null && role.contains("bg"))) { bgDepth++; return; }
                String b = attr(p, "begin");
                if (b != null) {
                    spanBegin = time(b);
                    spanEnd = time(attr(p, "end"));
                    spanText.setLength(0);
                }
            }
        }

        private void beginLine() {
            inP = true;
            pBegin = time(attr(p, "begin"));
            pEnd = time(attr(p, "end"));
            pKey = attr(p, "key");
            lineText.setLength(0);
            words = new ArrayList<>();
            spanDepth = 0; bgDepth = 0;
        }

        private void text(String t) {
            if (metaFor != null) { metaText.append(t); return; }
            if (!inP || bgDepth > 0) return;
            if (spanDepth > 0 && spanBegin >= 0) spanText.append(t);
            else {
                // whitespace between spans: the word boundary, carried on the previous syllable
                String ws = t.replaceAll("\\s+", " ");
                if (!words.isEmpty() && ws.trim().isEmpty()) {
                    Lyrics.Word last = words.remove(words.size() - 1);
                    words.add(new Lyrics.Word(last.start, last.duration, last.text + " "));
                    lineText.append(' ');
                } else if (spanDepth == 0) lineText.append(ws);
            }
        }

        private void endTag(String name) {
            if ("text".equals(name) && metaFor != null) {
                String v = metaText.toString().trim();
                if (!v.isEmpty()) {
                    if (metaMode == 1) trans.put(metaFor, v);
                    else if (metaMode == 2) roman.put(metaFor, v);
                }
                metaFor = null;
            } else if ("translation".equals(name) || "transliteration".equals(name)) {
                metaMode = 0;
            } else if ("span".equals(name) && inP) {
                if (bgDepth > 0) { bgDepth--; spanDepth--; return; }
                spanDepth--;
                if (spanBegin >= 0 && spanDepth == 0) {
                    String st = spanText.toString().replace('\n', ' ');
                    if (!st.isEmpty()) {
                        words.add(new Lyrics.Word(spanBegin, Math.max(1L, spanEnd - spanBegin), st));
                        lineText.append(st);
                    }
                    spanBegin = -1;
                }
            } else if ("p".equals(name) && inP) {
                endLine();
            }
        }

        private void endLine() {
            inP = false;
            String text = lineText.toString().replaceAll("\\s+", " ").trim();
            if (text.isEmpty()) return;
            long start = words.isEmpty() ? pBegin : Math.min(pBegin, words.get(0).start);
            Lyrics.Line line = new Lyrics.Line(start, pEnd > start ? pEnd : 0, text, words.isEmpty() ? null : words);
            r.lines.add(line);
            keys.add(pKey);
        }
    }

    private static void applyTtmlTranslations(Lyrics.Result r, List<String> keys, Map<String, String> trans, Map<String, String> roman) {
        for (int i = 0; i < r.lines.size(); i++) {
            String k = keys.get(i);
            if (k == null) continue;
            String tr = trans.get(k);
            if (tr != null) r.lines.get(i).trans = tr;
            String ro = roman.get(k);
            if (ro != null) r.lines.get(i).roman = ro;
        }
    }

    private static String local(String n) {
        if (n == null) return "";
        int c = n.indexOf(':');
        return c >= 0 ? n.substring(c + 1) : n;
    }

    private static String attr(XmlPullParser p, String localName) {
        for (int i = 0; i < p.getAttributeCount(); i++) {
            if (local(p.getAttributeName(i)).equals(localName)) return p.getAttributeValue(i);
        }
        return null;
    }

    /** "1:02.345", "00:01:02.345", "62.345", "62.345s", "1234ms" → milliseconds (0 when unreadable). */
    static long time(String v) {
        if (v == null || v.isEmpty()) return 0;
        String s = v.trim();
        try {
            if (s.endsWith("ms")) return Math.round(Double.parseDouble(s.substring(0, s.length() - 2)));
            if (s.endsWith("s")) return Math.round(Double.parseDouble(s.substring(0, s.length() - 1)) * 1000.0);
            String[] parts = s.split(":");
            double total = 0;
            for (String part : parts) total = total * 60 + Double.parseDouble(part);
            return Math.round(total * 1000.0);
        } catch (Exception e) { return 0; }
    }
}
