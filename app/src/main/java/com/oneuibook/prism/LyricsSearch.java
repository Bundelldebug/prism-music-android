package com.oneuibook.prism;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

/** B1D7: finds songs by words of their lyrics, among the lyrics kept on this device (shown before, or the listener's own). */
final class LyricsSearch {
    static final int MIN = 2, MAX = 20;

    private LyricsSearch() {}

    static final class Hit {
        Widgets.Item item;
        String line;
    }

    /** Worker thread; {@code stop} ends it early when the text has changed. */
    static List<Hit> find(Context c, String query, List<Player.Track> library, BooleanSupplier stop) {
        List<Hit> out = new ArrayList<>();
        String want = plain(query);
        if (want.length() < MIN) return out;
        Map<String, Player.Track> songs = new HashMap<>(), names = new HashMap<>();
        for (UnifiedPlaylist.Entry e : Recap.songs(c)) {
            if (UnifiedPlaylist.SRC_LOCAL.equals(e.source)) continue;   // a file that is still here is in the library
            Player.Track t = e.toTrack();
            songs.put(e.id, t);
            names.put(name(t.name, t.artist), t);
        }
        for (Player.Track t : library) { songs.put(t.id, t); names.put(name(t.name, t.artist), t); }
        Set<String> shown = new HashSet<>();
        for (File f : files(new File(c.getFilesDir(), Lyrics.LOCAL_DIR))) {
            if (stop.getAsBoolean() || out.size() >= MAX) return out;
            JSONObject o = read(f);
            if (o == null) continue;
            Player.Track t = names.get(name(o.optString("title"), o.optString("artist")));
            if (t == null) continue;
            String line = null;
            for (String l : o.optString("raw").split("\n")) if (line == null) line = match(l.replaceAll("[\\[<][0-9:.]+[\\]>]", ""), want);
            shown.add(t.id);   // the kept lyrics of a service are not what this song shows
            add(out, t, line);
        }
        for (File f : files(new File(c.getFilesDir(), Lyrics.KEEP_DIR))) {
            if (stop.getAsBoolean() || out.size() >= MAX) return out;
            JSONObject o = read(f);
            Player.Track t = o == null ? null : songs.get(o.optString("id"));
            JSONArray lines = o == null ? null : o.optJSONArray("lines");
            if (t == null || lines == null || shown.contains(t.id)) continue;
            String line = null;
            for (int i = 0; i < lines.length() && line == null; i++) {
                JSONObject l = lines.optJSONObject(i);
                if (l == null) continue;
                line = match(l.optString("x"), want);
                if (line == null) line = match(l.optString("tr"), want);
            }
            add(out, t, line);
        }
        return out;
    }

    private static void add(List<Hit> out, Player.Track t, String line) {
        if (line == null) return;
        Hit h = new Hit();
        h.item = LocalMusic.isLocal(t) ? LocalMusic.item(t) : UnifiedPlaylist.Entry.fromTrack(t).toItem();
        h.line = line;
        h.item.subtitle = "“" + line + "” · " + t.artist;
        out.add(h);
    }

    private static String match(String line, String want) { return plain(line).contains(want) ? line.trim() : null; }

    /** Lower case, one space between words, without punctuation: "Don't stop," is found by "dont stop". */
    static String plain(String s) {
        return (s == null ? "" : s).toLowerCase(Locale.ROOT).replaceAll("[\\p{P}\\p{S}]+", "").replaceAll("\\s+", " ").trim();
    }

    private static String name(String title, String artist) { return plain(title) + "\n" + plain(LocalMusic.knownArtist(artist)); }

    private static File[] files(File dir) {
        File[] l = dir.listFiles((d, n) -> n.endsWith(".json"));
        return l == null ? new File[0] : l;
    }

    private static JSONObject read(File f) {
        try { return new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8)); } catch (Exception e) { return null; }
    }
}
