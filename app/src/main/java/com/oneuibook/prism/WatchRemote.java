package com.oneuibook.prism;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.SystemClock;
import android.util.Base64;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Watch: one now-playing state for the screens. While the watch plays by itself that is {@link Player}; otherwise it
 * is the phone's, and the buttons drive the phone. Main thread only.
 */
final class WatchRemote {
    private WatchRemote() {}

    static final List<Runnable> listeners = new ArrayList<>();
    static String node, phoneName = "";
    static boolean searched, phoneOverride;
    static Bitmap art;

    private static Context app;
    private static Player.Track track;
    private static boolean playing, loading, liked, shuffle;
    private static String repeat = "off", output = "";
    static String artOf = "";
    private static long position, at;
    private static float volume = -1;

    // ------------------------------------------------------------------ state
    /** The watch itself plays. */
    static boolean here() { return Player.track != null; }
    static boolean connected() { return node != null; }
    static Player.Track track() { return here() ? Player.track : track; }
    static boolean playing() { return here() ? Player.playing : track != null && playing; }
    static boolean loading() { return here() ? Player.loading() : loading; }
    static boolean liked() { return here() ? Player.liked : liked; }
    static boolean shuffle() { return here() ? Player.shuffle : shuffle; }
    static String repeat() { return here() ? Player.repeat : repeat; }
    static String output() { return here() ? app == null ? "" : app.getString(R.string.watch_this) : output; }
    static float volume() { return here() ? Player.volume01(app) : volume; }

    static long position() {
        if (here()) return Player.position();
        if (track == null) return 0;
        long p = playing ? position + SystemClock.elapsedRealtime() - at : position;
        return track.duration > 0 ? Math.min(p, track.duration) : p;
    }

    private static void setPosition(long ms) { position = ms; at = SystemClock.elapsedRealtime(); }

    static void changed() { for (Runnable r : new ArrayList<>(listeners)) r.run(); }

    /** Looks for the phone and asks it for its state; repeated while the screen shows Prism. */
    static void refresh(Context c) {
        app = c.getApplicationContext();
        WatchBridge.watches(app, l -> {
            WatchBridge.Watch phone = null;
            for (WatchBridge.Watch w : l) if (w.hasApp && phone == null) phone = w;
            searched = true;
            node = phone == null ? null : phone.id;
            if (phone == null) { track = null; changed(); return; }
            if (phoneName.isEmpty()) phoneName = phone.name;
            ask("state", null, r -> { if (r == null) changed(); });
        });
    }

    static void leave() { ask("leave", null, r -> {}); }

    /** A state from the phone, sent by itself or as an answer. */
    static void take(String from, JSONObject o) {
        if (!o.optBoolean("ok")) return;
        node = from;
        phoneName = o.optString("phone", phoneName);
        phoneOverride = o.optBoolean("override");
        if (!o.has("name")) { track = null; art = null; artOf = ""; changed(); return; }
        Player.Track t = new Player.Track();
        t.id = o.optString("id");
        t.uri = o.optString("uri");
        t.name = o.optString("name");
        t.artist = o.optString("artist");
        t.album = o.optString("album");
        t.duration = o.optLong("dur");
        track = t;
        playing = o.optBoolean("playing");
        loading = o.optBoolean("loading");
        liked = o.optBoolean("liked");
        shuffle = o.optBoolean("shuffle");
        repeat = o.optString("repeat", "off");
        output = o.optString("output");
        if (SystemClock.elapsedRealtime() > volumeHeld) volume = (float) o.optDouble("volume", -1);
        setPosition(o.optLong("pos"));
        changed();
        loadArt(t, o.optString("art"));
    }

    private static long artRetryAt;

    /** The phone says which cover it has ("art"); a new one, or no answer yet, asks again (at most every 4 s). */
    private static void loadArt(Player.Track t, String cover) {
        String key = t.id + t.uri + "|" + cover;
        long now = SystemClock.elapsedRealtime();
        if (key.equals(artOf) && (art != null || now < artRetryAt)) return;
        boolean sameSong = artOf.startsWith(t.id + t.uri + "|");
        artOf = key;
        artRetryAt = now + 4000;
        if (!sameSong) { art = null; changed(); }
        ask("art", null, r -> {
            if (!key.equals(artOf)) return;
            byte[] b = r == null || !r.optBoolean("ok") ? null : Base64.decode(r.optString("data"), Base64.DEFAULT);
            Bitmap got = b == null ? null : BitmapFactory.decodeByteArray(b, 0, b.length);
            if (got == null && sameSong) return;
            art = got;
            changed();
        });
    }

    // ------------------------------------------------------------------ asking the phone
    static JSONObject with(Object... pairs) {
        JSONObject o = new JSONObject();
        try { for (int i = 0; i + 1 < pairs.length; i += 2) o.put((String) pairs[i], pairs[i + 1]); } catch (JSONException e) { throw new IllegalStateException(e); }
        return o;
    }

