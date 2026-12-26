package com.oneuibook.prism;

import android.content.Context;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.UUID;

/**
 * Cross-platform Unified Playlists ("공용 플레이리스트") combining Spotify, YouTube Music, and Local tracks
 * in a single list, with seamless cross-backend playback handoff (Spotify <-> YouTube Music <-> Local).
 */
final class UnifiedPlaylist {
    private UnifiedPlaylist() {}

    static final String SRC_SPOTIFY = "spotify";
    static final String SRC_YTM = "ytm";
    static final String SRC_TIDAL = "tidal";
    static final String SRC_LOCAL = "local";

    static final int COLOR_SPOTIFY = 0xFF1DB954;
    static final int COLOR_YTM = 0xFFFF0033;
    static final int COLOR_TIDAL = 0xFF00C4CC;

    static final class Entry {
        String source = SRC_SPOTIFY;
        String id = "";
        String uri = "";
        String title = "";
        String artist = "";
        String album = "";
        String art = "";
        String artistUri = "";
        String albumUri = "";
        long durationMs;
        /** On-device song that came in with a playlist file: its id may name another song on this phone. */
        boolean imported;

        static Entry fromTrack(Player.Track track) {
            if (track == null) return null;
            Entry e = new Entry();
            e.source = sourceOf(track);
            e.id = nz(track.id);
            e.uri = nz(track.uri);
            e.title = nz(track.name);
            e.artist = nz(track.artist);
            e.album = nz(track.album);
            e.art = nz(track.art != null && !track.art.isEmpty() ? track.art : track.artSmall);
            e.artistUri = nz(track.artistUri);
            e.albumUri = nz(track.albumUri);
            e.durationMs = track.duration;
            return e;
        }

        static Entry fromItem(Widgets.Item item) {
            if (item == null) return null;
            if (item.track != null) return fromTrack(item.track);
            if (item.raw != null) {
                Player.Track t = Player.Track.from(item.raw);
                if (t != null) return fromTrack(t);
            }
            if (item.uri == null || item.uri.isEmpty()) return null;
            Entry e = new Entry();
            e.source = sourceOfUri(item.uri);
            e.id = nz(item.id);
            e.uri = nz(item.uri);
            e.title = nz(item.title);
            e.artist = nz(item.subtitle);
            e.art = nz(item.image);
            return e;
        }

        /** The song on this phone for an imported on-device entry; null when there is none (or none is needed). */
        private Player.Track ownSong() {
            return imported ? LocalMusic.findSong(uri, title, artist, durationMs) : null;
        }

        /** True when the entry's id can only point at some other song of this phone. */
        boolean missing() { return imported && !LocalMusic.songs.isEmpty() && ownSong() == null; }

        Player.Track toTrack() {
            Player.Track own = ownSong();
            if (own != null) return own;
            String cover = missing() ? "" : art;   // a cover address of another phone shows some other album here
            Player.Track track = new Player.Track();
            track.id = id.isEmpty() ? uri : id;
            track.uri = uri;
            track.name = title;
            track.artist = artist;
            track.album = album;
            track.art = cover;
            track.artSmall = cover;
            track.artistUri = artistUri.isEmpty() ? null : artistUri;
            track.albumUri = albumUri.isEmpty() ? null : albumUri;
            track.duration = durationMs > 0 ? durationMs : 210_000L;
            return track;
        }

        Widgets.Item toItem() {
            Player.Track tr = toTrack();
            Widgets.Item item = new Widgets.Item();
            item.type = SRC_YTM.equals(source) ? "ytm_track"
                    : (SRC_TIDAL.equals(source) ? "tidal_track"
                    : (SRC_LOCAL.equals(source) ? "ltrack" : "track"));
            item.id = tr.id;
            item.uri = tr.uri;
            item.title = tr.name;
            item.subtitle = tr.artist;
            item.image = tr.art;
            item.track = tr;
            return item;
        }

