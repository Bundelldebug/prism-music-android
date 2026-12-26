package com.oneuibook.prism;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * B1C1: remembers the last playing song, position, queue, shuffle and repeat across app restarts.
 * Always restores paused (never auto-plays); pressing play resumes from the saved position.
 */
final class SessionState {
    private SessionState() {}

    static final String FILE_NAME = "playback_session_v1.json";
    private static final int FORMAT = 1;
    private static final int MAX_QUEUE = 300;
    private static final Object WRITE_LOCK = new Object();
    private static final ExecutorService SERIAL_IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "prism-session-io");
        t.setDaemon(true);
        return t;
    });
    private static Context appCtx;
    private static boolean restoredOnce;

    private static final class Snapshot {
        final long savedAt;
        final String source;
        final boolean unified;
        final String unifiedId = UnifiedPlaylist.activeId(), unifiedName = UnifiedPlaylist.activeName();
        final int savedIdx;
        final long posMs;
        final boolean shuffle;
        final String repeat;
        final Player.Track cur;
        final List<Player.Track> queueSlice;
        /** B1D2: the place of each queue song in the order from before shuffle; null while not shuffled. */
        final int[] plainOrder;

        Snapshot(long savedAt, String source, boolean unified, int savedIdx, long posMs, boolean shuffle,
                 String repeat, Player.Track cur, List<Player.Track> queueSlice) {
            this.savedAt = savedAt;
            this.source = source;
            this.unified = unified;
            this.savedIdx = savedIdx;
            this.posMs = posMs;
            this.shuffle = shuffle;
            this.repeat = repeat;
            this.cur = cur;
            this.queueSlice = queueSlice;
            plainOrder = shuffle ? placesIn(plainQueueFor(source), queueSlice) : null;
        }
    }

    private static final Runnable SAVE_TASK = () -> {
        Context ctx = appCtx;
        if (ctx == null) return;
        Snapshot snap = captureSnapshot();
        if (snap == null) return;
        final File target = file(ctx);
        SERIAL_IO.execute(() -> persistSnapshot(target, snap));
    };

    private static File file(Context c) {
        return new File(c.getFilesDir(), FILE_NAME);
    }

    static String sourceOf(Player.Track t) {
        if (t == null) return "local";
        if (LocalMusic.isLocal(t)) return "local";
        if (YouTubeMusic.isYtm(t)) return "ytm";
        if (Tidal.isTidal(t)) return "tidal";
        return "spotify";
    }

    static void saveSoon(Context c) {
        if (c == null) return;
        appCtx = c.getApplicationContext();
        Spotify.MAIN.removeCallbacks(SAVE_TASK);
        Spotify.MAIN.postDelayed(SAVE_TASK, 800L);
    }

    static void saveNow(Context c) {
        if (c == null) return;
        Spotify.MAIN.removeCallbacks(SAVE_TASK);
        Snapshot snap = captureSnapshot();
        if (snap == null) return;
        // after the saves already waiting: an older one must not end up on top of this one
        java.util.concurrent.Future<?> done = SERIAL_IO.submit(() -> persistSnapshot(file(c), snap));
        try { done.get(2, java.util.concurrent.TimeUnit.SECONDS); } catch (Exception ignored) {}
    }

    private static Snapshot captureSnapshot() {
        Player.Track cur = Player.track;
        if (cur == null || LocalShare.isSharedTrack(cur) || Player.overrideRemote != null) return null;
        String src = sourceOf(cur);
        List<Player.Track> srcQueue = currentQueueFor(src);
        // the engine knows which one is playing when the same song is in the queue twice
        int idx = UnifiedPlaylist.isActive() ? UnifiedPlaylist.currentIndex() : "local".equals(src) ? LocalMusic.index
                : "ytm".equals(src) ? YouTubeMusic.index : "tidal".equals(src) ? Tidal.index : -1;
        if (idx < 0 || idx >= srcQueue.size() || cur.id == null || !cur.id.equals(srcQueue.get(idx).id)) idx = srcQueue.indexOf(cur);
        if (idx < 0) {
            for (int i = 0; i < srcQueue.size(); i++) {
                Player.Track q = srcQueue.get(i);
                if (q != null && cur.id != null && cur.id.equals(q.id)) { idx = i; break; }
            }
        }
        if (srcQueue.isEmpty()) {
            srcQueue = Collections.singletonList(cur);
            idx = 0;
        }
        // Keep a window up to MAX_QUEUE centered on the current track
        int start = 0;
        int end = srcQueue.size();
        if (end > MAX_QUEUE) {
            start = Math.max(0, Math.min(idx - MAX_QUEUE / 3, end - MAX_QUEUE));
            end = start + MAX_QUEUE;
        }
        List<Player.Track> slice = new ArrayList<>(end - start);
        int savedIdx = -1;
        for (int i = start; i < end; i++) {
            Player.Track t = srcQueue.get(i);
            if (t == null || LocalShare.isSharedTrack(t)) continue;
            if (i == idx) savedIdx = slice.size();
            slice.add(t);
        }
        if (savedIdx < 0) {
            savedIdx = 0;
            if (slice.isEmpty()) slice.add(cur);
        }
        return new Snapshot(
                System.currentTimeMillis(),
                src,
                UnifiedPlaylist.isActive(),
                savedIdx,
                Math.max(0L, Player.position()),
                Player.shuffle,
                Player.repeat == null ? "off" : Player.repeat,
                cur,
                slice
        );
    }

    private static void persistSnapshot(File target, Snapshot snap) {
        try {
            JSONArray qArr = new JSONArray();
            for (int i = 0; i < snap.queueSlice.size(); i++) {
                qArr.put(trackToJson(snap.queueSlice.get(i)));
            }
            JSONObject root = new JSONObject()
                    .put("v", FORMAT)
                    .put("savedAt", snap.savedAt)
                    .put("source", snap.source)
                    .put("unified", snap.unified)
                    .put("unifiedId", snap.unified ? snap.unifiedId : null)
                    .put("unifiedName", snap.unified ? snap.unifiedName : null)
                    .put("index", snap.savedIdx)
                    .put("posMs", snap.posMs)
                    .put("shuffle", snap.shuffle)
                    .put("repeat", snap.repeat)
                    .put("track", trackToJson(snap.cur))
                    .put("order", snap.plainOrder == null ? null : new JSONArray(snap.plainOrder))
                    .put("queue", qArr);
            synchronized (WRITE_LOCK) {
                writeAtomic(target, root.toString());
            }
        } catch (Throwable ignored) {}
    }

    private static List<Player.Track> currentQueueFor(String src) {
        if (UnifiedPlaylist.isActive()) return UnifiedPlaylist.fullQueue();
        if ("local".equals(src)) return LocalMusic.fullQueue();
        if ("ytm".equals(src)) return YouTubeMusic.fullQueue();
        if ("tidal".equals(src)) return Tidal.fullQueue();
        return new ArrayList<>(Player.activeQueue);
    }

    /** The playing engine's own list from before shuffle (Spotify keeps its order itself). */
    private static List<Player.Track> plainQueueFor(String src) {
        if (UnifiedPlaylist.isActive()) return UnifiedPlaylist.original;
        if ("local".equals(src)) return LocalMusic.original;
        if ("ytm".equals(src)) return YouTubeMusic.original;
        if ("tidal".equals(src)) return Tidal.unshuffled;
        return new ArrayList<>();
    }

    /** Where each song stands in {@code plain}; a song that is there twice takes both places. */
    private static int[] placesIn(List<Player.Track> plain, List<Player.Track> songs) {
        java.util.Map<Player.Track, java.util.ArrayDeque<Integer>> places = new java.util.IdentityHashMap<>();
        for (int i = 0; i < plain.size(); i++) places.computeIfAbsent(plain.get(i), t -> new java.util.ArrayDeque<>()).add(i);
        int[] out = new int[songs.size()];
        for (int i = 0; i < out.length; i++) {
            java.util.ArrayDeque<Integer> p = places.get(songs.get(i));
            out[i] = p == null || p.isEmpty() ? plain.size() + i : p.poll();
        }
        return out;
    }

    private static void setPlain(List<Player.Track> target, List<Player.Track> plain) {
        List<Player.Track> l = new ArrayList<>(plain);
        target.clear();
        target.addAll(l);
    }

    static boolean restore(Context c) {
        if (c == null || Player.track != null || Player.overrideRemote != null) return false;
        File f = file(c);
        if (!f.isFile()) return false;
        try {
            String raw = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            JSONObject root = new JSONObject(raw);
            if (root.optInt("v", 0) != FORMAT) return false;
            String src = root.optString("source", "local");
            JSONObject curObj = root.optJSONObject("track");
            if (curObj == null) return false;
            if ("local".equals(src) && !LocalMusic.loaded) return false; // wait until library loads

            boolean isUnified = root.optBoolean("unified", false);
            List<Player.Track> q = new ArrayList<>();
            JSONArray qArr = root.optJSONArray("queue");
            int savedIdx = root.optInt("index", 0);
            int restoredIdx = -1;
            JSONArray order = root.optJSONArray("order");
            java.util.TreeMap<Integer, Player.Track> plainPlaces = new java.util.TreeMap<>();
            for (int i = 0; qArr != null && i < qArr.length() && i < MAX_QUEUE; i++) {
                JSONObject jo = qArr.optJSONObject(i);
                if (jo == null) continue;
                Player.Track t = resolveTrack(jo, isUnified ? null : src);
                if (t == null) continue;
                if (i == savedIdx) restoredIdx = q.size();
                q.add(t);
                if (order != null) plainPlaces.put(order.optInt(i, -1 - i), t);
            }
            Player.Track cur = resolveTrack(curObj, isUnified ? null : src);
            if (cur == null) {
                if (!q.isEmpty()) {
                    restoredIdx = Math.max(0, Math.min(restoredIdx, q.size() - 1));
                    cur = q.get(restoredIdx);
                } else return false;
            }
            if (q.isEmpty()) { q.add(cur); restoredIdx = 0; }
            if (restoredIdx < 0) {
                for (int i = 0; i < q.size(); i++) if (cur.id != null && cur.id.equals(q.get(i).id)) { restoredIdx = i; break; }
                if (restoredIdx < 0) { q.add(0, cur); restoredIdx = 0; }
            }

            long posMs = Math.max(0L, root.optLong("posMs", 0L));
            if (cur.duration > 0 && posMs > cur.duration - 1000L) posMs = 0L;

            Player.track = cur;
            Player.progress = posMs;
            Player.stamp = android.os.SystemClock.elapsedRealtime();
            Player.playing = false;
            Player.shuffle = root.optBoolean("shuffle", false);
            String rep = root.optString("repeat", "off");
            Player.repeat = ("track".equals(rep) || "context".equals(rep)) ? rep : "off";
            Player.activeQueue.clear();
            Player.activeQueue.addAll(q);
            if (isUnified) UnifiedPlaylist.restore(q, restoredIdx, root.optString("unifiedId"), root.optString("unifiedName"));
            if ("local".equals(src) && !isUnified) {
                LocalMusic.original.clear();
                LocalMusic.original.addAll(q);
                LocalMusic.queue.clear();
                LocalMusic.queue.addAll(q);
                LocalMusic.index = restoredIdx;
            } else if ("ytm".equals(src) && !isUnified) {
                YouTubeMusic.original.clear();
                YouTubeMusic.original.addAll(q);
                YouTubeMusic.queue.clear();
                YouTubeMusic.queue.addAll(q);
                YouTubeMusic.index = restoredIdx;
            } else if ("tidal".equals(src) && !isUnified) {
                Tidal.unshuffled.clear();
                Tidal.unshuffled.addAll(q);
                Tidal.queue.clear();
                Tidal.queue.addAll(q);
                Tidal.index = restoredIdx;
            }
            if (Player.shuffle && plainPlaces.size() == q.size() && (isUnified || !"spotify".equals(src)))
                setPlain(plainQueueFor(src), new ArrayList<>(plainPlaces.values()));
            Player.restoredPending = true;
            restoredOnce = true;
            Player.notifyAll0();
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Resumes a session restored after restart from its saved position. Returns true if handled. */
    static boolean resumeRestored(Context c) {
        if (!Player.restoredPending || Player.track == null) return false;
        Player.restoredPending = false;
        Player.Track cur = Player.track;
        long posMs = Math.max(0L, Player.progress);
        if (UnifiedPlaylist.isActive()) { UnifiedPlaylist.playRestored(posMs); return true; }
        String src = sourceOf(cur);
        List<Player.Track> q = currentQueueFor(src);   // with what was moved, added or removed since the start
        if (q.isEmpty()) q = new ArrayList<>(Player.activeQueue);
        if (q.isEmpty()) q.add(cur);
        List<Player.Track> plain = new ArrayList<>(plainQueueFor(src));
        int idx = "local".equals(src) ? LocalMusic.index : "ytm".equals(src) ? YouTubeMusic.index : "tidal".equals(src) ? Tidal.index : 0;
        // the same song may be in the queue twice: the saved place counts
        boolean known = idx >= 0 && idx < q.size() && cur.id != null && cur.id.equals(q.get(idx).id);
        for (int i = 0; !known && i < q.size(); i++) if (cur.id != null && cur.id.equals(q.get(i).id)) { idx = i; break; }
        if ("local".equals(src)) {
            LocalMusic.playRestored(q, idx, posMs);
            if (Player.shuffle) setPlain(LocalMusic.original, plain);
            return true;
        }
        if ("ytm".equals(src)) {
            YouTubeMusic.playRestored(q, idx, posMs);
            if (Player.shuffle) setPlain(YouTubeMusic.original, plain);
            if (posMs > 1000L) Spotify.MAIN.postDelayed(() -> {
                Player.Track now = Player.track;
                if (now != null && java.util.Objects.equals(cur.id, now.id)) YouTubeMusic.seek(posMs);
            }, 900L);
            return true;
        }
        if ("tidal".equals(src)) {
            Tidal.play(q, idx, null, null, posMs);
            if (Player.shuffle) setPlain(Tidal.unshuffled, plain);
            if (posMs > 1000L) Spotify.MAIN.postDelayed(() -> {
                Player.Track now = Player.track;
                if (now != null && java.util.Objects.equals(cur.id, now.id)) Tidal.seek(posMs);
            }, 900L);
            return true;
        }
        List<String> uris = new ArrayList<>();
        for (Player.Track t : q) if (t.uri != null && !t.uri.isEmpty()) uris.add(t.uri);
        if (!uris.isEmpty()) {
            Player.playUris(uris, Math.max(0, Math.min(idx, uris.size() - 1)), cur, posMs);
            return true;
        }
        return false;
    }

    /** B1E3: where the last queue came from ("local", "ytm" …); "" when nothing is kept. */
    private static String savedSource(Context c) {
        File f = file(c);
        if (!f.isFile()) return "";
        try { return new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8)).optString("source", "local"); }
        catch (java.io.IOException | org.json.JSONException damaged) { return ""; }
    }

    /**
     * B1E3: play or pause from outside the app (quick settings, widget, headset). After a restart it goes on with the
     * last queue without opening Prism; {@code otherwise} runs when that is not music on this device.
     */
    static void playPause(Context c, Runnable otherwise) {
        Context app = c.getApplicationContext();
        Player.adoptContext(app);
        if (Img.appContext == null) Img.init(app);
        if (Player.track != null || Player.hasDevice) { Player.toggle(); return; }
        if (!"local".equals(savedSource(app)) || !LocalMusic.hasPermission(app)) { otherwise.run(); return; }
        Runnable go = () -> {
            if (Player.track == null) restore(app);
            if (Player.track == null) otherwise.run();
            else if (!Player.playing) Player.toggle();
        };
        if (LocalMusic.loaded) go.run(); else LocalMusic.load(app, go);
    }

    static boolean wasRestored() { return restoredOnce; }
    static void resetForTest() { restoredOnce = false; }

    static void clearForTest(Context c) {
        Spotify.MAIN.removeCallbacks(SAVE_TASK);
        restoredOnce = false;
        if (c != null) try { file(c).delete(); } catch (Throwable ignored) {}
    }

    private static Player.Track resolveTrack(JSONObject o, String src) {
        Player.Track t = trackFromJson(o);
        if (t == null) return null;
        boolean localItem = "local".equals(src)
                || (src == null && t.uri != null && (t.uri.startsWith("content://") || t.uri.startsWith("file://")));
        if (localItem) {
            return LocalMusic.loaded ? LocalMusic.findSong(t.uri, t.name, t.artist, t.duration) : null;
        }
        return t;
    }

    static JSONObject trackToJson(Player.Track t) throws Exception {
        return new JSONObject()
                .put("id", t.id == null ? "" : t.id)
                .put("uri", t.uri == null ? "" : t.uri)
                .put("name", t.name == null ? "" : t.name)
                .put("artist", t.artist == null ? "" : t.artist)
                .put("artistUri", t.artistUri == null ? "" : t.artistUri)
                .put("album", t.album == null ? "" : t.album)
                .put("albumUri", t.albumUri == null ? "" : t.albumUri)
                .put("art", t.art == null ? "" : t.art)
                .put("duration", t.duration)
                .put("explicit", t.explicit);
    }

    static Player.Track trackFromJson(JSONObject o) {
        if (o == null) return null;
        String id = o.optString("id", "");
        String uri = o.optString("uri", "");
        if (id.isEmpty() && uri.isEmpty()) return null;
        Player.Track t = new Player.Track();
        t.id = id;
        t.uri = uri;
        t.name = o.optString("name", "");
        t.artist = o.optString("artist", "");
        t.artistUri = o.optString("artistUri", "");
        t.album = o.optString("album", "");
        t.albumUri = o.optString("albumUri", "");
        t.art = o.optString("art", "");
        t.duration = o.optLong("duration", 0L);
        t.explicit = o.optBoolean("explicit", false);
        return t;
    }

    private static void writeAtomic(File target, String content) throws Exception {
        File tmp = new File(target.getParentFile(), target.getName() + ".tmp");
        Files.write(tmp.toPath(), content.getBytes(StandardCharsets.UTF_8));
        try {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception e) {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
