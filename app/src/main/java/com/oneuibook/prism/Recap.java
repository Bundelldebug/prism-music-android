package com.oneuibook.prism;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Unified Listening Recap engine for both Local / YouTube Music (persistent on-device play history)
 * and Spotify (Top Tracks / Top Artists across 4 weeks, 6 months, and All time).
 */
final class Recap {
    private Recap() {}

    static final class Entry {
        String id, uri, name, artist, album, art;
        long durationMs;
        int plays;
        long listenedMs;
        long lastPlayedAt;
        String ym; // yyyy-MM
    }

    static final class Summary {
        int totalPlays;
        long totalMs;
        int uniqueTracks;
        int uniqueArtists;
        int peakMonth; // 1..12 or 0
        final int[] monthlyPlays = new int[12];
        final List<Entry> topTracks = new ArrayList<>();
        final List<Entry> topArtists = new ArrayList<>();
        final List<Entry> topAlbums = new ArrayList<>();
    }

    private static final Object LOCK = new Object();
    private static List<Entry> cache;

    private static File storeFile(Context c) {
        Context ctx = c != null ? c : Img.appContext;
        if (ctx == null) return null;
        return new File(ctx.getFilesDir(), "prism_recap_v1.json");
    }

    /** This month's songs, the only ones a play can change; the full file is written once a month. */
    private static File monthFile(Context c) {
        File history = storeFile(c);
        return history == null ? null : new File(history.getParentFile(), "prism_recap_month_v1.json");
    }

    /** The month that {@link #monthFile} holds while {@link #storeFile} has everything before it; null = write both. */
    private static String splitMonth;
    private static final int MAX_ENTRIES = 20_000;

    private static String currentYm() {
        return new SimpleDateFormat("yyyy-MM", Locale.US).format(new Date());
    }

    static String currentYear() {
        return new SimpleDateFormat("yyyy", Locale.US).format(new Date());
    }

    static int monthOfYm(String ym) {
        if (ym == null || ym.length() < 7 || ym.charAt(4) != '-') return 0;
        try {
            int m = Integer.parseInt(ym.substring(5, 7));
            return (m >= 1 && m <= 12) ? m : 0;
        } catch (Exception ignored) { return 0; }
    }

    static String yearOfYm(String ym) {
        return (ym != null && ym.length() >= 4) ? ym.substring(0, 4) : "";
    }

    static int quarterOfYm(String ym) {
        int m = monthOfYm(ym);
        return m > 0 ? (((m - 1) / 3) + 1) : 0;
    }

    static String quarterKeyOfYm(String ym) {
        String y = yearOfYm(ym);
        int q = quarterOfYm(ym);
        return (!y.isEmpty() && q > 0) ? (y + "-Q" + q) : "";
    }

    static String currentQuarterKey() {
        return quarterKeyOfYm(currentYm());
    }

    private static boolean matchesSource(Entry entry, String source) {
        if (source == null || source.isEmpty() || "all".equals(source)) return true;
        boolean isYtm = (entry.uri != null && entry.uri.startsWith("ytm:")) || (entry.id != null && entry.id.startsWith("ytm:"));
        boolean isTidal = (entry.uri != null && entry.uri.startsWith("tidal:")) || (entry.id != null && entry.id.startsWith("tidal:"));
        boolean isSp = (entry.uri != null && entry.uri.startsWith("spotify:")) || (entry.id != null && entry.id.startsWith("sp:"));
        if ("ytm".equals(source)) return isYtm;
        if ("tidal".equals(source)) return isTidal;
        if ("spotify".equals(source)) return isSp;
        if ("local".equals(source)) return !isYtm && !isTidal && !isSp;
        return true;
    }

    static List<String> availableQuarters(Context c, String source) {
        java.util.LinkedHashSet<String> set = new java.util.LinkedHashSet<>();
        set.add(currentQuarterKey());
        synchronized (LOCK) {
            for (Entry e : loadLocked(c)) {
                if (!matchesSource(e, source)) continue;
                String qk = quarterKeyOfYm(e.ym);
                if (!qk.isEmpty()) set.add(qk);
            }
        }
        List<String> out = new ArrayList<>(set);
        Collections.sort(out, Collections.reverseOrder());
        return out;
    }

    static List<String> availableYears(Context c, String source) {
        java.util.LinkedHashSet<String> set = new java.util.LinkedHashSet<>();
        set.add(currentYear());
        synchronized (LOCK) {
            for (Entry e : loadLocked(c)) {
                if (!matchesSource(e, source)) continue;
                String y = yearOfYm(e.ym);
                if (y.length() == 4) set.add(y);
            }
        }
        List<String> out = new ArrayList<>(set);
        Collections.sort(out, Collections.reverseOrder());
        return out;
    }

