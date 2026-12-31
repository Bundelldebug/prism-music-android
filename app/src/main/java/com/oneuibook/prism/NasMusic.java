package com.oneuibook.prism;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.IOException;
import java.util.*;

final class NasMusic {
    private NasMusic() {}
    private static final String KEY = "prism_nas_v1";
    private static volatile NasTransport active;
    private static volatile int generation;
    static final String LINK = "prismmusic://nas?i=";   // the QR code of the control page (nas/web/nas.js)
    private static final String COVER = "nascover://";
    private static volatile int problem;

    static boolean linked(Context c) { return MainActivity.prefs(c).contains(KEY); }
    static boolean available(Context c) { return LocalMusic.hasPermission(c) || linked(c); }
    static int generation() { return generation; }
    /** What went wrong the last time the list was read (a string resource), or 0. */
    static int problem() { return problem; }

    static boolean isNas(Player.Track t) {
        return t != null && t.uri != null && t.uri.startsWith("lshare://nas-");
    }

    // Never put the device credential into a track, handoff, URL or playlist.
    static LocalShare.TrackRef reference(Player.Track t) {
        NasTransport client = active;
        if (client == null || !t.uri.startsWith("lshare://" + client.serverId + "/")) return null;
        LocalShare.TrackRef r = new LocalShare.TrackRef();
        r.nas = client;
        r.peerName = "Prism NAS";
        r.originDeviceId = r.peerId = client.serverId;
        r.originTrackId = t.id;
        r.remoteTrackId = t.uri.substring(t.uri.lastIndexOf('/') + 1);
        r.fileSize = t.size;
        return r;
    }

    static byte[] read(LocalShare.TrackRef r, long start, int length) throws Exception {
        if (r.nas == null || r.nas != active) throw new IOException("NAS disconnected");
        return r.nas.block(r.remoteTrackId, start, length, r.fileSize);
    }

    static Player.Track track(Context c, String serverId, JSONObject item, boolean merge) throws Exception {
        Player.Track t = new Player.Track();
        String id = item.getString("id");
        if (!id.matches("[0-9a-f]{64}")) throw new IOException("Bad track ID");
        t.id = "local:" + serverId + ":" + id;
        t.uri = LocalShare.sharedUri(serverId, id);
        t.name = item.getString("name");
        t.artist = item.optString("artist");
        if (t.artist.isEmpty()) t.artist = c.getString(R.string.unknown_artist);
        t.artistUri = "lartist:" + t.artist;
        t.album = item.optString("album");
        t.folder = "Prism NAS/" + item.optString("folder") + "/";
        t.added = item.getLong("added");
        t.size = item.getLong("size");
        t.duration = item.getLong("duration");
        if (t.size <= 0 || t.duration < 0) throw new IOException("Bad track");
        t.trackNo = item.optInt("track");
        t.disc = item.optInt("disc");
        t.genre = item.optString("genre");
        t.year = item.optInt("year");
        t.lossless = LocalMusic.isLossless(item.optString("mime"));
        String aa = item.optString("albumArtist");
        String group = serverId + "\n" + t.album + "\n" + (aa.isEmpty() ? t.folder : aa);
        t.albumId = UUID.nameUUIDFromBytes(group.getBytes(java.nio.charset.StandardCharsets.UTF_8)).getMostSignificantBits() | Long.MIN_VALUE;
        LocalMusic.keyAlbum(t, aa, merge);
        String art = item.optString("art");
        t.art = t.artSmall = art.matches("[0-9a-f]{64}") ? COVER + serverId + "/" + art : "";
        return t;
    }

    private static synchronized NasTransport client(Context c) throws Exception {
        if (active == null && linked(c))
            active = new NasTransport(SecureVault.get(MainActivity.prefs(c), KEY), false);
        return active;
    }

    // One snapshot per library load. No service or periodic wakeup on the phone.
    static void append(Context c, boolean merge, List<Player.Track> songs, Map<String,Integer> folders) {
        if (!linked(c)) return;
        try {
            NasTransport nas = client(c);
            List<Player.Track> snapshot = new ArrayList<>();
            String revision = null;
            while (true) {
                if (nas == null || active != nas) return;
                JSONObject page = new JSONObject(nas.page(snapshot.size()));
                String next = page.getString("revision");
                if (revision != null && !revision.equals(next)) throw new IOException("Index changed");
                revision = next;
                JSONArray items = page.getJSONArray("songs");
                for (int i=0; i<items.length(); i++)
                    snapshot.add(track(c,nas.serverId,items.getJSONObject(i),merge));
                if (!page.getBoolean("more")) break;
                if (items.length() == 0 || snapshot.size() > 250000) throw new IOException("Bad page");
            }
            if (nas != active) return;
            for (Player.Track t : snapshot) folders.put(t.folder,folders.getOrDefault(t.folder,0)+1);
            songs.addAll(snapshot);
            songs.sort((a,b) -> Long.compare(b.added,a.added));
            problem = 0;
        } catch (Exception e) {
            problem = reason(e); // an unreachable NAS must not prevent use of the device library
        }
    }

