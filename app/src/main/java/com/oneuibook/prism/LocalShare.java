package com.oneuibook.prism;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaDataSource;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.util.Base64;
import android.util.Size;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Local Music Share (AirPlay / Samsung Music Share style) over Prism's encrypted Override TCP transport.
 * - Host side: issues a 128-bit ephemeral shareToken allowlisting ONLY tracks in the active shared queue window,
 *   serving random-access audio byte ranges (local_open / local_chunk) and album art (local_art) encrypted end-to-end.
 * - Receiver side: implements android.media.MediaDataSource with an LRU 128 KB block cache and read-ahead prefetch,
 *   streaming FLAC/WAV/MP3/M4A/OGG directly into MediaPlayer + EQ/DSP with zero cleartext HTTP and zero extra ports.
 */
final class LocalShare {
    private LocalShare() {}

    static final int BLOCK_SIZE = 131_072; // 128 KB raw chunk (~175 KB base64, well inside 512 KB frame)
    static final int MAX_CHUNK_LEN = 196_608; // 192 KB safety cap
    private static final long SESSION_TTL_MS = 2L * 60L * 60L * 1000L; // 2 hours
    private static final int MAX_SESSIONS = 4;

    private static final SecureRandom RNG = new SecureRandom();
    private static final Object HOST_LOCK = new Object();
    private static final LinkedHashMap<String, ShareSession> SESSIONS = new LinkedHashMap<>();

    private static final Object CLIENT_LOCK = new Object();
    private static final Map<String, TrackRef> REMOTE_REFS = new HashMap<>();

    private static final ExecutorService PREFETCH_IO = Executors.newFixedThreadPool(2, r -> {
        Thread th = new Thread(r, "prism-local-share");
        th.setDaemon(true);
        return th;
    });

    /** Optional test seam for resolving a track's local File in JVM/Robolectric tests without MediaStore. */
    static java.util.function.Function<String, File> testFileResolver;

    /** Optional test seam for executing local_* RPCs directly without live sockets. */
    static java.util.function.Function<JSONObject, JSONObject> testRpcHandler;

    static final class ShareSession {
        final String token;
        final Map<String, Player.Track> allowedTracks = new HashMap<>();
        long lastAccessMs;

        ShareSession(String token) {
            this.token = token;
            this.lastAccessMs = System.currentTimeMillis();
        }
    }

    static final class TrackRef {
        String peerId = "";
        String peerName = "Prism";
        String host = "";
        int port = OverrideService.DEFAULT_TCP_PORT;
        String acctTag = "";
        String shareToken = "";
        String remoteTrackId = "";
        String originDeviceId = "";
        String originTrackId = "";
        long fileSize = -1L;
        String mime = "audio/mpeg";
    }

    static boolean isSharedUri(String uri) {
        return uri != null && uri.startsWith("lshare://");
    }

    static boolean isSharedTrack(Player.Track t) {
        return t != null && isSharedUri(t.uri);
    }

    static String sharedUri(String peerId, String remoteTrackId) {
        String p = (peerId == null || peerId.isEmpty()) ? "peer" : peerId.replaceAll("[^A-Za-z0-9._-]", "");
        String r = (remoteTrackId == null ? "" : remoteTrackId).replaceAll("[^A-Za-z0-9._:-]", "_");
        return "lshare://" + p + "/" + r;
    }

    static TrackRef getRef(Player.Track t) {
        if (t == null || t.uri == null) return null;
        synchronized (CLIENT_LOCK) { return REMOTE_REFS.get(t.uri); }
    }

    static void putRef(String uri, TrackRef ref) {
        if (uri == null || ref == null) return;
        synchronized (CLIENT_LOCK) {
            if (REMOTE_REFS.size() > 120) REMOTE_REFS.clear();
            REMOTE_REFS.put(uri, ref);
        }
    }

    static String sharePeerName(Player.Track t) {
        TrackRef ref = getRef(t);
        return ref != null && ref.peerName != null ? ref.peerName : "";
    }