        JSONObject toJson() throws Exception {
            JSONObject json = new JSONObject()
                    .put("source", source)
                    .put("id", id)
                    .put("uri", uri)
                    .put("title", title)
                    .put("artist", artist)
                    .put("album", album)
                    .put("art", art)
                    .put("artistUri", artistUri)
                    .put("albumUri", albumUri)
                    .put("durationMs", durationMs);
            if (imported) json.put("imported", true);
            return json;
        }

        static Entry fromJson(JSONObject json) {
            if (json == null) return null;
            Entry e = new Entry();
            e.source = json.optString("source", SRC_SPOTIFY);
            e.id = json.optString("id", "");
            e.uri = json.optString("uri", "");
            e.title = json.optString("title", "");
            e.artist = json.optString("artist", "");
            e.album = json.optString("album", "");
            e.art = json.optString("art", "");
            e.artistUri = json.optString("artistUri", "");
            e.albumUri = json.optString("albumUri", "");
            e.durationMs = json.optLong("durationMs", json.optLong("duration", 0L));
            e.imported = json.optBoolean("imported", false);
            // Prism on a computer has no address for most songs, only an id
            if (SRC_LOCAL.equals(e.source)) {
                if (e.uri.isEmpty() && e.id.startsWith("local:")) e.uri = "content://prism/" + e.id.substring(6);
            } else if (!e.id.isEmpty() || !e.uri.isEmpty()) {
                String[] known = idAndUri(e.uri.isEmpty() ? e.id : e.uri);
                if (e.id.isEmpty() || e.id.startsWith("sp:") || e.id.contains(":track:")) e.id = known[0];
                e.uri = known[1];
            }
            if (e.uri.isEmpty()) return null;
            return e;
        }
    }

    /** Id and address of a streaming song as the players know them, from either; a computer writes sp:ID, ytm:ID and tidal:ID. */
    static String[] idAndUri(String any) {
        if (any.startsWith("ytm:")) return new String[]{"ytm:" + YouTubeMusic.videoIdOf(any), "ytm:track:" + YouTubeMusic.videoIdOf(any)};
        if (any.startsWith("tidal:")) return new String[]{"tidal:" + Tidal.trackIdOf(any), "tidal:track:" + Tidal.trackIdOf(any)};
        if (any.startsWith("spotify:") && !any.startsWith("spotify:track:")) return new String[]{any, any};   // episodes, local files
        String id = any.substring(any.lastIndexOf(':') + 1);
        return new String[]{id, "spotify:track:" + id};
    }

    static final class Playlist {
        String id;
        String name;
        String desc = "";
        final List<Entry> tracks = new ArrayList<>();

        /** Where a cover the user picked is kept; ids can come from a file, so odd ones do not become a path. */
        File coverFile() { return new File(new File(LocalMusic.app.getFilesDir(), "covers"), coverName(id)); }

        /** The picked cover, else the first song's. */
        String coverArt() {
            if (LocalMusic.app != null) {
                File own = coverFile();
                if (own.exists()) return "file://" + own.getAbsolutePath() + "?v=" + own.lastModified();
            }
            for (Entry e : tracks) if (e.art != null && !e.art.isEmpty()) return e.art;
            return "";
        }

        JSONObject toJson() throws Exception {
            JSONArray a = new JSONArray();
            for (Entry e : tracks) a.put(e.toJson());
            return new JSONObject()
                    .put("id", id)
                    .put("name", name)
                    .put("desc", desc)
                    .put("tracks", a);
        }

        static Playlist fromJson(JSONObject json) {
            if (json == null) return null;
            Playlist p = new Playlist();
            p.id = json.optString("id", "");
            p.name = json.optString("name", "");
            p.desc = json.optString("desc", "");
            if (p.id.isEmpty() || p.name.isEmpty()) return null;
            JSONArray a = json.optJSONArray("tracks");
            if (a != null) {
                for (int i = 0; i < a.length(); i++) {
                    Entry e = Entry.fromJson(a.optJSONObject(i));
                    if (e != null) p.tracks.add(e);
                }
            }
            return p;
        }
    }