    private static List<Entry> loadLocked(Context c) {
        if (cache != null) return cache;
        if (storeFile(c) == null) return new ArrayList<>();
        Map<String, Entry> byMonthAndSong = new LinkedHashMap<>();
        for (Entry e : read(storeFile(c))) byMonthAndSong.put(e.ym + "|" + e.id, e);
        List<Entry> recent = read(monthFile(c));
        boolean current = !recent.isEmpty();
        for (Entry e : recent) {
            byMonthAndSong.put(e.ym + "|" + e.id, e);
            if (!currentYm().equals(e.ym)) current = false;
        }
        splitMonth = current ? currentYm() : null;
        cache = new ArrayList<>(byMonthAndSong.values());
        return cache;
    }

    private static List<Entry> read(File f) {
        List<Entry> out = new ArrayList<>();
        if (!f.isFile() || f.length() == 0) return out;
        try {
            JSONArray array = new JSONArray(new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            for (int i = 0; i < array.length(); i++) {
                JSONObject json = array.optJSONObject(i);
                if (json == null) continue;
                out.add(entry(json));
            }
        } catch (Exception unreadable) {
            UnifiedPlaylist.keepUnreadable(f);
        }
        return out;
    }

    private static Entry entry(JSONObject json) {
        Entry entry = new Entry();
        entry.id = json.optString("id");
        entry.uri = json.optString("uri");
        entry.name = json.optString("name");
        entry.artist = json.optString("artist");
        entry.album = json.optString("album");
        entry.art = json.optString("art");
        entry.durationMs = json.optLong("dur", 180_000L);
        entry.plays = json.optInt("plays", 1);
        entry.listenedMs = json.optLong("ms", entry.durationMs);
        entry.lastPlayedAt = json.optLong("ts", 0L);
        entry.ym = json.optString("ym", currentYm());
        return entry;
    }

    private static void saveLocked(Context c) {
        if (storeFile(c) == null || cache == null) return;
        String month = currentYm();
        // the full file first: it must hold last month's songs before the month file is started anew
        if (!month.equals(splitMonth) && !write(storeFile(c), null)) return;
        splitMonth = write(monthFile(c), month) ? month : null;
    }

    /** Writes the songs of one month (null: all of them). The old file stays until the new one is complete. */
    private static boolean write(File f, String month) {
        try {
            JSONArray array = new JSONArray();
            for (Entry entry : cache) {
                if (month != null && !month.equals(entry.ym)) continue;
                array.put(json(entry));
            }
            return replaceFile(f, array.toString());
        } catch (Exception ignored) {
            return false;
        }
    }

    private static JSONObject json(Entry entry) throws org.json.JSONException {
        return new JSONObject()
                .put("id", entry.id)
                .put("uri", entry.uri)
                .put("name", entry.name)
                .put("artist", entry.artist)
                .put("album", entry.album)
                .put("art", entry.art == null ? "" : entry.art)
                .put("dur", entry.durationMs)
                .put("plays", entry.plays)
                .put("ms", entry.listenedMs)
                .put("ts", entry.lastPlayedAt)
                .put("ym", entry.ym);
    }

    private static boolean replaceFile(File f, String text) throws java.io.IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        File tmp = new File(f.getPath() + ".tmp");
        java.nio.file.Files.write(tmp.toPath(), bytes);
        if (!tmp.renameTo(f)) java.nio.file.Files.write(f.toPath(), bytes);
        return true;
    }

    /** Records a track play into the on-device Recap store (used for Local & YouTube Music). */
    static void recordPlay(Context c, Player.Track t) {
        if (t == null || t.id == null || t.name == null || t.name.isEmpty()) return;
        Context ctx = c != null ? c : Img.appContext;
        if (ctx == null) return;
        Listens.started(ctx, t);
        final String ym = currentYm();
        final long now = System.currentTimeMillis();
        final long dur = t.duration > 10_000L ? t.duration : 195_000L;
        Spotify.IO.execute(() -> {
            synchronized (LOCK) {
                List<Entry> list = loadLocked(ctx);
                Entry hit = null;
                for (Entry e : list) {
                    if (t.id.equals(e.id) && ym.equals(e.ym)) { hit = e; break; }
                }
                if (hit == null) {
                    hit = new Entry();
                    hit.id = t.id;
                    hit.uri = t.uri;
                    hit.name = t.name;
                    hit.artist = t.artist == null ? "" : t.artist;
                    hit.album = t.album == null ? "" : t.album;
                    hit.art = t.artSmall != null ? t.artSmall : t.art;
                    hit.durationMs = dur;
                    hit.ym = ym;
                    list.add(hit);
                }
                hit.plays++;
                hit.listenedMs += dur;
                hit.lastPlayedAt = now;
                if (hit.art == null || hit.art.isEmpty()) hit.art = t.artSmall != null ? t.artSmall : t.art;
                dropOldestLocked(list);
                saveLocked(ctx);
                logEventLocked(ctx, t, now, dur);
            }
        });
    }

