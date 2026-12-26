package com.oneuibook.prism;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.MediaDataSource;
import android.media.MediaPlayer;
import android.os.PowerManager;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * B1A1: YouTube Music audio straight from googlevideo, the way BitChord gets it — an InnerTube player request
 * made as YouTube's own Android VR app (user decision 2026-12-09, see AGENTS.md), the audio-only stream fetched
 * with that same app's identity in the small ranges googlevideo serves that client, and played by the system
 * {@link MediaPlayer} (no web page, no ads, real audio session).
 *
 * <p>What is deliberately left out: BitChord also mints BotGuard "PoTokens" and runs YouTube's player script to
 * rewrite stream URLs. Those exist to get past YouTube's bot checks, so Prism doesn't do them. Before using a stream
 * it therefore checks that the middle and the end of the file actually answer; when YouTube refuses (it often does
 * without a PoToken) or asks for a sign-in check, {@link #resolve} returns null and the caller keeps using the
 * official web player.
 */
final class YtmDirect {
    private YtmDirect() {}

    static final String PREF = "ytm_direct";

    static final String VR_VERSION = "1.65.10";
    static final String VR_UA = "com.google.android.apps.youtube.vr.oculus/" + VR_VERSION
            + " (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip";
    private static final String PLAYER_URL = "https://youtubei.googleapis.com/youtubei/v1/player?prettyPrint=false";
    /** googlevideo answers this client with at most 512 KiB per request (BitChord's NARROW_RANGE_BYTES). */
    static final int CHUNK = 512 * 1024;

    static boolean enabled(Context c) {
        Context ctx = c != null ? c : YouTubeMusic.app;
        return ctx != null && MainActivity.prefs(ctx).getBoolean(PREF, true);
    }

    /** One playable audio stream plus what the player answer says about the video. */
    static final class Stream {
        String videoId, url, mime;
        long contentLength, durationMs;
        int itag, bitrate, sampleRate;
        double loudnessDb;
        String title, author, channelId, viewCount, description;
        boolean live;
        /** Saved copy (Download in the player menu); played instead of the network. */
        java.io.File file;

        String codecLabel() {
            String m = mime == null ? "" : mime.toLowerCase(Locale.ROOT);
            String codec = m.contains("opus") ? "Opus" : m.contains("mp4a") ? "AAC" : m.contains("vorbis") ? "Vorbis" : "?";
            return codec + " " + Math.max(1, Math.round(bitrate / 1000f)) + "kbps";
        }
    }

    /** Videos YouTube refused for this client; asked again after a while (the answer depends on the network). */
    private static final Map<String, Long> REFUSED = new LinkedHashMap<String, Long>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Long> e) { return size() > 200; }
    };
    /** Streams that passed the check (the next song is looked up ahead); their addresses stay valid for hours. */
    private static final Map<String, Object[]> READY = new LinkedHashMap<String, Object[]>(16, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Object[]> e) { return size() > 8; }
    };
    private static final long READY_MS = 30 * 60_000L;
    private static final java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.FutureTask<Stream>> ASKING =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** Look-ups have their own threads so that a song never waits behind a home page or a search. */
    static final java.util.concurrent.ExecutorService LOOKUP_IO = java.util.concurrent.Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "ytm-direct-lookup");
        t.setDaemon(true);
        return t;
    });
    /** How often the stream check failed in a row: after several, direct playback rests for a while (longer each time). */
    private static int strikes;
    private static final long[] REST_MS = {15 * 60_000L, 60 * 60_000L, 3 * 60 * 60_000L};
    private static final String PREF_REST_UNTIL = "ytm_direct_rest_until", PREF_REST_LEVEL = "ytm_direct_rest_level";

    /** Worker thread. Null = use the web player. */
    static Stream resolve(Context c, String videoId) {
        Stream off = offline(c, videoId);
        if (off != null) return off;
        if (videoId == null || videoId.isEmpty() || !enabled(c)) return null;
        synchronized (READY) {
            Object[] ready = READY.get(videoId);
            if (ready != null && SystemClock.elapsedRealtime() - (long) ready[1] < READY_MS) return (Stream) ready[0];
        }
        android.content.SharedPreferences prefs = MainActivity.prefs(c != null ? c : YouTubeMusic.app);
        if (System.currentTimeMillis() < prefs.getLong(PREF_REST_UNTIL, 0L)) return null;
        synchronized (REFUSED) {
            Long t = REFUSED.get(videoId);
            if (t != null && SystemClock.elapsedRealtime() - t < 30 * 60_000L) return null;
        }
        // asked ahead of time and still under way: wait for that answer instead of asking twice
        java.util.concurrent.FutureTask<Stream> mine = new java.util.concurrent.FutureTask<>(() -> ask(prefs, videoId));
        java.util.concurrent.FutureTask<Stream> running = ASKING.putIfAbsent(videoId, mine);
        try {
            if (running != null) return running.get();
            mine.run();
            return mine.get();
        } catch (Exception e) {
            return null;
        } finally {
            if (running == null) ASKING.remove(videoId, mine);
        }
    }

    private static Stream ask(android.content.SharedPreferences prefs, String videoId) {
        try {
            Stream s = request(videoId);
            if (s != null && probe(s)) {
                synchronized (READY) { READY.put(videoId, new Object[]{s, SystemClock.elapsedRealtime()}); }
                accepted(prefs);
                return s;
            }
        } catch (IOException offline) {
            return null;   // no answer at all says nothing about whether YouTube would serve it
        } catch (Throwable ignored) {}
        refused(prefs, videoId);
        return null;
    }

    private static synchronized void accepted(android.content.SharedPreferences prefs) {
        strikes = 0;
        if (prefs.contains(PREF_REST_LEVEL)) prefs.edit().remove(PREF_REST_LEVEL).remove(PREF_REST_UNTIL).apply();
    }

    /** Three refusals in a row: YouTube isn't serving this network now — no point asking per song. */
    private static synchronized void refused(android.content.SharedPreferences prefs, String videoId) {
        synchronized (REFUSED) { REFUSED.put(videoId, SystemClock.elapsedRealtime()); }
        if (++strikes < 3) return;
        strikes = 0;
        int level = Math.min(REST_MS.length - 1, prefs.getInt(PREF_REST_LEVEL, 0));
        prefs.edit().putLong(PREF_REST_UNTIL, System.currentTimeMillis() + REST_MS[level]).putInt(PREF_REST_LEVEL, level + 1).apply();
    }

    /** A stream that stopped answering is looked up afresh next time. */
    static void forget(String videoId) { synchronized (READY) { READY.remove(videoId); } }

    private static Stream request(String videoId) throws Exception {
        JSONObject body = requestBody(videoId);
        HttpURLConnection con = (HttpURLConnection) new URL(PLAYER_URL).openConnection();
        setHeaders(con, body);
        if (con.getResponseCode() != 200) { con.disconnect(); return null; }
        String text;
        try (InputStream in = con.getInputStream()) { text = readAll(in, 4 << 20); }
        finally { con.disconnect(); }
        JSONObject response = new JSONObject(text);
        JSONObject ps = response.optJSONObject("playabilityStatus");
        if (ps == null || !"OK".equals(ps.optString("status"))) return null;
        JSONObject sd = response.optJSONObject("streamingData");
        JSONArray fmts = sd == null ? null : sd.optJSONArray("adaptiveFormats");
        if (fmts == null) return null;
        JSONObject best = bestFormat(fmts);
        if (best == null) return null;
        Stream s = describeStream(videoId, best, response.optJSONObject("videoDetails"));
        if (s.live) return null;
        return s;
    }

    private static JSONObject bestFormat(JSONArray fmts) {
        JSONObject best = null;
        int bestScore = -1;
        for (int i = 0; i < fmts.length(); i++) {
            JSONObject f = fmts.optJSONObject(i);
            if (f == null) continue;
            String mime = f.optString("mimeType", "");
            if (!mime.startsWith("audio/")) continue;
            String url = f.optString("url", "");
            if (url.isEmpty() || !isGoogleVideo(url)) continue;     // ciphered formats need YouTube's player script: skipped
            if (f.optLong("contentLength", 0) <= 0) continue;
            if (f.has("audioTrack") && !f.optJSONObject("audioTrack").optBoolean("audioIsDefault", true)) continue;
            int score = f.optInt("bitrate", 0) + (mime.contains("opus") ? 8000 : 0);   // Opus 160 over AAC 128 at equal size
            if (score > bestScore) { bestScore = score; best = f; }
        }
        return best;
    }

    private static Stream describeStream(String videoId, JSONObject best, JSONObject vd) {
        Stream stream = new Stream();
        stream.videoId = videoId;
        stream.url = best.optString("url");
        stream.mime = best.optString("mimeType");
        stream.itag = best.optInt("itag");
        stream.bitrate = best.optInt("averageBitrate", best.optInt("bitrate"));
        stream.contentLength = best.optLong("contentLength");
        stream.sampleRate = best.optInt("audioSampleRate", 0);
        stream.loudnessDb = best.optDouble("loudnessDb", 0d);
        stream.durationMs = best.optLong("approxDurationMs", 0L);
        if (vd != null) {
            stream.title = vd.optString("title", null);
            stream.author = vd.optString("author", null);
            stream.channelId = vd.optString("channelId", null);
            stream.viewCount = vd.optString("viewCount", null);
            stream.description = vd.optString("shortDescription", null);
            stream.live = vd.optBoolean("isLiveContent", false) && vd.optBoolean("isLive", false);
            if (stream.durationMs <= 0) stream.durationMs = vd.optLong("lengthSeconds", 0) * 1000L;
        }
        return stream;
    }

    private static JSONObject requestBody(String videoId) throws org.json.JSONException {
        JSONObject client = new JSONObject()
                .put("clientName", "ANDROID_VR")
                .put("clientVersion", VR_VERSION)
                .put("deviceMake", "Oculus")
                .put("deviceModel", "Quest 3")
                .put("androidSdkVersion", 32)
                .put("osName", "Android")
                .put("osVersion", "12L")
                .put("hl", Locale.getDefault().getLanguage())
                .put("gl", region());
        JSONObject body = new JSONObject()
                .put("context", new JSONObject().put("client", client))
                .put("videoId", videoId)
                .put("contentCheckOk", true)
                .put("racyCheckOk", true);
        return body;
    }

    private static void setHeaders(HttpURLConnection con, JSONObject body) throws IOException {
        con.setInstanceFollowRedirects(false);
        con.setConnectTimeout(6000);
        con.setReadTimeout(8000);
        con.setRequestMethod("POST");
        con.setDoOutput(true);
        con.setRequestProperty("Content-Type", "application/json");
        con.setRequestProperty("User-Agent", VR_UA);
        con.setRequestProperty("X-YouTube-Client-Name", "28");
        con.setRequestProperty("X-YouTube-Client-Version", VR_VERSION);
        try (OutputStream os = con.getOutputStream()) { os.write(body.toString().getBytes(StandardCharsets.UTF_8)); }
    }

    private static String region() {
        String r = Locale.getDefault().getCountry();
        return r == null || r.length() != 2 ? "US" : r.toUpperCase(Locale.ROOT);
    }

    static boolean isGoogleVideo(String url) {
        try {
            URL u = new URL(url);
            String h = u.getHost() == null ? "" : u.getHost().toLowerCase(Locale.ROOT);
            return "https".equals(u.getProtocol()) && (h.endsWith(".googlevideo.com") || h.equals("googlevideo.com"));
        } catch (Exception e) { return false; }
    }

    /** The stream answers in the middle and at the end, not only the first chunk (no PoToken = refused past it). */
    private static boolean probe(Stream s) {
        long len = s.contentLength;
        long mid = Math.max(CHUNK, len / 2);
        if (len <= 0) return false;
        java.util.concurrent.Future<byte[]> end = LOOKUP_IO.submit(() -> fetch(s, len - 1, 1));
        if (fetch(s, Math.min(mid, len - 1), 1) == null) return false;
        try { return end.get() != null; } catch (Exception e) { return false; }
    }

    /** One range request; null when refused. */
    static byte[] fetch(Stream stream, long from, int count) {
        HttpURLConnection con = null;
        try {
            long to = Math.min(stream.contentLength - 1, from + count - 1);
            con = (HttpURLConnection) new URL(stream.url).openConnection();
            con.setInstanceFollowRedirects(true);
            con.setConnectTimeout(6000);
            con.setReadTimeout(10000);
            con.setRequestProperty("User-Agent", VR_UA);
            con.setRequestProperty("Range", "bytes=" + from + "-" + to);
            int code = con.getResponseCode();
            if (code != 206 && !(code == 200 && from == 0)) return null;   // 200 is the file from its start
            if (!isGoogleVideo(con.getURL().toString())) return null;
            try (InputStream in = con.getInputStream()) {
                byte[] buf = new byte[(int) (to - from + 1)];
                int off = 0;
                while (off < buf.length) {
                    int n = in.read(buf, off, buf.length - off);
                    if (n < 0) break;
                    off += n;
                }
                if (off < buf.length) return null;
                return buf;
            }
        } catch (Throwable t) {
            return null;
        } finally {
            if (con != null) con.disconnect();
        }
    }

    private static String readAll(InputStream in, int max) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] b = new byte[16384];
        int n;
        while ((n = in.read(b)) > 0) {
            bo.write(b, 0, n);
            if (bo.size() > max) throw new IOException("too large");
        }
        return new String(bo.toByteArray(), StandardCharsets.UTF_8);
    }

    // ================================================================ data source
    /**
     * Feeds {@link MediaPlayer} from the stream in 512 KiB pieces with the app identity on every request. Pieces
     * stay in memory (a song is 3–6 MB) and the next ones are fetched ahead while playing.
     */
    static final class Source extends MediaDataSource {
        final Stream s;
        private final byte[][] chunks;
        private volatile boolean closed;
        private volatile boolean failed;
        private Thread ahead;
        private volatile int want;

        Source(Stream s) {
            this.s = s;
            chunks = new byte[(int) ((s.contentLength + CHUNK - 1) / CHUNK)][];
            ahead = new Thread(this::readAhead, "ytm-direct-ahead");
            ahead.setDaemon(true);
            ahead.start();
        }

        boolean failed() { return failed; }

        private byte[] chunk(int i) {
            if (i < 0 || i >= chunks.length) return null;
            byte[] c = chunks[i];
            if (c != null) return c;
            synchronized (this) {
                c = chunks[i];
                if (c != null) return c;
                byte[] got = null;
                for (int attempt = 0; attempt < 3 && got == null && !closed; attempt++) {
                    got = fetch(s, (long) i * CHUNK, (int) Math.min(CHUNK, s.contentLength - (long) i * CHUNK));
                }
                if (got == null) { failed = true; return null; }
                chunks[i] = got;
                return got;
            }
        }

        private void readAhead() {
            for (int i = 0; i < chunks.length && !closed; i++) {
                if (i < want) i = want;   // the player jumped ahead (seek): read on from there
                // keep about 6 pieces (~3 MB, a minute or more of audio) ahead of what the player read last
                while (!closed && i > want + 6) {
                    try { Thread.sleep(250); } catch (InterruptedException e) { return; }
                }
                if (chunk(i) == null) return;
            }
        }

        @Override public int readAt(long position, byte[] buffer, int offset, int size) {
            if (closed) return -1;
            if (position >= s.contentLength) return -1;
            int idx = (int) (position / CHUNK);
            want = idx;
            byte[] c = chunk(idx);
            if (c == null) return -1;
            int inChunk = (int) (position - (long) idx * CHUNK);
            int n = Math.min(size, c.length - inChunk);
            if (n <= 0) return -1;
            System.arraycopy(c, inChunk, buffer, offset, n);
            return n;
        }

        @Override public long getSize() { return s.contentLength; }

        @Override public void close() {
            closed = true;
            if (ahead != null) ahead.interrupt();
        }
    }

    // ================================================================ player
    private static MediaPlayer mp;
    private static Source src;
    private static int gen;
    static Stream current;

    static boolean active() { return mp != null; }

    interface Listener {
        void onStarted();
        void onEnded();
        void onFailed();
    }

    /** Main thread. Starts {@code s} at {@code seekMs}; the listener hears back on the main thread. */
    static void start(Context c, Stream stream, long seekMs, float volL, float volR, Listener l) {
        stop();
        final int g = ++gen;
        current = stream;
        src = stream.file != null ? null : new Source(stream);
        MediaPlayer p = new MediaPlayer();
        mp = p;
        try {
            p.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build());
            if (c != null) p.setWakeMode(c.getApplicationContext(), PowerManager.PARTIAL_WAKE_LOCK);
            if (stream.file != null) p.setDataSource(stream.file.getAbsolutePath());
            else p.setDataSource(src);
            p.setVolume(volL, volR);
            OutputSheet.applyRoute(p);
            p.setOnPreparedListener(mpx -> {
                if (g != gen) return;
                if (seekMs > 0) mpx.seekTo(seekMs, MediaPlayer.SEEK_CLOSEST);
                mpx.start();
                l.onStarted();
            });
            p.setOnCompletionListener(mpx -> {
                if (g != gen) return;
                // ran dry because a piece was refused mid-song, not the real end
                if (src != null && src.failed() && mpx.getCurrentPosition() < mpx.getDuration() - 3000) { l.onFailed(); return; }
                l.onEnded();
            });
            p.setOnErrorListener((mpx, what, extra) -> {
                if (g == gen) l.onFailed();
                return true;
            });
            p.prepareAsync();
        } catch (Throwable t) {
            stop();
            l.onFailed();
        }
    }

    static void stop() {
        gen++;
        MediaPlayer p = mp;
        mp = null;
        if (p != null) {
            try { p.reset(); } catch (Throwable ignored) {}
            try { p.release(); } catch (Throwable ignored) {}
        }
        Source s = src;
        src = null;
        if (s != null) s.close();
        current = null;
    }

    static void pause() { try { if (mp != null && mp.isPlaying()) mp.pause(); } catch (Throwable ignored) {} }
    static void resume() { try { if (mp != null) mp.start(); } catch (Throwable ignored) {} }
    static void seek(long ms) { try { if (mp != null) mp.seekTo(ms, MediaPlayer.SEEK_CLOSEST); } catch (Throwable ignored) {} }
    static long position() { try { return mp == null ? 0L : mp.getCurrentPosition(); } catch (Throwable t) { return 0L; } }
    /** B1A2: send this player to the output picked in the audio-output sheet. */
    static void applyRoute() { OutputSheet.applyRoute(mp); }

    static int sessionId() { try { return mp == null ? 0 : mp.getAudioSessionId(); } catch (Throwable t) { return 0; } }
    static void setVolume(float l, float r) { try { if (mp != null) mp.setVolume(l, r); } catch (Throwable ignored) {} }

    // ================================================================ offline copies (player menu → Download)
    private static java.io.File offlineDir(Context c) {
        Context ctx = c != null ? c : YouTubeMusic.app;
        return ctx == null ? null : new java.io.File(ctx.getFilesDir(), "ytm_offline");
    }

    private static boolean safeId(String vid) { return vid != null && vid.matches("[A-Za-z0-9_-]{6,20}"); }

    static boolean isDownloaded(Context c, String vid) {
        java.io.File d = offlineDir(c);
        return d != null && safeId(vid) && new java.io.File(d, vid + ".audio").isFile();
    }

    static Stream offline(Context c, String vid) {
        java.io.File d = offlineDir(c);
        if (d == null || !safeId(vid)) return null;
        java.io.File f = new java.io.File(d, vid + ".audio");
        if (!f.isFile() || f.length() <= 0) return null;
        Stream stream = new Stream();
        stream.videoId = vid;
        stream.file = f;
        stream.contentLength = f.length();
        java.io.File meta = new java.io.File(d, vid + ".json");
        try {
            if (meta.isFile()) {
                byte[] b = java.nio.file.Files.readAllBytes(meta.toPath());
                JSONObject o = new JSONObject(new String(b, StandardCharsets.UTF_8));
                stream.mime = o.optString("mime", null);
                stream.bitrate = o.optInt("bitrate");
                stream.sampleRate = o.optInt("sampleRate");
                stream.durationMs = o.optLong("durationMs");
                stream.loudnessDb = o.optDouble("loudnessDb", 0d);
                stream.title = o.optString("title", null);
                stream.author = o.optString("author", null);
            }
        } catch (Throwable ignored) {}
        return stream;
    }

    static boolean deleteOffline(Context c, String vid) {
        java.io.File d = offlineDir(c);
        if (d == null || !safeId(vid)) return false;
        boolean a = new java.io.File(d, vid + ".audio").delete();
        new java.io.File(d, vid + ".json").delete();
        return a;
    }

    /** Saves the song's audio stream into the app's own storage. Worker thread; false when YouTube refuses. */
    static boolean download(Context c, String videoId) {
        java.io.File d = offlineDir(c);
        if (d == null || !safeId(videoId)) return false;
        if (isDownloaded(c, videoId)) return true;
        try {
            Stream stream = request(videoId);
            if (stream == null || stream.contentLength <= 0 || stream.contentLength > 80L * 1024 * 1024) return false;
            if (!d.isDirectory() && !d.mkdirs()) return false;
            java.io.File tmp = new java.io.File(d, videoId + ".part");
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(tmp)) {
                for (long at = 0; at < stream.contentLength; at += CHUNK) {
                    int n = (int) Math.min(CHUNK, stream.contentLength - at);
                    byte[] got = null;
                    for (int attempt = 0; attempt < 3 && got == null; attempt++) got = fetch(stream, at, n);
                    if (got == null) { out.close(); tmp.delete(); return false; }
                    out.write(got);
                }
            }
            java.io.File f = new java.io.File(d, videoId + ".audio");
            if (!tmp.renameTo(f)) { tmp.delete(); return false; }
            JSONObject meta = new JSONObject()
                    .put("mime", stream.mime).put("bitrate", stream.bitrate).put("sampleRate", stream.sampleRate)
                    .put("durationMs", stream.durationMs).put("loudnessDb", stream.loudnessDb)
                    .put("title", stream.title).put("author", stream.author);
            java.nio.file.Files.write(new java.io.File(d, videoId + ".json").toPath(), meta.toString().getBytes(StandardCharsets.UTF_8));
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