    static synchronized void forget(Context c) {
        generation++;
        active = null;
        problem = 0;
        SecureVault.remove(MainActivity.prefs(c), KEY);
    }

    static String status(Context c) {
        if (!linked(c)) return c.getString(R.string.nas_pair);
        if (problem != 0) return c.getString(problem);
        int n = 0;
        for (Player.Track t : LocalMusic.songs) if (isNas(t)) n++;
        return Ui.songs(c,n);
    }

    // ------------------------------------------------------------------ connecting
    /** The invitation in {@code text}: as copied from the control page, or as the link in its QR code. Null when there is none. */
    static String invitation(String text) {
        String t = text.replaceAll("\\s+", "");
        if (t.startsWith(LINK)) t = t.substring(LINK.length());
        String[] p = NasTransport.parts(t, "prism2");
        return p != null && isPrivate(p[1]) ? t : null;
    }

    /** A link on a web page must not make the phone show its proof of the security code to a server on the internet. */
    static boolean isPrivate(String ipv4) {
        int[] n = new int[4];
        String[] p = ipv4.split("[.]");
        for (int i = 0; i < 4; i++) {
            n[i] = Integer.parseInt(p[i]);
            if (n[i] > 255) return false;
        }
        return n[0] == 10 || n[0] == 192 && n[1] == 168 || n[0] == 172 && (n[1] & 0xF0) == 16
                || n[0] == 169 && n[1] == 254 || n[0] == 100 && (n[1] & 0xC0) == 64;   // the last one: Tailscale
    }

    static String addressOf(String entry) {
        String[] p = entry.split(":");
        return p[1] + ":" + p[2];
    }

    static String address(Context c) {
        try {
            NasTransport nas = client(c);
            return nas == null ? "" : nas.address.substring(nas.address.lastIndexOf('/') + 1);
        } catch (Exception e) {
            return "";
        }
    }

    /** {@code done} gets 0, or the text that says what went wrong. */
    static void connect(MainActivity m, String invitation, java.util.function.IntConsumer done) {
        String code = OverrideService.passkey(m);
        String name = DeviceNames.localDeviceName(m);
        int at = generation;
        Spotify.IO.execute(() -> {
            int error = 0;
            String entry = null;
            NasTransport client = null;
            try {
                entry = NasTransport.redeem(invitation, code, name);
                client = new NasTransport(entry, false);
            } catch (Exception e) {
                error = reason(e);
            }
            final int result = error;
            final String kept = entry;
            final NasTransport ready = client;
            Spotify.MAIN.post(() -> {
                if (result != 0) { done.accept(result); return; }
                if (generation != at || !code.equals(OverrideService.passkey(m))) { done.accept(R.string.nas_refused); return; }
                SecureVault.put(MainActivity.prefs(m), KEY, kept);
                if (!linked(m)) { done.accept(R.string.nas_not_saved); return; }
                active = ready;
                generation++;
                problem = 0;
                done.accept(0);
            });
        });
    }

    private static int reason(Exception e) {
        if (e instanceof NasTransport.Refused) {
            int status = ((NasTransport.Refused) e).status;
            return status == 401 ? R.string.nas_revoked : status == 403 ? R.string.nas_refused : R.string.nas_unreadable;
        }
        if (e instanceof java.security.cert.CertificateException || e instanceof javax.net.ssl.SSLException) return R.string.nas_certificate;
        return e instanceof java.net.SocketException || e instanceof java.net.SocketTimeoutException ? R.string.nas_unreachable : R.string.nas_unreadable;
    }

    // ------------------------------------------------------------------ album covers
    static boolean isCover(String url) { return url.startsWith(COVER); }

    /** Img asks for these like for any other picture; only the paired NAS is ever contacted. */
    static void saveCover(String url, java.io.File file, java.io.File part) throws Exception {
        NasTransport nas = client(Img.appContext);
        String[] p = url.substring(COVER.length()).split("/");
        if (nas == null || p.length != 2 || !p[0].equals(nas.serverId)) throw new IOException("Another NAS");
        java.nio.file.Files.write(part.toPath(), nas.cover(p[1]));
        if (!part.renameTo(file)) throw new IOException("Cover not saved");
    }
}