    /** Far more than a year of heavy listening fits; beyond that the songs not heard for longest go. */
    private static void dropOldestLocked(List<Entry> list) {
        if (list.size() <= MAX_ENTRIES) return;
        list.sort((x, y) -> Long.compare(y.lastPlayedAt, x.lastPlayedAt));
        list.subList(MAX_ENTRIES - MAX_ENTRIES / 10, list.size()).clear();
        splitMonth = null;
    }

    /** Computes Spotify on-device Recap summary. */
    static Summary spotifySummary(Context c, String period) {
        return summaryForSource(c, period, "spotify");
    }

    private static boolean matchesPeriod(Entry e, String period, String curYm, String curQ, String curY) {
        if (period == null || period.isEmpty() || "all".equals(period)) return true;
        if ("month".equals(period)) return curYm.equals(e.ym);
        if ("quarter".equals(period)) return curQ.equals(quarterKeyOfYm(e.ym));
        if (period.startsWith("quarter:")) return period.substring(8).equals(quarterKeyOfYm(e.ym));
        if ("year".equals(period)) return curY.equals(yearOfYm(e.ym));
        if (period.startsWith("year:")) return period.substring(5).equals(yearOfYm(e.ym));
        return true;
    }

    /** Computes Recap summary filtered by source ("local", "ytm", "spotify", or "all") and period. */
    static Summary summaryForSource(Context c, String period, String source) {
        Summary summary = new Summary();
        String curYm = currentYm();
        String curQ = currentQuarterKey();
        String curY = currentYear();
        Map<String, Entry> tracks = new LinkedHashMap<>();
        Map<String, Entry> artists = new LinkedHashMap<>();
        Map<String, Entry> albums = new LinkedHashMap<>();
        synchronized (LOCK) {
            List<Entry> list = loadLocked(c);
            countEntry(list, source, period, curYm, curQ, curY, summary, tracks, artists, albums);
        }
        int bestMo = 0, bestMoPlays = 0;
        for (int i = 0; i < 12; i++) {
            if (summary.monthlyPlays[i] > bestMoPlays) { bestMoPlays = summary.monthlyPlays[i]; bestMo = i + 1; }
        }
        summary.peakMonth = bestMo;
        summary.uniqueTracks = tracks.size();
        summary.uniqueArtists = artists.size();
        summary.topTracks.addAll(tracks.values());
        summary.topArtists.addAll(artists.values());
        summary.topAlbums.addAll(new java.util.LinkedHashSet<>(albums.values()));
        Collections.sort(summary.topTracks, (a, b) -> Integer.compare(b.plays, a.plays));
        Collections.sort(summary.topArtists, (a, b) -> Integer.compare(b.plays, a.plays));
        Collections.sort(summary.topAlbums, (a, b) -> Integer.compare(b.plays, a.plays));
        fillMissingArt(summary);
        return summary;
    }

    private static void countEntry(List<Recap.Entry> list, String source, String period, String curYm, String curQ, String curY,
            Recap.Summary summary, Map<String, Recap.Entry> tracks, Map<String, Recap.Entry> artists, Map<String, Recap.Entry> albums) {
        for (Entry entry : list) {
            if (!matchesSource(entry, source)) continue;
            if (!matchesPeriod(entry, period, curYm, curQ, curY)) continue;
            summary.totalPlays += entry.plays;
            summary.totalMs += entry.listenedMs;
            int mo = monthOfYm(entry.ym);
            if (mo >= 1 && mo <= 12) summary.monthlyPlays[mo - 1] += entry.plays;

            String tid = entry.id != null ? entry.id : (entry.name + "|" + entry.artist);
            Entry t = tracks.get(tid);
            countByTrackArtistAlbum(t, entry, tracks, tid, artists, albums);
        }
    }

    private static void countByTrackArtistAlbum(Recap.Entry t, Recap.Entry entry, Map<String, Recap.Entry> tracks, String trackId,
            Map<String, Recap.Entry> artists, Map<String, Recap.Entry> albums) {
        if (t == null) {
            t = copy(entry);
            tracks.put(trackId, t);
        } else {
            t.plays += entry.plays;
            t.listenedMs += entry.listenedMs;
        }
        countArtist(entry, artists);
        countAlbum(entry, albums);
    }

    private static void countArtist(Recap.Entry entry, Map<String, Recap.Entry> artists) {
        if (!LocalMusic.knownArtist(entry.artist).isEmpty()) {
            Entry ar = artists.get(entry.artist);
            if (ar == null) {
                ar = copy(entry);
                ar.name = entry.artist;
                artists.put(entry.artist, ar);
            } else {
                ar.plays += entry.plays;
                ar.listenedMs += entry.listenedMs;
            }
        }
    }

