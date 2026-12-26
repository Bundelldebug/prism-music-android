package com.oneuibook.prism;

import android.content.Context;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Multi-provider synced lyrics fetcher with per-provider toggles in Settings:
 *   1) LRCLIB        (lrclib.net — synced LRC & dual-language LRC)
 *   2) NetEase       (music.163.com — word-synced YRC, LRC & native tlyric Korean subtitle track)
 *   3) QQ Music      (c.y.qq.com — LRC & native trans Korean subtitle track)
 *   4) Kugou         (krcs.kugou.com — synced LRC)
 *   5) SimpMusic     (api-lyrics.simpmusic.org — community synced LRC)
 *   6) lyrics.ovh    (api.lyrics.ovh — plain text fallback)
 *
 * Never runs awkward machine translation: Korean subtitle lines are displayed under non-Korean lyrics
 * ONLY when the lyric source itself includes a native Korean translation track or dual-language LRC
 * (and only when the app language is Korean and the setting is enabled).
 */
final class Lyrics {
    private Lyrics() {}

    static final String PREF_KO_TRANS = "lyrics_ko_trans";
    static final String PREF_NAMUWIKI = "lyrics_namuwiki";

    static final String SRC_LRCLIB = "lrclib";
    static final String SRC_NETEASE = "netease";
    static final String SRC_QQ = "qq";
    static final String SRC_KUGOU = "kugou";
    static final String SRC_SIMPMUSIC = "simpmusic";
    static final String SRC_LYRICSOVH = "lyricsovh";
    static final String SRC_MUSIXMATCH = "musixmatch";
    static final String SRC_NAMU = "namuwiki";
    static final String SRC_EMBEDDED = "embedded";
    // B1A1: BitChord's sources
    static final String SRC_LRCRED = "lrcred";
    static final String SRC_BINI = "bini";
    static final String SRC_BETTER = "betterlyrics";
    static final String SRC_PORTATO = "portato";
    static final String SRC_LYRICSPLUS = "lyricsplus";
    static final String SRC_UNISON = "unison";
    static final String SRC_YTM = "ytmlyrics";
    static final String SRC_GENIUS = "genius";

    // 9.5.31: Musixmatch added; Namuwiki is now one of the providers (a toggle in the list, off by default)
    static final String[] PROVIDER_IDS = {SRC_EMBEDDED, SRC_LRCRED, SRC_BINI, SRC_BETTER, SRC_PORTATO, SRC_LYRICSPLUS,
            SRC_LRCLIB, SRC_NETEASE, SRC_QQ, SRC_KUGOU, SRC_SIMPMUSIC, SRC_UNISON, SRC_YTM, SRC_MUSIXMATCH, SRC_NAMU, SRC_GENIUS, SRC_LYRICSOVH};
    static final String[] PROVIDER_NAMES = {"파일 내장 가사", "lrc.red", "BiniLyrics", "BetterLyrics", "BetterLyrics Portato", "LyricsPlus",
            "LRCLIB", "NetEase Cloud Music", "QQ Music", "Kugou Lyrics", "SimpMusic Lyrics", "Unison", "YouTube Music", "Musixmatch", "나무위키", "Genius", "lyrics.ovh"};
    /** Word / syllable-timed sources asked together first (in this order of preference). */
    static final String[] WORD_SOURCES = {SRC_LRCRED, SRC_BINI, SRC_BETTER, SRC_LYRICSPLUS, SRC_PORTATO};

    /** "auto" (the order above) or a provider id that is asked first. Replaces 9.5.30's "Namuwiki first" switch. */
    static final String PREF_PRIORITY = "lyrics_priority";
    static final String PRIORITY_AUTO = "auto";
    /** Musixmatch developer API key (the user's own, stored encrypted). */
    static final String PREF_MXM_KEY = "mxm_api_key";

    static String providerPrefKey(String id) { return "lyr_src_" + id; }

    static boolean isProviderEnabled(Context c, String id) {
        if (c == null) c = Img.appContext;
        if (c == null) return !SRC_NAMU.equals(id);
        android.content.SharedPreferences p = MainActivity.prefs(c);
        // Namuwiki: off by default; a 9.5.30 user who had switched on "Namuwiki first" keeps it on
        boolean def = !SRC_NAMU.equals(id) || p.getBoolean(PREF_NAMUWIKI, false);
        return p.getBoolean(providerPrefKey(id), def);
    }

    static boolean namuwikiEnabled(Context c) { return isProviderEnabled(c, SRC_NAMU); }

    /** The provider asked first, or {@link #PRIORITY_AUTO}. Migrates 9.5.30's "Namuwiki first" switch. */
    static String priority(Context c) {
        if (c == null) c = Img.appContext;
        if (c == null) return PRIORITY_AUTO;
        android.content.SharedPreferences p = MainActivity.prefs(c);
        String v = p.getString(PREF_PRIORITY, null);
        if (v == null) v = p.getBoolean(PREF_NAMUWIKI, false) ? SRC_NAMU : PRIORITY_AUTO;
        if (!PRIORITY_AUTO.equals(v) && !isProviderEnabled(c, v)) return PRIORITY_AUTO;   // turned off → back to the list order
        return v;
    }

    /** A stored source name as shown: the few that are Korean words are translated. */
    static String shownSource(Context c, String source) {
        return source.replace("파일 내장 가사", c.getString(R.string.lyrics_src_embedded))
                .replace("로컬 가사", c.getString(R.string.lyrics_local_saved_badge))
                .replace("나무위키", c.getString(R.string.lyrics_src_namu))
                .replace("(일부)", c.getString(R.string.lyrics_src_partial));
    }

    static String providerName(String id) {
        for (int i = 0; i < PROVIDER_IDS.length; i++) if (PROVIDER_IDS[i].equals(id)) return PROVIDER_NAMES[i];
        return id;
    }

    static boolean musixmatchKeySet(Context c) {
        if (c == null) c = Img.appContext;
        return c != null && SecureVault.has(MainActivity.prefs(c), PREF_MXM_KEY);
    }

    /** Translation lines under the lyrics: the source's own Korean translation, or machine translation when switched on. */
    static boolean showKoreanSubtitles(Context c) {
        if (c == null) c = Img.appContext;
        if (c == null) return false;
        return (namuwikiEnabled(c) && isKoreanApp(c)) || (isKoreanApp(c) && MainActivity.prefs(c).getBoolean(PREF_KO_TRANS, true))
                || LyricsTranslate.enabled(c);
    }

    /** Only the source's own Korean translations (never machine translation): kept for a Korean app. */
    static boolean wantNativeKorean(Context c) {
        if (c == null) c = Img.appContext;
        return c != null && isKoreanApp(c) && (MainActivity.prefs(c).getBoolean(PREF_KO_TRANS, true) || namuwikiEnabled(c));
    }

    /**
     * Bumped on every settings change / cache clear. A lookup that was already running under the old settings
     * must not write its result into the cache (memory or disk) afterwards — 9.5.30 let such stale results land,
     * so toggling lyrics settings back and forth could leave songs stuck on "no lyrics" or wrong lyrics.
     */
    private static volatile int generation;
    /** Called on the main thread after a cache clear, so an open lyrics panel reloads with the new settings. */
    static Runnable onCleared;

    /** B1A1 (player menu → remove from cache): this song's cached lyrics and source choice only. */
    static void forget(String trackId) {
        if (trackId == null) return;
        synchronized (CACHE) { CACHE.remove(trackId); MISSING.remove(trackId); }
        for (File f : files(trackId)) f.delete();
        Context ctx = Img.appContext;
        if (ctx != null) MainActivity.prefs(ctx).edit().remove("lyr_pick_" + Integer.toHexString(trackId.hashCode())).apply();
    }

    static void clearCache(Context c) {
        synchronized (CACHE) { CACHE.clear(); MISSING.clear(); generation++; }
        synchronized (PROBED) { PROBED.clear(); }
        SYNC_OFFSETS.clear();
        Context ctx = c != null ? c : Img.appContext;
        if (ctx != null) {
            for (String dirName : new String[]{"lyrics_v4", "lyrics_v5", "lyrics_v6", "lyrics_v7"}) {
                File d = new File(ctx.getCacheDir(), dirName);
                File[] fs = d.listFiles();
                if (fs != null) for (File f : fs) f.delete();
            }
            File[] kept = new File(ctx.getFilesDir(), KEEP_DIR).listFiles();
            if (kept != null) for (File f : kept) f.delete();
        }
        settingsChanged();
    }

    /** Tells an open lyrics pane to reload (lyrics on/off, providers, translation, Namuwiki). */
    static void settingsChanged() {
        Runnable r = onCleared;
        if (r != null) Spotify.MAIN.post(r);
    }

    static final class Word {
        final long start;
        final long duration;
        final String text;
        Word(long s, long d, String t) { start = s; duration = Math.max(1L, d); text = t; }
    }

    static final class Line {
        final long time;
        long endTime;
        boolean explicitEnd;
        final String text;
        String trans; // native Korean translation line from lyric source (never machine-translated)
        String roman; // B1A1: pronunciation in Latin script (source transliteration or Google romanization)
        final List<Word> words;

        Line(long t, String s) { this(t, 0, s, null, null); }
        Line(long t, long end, String s, List<Word> w) { this(t, end, s, null, w); }
        Line(long t, long end, String s, String tr, List<Word> w) {
            time = t; endTime = end; explicitEnd = end > t; text = s; trans = tr; words = w;
        }
    }

    static final class Result {
        final List<Line> lines = new ArrayList<>();
        boolean synced;
        boolean instrumental;
        String source = "";
        /** Machine translation engine that filled {@code trans} (null: the source's own translations or none). */
        String transEngine;
    }

    private static final Map<String, Result> CACHE = new HashMap<>();
    /** track id → time it was found to have no lyrics; retried after {@link #MISSING_TTL_MS} (a network blip isn't forever) */
    private static final Map<String, Long> MISSING = new HashMap<>();
    private static final long MISSING_TTL_MS = 10 * 60_000L;
    private static final Map<String, List<Consumer<Result>>> PENDING = new HashMap<>();
    private static final java.util.concurrent.ExecutorService POOL = java.util.concurrent.Executors.newFixedThreadPool(3);
    private static final Pattern TAG = Pattern.compile("\\[(\\d+):(\\d+)(?:[.:](\\d+))?]");
    private static final Pattern OFFSET_TAG = Pattern.compile("\\[offset:([+-]?\\d+)]", Pattern.CASE_INSENSITIVE);
    private static final Pattern ELRC_WORD = Pattern.compile("<(\\d+):(\\d+)(?:[.:](\\d+))?>([^<]*)");
    private static final Pattern YRC_LINE = Pattern.compile("^\\[(\\d+),(\\d+)](.*)$");
    private static final Pattern YRC_WORD = Pattern.compile("\\((\\d+),(\\d+),\\d+\\)([^(]*)");
    private static final String LRCLIB = "https://lrclib.net/api/";

    static boolean isKoreanApp(Context c) {
        if (c == null) c = Img.appContext;
        if (c == null) return false;
        try {
            String lang = c.getResources().getConfiguration().getLocales().get(0).getLanguage();
            return Locale.KOREAN.getLanguage().equals(lang);
        } catch (Throwable t) { return false; }
    }

    private static final java.util.concurrent.ConcurrentHashMap<String, Long> SYNC_OFFSETS = new java.util.concurrent.ConcurrentHashMap<>();

    /** Per-track fine sync offset in ms (negative = earlier, positive = later). */
    static long syncOffsetMs(Context c, String trackId) {
        if (c == null || trackId == null) return 0L;
        Long cached = SYNC_OFFSETS.get(trackId);
        if (cached != null) return cached;
        long v = MainActivity.prefs(c).getLong("lyr_off_" + trackId, 0L);
        SYNC_OFFSETS.put(trackId, v);
        return v;
    }

    static void setSyncOffsetMs(Context c, String trackId, long ms) {
        if (c == null || trackId == null) return;
        long clamped = Math.max(-5000L, Math.min(5000L, ms));
        SYNC_OFFSETS.put(trackId, clamped);
        MainActivity.prefs(c).edit().putLong("lyr_off_" + trackId, clamped).apply();
    }

    private static android.net.ConnectivityManager network(Context c) {
        return c == null ? null : c.getSystemService(android.net.ConnectivityManager.class);
    }

    private static boolean offline(Context c) {
        android.net.ConnectivityManager net = network(c);
        return net != null && net.getActiveNetwork() == null;
    }

    private static boolean awaitingNetwork;