    /** If a shared track actually originated on THIS device, resolve it straight back to our local MediaStore track. */
    static Player.Track findOwnLocalTrack(String originDeviceId, String originTrackId) {
        if (originDeviceId == null || originDeviceId.isEmpty() || originTrackId == null || originTrackId.isEmpty()) return null;
        String myId = OverrideService.myDeviceId();
        if (myId == null || !myId.equals(originDeviceId)) return null;
        for (Player.Track t : LocalMusic.songs) {
            if (t != null && (originTrackId.equals(t.id) || originTrackId.equals(t.uri))) return t;
        }
        return null;
    }

    // ================================================================ Host (Sender) Side

    static String registerSession(List<Player.Track> tracks) {
        byte[] b = new byte[16];
        RNG.nextBytes(b);
        StringBuilder sb = new StringBuilder(32);
        for (byte x : b) sb.append(String.format(Locale.US, "%02x", x & 0xff));
        String token = sb.toString();

        ShareSession ses = new ShareSession(token);
        if (tracks != null) {
            int limit = Math.min(40, tracks.size());
            for (int i = 0; i < limit; i++) {
                Player.Track t = tracks.get(i);
                if (t == null || t.uri == null || t.uri.isEmpty() || isSharedTrack(t)) continue;
                String key = (t.id != null && !t.id.isEmpty()) ? t.id : t.uri;
                ses.allowedTracks.put(key, t);
                if (key.startsWith("local:")) ses.allowedTracks.put(key.substring(6), t);
                if (t.uri != null && !t.uri.isEmpty()) ses.allowedTracks.put(t.uri, t);
            }
        }
        synchronized (HOST_LOCK) {
            pruneSessionsLocked();
            SESSIONS.put(token, ses);
            while (SESSIONS.size() > MAX_SESSIONS) {
                Iterator<String> it = SESSIONS.keySet().iterator();
                if (!it.hasNext()) break;
                it.next();
                it.remove();
            }
        }
        return token;
    }

    private static void pruneSessionsLocked() {
        long cutoff = System.currentTimeMillis() - SESSION_TTL_MS;
        Iterator<Map.Entry<String, ShareSession>> it = SESSIONS.entrySet().iterator();
        while (it.hasNext()) {
            if (it.next().getValue().lastAccessMs < cutoff) it.remove();
        }
    }

    private static Player.Track lookupAllowedTrack(String shareToken, String trackId) {
        if (shareToken == null || shareToken.isEmpty() || trackId == null || trackId.isEmpty()) return null;
        synchronized (HOST_LOCK) {
            pruneSessionsLocked();
            ShareSession ses = SESSIONS.get(shareToken);
            if (ses == null) return null;
            ses.lastAccessMs = System.currentTimeMillis();
            return ses.allowedTracks.get(trackId);
        }
    }

    static long probeFileSize(Context ctx, Player.Track t) {
        if (t == null || t.uri == null || t.uri.isEmpty() || isSharedTrack(t)) return -1L;
        try { return trackByteSize(ctx, t); } catch (Throwable ignored) { return -1L; }
    }

    private static long trackByteSize(Context ctx, Player.Track t) throws Exception {
        if (testFileResolver != null) {
            File f = testFileResolver.apply(t.id != null ? t.id : t.uri);
            if (f != null && f.exists()) return f.length();
        }
        Uri u = Uri.parse(t.uri);
        if ("file".equalsIgnoreCase(u.getScheme())) {
            File f = new File(u.getPath() == null ? "" : u.getPath());
            if (!f.exists()) throw new IOException("Missing file");
            return f.length();
        }
        try (AssetFileDescriptor afd = ctx.getContentResolver().openAssetFileDescriptor(u, "r")) {
            if (afd == null) throw new IOException("Cannot open track");
            long len = afd.getLength();
            if (len >= 0) return len;
            try (ParcelFileDescriptor pfd = afd.getParcelFileDescriptor()) {
                return pfd != null ? pfd.getStatSize() : -1L;
            }
        }
    }

