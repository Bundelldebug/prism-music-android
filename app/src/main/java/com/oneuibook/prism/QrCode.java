package com.oneuibook.prism;

import java.nio.charset.StandardCharsets;

/** A small QR code writer (ISO 18004): bytes, error correction level M, versions 1 to 10. */
final class QrCode {
    private QrCode() {}

    /** Per version: error correction words per block, blocks of the first size, its data words, blocks one word longer. */
    private static final int[][] LAYOUT = {{10, 1, 16, 0}, {16, 1, 28, 0}, {26, 1, 44, 0}, {18, 2, 32, 0}, {24, 2, 43, 0},
            {16, 4, 27, 0}, {18, 4, 31, 0}, {22, 2, 38, 2}, {22, 3, 36, 2}, {26, 4, 43, 1}};
    private static final int[][] ALIGN = {{}, {6, 18}, {6, 22}, {6, 26}, {6, 30}, {6, 34}, {6, 22, 38}, {6, 24, 42}, {6, 26, 46}, {6, 28, 50}};

    /** The code's dark squares, without the quiet zone around it. */
    static boolean[][] encode(String text) {
        byte[] data = text.getBytes(StandardCharsets.UTF_8);
        int v = 1;
        while (v <= 10 && capacity(v) * 8 < 4 + (v < 10 ? 8 : 16) + data.length * 8) v++;
        if (v > 10) throw new IllegalArgumentException("too long for a QR code");
        byte[] words = interleave(v, dataWords(v, data));
        boolean[][] best = null;
        int bestScore = Integer.MAX_VALUE;
        for (int mask = 0; mask < 8; mask++) {
            boolean[][] m = draw(v, words, mask);
            int s = penalty(m);
            if (s < bestScore) { bestScore = s; best = m; }
        }
        return best;
    }

    private static int capacity(int v) {
        int[] l = LAYOUT[v - 1];
        return l[1] * l[2] + l[3] * (l[2] + 1);
    }

    private static byte[] dataWords(int v, byte[] data) {
        byte[] out = new byte[capacity(v)];
        int at = put(out, 0, 4, 4);
        at = put(out, at, data.length, v < 10 ? 8 : 16);
        for (byte b : data) at = put(out, at, b & 255, 8);
        at = Math.min(out.length * 8, at + 4);
        for (int i = (at + 7) / 8, pad = 0; i < out.length; i++, pad++) out[i] = (byte) (pad % 2 == 0 ? 0xEC : 0x11);
        return out;
    }

    private static int put(byte[] out, int at, int value, int bits) {
        for (int i = bits - 1; i >= 0; i--, at++) if ((value >> i & 1) != 0) out[at / 8] |= (byte) (128 >> at % 8);
        return at;
    }

    private static byte[] interleave(int v, byte[] data) {
        int[] l = LAYOUT[v - 1];
        int blocks = l[1] + l[3], ec = l[0];
        byte[][] d = new byte[blocks][], e = new byte[blocks][];
        for (int b = 0, at = 0; b < blocks; b++) {
            d[b] = java.util.Arrays.copyOfRange(data, at, at + l[2] + (b < l[1] ? 0 : 1));
            at += d[b].length;
            e[b] = correction(d[b], ec);
        }
        byte[] out = new byte[data.length + blocks * ec];
        int n = 0;
        for (int i = 0; i <= l[2]; i++) for (byte[] b : d) if (i < b.length) out[n++] = b[i];
        for (int i = 0; i < ec; i++) for (byte[] b : e) out[n++] = b[i];
        return out;
    }

    private static int mul(int a, int b) {
        int r = 0;
        for (int i = 7; i >= 0; i--) {
            r = r << 1 ^ (r >> 7) * 0x11D;
            r ^= (b >> i & 1) * a;
        }
        return r;
    }

    /** Reed-Solomon remainder of a block. */
    private static byte[] correction(byte[] data, int ec) {
        int[] gen = new int[ec];
        gen[ec - 1] = 1;
        int root = 1;
        for (int i = 0; i < ec; i++) {
            for (int j = 0; j < ec; j++) gen[j] = mul(gen[j], root) ^ (j + 1 < ec ? gen[j + 1] : 0);
            root = mul(root, 2);
        }
        int[] rem = new int[ec];
        for (byte b : data) {
            int f = (b & 255) ^ rem[0];
            System.arraycopy(rem, 1, rem, 0, ec - 1);
            rem[ec - 1] = 0;
            for (int j = 0; j < ec; j++) rem[j] ^= mul(gen[j], f);
        }
        byte[] out = new byte[ec];
        for (int i = 0; i < ec; i++) out[i] = (byte) rem[i];
        return out;
    }

