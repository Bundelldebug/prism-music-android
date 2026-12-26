package com.oneuibook.prism;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * B1D8: what was typed into a search, compared with titles and names. Every word has to be there, in any order and in
 * any of the fields; first consonants ("ㅇㅇㅇ", also "좋ㅇ") stand for Korean syllables, and spaces do not matter in
 * Korean and Japanese. The PC has the same rules in search.js.
 */
final class SearchText {
    private static final String FIRST = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ";
    private final List<String> words = new ArrayList<>();

    SearchText(String query) {
        for (String w : clean(query).split(" ")) if (!w.isEmpty()) words.add(w);
    }

    /** True for an empty search too. */
    boolean matches(String... fields) {
        if (words.isEmpty()) return true;
        String text = clean(String.join("\n", nonNull(fields))), packed = null;
        for (String w : words) {
            if (text.contains(w)) continue;
            if (!eastAsian(w)) return false;
            if (packed == null) packed = text.replace(" ", "");
            if (!packed.contains(w) && !byConsonants(packed, w)) return false;
        }
        return true;
    }

    /** Smaller is better: the title starts with all that was typed, has the words, or only the other fields do. */
    int rank(String title) {
        if (!matches(title)) return 2;
        String t = clean(title);
        return t.startsWith(String.join(" ", words)) || byConsonantsAt(t.replace(" ", ""), 0, String.join("", words)) ? 0 : 1;
    }

    private static String[] nonNull(String[] fields) {
        String[] out = fields.clone();
        for (int i = 0; i < out.length; i++) if (out[i] == null) out[i] = "";
        return out;
    }

    /** Lower case, composed letters, one space between words, no quotes: "Don't" is found by "dont". */
    private static String clean(String s) {
        if (s == null) return "";
        String text = Normalizer.normalize(s, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if ("'’‘`\"“”".indexOf(c) >= 0) continue;
            if (c == '\n') { out.append(c); continue; }
            if (Character.isWhitespace(c) || c == '\u00a0') { if (out.length() > 0 && out.charAt(out.length() - 1) != ' ') out.append(' '); }
            else out.append(c);
        }
        return out.toString();
    }

    private static boolean eastAsian(String w) {
        for (int i = 0; i < w.length(); i++) if (w.charAt(i) >= '\u3040' && w.charAt(i) <= '\ud7a3') return true;
        return false;
    }

    private static boolean byConsonants(String text, String w) {
        boolean any = false;
        for (int i = 0; i < w.length(); i++) any |= FIRST.indexOf(w.charAt(i)) >= 0;
        for (int at = 0; any && at + w.length() <= text.length(); at++) if (byConsonantsAt(text, at, w)) return true;
        return false;
    }

    private static boolean byConsonantsAt(String text, int at, String w) {
        if (at + w.length() > text.length()) return false;
        for (int i = 0; i < w.length(); i++) {
            char c = text.charAt(at + i), want = w.charAt(i);
            if (c != want && !(c >= '가' && c <= '힣' && FIRST.charAt((c - '가') / 588) == want)) return false;
        }
        return true;
    }
}
