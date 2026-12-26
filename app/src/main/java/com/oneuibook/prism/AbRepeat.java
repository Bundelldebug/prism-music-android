package com.oneuibook.prism;

/**
 * B1C5: repeats a part of the song that plays now, from A to B. Music on this device only: jumping back through a
 * streaming service would send it a request for every round. Another song ends it.
 */
final class AbRepeat {
    private AbRepeat() {}

    static final long MIN_MS = 1000L;
    /** Stop short of the very end, where the player would report the song as finished. */
    private static final long END_GAP_MS = 300L;

    static long a = -1, b = -1;
    private static String trackId;
    private static boolean jumping;

    private static final Runnable CHECK = AbRepeat::check;

    /** A point is set in the song that plays now. */
    static boolean started() {
        return a >= 0 && LocalMusic.isLocal(Player.track) && Player.overrideRemote == null && Player.track.id != null && Player.track.id.equals(trackId);
    }

    static boolean active() { return b > a && started(); }

    /** The one button: A here, then B here, then off. Returns false when B would be too close to A. */
    static boolean press() {
        long pos = Player.position();
        if (active()) { clear(); return true; }
        if (!started()) {
            clear();
            if (!LocalMusic.isLocal(Player.track)) return false;
            trackId = Player.track.id;
            a = Math.max(0, pos);
            return true;
        }
        long end = Player.track.duration > 0 ? Math.min(pos, Player.track.duration - END_GAP_MS) : pos;
        if (end - a < MIN_MS) return false;
        b = end;
        LocalMusic.loopChanged();
        check();
        return true;
    }

    static void clear() {
        boolean was = b > a && a >= 0;
        a = b = -1;
        trackId = null;
        Spotify.MAIN.removeCallbacks(CHECK);
        if (was) LocalMusic.loopChanged();
    }

    /** Called whenever the player's state was read again: waits for B, or jumps back to A. */
    static void check() {
        if (jumping) return;
        Spotify.MAIN.removeCallbacks(CHECK);
        if (!active() || !Player.playing) return;
        long left = b - Player.position();
        if (left <= 0) {
            jumping = true;   // jump() reports the new state, which would come straight back here
            try { LocalMusic.jump(a); } finally { jumping = false; }
            left = b - a;
        }
        Spotify.MAIN.postDelayed(CHECK, Math.max(10L, (long) (left / Player.speed())));
    }

    /** The listener moved on past B: they want to hear the rest. */
    static void sought(long ms) {
        if (active() && ms > b) { clear(); Player.toast(R.string.ab_off); }
    }
}
