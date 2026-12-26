package com.oneuibook.prism;

import android.content.Context;
import android.util.Base64;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * B1C3: the cover of a song stored on another device. Streaming songs announce a web address for theirs; a file on the
 * other phone or PC has none, so its picture is asked for once per song over the encrypted Override connection.
 */
final class PeerCover {
    private PeerCover() {}

    static final String CMD = "now_art";
    private static final int MAX_TRIES = 3;
    private static final long RETRY_MS = 20_000L;
    private static final int MAX_FILES = 40;

    private static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "prism-peer-cover");
        t.setDaemon(true);
        return t;
    });

    private static String askedKey = "";
    private static int tries;
    private static long lastTryMs;

    /** Whether anything here would show the picture. */
    private static boolean useful(Context c) { return MainActivity.isForeground || RemoteNowBar.enabled(c); }

    /** Fetches the cover of the song {@code p} is playing if it did not come with one; {@code done} gets its file:// address. */
    static void want(Context c, OverrideService.Peer p, java.util.function.Consumer<String> done) {
        if (c == null || p == null || !p.playing || !"local".equals(p.source)) return;
        final String tid = p.trackId, id = p.id, host = p.host, tag = p.acctTag;
        final int port = p.port;
        if (tid == null || tid.isEmpty() || p.trackArt != null && !p.trackArt.isEmpty() || host == null || host.isEmpty() || !useful(c)) return;
        File file = fileFor(c, id, tid);
        if (file.length() > 0) { done.accept("file://" + file.getAbsolutePath()); return; }
        String key = id + "|" + tid;
        long now = System.currentTimeMillis();
        synchronized (PeerCover.class) {
            if (!key.equals(askedKey)) { askedKey = key; tries = 0; lastTryMs = 0; }
            if (tries >= MAX_TRIES || now - lastTryMs < RETRY_MS) return;
            tries++;
            lastTryMs = now;
        }
        IO.execute(() -> {
            try {
                JSONObject resp = OverrideService.sendPayloadBlocking(id, host, port, tag,
                        new JSONObject().put("cmd", CMD).put("trackId", tid), 6000);
                byte[] jpeg = resp == null || !resp.optBoolean("ok") ? null : Base64.decode(resp.optString("data", ""), Base64.DEFAULT);
                if (jpeg == null || jpeg.length == 0 || jpeg.length > 300_000) {
                    // an older Prism, or a song without a cover: asking again would not change that
                    synchronized (PeerCover.class) { if (key.equals(askedKey)) tries = MAX_TRIES; }
                    return;
                }
                save(file, jpeg);
                done.accept("file://" + file.getAbsolutePath());
            } catch (Throwable ignored) {}
        });
    }

    private static void save(File file, byte[] jpeg) throws java.io.IOException {
        File dir = file.getParentFile();
        dir.mkdirs();
        File[] old = dir.listFiles();
        if (old != null && old.length >= MAX_FILES) for (File f : old) f.delete();
        File part = new File(dir, file.getName() + ".part");
        try (FileOutputStream o = new FileOutputStream(part)) { o.write(jpeg); }
        if (!part.renameTo(file)) throw new java.io.IOException("rename");
    }

    static File fileFor(Context c, String peerId, String trackId) {
        StringBuilder hex = new StringBuilder(24);
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest((peerId + "|" + trackId).getBytes(StandardCharsets.UTF_8));
            for (int i = 0; i < 12; i++) hex.append(String.format(Locale.US, "%02x", h[i] & 0xff));
        } catch (java.security.NoSuchAlgorithmException impossible) { hex.append((peerId + trackId).hashCode()); }
        return new File(new File(c.getCacheDir(), "peer_covers"), hex + ".jpg");
    }
}
