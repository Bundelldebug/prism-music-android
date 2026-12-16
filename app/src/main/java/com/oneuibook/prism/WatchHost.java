package com.oneuibook.prism;

import android.content.Context;
import android.graphics.Bitmap;
import android.media.AudioDeviceInfo;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Phone: what it tells its watch and does for it. Main thread only. */
final class WatchHost {
    private WatchHost() {}

    /** A watch keeps asking while its screen shows Prism; without that nothing is sent. */
    private static final long INTEREST_MS = 60_000;
    private static final Map<String, Long> WATCHING = new HashMap<>();
    private static final ExecutorService FILES = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "prism-watch-files");
        t.setDaemon(true);
        return t;
    });
    private static Context app;
    private static boolean pushing;
    private static SongList.Queue queue;

    static void answer(Context c, String node, JSONObject q, Consumer<JSONObject> reply) {
        app = c.getApplicationContext();
        if (Img.appContext == null) Img.init(app);
        hook();
        String cmd = q.optString("cmd");
        switch (cmd) {
            case "state": WATCHING.put(node, SystemClock.elapsedRealtime() + INTEREST_MS); reply.accept(state()); break;
            case "leave": WATCHING.remove(node); reply.accept(WatchCatalog.ok(true)); break;
            case "do": act(q); reply.accept(state()); break;
            case "queue": sendQueue(reply); break;
            case "jump": if (queue != null) SongList.jumpTo(queue, q.optInt("i")); reply.accept(state()); break;
            case "art": sendArt(reply); break;
            case "outputs": reply.accept(outputs()); break;
            case "output": reply.accept(WatchCatalog.ok(choose(q.optInt("id")))); break;
            case "devices": reply.accept(devices()); break;
            case "device": device(q, node, reply); break;
            case "take": handOver(q.optString("name"), reply); break;
            case "give": receive(node, q, reply); break;
            case "bundle": sendBundle(reply); break;
            case "local_open": case "local_chunk": case "local_art": FILES.execute(() -> reply.accept(file(cmd, q))); break;
            default: WatchCatalog.answer(app, q, reply);
        }
    }

    // ------------------------------------------------------------------ now playing
    private static void hook() {
        if (Player.listeners.contains(PUSH)) return;
        Player.listeners.add(PUSH);
    }

    private static final Runnable PUSH = () -> {
        if (pushing || WATCHING.isEmpty()) return;
        pushing = true;
        Spotify.MAIN.postDelayed(() -> {
            pushing = false;
            long now = SystemClock.elapsedRealtime();
            WATCHING.values().removeIf(until -> until < now);
            for (String node : WATCHING.keySet()) WatchBridge.push(app, node, state());
        }, 120);
    };

    static JSONObject state() {
        try {
            JSONObject o = new JSONObject().put("ok", true).put("source", MainActivity.source(app))
                    .put("override", OverrideKeepAliveService.wanted(app)).put("phone", DeviceNames.localDeviceName(app));
            Player.Track t = Player.track;
            if (t == null) return o;
            return o.put("id", t.id == null ? "" : t.id).put("uri", t.uri == null ? "" : t.uri).put("name", t.name).put("artist", t.artist)
                    .put("album", t.album == null ? "" : t.album).put("dur", t.duration).put("pos", Player.position())
                    .put("playing", Player.playing).put("loading", Player.loading()).put("liked", Player.liked)
                    .put("shuffle", Player.shuffle).put("repeat", Player.repeat).put("volume", Player.volume01(app))
                    .put("output", Player.outputName(app))
                    .put("art", t.art == null ? "" : Integer.toHexString(t.art.hashCode()));
        } catch (JSONException e) {
            return WatchCatalog.ok(false);
        }
    }

    private static void act(JSONObject q) {
        if (Player.track == null) return;
        switch (q.optString("what")) {
            case "toggle": Player.toggle(); break;
            case "next": Player.next(); break;
            case "prev": Player.prev(); break;
            case "seek": Player.seek(q.optLong("ms")); break;
            case "like": Player.toggleLike(); break;
            case "shuffle": Player.toggleShuffle(); break;
            case "repeat": Player.cycleRepeat(); break;
            case "volume": Player.setVolume01(app, (float) q.optDouble("v"), q.optBoolean("last")); break;
            default: break;
        }
    }

    private static void sendQueue(Consumer<JSONObject> reply) {
        SongList.queue(got -> {
            queue = got;
            try {
                JSONArray l = new JSONArray();
                int from = Math.max(0, got.index - 2), to = Math.min(got.tracks.size(), from + 60);
                for (int i = from; i < to; i++) {
                    Player.Track t = got.tracks.get(i);
                    l.put(new JSONObject().put("i", i).put("t", t.name).put("s", t.artist));
                }
                reply.accept(WatchCatalog.ok(true).put("now", got.index).put("songs", l));
            } catch (JSONException e) {
                reply.accept(WatchCatalog.ok(false));
            }
        });
    }

    /** The phone already has the cover, whichever service or file it comes from; the watch gets a small copy. */
    private static void sendArt(Consumer<JSONObject> reply) {
        Player.Track t = Player.track;
        if (t == null || t.art == null || t.art.isEmpty()) { reply.accept(WatchCatalog.ok(false)); return; }
        Img.load(t.art, b -> {
            if (b == null) { reply.accept(WatchCatalog.ok(false)); return; }
            FILES.execute(() -> reply.accept(small(b)));
        });
    }

    private static JSONObject small(Bitmap b) {
        try {
            if (b.getConfig() == Bitmap.Config.HARDWARE) b = b.copy(Bitmap.Config.ARGB_8888, false);
            int side = Math.min(b.getWidth(), b.getHeight()), to = Math.min(320, side);
            Bitmap square = Bitmap.createBitmap(b, (b.getWidth() - side) / 2, (b.getHeight() - side) / 2, side, side);
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            Bitmap.createScaledBitmap(square, to, to, true).compress(Bitmap.CompressFormat.JPEG, 80, out);
            return WatchCatalog.ok(true).put("data", android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP));
        } catch (Throwable e) {
            return WatchCatalog.ok(false);
        }
    }

    // ------------------------------------------------------------------ outputs and other devices
    private static JSONObject outputs() {
        try {
            JSONArray l = new JSONArray();
            boolean can = OutputSheet.routable();
            for (AudioDeviceInfo d : OutputSheet.outputsOf(app)) {
                boolean speaker = d.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER;
                String name = speaker ? DeviceNames.localDeviceName(app) : String.valueOf(d.getProductName());
                boolean on = can && OutputSheet.preferred != null ? OutputSheet.preferred.getId() == d.getId() : !speaker && Player.outputName(app).equals(name);
                l.put(new JSONObject().put("id", d.getId()).put("name", name).put("speaker", speaker).put("on", on));
            }
            return WatchCatalog.ok(true).put("can", can).put("now", Player.track == null ? "" : Player.outputName(app)).put("list", l);
        } catch (JSONException e) {
            return WatchCatalog.ok(false);
        }
    }

    private static boolean choose(int id) {
        for (AudioDeviceInfo d : OutputSheet.outputsOf(app)) if (d.getId() == id) return OutputSheet.route(d);
        return false;
    }

    private static JSONObject devices() {
        try {
            JSONArray l = new JSONArray();
            if (OverrideKeepAliveService.wanted(app)) {
                OverrideService.probe();
                for (OverrideService.Peer p : OverrideService.getPeers()) if (p.online) l.put(describe(app, p));
            }
            return WatchCatalog.ok(true).put("list", l);
        } catch (JSONException e) {
            return WatchCatalog.ok(false);
        }
    }

    static JSONObject describe(Context c, OverrideService.Peer p) throws JSONException {
        String name = OverridePull.nameOf(c, p);
        return new JSONObject().put("id", p.id).put("name", name).put("icon", AudioInfo.connectDeviceIcon(name, p.platform, p.formFactor))
                .put("playing", p.playing).put("title", p.trackTitle == null ? "" : p.trackTitle).put("source", p.source == null ? "" : p.source);
    }

    private static void device(JSONObject q, String node, Consumer<JSONObject> reply) {
        OverrideService.Peer peer = null;
        for (OverrideService.Peer p : OverrideService.getPeers()) if (q.optString("id").equals(p.id)) peer = p;
        if (peer == null) { reply.accept(WatchCatalog.ok(false)); return; }
        final OverrideService.Peer to = peer;
        switch (q.optString("what")) {
            case "send": Player.sendOverride(to, null, null); reply.accept(WatchCatalog.ok(Player.track != null)); break;
            case "pull": OverridePull.start(app, MainActivity.activeInstance, to, ok -> reply.accept(WatchCatalog.ok(ok))); break;
            case "relay":
                // the watch plays it itself; the phone only reaches the other device for it
                OverridePull.fetch(app, to, song -> {
                    try { reply.accept(song == null ? WatchCatalog.ok(false) : WatchCatalog.ok(true).put("song", song)); }
                    catch (JSONException e) { reply.accept(WatchCatalog.ok(false)); }
                });
                break;
            default: reply.accept(WatchCatalog.ok(false));
        }
    }

    // ------------------------------------------------------------------ Override between phone and watch
    /** The watch takes the song over. Spotify and TIDAL have no player on a watch, so those stay here. */
    private static void handOver(String watch, Consumer<JSONObject> reply) {
        try {
            if (Player.track == null || !(Player.ytm() || Player.local())) {
                reply.accept(WatchCatalog.ok(false).put("why", Player.track == null ? "nothing" : "service"));
                return;
            }
            JSONObject song = Player.currentOverrideSnapshot();
            if (song == null) { reply.accept(WatchCatalog.ok(false)); return; }
            reply.accept(WatchCatalog.ok(true).put("song", song.put("senderName", DeviceNames.localDeviceName(app)).put("senderId", OverrideService.myDeviceId())));
            Player.onPulledAway(watch);
        } catch (JSONException e) {
            reply.accept(WatchCatalog.ok(false));
        }
    }

    private static void receive(String node, JSONObject q, Consumer<JSONObject> reply) {
        JSONObject song = q.optJSONObject("song");
        if (song == null || song.optJSONObject("track") == null) { reply.accept(WatchCatalog.ok(false)); return; }
        try {
            song.put("senderHost", WatchBridge.hostOf(node)).put("senderPlatform", "watch").put("ff", "watch").put("rxMs", System.currentTimeMillis());
        } catch (JSONException ignored) {}
        Player.handleIncomingOverrideBackground(app, song);
        reply.accept(WatchCatalog.ok(true));
    }

    private static void sendBundle(Consumer<JSONObject> reply) {
        try { reply.accept(WatchCatalog.ok(true).put("bundle", DeviceLink.bundle(app))); } catch (Exception e) { reply.accept(WatchCatalog.ok(false)); }
    }

    private static JSONObject file(String cmd, JSONObject q) {
        if ("local_open".equals(cmd)) return LocalShare.handleLocalOpen(app, q);
        if ("local_chunk".equals(cmd)) return LocalShare.handleLocalChunk(app, q);
        // the cover meant for a phone or PC does not fit a message
        byte[] jpeg = android.util.Base64.decode(LocalShare.handleLocalArt(app, q).optString("data"), android.util.Base64.DEFAULT);
        Bitmap b = android.graphics.BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
        return b == null ? WatchCatalog.ok(false) : small(b);
    }
}
