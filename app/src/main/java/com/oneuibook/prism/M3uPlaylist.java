package com.oneuibook.prism;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * B1C1: M3U / M3U8 playlist import and export.
 * Import matches paths, filenames and #EXTINF artist/title/duration against the on-device library
 * and creates a new Unified Playlist. Export writes a standard UTF-8 #EXTM3U playlist.
 */
final class M3uPlaylist {
    private M3uPlaylist() {}

    private static final int MAX_BYTES = 4 * 1024 * 1024;

    static final class Item {
        String path = "";
        String artist = "";
        String title = "";
        long durationMs;
    }

    static final class ImportResult {
        /** What could not be found here, as "title — artist". */
        List<String> lost = new ArrayList<>();
        UnifiedPlaylist.Playlist playlist;
        int matched;
        int missing;
    }

    /** B1D9: the comma before the title, not one inside a quoted value (tvg-name="Rock, Pop"). */
    private static int commaAfterLength(String s) {
        boolean quoted = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"') quoted = !quoted;
            else if (c == ',' && !quoted) return i;
        }
        return s.indexOf(',');   // a quote that is never closed
    }

    static List<Item> parse(String text) {
        List<Item> out = new ArrayList<>();
        if (text == null || text.isEmpty()) return out;
        String clean = text.replace("\uFEFF", "").replace("\r\n", "\n").replace('\r', '\n');
        String pendingArtist = "", pendingTitle = "";
        long pendingDurMs = 0L;
        for (String rawLine : clean.split("\n")) {
            String line = rawLine.trim();
            if (line.isEmpty()) continue;
            if (line.startsWith("#EXTINF:")) {
                String rest = line.substring(8);
                int comma = commaAfterLength(rest);
                if (comma >= 0) {
                    try {
                        // "#EXTINF:215 tvg-id=\"x\",…": some programs write more than the length
                        long sec = Math.round(Double.parseDouble(rest.substring(0, comma).trim().split("\\s")[0]));
                        pendingDurMs = sec > 0 ? sec * 1000L : 0L;
                    } catch (NumberFormatException ignored) { pendingDurMs = 0L; }
                    String meta = rest.substring(comma + 1).trim();
                    int dash = meta.indexOf(" - ");
                    if (dash > 0) {
                        pendingArtist = meta.substring(0, dash).trim();
                        pendingTitle = meta.substring(dash + 3).trim();
                    } else {
                        pendingArtist = "";
                        pendingTitle = meta;
                    }
                }
                continue;
            }
            if (line.startsWith("#")) continue;
            Item it = new Item();
            it.path = line;
            it.artist = LocalMusic.knownArtist(pendingArtist);
            it.title = pendingTitle.isEmpty() ? stemOf(line) : pendingTitle;
            it.durationMs = pendingDurMs;
            out.add(it);
            pendingArtist = "";
            pendingTitle = "";
            pendingDurMs = 0L;
        }
        return out;
    }

    static String serialize(String name, List<UnifiedPlaylist.Entry> entries, java.util.function.Function<UnifiedPlaylist.Entry, String> pathFor) {
        StringBuilder sb = new StringBuilder();
        sb.append("#EXTM3U\n");
        if (name != null && !name.trim().isEmpty()) {
            sb.append("#PLAYLIST:").append(name.trim().replace('\n', ' ').replace('\r', ' ')).append('\n');
        }
        if (entries != null) {
            for (UnifiedPlaylist.Entry e : entries) {
                if (e == null) continue;
                long sec = e.durationMs > 0 ? Math.round(e.durationMs / 1000.0) : -1L;
                String artist = LocalMusic.knownArtist(e.artist).replace('\n', ' ').trim();
                String title = e.title == null ? "" : e.title.replace('\n', ' ').trim();
                sb.append("#EXTINF:").append(sec).append(',');
                if (!artist.isEmpty()) sb.append(artist).append(" - ");
                sb.append(title).append('\n');
                String target = pathFor != null ? pathFor.apply(e) : null;
                if (target == null || target.isEmpty()) target = (e.uri != null && !e.uri.isEmpty()) ? e.uri : e.id;
                sb.append(target).append('\n');
            }
        }
        return sb.toString();
    }

    static ImportResult importToUnified(Context c, String playlistName, InputStream in) throws IOException {
        byte[] data = readAllLimited(in);
        String text = decode(data);
        List<Item> items = parse(text);
        List<Player.Track> matched = new ArrayList<>();
        int missing = 0;
        List<String> lost = new ArrayList<>();
        java.util.Map<String, String> files = filesById(c);
        for (Item it : items) {
            Player.Track hit = byFile(it, LocalMusic.songs, files);
            if (hit == null) hit = findInLibrary(it);
            if (hit != null) matched.add(hit);
            else if (it.path.startsWith("spotify:") || it.path.startsWith("ytm:") || it.path.startsWith("tidal:")) {
                Player.Track st = new Player.Track();
                String[] known = UnifiedPlaylist.idAndUri(it.path);
                st.id = known[0];
                st.uri = known[1];
                st.name = it.title;
                st.artist = it.artist;
                st.duration = it.durationMs;
                matched.add(st);
            } else {
                missing++;
                lost.add(it.artist.isEmpty() ? it.title : it.title + " — " + it.artist);
            }
        }
        String cleanName = playlistName == null ? "M3U" : playlistName.replaceAll("\\.(?i)m3u8?$", "").trim();
        if (cleanName.isEmpty()) cleanName = "M3U";
        UnifiedPlaylist.Playlist pl = UnifiedPlaylist.create(c, cleanName, "");
        List<UnifiedPlaylist.Entry> entries = new ArrayList<>();
        for (Player.Track t : matched) entries.add(UnifiedPlaylist.Entry.fromTrack(t));
        UnifiedPlaylist.addEntries(c, pl.id, entries);
        ImportResult res = new ImportResult();
        res.playlist = pl;
        res.matched = matched.size();
        res.missing = missing;
        res.lost = lost;
        return res;
    }

    static void exportUnified(Context c, UnifiedPlaylist.Playlist pl, OutputStream out) throws IOException {
        String text = serialize(pl == null ? "" : pl.name, pl == null ? null : pl.tracks, e -> {
            if (!UnifiedPlaylist.SRC_LOCAL.equals(e.source)) return e.uri;
            String p = audioPathOf(c, e.uri);
            return p != null && !p.isEmpty() ? p : e.uri;
        });
        out.write(text.getBytes(StandardCharsets.UTF_8));
    }

    /** Where every song of this device is stored: song id → path. */
    private static java.util.Map<String, String> filesById(Context c) {
        java.util.Map<String, String> out = new java.util.HashMap<>();
        try (Cursor cur = c.getContentResolver().query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                new String[]{MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DATA}, null, null, null)) {
            while (cur != null && cur.moveToNext()) if (cur.getString(1) != null) out.put("local:" + cur.getLong(0), cur.getString(1));
        } catch (Throwable ignored) {}
        return out;
    }

    /**
     * B1D2: the song whose file the line names. Tags often differ from the file name, and the folders in front differ
     * between devices, so the paths are compared from their ends. A bare file name needs an equal length as well, or a
     * list that says nothing else about its songs.
     */
    static Player.Track byFile(Item it, List<Player.Track> songs, java.util.Map<String, String> files) {
        String[] want = segments(it.path);
        Player.Track best = null;
        int most = 0;
        boolean several = false;
        for (Player.Track t : songs) {
            String path = files.get(t.id);
            if (path == null) continue;
            boolean lengths = it.durationMs > 0 && t.duration > 0;
            if (lengths && Math.abs(t.duration - it.durationMs) > 3000L) continue;
            String[] have = segments(path);
            int same = 0;
            while (same < want.length && same < have.length && want[want.length - 1 - same].equals(have[have.length - 1 - same])) same++;
            if (same == 1 && !lengths && !(it.artist.isEmpty() && want[want.length - 1].replaceAll("\\.[^.]*$", "").matches(".*\\p{L}.*"))) continue;
            if (same > most) { most = same; best = t; several = false; }
            else if (same == most && same > 0) several = true;
        }
        return several && most < 2 ? null : best;
    }

    private static String[] segments(String path) {
        String p = plainPath(path).replaceAll("^/+", "").toLowerCase(Locale.ROOT);
        return java.text.Normalizer.normalize(p, java.text.Normalizer.Form.NFC).split("/+");
    }

    private static Player.Track findInLibrary(Item it) {
        if (it.path.startsWith("content://")) {
            Player.Track byUri = LocalMusic.findSong(it.path, it.title, it.artist, it.durationMs);
            if (byUri != null) return byUri;
        }
        String wantStem = stemOf(it.path).toLowerCase(Locale.ROOT);
        for (Player.Track t : LocalMusic.songs) {
            if (t.name != null && t.artist != null
                    && !it.artist.isEmpty()
                    && t.name.equalsIgnoreCase(it.title)
                    && LocalMusic.knownArtist(t.artist).equalsIgnoreCase(it.artist)
                    && (it.durationMs <= 0 || t.duration <= 0 || Math.abs(t.duration - it.durationMs) <= 3000L)) {
                return t;
            }
        }
        if (it.artist.isEmpty() && !it.title.isEmpty()) {
            for (Player.Track t : LocalMusic.songs) {
                if (t.name != null && t.name.equalsIgnoreCase(it.title)
                        && (it.durationMs <= 0 || t.duration <= 0 || Math.abs(t.duration - it.durationMs) <= 3000L)) {
                    return t;
                }
            }
        }
        for (Player.Track t : LocalMusic.songs) {
            String n = t.name == null ? "" : t.name.toLowerCase(Locale.ROOT);
            if (!wantStem.isEmpty() && (n.equals(wantStem) || wantStem.endsWith(" - " + n)) && maybeSame(it, t, wantStem)) return t;
        }
        return null;
    }

    /** The file name fits; without an equal length the artist must not say it is someone else's song of that name. */
    private static boolean maybeSame(Item it, Player.Track t, String stem) {
        if (it.durationMs > 0 && t.duration > 0) return Math.abs(t.duration - it.durationMs) <= 3000L;
        String want = it.artist.toLowerCase(Locale.ROOT), have = LocalMusic.knownArtist(t.artist).toLowerCase(Locale.ROOT);
        return want.isEmpty() || have.isEmpty() || want.contains(have) || have.contains(want) || stem.contains(have);
    }

    private static String audioPathOf(Context c, String uriStr) {
        if (c == null || uriStr == null || !uriStr.startsWith("content://")) return uriStr;
        try (Cursor cur = c.getContentResolver().query(Uri.parse(uriStr), new String[]{MediaStore.Audio.Media.DATA}, null, null, null)) {
            if (cur != null && cur.moveToFirst()) return cur.getString(0);
        } catch (Throwable ignored) {}
        return uriStr;
    }

    static String stemOf(String path) {
        String p = plainPath(path);
        int slash = p.lastIndexOf('/');
        String file = slash >= 0 ? p.substring(slash + 1) : p;
        int dot = file.lastIndexOf('.');
        return dot > 0 ? file.substring(0, dot) : file;
    }

    private static String plainPath(String path) {
        String p = path == null ? "" : path.trim();
        if (p.regionMatches(true, 0, "file://", 0, 7)) p = p.substring(7);
        if (p.indexOf('%') >= 0) {
            try { p = java.net.URLDecoder.decode(p.replace("+", "%2B"), "UTF-8"); } catch (Throwable ignored) {}
        }
        return p.replace('\\', '/');
    }

    private static byte[] readAllLimited(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) >= 0) {
            if (bos.size() + n > MAX_BYTES) throw new IOException("M3U too large");
            bos.write(buf, 0, n);
        }
        return bos.toByteArray();
    }

    private static String decode(byte[] data) {
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString();
        } catch (Exception e) {
            try { return new String(data, Charset.forName("EUC-KR")); }
            catch (Exception ex) { return new String(data, StandardCharsets.ISO_8859_1); }
        }
    }
}
