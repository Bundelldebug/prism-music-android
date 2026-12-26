package com.oneuibook.prism;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * B1D9: mixes, radio shows and audio books of this device go on where they were left. Only for files of 15 minutes
 * and more; the place is forgotten once the end is reached or the listener goes back to the beginning. The PC keeps
 * the same rules in local.js.
 */
final class LongSongs {
    static final String PREF = "resume_long";
    static final long MIN_LENGTH_MS = 15 * 60_000L, EDGE_MS = 30_000L;
    private static final long NOTE_EVERY_MS = 30_000L;
    private static final int MAX_KEPT = 200;
    /** The long song the player has open, or null. */
    private static Player.Track open;

    private LongSongs() {}

    private static final Runnable TICK = LocalMusic::sync;

    private static SharedPreferences store() {
        return LocalMusic.app == null ? null : LocalMusic.app.getSharedPreferences("prism_long_songs", Context.MODE_PRIVATE);
    }

    static boolean on() { return Spotify.prefs == null || Spotify.prefs.getBoolean(PREF, true); }

    private static boolean isLong(Player.Track t) {
        return t != null && t.duration >= MIN_LENGTH_MS && LocalMusic.isLocal(t) && !LocalShare.isSharedTrack(t);
    }

    /** Where this song was left, or 0. */
    static long placeOf(Player.Track t) {
        if (!isLong(t) || !on() || store() == null) return 0;
        String[] kept = store().getString(t.id, "").split("\\|");
        try {
            long at = Long.parseLong(kept[0]), length = Long.parseLong(kept[1]);
            return Math.abs(length - t.duration) <= 2000L && at < t.duration - EDGE_MS ? at : 0;   // another file with that id: 0
        } catch (RuntimeException none) { return 0; }
    }

    /** B1E1: songs left in the middle, last heard first. */
    static List<Player.Track> unfinished() {
        List<Player.Track> out = new ArrayList<>();
        if (!on() || store() == null) return out;
        Map<String, ?> all = store().getAll();
        if (all.isEmpty()) return out;
        for (Player.Track t : LocalMusic.songs) if (all.containsKey(t.id) && placeOf(t) > 0) out.add(t);
        out.sort((a, b) -> Long.compare(heardAt(all.get(b.id)), heardAt(all.get(a.id))));
        return out.size() > 12 ? new ArrayList<>(out.subList(0, 12)) : out;
    }

    private static long heardAt(Object kept) {
        try { return Long.parseLong(String.valueOf(kept).split("\\|")[2]); } catch (RuntimeException e) { return 0; }
    }

    /** As cards: the time left stands where the artist would. */
    static List<Widgets.Item> cards(Context c) {
        List<Widgets.Item> out = new ArrayList<>();
        for (Player.Track t : unfinished()) {
            Widgets.Item i = LocalMusic.item(t);
            i.subtitle = c.getString(R.string.time_left, Ui.time(t.duration - placeOf(t)));
            out.add(i);
        }
        return out;
    }

    /** The player opened this song. */
    static void opened(Player.Track t) {
        open = isLong(t) ? t : null;
        Spotify.MAIN.removeCallbacks(TICK);
    }

    /** The open song is at {@code ms}. The first seconds say nothing: a file that is still opening reports 0. */
    static void at(long ms) {
        if (open == null || store() == null || ms < EDGE_MS) return;
        if (ms >= open.duration - EDGE_MS) { forget(open); return; }
        SharedPreferences.Editor e = store().edit().putString(open.id, ms + "|" + open.duration + "|" + System.currentTimeMillis());
        Map<String, ?> all = store().getAll();
        if (all.size() >= MAX_KEPT && !all.containsKey(open.id)) dropOldest(all, e);
        e.apply();
    }

    /** Notes the place now and, while the song plays, again and again: the app can be closed at any time. */
    static void follow(boolean playing, long ms) {
        Spotify.MAIN.removeCallbacks(TICK);
        if (open == null) return;
        at(ms);
        if (playing) Spotify.MAIN.postDelayed(TICK, NOTE_EVERY_MS);
    }

    /** The listener moved to {@code ms}: going back to the beginning forgets the place. */
    static void jumped(long ms) { if (ms < EDGE_MS) forget(open); }

    static void forget(Player.Track t) {
        if (isLong(t) && store() != null) store().edit().remove(t.id).apply();
    }

    private static void dropOldest(Map<String, ?> all, SharedPreferences.Editor e) {
        String oldest = null;
        long when = Long.MAX_VALUE;
        for (Map.Entry<String, ?> x : all.entrySet()) {
            long at = heardAt(x.getValue());
            if (at < when) { when = at; oldest = x.getKey(); }
        }
        if (oldest != null) e.remove(oldest);
    }
}
