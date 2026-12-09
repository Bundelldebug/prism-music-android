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

    private static boolean matchesSource(Entry e, String source) {
        if (source == null || source.isEmpty() || "all".equals(source)) return true;
        boolean isYtm = (e.uri != null && e.uri.startsWith("ytm:")) || (e.id != null && e.id.startsWith("ytm:"));
        boolean isTidal = (e.uri != null && e.uri.startsWith("tidal:")) || (e.id != null && e.id.startsWith("tidal:"));
        boolean isSp = (e.uri != null && e.uri.startsWith("spotify:")) || (e.id != null && e.id.startsWith("sp:"));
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
        cache = new ArrayList<>();
        try {
            File f = storeFile(c);
            if (f == null || !f.exists()) return cache;
            JSONArray a = new JSONArray(new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                Entry e = new Entry();
                e.id = o.optString("id");
                e.uri = o.optString("uri");
                e.name = o.optString("name");
                e.artist = o.optString("artist");
                e.album = o.optString("album");
                e.art = o.optString("art");
                e.durationMs = o.optLong("dur", 180_000L);
                e.plays = o.optInt("plays", 1);
                e.listenedMs = o.optLong("ms", e.durationMs);
                e.lastPlayedAt = o.optLong("ts", 0L);
                e.ym = o.optString("ym", currentYm());
                cache.add(e);
            }
        } catch (Exception ignored) {}
        return cache;
    }

    private static void saveLocked(Context c) {
        try {
            File f = storeFile(c);
            if (f == null || cache == null) return;
            JSONArray a = new JSONArray();
            for (Entry e : cache) {
                a.put(new JSONObject()
                        .put("id", e.id)
                        .put("uri", e.uri)
                        .put("name", e.name)
                        .put("artist", e.artist)
                        .put("album", e.album)
                        .put("art", e.art == null ? "" : e.art)
                        .put("dur", e.durationMs)
                        .put("plays", e.plays)
                        .put("ms", e.listenedMs)
                        .put("ts", e.lastPlayedAt)
                        .put("ym", e.ym));
            }
            java.nio.file.Files.write(f.toPath(), a.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {}
    }

    /** Records a track play into the on-device Recap store (used for Local & YouTube Music). */
    static void recordPlay(Context c, Player.Track t) {
        if (t == null || t.id == null || t.name == null || t.name.isEmpty()) return;
        Context ctx = c != null ? c : Img.appContext;
        if (ctx == null) return;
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
                // Keep store compact (up to 600 monthly-track buckets)
                if (list.size() > 600) {
                    list.sort((x, y) -> Long.compare(y.lastPlayedAt, x.lastPlayedAt));
                    while (list.size() > 500) list.remove(list.size() - 1);
                }
                saveLocked(ctx);
                logEventLocked(ctx, t, now, dur);
            }
        });
    }

    /** Computes Recap summary for all sources combined ("all"). */
    static Summary prismSummary(Context c, String period) {
        return summaryForSource(c, period, "all");
    }

    /** Computes Local/Device Recap summary for period: "month", "quarter[:YYYY-Qn]", "year[:YYYY]", or "all". */
    static Summary localSummary(Context c, String period) {
        return summaryForSource(c, period, "local");
    }

    /** Computes YouTube Music Recap summary. */
    static Summary ytmSummary(Context c, String period) {
        return summaryForSource(c, period, "ytm");
    }

    /** Computes Spotify on-device Recap summary. */
    static Summary spotifySummary(Context c, String period) {
        return summaryForSource(c, period, "spotify");
    }

    /** Computes TIDAL on-device Recap summary. */
    static Summary tidalSummary(Context c, String period) {
        return summaryForSource(c, period, "tidal");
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
        Summary s = new Summary();
        String curYm = currentYm();
        String curQ = currentQuarterKey();
        String curY = currentYear();
        Map<String, Entry> tracks = new LinkedHashMap<>();
        Map<String, Entry> artists = new LinkedHashMap<>();
        Map<String, Entry> albums = new LinkedHashMap<>();
        synchronized (LOCK) {
            List<Entry> list = loadLocked(c);
            for (Entry e : list) {
                if (!matchesSource(e, source)) continue;
                if (!matchesPeriod(e, period, curYm, curQ, curY)) continue;
                s.totalPlays += e.plays;
                s.totalMs += e.listenedMs;
                int mo = monthOfYm(e.ym);
                if (mo >= 1 && mo <= 12) s.monthlyPlays[mo - 1] += e.plays;

                String tid = e.id != null ? e.id : (e.name + "|" + e.artist);
                Entry t = tracks.get(tid);
                if (t == null) {
                    t = copy(e);
                    tracks.put(tid, t);
                } else {
                    t.plays += e.plays;
                    t.listenedMs += e.listenedMs;
                }
                if (e.artist != null && !e.artist.isEmpty()) {
                    Entry ar = artists.get(e.artist);
                    if (ar == null) {
                        ar = copy(e);
                        ar.name = e.artist;
                        artists.put(e.artist, ar);
                    } else {
                        ar.plays += e.plays;
                        ar.listenedMs += e.listenedMs;
                    }
                }
                if (e.album != null && !e.album.isEmpty()) {
                    Entry al = albums.get(e.album);
                    if (al == null) {
                        al = copy(e);
                        al.name = e.album;
                        albums.put(e.album, al);
                    } else {
                        al.plays += e.plays;
                        al.listenedMs += e.listenedMs;
                    }
                }
            }
        }
        int bestMo = 0, bestMoPlays = 0;
        for (int i = 0; i < 12; i++) {
            if (s.monthlyPlays[i] > bestMoPlays) { bestMoPlays = s.monthlyPlays[i]; bestMo = i + 1; }
        }
        s.peakMonth = bestMo;
        s.uniqueTracks = tracks.size();
        s.uniqueArtists = artists.size();
        s.topTracks.addAll(tracks.values());
        s.topArtists.addAll(artists.values());
        s.topAlbums.addAll(albums.values());
        Collections.sort(s.topTracks, (a, b) -> Integer.compare(b.plays, a.plays));
        Collections.sort(s.topArtists, (a, b) -> Integer.compare(b.plays, a.plays));
        Collections.sort(s.topAlbums, (a, b) -> Integer.compare(b.plays, a.plays));
        for (Entry t : s.topTracks) {
            if (t.art != null && !t.art.isEmpty()) continue;
            String vid = YouTubeMusic.videoIdOf(t.uri != null && t.uri.startsWith("ytm:") ? t.uri : t.id);
            if ((t.uri != null && t.uri.startsWith("ytm:")) || (t.id != null && t.id.startsWith("ytm:"))) {
                if (!vid.isEmpty()) t.art = "https://i.ytimg.com/vi/" + vid + "/hqdefault.jpg";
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
        return s;
    }

    /** Seeds a specific (track, yyyy-MM, plays) bucket synchronously for tests. */
    static void seedEntryForTest(Context c, Player.Track t, String ym, int plays) {
        if (t == null || t.id == null) return;
        synchronized (LOCK) {
            if (cache == null) loadLocked(c);
            Entry e = new Entry();
            e.id = t.id;
            e.uri = t.uri;
            e.name = t.name;
            e.artist = t.artist == null ? "" : t.artist;
            e.album = t.album == null ? "" : t.album;
            e.art = t.artSmall != null ? t.artSmall : t.art;
            e.durationMs = t.duration > 0 ? t.duration : 210_000L;
            e.plays = Math.max(1, plays);
            e.listenedMs = e.plays * e.durationMs;
            e.lastPlayedAt = System.currentTimeMillis();
            e.ym = (ym == null || ym.length() < 7) ? currentYm() : ym;
            cache.add(e);
            saveLocked(c);
        }
    }

    /** Seeds test/demo stats synchronously for UI tests. */
    static void seedForTest(Context c, List<Player.Track> demo) {
        synchronized (LOCK) {
            cache = new ArrayList<>();
            String ym = currentYm();
            long now = System.currentTimeMillis();
            for (int i = 0; i < demo.size(); i++) {
                Player.Track t = demo.get(i);
                Entry e = new Entry();
                e.id = t.id;
                e.uri = t.uri;
                e.name = t.name;
                e.artist = t.artist;
                e.album = t.album;
                e.art = t.artSmall != null ? t.artSmall : t.art;
                e.durationMs = t.duration > 0 ? t.duration : 210_000L;
                e.plays = Math.max(2, 18 - i * 3);
                e.listenedMs = e.plays * e.durationMs;
                e.lastPlayedAt = now - i * 60_000L;
                e.ym = ym;
                cache.add(e);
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
        try {
            File f = eventsFile(c);
            if (f == null || !f.exists()) return events;
            JSONArray a = new JSONArray(new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            for (int i = 0; i < a.length(); i++) {
                JSONArray o = a.optJSONArray(i);
                if (o == null || o.length() < 6) continue;
                Event e = new Event();
                e.ts = o.optLong(0);
                e.id = o.optString(1);
                e.artist = o.optString(2);
                e.album = o.optString(3);
                e.src = o.optString(4);
                e.ms = o.optLong(5);
                events.add(e);
            }
        } catch (Exception ignored) {}
        return events;
    }

    private static void saveEventsLocked(Context c) {
        try {
            File f = eventsFile(c);
            if (f == null || events == null) return;
            JSONArray a = new JSONArray();
            for (Event e : events) {
                a.put(new JSONArray().put(e.ts).put(e.id).put(e.artist == null ? "" : e.artist)
                        .put(e.album == null ? "" : e.album).put(e.src).put(e.ms));
            }
            File tmp = new File(f.getPath() + ".tmp");
            java.nio.file.Files.write(tmp.toPath(), a.toString().getBytes(StandardCharsets.UTF_8));
            if (!tmp.renameTo(f)) java.nio.file.Files.write(f.toPath(), a.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {}
    }

    private static void logEventLocked(Context c, Player.Track t, long now, long dur) {
        List<Event> l = eventsLocked(c);
        Event e = new Event();
        e.ts = now;
        e.id = t.id;
        e.artist = t.artist == null ? "" : t.artist;
        e.album = t.album == null ? "" : t.album;
        e.src = sourceOf(t.id, t.uri);
        e.ms = dur;
        l.add(e);
        if (l.size() > MAX_EVENTS) l.subList(0, l.size() - MAX_EVENTS).clear();
        saveEventsLocked(c);
    }

    /** How many times this song was played (all months, all services). */
    static int playsOf(Context c, String id) {
        if (id == null) return 0;
        int n = 0;
        synchronized (LOCK) { for (Entry e : loadLocked(c)) if (id.equals(e.id)) n += e.plays; }
        return n;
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
        synchronized (LOCK) {
            for (Entry e : loadLocked(c)) {
                if (!w.year.equals(yearOfYm(e.ym)) || !matchesSource(e, w.source)) continue;
                String s = sourceOf(e.id, e.uri);
                Integer v = w.sources.get(s);
                w.sources.put(s, (v == null ? 0 : v) + e.plays);
            }
        }
        java.util.Calendar cal = java.util.Calendar.getInstance();
        Map<String, Integer> perDay = new java.util.TreeMap<>();
        java.util.Set<String> before = new java.util.HashSet<>(), during = new java.util.HashSet<>();
        SimpleDateFormat dayFmt = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        synchronized (LOCK) {
            for (Event e : eventsLocked(c)) {
                if (!"all".equals(w.source) && !w.source.equals(e.src)) continue;
                cal.setTimeInMillis(e.ts);
                String y = String.valueOf(cal.get(java.util.Calendar.YEAR));
                int cmp = y.compareTo(w.year);
                if (cmp < 0) { if (e.artist != null && !e.artist.isEmpty()) before.add(e.artist); continue; }
                if (cmp > 0) continue;
                w.hasLog = true;
                w.hours[cal.get(java.util.Calendar.HOUR_OF_DAY)]++;
                w.weekdays[(cal.get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7]++;
                String d = dayFmt.format(new Date(e.ts));
                Integer v = perDay.get(d);
                perDay.put(d, (v == null ? 0 : v) + 1);
                if (e.artist != null && !e.artist.isEmpty()) during.add(e.artist);
            }
        }
        int best = 0;
        for (int i = 0; i < 24; i++) if (w.hours[i] > best) { best = w.hours[i]; w.peakHour = i; }
        best = 0;
        for (int i = 0; i < 7; i++) if (w.weekdays[i] > best) { best = w.weekdays[i]; w.peakWeekday = i; }
        w.activeDays = perDay.size();
        for (Map.Entry<String, Integer> d : perDay.entrySet()) if (d.getValue() > w.topDayPlays) { w.topDayPlays = d.getValue(); w.topDay = d.getKey(); }
        // longest run of consecutive listening days
        int run = 0;
        long prev = Long.MIN_VALUE;
        for (String d : perDay.keySet()) {
            long day;
            try { day = dayFmt.parse(d).getTime() / 86_400_000L; } catch (Exception ex) { continue; }
            run = (prev != Long.MIN_VALUE && day - prev == 1) ? run + 1 : 1;
            prev = day;
            w.longestStreak = Math.max(w.longestStreak, run);
        }
        for (String a : during) if (!before.contains(a)) w.newArtists++;
        return w;
    }

    /** Test helper: a play at a given moment (the story's clock / streak slides). */
    static void seedEventForTest(Context c, Player.Track t, long ts) {
        synchronized (LOCK) { logEventLocked(c, t, ts, t.duration > 0 ? t.duration : 200_000L); }
    }
}
