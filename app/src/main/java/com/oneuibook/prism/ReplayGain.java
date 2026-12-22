package com.oneuibook.prism;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * B1B8: real volume leveling for music on this device. Reads the ReplayGain values that taggers write into the files
 * (ID3v2 TXXX, APEv2, Vorbis comments in FLAC / Ogg / Opus including R128, iTunes freeform atoms in MP4) and turns them
 * into a volume. MediaPlayer cannot play louder than the file, so songs are only ever turned down.
 */
final class ReplayGain {
    private ReplayGain() {}

    static final class Tags {
        /** dB, NaN when the file does not say. */
        float track = Float.NaN, album = Float.NaN;

        boolean any() { return !Float.isNaN(track) || !Float.isNaN(album); }

        float db(boolean wholeAlbum) {
            float want = wholeAlbum ? album : track, other = wholeAlbum ? track : album;
            return Float.isNaN(want) ? other : want;
        }
    }

    // ---------------------------------------------------------------- volume
    private static final String PREF_TYPICAL = "rg_typical_db";
    private static final float UNKNOWN_DB = -1.3f;
    private static final Map<String, Tags> CACHE = new LinkedHashMap<String, Tags>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Tags> e) { return size() > 400; }
    };
    private static final ExecutorService READER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "prism-replaygain");
        t.setDaemon(true);
        return t;
    });

    static float volume(float db) { return Math.min(1f, (float) Math.pow(10, Math.max(-24f, db) / 20.0)); }

    /** Volume for the song; one without values gets what this library's songs typically get, so it does not stick out. */
    static float factor(Context c, Player.Track t, boolean wholeAlbum) {
        if (c == null || t == null || !BitPerfect.replayGain(c)) return 1f;
        Tags g;
        synchronized (CACHE) { g = CACHE.get(t.id); }
        return volume(g != null && g.any() ? g.db(wholeAlbum) : MainActivity.prefs(c).getFloat(PREF_TYPICAL, UNKNOWN_DB));
    }

    private static boolean known(String id) { synchronized (CACHE) { return CACHE.containsKey(id); } }

    /** Runs {@code then} on the main thread once the song's values are read: at once when leveling is off or they are known. */
    static void whenKnown(Context c, Player.Track t, Runnable then) {
        if (c == null || t == null || t.uri == null || !BitPerfect.replayGain(c) || known(t.id) || LocalShare.isSharedTrack(t)) {
            then.run();
            return;
        }
        final String id = t.id;
        final Uri uri = Uri.parse(t.uri);
        // a slow card must not keep the music waiting
        final boolean[] ran = {false};
        Runnable once = () -> { if (!ran[0]) { ran[0] = true; then.run(); } };
        Spotify.MAIN.postDelayed(once, 400L);
        READER.execute(() -> {
            Tags g = new Tags();
            try (ParcelFileDescriptor fd = c.getContentResolver().openFileDescriptor(uri, "r")) {
                if (fd != null) try (FileInputStream in = new FileInputStream(fd.getFileDescriptor())) { g = read(in.getChannel()); }
            } catch (Exception unreadable) { /* plays like a song without values */ }
            synchronized (CACHE) { CACHE.put(id, g); }
            if (g.any()) learn(c, g.db(false));
            Spotify.MAIN.post(once);
        });
    }

    private static void learn(Context c, float db) {
        SharedPreferences p = MainActivity.prefs(c);
        float old = p.getFloat(PREF_TYPICAL, Float.NaN);
        float now = Float.isNaN(old) ? db : old + (db - old) * 0.1f;
        p.edit().putFloat(PREF_TYPICAL, Math.max(-12f, Math.min(0f, now))).apply();
    }

    // ---------------------------------------------------------------- reading
    private static final int MAX_BLOCK = 4 * 1024 * 1024;

    static Tags read(FileChannel f) throws IOException {
        Tags out = new Tags();
        long start = 0;
        byte[] h = bytes(f, 0, 12);
        if (h.length < 12) return out;
        if (h[0] == 'I' && h[1] == 'D' && h[2] == '3') {
            int size = syncsafe(h, 6);
            id3(bytes(f, 0, Math.min(size + 10, MAX_BLOCK)), out);
            start = size + 10L + ((h[5] & 0x10) != 0 ? 10 : 0);
            h = bytes(f, start, 12);
        }
        if (starts(h, 0, "fLaC")) flac(f, start + 4, out);
        else if (starts(h, 0, "OggS")) ogg(f, start, out);
        else if (starts(h, 4, "ftyp")) mp4(f, 0, f.size(), 0, out);
        if (!out.any()) ape(f, out);
        return out;
    }

    /** One "name = value" pair of whatever tag format. */
    static void take(String name, String value, Tags out) {
        String n = name.trim().toLowerCase(Locale.ROOT);
        boolean album = n.endsWith("album_gain");
        if (!album && !n.endsWith("track_gain")) return;
        float db;
        try {
            if (n.startsWith("replaygain_")) db = Float.parseFloat(value.toLowerCase(Locale.ROOT).replace("db", "").replace(',', '.').trim());
            // Opus: 1/256 dB towards -23 LUFS; ReplayGain aims at -18
            else if (n.startsWith("r128_")) db = Integer.parseInt(value.trim()) / 256f + 5f;
            else return;
        } catch (NumberFormatException e) { return; }
        if (!(Math.abs(db) <= 60f)) return;
        // a file with both kinds keeps the first one it names
        if (album) { if (Float.isNaN(out.album)) out.album = db; }
        else if (Float.isNaN(out.track)) out.track = db;
    }

    private static void id3(byte[] b, Tags out) {
        int ver = b[3], end = b.length, p = 10;
        if (ver < 2 || ver > 4) return;
        if ((b[5] & 0x80) != 0 && ver < 4) { b = unsync(b); end = b.length; }
        if ((b[5] & 0x40) != 0 && ver > 2 && p + 4 <= end) p += ver == 4 ? syncsafe(b, p) : 4 + be32(b, p);
        int head = ver == 2 ? 6 : 10;
        while (p >= 10 && p + head <= end && b[p] != 0) {
            int size = ver == 2 ? (b[p + 3] & 255) << 16 | (b[p + 4] & 255) << 8 | b[p + 5] & 255
                    : ver == 4 ? syncsafe(b, p + 4) : be32(b, p + 4);
            int body = p + head;
            if (size <= 0 || size > end - body) return;
            if (starts(b, p, ver == 2 ? "TXX" : "TXXX")) {
                byte[] frame = java.util.Arrays.copyOfRange(b, body, body + size);
                if (ver == 4 && (b[p + 9] & 0x01) != 0 && frame.length > 4) frame = java.util.Arrays.copyOfRange(frame, 4, frame.length);
                userText(frame, out);
            }
            p = body + size;
        }
    }

    /** encoding, description, 0, value */
    private static void userText(byte[] b, Tags out) {
        if (b.length < 3) return;
        int enc = b[0];
        Charset cs = enc == 1 ? StandardCharsets.UTF_16 : enc == 2 ? StandardCharsets.UTF_16BE
                : enc == 3 ? StandardCharsets.UTF_8 : StandardCharsets.ISO_8859_1;
        int wide = enc == 1 || enc == 2 ? 2 : 1, z = 1;
        while (z + wide <= b.length && (b[z] != 0 || wide == 2 && b[z + 1] != 0)) z += wide;
        if (z + wide > b.length) return;
        String value = new String(b, z + wide, b.length - z - wide, cs);
        int nul = value.indexOf('\0');
        take(new String(b, 1, z - 1, cs), nul < 0 ? value : value.substring(0, nul), out);
    }

    private static byte[] unsync(byte[] b) {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream(b.length);
        o.write(b, 0, 10);
        for (int i = 10; i < b.length; i++) {
            o.write(b[i]);
            if ((b[i] & 255) == 0xFF && i + 1 < b.length && b[i + 1] == 0) i++;
        }
        return o.toByteArray();
    }

    private static void flac(FileChannel f, long p, Tags out) throws IOException {
        for (int blocks = 0; blocks < 128; blocks++) {
            byte[] h = bytes(f, p, 4);
            if (h.length < 4) return;
            int size = (h[1] & 255) << 16 | (h[2] & 255) << 8 | h[3] & 255;
            if ((h[0] & 0x7F) == 4) { comments(bytes(f, p + 4, Math.min(size, MAX_BLOCK)), 0, out); return; }
            if ((h[0] & 0x80) != 0) return;
            p += 4L + size;
        }
    }

    /** Vorbis comment block: vendor, count, then "NAME=value" with little-endian lengths. */
    private static void comments(byte[] b, int p, Tags out) {
        if (p + 4 > b.length) return;
        long at = p + 4L + le32(b, p);
        if (at < p || at + 4 > b.length) return;
        long n = le32(b, (int) at);
        at += 4;
        for (long i = 0; i < n && at + 4 <= b.length; i++) {
            long len = le32(b, (int) at);
            at += 4;
            if (len < 0 || at + len > b.length) return;
            if (len < 256) {
                String s = new String(b, (int) at, (int) len, StandardCharsets.UTF_8);
                int eq = s.indexOf('=');
                if (eq > 0) take(s.substring(0, eq), s.substring(eq + 1), out);
            }
            at += len;
        }
    }

    /** The second packet of the first stream holds the comments; it may span many pages when it carries a cover. */
    private static void ogg(FileChannel f, long p, Tags out) throws IOException {
        java.io.ByteArrayOutputStream packet = new java.io.ByteArrayOutputStream();
        int number = 0;
        for (int pages = 0; pages < 2000 && packet.size() < MAX_BLOCK; pages++) {
            byte[] h = bytes(f, p, 27);
            if (h.length < 27 || !starts(h, 0, "OggS")) return;
            byte[] lace = bytes(f, p + 27, h[26] & 255);
            int total = 0;
            for (byte s : lace) total += s & 255;
            byte[] body = bytes(f, p + 27 + lace.length, total);
            int at = 0;
            for (byte s : lace) {
                int len = s & 255;
                if (at + len > body.length) return;
                if (number == 1) packet.write(body, at, len);
                at += len;
                if (len == 255) continue;
                if (number++ == 1) {
                    byte[] c = packet.toByteArray();
                    if (starts(c, 0, "OpusTags")) comments(c, 8, out);
                    else if (starts(c, 1, "vorbis")) comments(c, 7, out);
                    return;
                }
            }
            p += 27L + lace.length + total;
        }
    }

    /** moov / udta / meta / ilst / ---- : a "name" and a "data" atom side by side. */
    private static void mp4(FileChannel f, long p, long end, int depth, Tags out) throws IOException {
        for (int n = 0; p + 8 <= end && n < 4000; n++) {
            byte[] h = bytes(f, p, 16);
            if (h.length < 8) return;
            long size = be32(h, 0) & 0xFFFFFFFFL;
            int head = 8;
            if (size == 1 && h.length == 16) { size = ByteBuffer.wrap(h, 8, 8).getLong(); head = 16; }
            else if (size == 0) size = end - p;
            if (size < head || size > end - p) return;
            String type = new String(h, 4, 4, StandardCharsets.ISO_8859_1);
            boolean inside = depth == 0 && type.equals("moov") || depth == 1 && type.equals("udta")
                    || depth == 2 && type.equals("meta") || depth == 3 && type.equals("ilst");
            if (inside) { mp4(f, p + head + (type.equals("meta") ? 4 : 0), p + size, depth + 1, out); if (depth == 0) return; }
            else if (depth == 4 && type.equals("----") && size < 4096) freeform(bytes(f, p + head, (int) size - head), out);
            p += size;
        }
    }

    private static void freeform(byte[] b, Tags out) {
        String name = null, value = null;
        for (int p = 0; p + 8 <= b.length; ) {
            int size = be32(b, p);
            if (size < 12 || size > b.length - p) return;
            if (starts(b, p + 4, "name")) name = new String(b, p + 12, size - 12, StandardCharsets.UTF_8);
            else if (starts(b, p + 4, "data") && size > 16) value = new String(b, p + 16, size - 16, StandardCharsets.UTF_8);
            p += size;
        }
        if (name != null && value != null) take(name, value, out);
    }

    /** APEv2 at the end of the file (mp3gain and others), possibly in front of an ID3v1 tag. */
    private static void ape(FileChannel f, Tags out) throws IOException {
        long end = f.size();
        byte[] foot = bytes(f, end - 32, 32);
        if (!starts(foot, 0, "APETAGEX")) {
            if (!starts(bytes(f, end - 128, 3), 0, "TAG")) return;
            end -= 128;
            foot = bytes(f, end - 32, 32);
            if (!starts(foot, 0, "APETAGEX")) return;
        }
        long size = le32(foot, 12);
        if (size < 32 || size > MAX_BLOCK || size > end) return;
        byte[] b = bytes(f, end - size, (int) size - 32);
        for (int p = 0; p + 9 < b.length; ) {
            long len = le32(b, p);
            int z = p + 8;
            while (z < b.length && b[z] != 0) z++;
            if (len < 0 || z + 1 + len > b.length) return;
            if (len < 64) take(new String(b, p + 8, z - p - 8, StandardCharsets.ISO_8859_1), new String(b, z + 1, (int) len, StandardCharsets.UTF_8), out);
            p = z + 1 + (int) len;
        }
    }

    /** Up to {@code n} bytes at {@code at}; shorter at the end of the file. */
    private static byte[] bytes(FileChannel f, long at, int n) throws IOException {
        if (at < 0 || n <= 0 || at >= f.size()) return new byte[0];
        ByteBuffer b = ByteBuffer.allocate((int) Math.min(n, f.size() - at));
        while (b.hasRemaining()) { int r = f.read(b, at + b.position()); if (r <= 0) break; }
        return b.position() == b.capacity() ? b.array() : java.util.Arrays.copyOf(b.array(), b.position());
    }

    private static boolean starts(byte[] b, int at, String s) {
        if (at < 0 || at + s.length() > b.length) return false;
        for (int i = 0; i < s.length(); i++) if (b[at + i] != (byte) s.charAt(i)) return false;
        return true;
    }

    private static int be32(byte[] b, int p) { return (b[p] & 255) << 24 | (b[p + 1] & 255) << 16 | (b[p + 2] & 255) << 8 | b[p + 3] & 255; }
    private static long le32(byte[] b, int p) { return (b[p] & 255L) | (b[p + 1] & 255L) << 8 | (b[p + 2] & 255L) << 16 | (b[p + 3] & 255L) << 24; }
    private static int syncsafe(byte[] b, int p) { return (b[p] & 127) << 21 | (b[p + 1] & 127) << 14 | (b[p + 2] & 127) << 7 | b[p + 3] & 127; }
}
