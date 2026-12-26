package com.oneuibook.prism;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * B1C1: reads lyrics stored next to an audio file (.lrc) or embedded inside the file itself
 * (ID3v2 USLT/SYLT, FLAC/Ogg/Opus Vorbis comments LYRICS/UNSYNCEDLYRICS/SYNCEDLYRICS, MP4 ©lyr).
 */
final class EmbeddedLyrics {
    private EmbeddedLyrics() {}

    private static final int MAX_BYTES = 512 * 1024;
    private static final int MAX_TAG_BLOCK = 4 * 1024 * 1024;
    private static final Pattern LRC_TIME = Pattern.compile("\\[\\d{1,2}:\\d{2}(?:[.:]\\d{1,3})?]");

    static Lyrics.Result read(Context c, Player.Track track) {
        if (c == null || track == null || track.uri == null || !LocalMusic.isLocal(track) || LocalShare.isSharedTrack(track)) {
            return null;
        }
        // 1) Sidecar .lrc next to the audio file
        String path = resolveAudioPath(c, Uri.parse(track.uri));
        if (path != null) {
            Lyrics.Result side = readSidecar(c, path);
            if (side != null) return side;
        }
        // 2) Embedded tags inside the audio file
        try (ParcelFileDescriptor fd = c.getContentResolver().openFileDescriptor(Uri.parse(track.uri), "r")) {
            if (fd != null) {
                try (FileInputStream in = new FileInputStream(fd.getFileDescriptor())) {
                    String raw = readEmbedded(in.getChannel());
                    if (raw != null && !raw.trim().isEmpty()) {
                        Lyrics.Result r = toResult(raw, c.getString(R.string.lyr_embedded_source));
                        if (r != null) return r;
                    }
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static String resolveAudioPath(Context c, Uri uri) {
        if ("file".equals(uri.getScheme())) return uri.getPath();
        if (!"content".equals(uri.getScheme())) return null;
        try (Cursor cur = c.getContentResolver().query(uri, new String[]{MediaStore.Audio.Media.DATA}, null, null, null)) {
            if (cur != null && cur.moveToFirst()) {
                String p = cur.getString(0);
                if (p != null && !p.isEmpty()) return p;
            }
        } catch (Throwable ignored) {}
        return null;
    }

    static Lyrics.Result readSidecar(Context c, String audioPath) {
        int dot = audioPath.lastIndexOf('.');
        int sep = Math.max(audioPath.lastIndexOf('/'), audioPath.lastIndexOf('\\'));
        String base = dot > sep ? audioPath.substring(0, dot) : audioPath;
        File[] candidates = {new File(base + ".lrc"), new File(base + ".LRC")};
        for (File f : candidates) {
            if (!f.isFile() || !f.canRead() || f.length() == 0 || f.length() > MAX_BYTES) continue;
            try {
                String text = decodeText(Files.readAllBytes(f.toPath()));
                String label = c != null ? c.getString(R.string.lyr_sidecar_source) : "LRC file";
                Lyrics.Result r = toResult(text, label);
                if (r != null) return r;
            } catch (Throwable ignored) {}
        }
        return null;
    }

    static Lyrics.Result toResult(String raw, String providerLabel) {
        if (raw == null) return null;
        String clean = raw.replace("\uFEFF", "").replace("\r\n", "\n").replace('\r', '\n').trim();
        if (clean.isEmpty()) return null;
        boolean synced = LRC_TIME.matcher(clean).find();
        Lyrics.Result r = synced ? Lyrics.parse(clean, "") : Lyrics.parse("", clean);
        if (r == null || r.lines == null || r.lines.isEmpty()) return null;
        r.source = providerLabel;
        return r;
    }

    private static String decodeText(byte[] data) {
        if (data.length >= 2 && (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xFE) {
            return new String(data, 2, data.length - 2, StandardCharsets.UTF_16LE);
        }
        if (data.length >= 2 && (data[0] & 0xFF) == 0xFE && (data[1] & 0xFF) == 0xFF) {
            return new String(data, 2, data.length - 2, StandardCharsets.UTF_16BE);
        }
        try {
            Charset utf8 = StandardCharsets.UTF_8;
            return utf8.newDecoder().decode(ByteBuffer.wrap(data)).toString();
        } catch (Exception e) {
            try {
                return new String(data, Charset.forName("EUC-KR"));
            } catch (Exception ex) {
                return new String(data, StandardCharsets.ISO_8859_1);
            }
        }
    }

    static String readEmbedded(FileChannel f) throws IOException {
        if (f == null || f.size() < 12) return null;
        long start = 0;
        byte[] h = bytes(f, 0, 12);
        if (h.length < 12) return null;
        if (h[0] == 'I' && h[1] == 'D' && h[2] == '3') {
            int size = syncsafe(h, 6);
            String id3Res = id3(bytes(f, 0, Math.min(size + 10, MAX_TAG_BLOCK)));
            if (id3Res != null && !id3Res.trim().isEmpty()) return id3Res;
            start = size + 10L + ((h[5] & 0x10) != 0 ? 10 : 0);
            h = bytes(f, start, 12);
        }
        if (starts(h, 0, "fLaC")) return flac(f, start + 4);
        if (starts(h, 0, "OggS")) return ogg(f, start);
        if (starts(h, 4, "ftyp")) return mp4(f, 0, f.size(), 0);
        return null;
    }

    private static String id3(byte[] b) {
        if (b.length < 10) return null;
        int ver = b[3], end = b.length, p = 10;
        if (ver < 2 || ver > 4) return null;
        if ((b[5] & 0x80) != 0 && ver < 4) { b = unsync(b); end = b.length; }
        if ((b[5] & 0x40) != 0 && ver > 2 && p + 4 <= end) p += ver == 4 ? syncsafe(b, p) : 4 + be32(b, p);
        int head = ver == 2 ? 6 : 10;
        String unsynced = null;
        while (p >= 10 && p + head <= end && b[p] != 0) {
            int size = ver == 2 ? (b[p + 3] & 255) << 16 | (b[p + 4] & 255) << 8 | b[p + 5] & 255
                    : ver == 4 ? syncsafe(b, p + 4) : be32(b, p + 4);
            int body = p + head;
            if (size <= 0 || size > end - body) break;
            boolean isSylt = starts(b, p, ver == 2 ? "SLT" : "SYLT");
            boolean isUslt = starts(b, p, ver == 2 ? "ULT" : "USLT");
            if (isSylt || isUslt) {
                byte[] frame = Arrays.copyOfRange(b, body, body + size);
                if (ver == 4 && (b[p + 9] & 0x02) != 0) {
                    frame = unsyncRange(frame, 0, frame.length);
                }
                if (ver == 4 && (b[p + 9] & 0x01) != 0 && frame.length > 4) {
                    frame = Arrays.copyOfRange(frame, 4, frame.length);
                }
                if (isSylt) {
                    String s = parseSylt(frame);
                    if (s != null && !s.isEmpty()) return s;
                } else if (unsynced == null) {
                    unsynced = parseUslt(frame);
                }
            }
            p = body + size;
        }
        return unsynced;
    }

    private static String parseUslt(byte[] b) {
        if (b.length < 5) return null;
        int enc = b[0] & 0xFF;
        Charset cs = charsetOf(enc);
        int wide = (enc == 1 || enc == 2) ? 2 : 1;
        int z = 4; // skip encoding + 3-byte lang
        while (z + wide <= b.length && !isZero(b, z, wide)) z += wide;
        int start = z + wide;
        if (start >= b.length) return null;
        String text = (enc == 0 ? legacy(Arrays.copyOfRange(b, start, b.length)) : new String(b, start, b.length - start, cs)).trim();
        return text.isEmpty() ? null : text;
    }

    private static String parseSylt(byte[] b) {
        if (b.length < 8) return null;
        int enc = b[0] & 0xFF;
        int timeFmt = b[4] & 0xFF; // 2 = milliseconds
        if (timeFmt != 2) return null;
        Charset cs = charsetOf(enc);
        int wide = (enc == 1 || enc == 2) ? 2 : 1;
        int p = 6; // enc(1) + lang(3) + timeFmt(1) + contentType(1)
        int utf16Endian = enc == 2 ? 2 : 0; // 0 = undecided, 1 = LE, 2 = BE
        if (enc == 1 && p + 2 <= b.length) {
            int b0 = b[p] & 0xFF, b1 = b[p + 1] & 0xFF;
            if (b0 == 0xFE && b1 == 0xFF) utf16Endian = 2;
            else if (b0 == 0xFF && b1 == 0xFE) utf16Endian = 1;
        }
        while (p + wide <= b.length && !isZero(b, p, wide)) p += wide;
        p += wide; // skip descriptor terminator
        StringBuilder sb = new StringBuilder();
        StringBuilder line = new StringBuilder();
        while (p + wide + 4 <= b.length) {
            int start = p;
            while (p + wide <= b.length && !isZero(b, p, wide)) p += wide;
            if (p + wide + 4 > b.length) break;
            int tokLen = p - start;
            int tokStart = start;
            if (enc == 1 && tokLen >= 2) {
                int b0 = b[start] & 0xFF, b1 = b[start + 1] & 0xFF;
                if (b0 == 0xFE && b1 == 0xFF) { utf16Endian = 2; tokStart += 2; tokLen -= 2; }
                else if (b0 == 0xFF && b1 == 0xFE) { utf16Endian = 1; tokStart += 2; tokLen -= 2; }
            }
            Charset tokCs = enc == 1
                    ? (utf16Endian == 2 ? StandardCharsets.UTF_16BE : StandardCharsets.UTF_16LE)
                    : cs;
            String tok = enc == 0 ? legacy(Arrays.copyOfRange(b, tokStart, tokStart + tokLen)) : new String(b, tokStart, tokLen, tokCs);
            p += wide;
            long ms = be32(b, p) & 0xFFFFFFFFL;
            p += 4;
            if (tok.startsWith("\n") || tok.startsWith("\r")) {
                if (line.length() > 0) { sb.append(line).append('\n'); line.setLength(0); }
                tok = tok.replace("\r", "").replace("\n", "");
            }
            if (line.length() == 0) {
                long m = ms / 60000L, s = (ms / 1000L) % 60L, hs = (ms % 1000L) / 10L;
                line.append(String.format(Locale.US, "[%02d:%02d.%02d]", m, s, hs));
            }
            line.append(tok);
            if (tok.endsWith("\n") || tok.endsWith("\r")) {
                sb.append(line.toString().replace("\r", "").replace("\n", "")).append('\n');
                line.setLength(0);
            }
        }
        if (line.length() > 0) sb.append(line);
        String out = sb.toString().trim();
        return out.isEmpty() ? null : out;
    }

    /** B1E1: text that calls itself Latin-1; the same rules as decode_legacy in the PC scanner. */
    static String legacy(byte[] b) {
        int end = b.length, pairs = 0, hangul = 0, i = 0;
        while (end > 0 && b[end - 1] == 0) end--;
        boolean letters = false;
        while (i < end) {
            int c = b[i] & 255;
            if (c < 0x80) { letters |= Character.isLetter(c); i++; continue; }
            pairs++;
            if (c >= 0xB0 && c <= 0xC8 && i + 1 < end && (b[i + 1] & 255) >= 0xA1) hangul++;
            i += 2;
        }
        if (pairs > 0) {
            try { return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(b, 0, end)).toString(); } catch (java.nio.charset.CharacterCodingException ignored) {}
            if (hangul * 2 >= pairs && (hangul >= 2 || hangul == 1 && !letters)) {
                try { return Charset.forName("MS949").newDecoder().decode(ByteBuffer.wrap(b, 0, i > end ? end - 1 : end)).toString(); }
                catch (java.nio.charset.CharacterCodingException | IllegalArgumentException ignored) {}
            }
        }
        return new String(b, 0, end, StandardCharsets.ISO_8859_1);
    }

    private static Charset charsetOf(int enc) {
        if (enc == 1) return StandardCharsets.UTF_16;
        if (enc == 2) return StandardCharsets.UTF_16BE;
        if (enc == 3) return StandardCharsets.UTF_8;
        return StandardCharsets.ISO_8859_1;
    }

    private static boolean isZero(byte[] b, int p, int wide) {
        return wide == 2 ? (b[p] == 0 && b[p + 1] == 0) : (b[p] == 0);
    }

    private static String flac(FileChannel f, long p) throws IOException {
        for (int blocks = 0; blocks < 128; blocks++) {
            byte[] h = bytes(f, p, 4);
            if (h.length < 4) return null;
            int size = (h[1] & 255) << 16 | (h[2] & 255) << 8 | (h[3] & 255);
            if ((h[0] & 0x7F) == 4) return comments(bytes(f, p + 4, Math.min(size, MAX_TAG_BLOCK)), 0);
            if ((h[0] & 0x80) != 0) return null;
            p += 4L + size;
        }
        return null;
    }

    private static String comments(byte[] b, int p) {
        if (p + 4 > b.length) return null;
        long at = p + 4L + le32(b, p);
        if (at < p || at + 4 > b.length) return null;
        long n = le32(b, (int) at);
        at += 4;
        String fallback = null;
        for (long i = 0; i < n && at + 4 <= b.length; i++) {
            long len = le32(b, (int) at);
            at += 4;
            if (len < 0 || at + len > b.length) return fallback;
            if (len > 0 && len <= MAX_BYTES) {
                String s = new String(b, (int) at, (int) len, StandardCharsets.UTF_8);
                int eq = s.indexOf('=');
                if (eq > 0) {
                    String k = s.substring(0, eq).trim().toLowerCase(Locale.ROOT);
                    String v = s.substring(eq + 1).trim();
                    if (k.equals("syncedlyrics")) return v;
                    if (k.equals("lyrics") || k.equals("unsyncedlyrics")) {
                        if (LRC_TIME.matcher(v).find()) return v;
                        if (fallback == null && !v.isEmpty()) fallback = v;
                    }
                }
            }
            at += len;
        }
        return fallback;
    }

    private static String ogg(FileChannel f, long p) throws IOException {
        ByteArrayOutputStream packet = new ByteArrayOutputStream();
        int number = 0;
        for (int pages = 0; pages < 2000 && packet.size() < MAX_TAG_BLOCK; pages++) {
            byte[] h = bytes(f, p, 27);
            if (h.length < 27 || !starts(h, 0, "OggS")) return null;
            byte[] lace = bytes(f, p + 27, h[26] & 255);
            int total = 0;
            for (byte s : lace) total += s & 255;
            byte[] body = bytes(f, p + 27 + lace.length, total);
            int at = 0;
            for (byte s : lace) {
                int len = s & 255;
                if (at + len > body.length) return null;
                if (number == 1) packet.write(body, at, len);
                at += len;
                if (len == 255) continue;
                if (number++ == 1) {
                    byte[] c = packet.toByteArray();
                    if (starts(c, 0, "OpusTags")) return comments(c, 8);
                    if (starts(c, 1, "vorbis")) return comments(c, 7);
                    return null;
                }
            }
            p += 27L + lace.length + total;
        }
        return null;
    }

    private static String mp4(FileChannel f, long p, long end, int depth) throws IOException {
        for (int n = 0; p + 8 <= end && n < 4000; n++) {
            byte[] h = bytes(f, p, 16);
            if (h.length < 8) return null;
            long size = be32(h, 0) & 0xFFFFFFFFL;
            int head = 8;
            if (size == 1 && h.length == 16) { size = ByteBuffer.wrap(h, 8, 8).getLong(); head = 16; }
            else if (size == 0) size = end - p;
            if (size < head || size > end - p) return null;
            String type = new String(h, 4, 4, StandardCharsets.ISO_8859_1);
            boolean inside = depth == 0 && type.equals("moov") || depth == 1 && type.equals("udta")
                    || depth == 2 && type.equals("meta") || depth == 3 && type.equals("ilst");
            if (inside) {
                String res = mp4(f, p + head + (type.equals("meta") ? 4 : 0), p + size, depth + 1);
                if (res != null) return res;
                if (depth == 0) return null;
            } else if (depth == 4 && h[4] == (byte) 0xA9 && h[5] == 'l' && h[6] == 'y' && h[7] == 'r' && size < MAX_BYTES) {
                byte[] b = bytes(f, p + head, (int) size - head);
                for (int q = 0; q + 8 <= b.length; ) {
                    int ds = be32(b, q);
                    if (ds < 16 || ds > b.length - q) break;
                    if (starts(b, q + 4, "data")) {
                        String text = new String(b, q + 16, ds - 16, StandardCharsets.UTF_8).trim();
                        if (!text.isEmpty()) return text;
                    }
                    q += ds;
                }
            }
            p += size;
        }
        return null;
    }

    private static byte[] unsyncRange(byte[] b, int at, int end) {
        ByteArrayOutputStream o = new ByteArrayOutputStream(Math.max(0, end - at));
        for (int i = at; i < end; i++) {
            o.write(b[i]);
            if ((b[i] & 255) == 0xFF && i + 1 < end && b[i + 1] == 0) i++;
        }
        return o.toByteArray();
    }

    private static byte[] unsync(byte[] b) {
        ByteArrayOutputStream o = new ByteArrayOutputStream(b.length);
        o.write(b, 0, 10);
        for (int i = 10; i < b.length; i++) {
            o.write(b[i]);
            if ((b[i] & 255) == 0xFF && i + 1 < b.length && b[i + 1] == 0) i++;
        }
        return o.toByteArray();
    }

    private static byte[] bytes(FileChannel f, long at, int n) throws IOException {
        if (at < 0 || n <= 0 || at >= f.size()) return new byte[0];
        ByteBuffer b = ByteBuffer.allocate((int) Math.min(n, f.size() - at));
        while (b.hasRemaining()) { int r = f.read(b, at + b.position()); if (r <= 0) break; }
        return b.position() == b.capacity() ? b.array() : Arrays.copyOf(b.array(), b.position());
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
