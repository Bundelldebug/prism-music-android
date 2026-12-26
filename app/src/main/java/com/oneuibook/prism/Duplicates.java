package com.oneuibook.prism;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * B1D8: the same song stored in several files (an MP3 next to a FLAC, a copy in another folder). Only files of the
 * same album count: a song that is also on a compilation belongs there. The PC has the same rules in local.js.
 */
final class Duplicates {
    static final String PREF_HIDE = "hide_duplicates";
    private static final long LENGTH_MS = 2000L;

    private Duplicates() {}

    /** Each song that has more than one file, best file first. */
    static List<List<Player.Track>> groups(List<Player.Track> songs) {
        Map<String, List<Player.Track>> byName = new LinkedHashMap<>();
        for (Player.Track t : songs) {
            String artist = LocalMusic.knownArtist(t.artist);
            if (artist.isEmpty() || t.duration <= 0) continue;   // "Track 1" without an artist says nothing
            String album = t.albumGroup != null ? t.albumGroup : t.album;
            byName.computeIfAbsent(same(t.name) + "\n" + same(artist) + "\n" + same(album), k -> new ArrayList<>()).add(t);
        }
        List<List<Player.Track>> out = new ArrayList<>();
        for (List<Player.Track> l : byName.values()) {
            if (l.size() < 2) continue;
            l.sort(Comparator.comparingLong(t -> t.duration));
            List<List<Player.Track>> songsOfName = new ArrayList<>();
            for (Player.Track t : l) {
                List<Player.Track> home = null;
                for (List<Player.Track> g : songsOfName) if (home == null && fits(g, t)) home = g;
                if (home == null) songsOfName.add(home = new ArrayList<>());
                home.add(t);
            }
            for (List<Player.Track> g : songsOfName) keep(out, g);
        }
        return out;
    }

    /** Same length, and not two different tracks of the album (a live album can have two songs called "Intro"). */
    private static boolean fits(List<Player.Track> group, Player.Track t) {
        for (Player.Track o : group) {
            if (Math.abs(t.duration - o.duration) > LENGTH_MS) return false;
            if (t.trackNo > 0 && o.trackNo > 0 && t.trackNo != o.trackNo) return false;
            if (t.disc > 0 && o.disc > 0 && t.disc != o.disc) return false;
        }
        return true;
    }

    private static void keep(List<List<Player.Track>> out, List<Player.Track> group) {
        if (group.size() < 2) return;
        group.sort(Comparator.<Player.Track>comparingInt(t -> t.lossless ? 0 : 1).thenComparingLong(t -> -t.size).thenComparingLong(t -> t.added));
        out.add(group);
    }

    /** The library with only the best file of every song. */
    static List<Player.Track> bestOnly(List<Player.Track> songs) {
        Set<Player.Track> extra = new HashSet<>();
        for (List<Player.Track> g : groups(songs)) extra.addAll(g.subList(1, g.size()));
        List<Player.Track> out = new ArrayList<>(songs);
        out.removeIf(extra::contains);
        return out;
    }

    private static String same(String s) { return s == null ? "" : s.trim().toLowerCase(Locale.ROOT); }
}
