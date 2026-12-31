package com.oneuibook.prism;

import android.Manifest;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;
import android.os.SystemClock;
import android.provider.MediaStore;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/** On-device music: MediaStore library + a MediaPlayer that needs no Spotify at all. */
final class LocalMusic {
    private LocalMusic() {}

    static Context app;
    static final List<Player.Track> songs = new ArrayList<>();
    static final Map<String, Integer> allFolders = new LinkedHashMap<>();
    static boolean loaded;
    static final String PREF_MIN_DUR = "local_min_dur_s";
    static final String PREF_EXCLUDED_FOLDERS = "local_excluded_folders";
    static final String FOLDER_URI_PREFIX = "lfolder:";

    static String permission() {
        return Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_AUDIO : Manifest.permission.READ_EXTERNAL_STORAGE;
    }

    static boolean hasPermission(Context c) { return c.checkSelfPermission(permission()) == PackageManager.PERMISSION_GRANTED; }

    static void requestPermission(Activity a) {
        List<String> p = new ArrayList<>();
        p.add(permission());
        if (Build.VERSION.SDK_INT >= 33) p.add(Manifest.permission.POST_NOTIFICATIONS);
        a.requestPermissions(p.toArray(new String[0]), 41);
    }

    static boolean isLocal(Player.Track t) {
        return t != null && t.uri != null && (t.uri.startsWith("content://") || LocalShare.isSharedUri(t.uri));
    }

    /** Songs with more than one file, also while the extra files are hidden. */
    static List<List<Player.Track>> duplicates = new ArrayList<>();

    private static boolean loading;
    private static final List<Runnable> afterLoad = new ArrayList<>();

    /**
     * Loads the library on a background thread (one MediaStore query, no per-file work). Calls made while a load is
     * running just wait for it instead of starting another.
     */
    static void load(Context c, Runnable done) {
        app = c.getApplicationContext();
        if (!NasMusic.available(c) && songs.isEmpty()) { if (done != null) done.run(); return; }
        if (done != null) afterLoad.add(done);
        if (loading) return;
        loading = true;
        Spotify.IO.execute(() -> {
            readLibrary();
        });
    }

    private static void readLibrary() {
        List<Player.Track> l = new ArrayList<>();
        Map<String, Integer> folderCounts = new LinkedHashMap<>();
        String[] cols = {MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.ALBUM_ID, MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.DATE_ADDED, MediaStore.Audio.Media.TRACK, MediaStore.Audio.Media.ALBUM_ARTIST,
                MediaStore.Audio.Media.RELATIVE_PATH, MediaStore.Audio.Media.BUCKET_DISPLAY_NAME,
                MediaStore.Audio.Media.GENRE, MediaStore.Audio.Media.YEAR, MediaStore.Audio.Media.MIME_TYPE,
                MediaStore.Audio.Media.SIZE};
        boolean merge = mergeDiscs(app);
        int nasGeneration = NasMusic.generation();
        if (hasPermission(app)) queryAudio(cols, merge, l, folderCounts);
        NasMusic.append(app, merge, l, folderCounts);
        int minSec = minDurationSec(app);
        long minMs = minSec > 0 ? minSec * 1000L : 0L;
        java.util.Set<String> excluded = excludedFolders(app);
        List<Player.Track> filtered = new ArrayList<>(l.size());
        for (Player.Track t : l) {
            if (excluded.contains(t.folder)) continue;
            if (minMs > 0 && t.duration > 0 && t.duration < minMs) continue;
            filtered.add(t);
        }
        List<List<Player.Track>> twice = Duplicates.groups(filtered);
        if (MainActivity.prefs(app).getBoolean(Duplicates.PREF_HIDE, false)) filtered = Duplicates.bestOnly(filtered);
        final List<Player.Track> library = filtered;
        pickRepresentatives(filtered);
        File coversDir = new File(app.getFilesDir(), "covers");
        Map<String, Long> coverModTimes = new java.util.HashMap<>();
        File[] existingCovers = coversDir.listFiles();
        if (existingCovers != null) {
            for (File f : existingCovers) coverModTimes.put(f.getName(), f.lastModified());
        }
        Map<String, String> artByAlbum = new java.util.HashMap<>();
        for (Player.Track t : filtered) {
            String key = t.albumUri;
            String a = artByAlbum.get(key);
            if (a == null) {
                Long mod = coverModTimes.get(coverFileName(key));
                if (mod != null) {
                    a = "file://" + new File(coversDir, coverFileName(key)).getAbsolutePath() + "?v=" + mod;
                } else {
                    if (NasMusic.isNas(t)) continue;
                    Player.Track r = reps.get(key);
                    if (r == null) r = t;
                    a = ContentUris.withAppendedId(MediaStore.Audio.Albums.EXTERNAL_CONTENT_URI, r.albumId) + "#song=" + r.uri;
                }
                artByAlbum.put(key, a);
            }
            t.art = a;
            t.artSmall = a;
        }
        Spotify.MAIN.post(() -> {
            if (nasGeneration != NasMusic.generation()) {
                Spotify.IO.execute(LocalMusic::readLibrary);
                return;
            }
            allFolders.clear();
            allFolders.putAll(folderCounts);
            songs.clear();
            songs.addAll(library);
            duplicates = twice;
            songsStamp++;
            loaded = true;
            loading = false;
            List<Runnable> cbs = new ArrayList<>(afterLoad);
            afterLoad.clear();
            for (Runnable r : cbs) r.run();
        });
    }

    static int minDurationSec(Context c) {
        if (c == null) return 0;
        return Math.max(0, MainActivity.prefs(c).getInt(PREF_MIN_DUR, 0));
    }