    static JSONObject handleLocalOpen(Context ctx, JSONObject msg) {
        JSONObject out = new JSONObject();
        try {
            String token = msg.optString("shareToken", "");
            String tid = msg.optString("trackId", "");
            Player.Track track = lookupAllowedTrack(token, tid);
            if (track == null) return out.put("ok", false).put("error", "Not authorized");
            long size = trackByteSize(ctx, track);
            if (size <= 0) return out.put("ok", false).put("error", "Unavailable");
            String mime = "audio/mpeg";
            try {
                if (ctx != null && track.uri.startsWith("content://")) {
                    String ct = ctx.getContentResolver().getType(Uri.parse(track.uri));
                    if (ct != null && !ct.isEmpty()) mime = ct;
                }
            } catch (Throwable ignored) {}
            out.put("ok", true)
                    .put("size", size)
                    .put("mime", mime)
                    .put("name", track.name == null ? "" : track.name)
                    .put("artist", track.artist == null ? "" : track.artist)
                    .put("album", track.album == null ? "" : track.album)
                    .put("duration", track.duration)
                    .put("hasArt", track.art != null && !track.art.isEmpty());
        } catch (Throwable e) {
            try { out.put("ok", false).put("error", e.getMessage() == null ? "Open failed" : e.getMessage()); } catch (Throwable ignored) {}
        }
        return out;
    }

    static JSONObject handleLocalChunk(Context ctx, JSONObject msg) {
        JSONObject out = new JSONObject();
        try {
            String token = msg.optString("shareToken", "");
            String tid = msg.optString("trackId", "");
            long offset = Math.max(0L, msg.optLong("offset", 0L));
            int reqLen = Math.max(1, Math.min(MAX_CHUNK_LEN, msg.optInt("length", BLOCK_SIZE)));
            Player.Track track = lookupAllowedTrack(token, tid);
            if (track == null) return out.put("ok", false).put("error", "Not authorized");

            byte[] data;
            long total;
            if (testFileResolver != null) {
                File f = testFileResolver.apply(track.id != null ? track.id : track.uri);
                if (f == null || !f.exists()) return out.put("ok", false).put("error", "Missing file");
                total = f.length();
                data = readFileRange(f, offset, reqLen);
            } else {
                Uri u = Uri.parse(track.uri);
                if ("file".equalsIgnoreCase(u.getScheme())) {
                    File f = new File(u.getPath() == null ? "" : u.getPath());
                    total = f.length();
                    data = readFileRange(f, offset, reqLen);
                } else {
                    long[] size = new long[1];
                    data = readContentRange(ctx, u, offset, reqLen, size);
                    if (data == null) return out.put("ok", false).put("error", "Open failed");
                    total = size[0];
                }
            }
            boolean eof = (offset + data.length) >= total;
            writeChunk(out, offset, total, eof, data);
        } catch (Throwable e) {
            try { out.put("ok", false).put("error", e.getMessage() == null ? "Read failed" : e.getMessage()); } catch (Throwable ignored) {}
        }
        return out;
    }

    /** Reads part of a content:// file and reports its whole size; null when it cannot be opened. */
    private static byte[] readContentRange(Context ctx, Uri u, long offset, int reqLen, long[] size) throws Exception {
        try (ParcelFileDescriptor pfd = ctx.getContentResolver().openFileDescriptor(u, "r")) {
            if (pfd == null) return null;
            try (FileInputStream fis = new FileInputStream(pfd.getFileDescriptor());
                 FileChannel ch = fis.getChannel()) {
                size[0] = ch.size();
                return readChannelRange(ch, size[0], offset, reqLen);
            }
        }
    }

    private static void writeChunk(JSONObject out, long offset, long total, boolean eof, byte[] data) throws org.json.JSONException {
        out.put("ok", true)
                .put("offset", offset)
                .put("total", total)
                .put("eof", eof)
                .put("data", Base64.encodeToString(data, Base64.NO_WRAP));
    }

    private static byte[] readFileRange(File f, long offset, int reqLen) throws IOException {
        try (FileInputStream fis = new FileInputStream(f); FileChannel ch = fis.getChannel()) {
            return readChannelRange(ch, ch.size(), offset, reqLen);
        }
    }