    /** {@code cb} gets null when there is no phone; a state in the answer is taken over by itself. */
    static void ask(String cmd, JSONObject more, Consumer<JSONObject> cb) {
        if (node == null) { cb.accept(null); return; }
        JSONObject q = more == null ? new JSONObject() : more;
        try { q.put("cmd", cmd); } catch (JSONException ignored) {}
        final String to = node;
        WatchBridge.request(app, to, q, r -> {
            if (r != null && r.has("phone")) take(to, r);
            cb.accept(r);
        });
    }

    private static void act(String what) { ask("do", with("what", what), r -> {}); }

    // ------------------------------------------------------------------ buttons
    static void toggle() {
        if (here()) { Player.toggle(); return; }
        setPosition(position());
        playing = !playing;
        changed();
        act("toggle");
    }

    static void next() { if (here()) Player.next(); else act("next"); }
    static void prev() { if (here()) Player.prev(); else act("prev"); }

    static void seek(long ms) {
        if (here()) { Player.seek(ms); return; }
        setPosition(ms);
        changed();
        ask("do", with("what", "seek", "ms", ms), r -> {});
    }

    static void like() { if (here()) Player.toggleLike(); else { liked = !liked; changed(); act("like"); } }
    static void toggleShuffle() { if (here()) Player.toggleShuffle(); else { shuffle = !shuffle; changed(); act("shuffle"); } }
    static void cycleRepeat() { if (here()) Player.cycleRepeat(); else act("repeat"); }

    private static long volumeHeld, volumeSent;
    private static final Runnable SEND_VOLUME = () -> sendVolume(true);

    /** The crown turns faster than messages travel: at most eight a second go out, the last one always. */
    static void setVolume(float v) {
        v = Ui.clamp(v, 0f, 1f);
        if (here()) { Player.setVolume01(app, v, true); return; }
        volume = v;
        long now = SystemClock.elapsedRealtime();
        volumeHeld = now + 1500;
        Spotify.MAIN.removeCallbacks(SEND_VOLUME);
        if (now - volumeSent >= 125) sendVolume(false);
        Spotify.MAIN.postDelayed(SEND_VOLUME, 200);
    }

    private static void sendVolume(boolean last) {
        volumeSent = SystemClock.elapsedRealtime();
        ask("do", with("what", "volume", "v", (double) volume, "last", last), r -> {});
    }

    // ------------------------------------------------------------------ Override with the phone
    /** "Play on this watch". {@code done} gets null when it worked, otherwise why not. */
    static void bringHere(Context c, Consumer<String> done) {
        final String from = node;
        ask("take", with("name", DeviceNames.localDeviceName(c)), r -> {
            if (r != null && r.optBoolean("ok")) {
                playHere(c, r.optJSONObject("song"), WatchBridge.hostOf(from));
                done.accept(null);
                return;
            }
            String why = r == null ? "" : r.optString("why");
            done.accept(c.getString("service".equals(why) ? R.string.watch_service_phone_only
                    : "nothing".equals(why) ? R.string.watch_nothing : R.string.override_failed));
        });
    }

    static void playHere(Context c, JSONObject song, String host) {
        if (song == null) return;
        try {
            if (host != null) song.put("senderHost", host);
            song.put("playing", true).put("rxMs", System.currentTimeMillis());
        } catch (JSONException ignored) {}
        Player.handleIncomingOverrideBackground(c, song);
        changed();
    }

    /** Sends what the watch plays to the phone. */
    static void sendToPhone(Context c, Consumer<Boolean> done) {
        JSONObject song = Player.currentOverrideSnapshot();
        if (song == null) { done.accept(false); return; }
        try {
            song.put("playing", true).put("senderName", DeviceNames.localDeviceName(c)).put("senderId", OverrideService.myDeviceId());
        } catch (JSONException ignored) {}
        ask("give", with("song", song), r -> {
            boolean ok = r != null && r.optBoolean("ok");
            if (ok) { Player.finishOverrideSenderIdle(null); ask("state", null, x -> {}); }
            done.accept(ok);
        });
    }

    /** Passkey and sign-ins from the phone; {@code done} gets what arrived, or null. */
    static void pullBundle(Context c, Consumer<List<String>> done) {
        ask("bundle", null, r -> done.accept(r == null ? null : apply(c, r.optJSONObject("bundle"))));
    }

    private static List<String> apply(Context c, JSONObject bundle) {
        if (bundle == null) return null;
        DeviceLink.apply(c, bundle);
        List<String> got = new ArrayList<>();
        if (bundle.has("override")) got.add(c.getString(R.string.override_passkey_title));
        if (bundle.has("ytm")) got.add(c.getString(R.string.source_ytm));
        return got;
    }

    /** What the phone may ask of the watch. */
    static void answer(Context c, JSONObject q, Consumer<JSONObject> reply) {
        app = c.getApplicationContext();
        if (!"bundle_for_you".equals(q.optString("cmd"))) { reply.accept(WatchCatalog.ok(false)); return; }
        boolean ok = apply(app, q.optJSONObject("bundle")) != null;
        if (WatchActivity.visible) OverrideService.syncConfig(app);
        reply.accept(WatchCatalog.ok(ok));
    }
}