    private static void countAlbum(Recap.Entry entry, Map<String, Recap.Entry> albums) {
        if (entry.album != null && !entry.album.isEmpty()) {
            // B1E1: "Greatest Hits" of two artists are two albums; one with many artists is known by its cover
            String title = entry.album.toLowerCase(java.util.Locale.ROOT);
            String byArtist = title + "|a:" + LocalMusic.knownArtist(entry.artist).split("[,&]")[0].trim().toLowerCase(java.util.Locale.ROOT);
            String byCover = entry.art == null || entry.art.isEmpty() ? byArtist : title + "|c:" + entry.art;
            Entry al = albums.get(byArtist);
            if (al == null) al = albums.get(byCover);
            if (al == null) {
                al = copy(entry);
                al.name = entry.album;
            } else {
                al.plays += entry.plays;
                al.listenedMs += entry.listenedMs;
            }
            albums.putIfAbsent(byArtist, al);
            albums.putIfAbsent(byCover, al);
        }
    }

    private static void fillMissingArt(Recap.Summary summary) {
        for (Entry t : summary.topTracks) {
            if (t.art != null && !t.art.isEmpty()) continue;
            String videoId = YouTubeMusic.videoIdOf(t.uri != null && t.uri.startsWith("ytm:") ? t.uri : t.id);
            if ((t.uri != null && t.uri.startsWith("ytm:")) || (t.id != null && t.id.startsWith("ytm:"))) {
                if (!videoId.isEmpty()) t.art = "https://i.ytimg.com/vi/" + videoId + "/hqdefault.jpg";
                continue;
            }
            for (Player.Track lt : LocalMusic.songs) {
                if ((t.uri != null && t.uri.equals(lt.uri))
                        || (t.name != null && t.name.equalsIgnoreCase(lt.name) && (t.artist == null || t.artist.equalsIgnoreCase(lt.artist)))) {
                    t.art = lt.artSmall != null && !lt.artSmall.isEmpty() ? lt.artSmall : lt.art;
                    break;
                }
            }
        }
    }

    /** Seeds a specific (track, yyyy-MM, plays) bucket synchronously for tests. */
    static void seedEntryForTest(Context c, Player.Track track, String ym, int plays) {
        if (track == null || track.id == null) return;
        synchronized (LOCK) {
            if (cache == null) loadLocked(c);
            Entry entry = new Entry();
            entry.id = track.id;
            entry.uri = track.uri;
            entry.name = track.name;
            entry.artist = track.artist == null ? "" : track.artist;
            entry.album = track.album == null ? "" : track.album;
            entry.art = track.artSmall != null ? track.artSmall : track.art;
            entry.durationMs = track.duration > 0 ? track.duration : 210_000L;
            entry.plays = Math.max(1, plays);
            entry.listenedMs = entry.plays * entry.durationMs;
            entry.lastPlayedAt = System.currentTimeMillis();
            entry.ym = (ym == null || ym.length() < 7) ? currentYm() : ym;
            cache.add(entry);
            splitMonth = null;
            saveLocked(c);
        }
    }

    /** Seeds test/demo stats synchronously for UI tests. */
    static void seedForTest(Context c, List<Player.Track> demo) {
        synchronized (LOCK) {
            cache = new ArrayList<>();
            splitMonth = null;
            String ym = currentYm();
            long now = System.currentTimeMillis();
            for (int i = 0; i < demo.size(); i++) {
                Player.Track track = demo.get(i);
                Entry entry = new Entry();
                entry.id = track.id;
                entry.uri = track.uri;
                entry.name = track.name;
                entry.artist = track.artist;
                entry.album = track.album;
                entry.art = track.artSmall != null ? track.artSmall : track.art;
                entry.durationMs = track.duration > 0 ? track.duration : 210_000L;
                entry.plays = Math.max(2, 18 - i * 3);
                entry.listenedMs = entry.plays * entry.durationMs;
                entry.lastPlayedAt = now - i * 60_000L;
                entry.ym = ym;
                cache.add(entry);
            }
            saveLocked(c);
        }
    }

    private static Entry copy(Entry e) {
        Entry n = new Entry();
        n.id = e.id; n.uri = e.uri; n.name = e.name; n.artist = e.artist;
        n.album = e.album; n.art = e.art; n.durationMs = e.durationMs;
        n.plays = e.plays; n.listenedMs = e.listenedMs; n.lastPlayedAt = e.lastPlayedAt; n.ym = e.ym;
        return n;
    }

    // ================================================================ B1A1: play log + year-end "Wrapped"
    /** One play: when, which song/artist/album, from which service. Kept for the year-end story (hours, days, streaks). */
    static final class Event {
        long ts;
        String id, artist, album, src;
        long ms;
    }