    private static byte[] readChannelRange(FileChannel ch, long total, long offset, int reqLen) throws IOException {
        if (offset >= total) return new byte[0];
        int toRead = (int) Math.min(reqLen, total - offset);
        byte[] buf = new byte[toRead];
        ByteBuffer bb = ByteBuffer.wrap(buf);
        long pos = offset;
        while (bb.hasRemaining()) {
            int n = ch.read(bb, pos);
            if (n <= 0) break;
            pos += n;
        }
        int got = bb.position();
        if (got == toRead) return buf;
        byte[] trimmed = new byte[got];
        System.arraycopy(buf, 0, trimmed, 0, got);
        return trimmed;
    }

    static JSONObject handleLocalArt(Context ctx, JSONObject msg) {
        JSONObject out = new JSONObject();
        try {
            String tok = msg.optString("shareToken", "");
            String tid = msg.optString("trackId", "");
            Player.Track t = lookupAllowedTrack(tok, tid);
            if (t == null) return out.put("ok", false).put("error", "Not authorized");
            byte[] jpeg = loadTrackArtJpeg(ctx, t);
            if (jpeg == null || jpeg.length == 0) return out.put("ok", false).put("error", "No artwork");
            out.put("ok", true).put("mime", "image/jpeg").put("data", Base64.encodeToString(jpeg, Base64.NO_WRAP));
        } catch (Throwable e) {
            try { out.put("ok", false).put("error", "Art failed"); } catch (Throwable ignored) {}
        }
        return out;
    }

    /** B1C3: the cover of the song playing here right now, for a device that shows what this one plays. */
    static JSONObject handleNowArt(Context ctx, JSONObject msg) {
        JSONObject out = new JSONObject();
        try {
            Player.Track t = Player.track;
            String tid = t == null ? "" : t.id != null && !t.id.isEmpty() ? t.id : t.uri == null ? "" : t.uri;
            if (tid.length() > 64) tid = tid.substring(0, 64);
            if (tid.isEmpty() || !tid.equals(msg.optString("trackId", ""))) return out.put("ok", false).put("error", "Not playing");
            byte[] jpeg = loadTrackArtJpeg(ctx, t);
            if (jpeg == null || jpeg.length == 0) return out.put("ok", false).put("error", "No artwork");
            out.put("ok", true).put("mime", "image/jpeg").put("data", Base64.encodeToString(jpeg, Base64.NO_WRAP));
        } catch (Throwable e) {
            try { out.put("ok", false).put("error", "Art failed"); } catch (Throwable ignored) {}
        }
        return out;
    }

    private static byte[] loadTrackArtJpeg(Context ctx, Player.Track track) {
        if (ctx == null || track == null) return null;
        Bitmap bmp = null;
        try {
            bmp = loadArtBitmap(track, bmp, ctx);
            if (bmp == null) return null;
            return compressArt(bmp);
        } catch (Throwable ignored) {
            if (bmp != null && !bmp.isRecycled()) bmp.recycle();
            return null;
        }
    }

    private static Bitmap loadArtBitmap(Player.Track track, Bitmap bmp, Context ctx) {
        if (track.albumUri != null && !track.albumUri.isEmpty()) {
            try {
                File custom = LocalMusic.coverFile(track.albumUri);
                if (custom.exists()) bmp = BitmapFactory.decodeFile(custom.getAbsolutePath());
            } catch (Throwable ignored) {}
        }
        bmp = loadFileArt(bmp, track);
        if (bmp == null && track.albumId > 0) {
            try {
                Uri albUri = android.content.ContentUris.withAppendedId(
                        android.provider.MediaStore.Audio.Albums.EXTERNAL_CONTENT_URI, track.albumId);
                bmp = ctx.getContentResolver().loadThumbnail(albUri, new Size(640, 640), null);
            } catch (Throwable ignored) {}
        }
        if (bmp == null && track.art != null && track.art.startsWith("content://")) {
            try {
                String main = track.art;
                int h = main.indexOf("#song=");
                if (h >= 0) main = main.substring(0, h);
                bmp = ctx.getContentResolver().loadThumbnail(Uri.parse(main), new Size(640, 640), null);
            } catch (Throwable ignored) {}
        }
        if (bmp == null && track.uri != null && track.uri.startsWith("content://")) {
            try {
                bmp = ctx.getContentResolver().loadThumbnail(Uri.parse(track.uri), new Size(640, 640), null);
            } catch (Throwable ignored) {}
        }
        bmp = loadEmbeddedArt(bmp, track, ctx);
        return bmp;
    }

