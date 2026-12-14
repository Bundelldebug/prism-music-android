package com.oneuibook.prism;

import android.content.Context;

import org.json.JSONObject;

import java.util.function.Consumer;

/** "Continue here": takes over what another device is playing. */
final class OverridePull {
    private OverridePull() {}

    private static boolean pulling;

    static String nameOf(Context c, OverrideService.Peer peer) {
        String name = DeviceNames.resolve(c, peer.name, "");
        return !name.isEmpty() ? name : peer.name == null ? "Prism" : peer.name;
    }

    /** Takes the song over without playing it here; null when that failed or an older app answered without it. */
    static void fetch(Context c, OverrideService.Peer peer, Consumer<JSONObject> done) {
        OverrideService.requestPullOverride(peer, (ok, resp, err) -> {
            boolean got = ok && resp != null && resp.optJSONObject("track") != null;
            if (got) describe(c, peer, resp);
            done.accept(got ? resp : null);
        });
    }

    /** {@code done} gets false when the other device did not answer. Ignored while one is under way. */
    static void start(Context c, MainActivity act, OverrideService.Peer peer, Consumer<Boolean> done) {
        if (pulling) return;
        pulling = true;
        OverrideService.requestPullOverride(peer, (ok, resp, err) -> {
            pulling = false;
            done.accept(ok);
            // current peers answer with the song itself; older ones send it back as a normal handoff
            if (ok && resp != null && resp.optJSONObject("track") != null) take(c, act, peer, resp);
        });
    }

    private static void take(Context c, MainActivity act, OverrideService.Peer peer, JSONObject resp) {
        describe(c, peer, resp);
        if (act != null) Player.handleIncomingOverride(act, resp);
        else Player.handleIncomingOverride(null, c, resp, false);
    }

    /** Adds who sent it, as a normal handoff has. */
    private static void describe(Context c, OverrideService.Peer peer, JSONObject resp) {
        try {
            String host = resp.optString("_resolvedHost", "");
            resp.put("senderName", nameOf(c, peer)).put("senderPlatform", peer.platform).put("ff", peer.formFactor)
                    .put("senderHost", !host.isEmpty() ? host : peer.host == null ? "" : peer.host)
                    .put("senderPort", peer.port > 0 ? peer.port : OverrideService.DEFAULT_TCP_PORT)
                    .put("acctTag", peer.acctTag == null ? "" : peer.acctTag)
                    .put("senderId", peer.id == null ? "" : peer.id)
                    .put("playing", true).put("rxMs", System.currentTimeMillis());
        } catch (org.json.JSONException ignored) {}
    }
}