    private static List<Event> events;
    private static final int MAX_EVENTS = 25_000;

    private static File eventsFile(Context c) {
        Context ctx = c != null ? c : Img.appContext;
        return ctx == null ? null : new File(ctx.getFilesDir(), "prism_recap_events_v1.json");
    }

    static String sourceOf(String id, String uri) {
        Entry e = new Entry();
        e.id = id;
        e.uri = uri;
        if (matchesSource(e, "ytm")) return "ytm";
        if (matchesSource(e, "tidal")) return "tidal";
        if (matchesSource(e, "spotify")) return "spotify";
        return "local";
    }

    private static List<Event> eventsLocked(Context c) {
        if (events != null) return events;
        events = new ArrayList<>();
        File f = eventsFile(c);
        if (f == null || !f.isFile() || f.length() == 0) return events;
        try {
            JSONArray array = new JSONArray(new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            for (int i = 0; i < array.length(); i++) {
                JSONArray o = array.optJSONArray(i);
                if (o == null || o.length() < 6) continue;
                events.add(event(o));
            }
        } catch (Exception unreadable) {
            UnifiedPlaylist.keepUnreadable(f);
        }
        return events;
    }

    private static Event event(JSONArray o) {
        Event e = new Event();
        e.ts = o.optLong(0);
        e.id = o.optString(1);
        e.artist = o.optString(2);
        e.album = o.optString(3);
        e.src = o.optString(4);
        e.ms = o.optLong(5);
        return e;
    }

    private static void saveEventsLocked(Context c) {
        try {
            File f = eventsFile(c);
            if (f == null || events == null) return;
            replaceFile(f, json(events).toString());
        } catch (Exception ignored) {}
    }

    private static JSONArray json(List<Event> l) {
        JSONArray a = new JSONArray();
        for (Event e : l) {
            a.put(new JSONArray().put(e.ts).put(e.id).put(e.artist == null ? "" : e.artist)
                    .put(e.album == null ? "" : e.album).put(e.src).put(e.ms));
        }
        return a;
    }

    // ------------------------------------------------------------------ backup
    /** Id prefix of a restored on-device song that this phone does not have: it counts, but nothing can play it. */
    static final String GONE = "gone:";

    static JSONObject export(Context c) throws org.json.JSONException {
        synchronized (LOCK) {
            JSONArray songs = new JSONArray();
            for (Entry e : loadLocked(c)) songs.put(json(e));
            return new JSONObject().put("songs", songs).put("plays", json(eventsLocked(c)));
        }
    }

    /** Adds a backup's history. A song and month in both keeps the higher count, a play in both counts once. */
    static void merge(Context c, JSONObject backup, Backup.Songs songs) {
        addComputerPlays(backup);
        synchronized (LOCK) {
            Map<String, Entry> all = new LinkedHashMap<>();
            for (Entry e : loadLocked(c)) all.put(e.ym + "|" + e.id, e);
            Map<String, String> gone = new java.util.HashMap<>();
            JSONArray in = backup.optJSONArray("songs");
            for (int i = 0; in != null && i < in.length(); i++) {
                if (in.optJSONObject(i) == null) continue;
                Entry e = entry(in.optJSONObject(i));
                if (Backup.isLocalId(e.id)) toThisPhone(e, songs, gone, all);
                Entry old = all.get(e.ym + "|" + e.id);
                if (old == null || e.plays > old.plays) all.put(e.ym + "|" + e.id, e);
            }
            cache = new ArrayList<>(all.values());
            dropOldestLocked(cache);
            splitMonth = null;
            saveLocked(c);
            mergePlays(c, backup.optJSONArray("plays"), songs, gone);
        }
    }

    /** B1C7: Prism on a computer keeps one list of plays; adds them as the songs per month and the plays used here. */
    private static void addComputerPlays(JSONObject backup) {
        JSONArray in = backup.optJSONArray("pcEvents");
        if (in == null || in.length() == 0) return;
        java.text.SimpleDateFormat month = new java.text.SimpleDateFormat("yyyy-MM", Locale.US);
        Map<String, Entry> songs = new LinkedHashMap<>();
        JSONArray outSongs = new JSONArray(), plays = new JSONArray();
        try {
            for (int i = 0; i < in.length(); i++) {
                JSONObject o = in.optJSONObject(i);
                long ts = o == null ? 0L : o.optLong("ts");
                if (ts <= 0 || o.optString("title").isEmpty() || o.optString("id").isEmpty()) continue;
                boolean local = "local".equals(o.optString("source", "local"));
                String[] known = local ? new String[]{o.optString("id"), ""} : UnifiedPlaylist.idAndUri(o.optString("id"));
                if (local && !Backup.isLocalId(known[0])) known[0] = "local:" + known[0];
                String ym = month.format(new java.util.Date(ts));
                Entry e = songs.computeIfAbsent(ym + "|" + known[0], k -> new Entry());
                if (e.id == null) {
                    e.id = known[0];
                    e.uri = known[1];
                    e.name = o.optString("title");
                    e.artist = o.optString("artist");
                    e.album = o.optString("album");
                    e.art = local ? "" : o.optString("art");
                    e.durationMs = o.optLong("duration", 180_000L);
                    e.ym = ym;
                }
                e.plays++;
                e.listenedMs += e.durationMs;
                e.lastPlayedAt = Math.max(e.lastPlayedAt, ts);
                plays.put(new JSONArray().put(ts).put(e.id).put(e.artist).put(e.album).put(o.optString("source", "local")).put(e.durationMs));
            }
            for (Entry e : songs.values()) outSongs.put(json(e));
            JSONArray hadSongs = backup.optJSONArray("songs"), hadPlays = backup.optJSONArray("plays");
            for (int i = 0; hadSongs != null && i < hadSongs.length(); i++) outSongs.put(hadSongs.opt(i));
            for (int i = 0; hadPlays != null && i < hadPlays.length(); i++) plays.put(hadPlays.opt(i));
            backup.put("songs", outSongs).put("plays", plays);
        } catch (org.json.JSONException ignored) {}
    }

    private static void toThisPhone(Entry e, Backup.Songs songs, Map<String, String> gone, Map<String, Entry> all) {
        String missing = GONE + Integer.toHexString((e.name + "\n" + e.artist).toLowerCase(Locale.ROOT).hashCode());
        Player.Track t = songs.find(e.uri, e.name, e.artist, e.durationMs);
        if (t == null) gone.put(e.id, missing);
        else {
            songs.here.put(e.id, t);
            // restored earlier, when the song was not here yet
            all.remove(e.ym + "|" + missing);
        }
        e.id = t == null ? missing : t.id;
        e.uri = t == null ? "" : t.uri;
        e.art = t == null ? "" : t.artSmall;
    }

    private static void mergePlays(Context c, JSONArray in, Backup.Songs songs, Map<String, String> gone) {
        List<Event> l = eventsLocked(c);
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Event e : l) seen.add(e.ts + "|" + e.artist);
        for (int i = 0; in != null && i < in.length(); i++) {
            JSONArray o = in.optJSONArray(i);
            if (o == null || o.length() < 6) continue;
            Event e = event(o);
            if (Backup.isLocalId(e.id)) {
                Player.Track t = songs.here.get(e.id);
                e.id = t != null ? t.id : gone.getOrDefault(e.id, GONE + e.id);
            }
            if (seen.add(e.ts + "|" + e.artist)) l.add(e);
        }
        l.sort((x, y) -> Long.compare(x.ts, y.ts));
        if (l.size() > MAX_EVENTS) l.subList(0, l.size() - MAX_EVENTS).clear();
        saveEventsLocked(c);
    }