    static java.util.Set<String> excludedFolders(Context c) {
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        if (c == null) return out;
        try {
            org.json.JSONArray arr = new org.json.JSONArray(MainActivity.prefs(c).getString(PREF_EXCLUDED_FOLDERS, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                String f = arr.optString(i, "").trim();
                if (!f.isEmpty()) out.add(f);
            }
        } catch (Exception ignored) {}
        return out;
    }

    static void setExcludedFolders(Context c, java.util.Collection<String> folders) {
        if (c == null) return;
        org.json.JSONArray arr = new org.json.JSONArray();
        if (folders != null) for (String f : folders) if (f != null && !f.trim().isEmpty()) arr.put(f.trim());
        MainActivity.prefs(c).edit().putString(PREF_EXCLUDED_FOLDERS, arr.toString()).apply();
    }

    static String normalizeFolder(String relPath, String bucket) {
        String p = relPath == null ? "" : relPath.trim().replace('\\', '/');
        while (p.endsWith("/")) p = p.substring(0, p.length() - 1);
        while (p.startsWith("/")) p = p.substring(1);
        if (!p.isEmpty()) return p;
        String b = bucket == null ? "" : bucket.trim();
        return b.isEmpty() ? "Internal" : b;
    }

    private static void queryAudio(String[] cols, boolean merge, List<Player.Track> l, Map<String, Integer> folderCounts) {
        try (Cursor cur = app.getContentResolver().query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cols,
                MediaStore.Audio.Media.IS_MUSIC + "!=0", null, MediaStore.Audio.Media.DATE_ADDED + " DESC")) {
            if (cur != null) while (cur.moveToNext()) {
                long id = cur.getLong(0);
                Player.Track t = new Player.Track();
                Uri u = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id);
                t.id = "local:" + id;
                t.uri = u.toString();
                t.name = nz(cur.getString(1), "?");
                String ar = cur.getString(2);
                t.artist = ar == null || "<unknown>".equals(ar) ? app.getString(R.string.unknown_artist) : ar;
                t.album = nz(cur.getString(3), "");
                t.albumId = cur.getLong(4);
                t.artistUri = "lartist:" + t.artist;
                t.duration = cur.getLong(5);
                t.added = cur.getLong(6) * 1000L; // MediaStore counts in seconds
                int tr = cur.isNull(7) ? 0 : cur.getInt(7);
                t.disc = tr >= 1000 ? tr / 1000 : 0;     // MediaStore packs disc × 1000 + track
                t.trackNo = tr % 1000;
                String aa = cur.isNull(8) ? null : cur.getString(8);
                String rel = cur.getColumnCount() > 9 && !cur.isNull(9) ? cur.getString(9) : null;
                String bucket = cur.getColumnCount() > 10 && !cur.isNull(10) ? cur.getString(10) : null;
                t.folder = normalizeFolder(rel, bucket);
                if (cur.getColumnCount() > 13) {
                    t.genre = nz(cur.getString(11), "");
                    t.year = cur.isNull(12) ? 0 : cur.getInt(12);
                    t.lossless = isLossless(cur.getString(13));
                    if (cur.getColumnCount() > 14) t.size = cur.getLong(14);
                }
                folderCounts.put(t.folder, folderCounts.getOrDefault(t.folder, 0) + 1);
                keyAlbum(t, aa, merge);
                l.add(t);
            }
        } catch (Exception ignored) {}
    }

    /** By file type; Apple Lossless shares its type with AAC and counts as compressed. */
    static boolean isLossless(String mime) {
        return mime != null && LOSSLESS.matcher(mime).matches();
    }
    private static final java.util.regex.Pattern LOSSLESS = java.util.regex.Pattern.compile(
            "audio/(x-)?(flac|wav|wave|vnd\\.wave|aiff|aif|ape|wavpack|dsf|dsd|dff|alac)", java.util.regex.Pattern.CASE_INSENSITIVE);

    /** Reads the library again (e.g. after the disc-merge setting changed). */
    static void reload(Context c, Runnable done) {
        loaded = false;
        load(c, done);
    }

    // ---- multi-disc albums: "Name Disc 1" + "Name Disc 2" → one album "Name" ----
    static boolean mergeDiscs(Context c) { return MainActivity.prefs(c).getBoolean("merge_discs", true); }

    /**
     * Trailing disc marker: "Disc 2", "Disk2", "CD 1", "디스크 2", "Disc II", optionally in () [] or after
     * a dash / colon. Group 1 = the album name without it, group 2 = the number (digits or I–X).
     */
    static final java.util.regex.Pattern DISC = java.util.regex.Pattern.compile(
            "^(.*?)[\\s\\-–—:_,]*[\\(\\[]?\\s*(?:disc|disk|cd|디스크)\\s*[\\.#]?\\s*(\\d{1,2}|[ivx]{1,4})\\s*[\\)\\]]?\\s*$",
            java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.UNICODE_CASE);

    /** {base name, disc number} if the album name ends in a disc marker, else null. */
    static Object[] splitDisc(String album) {
        if (album == null) return null;
        String low = album.toLowerCase(java.util.Locale.ROOT);   // most names have no such word: skip the slow pattern
        if (!low.contains("dis") && !low.contains("cd") && !low.contains("디스크")) return null;
        java.util.regex.Matcher m = DISC.matcher(album.trim());
        if (!m.matches()) return null;
        String base = m.group(1).trim();
        if (base.isEmpty()) return null;
        String n = m.group(2);
        int disc;
        if (n.matches("\\d+")) disc = Integer.parseInt(n);
        else disc = roman(n.toUpperCase(java.util.Locale.ROOT));
        return disc <= 0 ? null : new Object[]{base, disc};
    }

    private static int roman(String s) {
        int total = 0, prev = 0;
        for (int i = s.length() - 1; i >= 0; i--) {
            char ch = s.charAt(i);
            int v = ch == 'I' ? 1 : ch == 'V' ? 5 : ch == 'X' ? 10 : 0;
            if (v < prev) total -= v; else { total += v; prev = v; }
        }
        return total;
    }

    /**
     * Album key used for grouping. Plain albums: "lalbum:<MediaStore id>". Disc albums (merging on): one key for the
     * base name + album artist, so every disc lands in the same album; the disc number fills in if the tags lack it.
     */
    static void keyAlbum(Player.Track track, String albumArtist, boolean merge) {
        Object[] d = merge ? splitDisc(track.album) : null;
        if (d == null) {
            track.albumUri = "lalbum:" + track.albumId;
            track.albumGroup = null;
            return;
        }
        String base = (String) d[0];
        if (track.disc == 0) track.disc = (Integer) d[1];
        String who = albumArtist == null || albumArtist.isEmpty() || "<unknown>".equals(albumArtist) ? "" : albumArtist;
        track.albumUri = "lalbumx:" + base.toLowerCase(java.util.Locale.ROOT) + "\u0001" + who.toLowerCase(java.util.Locale.ROOT);
        track.albumGroup = base;
    }

    /** Album key → the track whose artwork stands for the album (first disc, first track). */
    private static final Map<String, Player.Track> reps = new java.util.concurrent.ConcurrentHashMap<>();

    private static void pickRepresentatives(List<Player.Track> l) {
        reps.clear();
        for (Player.Track t : l) {
            Player.Track r = reps.get(t.albumUri);
            if (r == null || order(t) < order(r)) reps.put(t.albumUri, t);
        }
    }

    /** Album order: disc, track number, then the songs without a number by title. */
    static java.util.Comparator<Player.Track> albumOrder() {
        java.text.Collator titles = java.text.Collator.getInstance();
        return (a, b) -> {
            if (a.disc != b.disc) return Integer.compare(a.disc, b.disc);
            int na = a.trackNo == 0 ? Integer.MAX_VALUE : a.trackNo, nb = b.trackNo == 0 ? Integer.MAX_VALUE : b.trackNo;
            return na != nb ? Integer.compare(na, nb) : titles.compare(String.valueOf(a.name), String.valueOf(b.name));
        };
    }

    private static long order(Player.Track t) {
        return (t.disc == 0 ? 0 : t.disc) * 10000L + (t.trackNo == 0 ? 9999 : t.trackNo);
    }

    // ---- artwork: one image per album (not per song), or the user's own cover ----
    /**
     * Where the user's cover for an album is kept. Plain albums keep the old "<id>.jpg" name (covers picked in
     * earlier versions still work); merged disc albums use a hash of their key.
     */
    private static String coverFileName(String albumKey) {
        if (albumKey.startsWith("lalbum:")) return albumKey.substring(7) + ".jpg";
        return "x_" + Integer.toHexString(albumKey.hashCode()) + "_" + albumKey.length() + ".jpg";
    }

    static File coverFile(String albumKey) {
        return new File(new File(app.getFilesDir(), "covers"), coverFileName(albumKey));
    }

    /**
     * Album art key for the image pipeline: the user's cover file if set, else the MediaStore thumbnail of the
     * album's representative song (one key, decoded once, shared by every song of the album, all discs included).
     */
    static void setArt(Player.Track track) {
        File f = coverFile(track.albumUri);
        String a;
        if (f.exists()) a = "file://" + f.getAbsolutePath() + "?v=" + f.lastModified();
        else {
            Player.Track r = reps.get(track.albumUri);
            if (r == null) r = track;
            a = ContentUris.withAppendedId(MediaStore.Audio.Albums.EXTERNAL_CONTENT_URI, r.albumId) + "#song=" + r.uri;
        }
        track.art = a;
        track.artSmall = a;
    }

    /** Called on the main thread with (old art key, new art key) when an album's cover changes. */
    static java.util.function.BiConsumer<String, String> artChanged;

    /** Uses an image the user picked as the cover of the whole album (every song, the player and the notification). */
    static boolean setCover(String albumKey, Uri image) {
        File out = coverFile(albumKey);
        if (!saveSquare(out, image)) return false;
        // decode the new cover off the main thread too, so the swap on screen is instant
        Img.prefetch("file://" + out.getAbsolutePath() + "?v=" + out.lastModified());
        Spotify.MAIN.post(() -> refreshArt(albumKey));
        return true;
    }

    /** Background thread: writes the middle of a picture as a square cover. */
    static boolean saveSquare(File out, Uri image) {
        try {
            out.getParentFile().mkdirs();
            android.graphics.ImageDecoder.Source src = android.graphics.ImageDecoder.createSource(app.getContentResolver(), image);
            Bitmap b = android.graphics.ImageDecoder.decodeBitmap(src, (dec, info, s) -> {
                int max = Math.max(info.getSize().getWidth(), info.getSize().getHeight());
                if (max > 1200) dec.setTargetSampleSize(Math.max(1, max / 1200));
                dec.setAllocator(android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE);
            });
            // square centre crop, like every other cover
            int s = Math.min(b.getWidth(), b.getHeight());
            Bitmap sq = Bitmap.createBitmap(b, (b.getWidth() - s) / 2, (b.getHeight() - s) / 2, s, s);
            try (java.io.FileOutputStream o = new java.io.FileOutputStream(out)) { sq.compress(Bitmap.CompressFormat.JPEG, 92, o); }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    static void clearCover(String albumKey) {
        File f = coverFile(albumKey);
        if (f.exists()) f.delete();
        refreshArt(albumKey);
    }

    static boolean hasCover(String albumKey) { return coverFile(albumKey).exists(); }

    /**
     * Main thread. Re-points every song of the album at the new art key and tells the screen to swap images in place
     * (no page rebuilds: rebuilding every page at once is what froze the home screen).
     */
    static void refreshArt(String albumKey) {
        String old = null;
        for (Player.Track t : songs) if (albumKey.equals(t.albumUri)) { if (old == null) old = t.art; setArt(t); }
        for (Player.Track t : queue) if (albumKey.equals(t.albumUri)) setArt(t);
        String now = null;
        for (Player.Track t : songs) if (albumKey.equals(t.albumUri)) { now = t.art; break; }
        Player.Track cur = Player.track;
        if (cur != null && albumKey.equals(cur.albumUri)) {
            setArt(cur);
            if (now == null) now = cur.art;
            for (Runnable r : new ArrayList<>(Player.trackListeners)) r.run();
            Player.notifyAll0();
        }
        if (artChanged != null && old != null && now != null && !old.equals(now)) artChanged.accept(old, now);
    }

    private static String nz(String s, String d) { return s == null ? d : s; }

    /** Groups songs by album (key = albumUri) or artist (key = artistUri), preserving recency. */
    static Map<String, List<Player.Track>> group(boolean byAlbum) {
        Map<String, List<Player.Track>> m = new LinkedHashMap<>();
        for (Player.Track t : songs) {
            String k = byAlbum ? t.albumUri : t.artistUri;
            List<Player.Track> l = m.get(k);
            if (l == null) { l = new ArrayList<>(); m.put(k, l); }
            l.add(t);
        }
        return m;
    }

    static Map<String, List<Player.Track>> groupByFolder() {
        Map<String, List<Player.Track>> m = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (Player.Track t : songs) {
            String f = t.folder == null || t.folder.isEmpty() ? "Internal" : t.folder;
            List<Player.Track> l = m.get(f);
            if (l == null) { l = new ArrayList<>(); m.put(f, l); }
            l.add(t);
        }
        return m;
    }

    private static final Map<String, List<Player.Track>> idxByUri = new java.util.HashMap<>();
    private static final Map<String, List<Player.Track>> idxByAlbum = new java.util.HashMap<>();
    private static final Map<String, List<Player.Track>> idxByArtist = new java.util.HashMap<>();
    private static final Map<String, List<Player.Track>> idxByFolder = new java.util.HashMap<>();
    private static final Map<String, List<Player.Track>> idxByTitleLower = new java.util.HashMap<>();
    private static int idxSize = -1, idxStamp;
    /** Raised whenever the songs change. */
    static int songsStamp;
    private static Player.Track idxFirst, idxMid, idxLast;

    private static void addIdx(Map<String, List<Player.Track>> map, String key, Player.Track t) {
        if (key == null) return;
        List<Player.Track> l = map.get(key);
        if (l == null) { l = new ArrayList<>(4); map.put(key, l); }
        l.add(t);
    }

    private static void ensureIndex() {
        int n = songs.size();
        Player.Track f = n > 0 ? songs.get(0) : null;
        Player.Track m = n > 2 ? songs.get(n / 2) : null;
        Player.Track last = n > 0 ? songs.get(n - 1) : null;
        if (idxStamp == songsStamp && idxSize == n && idxFirst == f && idxMid == m && idxLast == last) return;
        idxByUri.clear();
        idxByAlbum.clear();
        idxByArtist.clear();
        idxByFolder.clear();
        idxByTitleLower.clear();
        for (int i = 0; i < n; i++) {
            Player.Track t = songs.get(i);
            if (t == null) continue;
            addIdx(idxByUri, t.uri, t);
            addIdx(idxByAlbum, t.albumUri, t);
            addIdx(idxByArtist, t.artistUri, t);
            addIdx(idxByFolder, t.folder, t);
            if (t.name != null) addIdx(idxByTitleLower, t.name.trim().toLowerCase(java.util.Locale.ROOT), t);
        }
        idxStamp = songsStamp;
        idxSize = n;
        idxFirst = f;
        idxMid = m;
        idxLast = last;
    }

    static List<Player.Track> tracksFor(String key) {
        if (key == null) return new ArrayList<>();
        ensureIndex();
        if (key.startsWith(FOLDER_URI_PREFIX)) {
            List<Player.Track> fl = idxByFolder.get(key.substring(FOLDER_URI_PREFIX.length()));
            return fl == null ? new ArrayList<>() : new ArrayList<>(fl);
        }
        List<Player.Track> byAlbum = idxByAlbum.get(key);
        List<Player.Track> byArtist = idxByArtist.get(key);
        if (byAlbum == null && byArtist == null) return new ArrayList<>();
        if (byArtist == null) return new ArrayList<>(byAlbum);
        if (byAlbum == null) return new ArrayList<>(byArtist);
        List<Player.Track> merged = new ArrayList<>(byAlbum.size() + byArtist.size());
        merged.addAll(byAlbum);
        for (Player.Track t : byArtist) if (!merged.contains(t)) merged.add(t);
        return merged;
    }

    /**
     * The song on this phone that an entry from another phone's playlist means: ids differ between phones, so the
     * id counts only together with the title or the exact length. Main thread; null when it isn't here.
     */
    /** B1D6: files without an artist carry a placeholder in the language of the app: "" for it, the name otherwise. */
    static String knownArtist(String name) {
        String who = name == null ? "" : name.trim();
        for (String none : new String[]{"알 수 없는 아티스트", "Unknown artist", "不明なアーティスト", "<unknown>"}) if (none.equalsIgnoreCase(who)) return "";
        return who;
    }

    static Player.Track findSong(String uri, String title, String artist, long durationMs) {
        ensureIndex();
        if (uri != null) {
            List<Player.Track> byUri = idxByUri.get(uri);
            if (byUri != null) {
                for (Player.Track t : byUri) {
                    boolean sameLength = durationMs > 0 && Math.abs(t.duration - durationMs) < 500L;
                    if (sameText(title, t.name) || sameLength) return t;
                }
            }
        }
        if (title != null) {
            List<Player.Track> byTitle = idxByTitleLower.get(title.trim().toLowerCase(java.util.Locale.ROOT));
            if (byTitle != null) {
                for (Player.Track t : byTitle) {
                    boolean lengthFits = durationMs <= 0 || t.duration <= 0 || Math.abs(t.duration - durationMs) <= 3000L;
                    if (lengthFits && sameText(title, t.name) && sameText(knownArtist(artist), knownArtist(t.artist))) return t;
                }
            }
        }
        return null;
    }

    private static boolean sameText(String a, String b) {
        return a != null && b != null && a.trim().equalsIgnoreCase(b.trim());
    }

    static Widgets.Item item(Player.Track t) {
        Widgets.Item i = new Widgets.Item();
        i.type = "ltrack";
        i.id = t.id;
        i.uri = t.uri;
        i.title = t.name;
        i.subtitle = t.artist;
        i.image = t.artSmall;
        i.track = t;
        return i;
    }

    /** B1D9: the albums with a song of this artist, newest first, without {@code except}. */
    static List<Widgets.Item> albumsOf(String artistUri, String except) {
        List<Widgets.Item> out = new ArrayList<>();
        Map<String, Integer> years = new java.util.HashMap<>();
        for (Player.Track t : tracksFor(artistUri)) {
            if (t.albumUri == null || t.albumUri.equals(except) || knownArtist(t.artist).isEmpty() || String.valueOf(t.album).isEmpty()) continue;
            Integer known = years.get(t.albumUri);
            if (known == null) out.add(group(t.albumUri, tracksFor(t.albumUri), true));
            years.put(t.albumUri, Math.max(known == null ? 0 : known, t.year));
        }
        out.sort((a, b) -> Integer.compare(years.get(b.uri), years.get(a.uri)));
        for (Widgets.Item a : out) if (years.get(a.uri) > 0) a.subtitle = String.valueOf(years.get(a.uri));
        return out;
    }

    static Widgets.Item group(String key, List<Player.Track> l, boolean album) {
        Widgets.Item i = new Widgets.Item();
        Player.Track f = l.get(0);
        i.type = album ? "lalbum" : "lartist";
        i.id = key;
        i.uri = key;
        i.title = album ? (f.albumGroup != null ? f.albumGroup : f.album.isEmpty() ? f.name : f.album) : f.artist;
        i.subtitle = album ? f.artist : "";
        i.image = f.art;
        i.count = l.size();
        return i;
    }

    // ================================================================ playback engine
    static MediaPlayer mp;
    static final List<Player.Track> queue = new ArrayList<>();
    static final List<Player.Track> original = new ArrayList<>();
    static int index;
    private static AudioManager am;
    private static AudioFocusRequest focus;
    static MediaSession session;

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
        if (list.isEmpty()) return;
        Player.restoredPending = false;
        UnifiedPlaylist.clearActive();
        if (!UnifiedPlaylist.isActive()) failedInARow = 0;
        Player.clearOverrideRemote();
        // switching from Spotify / YouTube Music / TIDAL: pause them so two engines never play together
        if (!Player.local() && !Player.ytm() && !Player.tidal() && Player.playing && Spotify.loggedIn()) Spotify.send("PUT", "/me/player/pause", null, null);
        YouTubeMusic.stopForOther();
        Tidal.stopForOther();
        Player.playingSourceUri = sourceUri;
        Player.playingSourceTitle = sourceTitle;
        if (!preserveOrder) Player.repeat = Spotify.prefs.getString("repeat", "off");
        original.clear();
        original.addAll(list);
        queue.clear();
        queue.addAll(list);
        index = Math.max(0, Math.min(idx, list.size() - 1));
        if (!preserveOrder && Player.shuffle) shuffleRest();
        start(Math.max(0L, seekMs));
    }

    /** B1D7: {@code seed} with {@code next} after it; when it plays already it goes on, and only what follows changes. */
    static void playWith(Player.Track seed, List<Player.Track> next, String title) {
        List<Player.Track> list = new ArrayList<>(next);
        Player.Track now = current();
        boolean playsNow = Player.local() && !UnifiedPlaylist.isActive() && Player.overrideRemote == null && mp != null && now != null && seed.id.equals(now.id);
        list.add(0, playsNow ? now : seed);
        if (!playsNow) { play(list, 0, null, title); return; }
        Player.playingSourceUri = null;
        Player.playingSourceTitle = title;
        queue.clear();
        queue.addAll(list);
        original.clear();
        original.addAll(list);
        index = 0;
        loopChanged();
        if (app != null) SessionState.saveSoon(app);
        Player.notifyAll0();
    }

    private static void shuffleRest() {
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

    private static int startGen;
    /** Songs in a row that could not be played; the queue gives up at {@link #MAX_FAILED_IN_A_ROW}. */
    static int failedInARow;
    private static final int MAX_FAILED_IN_A_ROW = 10;
    /** A call or a spoken direction paused the music: it goes on when the sound comes back. */
    private static boolean resumeOnFocus;

    private static void start(long seekTo) {
        final int gen = ++startGen;
        resumeOnFocus = false;
        Player.Track t = queue.get(index);
        release();
        long left = seekTo > 0 ? 0 : LongSongs.placeOf(t);
        if (left > 0) seekTo = left;
        else if (seekTo <= 0) seekTo = SilenceSkip.startOf(t);
        LongSongs.opened(t);
        boolean shared = LocalShare.isSharedTrack(t);
        boolean changed = Player.track == null || !t.id.equals(Player.track.id);
        Player.track = t;
        Player.playing = true;
        Player.progress = seekTo;
        Player.stamp = SystemClock.elapsedRealtime();
        String shPeer = shared ? LocalShare.sharePeerName(t) : "";
        Player.deviceName = !shPeer.isEmpty() ? app.getString(R.string.local_share_badge, shPeer) : app.getString(R.string.this_device);
        Player.liked = false;
        if (shared && !NasMusic.isNas(t) && (t.art == null || t.art.isEmpty())) {
            LocalShare.fetchArtAsync(app, t);
        }
        if (changed) {
            Recap.recordPlay(app, t);
            if (TrackActions.announceTrack()) {
                // the sleep timer ended with the previous song: show this one, play it when asked to
                Player.playing = false;
                Player.notifyAll0();
                PlaybackService.update(app);
                return;
            }
        }
        Player.notifyAll0();
        PlaybackService.update(app);
        if (left > 0) Player.toast(app.getString(R.string.resume_long_from, Ui.time(left)));

        if (startShared(shared, t, gen, seekTo)) return;
        attachAndPrepareMediaPlayer(null, Uri.parse(t.uri), false, seekTo);
    }

    private static boolean startShared(boolean shared, Player.Track track, int gen, long seekTo) {
        if (shared) {
            final LocalShare.RemoteMediaDataSource ds;
            try {
                ds = new LocalShare.RemoteMediaDataSource(track);
            } catch (Exception e) {
                onPlaybackFailed();
                return true;
            }
            Spotify.IO.execute(() -> {
                try {
                    ds.prefetchInitial();
                } catch (Throwable err) {
                    try { ds.close(); } catch (Throwable ignored) {}
                    Spotify.MAIN.post(() -> {
                        if (gen != startGen) return;
                        onPlaybackFailed();
                    });
                    return;
                }
                Spotify.MAIN.post(() -> {
                    if (gen != startGen) { try { ds.close(); } catch (Throwable ignored) {} return; }
                    attachAndPrepareMediaPlayer(ds, null, true, seekTo);
                });
            });
            return true;
        }
        return false;
    }

    private static void attachAndPrepareMediaPlayer(LocalShare.RemoteMediaDataSource remoteDs, Uri localUri, boolean shared, long seekTo) {
        // bit-perfect / direct USB output must be set before the player opens its stream
        if (!shared && localUri != null) {
            try { BitPerfect.prepare(app, localUri); } catch (Exception ignored) {}
        }
        mp = new MediaPlayer();
        boolean bpBypass = !shared && BitPerfect.enabled(app) && BitPerfect.isActive();
        preferDirectOutput(bpBypass);
        mp.setWakeMode(app, android.os.PowerManager.PARTIAL_WAKE_LOCK);
        if (wirePlayer(shared, remoteDs, localUri, seekTo)) return;
        mp.prepareAsync();
    }

    private static void preferDirectOutput(boolean bpBypass) {
        if (bpBypass) {
            // Attaching AudioEffect (EQ/NPU) forces AudioFlinger out of BIT_PERFECT / direct USB into 48kHz mixer!
            try { Eq.release(); } catch (Throwable ignored) {}
            try { NpuAudio.release(); } catch (Throwable ignored) {}
            try { mp.setPreferredDevice(BitPerfect.activeDevice); } catch (Throwable ignored) {}
        } else {
            // 10-band equalizer & Bit-Perfect Assist ride on this player's audio session
            try { Eq.attach(app, mp.getAudioSessionId()); } catch (Throwable ignored) {}
            try { NpuAudio.attachLocalSession(app, mp.getAudioSessionId()); } catch (Throwable ignored) {}
            applyChannelBalance();
            OutputSheet.applyRoute(mp);
        }
    }

    private static boolean wirePlayer(boolean shared, LocalShare.RemoteMediaDataSource remoteDs, Uri localUri, long seekTo) {
        mp.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
        try {
            if (shared && remoteDs != null) {
                mp.setDataSource(remoteDs);
            } else if (localUri != null) {
                mp.setDataSource(app, localUri);
            } else {
                throw new IllegalStateException("No audio source");
            }
        } catch (Exception e) {
            if (remoteDs != null) try { remoteDs.close(); } catch (Throwable ignored) {}
            onPlaybackFailed();
            return true;
        }
        mp.setOnPreparedListener(p -> {
            if (seekTo > 0) p.seekTo((int) seekTo);
            // the song starts at its own level instead of dropping to it a moment later
            ReplayGain.whenKnown(app, current(), () -> {
                if (p != mp) return;
                applyChannelBalance();
                if (requestFocus()) { p.start(); applySpeed(); }
                sync();
                Transitions.arm();
                silenceChanged();
            });
        });
        listen(mp);
        return false;
    }

    /** What every player of the queue reports: the song ended, or it could not be played. */
    private static void listen(MediaPlayer p) {
        p.setOnCompletionListener(done -> { if (done == mp) onComplete(); });
        p.setOnErrorListener((bad, what, x) -> {
            if (bad != mp) { Transitions.dropNext(); return true; }
            // a control pressed while the song was still opening, or Android's player restarting: not the song's fault
            if (what == NOT_READY || what == MediaPlayer.MEDIA_ERROR_SERVER_DIED) showPlaybackFailed();
            else onPlaybackFailed();
            return true;
        });
    }

    /** MediaPlayer's INVALID_OPERATION. */
    private static final int NOT_READY = -38;

    private static void showPlaybackFailed() {
        Player.playing = false;
        Player.notifyAll0();
        Player.toast(R.string.playback_failed);
    }

    /** The current song can't be played: says so and goes on with the next one, unless nothing seems to play at all. */
    private static void onPlaybackFailed() {
        boolean wanted = Player.playing && !"track".equals(Player.repeat);
        showPlaybackFailed();
        if (!wanted) return;
        if (++failedInARow >= MAX_FAILED_IN_A_ROW) { failedInARow = 0; return; }
        final int gen = startGen;
        Spotify.MAIN.post(() -> { if (gen == startGen) skipFailed(); });
    }

    private static void skipFailed() {
        if (UnifiedPlaylist.isActive()) { UnifiedPlaylist.advance(); return; }
        if (index + 1 < queue.size()) { index++; start(0); }
        else if ("context".equals(Player.repeat) && queue.size() > 1) { index = 0; start(0); }
        else failedInARow = 0;
    }

    static void applyChannelBalance() {
        if (mp == null || app == null) return;
        if (BitPerfect.enabled(app) && BitPerfect.isActive()) return;
        level(mp, current(), 1f);
    }

    private static Player.Track current() { return index >= 0 && index < queue.size() ? queue.get(index) : Player.track; }

    /** Channel balance and the song's own volume leveling, times {@code g} (a crossfade under way). */
    private static void level(MediaPlayer p, Player.Track t, float g) {
        if (p == null) return;
        float[] lr = app == null ? new float[]{1f, 1f} : BitPerfect.channelGains(app);
        float k = g * ReplayGain.factor(app, t, inAlbumOrder(t));
        try { p.setVolume(lr[0] * k, lr[1] * k); } catch (Throwable ignored) {}
    }

    /** Volume leveling was switched: the song that plays now has to be read first. */
    static void levelingChanged() { ReplayGain.whenKnown(app, current(), LocalMusic::applyChannelBalance); }

    /** Played next to another song of its album, unshuffled: the album's own differences in loudness stay. */
    private static boolean inAlbumOrder(Player.Track t) {
        int i = queue.indexOf(t);
        if (Player.shuffle || i < 0) return false;
        return i > 0 && Transitions.sameAlbum(queue.get(i - 1), t) || i + 1 < queue.size() && Transitions.sameAlbum(t, queue.get(i + 1));
    }

    private static void onComplete() {
        failedInARow = 0;
        LongSongs.forget(current());
        if (TrackActions.sleepAtSongEnd()) { Transitions.dropNext(); Player.playing = false; Player.progress = 0; sync(); return; }
        if (AbRepeat.active()) { start(AbRepeat.a); return; }
        if (Transitions.takeOverGapless()) return;
        if (UnifiedPlaylist.onBackendTrackEnded()) return;
        if ("track".equals(Player.repeat)) { start(0); return; }
        if (index + 1 < queue.size()) { index++; start(0); }
        else if ("context".equals(Player.repeat)) { index = 0; start(0); }
        else if (Spotify.prefs.getBoolean("autoplay", true) && songs.size() > 1) {
            // autoplay: keep going with songs like the last one instead of stopping
            List<Player.Track> next = SimilarSongs.after(current(), songs, queue);
            queue.addAll(next);
            original.addAll(next);
            index++;
            start(0);
        }
        else { Player.playing = false; Player.progress = 0; sync(); }
    }

    private static boolean requestFocus() {
        if (am == null) am = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
        if (focus == null) {
            focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setOnAudioFocusChangeListener(LocalMusic::onFocusChange).build();
        }
        return am.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
    }

    private static void onFocusChange(int change) {
        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            boolean interrupted = false;
            try { if (mp != null && mp.isPlaying()) { mp.pause(); interrupted = true; } } catch (IllegalStateException ignored) {}
            resumeOnFocus = change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT && (interrupted || resumeOnFocus);
            sync();
        } else if (change == AudioManager.AUDIOFOCUS_GAIN && resumeOnFocus) {
            resumeOnFocus = false;
            if (mp == null || !isLocal(Player.track)) return;
            try { mp.start(); } catch (IllegalStateException ignored) {}
            applySpeed();
            sync();
        }
    }

    /** Earphones unplugged or Bluetooth gone: what plays inside Prism must not go on out loud. */
    static void onOutputGone() {
        resumeOnFocus = false;
        if (!Player.playing || Player.overrideRemote != null) return;
        if (isLocal(Player.track) || YouTubeMusic.isYtm(Player.track) || Tidal.isTidal(Player.track) || PlaybackService.inApp()) {
            Player.toggle();
            HeadphoneResume.stopped(app != null ? app : Img.appContext, Player.track);
        }
    }

    /** Copies MediaPlayer state into the shared Player fields and refreshes UI + notification. */
    /** Hand-off to Spotify: stop the device player completely and give up audio focus. */
    static void stopForOther() {
        startGen++;
        resumeOnFocus = false;
        if (mp == null) return;
        release();
        if (am != null && focus != null) am.abandonAudioFocusRequest(focus);
        // Spotify plays through the normal mixer: give the USB output back
        try { BitPerfect.clear(app); } catch (Exception ignored) {}
    }

    static void sync() {
        // only report into the shared player state while an on-device song is the current one
        if (!isLocal(Player.track)) return;
        if (mp != null) {
            try {
                Player.playing = mp.isPlaying();
                Player.progress = mp.getCurrentPosition();
            } catch (IllegalStateException ignored) {}
        }
        Player.stamp = SystemClock.elapsedRealtime();
        Transitions.playbackChanged();
        if (mp != null) LongSongs.follow(Player.playing, Player.progress);
        AbRepeat.check();
        Player.notifyAll0();
        PlaybackService.update(app);
    }

    /** B1C4: playback speed of music on this device, kept until Prism is closed. The pitch stays the same. */
    static final float[] SPEEDS = {0.5f, 0.75f, 0.9f, 1f, 1.1f, 1.25f, 1.5f, 2f};
    static float speed = 1f;

    /** Bit-Perfect output hands the file's own samples to the DAC, so there is nothing that could stretch them. */
    static boolean speedAvailable() { return isLocal(Player.track) && !(app != null && BitPerfect.enabled(app) && BitPerfect.isActive()); }

    static void setSpeed(float s) {
        Player.progress = Player.position();   // the time so far ran at the old speed
        Player.stamp = SystemClock.elapsedRealtime();
        Transitions.finishFade();
        speed = s;
        applySpeed();
        Transitions.arm();   // the prepared next song would start at normal speed
        sync();
    }

    /** Setting the speed of a paused player would start it, so this waits for the next start. */
    private static void applySpeed() {
        if (mp == null) return;
        try {
            if (!mp.isPlaying()) return;
            float want = speedAvailable() ? speed : 1f;
            if (Math.abs(mp.getPlaybackParams().getSpeed() - want) < 0.001f) return;
            mp.setPlaybackParams(new android.media.PlaybackParams().setSpeed(want).setPitch(1f));
        } catch (RuntimeException e) {
            speed = 1f;   // this output cannot do it: the clock must not run ahead of the sound
        }
    }

    static void toggle() {
        if (mp == null) { if (!queue.isEmpty()) start(Player.progress); return; }
        resumeOnFocus = false;
        Transitions.finishFade();
        try {
            if (mp.isPlaying()) mp.pause();
            else if (requestFocus()) { mp.start(); applySpeed(); }
        } catch (IllegalStateException ignored) {}
        sync();
    }

    static void next() {
        if (queue.isEmpty()) return;
        failedInARow = 0;
        index = (index + 1) % queue.size();
        start(0);
    }

    static void prev() {
        if (queue.isEmpty()) return;
        if (Player.position() > 3000) { seek(0); return; }
        failedInARow = 0;
        index = (index - 1 + queue.size()) % queue.size();
        start(0);
    }

    /** Skipping silence was switched on, or a song has just begun: its silence is looked for, and left if it still plays. */
    static void silenceChanged() {
        final Player.Track t = current();
        if (mp == null || !SilenceSkip.on() || t == null) return;
        SilenceSkip.whenKnown(t, () -> {
            if (mp == null || t != current() || AbRepeat.started()) return;
            try { if (mp.isPlaying() && mp.getCurrentPosition() < SilenceSkip.startOf(t)) jump(SilenceSkip.startOf(t)); } catch (IllegalStateException ignored) {}
            if (SilenceSkip.endOf(t) > 0) Transitions.watchEnd();
        });
    }

    /** A part of the song is repeated, or no longer: the next song is prepared again, or let go. */
    static void loopChanged() { if (mp != null) Transitions.arm(); }

    static void seek(long ms) {
        AbRepeat.sought(ms);
        jump(AbRepeat.started() ? ms : Math.max(ms, SilenceSkip.startOf(current())));
    }

    static void jump(long ms) {
        Transitions.finishFade();
        LongSongs.jumped(ms);
        try { if (mp != null) mp.seekTo((int) ms); } catch (IllegalStateException ignored) {}
        Player.progress = ms;
        sync();
    }

    /** Reopens the current on-device song at its position (output format changes apply to new streams only). */
    static void reopen() {
        if (mp == null || queue.isEmpty() || !isLocal(Player.track)) return;
        boolean was = Player.playing;
        long at = Player.position();
        start(at);
        if (!was) {
            // keep it paused: start() plays once prepared
            mp.setOnPreparedListener(p -> { p.seekTo((int) at); Player.playing = false; sync(); });
            mp.setOnErrorListener((p, what, x) -> { showPlaybackFailed(); return true; });
        }
    }

    static List<Player.Track> fullQueue() {
        return new ArrayList<>(queue);
    }

    static int currentIndex() {
        return index;
    }

    static void jumpTo(int absIndex) {
        if (absIndex < 0 || absIndex >= queue.size()) return;
        failedInARow = 0;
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
        Transitions.dropNext();
        if (app != null) SessionState.saveSoon(app);
    }

    static void enqueue(List<Player.Track> songs, boolean next) {
        QueueOrder.insert(original, queue, index, songs, next);
        Transitions.dropNext();   // the song prepared for a gapless change may no longer be the next one
        if (app != null) SessionState.saveSoon(app);
    }

    static void clearUpcoming() {
        QueueOrder.clearAfter(original, queue, index);
        Transitions.dropNext();
        if (app != null) SessionState.saveSoon(app);
    }

    static void removeFromQueue(int at) {
        int n = queue.size();
        if (at < 0 || at >= n || at == index) return;
        QueueOrder.removed(original, queue, queue.remove(at));
        if (at < index) index--;
        Transitions.dropNext();
        if (app != null) SessionState.saveSoon(app);
    }

    private static void release() {
        Transitions.cancel();
        if (mp != null) { try { LongSongs.at(mp.getCurrentPosition()); } catch (IllegalStateException ignored) {} }
        LongSongs.opened(null);
        if (mp != null) { try { mp.release(); } catch (Exception ignored) {} mp = null; }
    }

    // ================================================================ gapless playback + crossfade
    static final String PREF_GAPLESS = "gapless";
    static final String PREF_CROSSFADE = "crossfade_s";
    /** Songs of one album play into each other without a fade (live albums, DJ mixes, classical movements). */
    static final String PREF_CROSSFADE_ALBUM = "crossfade_keep_album";
    static final int CROSSFADE_MAX_S = 12;

    static boolean gaplessOn() { return Spotify.prefs == null || Spotify.prefs.getBoolean(PREF_GAPLESS, true); }

    static int crossfadeSeconds() {
        int s = Spotify.prefs == null ? 0 : Spotify.prefs.getInt(PREF_CROSSFADE, 0);
        return Math.max(0, Math.min(CROSSFADE_MAX_S, s));
    }

    /**
     * The next song of the queue opens while this one plays, on the same audio session (so the equalizer and
     * Bit-Perfect Assist go on without a gap). Gapless: Android hands over at the last sample
     * ({@link MediaPlayer#setNextMediaPlayer}). Crossfade: the next one starts {@code n} seconds before the end
     * and the two volumes cross. Songs from another phone, Bit-Perfect output and shared playlists play as before.
     */
    static final class Transitions {
        private Transitions() {}

        private static MediaPlayer next;
        private static String nextId;
        private static int nextIndex = -1;
        private static boolean nextReady, linked, fadeMode;
        private static MediaPlayer fading;
        private static Player.Track fadingTrack;
        private static long fadeStart;
        private static int fadeMs;
        private static final long TICK_MS = 200;

        // arm() can run inside tick() after a queue edit or handover. Keep just one callback.
        private static boolean watching, scheduled;
        private static final Runnable TICK = new Runnable() {
            @Override public void run() {
                scheduled = false;
                if (!watching || mp == null || !Player.playing || fading != null) return;
                tick();
                if (watching && !scheduled && mp != null && Player.playing && fading == null)
                    schedule(tickDelay());
            }
        };

        private static void schedule(long delay) {
            scheduled = true;
            Spotify.MAIN.postDelayed(TICK, delay);
        }

        private static void unschedule() {
            Spotify.MAIN.removeCallbacks(TICK);
            scheduled = false;
        }

        static void playbackChanged() {
            if (!watching) return;
            if (!Player.playing || mp == null) unschedule();
            else if (!scheduled && fading == null) schedule(0);
        }

        private static final Runnable RAMP = new Runnable() {
            @Override public void run() {
                if (fading == null || mp == null) return;
                float k = Math.min(1f, (SystemClock.elapsedRealtime() - fadeStart) / (float) Math.max(1, fadeMs));
                // equal-power curve: the overall loudness stays even through the cross
                level(mp, current(), (float) Math.sin(k * Math.PI / 2));
                level(fading, fadingTrack, (float) Math.cos(k * Math.PI / 2));
                if (k >= 1f) finishFade();
                else Spotify.MAIN.postDelayed(this, 40);
            }
        };

        /** The index the queue goes on with after the current song, or -1. */
        static int upcoming() {
            if (queue.isEmpty() || "track".equals(Player.repeat)) return -1;
            if (index + 1 < queue.size()) return index + 1;
            return "context".equals(Player.repeat) && queue.size() > 1 ? 0 : -1;
        }

        static boolean eligible(Player.Track cur, Player.Track nxt) {
            if (cur == null || nxt == null || !isLocal(cur) || !isLocal(nxt)) return false;
            if (LocalShare.isSharedTrack(cur) || LocalShare.isSharedTrack(nxt)) return false;
            if (UnifiedPlaylist.isActive()) return false;
            if (AbRepeat.active()) return false;   // the end of the song is not reached
            if (TrackActions.sleepsAtSongEnd()) return false;   // nothing follows; a crossfade would cut this song's end
            if (LongSongs.placeOf(nxt) > 0) return false;   // it does not start at its beginning
            if (speed != 1f) return false;   // each song sets its own speed when it starts
            if (app != null && BitPerfect.enabled(app) && BitPerfect.isActive()) return false;
            return gaplessOn() || crossfadeSeconds() > 0;
        }

        /** Crossfade between these two songs (else gapless): off for songs of one album when the user asked so. */
        static boolean shouldFade(Player.Track cur, Player.Track nxt) {
            int s = crossfadeSeconds();
            if (s <= 0) return false;
            if (cur.duration > 0 && cur.duration < s * 3000L) return false;
            boolean keepAlbum = Spotify.prefs == null || Spotify.prefs.getBoolean(PREF_CROSSFADE_ALBUM, true);
            return !(keepAlbum && sameAlbum(cur, nxt));
        }

        static boolean sameAlbum(Player.Track a, Player.Track b) {
            return a.albumUri != null && a.albumUri.equals(b.albumUri);
        }

        /** Called once the current song plays: opens the next one. */
        static void arm() {
            dropNext();
            unschedule();
            watching = false;
            if (mp == null || queue.isEmpty()) return;
            openNext();
            if (next != null || musicEnd() > 0) watchEnd();
        }

        /** B1E5: silence at the end of the playing song is known: the check has to run, also when no song follows. */
        static void watchEnd() {
            unschedule();
            watching = true;
            if (mp != null && Player.playing && fading == null) schedule(TICK_MS);
        }

        /** Where the playing song's music is over when only silence follows, or 0. */
        private static long musicEnd() { return AbRepeat.active() ? 0 : SilenceSkip.endOf(current()); }

        private static void openNext() {
            int ni = upcoming();
            Player.Track cur = queue.get(index), nxt = ni < 0 ? null : queue.get(ni);
            if (ni < 0 || !eligible(cur, nxt)) return;
            fadeMode = shouldFade(cur, nxt);
            if (!fadeMode && !gaplessOn()) return;
            MediaPlayer p = new MediaPlayer();
            try {
                p.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
                p.setAudioSessionId(mp.getAudioSessionId());
                p.setWakeMode(app, android.os.PowerManager.PARTIAL_WAKE_LOCK);
                p.setDataSource(app, Uri.parse(nxt.uri));
            } catch (Exception e) {
                try { p.release(); } catch (Exception ignored) {}
                return;
            }
            next = p;
            nextId = nxt.id;
            nextIndex = ni;
            listen(p);
            p.setOnPreparedListener(ready -> {
                if (ready != next) return;
                SilenceSkip.whenKnown(nxt, () -> {
                    if (ready != next) return;
                    long begin = SilenceSkip.startOf(nxt);
                    if (begin <= 0) { follow(ready, nxt); return; }
                    ready.setOnSeekCompleteListener(p1 -> {
                        ready.setOnSeekCompleteListener(null);
                        if (ready == next) follow(ready, nxt);
                    });
                    ready.seekTo((int) begin);
                });
            });
            p.prepareAsync();
        }

        /** The opened song stands at its beginning: it may follow now. */
        private static void follow(MediaPlayer ready, Player.Track nxt) {
                nextReady = true;
                // Android starts it on its own: its level has to be right before that
                ReplayGain.whenKnown(app, nxt, () -> { if (ready == next) level(ready, nxt, 1f); });
                if (fadeMode) return;
                try { mp.setNextMediaPlayer(ready); linked = true; } catch (Exception e) { linked = false; }
        }

        /** The queue changed under the prepared song (added, moved, shuffled): the next one is opened again. */
        private static boolean stale() {
            int ni = upcoming();
            return ni != nextIndex || ni < 0 || ni >= queue.size() || !queue.get(ni).id.equals(nextId);
        }

        /**
         * B1B5 battery: the check ran five times a second for the whole song. Only a crossfade needs that, and only
         * when its start is near; otherwise once a second is enough to notice a changed queue.
         */
        private static long tickDelay() {
            boolean fades = fadeMode && nextReady && next != null;
            long end = musicEnd();
            if (fading != null || !fades && end <= 0) return 1000L;
            try {
                if (!mp.isPlaying()) return 1000L;
                long left = (end > 0 ? end : mp.getDuration()) - mp.getCurrentPosition() - (fades ? crossfadeSeconds() * 1000L : 0);
                if (speed > 1f) left = (long) (left / speed);
                return left > 3000L ? Math.min(1000L, left - 2000L) : TICK_MS;
            } catch (IllegalStateException e) { return TICK_MS; }
        }

        private static void tick() {
            if (fading != null) return;
            if (next != null && stale()) { arm(); return; }
            if (next == null && upcoming() >= 0 && eligible(Player.track, queue.get(upcoming()))
                    && (gaplessOn() || shouldFade(Player.track, queue.get(upcoming())))) { arm(); return; }
            boolean fades = fadeMode && nextReady && next != null;
            long end = musicEnd();
            if (!fades && end <= 0) return;
            try {
                if (!mp.isPlaying()) return;
                int dur = end > 0 ? (int) end : mp.getDuration(), pos = mp.getCurrentPosition();
                if (!fades) { if (pos >= end) skipRest(); return; }
                int want = crossfadeSeconds() * 1000;
                if (dur > 0 && want > 0 && pos >= dur - want) beginFade(Math.max(400, dur - pos));
            } catch (IllegalStateException ignored) {}
        }

        /** Only silence is left of this song: go on as if it had ended here. */
        private static void skipRest() {
            if (next != null && nextReady && !stale() && !TrackActions.sleepsAtSongEnd()) {
                try { if (linked) mp.setNextMediaPlayer(null); } catch (Exception ignored) {}
                linked = false;
                beginFade(40);
                return;
            }
            MediaPlayer ending = mp;
            mp.pause();
            onComplete();
            // nothing followed: Play starts the song again, as after a real end
            if (mp == ending) try { mp.seekTo((int) SilenceSkip.startOf(current())); } catch (IllegalStateException ignored) {}
        }

        private static void beginFade(int ms) {
            fading = mp;
            fadingTrack = current();
            fading.setOnCompletionListener(done -> finishFade());
            mp = next;
            next = null;
            index = nextIndex;
            fadeMs = ms;
            fadeStart = SystemClock.elapsedRealtime();
            level(mp, current(), 0f);
            try { mp.start(); } catch (IllegalStateException e) { finishFade(); return; }
            OutputSheet.applyRoute(mp);
            becameCurrent();
            Spotify.MAIN.post(RAMP);
        }

        /** Ends a running crossfade at once: the old song stops, the new one plays at full volume. */
        static void finishFade() {
            Spotify.MAIN.removeCallbacks(RAMP);
            if (fading == null) return;
            MediaPlayer old = fading;
            fading = null;
            try { old.release(); } catch (Exception ignored) {}
            if (mp != null) level(mp, current(), 1f);
            arm();
        }

        /** Gapless hand-over: Android already started the next player at the last sample. */
        static boolean takeOverGapless() {
            if (next == null || !linked || !nextReady || stale()) { dropNext(); return false; }
            MediaPlayer old = mp;
            mp = next;
            next = null;
            index = nextIndex;
            try { old.release(); } catch (Exception ignored) {}
            applyChannelBalance();
            OutputSheet.applyRoute(mp);
            becameCurrent();
            arm();
            return true;
        }

        /** What {@link #start} does for a new song, without opening anything. */
        private static void becameCurrent() {
            Player.Track t = queue.get(index);
            LongSongs.forget(Player.track);   // played to its end
            LongSongs.opened(t);
            Player.track = t;
            Player.playing = true;
            Player.progress = 0;
            Player.stamp = SystemClock.elapsedRealtime();
            Player.deviceName = app.getString(R.string.this_device);
            Player.liked = false;
            Recap.recordPlay(app, t);
            nextReady = false;
            linked = false;
            Player.notifyAll0();
            PlaybackService.update(app);
        }

        static void dropNext() {
            if (next != null) {
                try { if (linked && mp != null) mp.setNextMediaPlayer(null); } catch (Exception ignored) {}
                try { next.release(); } catch (Exception ignored) {}
            }
            next = null;
            nextId = null;
            nextIndex = -1;
            nextReady = false;
            linked = false;
        }

        static void cancel() {
            watching = false;
            unschedule();
            Spotify.MAIN.removeCallbacks(RAMP);
            if (fading != null) { try { fading.release(); } catch (Exception ignored) {} fading = null; }
            dropNext();
        }

        static boolean fading() { return fading != null; }
    }

    // ================================================================ foreground service + media notification
    /**
     * The one media session, made on first need — by the playback notification or by Android Auto's browser —
     * with the app context so it outlives either of them.
     */
    static synchronized MediaSession ensureSession(Context c) {
        if (session != null) return session;
        Context ctx = c.getApplicationContext();
        session = new MediaSession(ctx, "prism");
        session.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        // B1B5: Wear OS builds its media ongoing activity (watch face chip, recents) from the session activity;
        // without one the watch showed the system Media Controls instead of Prism
        session.setSessionActivity(PendingIntent.getActivity(ctx, 9, new Intent(ctx, FormFactor.isWatch(ctx) ? WatchActivity.class : MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE));
        // always route hardware volume keys to local STREAM_MUSIC (never a remote Spotify Connect speaker)
        session.setPlaybackToLocal(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
        session.setCallback(new MediaSession.Callback() {
            // route through Player so both on-device and in-app Spotify playback respond
            @Override public void onPlay() {
                if (Player.track == null) { PrismBrowser.playSomething(ctx); return; }
                if (!Player.playing) Player.toggle();
            }
            @Override public void onPause() { if (Player.playing) Player.toggle(); }
            @Override public void onSkipToNext() { Player.next(); }
            @Override public void onSkipToPrevious() { Player.prev(); }
            @Override public void onSeekTo(long pos) { Player.seek(pos); }
            // B1B4: Android Auto, the TV remote and assistants pick songs from the library or ask by voice
            @Override public void onPlayFromMediaId(String mediaId, android.os.Bundle extras) { PrismBrowser.playMediaId(ctx, mediaId); }
            @Override public void onPlayFromSearch(String query, android.os.Bundle extras) { PrismBrowser.playFromSearch(ctx, query, extras); }
            // shuffle / repeat buttons beside the controls in the system media player (live activity)
            @Override public void onCustomAction(String action, android.os.Bundle extras) {
                if (PlaybackService.A_SHUFFLE.equals(action)) Player.toggleShuffle();
                else if (PlaybackService.A_REPEAT.equals(action)) Player.cycleRepeat();
                if (PlaybackService.running != null) PlaybackService.running.post();
            }
        });
        return session;
    }

    public static final class PlaybackService extends Service {
        static final String CH = "playback";
        static PlaybackService running;

        /** Spotify playing through Prism's own in-app device. */
        static boolean inApp() { return SpotifyWeb.ready() && (SpotifyWeb.deviceId.equals(Player.deviceId) || Player.deviceId == null); }

        private android.os.PowerManager.WakeLock wake;
        private final android.content.BroadcastReceiver outputGone = new android.content.BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) { onOutputGone(); }
        };

        private void watchOutput() {
            android.content.IntentFilter f = new android.content.IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(outputGone, f, Context.RECEIVER_NOT_EXPORTED);
            else registerReceiver(outputGone, f);
        }

        static void update(Context c) {
            if (c == null || Player.track == null || !(isLocal(Player.track) || YouTubeMusic.isYtm(Player.track) || Tidal.isTidal(Player.track) || inApp())) return;
            Intent i = new Intent(c, PlaybackService.class);
            try {
                if (running == null) { owesForeground = true; c.startForegroundService(i); } else running.postIfChanged();
            } catch (Exception ignored) {}
        }

        /**
         * Re-asserts Prism's foreground MediaSession as the top-priority active session (both now and after
         * a short settle delay) so Chromium WebView's internal audio session or the official Spotify app
         * cannot hijack background media / hardware volume controls.
         */
        static void claimControl(Context c) {
            if (c == null || Player.track == null || !(isLocal(Player.track) || YouTubeMusic.isYtm(Player.track) || Tidal.isTidal(Player.track) || inApp())) return;
            update(c);
            Spotify.MAIN.postDelayed(() -> {
                PlaybackService s = running;
                if (s == null || session == null || Player.track == null) return;
                if (!(isLocal(Player.track) || YouTubeMusic.isYtm(Player.track) || Tidal.isTidal(Player.track) || inApp())) return;
                try {
                    if (Player.playing && !session.isActive()) session.setActive(true);
                    s.post();
                } catch (Throwable ignored) {}
            }, 260);
        }

        @Override public void onCreate() {
            super.onCreate();
            running = this;
            NotificationManager nm = getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel(CH, getString(R.string.playback_channel), NotificationManager.IMPORTANCE_LOW));
            ensureSession(this);
            session.setActive(true);
            watchOutput();
        }

        @Override public int onStartCommand(Intent intent, int flags, int startId) {
            String a = intent == null ? null : intent.getAction();
            if ("toggle".equals(a)) Player.toggle();
            else if ("next".equals(a)) Player.next();
            else if ("prev".equals(a)) Player.prev();
            else if (A_SHUFFLE.equals(a)) Player.toggleShuffle();
            else if (A_REPEAT.equals(a)) Player.cycleRepeat();
            else if ("dismiss".equals(a)) {
                shownKey = null; // B1B5: the next change shows it again, as every update used to
                // paused notification swiped away with the app closed: release the player as well
                if (!uiOpen() && !Player.playing) { shutDown(); return START_NOT_STICKY; }
                return START_NOT_STICKY;
            }
            post();
            return START_NOT_STICKY;
        }

        private PendingIntent action(String a, int code) {
            return PendingIntent.getService(this, code, new Intent(this, PlaybackService.class).setAction(a), PendingIntent.FLAG_IMMUTABLE);
        }

        static final String A_SHUFFLE = "prism.shuffle", A_REPEAT = "prism.repeat";
        static final String PREF_NOTIF_SOURCE_ICON = "media_notif_source_icon";
        private static int safeArtSrcId;
        private static Bitmap safeArtBmp;
        private boolean inForeground;
        /**
         * Started with startForegroundService(): Android ends the whole app unless startForeground() follows, also when
         * the song is only paused (a restored session), so the first notification always goes through it.
         */
        private static boolean owesForeground;

        /** Always returns a drawable resource ID — never TYPE_BITMAP, which crashes Samsung Media Output. */
        static int smallSourceIconRes(String src) {
            if ("spotify".equals(src)) return R.drawable.ic_w_spotify;
            if ("ytm".equals(src)) return R.drawable.ic_w_ytm;
            if ("tidal".equals(src)) return R.drawable.ic_stat_tidal;
            return R.drawable.ic_stat_note;
        }

        /**
         * The system player spreads the cover over its whole card, so it gets this many pixels (B1E9; 256 looked soft).
         * The session hands bitmaps over in shared memory, so this does not count towards the size of a system call.
         */
        static final int MEDIA_ART_PX = 720, ICON_ART_PX = 256;
        private static Bitmap iconArtBmp;
        private static int iconArtSrcId;

        /** The small picture beside a plain notification. */
        static synchronized Bitmap iconArt(Bitmap src) {
            if (src == null || src.isRecycled()) return null;
            int side = Math.max(src.getWidth(), src.getHeight());
            if (side <= ICON_ART_PX) return src;
            int id = System.identityHashCode(src);
            if (iconArtBmp == null || iconArtSrcId != id) {
                float sc = (float) ICON_ART_PX / side;
                iconArtBmp = Bitmap.createScaledBitmap(src, Math.max(1, Math.round(src.getWidth() * sc)), Math.max(1, Math.round(src.getHeight() * sc)), true);
                iconArtSrcId = id;
            }
            return iconArtBmp;
        }

        /** An immutable ARGB_8888 copy of the cover, never larger than the system player needs. */
        static synchronized Bitmap safeMediaArt(Bitmap src) {
            if (src == null || src.isRecycled()) return null;
            int id = System.identityHashCode(src);
            if (safeArtBmp != null && !safeArtBmp.isRecycled() && safeArtSrcId == id) return safeArtBmp;
            int w = src.getWidth(), h = src.getHeight();
            if (w <= 0 || h <= 0) return null;
            int max = MEDIA_ART_PX;
            int nw = w, nh = h;
            if (w > max || h > max) {
                float sc = (float) max / Math.max(w, h);
                nw = Math.max(1, Math.round(w * sc));
                nh = Math.max(1, Math.round(h * sc));
            }
            try {
                Bitmap scaled = (nw == w && nh == h)
                        ? src.copy(Bitmap.Config.ARGB_8888, false)
                        : Bitmap.createScaledBitmap(src, nw, nh, true);
                if (scaled != null && scaled.getConfig() != Bitmap.Config.ARGB_8888) {
                    Bitmap conv = scaled.copy(Bitmap.Config.ARGB_8888, false);
                    if (scaled != src) scaled.recycle();
                    scaled = conv;
                }
                safeArtSrcId = id;
                safeArtBmp = scaled;
                return scaled;
            } catch (Throwable ignored) {
                return null;
            }
        }

        private int shuffleIcon() { return Player.shuffle ? R.drawable.ic_stat_shuffle_on : R.drawable.ic_stat_shuffle_off; }
        private int repeatIcon() {
            return "track".equals(Player.repeat) ? R.drawable.ic_stat_repeat_one
                    : "off".equals(Player.repeat) ? R.drawable.ic_stat_repeat_off : R.drawable.ic_stat_repeat_on;
        }
        private String shuffleLabel() { return getString(Player.shuffle ? R.string.shuffle_on : R.string.shuffle_off); }
        private String repeatLabel() {
            return getString("track".equals(Player.repeat) ? R.string.repeat_one : "off".equals(Player.repeat) ? R.string.repeat_off : R.string.repeat_all);
        }

        /**
         * B1B5 battery: every state report (YouTube Music every 1.5 s in the background, TIDAL every 0.6 s) used to
         * rebuild the notification and send the cover and the whole media session again, which also made the system
         * UI, the lock screen and the Now Bar redraw. Now that happens only when something they show changed. The
         * system moves the progress itself from the last state, so the position is sent again only when it jumped.
         */
        private String shownKey;
        long shownPos;
        private long shownAt;
        private boolean shownPlaying;
        private float shownSpeed = 1f;

        void postIfChanged() {
            Player.Track t = Player.track;
            if (t == null) return;
            if (!shownKeyFor(t, Img.cached(t.art)).equals(shownKey)) { post(); return; }
            holdWake(wantsWake());
            long now = SystemClock.elapsedRealtime(), pos = Player.position();
            long expected = shownPos + (shownPlaying ? (long) ((now - shownAt) * shownSpeed) : 0);
            if (Math.abs(pos - expected) > 1500L || shownSpeed != Player.speed()) {
                try { publishState(); } catch (Throwable ignored) {}
            }
        }

        private String shownKeyFor(Player.Track t, Bitmap art) {
            boolean srcIcon = MainActivity.prefs(this).getBoolean(PREF_NOTIF_SOURCE_ICON, false);
            return t.id + '\u0001' + t.name + '\u0001' + t.artist + '\u0001' + t.album + '\u0001' + t.duration
                    + '\u0001' + System.identityHashCode(art) + '\u0001' + Player.playing + '\u0001' + Player.shuffle
                    + '\u0001' + Player.repeat + '\u0001' + Player.adStatusText(this)
                    + '\u0001' + (srcIcon ? UnifiedPlaylist.sourceOf(t) : "");
        }

        private static boolean wantsWake() {
            return Player.playing && (inApp() || YouTubeMusic.isYtm(Player.track) || Tidal.isTidal(Player.track));
        }

        /** Full notification rebuilds so far (the battery test counts them). */
        static int posts;

        void post() {
            Player.Track t = Player.track;
            if (t == null) { settleForeground(); return; }
            if (Player.playing) RemoteNowBar.cancel(this);
            posts++;
            Bitmap rawArt = Img.cached(t.art);
            if (rawArt == null && t.art != null) Img.load(t.art, b -> { if (b != null && Player.track == t) post(); });
            Bitmap art = safeMediaArt(rawArt);
            shownKey = shownKeyFor(t, rawArt);
            holdWake(wantsWake());
            // keep local STREAM_MUSIC volume routing active when backgrounded during in-app Spotify playback
            String artistLine = publishSession(t, art);
            Notification n = buildNotification(t, artistLine, art);
            if (Player.playing || owesForeground) {
                owesForeground = false;
                if (Build.VERSION.SDK_INT >= 29) startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
                else startForeground(7, n);
                inForeground = true;
                if (!Player.playing) {
                    stopForeground(STOP_FOREGROUND_DETACH);
                    inForeground = false;
                }
            } else {
                if (inForeground) {
                    stopForeground(STOP_FOREGROUND_DETACH);
                    inForeground = false;
                }
                NotificationManager nm = getSystemService(NotificationManager.class);
                if (nm != null) nm.notify(7, n);
            }
        }

        /** The song went away before the service came up: keep the promise to Android, then leave. */
        private void settleForeground() {
            if (!owesForeground) return;
            owesForeground = false;
            Notification n = new Notification.Builder(this, CH).setSmallIcon(R.drawable.ic_stat_note).build();
            if (Build.VERSION.SDK_INT >= 29) startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            else startForeground(7, n);
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
        }

        private String publishSession(Player.Track track, Bitmap art) {
            if (!session.isActive()) session.setActive(true);
            String adLbl = Player.adStatusText(this);
            String artistLine = !adLbl.isEmpty() ? adLbl : (track.artist == null ? "" : track.artist);
            String titleLine = track.name == null ? "" : track.name;
            String albumLine = track.album == null ? "" : track.album;
            long dur = Math.max(0L, track.duration);
            MediaMetadata.Builder mb = new MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, titleLine)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, artistLine)
                    .putString(MediaMetadata.METADATA_KEY_ALBUM, albumLine)
                    .putLong(MediaMetadata.METADATA_KEY_DURATION, dur);
            if (art != null && !art.isRecycled()) mb.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art);
            session.setMetadata(mb.build());
            publishState();
            return artistLine;
        }

        private void publishState() {
            shownPos = Player.position();
            shownAt = SystemClock.elapsedRealtime();
            shownPlaying = Player.playing;
            shownSpeed = Player.speed();
            session.setPlaybackState(new PlaybackState.Builder()
                    .setActions(PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                            | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SEEK_TO
                            | PlaybackState.ACTION_PLAY_FROM_MEDIA_ID | PlaybackState.ACTION_PLAY_FROM_SEARCH)
                    .setState(Player.playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, Player.position(), Player.playing ? Player.speed() : 0f)
                    // Android 13+ media controls (and One UI's Now Bar) place up to two custom actions beside
                    // previous / play / next: shuffle on the left, repeat on the right
                    .addCustomAction(new PlaybackState.CustomAction.Builder(A_SHUFFLE, shuffleLabel(), shuffleIcon()).build())
                    .addCustomAction(new PlaybackState.CustomAction.Builder(A_REPEAT, repeatLabel(), repeatIcon()).build())
                    .build());
        }

        private Notification buildNotification(Player.Track track, String artistLine, Bitmap art) {
            PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
            Notification.Builder nb = new Notification.Builder(this, CH);
            if (MainActivity.prefs(this).getBoolean(PREF_NOTIF_SOURCE_ICON, false)) {
                nb.setSmallIcon(smallSourceIconRes(UnifiedPlaylist.sourceOf(track)));
            } else {
                nb.setSmallIcon(R.drawable.ic_stat_prism);
            }
            if (art != null && !art.isRecycled()) nb.setLargeIcon(iconArt(art));
            Notification n = nb
                    .setContentTitle(track.name == null ? "" : track.name)
                    .setContentText(artistLine == null ? "" : artistLine)
                    .setContentIntent(open)
                    .setDeleteIntent(action("dismiss", 6))
                    .setOngoing(Player.playing)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .addAction(new Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this, shuffleIcon()), shuffleLabel(), action(A_SHUFFLE, 4)).build())
                    .addAction(new Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_stat_prev), "prev", action("prev", 1)).build())
                    .addAction(new Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this, Player.playing ? R.drawable.ic_stat_pause : R.drawable.ic_stat_play), Player.playing ? "pause" : "play", action("toggle", 2)).build())
                    .addAction(new Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_stat_next), "next", action("next", 3)).build())
                    .addAction(new Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this, repeatIcon()), repeatLabel(), action(A_REPEAT, 5)).build())
                    .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()).setShowActionsInCompactView(1, 2, 3))
                    .build();
            return n;
        }

        /** The WebView player needs the CPU kept awake while the screen is off. */
        private void holdWake(boolean on) {
            if (on && wake == null) {
                wake = ((android.os.PowerManager) getSystemService(POWER_SERVICE)).newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "prism:playback");
                wake.acquire(6 * 60 * 60 * 1000L);
            } else if (!on && wake != null) {
                if (wake.isHeld()) wake.release();
                wake = null;
            }
        }

        /** Ends playback controls everywhere (notification, lock screen, Now Bar): nothing is playing any more. */
        static void stopNow() {
            PlaybackService s = running;
            if (s == null) return;
            s.holdWake(false);
            try { if (session != null) session.setActive(false); } catch (Exception ignored) {}
            s.stopForeground(STOP_FOREGROUND_REMOVE);
            s.stopSelf();
        }

        /** True while an app window exists; without one the service alone owns playback. */
        static boolean uiOpen() { return Player.activity != null; }

        /**
         * App closed from Recents. Still playing: keep going (the in-app Spotify player and MediaPlayer live in this
         * process, held by this foreground service). Paused: nothing left to control, so close everything.
         */
        @Override public void onTaskRemoved(Intent rootIntent) {
            super.onTaskRemoved(rootIntent);
            if (!Player.playing) shutDown();
        }

        /** Stops the player sources too, so no control is left pointing at a dead player. */
        static void shutDown() {
            try { if (isLocal(Player.track)) { stopForOther(); Player.playing = false; } } catch (Exception ignored) {}
            try { if (YouTubeMusic.isYtm(Player.track)) { YouTubeMusic.stopForOther(); Player.playing = false; } } catch (Exception ignored) {}
            try { if (Tidal.isTidal(Player.track)) { Tidal.stopForOther(); Player.playing = false; } } catch (Exception ignored) {}
            if (SpotifyWeb.web != null && !uiOpen()) SpotifyWeb.stop();
            if (YouTubeMusic.web != null && !uiOpen()) YouTubeMusic.stopWeb();
            if (TidalWeb.web != null && !uiOpen()) TidalWeb.stop();
            stopNow();
        }

        @Override public void onDestroy() {
            SessionState.saveNow(this);
            holdWake(false);
            running = null;
            try { unregisterReceiver(outputGone); } catch (IllegalArgumentException ignored) {}
            // B1B4: Android Auto keeps using the same session after the notification goes away
            if (session != null) {
                if (PrismBrowser.running != null) session.setActive(false);
                else { session.release(); session = null; }
            }
            super.onDestroy();
        }

        @Override public void onTrimMemory(int level) {
            super.onTrimMemory(level);
            Img.trimMemory(level);
        }

        @Override public IBinder onBind(Intent intent) { return null; }
    }
}