    private static boolean[][] draw(int v, byte[] words, int mask) {
        int n = 17 + 4 * v;
        boolean[][] m = new boolean[n][n], fixed = new boolean[n][n];
        for (int i = 0; i < n; i++) { set(m, fixed, 6, i, i % 2 == 0); set(m, fixed, i, 6, i % 2 == 0); }
        finder(m, fixed, 3, 3);
        finder(m, fixed, n - 4, 3);
        finder(m, fixed, 3, n - 4);
        int[] al = ALIGN[v - 1];
        for (int i = 0; i < al.length; i++) for (int j = 0; j < al.length; j++) {
            if (i == 0 && j == 0 || i == 0 && j == al.length - 1 || i == al.length - 1 && j == 0) continue;
            for (int y = -2; y <= 2; y++) for (int x = -2; x <= 2; x++)
                set(m, fixed, al[i] + y, al[j] + x, Math.max(Math.abs(x), Math.abs(y)) != 1);
        }
        format(m, fixed, mask);
        if (v >= 7) version(m, fixed, v);
        fill(m, fixed, words, mask);
        return m;
    }

    private static void set(boolean[][] m, boolean[][] fixed, int y, int x, boolean dark) { m[y][x] = dark; fixed[y][x] = true; }

    private static void finder(boolean[][] m, boolean[][] fixed, int cy, int cx) {
        for (int y = -4; y <= 4; y++) for (int x = -4; x <= 4; x++) {
            int r = Math.max(Math.abs(x), Math.abs(y)), yy = cy + y, xx = cx + x;
            if (yy >= 0 && yy < m.length && xx >= 0 && xx < m.length) set(m, fixed, yy, xx, r != 2 && r != 4);
        }
    }

    private static void format(boolean[][] m, boolean[][] fixed, int mask) {
        int rem = mask; // level M is 00
        for (int i = 0; i < 10; i++) rem = rem << 1 ^ (rem >> 9) * 0x537;
        int bits = (mask << 10 | rem) ^ 0x5412, n = m.length;
        for (int i = 0; i < 15; i++) {
            boolean b = (bits >> i & 1) != 0;
            if (i < 6) set(m, fixed, i, 8, b);
            else if (i < 8) set(m, fixed, i + 1, 8, b);
            else if (i == 8) set(m, fixed, 8, 7, b);
            else set(m, fixed, 8, 14 - i, b);
            if (i < 8) set(m, fixed, 8, n - 1 - i, b);
            else set(m, fixed, n - 15 + i, 8, b);
        }
        set(m, fixed, n - 8, 8, true);
    }

    private static void version(boolean[][] m, boolean[][] fixed, int v) {
        int rem = v;
        for (int i = 0; i < 12; i++) rem = rem << 1 ^ (rem >> 11) * 0x1F25;
        int bits = v << 12 | rem;
        for (int i = 0; i < 18; i++) {
            boolean b = (bits >> i & 1) != 0;
            int a = m.length - 11 + i % 3, c = i / 3;
            set(m, fixed, c, a, b);
            set(m, fixed, a, c, b);
        }
    }

    private static void fill(boolean[][] m, boolean[][] fixed, byte[] words, int mask) {
        int n = m.length, at = 0;
        for (int right = n - 1; right >= 1; right -= 2) {
            if (right == 6) right = 5;
            for (int k = 0; k < n; k++) for (int j = 0; j < 2; j++) {
                int x = right - j, y = (right + 1 & 2) == 0 ? n - 1 - k : k;
                if (fixed[y][x]) continue;
                boolean dark = at < words.length * 8 && (words[at / 8] >> 7 - at % 8 & 1) != 0;
                at++;
                m[y][x] = dark ^ masked(mask, y, x);
            }
        }
    }

    private static boolean masked(int mask, int y, int x) {
        switch (mask) {
            case 0: return (x + y) % 2 == 0;
            case 1: return y % 2 == 0;
            case 2: return x % 3 == 0;
            case 3: return (x + y) % 3 == 0;
            case 4: return (x / 3 + y / 2) % 2 == 0;
            case 5: return x * y % 2 + x * y % 3 == 0;
            case 6: return (x * y % 2 + x * y % 3) % 2 == 0;
            default: return ((x + y) % 2 + x * y % 3) % 2 == 0;
        }
    }

    private static int penalty(boolean[][] m) {
        int n = m.length, score = 0, dark = 0;
        for (int pass = 0; pass < 2; pass++) for (int i = 0; i < n; i++) {
            int run = 0, history = 0;
            boolean last = false;
            for (int j = 0; j < n; j++) {
                boolean d = pass == 0 ? m[i][j] : m[j][i];
                run = j > 0 && d == last ? run + 1 : 1;
                last = d;
                if (run == 5) score += 3; else if (run > 5) score++;
                history = (history << 1 | (d ? 1 : 0)) & 0x7FF;
                if (j >= 10 && (history == 0x05D || history == 0x5D0)) score += 40;
            }
        }
        for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) {
            if (m[y][x]) dark++;
            if (y > 0 && x > 0 && m[y][x] == m[y - 1][x] && m[y][x] == m[y][x - 1] && m[y][x] == m[y - 1][x - 1]) score += 3;
        }
        return score + Math.abs(dark * 20 - n * n * 10) / (n * n) * 10;
    }
}