    private static void logEventLocked(Context c, Player.Track track, long now, long dur) {
        List<Event> l = eventsLocked(c);
        Event e = new Event();
        e.ts = now;
        e.id = track.id;
        e.artist = track.artist == null ? "" : track.artist;
        e.album = track.album == null ? "" : track.album;
        e.src = sourceOf(track.id, track.uri);
        e.ms = dur;
        l.add(e);
        if (l.size() > MAX_EVENTS) l.subList(0, l.size() - MAX_EVENTS).clear();
        saveEventsLocked(c);
    }

    /** Per song id: {plays, last played (ms since 1970)} over all months — what smart playlists sort and filter by. */
    static Map<String, long[]> statsById(Context c) {
        Map<String, long[]> out = new java.util.HashMap<>();
        synchronized (LOCK) {
            for (Entry e : loadLocked(c)) {
                if (e.id == null) continue;
                long[] v = out.get(e.id);
                if (v == null) { v = new long[2]; out.put(e.id, v); }
                v[0] += e.plays;
                v[1] = Math.max(v[1], e.lastPlayedAt);
            }
        }
        return out;
    }

    /** How many times this song was played (all months, all services). */
    static int playsOf(Context c, String id) {
        if (id == null) return 0;
        int n = 0;
        synchronized (LOCK) { for (Entry e : loadLocked(c)) if (id.equals(e.id)) n += e.plays; }
        return n;
    }

    /** B1D7: every song that was played, by its latest names. */
    static List<UnifiedPlaylist.Entry> songs(Context c) {
        Map<String, UnifiedPlaylist.Entry> out = new LinkedHashMap<>();
        synchronized (LOCK) { for (Entry e : loadLocked(c)) if (e.id != null && e.name != null && !e.name.isEmpty()) out.put(e.id, song(e)); }
        return new ArrayList<>(out.values());
    }