    static String coverName(String id) {
        return (id.matches("[0-9a-z_]{1,36}") ? id : "upl_x" + Integer.toHexString(id.hashCode())) + ".jpg";
    }

    /** The file name the computers use for the same cover, and every backup since B1D4. */
    static String sharedCoverName(String id) {
        try {
            byte[] h = java.security.MessageDigest.getInstance("SHA-1")
                    .digest(("cover:unified:" + id).toLowerCase(java.util.Locale.ROOT).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder s = new StringBuilder();
            for (int i = 0; i < 10; i++) s.append(String.format(java.util.Locale.ROOT, "%02x", h[i] & 0xFF));
            return s + ".jpg";
        } catch (java.security.NoSuchAlgorithmException never) { return coverName(id); }
    }

    static String sourceOf(Player.Track t) {
        if (t == null) return SRC_SPOTIFY;
        if (YouTubeMusic.isYtm(t)) return SRC_YTM;
        if (Tidal.isTidal(t)) return SRC_TIDAL;
        if (LocalMusic.isLocal(t)) return SRC_LOCAL;
        return SRC_SPOTIFY;
    }

    static String sourceOfUri(String uri) {
        if (uri == null) return SRC_SPOTIFY;
        if (uri.startsWith("ytm:")) return SRC_YTM;
        if (uri.startsWith("tidal:")) return SRC_TIDAL;
        if (uri.startsWith("content://") || uri.startsWith("lshare://")) return SRC_LOCAL;
        return SRC_SPOTIFY;
    }

    static int sourceIcon(String source) {
        if (SRC_YTM.equals(source)) return Icons.YTM;
        if (SRC_TIDAL.equals(source)) return Icons.TIDAL;
        if (SRC_LOCAL.equals(source)) return Icons.NOTE;
        return Icons.SPOTIFY;
    }

    static int sourceColor(String source) {
        if (SRC_YTM.equals(source)) return COLOR_YTM;
        if (SRC_TIDAL.equals(source)) return COLOR_TIDAL;
        if (SRC_LOCAL.equals(source)) return Ui.ACCENT;
        return COLOR_SPOTIFY;
    }

    private static String nz(String s) { return s == null ? "" : s; }

    // ---------------------------------------------------------------- Persistence
    private static final String FILE_NAME = "unified_playlists_v1.json";
    private static List<Playlist> cache;

    private static File storeFile(Context c) {
        return new File(c.getApplicationContext().getFilesDir(), FILE_NAME);
    }

    static synchronized List<Playlist> list(Context c) {
        if (c == null) return Collections.emptyList();
        if (cache == null) loadLocked(c);
        return new ArrayList<>(cache);
    }

    static synchronized Playlist get(Context c, String id) {
        if (c == null || id == null) return null;
        if (cache == null) loadLocked(c);
        for (Playlist p : cache) if (id.equals(p.id)) return p;
        return null;
    }

    static synchronized Playlist create(Context c, String name, String desc) {
        if (c == null || name == null || name.trim().isEmpty()) return null;
        if (cache == null) loadLocked(c);
        Playlist p = new Playlist();
        p.id = "upl_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        p.name = name.trim();
        p.desc = desc == null ? "" : desc.trim();
        cache.add(0, p);
        saveLocked(c);
        return p;
    }

    static synchronized boolean rename(Context c, String id, String name, String desc) {
        Playlist p = get(c, id);
        if (p == null || name == null || name.trim().isEmpty()) return false;
        p.name = name.trim();
        p.desc = desc == null ? "" : desc.trim();
        saveLocked(c);
        return true;
    }

    static synchronized boolean delete(Context c, String id) {
        if (c == null || id == null) return false;
        if (cache == null) loadLocked(c);
        for (int i = 0; i < cache.size(); i++) {
            if (id.equals(cache.get(i).id)) {
                cache.remove(i);
                saveLocked(c);
                return true;
            }
        }
        return false;
    }

    static synchronized boolean addEntry(Context c, String id, Entry e) {
        Playlist p = get(c, id);
        if (p == null || e == null || e.uri.isEmpty()) return false;
        p.tracks.add(e);
        saveLocked(c);
        return true;
    }

    /** Adds several songs with one write of the file. */
    static synchronized boolean addEntries(Context c, String id, List<Entry> entries) {
        Playlist p = get(c, id);
        if (p == null || entries == null) return false;
        int before = p.tracks.size();
        for (Entry e : entries) if (e != null && !e.uri.isEmpty()) p.tracks.add(e);
        if (p.tracks.size() == before) return false;
        saveLocked(c);
        return true;
    }

    static synchronized boolean removeTrack(Context c, String id, int index) {
        Playlist p = get(c, id);
        if (p == null || index < 0 || index >= p.tracks.size()) return false;
        p.tracks.remove(index);
        saveLocked(c);
        return true;
    }

    /**
     * Places of the songs that are in the list already: the same address, or the same title and artist with nearly
     * the same length (one song from two services). The first one stays.
     */
    static List<Integer> duplicates(Playlist p) {
        List<Integer> out = new ArrayList<>();
        java.util.Set<String> uris = new java.util.HashSet<>();
        java.util.Map<String, List<Long>> kept = new java.util.HashMap<>();
        for (int i = 0; i < p.tracks.size(); i++) {
            Entry e = p.tracks.get(i);
            boolean twice = !e.uri.isEmpty() && !uris.add(e.uri);
            String name = plain(e.title) + "\n" + plain(PlaylistTransfer.firstArtist(e.artist));
            List<Long> lengths = kept.computeIfAbsent(name, k -> new ArrayList<>());
            if (!twice && !plain(e.title).isEmpty() && e.durationMs > 0)
                for (long ms : lengths) twice |= Math.abs(ms - e.durationMs) <= SAME_LENGTH_MS;
            if (twice) out.add(i);
            else if (e.durationMs > 0) lengths.add(e.durationMs);
        }
        return out;
    }

    private static final long SAME_LENGTH_MS = 3000;

    private static String plain(String s) { return nz(s).trim().replaceAll("\\s+", " ").toLowerCase(java.util.Locale.ROOT); }

    /** Removes the songs at these places with one write. Returns the list as it was, or null. */
    static synchronized List<Entry> removeTracks(Context c, String id, List<Integer> places) {
        Playlist p = get(c, id);
        if (p == null) return null;
        List<Entry> before = new ArrayList<>(p.tracks);
        java.util.Set<Integer> gone = new java.util.HashSet<>(places);
        p.tracks.clear();
        for (int i = 0; i < before.size(); i++) if (!gone.contains(i)) p.tracks.add(before.get(i));
        saveLocked(c);
        return before;
    }

    /** Takes back {@link #removeTracks}, unless the list was changed since ({@code left}: its size after the removal). */
    static synchronized boolean putTracksBack(Context c, String id, List<Entry> before, int left) {
        Playlist p = get(c, id);
        if (p == null || p.tracks.size() != left || !before.containsAll(p.tracks)) return false;
        p.tracks.clear();
        p.tracks.addAll(before);
        saveLocked(c);
        return true;
    }

    /** B1C8: takes back {@link #removeTrack}; false when the playlist is gone by now. */
    static synchronized boolean putTrackBack(Context c, String id, int index, Entry e) {
        Playlist p = get(c, id);
        if (p == null) return false;
        p.tracks.add(Math.min(index, p.tracks.size()), e);
        saveLocked(c);
        return true;
    }

    /** B1C8: takes back {@link #delete}. */
    static synchronized boolean putBack(Context c, Playlist p, int at) {
        if (get(c, p.id) != null) return false;
        cache.add(Math.max(0, Math.min(at, cache.size())), p);
        saveLocked(c);
        return true;
    }

    static synchronized boolean moveTrack(Context c, String id, int from, int to) {
        Playlist p = get(c, id);
        if (p == null || from < 0 || from >= p.tracks.size() || to < 0 || to >= p.tracks.size() || from == to) return false;
        Entry e = p.tracks.remove(from);
        p.tracks.add(to, e);
        saveLocked(c);
        return true;
    }

    static synchronized void resetCacheForTest() {
        cache = null;
        clearActive();
    }

    /** Exports all unified playlists as formatted JSON for SAF backup/sharing across devices. */
    static synchronized String exportJson(Context c) {
        if (c == null) return "[]";
        if (cache == null) loadLocked(c);
        try {
            JSONArray a = new JSONArray();
            for (Playlist p : cache) a.put(p.toJson());
            return a.toString(2);
        } catch (Throwable ignored) {
            return "[]";
        }
    }

    /**
     * Imports unified playlists from a JSON array (4MB / 200 playlists / 2000 tracks cap) and merges cleanly
     * with existing playlists by id or name without creating duplicate track URIs. Returns merged playlist count.
     */
    static synchronized int importJsonMerge(Context c, String rawJson) {
        if (c == null || rawJson == null || rawJson.length() > 4 * 1024 * 1024) return 0;
        String tr = rawJson.trim();
        if (tr.isEmpty()) return 0;
        if (cache == null) loadLocked(c);
        int touched = 0;
        try {
            JSONArray a = tr.startsWith("{") ? new JSONObject(tr).optJSONArray("playlists") : new JSONArray(tr);
            if (a == null) return 0;
            int maxPls = Math.min(a.length(), 200);
            touched = mergePlaylist(maxPls, a, touched);
            if (touched > 0) saveLocked(c);
        } catch (Throwable ignored) {
            return 0;
        }
        return touched;
    }

    private static int mergePlaylist(int maxPls, JSONArray array, int touched) {
        for (int i = 0; i < maxPls; i++) {
            Playlist inc = Playlist.fromJson(array.optJSONObject(i));
            if (inc == null) continue;
            if (inc.tracks.size() > 2000) inc.tracks.subList(2000, inc.tracks.size()).clear();
            for (Entry e : inc.tracks) e.imported = e.uri.startsWith("content://");
            Playlist existing = null;
            for (Playlist cur : cache) {
                if (inc.id.equals(cur.id)) { existing = cur; break; }
            }
            if (existing == null) {
                for (Playlist cur : cache) {
                    if (inc.name.equalsIgnoreCase(cur.name)) { existing = cur; break; }
                }
            }
            if (existing == null) {
                if (cache.size() >= 200) break;
                cache.add(0, inc);
                touched++;
            } else {
                if (existing.desc.isEmpty() && !inc.desc.isEmpty()) existing.desc = inc.desc;
                java.util.HashSet<String> seen = new java.util.HashSet<>();
                for (Entry curE : existing.tracks) seen.add(mergeKey(curE));
                for (Entry incE : inc.tracks) {
                    if (existing.tracks.size() >= 2000) break;
                    if (seen.add(mergeKey(incE))) existing.tracks.add(incE);
                }
                touched++;
            }
        }
        return touched;
    }

    /** On-device ids repeat between phones, so a song counts as the same only with the same title. */
    private static String mergeKey(Entry e) {
        return e.uri.startsWith("content://") ? e.uri + "|" + e.title : e.uri;
    }

    private static void loadLocked(Context c) {
        cache = new ArrayList<>();
        File f = storeFile(c);
        if (!f.isFile() || f.length() == 0) return;
        try {
            JSONArray a = new JSONArray(new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            for (int i = 0; i < a.length(); i++) {
                Playlist p = Playlist.fromJson(a.optJSONObject(i));
                if (p != null) cache.add(p);
            }
            dropOldCovers(new File(c.getFilesDir(), "covers"));
        } catch (Exception unreadable) {
            keepUnreadable(f);
        }
    }

    /** B1D8: covers of playlists deleted in an earlier run (within one, a deleted playlist can still come back). */
    private static void dropOldCovers(File dir) {
        File[] own = dir.listFiles((d, name) -> name.startsWith("upl_"));
        if (own == null || own.length == 0) return;
        java.util.Set<String> used = new java.util.HashSet<>();
        for (Playlist p : cache) used.add(coverName(p.id));
        long yesterday = System.currentTimeMillis() - 24 * 3600_000L;   // a backup puts its covers here before its playlists
        for (File f : own) if (!used.contains(f.getName()) && f.lastModified() < yesterday) f.delete();
    }

    /** Puts a file that can't be read aside, so that the next save does not replace what is still in it. */
    static void keepUnreadable(File f) {
        File aside = new File(f.getPath() + ".damaged-" + System.currentTimeMillis());
        if (!f.renameTo(aside)) android.util.Log.w("Prism", "can't set aside " + f.getName());
    }

    private static void saveLocked(Context c) {
        if (c == null || cache == null) return;
        try {
            JSONArray array = new JSONArray();
            for (Playlist p : cache) array.put(p.toJson());
            File f = storeFile(c);
            File tmp = new File(f.getParentFile(), FILE_NAME + ".tmp");
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(array.toString().getBytes(StandardCharsets.UTF_8));
            }
            if (!tmp.renameTo(f)) {
                try (FileOutputStream fos = new FileOutputStream(f)) {
                    fos.write(array.toString().getBytes(StandardCharsets.UTF_8));
                }
                tmp.delete();
            }
        } catch (Throwable ignored) {}
    }

    // ---------------------------------------------------------------- Cross-Platform Mixed Queue Playback
    private static boolean active;
    private static boolean dispatching;
    private static String activePlaylistId = "";
    private static String activePlaylistName = "";
    static final List<Player.Track> queue = new ArrayList<>();
    static final List<Player.Track> original = new ArrayList<>();
    /** Songs of {@link #queue} this phone does not have (they came with an imported playlist). */
    private static final java.util.Set<Player.Track> missing = Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    static int index;
    private static int playGen;
    private static long spotifyStartStampMs;
    private static String spotifyExpectedId = "";
    private static boolean spotifySawPlaying;

    static boolean isActive() { return active && !queue.isEmpty(); }
    static List<Player.Track> fullQueue() { return new ArrayList<>(queue); }
    static int currentIndex() { return index; }

    static void clearActive() {
        if (dispatching) return;
        active = false;
        activePlaylistId = "";
        activePlaylistName = "";
        queue.clear();
        original.clear();
        index = 0;
        spotifyExpectedId = "";
        spotifySawPlaying = false;
    }

    static void play(Playlist playlist, int startIdx, boolean shuffle) {
        if (playlist == null || playlist.tracks.isEmpty()) return;
        List<Player.Track> list = new ArrayList<>(playlist.tracks.size());
        missing.clear();
        LocalMusic.failedInARow = 0;
        for (Entry e : playlist.tracks) {
            Player.Track t = e.toTrack();
            if (e.missing()) missing.add(t);
            list.add(t);
        }
        active = true;
        activePlaylistId = playlist.id;
        activePlaylistName = playlist.name;
        original.clear();
        original.addAll(list);
        queue.clear();
        queue.addAll(list);
        index = Math.max(0, Math.min(startIdx, queue.size() - 1));
        Player.shuffle = shuffle;
        if (shuffle) shuffleRest();
        playCurrent();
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
        if (!isActive()) return;
        Player.Track cur = queue.get(index);
        if (on) shuffleRest();
        else {
            queue.clear();
            queue.addAll(original);
            index = Math.max(0, queue.indexOf(cur));
        }
    }

    static void jumpTo(int absIndex) {
        if (!isActive() || absIndex < 0 || absIndex >= queue.size()) return;
        LocalMusic.failedInARow = 0;
        index = absIndex;
        playCurrent();
    }

    static void moveQueue(int from, int to) {
        if (!isActive()) return;
        int n = queue.size();
        if (from < 0 || from >= n || to < 0 || to >= n || from == to) return;
        Player.Track moved = queue.remove(from);
        queue.add(to, moved);
        if (index == from) index = to;
        else if (from < index && to >= index) index--;
        else if (from > index && to <= index) index++;
        QueueOrder.arranged(original, queue);
        if (LocalMusic.app != null) SessionState.saveSoon(LocalMusic.app);
    }

    static void enqueue(List<Player.Track> songs, boolean next) {
        QueueOrder.insert(original, queue, index, songs, next);
        if (LocalMusic.app != null) SessionState.saveSoon(LocalMusic.app);
    }

    static void clearUpcoming() {
        QueueOrder.clearAfter(original, queue, index);
        if (LocalMusic.app != null) SessionState.saveSoon(LocalMusic.app);
    }

    static void removeFromQueue(int at) {
        if (!isActive()) return;
        int n = queue.size();
        if (at < 0 || at >= n || at == index) return;
        QueueOrder.removed(original, queue, queue.remove(at));
        if (at < index) index--;
        if (LocalMusic.app != null) SessionState.saveSoon(LocalMusic.app);
    }

    static void next() {
        if (!isActive()) return;
        int to = playableFrom((index + 1) % queue.size(), 1, true);
        if (to < 0) return;
        LocalMusic.failedInARow = 0;
        index = to;
        playCurrent();
    }

    /** Why a song of the mixed list can't be played now (a string id), or 0 when it can. */
    private static int blocked(Player.Track t) {
        if (missing.contains(t)) return R.string.playback_failed;
        return SRC_SPOTIFY.equals(sourceOf(t)) && !Spotify.loggedIn() ? R.string.login_needed : 0;
    }

    /** The first song from {@code from} on (or back) that can be played now, or -1; says why songs were passed over. */
    private static int playableFrom(int from, int step, boolean wrap) {
        int n = queue.size(), reason = 0, found = -1;
        for (int seen = 0, at = from; seen < n && found < 0; seen++, at += step) {
            if (!wrap && (at < 0 || at >= n)) break;
            int i = Math.floorMod(at, n);
            int why = blocked(queue.get(i));
            if (why == 0) found = i;
            else if (reason == 0) reason = why;
        }
        if (reason != 0) Player.toast(reason);
        return found;
    }

    static void prev() {
        if (!isActive()) return;
        if (Player.position() > 3000) {
            Player.seek(0);
            return;
        }
        int to = playableFrom((index - 1 + queue.size()) % queue.size(), -1, true);
        if (to < 0) return;
        LocalMusic.failedInARow = 0;
        index = to;
        playCurrent();
    }

    /** Called by LocalMusic / YouTubeMusic / SpotifyWeb when the current track finishes naturally. */
    static boolean onBackendTrackEnded() {
        if (!isActive()) return false;
        LocalMusic.failedInARow = 0;
        if ("track".equals(Player.repeat)) playCurrent();
        else advance();
        return true;
    }

    /** Goes on with the next song that can be played, or stops at the end of the list. */
    static void advance() {
        int to = playableFrom(index + 1, 1, false);
        if (to < 0 && "context".equals(Player.repeat)) to = playableFrom(0, 1, false);
        if (to < 0) { stopHere(); return; }
        index = to;
        playCurrent();
    }

    private static void stopHere() {
        Player.playing = false;
        Player.progress = 0;
        Player.notifyAll0();
    }

    /** Detects end-of-single-track in SpotifyWeb SDK when playing a Spotify entry inside a mixed playlist. */
    static void onSpotifyWebState(String trackId, boolean paused, long posMs, long durMs) {
        if (!isActive() || index < 0 || index >= queue.size()) return;
        Player.Track current = queue.get(index);
        if (!SRC_SPOTIFY.equals(sourceOf(current))) return;
        if (SystemClock.elapsedRealtime() - spotifyStartStampMs < 1500L) return;
        if (!paused && posMs > 500L && (spotifyExpectedId.isEmpty() || spotifyExpectedId.equals(trackId))) {
            spotifySawPlaying = true;
            return;
        }
        // Spotify Web Playback SDK signals end of a single-URI queue by pausing at position 0 (or near duration)
        if (spotifySawPlaying && paused && (posMs == 0L || (durMs > 5000L && posMs >= durMs - 1500L))) {
            spotifySawPlaying = false;
            final int g = playGen;
            Spotify.MAIN.post(() -> {
                if (g != playGen || !isActive()) return;
                if (TrackActions.sleepAtSongEnd()) stopHere();
                else onBackendTrackEnded();
            });
        }
    }

    static String activeId() { return activePlaylistId; }
    static String activeName() { return activePlaylistName; }

    /** B1C5: a mixed list from the last run is a mixed list again, so every song goes to its own service. */
    static void restore(List<Player.Track> list, int at, String id, String name) {
        active = true;
        activePlaylistId = id;
        activePlaylistName = name;
        missing.clear();
        original.clear();
        original.addAll(list);
        queue.clear();
        queue.addAll(list);
        index = Math.max(0, Math.min(at, queue.size() - 1));
    }

    /**
     * B1C6: a song of another service was added while one engine plays its own queue. That queue goes on as a mixed
     * list, which sends every song to its own service; the playing song is not touched.
     */
    static void takeOver(List<Player.Track> list, List<Player.Track> plain, int at) {
        restore(list, at, "", Player.playingSourceTitle == null ? "" : Player.playingSourceTitle);
        original.clear();
        original.addAll(plain);
        LocalMusic.loopChanged();   // the next song is no longer prepared by the local player
    }

    static void playRestored(long posMs) {
        LocalMusic.failedInARow = 0;
        playCurrent(posMs);
    }

    private static void playCurrent() { playCurrent(0L); }

    private static void playCurrent(long posMs) {
        if (!isActive() || index < 0 || index >= queue.size()) return;
        playGen++;
        Player.Track track = queue.get(index);
        if (missing.contains(track)) { Player.toast(R.string.playback_failed); return; }
        String src = sourceOf(track);
        String srcUri = activePlaylistId.isEmpty() ? "" : "upl:" + activePlaylistId;
        String srcTitle = activePlaylistName;
        dispatching = true;
        try {
            dispatchCurrent(srcUri, srcTitle, src, track, posMs);
        } finally {
            dispatching = false;
        }
    }

    private static void dispatchCurrent(String srcUri, String srcTitle, String src, Player.Track t, long posMs) {
        Player.playingSourceUri = srcUri;
        Player.playingSourceTitle = srcTitle;
        if (SRC_YTM.equals(src)) {
            spotifyExpectedId = "";
            spotifySawPlaying = false;
            List<Player.Track> one = new ArrayList<>(1);
            one.add(t);
            YouTubeMusic.play(one, 0, srcUri, srcTitle, posMs);
        } else if (SRC_TIDAL.equals(src)) {
            spotifyExpectedId = "";
            spotifySawPlaying = false;
            List<Player.Track> one = new ArrayList<>(1);
            one.add(t);
            Tidal.play(one, 0, srcUri, srcTitle, posMs);
        } else if (SRC_LOCAL.equals(src)) {
            spotifyExpectedId = "";
            spotifySawPlaying = false;
            List<Player.Track> one = new ArrayList<>(1);
            one.add(t);
            LocalMusic.play(one, 0, srcUri, srcTitle, posMs);
        } else {
            // Spotify track inside unified playlist
            spotifyStartStampMs = SystemClock.elapsedRealtime();
            spotifyExpectedId = t.id == null ? "" : t.id;
            spotifySawPlaying = false;
            if (!Spotify.loggedIn()) {
                Player.toast(R.string.login_needed);
                return;
            }
            List<String> oneUri = Collections.singletonList(t.uri);
            Player.playUris(oneUri, 0, t, posMs);
            Player.playingSourceUri = srcUri;
            Player.playingSourceTitle = srcTitle;
        }
    }
}
