package com.oneuibook.prism;

import android.content.Context;

import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.android.gms.wearable.CapabilityClient;
import com.google.android.gms.wearable.Node;
import com.google.android.gms.wearable.Wearable;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * The Wear OS link between phone and watch. Google Play services only delivers to the same app signed with the same
 * key on a device the person paired, so nothing here needs the Override passkey. Answers arrive on the main thread.
 */
final class WatchBridge {
    private WatchBridge() {}

    static final String REQUEST = "/prism/rpc", STATE = "/prism/state";
    private static final String CAPABILITY = "prism_app";
    /** A message may hold about 100 KB; Base64 and the JSON around it need their share. */
    private static final int SLICE = 60 * 1024;

    static final class Watch {
        String id, name;
        boolean hasApp;
    }

    /** Every paired device in reach: watches when asked on the phone, the phone when asked on the watch. */
    static void watches(Context c, Consumer<List<Watch>> cb) {
        Context app = c.getApplicationContext();
        Task<List<Node>> nodes;
        try {
            nodes = Wearable.getNodeClient(app).getConnectedNodes();
        } catch (Throwable noPlayServices) {
            cb.accept(new ArrayList<>());
            return;
        }
        Wearable.getCapabilityClient(app).getCapability(CAPABILITY, CapabilityClient.FILTER_REACHABLE).addOnCompleteListener(t -> {
            Set<String> with = new HashSet<>();
            if (t.isSuccessful() && t.getResult() != null) for (Node n : t.getResult().getNodes()) with.add(n.getId());
            nodes.addOnCompleteListener(n -> {
                List<Watch> out = new ArrayList<>();
                if (n.isSuccessful() && n.getResult() != null) for (Node x : n.getResult()) {
                    Watch w = new Watch();
                    w.id = x.getId();
                    w.name = x.getDisplayName();
                    w.hasApp = with.contains(w.id);
                    out.add(w);
                }
                cb.accept(out);
            });
        });
    }

    /** Null when the other side did not answer. */
    static void request(Context c, String node, JSONObject q, Consumer<JSONObject> cb) {
        try {
            Wearable.getMessageClient(c.getApplicationContext()).sendRequest(node, REQUEST, bytes(q))
                    .addOnCompleteListener(t -> cb.accept(t.isSuccessful() ? json(t.getResult()) : null));
        } catch (Throwable t) {
            cb.accept(null);
        }
    }

    static void push(Context c, String node, JSONObject state) {
        try { Wearable.getMessageClient(c.getApplicationContext()).sendMessage(node, STATE, bytes(state)); } catch (Throwable ignored) {}
    }

    static byte[] bytes(JSONObject o) { return o.toString().getBytes(StandardCharsets.UTF_8); }

    static JSONObject json(byte[] b) {
        try { return b == null ? null : new JSONObject(new String(b, StandardCharsets.UTF_8)); } catch (Exception e) { return null; }
    }

    static void sendBundle(Context c, String node, Consumer<Boolean> done) {
        try {
            request(c, node, new JSONObject().put("cmd", "bundle_for_you").put("bundle", DeviceLink.bundle(c)),
                    r -> done.accept(r != null && r.optBoolean("ok")));
        } catch (Exception e) {
            done.accept(false);
        }
    }

    // ------------------------------------------------------------------ on-device songs of the other side
    private static final String HOST = "wear:";

    static String hostOf(String node) { return HOST + node; }
    static boolean isLinkHost(String host) { return host != null && host.startsWith(HOST); }

    /** {@link LocalShare}'s request over this link; a block of a song is fetched in slices that fit a message. */
    static JSONObject share(Context c, String host, JSONObject q) throws Exception {
        String node = host.substring(HOST.length());
        if (!"local_chunk".equals(q.optString("cmd"))) return ask(c, node, q);
        long from = q.optLong("offset");
        int want = q.optInt("length");
        java.io.ByteArrayOutputStream all = new java.io.ByteArrayOutputStream(want);
        JSONObject last = null;
        while (all.size() < want) {
            last = ask(c, node, new JSONObject(q.toString()).put("offset", from + all.size()).put("length", Math.min(SLICE, want - all.size())));
            if (last == null || !last.optBoolean("ok")) return last;
            byte[] part = android.util.Base64.decode(last.optString("data"), android.util.Base64.DEFAULT);
            all.write(part);
            if (part.length == 0 || last.optBoolean("eof")) break;
        }
        return last == null ? null : last.put("offset", from).put("data", android.util.Base64.encodeToString(all.toByteArray(), android.util.Base64.NO_WRAP));
    }

    private static JSONObject ask(Context c, String node, JSONObject q) throws Exception {
        return json(Tasks.await(Wearable.getMessageClient(c.getApplicationContext()).sendRequest(node, REQUEST, bytes(q)), 8, TimeUnit.SECONDS));
    }
}