    /** {first, last} time this song was played as far as it is known; 0 when it is not. */
    static long[] heard(Context c, String id) {
        long[] at = new long[2];
        if (id == null) return at;
        synchronized (LOCK) {
            for (Entry e : loadLocked(c)) if (id.equals(e.id)) at[1] = Math.max(at[1], e.lastPlayedAt);
            for (Event e : eventsLocked(c)) {
                if (!id.equals(e.id) || e.ts <= 0) continue;
                at[0] = at[0] == 0 ? e.ts : Math.min(at[0], e.ts);
                at[1] = Math.max(at[1], e.ts);
            }
        }
        return at;
    }

    /** B1C8: one play of the log, with the song's names from the monthly lists. */
    static final class Play {
        long ts;
        UnifiedPlaylist.Entry song;
    }

    /** Every logged play whose song is known, newest first. */
    static List<Play> history(Context c) {
        List<Play> out = new ArrayList<>();
        synchronized (LOCK) {
            Map<String, UnifiedPlaylist.Entry> songs = new java.util.HashMap<>();
            for (Entry e : loadLocked(c)) if (e.id != null && e.name != null && !e.name.isEmpty()) songs.put(e.id, song(e));
            for (Event e : eventsLocked(c)) {
                UnifiedPlaylist.Entry song = songs.get(e.id);
                if (song == null || e.ts <= 0) continue;
                Play p = new Play();
                p.ts = e.ts;
                p.song = song;
                out.add(p);
            }
        }
        out.sort((a, b) -> Long.compare(b.ts, a.ts));
        return out;
    }

    /**
     * B1E7: takes one play out of the history and the recap, or with {@code ts} 0 every play of that song.
     * The returned action puts it back; plays recorded in between stay.
     */
    static Runnable forget(Context c, String id, long ts) {
        List<Event> plays = new ArrayList<>();
        Map<String, Entry> before = new LinkedHashMap<>();
        synchronized (LOCK) {
            List<Event> log = eventsLocked(c);
            for (Event e : log) if (id.equals(e.id) && (ts == 0 || e.ts == ts)) plays.add(e);
            if (ts != 0 && plays.size() > 1) plays.subList(1, plays.size()).clear();
            log.removeAll(plays);
            SimpleDateFormat month = new SimpleDateFormat("yyyy-MM", Locale.US);
            String ym = month.format(new Date(ts));
            for (Entry e : new ArrayList<>(loadLocked(c))) {
                if (!id.equals(e.id) || (ts != 0 && (plays.isEmpty() || !ym.equals(e.ym)))) continue;
                before.put(e.ym, copy(e));
                if (ts == 0 || e.plays <= 1) { cache.remove(e); continue; }
                e.plays--;
                e.listenedMs = Math.max(0, e.listenedMs - plays.get(0).ms);
                if (e.lastPlayedAt == ts) e.lastPlayedAt = lastPlay(log, id, ym, month);
            }
            splitMonth = null;   // it may have been an earlier month
            saveLocked(c);
            saveEventsLocked(c);
        }
        return () -> remember(c, id, ts != 0, plays, before);
    }

    private static long lastPlay(List<Event> log, String id, String ym, SimpleDateFormat month) {
        long last = 0;
        for (Event e : log) if (id.equals(e.id) && e.ts > last && ym.equals(month.format(new Date(e.ts)))) last = e.ts;
        return last;
    }

    private static void remember(Context c, String id, boolean onePlay, List<Event> plays, Map<String, Entry> before) {
        synchronized (LOCK) {
            List<Event> log = eventsLocked(c);
            log.addAll(plays);
            log.sort((a, b) -> Long.compare(a.ts, b.ts));
            for (Entry old : before.values()) {
                Entry now = null;
                for (Entry e : loadLocked(c)) if (id.equals(e.id) && old.ym.equals(e.ym)) now = e;
                if (now == null) { cache.add(copy(old)); continue; }
                now.plays += onePlay ? 1 : old.plays;
                now.listenedMs += onePlay ? plays.get(0).ms : old.listenedMs;
                now.lastPlayedAt = Math.max(now.lastPlayedAt, old.lastPlayedAt);
            }
            splitMonth = null;
            saveLocked(c);
            saveEventsLocked(c);
        }
    }

    private static UnifiedPlaylist.Entry song(Entry e) {
        UnifiedPlaylist.Entry s = new UnifiedPlaylist.Entry();
        s.source = sourceOf(e.id, e.uri);
        s.id = e.id;
        s.uri = e.uri == null ? "" : e.uri;
        s.title = e.name;
        s.artist = e.artist == null ? "" : e.artist;
        s.album = e.album == null ? "" : e.album;
        s.art = e.art == null ? "" : e.art;
        s.durationMs = e.durationMs;
        s.imported = UnifiedPlaylist.SRC_LOCAL.equals(s.source);   // looked up by name: the file may have moved since
        return s;
    }