    /** Main thread. Open lyrics are looked up again (once) as soon as the phone is back online. */
    private static void lookAgainWhenOnline(Context c) {
        android.net.ConnectivityManager net = network(c);
        if (net == null || awaitingNetwork) return;
        awaitingNetwork = true;
        net.registerDefaultNetworkCallback(new android.net.ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(android.net.Network n) {
                net.unregisterNetworkCallback(this);
                awaitingNetwork = false;
                settingsChanged();
            }
        });
    }

    private static boolean missingNow(String id) {
        Long at = MISSING.get(id);
        if (at == null) return false;
        if (System.currentTimeMillis() - at > MISSING_TTL_MS) { MISSING.remove(id); return false; }
        return true;
    }

    static void prefetch(Player.Track t) {
        if (t == null || t.id == null) return;
        synchronized (CACHE) { if (CACHE.containsKey(t.id) || missingNow(t.id)) return; }
        fetch(t, null);
    }

    /** Main thread. Callbacks always run (on the main thread), even when a lookup throws. */
    static void fetch(Player.Track track, Consumer<Result> cb) {
        if (track == null || track.id == null) { if (cb != null) cb.accept(null); return; }
        Result cached;
        boolean miss;
        synchronized (CACHE) {
            cached = CACHE.get(track.id);
            miss = cached == null && missingNow(track.id);
        }
        if (cached != null || miss) { if (cb != null) cb.accept(cached); return; }
        List<Consumer<Result>> waiting = PENDING.get(track.id);
        if (waiting != null) { if (cb != null) waiting.add(cb); return; }
        waiting = new ArrayList<>();
        if (cb != null) waiting.add(cb);
        PENDING.put(track.id, waiting);
        final Context ctx = Img.appContext;
        final int gen = generation;
        startFetch(ctx, track, gen);
    }

    private static void startFetch(Context ctx, Player.Track track, int gen) {
        POOL.execute(() -> {
            Result result = null;
            boolean failed = false;
            try {
                result = resolve(ctx, track, gen);
            } catch (Throwable e) {
                failed = true;   // a broken provider response must not wedge this song's lyrics
            }
            final Result res = result;
            final boolean err = failed;
            final boolean notAsked = res == null && offline(ctx);   // nobody was asked: that is no answer to remember
            Spotify.MAIN.post(() -> {
                List<Consumer<Result>> cbs = PENDING.remove(track.id);
                if (gen != generation) {
                    // settings changed while this lookup ran: throw it away and look up again with the new settings
                    if (cbs != null && !cbs.isEmpty()) {
                        Consumer<Result> first = cbs.get(0);
                        fetch(track, first);
                        List<Consumer<Result>> again = PENDING.get(track.id);
                        for (int i = 1; i < cbs.size(); i++) { if (again != null) again.add(cbs.get(i)); else cbs.get(i).accept(null); }
                    }
                    return;
                }
                synchronized (CACHE) {
                    if (res != null) CACHE.put(track.id, res);
                    else if (!err && !notAsked) MISSING.put(track.id, System.currentTimeMillis());
                }
                if (notAsked) lookAgainWhenOnline(ctx);
                if (cbs != null) for (Consumer<Result> k : cbs) k.accept(res);
            });
        });
    }

    /** Worker thread: per-track local lyrics → disk cache → providers (Namuwiki first when enabled). */
    private static Result resolve(Context ctx, Player.Track track, int gen) {
        Result custom = readLocalResult(ctx, track);
        if (custom != null) return custom;
        String prio = priority(ctx);
        String pickedEarly = pickedProvider(ctx, track.id);
        if (pickedEarly == null && PRIORITY_AUTO.equals(prio) && isProviderEnabled(ctx, SRC_EMBEDDED) && LocalMusic.isLocal(track)) {
            Result embedded = EmbeddedLyrics.read(ctx, track);
            if (embedded != null) return embedded;
        }
        Result result = readDisk(track.id);
        boolean wantKoSub = wantNativeKorean(ctx);
        boolean useNamu = namuwikiEnabled(ctx);
        boolean dirty = false;
        String picked = result == null ? pickedEarly : null;
        if (picked != null) {
            result = lookupProvider(ctx, track, picked);
            dirty = result != null;
        }
        if (result == null) {
            result = search(ctx, track, prio, wantKoSub, useNamu);
            dirty = result != null;
        }
        if (result != null && !wantKoSub && result.transEngine == null) {
            for (Line l : result.lines) l.trans = null;   // r is this lookup's own copy (fresh or read from disk)
        }
        // machine translation (off unless chosen in settings), only where the source has no translation of its own
        if (result != null && result.transEngine == null && !hasTranslations(result) && LyricsTranslate.enabled(ctx)) {
            if (LyricsTranslate.translate(ctx, result)) dirty = true;
        }
        // only results made under the current settings reach the disk cache
        if (dirty && result != null && gen == generation) writeDisk(track.id, result);
        return result;
    }

    /** Asks the providers in the user's order; null when none has lyrics. */
    private static Result search(Context ctx, Player.Track track, String prio, boolean wantKoSub, boolean useNamu) {
        String namuArtist = primaryArtist(track.artist);
        if (namuArtist.isEmpty() && !YouTubeMusic.isYtm(track)) return lookupByLength(ctx, track, wantKoSub);
        String namuTitle = track.name == null ? "" : track.name.trim();
        String namuClean = cleanTitle(namuTitle);
        Result result;
        if (SRC_NAMU.equals(prio)) {
            // Namuwiki asked first: its lyrics / translations win when they belong to this song
            NamuMatch nm = fetchNamuwiki(namuArtist, namuTitle, namuClean);
            Result other = lookup(ctx, track, wantKoSub, SRC_NAMU);
            result = resolveWithNamuPriority(nm, other, wantKoSub);
        } else if (!PRIORITY_AUTO.equals(prio)) {
            // another provider asked first: its synced lyrics win; its plain lyrics win unless a synced
            // version of the same text exists elsewhere (then that one supplies the timing)
            Result first = lookupOne(ctx, track, prio, wantKoSub);
            if (first != null && first.synced) result = first;
            else {
                Result other = lookup(ctx, track, wantKoSub, prio);
                result = preferPlain(first, other);
            }
        } else {
            result = lookup(ctx, track, wantKoSub, null);
        }
        // Namuwiki in the list (not first): fills in when nothing else had lyrics, or adds its Korean
        // translation to synced lyrics of the same song
        if (useNamu && !SRC_NAMU.equals(prio) && (result == null || (wantKoSub && !hasTranslations(result) && needsKoreanTranslation(result)))) {
            NamuMatch nm = fetchNamuwiki(namuArtist, namuTitle, namuClean);
            if (nm != null && nm.hasLyrics()) result = result == null ? resolveWithNamuPriority(nm, null, wantKoSub) : resolveWithNamuPriority(nm, result, wantKoSub);
        }
        return result;
    }

    /** Preferred provider gave plain lyrics: keep them, unless {@code other} is a synced version of the same text. */
    private static Result preferPlain(Result first, Result other) {
        if (first == null) return other;
        if (other != null && other.synced && !other.lines.isEmpty()) {
            List<String> plain = new ArrayList<>();
            for (Line l : first.lines) plain.add(l.text);
            int need = Math.max(2, Math.min(other.lines.size(), plain.size()) / 4);
            if (countPlainOverlap(other, plain) >= need) { other.source = first.source + " · " + other.source; return other; }
        }
        return first;
    }

    /** One provider only (for "ask this one first"). */
    private static Result lookupOne(Context c, Player.Track track, String id, boolean wantKoSub) {
        String artist = primaryArtist(track.artist), name = track.name == null ? "" : track.name.trim(), clean = cleanTitle(name);
        Result result = null;
        if (artist.isEmpty() && !SRC_EMBEDDED.equals(id) && !YouTubeMusic.isYtm(track)) return SRC_LRCLIB.equals(id) ? lookupByLength(c, track, wantKoSub) : null;
        try {
            switch (id) {
                case SRC_EMBEDDED: return EmbeddedLyrics.read(c, track);
                case SRC_LRCLIB: result = lookupLrclib(artist, name, clean, track.album, track.duration / 1000L); break;
                case SRC_NETEASE: result = lookupNetEase(artist, name, clean, track.duration, wantKoSub); break;
                case SRC_QQ: result = lookupQqMusic(artist, name, clean, track.duration, wantKoSub); break;
                case SRC_KUGOU: result = lookupKugou(artist, clean, track.duration); break;
                case SRC_SIMPMUSIC: result = lookupSimpMusic(artist, name, clean, track.duration); break;
                case SRC_MUSIXMATCH: result = lookupMusixmatch(c, artist, clean, track.duration); break;
                case SRC_LYRICSOVH: result = lookupLyricsOvh(artist, clean); break;
                default: result = lookupExtra(track, id, artist, clean); break;
            }
        } catch (Exception ignored) {}
        if (result == null) return null;
        if (wantKoSub) extractDualKoreanLines(result);
        return finish(result, track.duration, wantKoSub);
    }

    // ---- Provider: Musixmatch (official developer API with the user's own key) ----
    /**
     * matcher.subtitle.get (synced; needs a Musixmatch plan that includes subtitles), then matcher.lyrics.get.
     * The free plan returns only part of the lyrics plus a notice line — that notice is removed and the source is
     * marked "Musixmatch (일부)".
     */
    private static Result lookupMusixmatch(Context c, String artist, String title, long durMs) {
        if (c == null) c = Img.appContext;
        if (c == null) return null;
        String key = SecureVault.get(MainActivity.prefs(c), PREF_MXM_KEY);
        if (key == null || key.trim().isEmpty() || artist.isEmpty() || title.isEmpty()) return null;
        String base = "https://api.musixmatch.com/ws/1.1/";
        String query = "q_track=" + Spotify.enc(title) + "&q_artist=" + Spotify.enc(artist) + "&apikey=" + Spotify.enc(key.trim());
        try {
            String sub = base + "matcher.subtitle.get?" + query + "&subtitle_format=lrc"
                    + (durMs > 0 ? "&f_subtitle_length=" + (durMs / 1000L) + "&f_subtitle_length_max_deviation=4" : "");
            JSONObject o = getObj(sub, 5500);
            JSONObject body = mxmBody(o);
            JSONObject st = body == null ? null : body.optJSONObject("subtitle");
            if (st != null) {
                Result r = parse(st.optString("subtitle_body", ""), "");
                if (r != null && r.synced) { r.source = "Musixmatch"; return r; }
            }
        } catch (Exception ignored) {}
        try {
            JSONObject json = getObj(base + "matcher.lyrics.get?" + query, 5500);
            JSONObject body = mxmBody(json);
            JSONObject ly = body == null ? null : body.optJSONObject("lyrics");
            if (ly == null) return null;
            String text = ly.optString("lyrics_body", "");
            boolean partial = text.contains("NOT for Commercial use") || text.contains("*******");
            StringBuilder sb = new StringBuilder();
            for (String line : text.split("\n")) {
                String s = line.trim();
                if (s.startsWith("*******") || s.matches("^\\(\\d+\\)$")) continue;
                sb.append(line).append('\n');
            }
            Result r = parse("", sb.toString().trim());
            if (r != null) r.source = partial ? "Musixmatch (일부)" : "Musixmatch";
            return r;
        } catch (Exception ignored) {}
        return null;
    }

    private static JSONObject mxmBody(JSONObject o) {
        JSONObject msg = o == null ? null : o.optJSONObject("message");
        if (msg == null) return null;
        JSONObject h = msg.optJSONObject("header");
        if (h == null || h.optInt("status_code") != 200) return null;
        return msg.optJSONObject("body");
    }

    /** B1A1 providers (see {@link LyricsSources}). */
    static Result lookupExtra(Player.Track track, String id, String artist, String clean) {
        if (track == null || id == null) return null;
        switch (id) {
            case SRC_EMBEDDED: return EmbeddedLyrics.read(Img.appContext, track);
            case SRC_LRCRED: return LyricsSources.lrcRed(track.id, clean, artist, track.duration);
            case SRC_BINI: return LyricsSources.bini(track.id, clean, artist, track.album, track.duration);
            case SRC_BETTER: return LyricsSources.betterLyrics(clean, artist, track.album, track.duration, false);
            case SRC_PORTATO: return LyricsSources.betterLyrics(clean, artist, track.album, track.duration, true);
            case SRC_LYRICSPLUS: return LyricsSources.lyricsPlus(track.id, clean, artist, track.album, track.duration);
            case SRC_UNISON: return LyricsSources.unison(clean, artist, track.album, track.duration);
            case SRC_YTM: return LyricsSources.youtubeMusic(track);
            case SRC_GENIUS: return LyricsSources.genius(clean, artist);
            default: return null;
        }
    }

    private static boolean wordSynced(Result r) {
        if (r == null || !r.synced) return false;
        for (Line l : r.lines) if (l.words != null && !l.words.isEmpty()) return true;
        return false;
    }

    private static final java.util.concurrent.ExecutorService RACE = java.util.concurrent.Executors.newCachedThreadPool();

    /**
     * Stage 0 (B1A1): every enabled word-timed source is asked at the same time, answers taken in priority order —
     * a lower one finishing first never pre-empts one still pending ahead of it. Bini runs first on its own (short)
     * because the ISRC it reports lets lrc.red / LyricsPlus name the exact recording.
     */
    private static Result raceWordSources(Context c, Player.Track track, String artist, String clean, String skip) {
        List<String> ids = new ArrayList<>();
        for (String id : WORD_SOURCES) if (isProviderEnabled(c, id) && !id.equals(skip)) ids.add(id);
        if (ids.isEmpty()) return null;
        List<java.util.concurrent.Future<Result>> fs = new ArrayList<>();
        for (String id : ids) fs.add(RACE.submit(() -> lookupExtra(track, id, artist, clean)));
        Result lineSynced = null;
        long deadline = System.currentTimeMillis() + 8000;
        try {
            for (java.util.concurrent.Future<Result> f : fs) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) break;
                Result r;
                try { r = f.get(left, java.util.concurrent.TimeUnit.MILLISECONDS); } catch (Exception e) { r = null; }
                if (r == null) continue;
                if (wordSynced(r)) return r;
                if (r.synced && lineSynced == null) lineSynced = r;
            }
        } finally {
            for (java.util.concurrent.Future<Result> f : fs) f.cancel(true);
        }
        return lineSynced;
    }

    /** Lyrics from one provider only (the lyrics source picker). Worker thread. */
    static Result lookupProvider(Context c, Player.Track t, String id) {
        boolean wantKoSub = wantNativeKorean(c);
        Result r = lookupOne(c, t, id, wantKoSub);
        if (r != null && r.source.isEmpty()) r.source = providerName(id);
        return r;
    }

    // ---------------------------------------------------------------- B1A2: which sources really have this song
    private static final java.util.concurrent.ExecutorService PROBE_POOL = java.util.concurrent.Executors.newFixedThreadPool(6, r -> {
        Thread th = new Thread(r, "lyr-probe");
        th.setDaemon(true);
        return th;
    });
    /** trackId -> (providerId -> lyrics found there), in list order. Only the latest few songs are kept. */
    private static final java.util.Map<String, java.util.LinkedHashMap<String, Result>> PROBED =
            new java.util.LinkedHashMap<String, java.util.LinkedHashMap<String, Result>>(8, 0.75f, true) {
                @Override protected boolean removeEldestEntry(java.util.Map.Entry<String, java.util.LinkedHashMap<String, Result>> e) { return size() > 6; }
            };
    private static final java.util.Map<String, java.util.List<Consumer<java.util.Map<String, Result>>>> PROBING = new java.util.HashMap<>();

    /** Already-known answer of {@link #probe} for this song, or null. */
    static java.util.Map<String, Result> probed(String trackId) {
        synchronized (PROBED) { return trackId == null ? null : PROBED.get(trackId); }
    }

    /**
     * Asks every enabled source for this song at the same time (each gets ~9 s) and answers, on the main thread,
     * with only the ones that found lyrics. Repeated calls for the same song share one run.
     */
    static void probe(Context c, Player.Track track, Consumer<java.util.Map<String, Result>> cb) {
        if (track == null || track.id == null || c == null) { if (cb != null) cb.accept(new java.util.LinkedHashMap<>()); return; }
        java.util.Map<String, Result> known = probed(track.id);
        if (known != null) { if (cb != null) Spotify.MAIN.post(() -> cb.accept(known)); return; }
        synchronized (PROBING) {
            java.util.List<Consumer<java.util.Map<String, Result>>> w = PROBING.get(track.id);
            if (w != null) { if (cb != null) w.add(cb); return; }
            w = new java.util.ArrayList<>();
            if (cb != null) w.add(cb);
            PROBING.put(track.id, w);
        }
        final Context ctx = c.getApplicationContext();
        startProbe(ctx, track);
    }

    private static void startProbe(Context ctx, Player.Track track) {
        new Thread(() -> {
            java.util.List<String> ids = new java.util.ArrayList<>();
            java.util.List<java.util.concurrent.Future<Result>> fs = new java.util.ArrayList<>();
            for (String id : PROVIDER_IDS) {
                if (!isProviderEnabled(ctx, id)) continue;
                ids.add(id);
                fs.add(PROBE_POOL.submit(() -> {
                    Result r = lookupProvider(ctx, track, id);
                    if (r != null && !wantNativeKorean(ctx) && r.transEngine == null) for (Line l : r.lines) l.trans = null;
                    return r == null || r.lines.isEmpty() ? null : r;
                }));
            }
            java.util.LinkedHashMap<String, Result> found = new java.util.LinkedHashMap<>();
            long until = android.os.SystemClock.elapsedRealtime() + 9000L;
            for (int i = 0; i < fs.size(); i++) {
                try {
                    long left = Math.max(1L, until - android.os.SystemClock.elapsedRealtime());
                    Result r = fs.get(i).get(left, java.util.concurrent.TimeUnit.MILLISECONDS);
                    if (r != null) found.put(ids.get(i), r);
                } catch (Throwable ignored) {
                    fs.get(i).cancel(true);
                }
            }
            if (!found.isEmpty() || !offline(ctx)) synchronized (PROBED) { PROBED.put(track.id, found); }
            java.util.List<Consumer<java.util.Map<String, Result>>> w;
            synchronized (PROBING) { w = PROBING.remove(track.id); }
            if (w != null) Spotify.MAIN.post(() -> { for (Consumer<java.util.Map<String, Result>> x : w) x.accept(found); });
        }, "lyr-probe-run").start();
    }

    static boolean isWordSynced(Result r) { return wordSynced(r); }

    /** Remembered "use this source for this song" choice from the picker (null = automatic). */
    static String pickedProvider(Context c, String trackId) {
        if (c == null) c = Img.appContext;
        if (c == null || trackId == null) return null;
        return MainActivity.prefs(c).getString("lyr_pick_" + Integer.toHexString(trackId.hashCode()), null);
    }

    /**
     * The picker: asks {@code providerId} for this song ("auto" clears the choice and looks up again). The result
     * replaces the cached lyrics and the choice is remembered. Callback on the main thread with null when that
     * provider had nothing (the old lyrics then stay).
     */
    static void fetchFrom(Player.Track track, String providerId, Consumer<Result> cb) {
        Context ctx = Img.appContext;
        if (track == null || track.id == null || ctx == null) { if (cb != null) cb.accept(null); return; }
        String key = "lyr_pick_" + Integer.toHexString(track.id.hashCode());
        if (providerId == null || PRIORITY_AUTO.equals(providerId)) {
            MainActivity.prefs(ctx).edit().remove(key).apply();
            synchronized (CACHE) { CACHE.remove(track.id); MISSING.remove(track.id); }
            File f = file(track.id);
            if (f != null) f.delete();
            fetch(track, cb);
            return;
        }
        POOL.execute(() -> {
            Result result = null;
            java.util.Map<String, Result> pr = probed(track.id);
            if (pr != null && pr.containsKey(providerId)) result = pr.get(providerId);   // already found by the picker
            else try { result = lookupProvider(ctx, track, providerId); } catch (Throwable ignored) {}
            if (result != null && !wantNativeKorean(ctx) && result.transEngine == null) for (Line l : result.lines) l.trans = null;
            final Result res = result;
            if (res != null) writeDisk(track.id, res);
            Spotify.MAIN.post(() -> {
                if (res != null) {
                    MainActivity.prefs(ctx).edit().putString(key, providerId).apply();
                    synchronized (CACHE) { CACHE.put(track.id, res); MISSING.remove(track.id); }
                }
                if (cb != null) cb.accept(res);
            });
        });
    }

    /** All enabled providers in list order; {@code skip} = a provider already asked (null for none). */
    private static Result lookup(Context c, Player.Track track, boolean wantKoSub, String skip) {
        String artist = primaryArtist(track.artist);
        String name = track.name == null ? "" : track.name.trim();
        String clean = cleanTitle(name);
        Candidates best = new Candidates();

        // 0) word / syllable-timed Apple & QQ sources, raced together (B1A1)
        Result word = raceWordSources(c, track, artist, clean, skip);
        if (word != null) {
            if (wantKoSub) extractDualKoreanLines(word);
            if (wantKoSub && !hasTranslations(word) && needsKoreanTranslation(word)) borrowKorean(c, word, artist, name, clean, track.duration);
            if (wordSynced(word)) return finish(word, track.duration, wantKoSub);
            best.synced = word;
        }
        Result result = lookupSynced(c, track, wantKoSub, skip, best);
        if (result != null) return finish(result, track.duration, wantKoSub);
        if (best.synced != null) return finish(best.synced, track.duration, wantKoSub);

        result = lookupFallbacks(c, track, wantKoSub, skip, best);
        if (result != null) return finish(result, track.duration, wantKoSub);
        if (best.plain != null) return finish(best.plain, track.duration, wantKoSub);

        // 7a) Genius (plain text, large catalogue), then 7) lyrics.ovh (plain text fallback)
        if (asks(c, SRC_GENIUS, skip)) result = lookupExtra(track, SRC_GENIUS, artist, clean);
        if (result == null && asks(c, SRC_LYRICSOVH, skip)) result = lookupLyricsOvh(artist, clean);
        return result == null ? null : finish(result, track.duration, wantKoSub);
    }

    /** The first usable results met on the way: kept for when nothing better turns up. */
    private static final class Candidates {
        Result synced, plain;
    }

    private static boolean asks(Context c, String provider, String skip) {
        return isProviderEnabled(c, provider) && !provider.equals(skip);
    }

    /** Keeps the finer timing and borrows the human Korean translation from NetEase / QQ when they have it. */
    private static void borrowKorean(Context c, Result word, String artist, String name, String clean, long durMs) {
        Result tr = null;
        if (isProviderEnabled(c, SRC_NETEASE)) tr = lookupNetEase(artist, name, clean, durMs, true);
        if ((tr == null || !hasTranslations(tr)) && isProviderEnabled(c, SRC_QQ)) tr = lookupQqMusic(artist, name, clean, durMs, true);
        if (tr != null && hasTranslations(tr)) {
            Result tt = new Result();
            for (Line l : tr.lines) if (l.trans != null) tt.lines.add(new Line(l.time, l.trans));
            mergeTranslationByTime(word, tt);
        }
    }

    /** LRCLIB, NetEase and QQ: the first synced result that needs no further translation, or null. */
    private static Result lookupSynced(Context c, Player.Track t, boolean wantKoSub, String skip, Candidates best) {
        String artist = primaryArtist(t.artist);
        String name = t.name == null ? "" : t.name.trim();
        String clean = cleanTitle(name);

        // 1) LRCLIB
        if (asks(c, SRC_LRCLIB, skip)) {
            Result r = prepared(lookupLrclib(artist, name, clean, t.album, t.duration / 1000L), wantKoSub);
            if (r != null && r.synced) {
                if (hasTranslations(r) || !wantKoSub || !needsKoreanTranslation(r)) return r;
                best.synced = r;
            } else if (best.plain == null) best.plain = r;
        }

        // 2) NetEase Cloud Music (YRC word-sync + LRC + native Korean tlyric)
        if (asks(c, SRC_NETEASE, skip)) {
            Result r = prepared(lookupNetEase(artist, name, clean, t.duration, wantKoSub), wantKoSub);
            if (r != null && r.synced) {
                if (hasTranslations(r) || best.synced == null) {
                    if (hasTranslations(r) || !wantKoSub || !needsKoreanTranslation(r)) return r;
                    best.synced = r;
                }
            } else if (best.plain == null) best.plain = r;
        }

        // 3) QQ Music (LRC + native Korean trans track)
        if (asks(c, SRC_QQ, skip)) {
            Result r = prepared(lookupQqMusic(artist, name, clean, t.duration, wantKoSub), wantKoSub);
            if (r != null && r.synced) {
                if (hasTranslations(r)) return r;
                if (best.synced == null) best.synced = r;
            } else if (best.plain == null) best.plain = r;
        }
        return null;
    }

    /** 4) Kugou, 5) SimpMusic, 5b) Unison and the YouTube Music lyrics tab, 6) Musixmatch (own key): the first synced result. */
    private static Result lookupFallbacks(Context c, Player.Track track, boolean wantKoSub, String skip, Candidates best) {
        String artist = primaryArtist(track.artist);
        String name = track.name == null ? "" : track.name.trim();
        String clean = cleanTitle(name);
        for (String provider : new String[]{SRC_KUGOU, SRC_SIMPMUSIC, SRC_UNISON, SRC_YTM, SRC_MUSIXMATCH}) {
            if (!asks(c, provider, skip)) continue;
            Result result;
            switch (provider) {
                case SRC_KUGOU: result = lookupKugou(artist, clean, track.duration); break;
                case SRC_SIMPMUSIC: result = lookupSimpMusic(artist, name, clean, track.duration); break;
                case SRC_MUSIXMATCH: result = lookupMusixmatch(c, artist, clean, track.duration); break;
                default: result = lookupExtra(track, provider, artist, clean); break;
            }
            result = prepared(result, wantKoSub);
            if (result != null && result.synced) return result;
            if (best.plain == null) best.plain = result;
        }
        return null;
    }

    private static Result prepared(Result r, boolean wantKoSub) {
        if (r != null && wantKoSub) extractDualKoreanLines(r);
        return r;
    }

    private static Result finish(Result r, long trackDurationMs, boolean wantKoSub) {
        if (!wantKoSub) for (Line l : r.lines) l.trans = null;
        return finalizeEndTimes(r, trackDurationMs);
    }

    static String primaryArtist(String a) {
        a = LocalMusic.knownArtist(a);
        int i = a.indexOf(',');
        if (i > 0) a = a.substring(0, i);
        int j = a.indexOf('&');
        if (j > 0) a = a.substring(0, j);
        return a.trim();
    }

    /** Penalizes mismatched variants (live / remix / acoustic / cover / sped up) when the target track isn't one. */
    static boolean isVersionMismatch(String targetTitle, String candTitle) {
        String t = targetTitle == null ? "" : targetTitle.toLowerCase(Locale.ROOT);
        String c = candTitle == null ? "" : candTitle.toLowerCase(Locale.ROOT);
        String[] tags = {"live", "remix", "acoustic", "instrumental", "karaoke", "sped up", "slowed", "nightcore", "cover", "piano ver"};
        for (String tag : tags) {
            if (c.contains(tag) && !t.contains(tag)) return true;
        }
        return false;
    }

    private static String norm(String s) {
        if (s == null) return "";
        return s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
    }

    // ---- Provider 1: LRCLIB ----
    private static Result lookupLrclib(String artist, String name, String clean, String album, long dur) {
        String query = "artist_name=" + Spotify.enc(artist) + "&track_name=" + Spotify.enc(name);
        Result plain = null;
        try {
            JSONObject o = getObj(LRCLIB + "get-cached?" + query + "&album_name=" + Spotify.enc(album == null ? "" : album) + "&duration=" + dur, 5000);
            if (o != null && (dur <= 0 || Math.abs((long) o.optDouble("duration", dur) - dur) <= 4)) {
                if (o.optBoolean("instrumental", false)) {
                    Result inst = new Result(); inst.instrumental = true; inst.synced = true; inst.source = "LRCLIB";
                    return inst;
                }
                Result r = parse(o.optString("syncedLyrics", ""), o.optString("plainLyrics", ""));
                if (r != null) { r.source = "LRCLIB"; if (r.synced) return r; plain = r; }
            }
        } catch (Exception ignored) {}
        Result result = searchLrclib(query, artist, name, dur);
        if (result != null) { result.source = "LRCLIB"; if (result.synced) return result; if (plain == null) plain = result; }
        if (!clean.equals(name)) {
            result = searchLrclib("artist_name=" + Spotify.enc(artist) + "&track_name=" + Spotify.enc(clean), artist, clean, dur);
            if (result != null) { result.source = "LRCLIB"; if (result.synced) return result; if (plain == null) plain = result; }
        }
        result = searchLrclib("q=" + Spotify.enc((artist + " " + clean).trim()), artist, clean, dur);
        if (result != null) { result.source = "LRCLIB"; if (result.synced) return result; if (plain == null) plain = result; }
        try {
            JSONObject o = getObj(LRCLIB + "get?" + query + "&duration=" + dur, 7000);
            if (o != null && (dur <= 0 || Math.abs((long) o.optDouble("duration", dur) - dur) <= 4)) {
                result = parse(o.optString("syncedLyrics", ""), o.optString("plainLyrics", ""));
                if (result != null) { result.source = "LRCLIB"; if (result.synced) return result; if (plain == null) plain = result; }
            }
        } catch (Exception ignored) {}
        return plain;
    }

    /** B1D6: a song without an artist. The title alone finds other people's songs, so the length has to fit too. */
    private static Result lookupByLength(Context c, Player.Track track, boolean wantKoSub) {
        String clean = cleanTitle(track.name == null ? "" : track.name.trim());
        if (clean.isEmpty() || track.duration <= 0 || !isProviderEnabled(c, SRC_LRCLIB)) return null;
        Result r = prepared(searchLrclib("track_name=" + Spotify.enc(clean), "", clean, track.duration / 1000L), wantKoSub);
        if (r == null) return null;
        r.source = "LRCLIB";
        return finish(r, track.duration, wantKoSub);
    }

    private static Result searchLrclib(String query, String wantArtist, String wantTitle, long dur) {
        try {
            String body = getText(LRCLIB + "search?" + query, 5500);
            if (body == null) return null;
            JSONArray array = new JSONArray(body);
            JSONObject best = null;
            long bestScore = Long.MAX_VALUE;
            String nTitle = norm(cleanTitle(wantTitle));
            String nArtist = norm(wantArtist);
            for (int i = 0; i < array.length(); i++) {
                JSONObject json = array.getJSONObject(i);
                String cTitle = json.optString("trackName", "");
                String cArtist = json.optString("artistName", "");
                if (isVersionMismatch(wantTitle, cTitle)) continue;
                if (nArtist.isEmpty() && !norm(cleanTitle(cTitle)).equals(nTitle)) continue;
                long d = Math.abs((long) json.optDouble("duration", 0) - dur);
                if (dur > 0 && d > 4) continue;
                boolean inst = json.optBoolean("instrumental", false);
                boolean synced = !json.isNull("syncedLyrics") && !json.optString("syncedLyrics", "").isEmpty();
                boolean plain = !json.isNull("plainLyrics") && !json.optString("plainLyrics", "").isEmpty();
                if (!synced && !plain && !inst) continue;
                long score = d * 25 + (synced ? 0 : (inst ? 100 : 200));
                if (!nTitle.isEmpty() && !norm(cleanTitle(cTitle)).contains(nTitle) && !nTitle.contains(norm(cleanTitle(cTitle)))) score += 120;
                if (!nArtist.isEmpty() && !norm(cArtist).contains(nArtist) && !nArtist.contains(norm(cArtist))) score += 120;
                if (score < bestScore) { bestScore = score; best = json; }
            }
            if (best == null) return null;
            if (best.optBoolean("instrumental", false) && best.optString("syncedLyrics", "").isEmpty() && best.optString("plainLyrics", "").isEmpty()) {
                Result ir = new Result(); ir.instrumental = true; ir.synced = true; ir.source = "LRCLIB"; return ir;
            }
            return parse(best.optString("syncedLyrics", ""), best.optString("plainLyrics", ""));
        } catch (Exception e) { return null; }
    }

    // ---- Provider 2: NetEase Cloud Music (YRC + LRC + native Korean tlyric) ----
    private static Result lookupNetEase(String artist, String origTitle, String clean, long durMs, boolean wantKoSub) {
        try {
            String kw = (artist + " " + clean).trim();
            if (kw.isEmpty()) return null;
            JSONObject s = getObj("https://music.163.com/api/search/get/web?s=" + Spotify.enc(kw) + "&type=1&limit=10", 5500);
            if (s == null) return null;
            JSONObject response = s.optJSONObject("result");
            JSONArray songs = response == null ? null : response.optJSONArray("songs");
            if (songs == null || songs.length() == 0) return null;
            long bestId = -1, bestScore = Long.MAX_VALUE;
            String nTitle = norm(clean);
            bestId = bestNetEaseSong(songs, origTitle, durMs, nTitle, bestScore, bestId);
            if (bestId <= 0) return null;
            JSONObject lyr = getObj("https://music.163.com/api/song/lyric?id=" + bestId + "&lv=1&yv=1&tv=1", 5500);
            if (lyr == null) return null;
            Result out = null;
            JSONObject yrc = lyr.optJSONObject("yrc");
            if (yrc != null) {
                Result r = parseYrc(yrc.optString("lyric", ""));
                if (r != null && r.synced) { r.source = "NetEase"; out = r; }
            }
            if (out == null) {
                JSONObject lrc = lyr.optJSONObject("lrc");
                if (lrc != null) {
                    Result r = parse(lrc.optString("lyric", ""), "");
                    if (r != null) { r.source = "NetEase"; out = r; }
                }
            }
            addNetEaseTranslation(out, wantKoSub, lyr);
            return out;
        } catch (Exception ignored) {}
        return null;
    }

    private static long bestNetEaseSong(JSONArray songs, String origTitle, long durMs, String nTitle, long bestScore, long bestId) {
        for (int i = 0; i < songs.length(); i++) {
            JSONObject item = songs.optJSONObject(i);
            if (item == null) continue;
            String cname = item.optString("name", "");
            if (isVersionMismatch(origTitle, cname)) continue;
            long d = item.optLong("duration", 0);
            long diff = (durMs > 0 && d > 0) ? Math.abs(d - durMs) : 0;
            if (durMs > 0 && d > 0 && diff > 4500) continue;
            long score = diff + i * 150L;
            if (!nTitle.isEmpty() && !norm(cleanTitle(cname)).contains(nTitle) && !nTitle.contains(norm(cleanTitle(cname)))) score += 3000;
            if (score < bestScore) { bestScore = score; bestId = item.optLong("id", -1); }
        }
        return bestId;
    }

    private static void addNetEaseTranslation(Lyrics.Result out, boolean wantKoSub, JSONObject lyr) {
        if (out != null && wantKoSub) {
            JSONObject tlyr = lyr.optJSONObject("tlyric");
            String tStr = tlyr == null ? "" : tlyr.optString("lyric", "");
            if (hasHangul(tStr)) {
                Result tr = parse(tStr, "");
                if (tr != null && tr.synced) mergeTranslationByTime(out, tr);
            }
        }
    }

    // ---- Provider 3: QQ Music (LRC + native Korean trans track) ----
    private static Result lookupQqMusic(String artist, String origTitle, String clean, long durMs, boolean wantKoSub) {
        try {
            String kw = (artist + " " + clean).trim();
            if (kw.isEmpty()) return null;
            JSONObject s = getObj("https://c.y.qq.com/soso/fcgi-bin/client_search_cp?w=" + Spotify.enc(kw) + "&p=1&n=8&format=json", 5500);
            JSONObject data = s == null ? null : s.optJSONObject("data");
            JSONObject songObj = data == null ? null : data.optJSONObject("song");
            JSONArray list = songObj == null ? null : songObj.optJSONArray("list");
            if (list == null || list.length() == 0) return null;
            String bestMid = null;
            long bestScore = Long.MAX_VALUE;
            String nTitle = norm(clean);
            bestMid = bestQqSong(list, origTitle, durMs, nTitle, bestScore, bestMid);
            if (bestMid == null || bestMid.isEmpty()) return null;
            String lyrUrl = "https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg?songmid=" + Spotify.enc(bestMid) + "&format=json&nobase64=0";
            JSONObject lyr = getObjWithHeader(lyrUrl, "Referer", "https://y.qq.com/", 5500);
            if (lyr == null) return null;
            String b64 = lyr.optString("lyric", "");
            if (b64.isEmpty()) return null;
            String lrcStr = new String(Base64.decode(b64, Base64.DEFAULT), StandardCharsets.UTF_8);
            Result out = parse(lrcStr, "");
            if (out == null) return null;
            out.source = "QQ Music";
            addQqTranslation(wantKoSub, lyr, out);
            return out;
        } catch (Exception ignored) {}
        return null;
    }

    private static String bestQqSong(JSONArray list, String origTitle, long durMs, String nTitle, long bestScore, String bestMid) {
        for (int i = 0; i < list.length(); i++) {
            JSONObject item = list.optJSONObject(i);
            if (item == null) continue;
            String cname = item.optString("songname", "");
            if (isVersionMismatch(origTitle, cname)) continue;
            long dMs = item.optLong("interval", 0) * 1000L;
            long diff = (durMs > 0 && dMs > 0) ? Math.abs(dMs - durMs) : 0;
            if (durMs > 0 && dMs > 0 && diff > 4500) continue;
            long score = diff + i * 150L;
            if (!nTitle.isEmpty() && !norm(cleanTitle(cname)).contains(nTitle) && !nTitle.contains(norm(cleanTitle(cname)))) score += 3000;
            if (score < bestScore) { bestScore = score; bestMid = item.optString("songmid", null); }
        }
        return bestMid;
    }

    private static void addQqTranslation(boolean wantKoSub, JSONObject lyr, Lyrics.Result out) {
        if (wantKoSub) {
            String tb64 = lyr.optString("trans", "");
            if (!tb64.isEmpty()) {
                String tStr = new String(Base64.decode(tb64, Base64.DEFAULT), StandardCharsets.UTF_8);
                if (hasHangul(tStr)) {
                    Result tr = parse(tStr, "");
                    if (tr != null && tr.synced) mergeTranslationByTime(out, tr);
                }
            }
        }
    }

    // ---- Provider 4: Kugou Lyrics (strict duration check) ----
    private static Result lookupKugou(String artist, String title, long durMs) {
        try {
            String kw = (artist.isEmpty() ? title : artist + "-" + title).trim();
            if (kw.isEmpty()) return null;
            String url = "https://krcs.kugou.com/search?ver=1&man=yes&client=mobi&keyword=" + Spotify.enc(kw)
                    + (durMs > 0 ? "&duration=" + durMs : "");
            JSONObject s = getObj(url, 5500);
            JSONArray cands = s == null ? null : s.optJSONArray("candidates");
            if (cands == null || cands.length() == 0) return null;
            JSONObject best = null;
            long bestDiff = Long.MAX_VALUE;
            for (int i = 0; i < cands.length(); i++) {
                JSONObject c = cands.optJSONObject(i);
                if (c == null) continue;
                long d = c.optLong("duration", 0);
                long diff = (durMs > 0 && d > 0) ? Math.abs(d - durMs) : 0;
                if (durMs > 0 && d > 0 && diff > 4500) continue;
                if (diff < bestDiff) { bestDiff = diff; best = c; }
            }
            if (best == null) return null;
            String id = best.optString("id", "");
            String key = best.optString("accesskey", "");
            if (id.isEmpty() || key.isEmpty()) return null;
            JSONObject dl = getObj("https://lyrics.kugou.com/download?ver=1&client=pc&id=" + Spotify.enc(id)
                    + "&accesskey=" + Spotify.enc(key) + "&fmt=lrc&charset=utf8", 5500);
            if (dl == null) return null;
            String b64 = dl.optString("content", "");
            if (b64.isEmpty()) return null;
            String lrcText = new String(Base64.decode(b64, Base64.DEFAULT), StandardCharsets.UTF_8);
            Result r = parse(lrcText, "");
            if (r != null) { r.source = "Kugou"; return r; }
        } catch (Exception ignored) {}
        return null;
    }

    // ---- Provider 5: SimpMusic Lyrics API (community synced LRC) ----
    private static Result lookupSimpMusic(String artist, String origTitle, String clean, long durMs) {
        try {
            String kw = (artist + " " + clean).trim();
            if (kw.isEmpty()) return null;
            String body = getText("https://api-lyrics.simpmusic.org/v1/search?q=" + Spotify.enc(kw), 5500);
            if (body == null) return null;
            JSONArray array = body.trim().startsWith("[") ? new JSONArray(body) : new JSONObject(body).optJSONArray("data");
            if (array == null || array.length() == 0) return null;
            JSONObject best = null;
            long bestScore = Long.MAX_VALUE;
            long durSec = durMs / 1000L;
            String nTitle = norm(clean);
            for (int i = 0; i < array.length(); i++) {
                JSONObject json = array.optJSONObject(i);
                if (json == null) continue;
                String ct = json.optString("songTitle", json.optString("title", ""));
                if (isVersionMismatch(origTitle, ct)) continue;
                long d = json.optLong("durationSeconds", json.optLong("duration", 0));
                if (d > 10000) d /= 1000L;
                long diff = (durSec > 0 && d > 0) ? Math.abs(d - durSec) : 0;
                if (durSec > 0 && d > 0 && diff > 4) continue;
                String sync = json.optString("syncedLyrics", "");
                String plain = json.optString("plainLyrics", "");
                if (sync.isEmpty() && plain.isEmpty()) continue;
                long score = diff * 25 + (sync.isEmpty() ? 200 : 0);
                if (!nTitle.isEmpty() && !norm(cleanTitle(ct)).contains(nTitle) && !nTitle.contains(norm(cleanTitle(ct)))) score += 150;
                if (score < bestScore) { bestScore = score; best = json; }
            }
            if (best == null) return null;
            Result r = parse(best.optString("syncedLyrics", ""), best.optString("plainLyrics", ""));
            if (r != null) r.source = "SimpMusic";
            return r;
        } catch (Exception ignored) {}
        return null;
    }

    // ---- Provider 6: lyrics.ovh (plain text fallback) ----
    private static Result lookupLyricsOvh(String artist, String title) {
        try {
            if (artist.isEmpty() || title.isEmpty()) return null;
            JSONObject o = getObj("https://api.lyrics.ovh/v1/" + Spotify.enc(artist) + "/" + Spotify.enc(title), 5500);
            if (o == null) return null;
            String plain = o.optString("lyrics", "").trim();
            if (plain.isEmpty()) return null;
            Result r = parse("", plain);
            if (r != null) r.source = "lyrics.ovh";
            return r;
        } catch (Exception ignored) {}
        return null;
    }

    // ---- Native Korean translation subtitle helpers (NO machine translation!) ----
    static boolean hasHangul(String s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch >= 0xAC00 && ch <= 0xD7A3) return true;
        }
        return false;
    }

    static boolean needsKoreanTranslation(Result result) {
        if (result == null || result.lines.isEmpty()) return false;
        int letters = 0, hangul = 0;
        for (Line l : result.lines) {
            if (l.text == null) continue;
            for (int i = 0; i < l.text.length(); i++) {
                char ch = l.text.charAt(i);
                if (Character.isLetter(ch)) {
                    letters++;
                    if (ch >= 0xAC00 && ch <= 0xD7A3) hangul++;
                }
            }
        }
        return letters >= 12 && (hangul / (float) letters) < 0.15f;
    }

    private static boolean hasTranslations(Result r) {
        for (Line l : r.lines) if (l.trans != null && !l.trans.isEmpty()) return true;
        return false;
    }

    /**
     * Detects dual-language LRC where a non-Korean lyric line and its human-authored Korean translation
     * share the same timestamp (<= 150ms apart), merging the Korean line into {@code line.trans}.
     */
    static void extractDualKoreanLines(Result result) {
        if (result == null || !result.synced || result.lines.size() < 2) return;
        List<Line> merged = new ArrayList<>(result.lines.size());
        int i = 0;
        while (i < result.lines.size()) {
            Line a = result.lines.get(i);
            if (i + 1 < result.lines.size()) {
                Line b = result.lines.get(i + 1);
                if (Math.abs(b.time - a.time) <= 150L) {
                    boolean aKo = hasHangul(a.text);
                    boolean bKo = hasHangul(b.text);
                    if (!aKo && bKo) {
                        a.trans = b.text;
                        merged.add(a);
                        i += 2;
                        continue;
                    } else if (aKo && !bKo) {
                        b.trans = a.text;
                        merged.add(b);
                        i += 2;
                        continue;
                    }
                }
            }
            merged.add(a);
            i++;
        }
        result.lines.clear();
        result.lines.addAll(merged);
    }

    private static void mergeTranslationByTime(Result target, Result trans) {
        for (Line l : target.lines) {
            Line best = null;
            long bestDiff = 600L;
            for (Line tl : trans.lines) {
                long d = Math.abs(tl.time - l.time);
                if (d < bestDiff) { bestDiff = d; best = tl; }
            }
            if (best != null && best.text != null && !best.text.isEmpty() && !best.text.equals(l.text)) {
                l.trans = best.text;
            }
        }
    }

    // ---- Optional real-time Namuwiki song article lyrics & Korean translation lookup (default OFF; honest app UA) ----
    private static final Pattern HTML_TR = Pattern.compile("(?is)<tr\\b[^>]*>(.*?)</tr>");
    private static final Pattern HTML_TD = Pattern.compile("(?is)<td\\b[^>]*>(.*?)</td>");
    private static final Pattern HTML_DETAILS_LYRICS = Pattern.compile("(?is)<summary\\b[^>]*>[^<]*가사[^<]*</summary>(.*?)</details>");
    private static final Pattern HTML_RUBY_ANNO = Pattern.compile("(?is)<(?:rt|rp)\\b[^>]*>.*?</(?:rt|rp)>");
    private static final Pattern HTML_BREAK = Pattern.compile("(?i)<(?:br\\b[^>]*|/p\\s*|/div\\s*|/li\\s*)>");
    private static final Pattern HTML_TAG = Pattern.compile("<[^>]+>");
    private static final Pattern HTML_SCRIPT_STYLE = Pattern.compile("(?is)<(?:script|style|noscript)\\b[^>]*>.*?</(?:script|style|noscript)>");
    private static final Pattern HTML_ENTITY_NUM = Pattern.compile("&#(x?[0-9a-fA-F]+);");

    static final class NamuMatch {
        final List<String[]> pairs;
        final List<String> plain;
        NamuMatch(List<String[]> pairs, List<String> plain) {
            this.pairs = pairs == null ? new ArrayList<>() : pairs;
            this.plain = plain == null ? new ArrayList<>() : plain;
        }
        boolean hasLyrics() {
            return pairs.size() >= 3 || plain.size() >= 4;
        }
    }

    private static List<String> namuCandidates(String artist, String origTitle, String clean) {
        String base = !clean.isEmpty() ? clean : origTitle;
        List<String> out = new ArrayList<>(6);
        if (base == null || base.isEmpty()) return out;
        if (artist != null && !artist.isEmpty()) {
            // Handle "IVE (아이브)" -> try full artist name and primary/alias tokens
            String a = artist.trim();
            addUnique(out, base + "(" + a + ")");
            int par = a.indexOf('(');
            int parEnd = a.indexOf(')');
            if (par > 0 && parEnd > par) {
                String before = a.substring(0, par).trim();
                String inside = a.substring(par + 1, parEnd).trim();
                if (!before.isEmpty()) addUnique(out, base + "(" + before + ")");
                if (!inside.isEmpty()) addUnique(out, base + "(" + inside + ")");
            }
        }
        addUnique(out, base);
        addUnique(out, base + "(노래)");
        addUnique(out, base + "(곡)");
        if (origTitle != null && !origTitle.isEmpty() && !origTitle.equals(base)) addUnique(out, origTitle);
        return out;
    }

    private static void addUnique(List<String> list, String v) {
        if (v != null && !v.isEmpty() && !list.contains(v)) list.add(v);
    }

    /** Queries Namuwiki public song articles (honest app UA, stops immediately on Cloudflare/challenge pages). */
    private static NamuMatch fetchNamuwiki(String artist, String origTitle, String clean) {
        List<String> candidates = namuCandidates(artist, origTitle, clean);
        int tried = 0;
        for (String doc : candidates) {
            if (tried >= 4) break;
            tried++;
            try {
                String url = "https://namu.wiki/w/" + Spotify.enc(doc).replace("+", "%20");
                String html = getText(url, 5500);
                if (html == null || html.isEmpty()) continue;
                // Respect anti-bot / Cloudflare challenge responses: stop immediately without bypassing.
                if (isNamuChallengePage(html)) return null;
                // 9.5.31: only the song's own article — a bare title often lands on an unrelated article
                // (another song, a film, an astronomy page…) whose text was being shown as "lyrics"
                if (!isNamuSongArticle(html, artist, origTitle, clean)) continue;
                String songTitle = clean.isEmpty() ? origTitle : clean;
                List<String[]> pairs = parseNamuwikiHtml(html, songTitle);
                List<String> plain = parseNamuwikiPlainLines(html, songTitle);
                NamuMatch m = new NamuMatch(pairs, plain);
                if (m.hasLyrics()) return m;
            } catch (Exception ignored) {}
        }
        return null;
    }

    /**
     * Resolves final lyrics with Namuwiki as TOP priority:
     * - If Namuwiki has (original, Korean) pairs:
     *   - When a synced source matches the same song, merges Namuwiki's Korean translations (overwriting other
     *     providers' translations so Namuwiki always wins) while preserving synced timestamps.
     *   - When no synced source matches (or only plain/wrong-song lyrics exist), returns Namuwiki's lyrics directly.
     * - If Namuwiki has plain lyrics (e.g. Korean songs):
     *   - Keeps synced timestamps only when the synced text matches Namuwiki; otherwise returns Namuwiki directly.
     */
    static Result resolveWithNamuPriority(NamuMatch nm, Result other, boolean wantKoSub) {
        if (nm == null || !nm.hasLyrics()) return other;
        Lyrics.Result combined = mergeNamuPairs(nm, other, wantKoSub);
        if (combined != null) return combined;
        Lyrics.Result plainCombined = mergeNamuPlain(nm, other);
        if (plainCombined != null) return plainCombined;
        return other;
    }

    private static Lyrics.Result mergeNamuPairs(Lyrics.NamuMatch nm, Lyrics.Result other, boolean wantKoSub) {
        if (nm.pairs.size() >= 3) {
            if (other != null && other.synced && !other.lines.isEmpty()) {
                int minNeed = Math.max(2, Math.min(other.lines.size(), nm.pairs.size()) / 4);
                String[] before = new String[other.lines.size()];
                for (int i = 0; i < before.length; i++) before[i] = other.lines.get(i).trans;
                int matched = applyNamuwikiPairs(other, nm.pairs);
                if (matched < minNeed) for (int i = 0; i < before.length; i++) other.lines.get(i).trans = before[i];   // wrong page: undo
                if (matched >= minNeed) {
                    other.source = (other.source == null || other.source.isEmpty())
                            ? "Namuwiki" : ("Namuwiki · " + other.source);
                    return other;
                }
                // 9.5.31: synced lyrics exist and Namuwiki's text doesn't match them → Namuwiki found the wrong page
                if (other.lines.size() >= 8) return other;
            }
            Result res = new Result();
            res.synced = false;
            res.source = "Namuwiki";
            for (String[] pair : nm.pairs) {
                res.lines.add(new Line(-1, 0, pair[0], wantKoSub ? pair[1] : null, null));
            }
            return res;
        }
        return null;
    }

    private static Lyrics.Result mergeNamuPlain(Lyrics.NamuMatch match, Lyrics.Result other) {
        if (match.plain.size() >= 4) {
            if (other != null && other.synced && !other.lines.isEmpty()) {
                int minNeed = Math.max(2, Math.min(other.lines.size(), match.plain.size()) / 4);
                if (countPlainOverlap(other, match.plain) >= minNeed) {
                    other.source = (other.source == null || other.source.isEmpty())
                            ? "Namuwiki" : ("Namuwiki · " + other.source);
                    return other;
                }
                if (other.lines.size() >= 8) return other;   // see above
            }
            Result res = new Result();
            res.synced = false;
            res.source = "Namuwiki";
            for (String ln : match.plain) res.lines.add(new Line(-1, ln));
            return res;
        }
        return null;
    }

    private static int countPlainOverlap(Result result, List<String> plain) {
        if (result == null || plain == null || plain.isEmpty()) return 0;
        String[] normPlain = new String[plain.size()];
        for (int i = 0; i < plain.size(); i++) normPlain[i] = norm(plain.get(i));
        int matched = 0;
        for (Line l : result.lines) {
            String nl = norm(l.text);
            if (nl.length() < 2) continue;
            for (String np : normPlain) {
                if (np.length() >= 2 && lineSimilarity(nl, np) >= 0.65f) {
                    matched++;
                    break;
                }
            }
        }
        return matched;
    }

    static boolean isNamuChallengePage(String html) {
        if (html == null || html.isEmpty()) return true;
        String head = html.length() > 4000 ? html.substring(0, 4000).toLowerCase(Locale.ROOT) : html.toLowerCase(Locale.ROOT);
        if (head.contains("just a moment") || head.contains("cf-browser-verification")
                || head.contains("challenge-platform") || head.contains("attention required")) return true;
        return !hasHangul(html);
    }

    static List<String> parseNamuwikiPlainLines(String html, String title) {
        List<String> out = new ArrayList<>();
        if (html == null || html.isEmpty()) return out;
        String body = HTML_SCRIPT_STYLE.matcher(html).replaceAll("");
        NamuRegion reg = namuLyricsRegion(body, title);
        if (reg == null) return out;
        String block = reg.foldout != null ? reg.foldout : (reg.lyricsHeading ? reg.html : null);
        if (block == null) return out;
        List<String> lines = namuBlockLines(block);
        // a foldout that is mostly page chrome isn't lyrics
        if (junkShare(lines) > .3f) return out;
        // a translated song ("original / Korean translation" alternating) is handled as pairs, not as plain lyrics
        if (isTranslationLayout(lines)) return out;
        for (String line : lines) {
            if (line.length() <= 180 && !isMetaLine(line) && !isJunkLine(line)) out.add(line);
        }
        return out;
    }

    /** The foldout's lines in order, without the member colour legend ("ALL 카리나 지젤 윈터 닝닝") at the top. */
    static List<String> namuBlockLines(String block) {
        List<String> lines = splitCellLines(block);
        while (!lines.isEmpty() && isMemberLegend(lines.get(0))) lines.remove(0);
        return lines;
    }

    /** "ALL 카리나 지젤 윈터 닝닝", "카리나 지젤 윈터 닝닝": short name tokens only, the part-colour key of a group song. */
    static boolean isMemberLegend(String line) {
        String t = line.trim();
        String[] tok = t.split("\\s+");
        if (tok.length < 3) return false;
        boolean all = tok[0].equalsIgnoreCase("ALL") || tok[0].equals("전원") || tok[0].equals("모두");
        int names = 0;
        for (String k : tok) {
            if (k.length() > 6) return false;
            if (hasHangul(k) || k.equalsIgnoreCase("ALL")) names++;
        }
        return all || names == tok.length && t.length() <= 40 && !t.matches(".*[,.!?~].*");
    }

    /**
     * Namuwiki writes a foreign song as original line + Korean translation (Japanese: + reading), strictly alternating.
     * A Korean song mixes English and Korean freely — treating its next Korean line as the "translation" of an
     * English line (9.5.30) mangled it: "Look at me go" got "재미 좀 볼" as a translation and Korean lines vanished.
     */
    static boolean isTranslationLayout(List<String> lines) {
        int foreign = 0, followed = 0, hangul = 0, orphan = 0;
        for (int i = 0; i < lines.size(); i++) {
            String l = lines.get(i);
            if (isMetaLine(l) || isJunkLine(l) || !hasLettersStr(l)) continue;
            if (!hasHangul(l)) {
                foreign++;
                if (i + 1 < lines.size() && hasHangul(lines.get(i + 1))) followed++;
            } else {
                hangul++;
                boolean afterForeign = (i >= 1 && !hasHangul(lines.get(i - 1)) && hasLettersStr(lines.get(i - 1)))
                        || (i >= 2 && hasHangul(lines.get(i - 1)) && !hasHangul(lines.get(i - 2)) && hasLettersStr(lines.get(i - 2)));
                if (!afterForeign) orphan++;
            }
        }
        return foreign >= 4 && hangul >= 4 && followed >= foreign * .85f && orphan <= hangul * .15f;
    }

    /** Extracts (original, Korean translation) line pairs from a Namuwiki song article's HTML. */
    static List<String[]> parseNamuwikiHtml(String html) { return parseNamuwikiHtml(html, null); }

    static List<String[]> parseNamuwikiHtml(String html, String title) {
        List<String[]> pairs = new ArrayList<>();
        if (html == null || html.isEmpty()) return pairs;
        String full = HTML_SCRIPT_STYLE.matcher(html).replaceAll("");
        // 9.5.31: never the whole article — the top of the page (infobox, overview, other tracks) isn't lyrics
        NamuRegion reg = namuLyricsRegion(full, title);
        if (reg == null) return pairs;
        String body = reg.html;

        // 1) Modern Namuwiki collapsible "[ 가사 보기 ]" lyrics block (handles both 2-line EN/KO and 3-line JP/pronunciation/KO)
        String lyricsBlock = reg.foldout;
        if (lyricsBlock != null) {
            List<String> bl = namuBlockLines(lyricsBlock);
            // only a real translated layout gives pairs; a Korean song is plain lyrics (parseNamuwikiPlainLines)
            if (junkShare(bl) <= .3f && isTranslationLayout(bl)) extractPairsFromSequentialLines(bl, pairs);
            return pairs;
        }

        // 2) Legacy 2-column / 3-column lyric tables (orig cell + Korean translation cell)
        Matcher trm = HTML_TR.matcher(body);
        readLyricTable(trm, pairs);
        if (pairs.size() >= 2) return pairs;

        // (9.5.31) the old 3rd fallback — pairing any English line with the next Korean line anywhere after the
        // word "가사", or across the WHOLE page when it wasn't found — produced the unrelated "recommendation"-like
        // text. Lyrics now come only from the lyrics foldout or lyric tables.
        return pairs;
    }

    private static void readLyricTable(Matcher trm, List<String[]> pairs) {
        while (trm.find()) {
            String row = trm.group(1);
            List<String> cells = new ArrayList<>();
            Matcher tdm = HTML_TD.matcher(row);
            while (tdm.find()) cells.add(tdm.group(1));
            if (cells.size() < 2) continue;
            List<String> origLines = null, koLines = null;
            for (String cell : cells) {
                List<String> lines = splitCellLines(cell);
                if (lines.isEmpty()) continue;
                boolean ko = majorityHangul(lines);
                if (!ko && origLines == null && hasLetters(lines)) origLines = lines;
                else if (ko && !isMetaCell(lines)) koLines = lines; // keep last Korean cell (translation over pronunciation)
            }
            if (origLines != null && koLines != null) {
                int n = Math.min(origLines.size(), koLines.size());
                if (n > 0 && Math.abs(origLines.size() - koLines.size()) <= Math.max(2, n / 3)) {
                    for (int i = 0; i < n; i++) {
                        String o = origLines.get(i), k = koLines.get(i);
                        if (!hasHangul(o) && hasHangul(k) && !isMetaLine(k) && !isJunkLine(o) && !isJunkLine(k)) {
                            pairs.add(new String[]{o, k});
                        }
                    }
                }
            }
        }
    }

    private static final Pattern HTML_TITLE = Pattern.compile("(?is)<title[^>]*>(.*?)</title>");
    private static final Pattern HTML_HEADING = Pattern.compile("(?is)<h([1-6])\\b[^>]*>(.*?)</h\\1>");

    /** The part of an article that holds the lyrics: a section's HTML and the "[ 가사 보기 ]" foldout in it (if any). */
    static final class NamuRegion {
        final String html, foldout;
        final boolean lyricsHeading;
        NamuRegion(String html, String foldout, boolean lyricsHeading) { this.html = html; this.foldout = foldout; this.lyricsHeading = lyricsHeading; }
    }

    /** "3.1. Supernova[편집]" → "Supernova" */
    static String headingText(String h) {
        String t = decodeHtmlEntities(HTML_TAG.matcher(h).replaceAll(" ")).replace('\u00A0', ' ').trim();
        t = t.replaceAll("^[0-9]+(?:\\.[0-9]+)*\\.?\\s*", "").replaceAll("\\s*\\[?편집\\]?$", "").trim();
        return t;
    }

    private static boolean isLyricsHeading(String name) {
        String n = name.replace(" ", "");
        return n.equals("가사") || n.startsWith("가사") || n.endsWith("가사") || n.equals("Lyrics");
    }

    /**
     * Finds where this song's lyrics are, by the article's section headings — never by scanning the whole page:
     *  1. a "가사" section inside the section named after the song (album articles: "3.1. Supernova" › "가사")
     *  2. a "가사" section ("2. 가사" in a song article)
     *  3. the section named after the song ("2. Shape of You", "3.1. Supernova") — its lyrics foldout
     *  4. no such heading: only when the whole article has exactly one "가사 보기" foldout
     * The section ends at the next heading of the same or a higher level. Inside it, the FIRST lyrics foldout
     * is used (the longest one was sometimes another track's lyrics in an album article).
     */
    static NamuRegion namuLyricsRegion(String body, String title) {
        List<int[]> hs = new ArrayList<>();
        List<String> names = new ArrayList<>();
        Matcher m = HTML_HEADING.matcher(body);
        while (m.find()) { hs.add(new int[]{m.start(), m.end(), Integer.parseInt(m.group(1))}); names.add(headingText(m.group(2))); }
        String nt = title == null ? "" : norm(cleanTitle(title));
        int best = -1, bestScore = 0;
        for (int i = 0; i < hs.size(); i++) {
            int lv = hs.get(i)[2];
            if (lv <= 1) continue;   // the article title
            String name = names.get(i);
            boolean songHead = !nt.isEmpty() && norm(cleanTitle(name)).equals(nt);
            int score = 0;
            if (isLyricsHeading(name)) {
                score = 3;
                // inside the song's own section (nearest enclosing heading)?
                for (int j = i - 1; j >= 0; j--) {
                    if (hs.get(j)[2] < lv) { if (!nt.isEmpty() && norm(cleanTitle(names.get(j))).equals(nt)) score = 5; break; }
                }
            } else if (songHead) score = 2;
            if (score > bestScore) { bestScore = score; best = i; }
        }
        if (best >= 0) {
            int lv = hs.get(best)[2], end = body.length();
            for (int j = best + 1; j < hs.size(); j++) if (hs.get(j)[2] <= lv) { end = hs.get(j)[0]; break; }
            String region = body.substring(hs.get(best)[1], end);
            String fold = firstLyricsFoldout(region);
            if (fold != null || bestScore >= 3) return new NamuRegion(region, fold, bestScore >= 3);
        }
        // no lyrics / song heading: accept only an unambiguous single foldout in the article
        Matcher dm = HTML_DETAILS_LYRICS.matcher(body);
        String only = null;
        int n = 0;
        while (dm.find()) { n++; only = dm.group(1); }
        return n == 1 ? new NamuRegion(only, only, false) : null;
    }

    private static String firstLyricsFoldout(String region) {
        Matcher dm = HTML_DETAILS_LYRICS.matcher(region);
        return dm.find() ? dm.group(1) : null;
    }

    /** Is this Namuwiki page the article about this song by this artist? */
    static boolean isNamuSongArticle(String html, String artist, String origTitle, String clean) {
        if (html == null) return false;
        Matcher tm = HTML_TITLE.matcher(html);
        String title = tm.find() ? decodeHtmlEntities(HTML_TAG.matcher(tm.group(1)).replaceAll("")).trim() : "";
        title = title.replaceAll("\\s*-\\s*나무위키\\s*$", "").trim();
        if (title.isEmpty()) return false;
        String base = title, paren = null;
        int p = title.lastIndexOf('(');
        if (p > 0 && title.endsWith(")")) { base = title.substring(0, p).trim(); paren = title.substring(p + 1, title.length() - 1).trim(); }
        String nb = norm(base), nc = norm(clean), no = norm(origTitle);
        boolean titleOk = !nb.isEmpty() && (nb.equals(nc) || nb.equals(no)
                || (nc.length() >= 3 && (nb.contains(nc) || nc.contains(nb)) && Math.min(nb.length(), nc.length()) * 10 >= Math.max(nb.length(), nc.length()) * 7));
        if (!titleOk) return false;
        String lower = html.toLowerCase(Locale.ROOT);
        List<String> aliases = artistAliases(artist);
        if (paren != null) {
            String np = norm(paren);
            boolean parenOk = np.equals("노래") || np.equals("곡") || np.equals("싱글") || np.startsWith("노래") || np.endsWith("노래") || np.endsWith("곡");
            for (String a : aliases) if (!norm(a).isEmpty() && (np.contains(norm(a)) || norm(a).contains(np))) parenOk = true;
            if (!parenOk) return false;   // e.g. "Supernova(천문학)", "Hype Boy(다른 가수)"
        }
        boolean artistOk = aliases.isEmpty();
        for (String a : aliases) if (a.length() >= 2 && lower.contains(a.toLowerCase(Locale.ROOT))) { artistOk = true; break; }
        if (!artistOk) return false;
        // a song article lists its credits / release
        return html.contains("작사") || html.contains("작곡") || html.contains("수록") || html.contains("발매");
    }

    /** "IVE (아이브)" → ["IVE (아이브)", "IVE", "아이브"] */
    private static List<String> artistAliases(String artist) {
        List<String> out = new ArrayList<>();
        if (artist == null) return out;
        String a = artist.trim();
        if (a.isEmpty()) return out;
        addUnique(out, a);
        int par = a.indexOf('('), end = a.indexOf(')');
        if (par > 0 && end > par) { addUnique(out, a.substring(0, par).trim()); addUnique(out, a.substring(par + 1, end).trim()); }
        return out;
    }

    private static float junkShare(List<String> lines) {
        if (lines == null || lines.isEmpty()) return 1f;
        int j = 0;
        for (String l : lines) if (isJunkLine(l)) j++;
        return j / (float) lines.size();
    }

    /** Text that is page chrome, links or recommendations rather than a lyric line. */
    static boolean isJunkLine(String s) {
        if (s == null) return true;
        String t = s.trim(), l = t.toLowerCase(Locale.ROOT);
        if (t.length() < 2) return true;
        if (l.contains("http") || l.contains("www.") || l.contains(".com") || l.contains("youtube") || l.contains("유튜브")) return true;
        String[] chrome = {"조회수", "구독자", "재생목록", "추천 영상", "추천 문서", "광고", "최근 변경", "최근 토론", "문서로", "편집 요청", "분류:", "틀:", "각주",
                "댓글", "알고리즘", "관련 영상", "다음 동영상", "앨범 정보", "수록곡", "트랙리스트", "뮤직비디오", "ⓒ", "©", "▶", "|", "[편집]"};
        for (String c : chrome) if (t.contains(c)) return true;
        int digits = 0;
        for (int i = 0; i < t.length(); i++) if (Character.isDigit(t.charAt(i))) digits++;
        return digits >= 5 || (t.length() > 3 && digits * 2 > t.length());
    }

    /**
     * Parses sequential Namuwiki lyric lines into (original, Korean translation) pairs.
     * Supports both 2-line blocks (English -> Korean translation) and 3-line Japanese blocks
     * (Japanese original -> Korean phonetic reading -> Korean translation, taking the last Hangul line).
     */
    private static void extractPairsFromSequentialLines(List<String> lines, List<String[]> out) {
        int i = 0;
        while (i < lines.size()) {
            String a = lines.get(i);
            if (a.length() < 2 || a.length() > 180 || hasHangul(a) || !hasLettersStr(a) || isMetaLine(a) || isJunkLine(a)) {
                i++;
                continue;
            }
            // Collect 1..2 immediately following Hangul lines (2 lines = phonetic reading + meaning translation)
            int j = i + 1;
            String bestKo = null;
            while (j < lines.size() && j <= i + 2) {
                String cand = lines.get(j);
                if (cand.length() < 2 || cand.length() > 180 || !hasHangul(cand) || isMetaLine(cand) || isJunkLine(cand)) break;
                bestKo = cand; // overwrite phonetic line with meaning translation line when 2 Korean lines follow
                j++;
            }
            if (bestKo != null) {
                out.add(new String[]{a, bestKo});
                i = j;
            } else {
                i++;
            }
        }
    }

    /** Matches extracted Namuwiki (original, Korean) pairs to synced Result lines and returns match count. */
    static int applyNamuwikiPairs(Result result, List<String[]> pairs) {
        if (result == null || pairs == null || pairs.isEmpty()) return 0;
        String[] normPairs = new String[pairs.size()];
        for (int i = 0; i < pairs.size(); i++) normPairs[i] = norm(pairs.get(i)[0]);
        int matched = 0;
        int cursor = 0;
        for (Line l : result.lines) {
            if (l.text == null || l.text.isEmpty() || hasHangul(l.text)) continue;
            String nl = norm(l.text);
            if (nl.length() < 2) continue;
            int bestIdx = -1;
            float bestScore = 0f;
            for (int i = 0; i < pairs.size(); i++) {
                String np = normPairs[i];
                if (np.length() < 2) continue;
                float sc = lineSimilarity(nl, np);
                // Small locality boost for sequential lines so repeated choruses align naturally
                if (i >= cursor && i <= cursor + 6) sc += 0.08f;
                if (sc > bestScore) { bestScore = sc; bestIdx = i; }
            }
            if (bestIdx >= 0 && bestScore >= 0.65f) {
                l.trans = pairs.get(bestIdx)[1];
                cursor = bestIdx + 1;
                matched++;
            }
        }
        return matched;
    }

    private static float lineSimilarity(String a, String b) {
        if (a.equals(b)) return 1.0f;
        int min = Math.min(a.length(), b.length()), max = Math.max(a.length(), b.length());
        if (min >= 4 && (a.contains(b) || b.contains(a))) return (float) min / max;
        if (a.length() < 2 || b.length() < 2) return 0f;
        Map<String, Integer> bg = new HashMap<>();
        int total = (a.length() - 1) + (b.length() - 1);
        for (int i = 0; i < a.length() - 1; i++) {
            String k = a.substring(i, i + 2);
            Integer c = bg.get(k);
            bg.put(k, c == null ? 1 : c + 1);
        }
        int common = 0;
        for (int i = 0; i < b.length() - 1; i++) {
            String k = b.substring(i, i + 2);
            Integer c = bg.get(k);
            if (c != null && c > 0) { common++; bg.put(k, c - 1); }
        }
        return (2f * common) / total;
    }

    private static List<String> splitCellLines(String html) {
        // Strip <rt>/<rp> furigana annotations BEFORE stripping tags so Japanese kanji stays exact for matching
        String s = HTML_RUBY_ANNO.matcher(html).replaceAll("");
        s = HTML_BREAK.matcher(s).replaceAll("\n");
        s = HTML_TAG.matcher(s).replaceAll("");
        s = decodeHtmlEntities(s);
        List<String> out = new ArrayList<>();
        for (String raw : s.split("\n")) {
            String t = raw.replace('\u00A0', ' ').replaceAll("\\[[0-9]+\\]", "").trim();
            if (!t.isEmpty()) out.add(t);
        }
        return out;
    }

    private static String decodeHtmlEntities(String s) {
        if (s == null || s.indexOf('&') < 0) return s == null ? "" : s;
        String r = s.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'").replace("&nbsp;", " ");
        Matcher m = HTML_ENTITY_NUM.matcher(r);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            try {
                String g = m.group(1);
                int cp = g.startsWith("x") || g.startsWith("X") ? Integer.parseInt(g.substring(1), 16) : Integer.parseInt(g);
                m.appendReplacement(sb, Matcher.quoteReplacement(new String(Character.toChars(cp))));
            } catch (Exception e) {
                m.appendReplacement(sb, "");
            }
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static boolean majorityHangul(List<String> lines) {
        int ko = 0;
        for (String s : lines) if (hasHangul(s)) ko++;
        return ko * 2 >= lines.size();
    }

    private static boolean hasLetters(List<String> lines) {
        for (String s : lines) if (hasLettersStr(s)) return true;
        return false;
    }

    private static boolean hasLettersStr(String s) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) if (Character.isLetter(s.charAt(i))) n++;
        return n >= 2;
    }

    private static boolean isMetaCell(List<String> lines) {
        return lines.size() == 1 && isMetaLine(lines.get(0));
    }

    private static boolean isMetaLine(String s) {
        if (s == null) return true;
        String t = s.trim();
        return t.startsWith("작사") || t.startsWith("작곡") || t.startsWith("편곡")
                || t.startsWith("가수") || t.startsWith("발매") || t.startsWith("수록")
                || t.startsWith("번역") || t.startsWith("출처") || t.startsWith("원문")
                || t.startsWith("해석") || t.startsWith("편집") || t.startsWith("분류:");
    }

    static String cleanTitle(String s) {
        if (s == null) return "";
        String r = s.replaceAll("(?i)\\s*[(\\[](feat\\.?|ft\\.?|with|prod\\.?|ver\\.?|version|remaster|live|ost|from\\s)[^)\\]]*[)\\]]", "");
        r = r.replaceAll("(?i)\\s+-\\s+.*(remaster|version|edit|live|mix|mono|stereo|ver\\.).*$", "");
        return r.trim().isEmpty() ? s : r.trim();
    }

    static boolean isAllowedCustomNamuUrl(String raw) {
        if (raw == null || raw.length() > 512) return false;
        try {
            java.net.URI u = java.net.URI.create(raw.trim());
            if (!"https".equalsIgnoreCase(u.getScheme()) || u.getUserInfo() != null) return false;
            String h = u.getHost();
            if (h == null || h.isEmpty()) return false;
            String host = h.toLowerCase(Locale.US);
            return "namu.wiki".equals(host) || host.endsWith(".namu.wiki");
        } catch (Throwable ignored) {
            return false;
        }
    }

    static String getText(String url, int timeout) throws Exception {
        return getTextWithHeader(url, null, null, timeout, false);
    }

    private static String getTextWithHeader(String url, String hKey, String hVal, int timeout) throws Exception {
        return getTextWithHeader(url, hKey, hVal, timeout, false);
    }

    private static String getTextWithHeader(String url, String hKey, String hVal, int timeout, boolean requireNamuHost) throws Exception {
        String cur = url;
        for (int hop = 0; hop <= 3; hop++) {
            java.net.URI u = java.net.URI.create(cur);
            if (!"https".equalsIgnoreCase(u.getScheme()) || u.getUserInfo() != null) throw new SecurityException("HTTPS only");
            if (requireNamuHost && !isAllowedCustomNamuUrl(cur)) throw new SecurityException("Disallowed host");
            HttpURLConnection h = (HttpURLConnection) new URL(cur).openConnection();
            h.setInstanceFollowRedirects(false);
            h.setConnectTimeout(4500);
            h.setReadTimeout(timeout);
            h.setRequestProperty("User-Agent", "Prism/9.5 (Android)");
            if (hKey != null && hVal != null) h.setRequestProperty(hKey, hVal);
            try {
                int code = h.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = h.getHeaderField("Location");
                    if (loc == null || loc.isEmpty()) return null;
                    cur = new URL(new URL(cur), loc).toString();
                    continue;
                }
                if (code != 200) return null;
                try (java.io.InputStream in = h.getInputStream()) {
                    java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[16384];
                    int n, total = 0;
                    while ((n = in.read(buf)) > 0) {
                        total += n;
                        if (total > 4 * 1024 * 1024) throw new java.io.IOException("Response too large");
                        bos.write(buf, 0, n);
                    }
                    return new String(bos.toByteArray(), StandardCharsets.UTF_8);
                }
            } finally { h.disconnect(); }
        }
        return null;
    }

    private static JSONObject getObj(String url, int timeout) throws Exception {
        String s = getText(url, timeout);
        return s == null ? null : new JSONObject(s);
    }

    private static JSONObject getObjWithHeader(String url, String hKey, String hVal, int timeout) throws Exception {
        String s = getTextWithHeader(url, hKey, hVal, timeout);
        return s == null ? null : new JSONObject(s);
    }

    // ---- disk cache (v5: Namuwiki top-priority lyrics + native translation tracks) ----
    /** B1A2: keep fetched lyrics in app storage (not the system cache) and show them at once next time. */
    static final String PREF_KEEP = "lyrics_keep";
    static final String KEEP_DIR = "lyrics_saved";

    static boolean keepEnabled(Context c) {
        Context ctx = c != null ? c : Img.appContext;
        return ctx == null || MainActivity.prefs(ctx).getBoolean(PREF_KEEP, true);
    }

    private static File file(String id) {
        if (Img.appContext == null) return null;
        File d = keepEnabled(Img.appContext) ? new File(Img.appContext.getFilesDir(), KEEP_DIR)
                : new File(Img.appContext.getCacheDir(), "lyrics_v7");
        d.mkdirs();
        return new File(d, Integer.toHexString(id.hashCode()) + "_" + id.length() + ".json");
    }

    /** Both places a song's lyrics may sit (saved + system cache), for reading and forgetting. */
    private static File[] files(String id) {
        if (Img.appContext == null) return new File[0];
        String n = Integer.toHexString(id.hashCode()) + "_" + id.length() + ".json";
        return new File[]{new File(new File(Img.appContext.getFilesDir(), KEEP_DIR), n),
                new File(new File(Img.appContext.getCacheDir(), "lyrics_v7"), n)};
    }

    /**
     * Main thread, B1A2: saved lyrics (or the user's own local lyrics) straight from storage, so the pane / strip
     * show them without a loading state. Null when nothing is saved for this song.
     */
    static Result savedNow(Player.Track track) {
        if (track == null || track.id == null || Img.appContext == null || !keepEnabled(Img.appContext)) return null;
        synchronized (CACHE) { Result c = CACHE.get(track.id); if (c != null) return c; }
        if (PENDING.containsKey(track.id)) return null;
        Result r = null;
        try { r = readLocalResult(Img.appContext, track); } catch (Throwable ignored) {}
        if (r == null) {
            r = readDisk(track.id);
            if (r != null && !wantNativeKorean(Img.appContext) && r.transEngine == null) for (Line l : r.lines) l.trans = null;
        }
        if (r != null) synchronized (CACHE) { CACHE.put(track.id, r); MISSING.remove(track.id); }
        return r;
    }

    private static Result readDisk(String id) {
        try {
            File f = null;
            for (File cand : files(id)) if (cand.exists()) { f = cand; break; }
            if (f == null) return null;
            JSONObject json = new JSONObject(new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            if (!id.equals(json.optString("id"))) return null;
            Result result = new Result();
            result.synced = json.optBoolean("synced", false);
            result.source = json.optString("src", "");
            String te = json.optString("te", "");
            result.transEngine = te.isEmpty() ? null : te;
            JSONArray la = json.optJSONArray("lines");
            if (la == null) return null;
            for (int i = 0; i < la.length(); i++) {
                JSONObject lo = la.getJSONObject(i);
                List<Word> words = null;
                JSONArray wa = lo.optJSONArray("w");
                if (wa != null && wa.length() > 0) {
                    words = new ArrayList<>(wa.length());
                    for (int j = 0; j < wa.length(); j++) {
                        JSONObject wo = wa.getJSONObject(j);
                        words.add(new Word(wo.optLong("s"), wo.optLong("d"), wo.optString("t")));
                    }
                }
                String tr = lo.optString("tr", null);
                Line ln = new Line(lo.optLong("t"), lo.optLong("e"), lo.optString("x"), (tr == null || tr.isEmpty()) ? null : tr, words);
                String ro = lo.optString("ro", "");
                if (!ro.isEmpty()) ln.roman = ro;
                result.lines.add(ln);
            }
            return result.lines.isEmpty() ? null : result;
        } catch (Exception e) { return null; }
    }

    private static void writeDisk(String id, Result result) {
        try {
            File f = file(id);
            if (f == null) return;
            JSONArray la = new JSONArray();
            for (Line l : result.lines) {
                JSONObject lo = new JSONObject().put("t", l.time).put("e", l.endTime).put("x", l.text);
                if (l.trans != null && !l.trans.isEmpty()) lo.put("tr", l.trans);
                if (l.roman != null && !l.roman.isEmpty()) lo.put("ro", l.roman);
                if (l.words != null && !l.words.isEmpty()) {
                    JSONArray wa = new JSONArray();
                    for (Word w : l.words) wa.put(new JSONObject().put("s", w.start).put("d", w.duration).put("t", w.text));
                    lo.put("w", wa);
                }
                la.put(lo);
            }
            JSONObject o = new JSONObject().put("id", id).put("synced", result.synced).put("src", result.source).put("lines", la);
            if (result.transEngine != null) o.put("te", result.transEngine);
            java.nio.file.Files.write(f.toPath(), o.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {}
    }

    /** Estimates natural vocal duration for a sung lyric line so instrumental interludes never drag out the fill. */
    static long estimateVocalDurationMs(String text) {
        if (text == null || text.trim().isEmpty()) return 1800L;
        String s = text.trim();
        int cjk = 0, other = 0;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (Character.isWhitespace(ch)) continue;
            if ((ch >= 0xAC00 && ch <= 0xD7A3) || (ch >= 0x3040 && ch <= 0x30FF) || (ch >= 0x4E00 && ch <= 0x9FFF)) cjk++;
            else other++;
        }
        long est = 1050L + cjk * 240L + other * 95L;
        return Math.max(2000L, Math.min(6800L, est));
    }

    static Result finalizeEndTimes(Result result, long trackDurationMs) {
        if (result == null || !result.synced || result.lines.isEmpty()) return result;
        // Pass 1: collapse explicit blank/interlude timestamp lines (e.g. "[01:24.00] ") into the previous line's endTime!
        List<Line> cleaned = new ArrayList<>(result.lines.size());
        for (int i = 0; i < result.lines.size(); i++) {
            Line cur = result.lines.get(i);
            String txt = cur.text == null ? "" : cur.text.trim();
            boolean isBlankMarker = txt.isEmpty() || "♪".equals(txt) || "🎵".equals(txt) || "...".equals(txt) || "…".equals(txt);
            if (isBlankMarker && !cleaned.isEmpty()) {
                Line prev = cleaned.get(cleaned.size() - 1);
                if (!prev.explicitEnd && cur.time > prev.time + 300L) {
                    prev.endTime = cur.time;
                    prev.explicitEnd = true;
                }
                continue;
            }
            cleaned.add(cur);
        }
        if (!cleaned.isEmpty()) {
            result.lines.clear();
            result.lines.addAll(cleaned);
        }

        // Pass 2: assign vocal endTimes; cap across long instrumental interludes so live fill finishes cleanly on tempo!
        assignEndTimes(result, trackDurationMs);
        return result;
    }

    private static void assignEndTimes(Lyrics.Result result, long trackDurationMs) {
        for (int i = 0; i < result.lines.size(); i++) {
            Line cur = result.lines.get(i);
            long next = (i + 1 < result.lines.size()) ? result.lines.get(i + 1).time : -1L;
            if (cur.words != null && !cur.words.isEmpty()) {
                Word last = cur.words.get(cur.words.size() - 1);
                long wEnd = last.start + last.duration;
                if (wEnd > cur.time) {
                    cur.endTime = next > cur.time ? Math.min(wEnd, next) : wEnd;
                    cur.explicitEnd = true;
                    continue;
                }
            }
            if (cur.explicitEnd && cur.endTime > cur.time) {
                if (next > cur.time && cur.endTime > next) cur.endTime = next;
                continue;
            }
            long est = estimateVocalDurationMs(cur.text);
            if (next > cur.time) {
                long gap = next - cur.time;
                // If there is a clear instrumental interlude (> est + 2.2s), end vocal fill at cur.time + est!
                if (gap > est + 2200L) {
                    cur.endTime = cur.time + est;
                } else {
                    cur.endTime = next;
                }
            } else {
                long tail = trackDurationMs > cur.time ? Math.min(cur.time + Math.max(est, 4800L), trackDurationMs) : cur.time + est;
                cur.endTime = Math.max(cur.time + 1800L, tail);
            }
        }
    }

    static Result parseYrc(String yrc) {
        if (yrc == null || yrc.isEmpty()) return null;
        Result result = new Result();
        for (String raw : yrc.split("\n")) {
            String trimmed = raw.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("{")) continue;
            Matcher lm = YRC_LINE.matcher(trimmed);
            if (!lm.matches()) continue;
            long start = Long.parseLong(lm.group(1));
            long dur = Long.parseLong(lm.group(2));
            String body = lm.group(3);
            Matcher wm = YRC_WORD.matcher(body);
            List<Word> words = new ArrayList<>();
            StringBuilder full = new StringBuilder();
            while (wm.find()) {
                long ws = Long.parseLong(wm.group(1));
                long wd = Long.parseLong(wm.group(2));
                String wt = wm.group(3);
                if (wt == null || wt.isEmpty()) continue;
                words.add(new Word(ws, wd, wt));
                full.append(wt);
            }
            String text = full.toString().trim();
            if (!text.isEmpty()) result.lines.add(new Line(start, start + Math.max(1L, dur), text, words.isEmpty() ? null : words));
        }
        result.lines.sort((a, b) -> Long.compare(a.time, b.time));
        result.synced = !result.lines.isEmpty();
        return result.synced ? result : null;
    }

    /** Parses standard LRC (including [offset:±ms] tag!), Enhanced LRC, and plain text fallback. */
    static Result parse(String synced, String plain) {
        Result result = new Result();
        if (synced != null && !synced.isEmpty() && !"null".equals(synced)) {
            long offsetMs = 0L;
            Matcher om = OFFSET_TAG.matcher(synced);
            if (om.find()) {
                try { offsetMs = Long.parseLong(om.group(1)); } catch (Exception ignored) {}
            }
            for (String raw : synced.split("\n")) {
                Matcher m = TAG.matcher(raw);
                List<Long> times = new ArrayList<>();
                int end = 0;
                while (m.find()) {
                    long ms = Math.max(0L, parseTagMs(m.group(1), m.group(2), m.group(3)) - offsetMs);
                    times.add(ms);
                    end = m.end();
                }
                if (times.isEmpty()) continue;
                String body = raw.substring(end).trim();
                List<Word> words = parseEnhancedWords(body, offsetMs);
                String text = words != null ? joinWords(words) : body;
                for (long tm : times) result.lines.add(new Line(tm, 0, text, words));
            }
            result.lines.sort((a, b) -> Long.compare(a.time, b.time));
            result.synced = !result.lines.isEmpty();
        }
        if (result.lines.isEmpty() && plain != null && !plain.isEmpty() && !"null".equals(plain)) {
            for (String s : plain.split("\n")) {
                String t = s.trim();
                if (!t.isEmpty()) result.lines.add(new Line(-1, t));
            }
        }
        return result.lines.isEmpty() ? null : result;
    }

    private static long parseTagMs(String min, String sec, String frac) {
        long ms = Long.parseLong(min) * 60000L + Long.parseLong(sec) * 1000L;
        if (frac != null) {
            ms += frac.length() == 2 ? Long.parseLong(frac) * 10L
                    : (frac.length() == 1 ? Long.parseLong(frac) * 100L : Long.parseLong(frac.substring(0, 3)));
        }
        return ms;
    }

    private static List<Word> parseEnhancedWords(String body, long offsetMs) {
        if (!body.contains("<")) return null;
        Matcher wm = ELRC_WORD.matcher(body);
        List<Long> starts = new ArrayList<>();
        List<String> texts = new ArrayList<>();
        while (wm.find()) {
            starts.add(Math.max(0L, parseTagMs(wm.group(1), wm.group(2), wm.group(3)) - offsetMs));
            texts.add(wm.group(4));
        }
        if (starts.isEmpty()) return null;
        List<Word> out = new ArrayList<>(starts.size());
        for (int i = 0; i < starts.size(); i++) {
            long s = starts.get(i);
            long d = i + 1 < starts.size() ? Math.max(80L, starts.get(i + 1) - s) : 500L;
            out.add(new Word(s, d, texts.get(i)));
        }
        return out;
    }

    private static String joinWords(List<Word> words) {
        StringBuilder sb = new StringBuilder();
        for (Word w : words) sb.append(w.text);
        return sb.toString().trim();
    }

    // ---- Per-Track Local Lyrics Storage & Template Importer (9.5 A1A6) ----
    static final class TemplateResult {
        final boolean ok;
        final String rawText, providerLabel, error;
        final int lineCount;
        final boolean synced, hasTrans;

        TemplateResult(boolean ok, String rawText, String providerLabel, int lineCount, boolean synced, boolean hasTrans, String error) {
            this.ok = ok;
            this.rawText = rawText == null ? "" : rawText;
            this.providerLabel = providerLabel == null ? "" : providerLabel;
            this.lineCount = lineCount;
            this.synced = synced;
            this.hasTrans = hasTrans;
            this.error = error == null ? "" : error;
        }
    }

    /** Lyrics the user wrote or picked for a song. */
    static final String LOCAL_DIR = "local_lyrics";

    // ---------------------------------------------------------------- backup
    /** The file name of a song's own lyrics. */
    static String ownName(String id) { return sha256Hex("id:" + id.trim()) + ".json"; }

    /** The user's own lyrics from a backup, unless this phone has newer ones. */
    static void restoreOwn(Context c, String name, File f, Backup.Songs songs) throws java.io.IOException {
        JSONObject o = readJson(f);
        if (o == null) return;
        Player.Track t = songs.owner(name);
        if (t != null) name = ownName(t.id);
        else if (songs.knew(name)) {
            // an on-device song that is not here: found by title and artist if it arrives later
            Player.Track later = new Player.Track();
            later.name = o.optString("title");
            later.artist = o.optString("artist");
            List<String> meta = localTrackKeys(later);
            if (meta.isEmpty()) return;
            name = sha256Hex(meta.get(0)) + ".json";
        }
        File out = new File(localLyricsDir(c), name);
        JSONObject mine = out.exists() ? readJson(out) : null;
        if (mine == null || mine.optLong("updatedAt") < o.optLong("updatedAt")) Backup.move(f, out);
    }

    /** Lyrics that were found online before the backup. */
    static void restoreSaved(Context c, File f, Backup.Songs songs) throws java.io.IOException {
        JSONObject o = readJson(f);
        String id = o == null ? "" : o.optString("id");
        if (id.isEmpty()) return;
        if (Backup.isLocalId(id)) {
            Player.Track t = songs.here.get(id);
            if (t == null) return;
            id = t.id;
            try { o.put("id", id); } catch (org.json.JSONException impossible) { return; }
            java.nio.file.Files.write(f.toPath(), o.toString().getBytes(StandardCharsets.UTF_8));
        }
        File out = new File(new File(c.getFilesDir(), KEEP_DIR), Integer.toHexString(id.hashCode()) + "_" + id.length() + ".json");
        if (!out.exists()) Backup.move(f, out);
    }

    private static JSONObject readJson(File f) {
        try { return new JSONObject(new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8)); }
        catch (Exception unreadable) { return null; }
    }

    static void restored() {
        synchronized (CACHE) {
            CACHE.clear();
            MISSING.clear();
            generation++;
        }
    }

    private static File localLyricsDir(Context ctx) {
        if (ctx == null) ctx = Img.appContext;
        if (ctx == null) return null;
        File d = new File(ctx.getFilesDir(), LOCAL_DIR);
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private static String sha256Hex(String input) {
        try {
            byte[] dig = java.security.MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(dig.length * 2);
            for (byte b : dig) sb.append(String.format(Locale.US, "%02x", b & 0xff));
            return sb.toString();
        } catch (Throwable t) {
            return Integer.toHexString(input.hashCode());
        }
    }

    private static List<String> localTrackKeys(Player.Track t) {
        List<String> keys = new ArrayList<>(2);
        if (t == null) return keys;
        if (t.id != null && !t.id.trim().isEmpty()) keys.add("id:" + t.id.trim());
        String a = norm(primaryArtist(t.artist));
        String nm = norm(cleanTitle(t.name));
        if (!nm.isEmpty()) keys.add("meta:" + a + "|" + nm);
        return keys;
    }

    private static File localLyricsFile(Context ctx, String key) {
        File d = localLyricsDir(ctx);
        if (d == null || key == null || key.isEmpty()) return null;
        return new File(d, sha256Hex(key) + ".json");
    }

    static boolean hasLocalLyrics(Context ctx, Player.Track t) {
        for (String k : localTrackKeys(t)) {
            File f = localLyricsFile(ctx, k);
            if (f != null && f.exists()) return true;
        }
        return false;
    }

    static String readLocalRaw(Context ctx, Player.Track track) {
        for (String k : localTrackKeys(track)) {
            File f = localLyricsFile(ctx, k);
            if (f == null || !f.exists()) continue;
            try {
                JSONObject o = new JSONObject(new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
                String raw = o.optString("raw", "");
                if (!raw.trim().isEmpty()) {
                    synchronized (EDITED_WORDS) { EDITED_WORDS.putAll(wordsFromJson(o.optJSONArray("words"))); }
                    return raw;
                }
            } catch (Throwable ignored) {}
        }
        return "";
    }

    static Result readLocalResult(Context ctx, Player.Track track) {
        for (String k : localTrackKeys(track)) {
            File f = localLyricsFile(ctx, k);
            if (f == null || !f.exists()) continue;
            try {
                JSONObject o = new JSONObject(new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
                String raw = o.optString("raw", "");
                String src = o.optString("src", "로컬 가사");
                Result r = parseCustomText(raw, src);
                if (r == null || r.lines.isEmpty()) continue;
                restoreWords(r, wordsFromJson(o.optJSONArray("words")));
                return finalizeEndTimes(r, track == null ? 0L : track.duration);
            } catch (Throwable ignored) {}
        }
        return null;
    }

    static boolean saveLocalLyrics(Context ctx, Player.Track track, String rawText, String sourceLabel) {
        if (ctx == null) ctx = Img.appContext;
        if (ctx == null || track == null) return false;
        String cleanRaw = rawText == null ? "" : rawText.replace("\r\n", "\n").trim();
        Result parsed = parseCustomText(cleanRaw, sourceLabel);
        if (parsed == null || parsed.lines.isEmpty()) return false;
        JSONArray words;
        synchronized (EDITED_WORDS) { words = restoreWords(parsed, EDITED_WORDS); }
        List<String> keys = localTrackKeys(track);
        if (keys.isEmpty()) return false;
        String src = (sourceLabel == null || sourceLabel.trim().isEmpty()) ? "로컬 가사" : sourceLabel.trim();
        try {
            File f = localLyricsFile(ctx, keys.get(0));
            if (f == null) return false;
            JSONObject json = new JSONObject()
                    .put("raw", cleanRaw)
                    .put("src", src)
                    .put("title", track.name == null ? "" : track.name)
                    .put("artist", track.artist == null ? "" : track.artist)
                    .put("updatedAt", System.currentTimeMillis());
            if (words.length() > 0) json.put("words", words);
            java.nio.file.Files.write(f.toPath(), json.toString().getBytes(StandardCharsets.UTF_8));
            synchronized (CACHE) {
                MISSING.remove(track.id);
                CACHE.put(track.id, finalizeEndTimes(parsed, track.duration));
                generation++;
            }
            settingsChanged();
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static boolean deleteLocalLyrics(Context ctx, Player.Track track) {
        if (ctx == null) ctx = Img.appContext;
        if (ctx == null || track == null) return false;
        boolean removed = false;
        for (String k : localTrackKeys(track)) {
            File f = localLyricsFile(ctx, k);
            if (f != null && f.exists() && f.delete()) removed = true;
        }
        synchronized (CACHE) {
            CACHE.remove(track.id);
            MISSING.remove(track.id);
            generation++;
        }
        settingsChanged();
        return removed;
    }

    /**
     * The editor shows plain timed lines. Word timing of the lyrics it was filled with is remembered here and given
     * back, on saving, to every line whose time and text were left alone. Key: {@link #wordKey}.
     */
    private static final Map<String, List<Word>> EDITED_WORDS = new java.util.LinkedHashMap<String, List<Word>>() {
        @Override protected boolean removeEldestEntry(Map.Entry<String, List<Word>> e) { return size() > 3000; }
    };

    private static String wordKey(long timeMs, String text) { return timeMs / 10L + "|" + text.trim(); }

    /** Puts the known words back on the lines that still match and returns those lines' words for the saved file. */
    private static JSONArray restoreWords(Result result, Map<String, List<Word>> known) {
        JSONArray restored = new JSONArray();
        for (int i = 0; i < result.lines.size(); i++) {
            Line l = result.lines.get(i);
            List<Word> words = l.words != null || l.time < 0 ? null : known.get(wordKey(l.time, l.text));
            if (words == null) continue;
            result.lines.set(i, new Line(l.time, l.endTime, l.text, l.trans, words));
            JSONArray row = new JSONArray().put(wordKey(l.time, l.text));
            for (Word w : words) row.put(w.start).put(w.duration).put(w.text);
            restored.put(row);
        }
        return restored;
    }

    private static Map<String, List<Word>> wordsFromJson(JSONArray rows) {
        Map<String, List<Word>> out = new HashMap<>();
        for (int i = 0; rows != null && i < rows.length(); i++) {
            JSONArray row = rows.optJSONArray(i);
            if (row == null) continue;
            List<Word> words = new ArrayList<>();
            for (int k = 1; k + 2 < row.length(); k += 3) words.add(new Word(row.optLong(k), row.optLong(k + 1), row.optString(k + 2)));
            if (!words.isEmpty()) out.put(row.optString(0), words);
        }
        return out;
    }

    /** Parses user-authored LRC or plain lyrics (supports optional "original || translation" per line). */
    static Result parseCustomText(String raw, String sourceLabel) {
        if (raw == null || raw.trim().isEmpty()) return null;
        String normRaw = raw.replace("\r\n", "\n");
        Result result = new Result();
        result.source = (sourceLabel == null || sourceLabel.trim().isEmpty()) ? "로컬 가사" : sourceLabel.trim();

        boolean hasTimestamp = false;
        for (String line : normRaw.split("\n")) {
            if (TAG.matcher(line).find()) { hasTimestamp = true; break; }
        }
        if (hasTimestamp) {
            parseTimedRows(normRaw, result);
        }
        parsePlainRows(result, normRaw);
        return result.lines.isEmpty() ? null : result;
    }

    private static void parseTimedRows(String normRaw, Lyrics.Result result) {
        long offsetMs = 0L;
        Matcher om = OFFSET_TAG.matcher(normRaw);
        if (om.find()) {
            try { offsetMs = Long.parseLong(om.group(1)); } catch (Exception ignored) {}
        }
        for (String row : normRaw.split("\n")) {
            Matcher m = TAG.matcher(row);
            List<Long> times = new ArrayList<>();
            int end = 0;
            while (m.find()) {
                times.add(Math.max(0L, parseTagMs(m.group(1), m.group(2), m.group(3)) - offsetMs));
                end = m.end();
            }
            if (times.isEmpty()) continue;
            String body = row.substring(end).trim();
            if (body.isEmpty()) continue;
            String orig = body;
            String trans = null;
            int sep = body.indexOf(" || ");
            if (sep > 0) {
                orig = body.substring(0, sep).trim();
                trans = body.substring(sep + 4).trim();
                if (trans.isEmpty()) trans = null;
            }
            List<Word> words = trans == null ? parseEnhancedWords(orig, offsetMs) : null;
            String txt = words != null ? joinWords(words) : orig;
            for (long tm : times) result.lines.add(new Line(tm, 0, txt, trans, words));
        }
        result.lines.sort((a, b) -> Long.compare(a.time, b.time));
        result.synced = !result.lines.isEmpty();
        if (result.synced) extractDualKoreanLines(result);
    }

    private static void parsePlainRows(Lyrics.Result result, String normRaw) {
        if (result.lines.isEmpty()) {
            result.synced = false;
            for (String row : normRaw.split("\n")) {
                String s = row.trim();
                if (s.isEmpty()) continue;
                int sep = s.indexOf(" || ");
                if (sep > 0) {
                    String o = s.substring(0, sep).trim();
                    String tr = s.substring(sep + 4).trim();
                    if (!o.isEmpty()) result.lines.add(new Line(-1, 0, o, tr.isEmpty() ? null : tr, null));
                } else {
                    result.lines.add(new Line(-1, s));
                }
            }
        }
    }

    static String serializeEditable(Result result) {
        if (result == null || result.lines.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (Line l : result.lines) {
            if (l.text == null || l.text.trim().isEmpty()) continue;
            if (result.synced && l.time >= 0) {
                long ms = l.time;
                long min = ms / 60000L;
                long sec = (ms % 60000L) / 1000L;
                long cs = (ms % 1000L) / 10L;
                sb.append(String.format(Locale.US, "[%02d:%02d.%02d]", min, sec, cs));
                if (l.words != null && !l.words.isEmpty()) synchronized (EDITED_WORDS) { EDITED_WORDS.put(wordKey(ms, l.text), l.words); }
            }
            sb.append(l.text.trim());
            if (l.trans != null && !l.trans.trim().isEmpty()) {
                sb.append(" || ").append(l.trans.trim());
            }
            sb.append('\n');
        }
        return sb.toString().trim();
    }

    private static final Pattern NAMU_VISIBLE_HEADING = Pattern.compile("^(\\d+(?:\\.\\d+)*)\\.\\s*(.+?)\\s*(?:\\[편집\\])?$");

    /**
     * Original/Korean pairs from a Namuwiki article's visible text (WebView innerText): the lines of its "가사"
     * section, up to the next heading of the same or a higher level or the footnotes. Covers lyric tables that
     * {@link #parseNamuwikiHtml} skips (one cell holding original / reading / translation lines).
     */
    static List<String[]> namuPairsFromVisibleText(String text) {
        List<String[]> best = new ArrayList<>();
        if (text == null || text.isEmpty()) return best;
        // headings can come out as "3." and "가사" on separate lines: join a bare number with the next line
        List<String> rows = new ArrayList<>();
        String pendingNum = null;
        for (String raw : text.replace('\u00A0', ' ').split("\\r?\\n")) {
            String l = raw.trim();
            if (l.isEmpty() || l.equals("[편집]")) continue;
            if (l.matches("^\\d+(?:\\.\\d+)*\\.$")) { pendingNum = l; continue; }
            if (pendingNum != null) { l = pendingNum + " " + l; pendingNum = null; }
            rows.add(l);
        }
        // every "가사" section is a candidate (the table of contents lists one too): keep the one with most pairs
        List<String> lines = null;
        int level = 0;
        for (int i = 0; i <= rows.size(); i++) {
            String l = i < rows.size() ? rows.get(i) : null;
            Matcher hm = l == null ? null : NAMU_VISIBLE_HEADING.matcher(l);
            boolean heading = hm != null && hm.matches() && hm.group(2).length() <= 60;
            int depth = heading ? hm.group(1).split("\\.").length : 0;
            boolean footnote = l != null && l.matches("^\\[\\d+\\]\\s.*");
            if (lines != null && (l == null || footnote || (heading && depth <= level))) {
                List<String[]> got = new ArrayList<>();
                extractPairsFromSequentialLines(lines, got);
                if (got.size() > best.size()) best = got;
                lines = null;
            }
            if (l == null) break;
            if (heading && isLyricsHeading(hm.group(2))) { lines = new ArrayList<>(); level = depth; continue; }
            if (lines != null && !footnote) lines.add(l.replaceAll("(?:\\[\\d+\\])+$", "").trim());
        }
        return best;
    }

    /**
     * Lyrics from a Namuwiki page the user opened in the in-app browser. When the editor already holds synced
     * lyrics, Namuwiki's Korean lines are put on the matching synced lines (timestamps kept); otherwise the page's
     * lyrics become the template, like a normal Namuwiki fetch.
     */
    static void importNamuPage(String pageTitle, String visibleText, String html, String editorText,
                               Consumer<TemplateResult> cb) {
        POOL.execute(() -> {
            TemplateResult out;
            try {
                String title = pageTitle == null ? "" : pageTitle.replaceAll("\\s*-\\s*나무위키\\s*$", "").trim();
                List<String[]> pairs = parseNamuwikiHtml(html, title);
                if (pairs.size() < 3) {
                    List<String[]> vis = namuPairsFromVisibleText(visibleText);
                    if (vis.size() > pairs.size()) pairs = vis;
                }
                Result cur = parseCustomText(editorText == null ? "" : editorText, "로컬");
                int[] counts = null;
                String merged = null;
                if (pairs.size() >= 3 && cur != null && cur.synced && !cur.lines.isEmpty()) {
                    int matched = applyNamuwikiPairs(cur, pairs);
                    if (matched > 0) { merged = serializeEditable(cur); counts = new int[]{matched, cur.lines.size()}; }
                }
                if (merged != null) {
                    out = new TemplateResult(true, merged, "나무위키", counts[1], true, true, "merged:" + counts[0]);
                } else {
                    NamuMatch nm = new NamuMatch(pairs, parseNamuwikiPlainLines(html, title));
                    if (nm.hasLyrics()) {
                        int lc = nm.pairs.size() >= 3 ? nm.pairs.size() : nm.plain.size();
                        out = new TemplateResult(true, formatNamuMatch(nm), "나무위키", lc, false, nm.pairs.size() >= 3, "");
                    } else {
                        out = new TemplateResult(false, "", "나무위키", 0, false, false, "not_found");
                    }
                }
            } catch (Throwable e) {
                out = new TemplateResult(false, "", "나무위키", 0, false, false, String.valueOf(e.getMessage()));
            }
            final TemplateResult fin = out;
            if (cb != null) Spotify.MAIN.post(() -> cb.accept(fin));
        });
    }

    static String formatNamuMatch(NamuMatch match) {
        if (match == null || !match.hasLyrics()) return "";
        StringBuilder sb = new StringBuilder();
        if (match.pairs.size() >= 3) {
            for (String[] p : match.pairs) {
                sb.append(p[0]);
                if (p[1] != null && !p[1].isEmpty()) sb.append(" || ").append(p[1]);
                sb.append('\n');
            }
        } else {
            for (String line : match.plain) sb.append(line).append('\n');
        }
        return sb.toString().trim();
    }

    /** Fetches an editable template from Namuwiki (search or direct namu.wiki URL) or synced lyric providers. */
    static void fetchTemplate(Context ctx, String providerId, String title, String artist, String customUrl,
                              Player.Track curTrack, Consumer<TemplateResult> cb) {
        final Context c = ctx != null ? ctx.getApplicationContext() : Img.appContext;
        final String pid = providerId == null ? SRC_NAMU : providerId;
        final String tStr = title == null ? "" : title.trim();
        final String aStr = artist == null ? "" : artist.trim();
        final String urlStr = customUrl == null ? "" : customUrl.trim();
        POOL.execute(() -> {
            loadTemplate(pid, curTrack, urlStr, tStr, aStr, cb);
        });
    }

    private static void loadTemplate(String peerId, Player.Track curTrack, String urlStr, String tStr, String aStr, Consumer<Lyrics.TemplateResult> cb) {
        TemplateResult out;
        try {
            if ("current".equals(peerId)) {
                out = buildTemplate(curTrack);
            } else if (SRC_NAMU.equals(peerId)) {
                NamuMatch nm = null;
                nm = templateFromNamuUrl(urlStr, tStr, nm, curTrack, aStr);
                if (nm != null && nm.hasLyrics()) {
                    String rawTxt = formatNamuMatch(nm);
                    int lc = nm.pairs.size() >= 3 ? nm.pairs.size() : nm.plain.size();
                    out = new TemplateResult(true, rawTxt, "나무위키", lc, false, nm.pairs.size() >= 3, "");
                } else {
                    out = new TemplateResult(false, "", "나무위키", 0, false, false, "not_found");
                }
            } else {
                String artName = primaryArtist(aStr.isEmpty() && curTrack != null ? curTrack.artist : aStr);
                String songName = tStr.isEmpty() && curTrack != null ? curTrack.name : tStr;
                String clean = cleanTitle(songName);
                long durMs = curTrack != null ? curTrack.duration : 0L;
                Result result = templateFrom(peerId, artName, songName, clean, curTrack, durMs);
                if (result != null) {
                    extractDualKoreanLines(result);
                    result = finalizeEndTimes(result, durMs);
                    String txt = serializeEditable(result);
                    out = new TemplateResult(true, txt, result.source.isEmpty() ? providerName(peerId) : result.source,
                            result.lines.size(), result.synced, hasTranslations(result), "");
                } else {
                    out = new TemplateResult(false, "", providerName(peerId), 0, false, false, "not_found");
                }
            }
        } catch (Throwable t) {
            out = new TemplateResult(false, "", providerName(peerId), 0, false, false, t.getMessage());
        }
        final TemplateResult fin = out;
        if (cb != null) Spotify.MAIN.post(() -> cb.accept(fin));
    }

    private static Result templateFrom(String pid, String artName, String songName, String clean, Player.Track curTrack, long durMs) {
        switch (pid) {
            case SRC_LRCLIB: return lookupLrclib(artName, songName, clean, curTrack == null ? "" : curTrack.album, durMs / 1000L);
            case SRC_NETEASE: return lookupNetEase(artName, songName, clean, durMs, true);
            case SRC_QQ: return lookupQqMusic(artName, songName, clean, durMs, true);
            case SRC_KUGOU: return lookupKugou(artName, clean, durMs);
            case SRC_SIMPMUSIC: return lookupSimpMusic(artName, songName, clean, durMs);
            default: return null;
        }
    }

    private static Lyrics.TemplateResult buildTemplate(Player.Track curTrack) {
        Lyrics.TemplateResult out;
        Result cur = curTrack == null ? null : CACHE.get(curTrack.id);
        if (cur == null && curTrack != null) cur = readDisk(curTrack.id);
        String txt = serializeEditable(cur);
        if (txt.isEmpty()) out = new TemplateResult(false, "", "현재 가사", 0, false, false, "empty");
        else out = new TemplateResult(true, txt, cur.source == null || cur.source.isEmpty() ? "현재 가사" : cur.source,
                cur.lines.size(), cur.synced, hasTranslations(cur), "");
        return out;
    }

    private static Lyrics.NamuMatch templateFromNamuUrl(String urlStr, String tStr, Lyrics.NamuMatch match, Player.Track curTrack, String aStr) throws Exception {
        if (!urlStr.isEmpty()) {
            if (!isAllowedCustomNamuUrl(urlStr)) {
                throw new IllegalArgumentException("Only https://namu.wiki URLs allowed");
            }
            String html = getTextWithHeader(urlStr, null, null, 6500, true);
            if (html == null || isNamuChallengePage(html)) {
                throw new IllegalStateException("Namuwiki challenge or empty");
            }
            String songTitle = cleanTitle(tStr.isEmpty() ? "" : tStr);
            List<String[]> pairs = parseNamuwikiHtml(html, songTitle);
            List<String> plain = parseNamuwikiPlainLines(html, songTitle);
            match = new NamuMatch(pairs, plain);
        } else {
            String songName = tStr.isEmpty() && curTrack != null ? curTrack.name : tStr;
            String artName = aStr.isEmpty() && curTrack != null ? primaryArtist(curTrack.artist) : primaryArtist(aStr);
            match = fetchNamuwiki(artName, songName, cleanTitle(songName));
        }
        return match;
    }
}
