package com.oneuibook.prism;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * B1D7: songs of this device that go with a song: the same artist or genre, better still from the same years.
 * The PC has the same rules in local.js (similar).
 */
final class SimilarSongs {
    static final int COUNT = 25;
    /** One artist does not fill the list while there are others. */
    private static final int PER_ARTIST = 6;

    private SimilarSongs() {}

    /** Up to {@code n} songs, best first; none of {@code skip}. Empty when nothing here is like the song. */
    static List<Player.Track> of(Player.Track seed, List<Player.Track> library, Collection<Player.Track> skip, int n, Random luck) {
        Set<String> used = new HashSet<>();
        used.add(seed.id);
        for (Player.Track t : skip) used.add(t.id);
        Map<Player.Track, Double> scores = new IdentityHashMap<>();
        List<Player.Track> found = new ArrayList<>();
        for (Player.Track t : library) {
            double s = used.contains(t.id) ? 0 : score(seed, t);
            if (s <= 0) continue;
            scores.put(t, s + luck.nextDouble() * 2);
            found.add(t);
        }
        found.sort((a, b) -> Double.compare(scores.get(b), scores.get(a)));
        List<Player.Track> out = new ArrayList<>(), rest = new ArrayList<>();
        Map<String, Integer> perArtist = new HashMap<>();
        for (Player.Track t : found) {
            int had = perArtist.merge(LocalMusic.knownArtist(t.artist).toLowerCase(Locale.ROOT), 1, Integer::sum);
            (had <= PER_ARTIST && out.size() < n ? out : rest).add(t);
        }
        for (Player.Track t : rest) if (out.size() < n) out.add(t);
        return out;
    }

    /** 0 when neither artist nor genre fits: the year alone says little. */
    static double score(Player.Track a, Player.Track b) {
        String who = Lyrics.primaryArtist(a.artist), other = Lyrics.primaryArtist(b.artist);
        double s = !who.isEmpty() && who.equalsIgnoreCase(other) ? 3 : 0;
        Set<String> genres = genres(a.genre);
        genres.retainAll(genres(b.genre));
        if (!genres.isEmpty()) s += 3;
        if (s > 0 && a.year > 0 && b.year > 0) s += Math.max(0, 1.5 - Math.abs(a.year - b.year) / 5.0);
        return s;
    }

    private static Set<String> genres(String all) {
        Set<String> out = new HashSet<>();
        for (String g : (all == null ? "" : all).toLowerCase(Locale.ROOT).split("[;,/|]")) {
            String one = g.trim();
            if (!one.isEmpty() && !one.matches("other|unknown|기타|その他")) out.add(one);
        }
        return out;
    }

    /**
     * B1E6: songs of this phone that would suit a list: by its artists, or of the genres most of it has. None that is in
     * it already (also not under another file or service), two of an artist at most. Same rules as local.js (fitting).
     */
    static List<Player.Track> fitting(List<Player.Track> list, List<Player.Track> library, int n, Random luck) {
        Map<String, Player.Track> byId = new HashMap<>();
        for (Player.Track t : library) byId.put(t.id, t);
        Set<String> have = new HashSet<>(), artists = new HashSet<>();
        Map<String, Integer> genres = new HashMap<>();
        int known = 0;
        for (Player.Track t : list) {
            have.add(t.id);
            have.add(nameOf(t));
            String who = artistKey(t);
            if (!who.isEmpty()) artists.add(who);
            Set<String> own = genres((byId.containsKey(t.id) ? byId.get(t.id) : t).genre);
            if (!own.isEmpty()) known++;
            for (String g : own) genres.merge(g, 1, Integer::sum);
        }
        Map<Player.Track, Double> scores = new IdentityHashMap<>();
        List<Player.Track> found = new ArrayList<>();
        for (Player.Track t : library) {
            if (have.contains(t.id) || have.contains(nameOf(t))) continue;
            double share = 0;
            for (String g : genres(t.genre)) share = Math.max(share, genres.getOrDefault(g, 0) / (double) Math.max(1, known));
            double s = (artists.contains(artistKey(t)) ? 3 : 0) + (share >= 0.2 ? 3 * share : 0);
            if (s <= 0) continue;
            scores.put(t, s + luck.nextDouble() * 2);
            found.add(t);
        }
        found.sort((a, b) -> Double.compare(scores.get(b), scores.get(a)));
        List<Player.Track> out = new ArrayList<>();
        Map<String, Integer> perArtist = new HashMap<>();
        for (Player.Track t : found) {
            if (out.size() >= n) break;
            if (have.contains(nameOf(t)) || perArtist.getOrDefault(artistKey(t), 0) >= 2) continue;
            perArtist.merge(artistKey(t), 1, Integer::sum);
            have.add(nameOf(t));
            out.add(t);
        }
        return out;
    }

    private static String artistKey(Player.Track t) { return Lyrics.primaryArtist(t.artist).toLowerCase(Locale.ROOT); }

    private static String nameOf(Player.Track t) { return (t.name == null ? "" : t.name.trim().toLowerCase(Locale.ROOT)) + "|" + artistKey(t); }

    /** What follows when the queue has run out: similar songs, or any others when there are none. */
    static List<Player.Track> after(Player.Track last, List<Player.Track> library, List<Player.Track> queue) {
        Random luck = new Random();
        List<Player.Track> next = of(last, library, queue, COUNT, luck);
        if (!next.isEmpty()) return next;
        Set<String> heard = new HashSet<>();
        heard.add(last.id);
        for (Player.Track t : queue) heard.add(t.id);
        for (Player.Track t : library) if (!heard.contains(t.id)) next.add(t);
        if (next.isEmpty()) for (Player.Track t : library) if (!t.id.equals(last.id)) next.add(t);
        java.util.Collections.shuffle(next, luck);
        return next.size() > COUNT ? new ArrayList<>(next.subList(0, COUNT)) : next;
    }

    /** "Play similar songs": the song and what goes with it; a song that plays already goes on without a break. */
    static void play(Player.Track seed) {
        List<Player.Track> next = of(seed, LocalMusic.songs, java.util.Collections.emptyList(), COUNT, new Random());
        if (next.isEmpty()) { Player.toast(R.string.similar_none); return; }
        LocalMusic.playWith(seed, next, Player.activity == null ? null : Player.activity.getString(R.string.similar_of, seed.name));
        if (Player.activity != null) Player.toast(Player.activity.getString(R.string.similar_ready, next.size()));
    }
}