    private static Bitmap loadFileArt(Bitmap bmp, Player.Track track) {
        if (bmp == null && track.art != null && track.art.startsWith("file://")) {
            try {
                String p = track.art.substring(7);
                int q = p.indexOf('?');
                if (q >= 0) p = p.substring(0, q);
                if (Img.isAllowedLocalArtFile(track.art)) bmp = BitmapFactory.decodeFile(p);
            } catch (Throwable ignored) {}
        }
        return bmp;
    }

    private static Bitmap loadEmbeddedArt(Bitmap bmp, Player.Track track, Context ctx) {
        if (bmp == null && track.uri != null && track.uri.startsWith("content://")) {
            MediaMetadataRetriever mmr = new MediaMetadataRetriever();
            try {
                mmr.setDataSource(ctx, Uri.parse(track.uri));
                byte[] raw = mmr.getEmbeddedPicture();
                if (raw != null && raw.length > 0) bmp = BitmapFactory.decodeByteArray(raw, 0, raw.length);
            } finally {
                try { mmr.release(); } catch (Throwable ignored) {}
            }
        }
        return bmp;
    }

    private static byte[] compressArt(Bitmap bmp) {
        int maxDim = Math.max(bmp.getWidth(), bmp.getHeight());
        if (maxDim > 640) {
            float sc = 640f / maxDim;
            Bitmap scaled = Bitmap.createScaledBitmap(bmp, Math.max(1, Math.round(bmp.getWidth() * sc)),
                    Math.max(1, Math.round(bmp.getHeight() * sc)), true);
            if (scaled != bmp) bmp.recycle();
            bmp = scaled;
        }
        int[] quals = {82, 70, 56, 42};
        byte[] best = null;
        for (int q : quals) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.JPEG, q, bos);
            best = bos.toByteArray();
            if (best.length <= 220_000) break;
        }
        if (best != null && best.length > 220_000 && Math.max(bmp.getWidth(), bmp.getHeight()) > 420) {
            float sc = 420f / Math.max(bmp.getWidth(), bmp.getHeight());
            Bitmap small = Bitmap.createScaledBitmap(bmp, Math.max(1, Math.round(bmp.getWidth() * sc)),
                    Math.max(1, Math.round(bmp.getHeight() * sc)), true);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            small.compress(Bitmap.CompressFormat.JPEG, 72, bos);
            if (small != bmp) small.recycle();
            best = bos.toByteArray();
        }
        bmp.recycle();
        return (best != null && best.length <= 240_000) ? best : null;
    }

    // ================================================================ Client (Receiver) Side

    private static JSONObject rpcBlocking(TrackRef ref, JSONObject req) throws Exception {
        if (testRpcHandler != null) return testRpcHandler.apply(req);
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            return PREFETCH_IO.submit(() -> rpcBlocking(ref, req)).get(8, java.util.concurrent.TimeUnit.SECONDS);
        }
        if (WatchBridge.isLinkHost(ref.host)) return WatchBridge.share(LocalMusic.app, ref.host, req);
        Exception last = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                JSONObject resp = OverrideService.sendPayloadBlocking(ref.peerId, ref.host, ref.port, ref.acctTag, req, 7000);
                if (resp != null) {
                    if (!resp.optBoolean("ok")) OverrideService.diag("share " + req.optString("cmd") + " refused: " + resp.optString("error"));
                    String rh = resp.optString("_resolvedHost", "");
                    if (!rh.isEmpty() && !rh.equals(ref.host)) ref.host = rh;
                    return resp;
                }
            } catch (Exception e) {
                last = e;
                OverrideService.diag("share " + req.optString("cmd") + " from " + ref.host + ":" + ref.port + " failed: " + e);
            }
        }
        if (last != null) throw last;
        return null;
    }

    /** Downloads shared local track album art over encrypted Override TCP into the app cache dir. */
    static void fetchArtAsync(Context ctx, Player.Track t) {
        if (ctx == null || t == null) return;
        final TrackRef ref = getRef(t);
        if (ref == null || ref.shareToken.isEmpty() || ref.remoteTrackId.isEmpty()) return;
        PREFETCH_IO.execute(() -> {
            try {
                JSONObject req = new JSONObject()
                        .put("cmd", "local_art")
                        .put("shareToken", ref.shareToken)
                        .put("trackId", ref.remoteTrackId);
                JSONObject resp = rpcBlocking(ref, req);
                if (resp == null || !resp.optBoolean("ok", false)) return;
                String b64 = resp.optString("data", "");
                if (b64.isEmpty()) return;
                byte[] jpeg = Base64.decode(b64, Base64.DEFAULT);
                if (jpeg == null || jpeg.length == 0 || jpeg.length > 300_000) return;
                File dir = new File(ctx.getCacheDir(), "share_art");
                dir.mkdirs();
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                byte[] h = md.digest((ref.peerId + "|" + ref.remoteTrackId + "|" + ref.shareToken).getBytes(StandardCharsets.UTF_8));
                StringBuilder hex = new StringBuilder(16);
                for (int i = 0; i < 8; i++) hex.append(String.format(Locale.US, "%02x", h[i] & 0xff));
                File out = new File(dir, hex + ".jpg");
                try (FileOutputStream fos = new FileOutputStream(out)) { fos.write(jpeg); }
                final String artUri = "file://" + out.getAbsolutePath();
                Spotify.MAIN.post(() -> {
                    t.art = artUri;
                    t.artSmall = artUri;
                    if (Player.track == t || (Player.track != null && t.uri != null && t.uri.equals(Player.track.uri))) {
                        Player.track.art = artUri;
                        Player.track.artSmall = artUri;
                        for (Runnable r : new ArrayList<>(Player.trackListeners)) r.run();
                        Player.notifyAll0();
                    }
                });
            } catch (Throwable ignored) {}
        });
    }

    /**
     * Random-access encrypted MediaDataSource for Android MediaPlayer.
     * Caches 128 KB blocks in an LRU map (~3 MB) and prefetches the next sequential block in the background.
     */
    static final class RemoteMediaDataSource extends MediaDataSource {
        private final TrackRef ref;
        private volatile boolean closed;
        private volatile long totalSize;
        private final Object cacheLock = new Object();
        private final LinkedHashMap<Long, byte[]> blockCache = new LinkedHashMap<Long, byte[]>(32, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<Long, byte[]> eldest) {
                return size() > 24;
            }
        };
        private final java.util.Set<Long> inFlight = Collections.synchronizedSet(new java.util.HashSet<>());

        RemoteMediaDataSource(Player.Track t) throws IOException {
            this.ref = getRef(t);
            if (this.ref == null) throw new IOException("Missing Music Share reference");
            this.totalSize = ref.fileSize;
        }

        RemoteMediaDataSource(TrackRef ref) throws IOException {
            if (ref == null) throw new IOException("Missing Music Share reference");
            this.ref = ref;
            this.totalSize = ref.fileSize;
        }

        /** Called off the main thread before MediaPlayer.setDataSource so getSize() never hits NetworkOnMainThreadException. */
        void prefetchInitial() throws IOException {
            ensureOpen();
            if (!closed && totalSize > 0) {
                fetchBlock(0L);
                schedulePrefetch(1L);
            }
        }

        private void ensureOpen() throws IOException {
            if (totalSize > 0) return;
            try {
                JSONObject req = new JSONObject()
                        .put("cmd", "local_open")
                        .put("shareToken", ref.shareToken)
                        .put("trackId", ref.remoteTrackId);
                JSONObject resp = rpcBlocking(ref, req);
                if (resp == null || !resp.optBoolean("ok", false)) {
                    throw new IOException(resp == null ? "Music Share unreachable" : resp.optString("error", "Open failed"));
                }
                long sz = resp.optLong("size", -1L);
                if (sz <= 0) throw new IOException("Empty shared track");
                totalSize = sz;
                ref.fileSize = sz;
                String m = resp.optString("mime", "");
                if (!m.isEmpty()) ref.mime = m;
            } catch (IOException ioe) {
                throw ioe;
            } catch (Exception e) {
                throw new IOException(e.getMessage() == null ? "Music Share open failed" : e.getMessage(), e);
            }
        }

        private byte[] fetchBlock(long blockIdx) throws IOException {
            synchronized (cacheLock) {
                byte[] hit = blockCache.get(blockIdx);
                if (hit != null) return hit;
            }
            if (closed) throw new IOException("Closed");
            long offset = blockIdx * (long) BLOCK_SIZE;
            if (totalSize > 0 && offset >= totalSize) return new byte[0];
            try {
                JSONObject req = new JSONObject()
                        .put("cmd", "local_chunk")
                        .put("shareToken", ref.shareToken)
                        .put("trackId", ref.remoteTrackId)
                        .put("offset", offset)
                        .put("length", BLOCK_SIZE);
                JSONObject resp = rpcBlocking(ref, req);
                if (resp == null || !resp.optBoolean("ok", false)) {
                    throw new IOException(resp == null ? "Chunk timeout" : resp.optString("error", "Chunk error"));
                }
                long tot = resp.optLong("total", totalSize);
                if (tot > 0) { totalSize = tot; ref.fileSize = tot; }
                String b64 = resp.optString("data", "");
                byte[] bytes = b64.isEmpty() ? new byte[0] : Base64.decode(b64, Base64.DEFAULT);
                synchronized (cacheLock) {
                    if (!closed) blockCache.put(blockIdx, bytes);
                }
                return bytes;
            } catch (IOException ioe) {
                throw ioe;
            } catch (Exception e) {
                throw new IOException("Chunk fetch failed", e);
            }
        }

        private void schedulePrefetch(long nextBlock) {
            if (closed || totalSize <= 0 || nextBlock * (long) BLOCK_SIZE >= totalSize) return;
            synchronized (cacheLock) {
                if (blockCache.containsKey(nextBlock)) return;
            }
            if (!inFlight.add(nextBlock)) return;
            PREFETCH_IO.execute(() -> {
                try {
                    if (!closed) fetchBlock(nextBlock);
                } catch (Throwable ignored) {
                } finally {
                    inFlight.remove(nextBlock);
                }
            });
        }

        @Override public long getSize() throws IOException {
            if (closed) return -1;
            ensureOpen();
            return totalSize;
        }

        @Override public int readAt(long position, byte[] buffer, int offset, int size) throws IOException {
            if (closed) return -1;
            if (size <= 0) return 0;
            ensureOpen();
            if (position < 0 || position >= totalSize) return -1;

            int want = (int) Math.min(size, totalSize - position);
            int copied = 0;
            long pos = position;
            while (copied < want && !closed) {
                long blkIdx = pos / BLOCK_SIZE;
                int blkOff = (int) (pos % BLOCK_SIZE);
                byte[] blk = fetchBlock(blkIdx);
                if (blk.length <= blkOff) break;
                int take = Math.min(want - copied, blk.length - blkOff);
                System.arraycopy(blk, blkOff, buffer, offset + copied, take);
                copied += take;
                pos += take;
                schedulePrefetch(blkIdx + 1);
            }
            return copied == 0 ? -1 : copied;
        }

        @Override public void close() {
            closed = true;
            synchronized (cacheLock) { blockCache.clear(); }
            inFlight.clear();
        }
    }
}