    /** Everything the year-end story shows. */
    static final class Wrapped {
        String year, source;
        Summary sum;
        long minutes;
        /** plays per hour of day (0..23) and per weekday (0 = Monday) — from the play log. */
        final int[] hours = new int[24];
        final int[] weekdays = new int[7];
        int peakHour = -1, peakWeekday = -1;
        int longestStreak, activeDays;
        String topDay;           // yyyy-MM-dd with the most plays
        int topDayPlays;
        int newArtists;          // first heard this year
        final Map<String, Integer> sources = new LinkedHashMap<>();
        boolean hasLog;
    }

    static Wrapped wrapped(Context c, String year, String source) {
        Wrapped w = new Wrapped();
        w.year = year == null ? currentYear() : year;
        w.source = source == null ? "all" : source;
        w.sum = summaryForSource(c, "year:" + w.year, w.source);
        w.minutes = w.sum.totalMs / 60_000L;
        // service split from the monthly buckets (works for history recorded before the play log existed)
        countSources(c, w);
        java.util.Calendar cal = java.util.Calendar.getInstance();
        Map<String, Integer> perDay = new java.util.TreeMap<>();
        java.util.Set<String> before = new java.util.HashSet<>(), during = new java.util.HashSet<>();
        SimpleDateFormat dayFmt = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        countEvents(c, w, cal, before, dayFmt, perDay, during);
        int best = 0;
        for (int i = 0; i < 24; i++) if (w.hours[i] > best) { best = w.hours[i]; w.peakHour = i; }
        best = 0;
        for (int i = 0; i < 7; i++) if (w.weekdays[i] > best) { best = w.weekdays[i]; w.peakWeekday = i; }
        w.activeDays = perDay.size();
        for (Map.Entry<String, Integer> d : perDay.entrySet()) if (d.getValue() > w.topDayPlays) { w.topDayPlays = d.getValue(); w.topDay = d.getKey(); }
        // longest run of consecutive listening days
        longestStreak(perDay, dayFmt, w);
        for (String a : during) if (!before.contains(a)) w.newArtists++;
        return w;
    }

    private static void countSources(Context c, Recap.Wrapped w) {
        synchronized (LOCK) {
            for (Entry e : loadLocked(c)) {
                if (!w.year.equals(yearOfYm(e.ym)) || !matchesSource(e, w.source)) continue;
                String s = sourceOf(e.id, e.uri);
                Integer v = w.sources.get(s);
                w.sources.put(s, (v == null ? 0 : v) + e.plays);
            }
        }
    }

    private static void countEvents(Context c, Recap.Wrapped w, java.util.Calendar cal, java.util.Set<String> before,
            SimpleDateFormat dayFmt, Map<String, Integer> perDay, java.util.Set<String> during) {
        synchronized (LOCK) {
            for (Event e : eventsLocked(c)) {
                if (!"all".equals(w.source) && !w.source.equals(e.src)) continue;
                cal.setTimeInMillis(e.ts);
                String y = String.valueOf(cal.get(java.util.Calendar.YEAR));
                int cmp = y.compareTo(w.year);
                if (cmp < 0) { if (!LocalMusic.knownArtist(e.artist).isEmpty()) before.add(e.artist); continue; }
                if (cmp > 0) continue;
                w.hasLog = true;
                w.hours[cal.get(java.util.Calendar.HOUR_OF_DAY)]++;
                w.weekdays[(cal.get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7]++;
                String d = dayFmt.format(new Date(e.ts));
                Integer v = perDay.get(d);
                perDay.put(d, (v == null ? 0 : v) + 1);
                if (!LocalMusic.knownArtist(e.artist).isEmpty()) during.add(e.artist);
            }
        }
    }

    private static void longestStreak(Map<String, Integer> perDay, SimpleDateFormat dayFmt, Recap.Wrapped w) {
        int run = 0;
        long prev = Long.MIN_VALUE;
        for (String d : perDay.keySet()) {
            long day;
            try { day = dayFmt.parse(d).getTime() / 86_400_000L; } catch (Exception ex) { continue; }
            run = (prev != Long.MIN_VALUE && day - prev == 1) ? run + 1 : 1;
            prev = day;
            w.longestStreak = Math.max(w.longestStreak, run);
        }
    }

    /** Test helper: a play at a given moment (the story's clock / streak slides). */
    static void seedEventForTest(Context c, Player.Track t, long ts) {
        synchronized (LOCK) { logEventLocked(c, t, ts, t.duration > 0 ? t.duration : 200_000L); }
    }
}
