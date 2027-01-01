package com.oneuibook.prism;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.SystemClock;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Remote playback state + commands through Spotify Connect (Web API player endpoints). */
final class Player {
    private Player() {}

    static final class Track {
        String id, uri, name, artist, album, albumUri, artistUri, art, artSmall;
        long duration;
        /** On-device songs only: track number within the album (0 = none), disc, and when it was added. */
        int trackNo, disc;
        /** Merged multi-disc album: the album name without "Disc N" (null for ordinary albums). */
        String albumGroup;
        long added;
        long albumId = -1;
        String folder;
        /** On-device songs only, for the rules of smart playlists: "" / 0 when the file does not say. */
        String genre = "";
        int year;
        boolean lossless;
        /** Bytes of the file, on-device songs only. */
        long size;
        boolean explicit;

        static Track from(JSONObject t) {
            if (t == null) return null;
            Track r = new Track();
            r.id = t.optString("id");
            r.uri = t.optString("uri");
            r.name = t.optString("name");
            r.artist = Spotify.artists(t);
            JSONObject al = t.optJSONObject("album");
            if (al == null && t.optJSONObject("show") != null) al = t.optJSONObject("show");
            r.album = al == null ? "" : al.optString("name");
            r.albumUri = al == null ? null : al.optString("uri", null);
            JSONArray ar = t.optJSONArray("artists");
            r.artistUri = ar != null && ar.length() > 0 ? ar.optJSONObject(0).optString("uri", null) : null;
            r.art = Spotify.image(al != null ? al : t, 600);
            r.artSmall = Spotify.image(al != null ? al : t, 120);
            r.duration = t.optLong("duration_ms", 0);
            return r;
        }
    }

    static final class OverrideTarget {
        String peerId, peerName, platform, host, acctTag, source;
        int port;
    }

    static Track track;
    static OverrideTarget overrideRemote;
    static volatile boolean overrideHandedOff;
    private static long lastSnapshotPushMs;
    private static String lastSnapshotKey = "";
    private static String lastRecapSpKey = "";
    private static long lastRecapSpMs;
    static boolean playing, shuffle, liked, hasDevice;
    static boolean restoredPending;
    static int lastTrackDir;
    static long lastTrackDirMs;
    static boolean adPlaying, adSkippable;
    static int adRemainSec;
    static String repeat = "off";
    static long progress, stamp;
    static String deviceName, deviceType, deviceId;
    static int volume = -1;

    static Activity activity;
    static final List<Runnable> listeners = new ArrayList<>();
    static final List<Runnable> trackListeners = new ArrayList<>();
    private static boolean polling, fast;
    private static long lastCommand, lastRepeatFix, lastRepeatCmdMs;
    static long lastUserSkipMs;
    private static String repeatFixTrackId = "";
    private static int repeatFixAttempts;

    private static final Runnable POLL = new Runnable() {
        @Override public void run() {
            if (!polling) return;
            // In-app SpotifyWeb SDK pushes real-time track/position/pause/shuffle/repeat with 0 Web API calls!
            // Keep background polling ultra-light (90s in-app, 15-22s remote) and NEVER poll during 429 cooldown.
            if (!Spotify.isRateLimited()) {
                boolean sdkHasState = SpotifyWeb.active() && track != null;
                if (!sdkHasState || SystemClock.elapsedRealtime() - lastRefresh >= 85000) refresh();
            }
            long nextDelay = (SpotifyWeb.active() && track != null) ? 90000 : (fast ? 15000 : 22000);
            Spotify.MAIN.postDelayed(this, nextDelay);
        }
    };

    static void start(Activity a) {
        activity = a;
        if (!local()) repeat = wantedRepeat();
        if (polling) return;
        polling = true;
        Spotify.MAIN.post(POLL);
    }

    static void stop() {
        polling = false;
        Spotify.MAIN.removeCallbacks(POLL);
    }

    static void setFast(boolean f) { fast = f; }

    /** How fast the song's own clock runs: only music on this device can be sped up or slowed down. */
    static float speed() { return overrideRemote == null && LocalMusic.speed != 1f && LocalMusic.speedAvailable() ? LocalMusic.speed : 1f; }

    static long position() {
        long p = playing ? progress + (long) ((SystemClock.elapsedRealtime() - stamp) * speed()) : progress;
        if (track != null && track.duration > 0) p = Math.min(p, track.duration);
        return Math.max(0, p);
    }

    /** B1A1: a song was asked for and hasn't started yet (cover spinner). Cleared once it plays or after 20 s. */
    private static long loadingSince;
    private static long loadingProgress, loadingStamp;
    private static String loadingTrack;
    static void beginLoading() {
        loadingHeld = false;
        loadingSince = SystemClock.elapsedRealtime();
        loadingProgress = progress;
        loadingStamp = stamp;
        loadingTrack = track == null ? null : track.id;
        for (Runnable r : new ArrayList<>(listeners)) r.run();
    }
    /** Engines that know exactly when sound starts (YouTube Music) hold the spinner until {@link #endLoading()}. */
    private static boolean loadingHeld;
    static void holdLoading() {
        beginLoading();
        loadingHeld = true;
    }
    static void endLoading() {
        if (loadingSince == 0) return;
        loadingSince = 0;
        loadingHeld = false;
        for (Runnable r : new ArrayList<>(listeners)) r.run();
    }
    static boolean loading() {
        if (loadingSince == 0) return false;
        if (loadingHeld) {
            if (SystemClock.elapsedRealtime() - loadingSince > 20_000L) { loadingSince = 0; loadingHeld = false; return false; }
            return true;
        }
        long age = SystemClock.elapsedRealtime() - loadingSince;
        // done once the player reports playing with a fresh position (a new report after the request) for the song
        boolean fresh = stamp != loadingStamp || progress != loadingProgress;
        boolean changed = track != null && !java.util.Objects.equals(track.id, loadingTrack);
        if (age > 20_000L || (age > 350L && playing && fresh && (changed || age > 1500L))) { loadingSince = 0; return false; }
        return true;
    }

    static void notifyAll0() {
        if (loadingSince != 0) loading();
        for (Runnable r : new ArrayList<>(listeners)) r.run();
        android.content.Context ctx = activity != null ? activity : LocalMusic.app;
        if (ctx != null) PrismWidget.refreshThrottled(ctx);
        MainActivity.playbackChanged();
        if (playing && track != null && !local() && !ytm() && !tidal() && overrideRemote == null && ctx != null) {
            String spKey = track.id != null && !track.id.isEmpty() ? track.id : (track.name == null ? "" : track.name);
            long nowMs = SystemClock.elapsedRealtime();
            if (!spKey.isEmpty() && (!spKey.equals(lastRecapSpKey) || nowMs - lastRecapSpMs > 60_000L && position() < 15_000L)) {   // B1E2: only a new start is another play
                lastRecapSpKey = spKey;
                lastRecapSpMs = nowMs;
                Recap.recordPlay(ctx, track);
            }
        }
        pushOverrideSnapshot();
        if (ctx != null && track != null && overrideRemote == null && !restoredPending) SessionState.saveSoon(ctx);
    }

    static void clearOverrideRemote() {
        overrideHandedOff = false;
        if (overrideRemote != null) {
            overrideRemote = null;
            notifyAll0();
        }
    }

    private static JSONObject trackToOverrideJson(Track t) {
        if (t == null) return null;
        try {
            boolean isY = YouTubeMusic.isYtm(t);
            boolean isT = Tidal.isTidal(t);
            boolean isL = LocalMusic.isLocal(t);
            String src = isY ? "ytm" : (isT ? "tidal" : (isL ? "local" : "spotify"));
            String raw = isY ? YouTubeMusic.videoIdOf(t.uri != null && t.uri.startsWith("ytm:") ? t.uri : t.id)
                    : (isT ? Tidal.trackIdOf(t.uri != null && t.uri.startsWith("tidal:") ? t.uri : t.id)
                    : (isL ? (t.id != null && !t.id.isEmpty() ? t.id : (t.uri == null ? "" : t.uri))
                    : (t.id == null ? "" : t.id.replaceFirst("^sp:", ""))));
            String uri = t.uri != null && !t.uri.isEmpty() ? t.uri
                    : (isY ? ("ytm:" + raw) : (isT ? ("tidal:track:" + raw) : (isL ? raw : ("spotify:track:" + raw))));
            JSONObject obj = describeTrack(isY, raw, isT, uri, src, t, isL);
            addLocalTrackFields(isL, t, obj, raw);
            return obj;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static JSONObject describeTrack(boolean isY, String raw, boolean isT, String uri, String src, Player.Track track, boolean isL) throws org.json.JSONException {
        JSONObject obj = new JSONObject()
                .put("id", isY ? ("ytm:" + raw) : (isT ? ("tidal:" + raw) : raw))
                .put("rawId", raw)
                .put("uri", uri)
                .put("source", src)
                .put("title", track.name == null ? "" : track.name)
                .put("name", track.name == null ? "" : track.name)
                .put("artist", track.artist == null ? "" : track.artist)
                .put("album", track.album == null ? "" : track.album)
                .put("art", isL ? "" : (track.art == null ? (track.artSmall == null ? "" : track.artSmall) : track.art))
                .put("duration", track.duration);
        return obj;
    }

    private static void addLocalTrackFields(boolean isL, Player.Track track, JSONObject obj, String raw) throws org.json.JSONException {
        if (isL) {
            LocalShare.TrackRef existing = LocalShare.getRef(track);
            if (existing != null) {
                obj.put("originDeviceId", existing.originDeviceId);
                obj.put("originTrackId", existing.originTrackId);
                if (existing.fileSize > 0) obj.put("fileSize", existing.fileSize);
            } else {
                obj.put("originDeviceId", OverrideService.myDeviceId());
                obj.put("originTrackId", raw);
                long fsz = LocalShare.probeFileSize(LocalMusic.app, track);
                if (fsz > 0) obj.put("fileSize", fsz);
            }
        }
    }

    private static Track trackFromOverrideJson(JSONObject json, String fallbackSource, JSONObject shareMeta,
            String senderHost, int senderPort, String senderTag, String senderId, String senderName) {
        if (json == null) return null;
        String src = json.optString("source", fallbackSource == null ? "" : fallbackSource);
        boolean isY = "ytm".equals(src);
        boolean isT = "tidal".equals(src);
        boolean isL = "local".equals(src);
        String raw = json.optString("rawId", "");
        if (raw.isEmpty()) {
            String oid = json.optString("id", json.optString("uri", ""));
            raw = isY ? YouTubeMusic.videoIdOf(oid)
                    : (isT ? Tidal.trackIdOf(oid)
                    : (isL ? oid : oid.replaceFirst("^spotify:track:", "").replaceFirst("^sp:", "")));
        }
        if (raw.isEmpty()) return null;
        if (isL) {
            return sharedLocalTrack(json, raw, shareMeta, senderHost, senderPort, senderId, senderName, senderTag);
        }
        return streamedTrack(isY, raw, isT, json);
    }

    private static Player.Track sharedLocalTrack(JSONObject json, String raw, JSONObject shareMeta, String senderHost, int senderPort,
            String senderId, String senderName, String senderTag) {
        // Smart origin return: if this local track belongs to THIS device, play directly from local storage!
        String origDev = json.optString("originDeviceId", "");
        String origTid = json.optString("originTrackId", raw);
        Track own = LocalShare.findOwnLocalTrack(origDev, origTid);
        if (own != null) return own;
        String tok = shareMeta != null ? shareMeta.optString("token", "") : "";
        String host = (shareMeta != null && !shareMeta.optString("host", "").isEmpty()) ? shareMeta.optString("host", "") : senderHost;
        int port = (shareMeta != null && shareMeta.optInt("port", 0) > 0) ? shareMeta.optInt("port", 0) : senderPort;
        String pid = (shareMeta != null && !shareMeta.optString("peerId", "").isEmpty()) ? shareMeta.optString("peerId", "") : senderId;
        String pname = (shareMeta != null && !shareMeta.optString("peerName", "").isEmpty()) ? shareMeta.optString("peerName", "") : senderName;
        if (tok.isEmpty() || host == null || host.isEmpty()) return null;
        Track r = new Track();
        r.uri = LocalShare.sharedUri(pid, raw);
        r.id = r.uri;
        String nm = json.optString("name", json.optString("title", ""));
        r.name = nm.isEmpty() ? "Track" : nm;
        r.artist = json.optString("artist", "");
        r.album = json.optString("album", "");
        r.art = "";
        r.artSmall = "";
        r.duration = json.optLong("duration", 0L);
        LocalShare.TrackRef ref = new LocalShare.TrackRef();
        ref.peerId = pid == null ? "" : pid;
        ref.peerName = pname == null || pname.isEmpty() ? "Prism" : pname;
        ref.host = host;
        ref.port = port > 0 ? port : OverrideService.DEFAULT_TCP_PORT;
        ref.acctTag = senderTag == null ? "" : senderTag;
        ref.shareToken = tok;
        ref.remoteTrackId = raw;
        ref.originDeviceId = origDev.isEmpty() ? ref.peerId : origDev;
        ref.originTrackId = origTid;
        long fsz = json.optLong("fileSize", -1L);
        if (fsz > 0) ref.fileSize = fsz;
        LocalShare.putRef(r.uri, ref);
        return r;
    }

    private static Player.Track streamedTrack(boolean isY, String raw, boolean isT, JSONObject json) {
        Track r = new Track();
        r.id = isY ? ("ytm:" + raw) : (isT ? ("tidal:" + raw) : raw);
        r.uri = json.optString("uri", "");
        if (r.uri.isEmpty()) r.uri = isY ? ("ytm:" + raw) : (isT ? ("tidal:track:" + raw) : ("spotify:track:" + raw));
        String nm = json.optString("name", json.optString("title", ""));
        r.name = nm.isEmpty() ? "Track" : nm;
        r.artist = json.optString("artist", "");
        r.album = json.optString("album", "");
        r.art = OverrideService.sanitizeRemoteArtUrl(json.optString("art", ""));
        r.artSmall = r.art;
        r.duration = YouTubeMusic.storedLength(r.uri, json.optLong("duration", 0L));   // an older version may send its placeholder
        return r;
    }

    /** The player tells how long the song is; one that began without a length is counted from now on. */
    static void learnLength(Track t, long ms) {
        boolean unknown = t.duration <= 0;
        t.duration = ms;
        if (unknown) Recap.lengthKnown(LocalMusic.app != null ? LocalMusic.app : Img.appContext, t);
    }

    /** Everything lined up now, whichever service plays it. */
    static List<Track> wholeQueue() {
        return UnifiedPlaylist.isActive() ? UnifiedPlaylist.fullQueue() : new ArrayList<>(snapshotQueueList());
    }

    private static List<Track> snapshotQueueList() {
        if (ytm()) return YouTubeMusic.queue;
        if (tidal()) return Tidal.queue;
        if (local()) return LocalMusic.queue;
        return activeQueue;
    }

    private static String activeOverrideSource() {
        if (ytm()) return "ytm";
        if (tidal()) return "tidal";
        if (local()) return "local";
        return "spotify";
    }

    /** Attaches Music Share metadata (ephemeral allowlist token + host info) when handing off Local tracks. */
    private static JSONObject buildLocalShareMeta(List<Track> srcQ, Track current) {
        try {
            // If we are currently streaming someone else's Local Music Share, forward their host details directly!
            LocalShare.TrackRef existing = LocalShare.getRef(current);
            if (existing != null) {
                return new JSONObject()
                        .put("token", existing.shareToken)
                        .put("peerId", existing.peerId)
                        .put("peerName", existing.peerName)
                        .put("host", existing.host)
                        .put("port", existing.port);
            }
            List<Track> winTracks = new ArrayList<>();
            if (srcQ != null && !srcQ.isEmpty()) {
                int idx = srcQ.indexOf(current);
                if (idx < 0 && current != null && current.id != null) {
                    for (int i = 0; i < srcQ.size(); i++) {
                        if (srcQ.get(i) != null && current.id.equals(srcQ.get(i).id)) { idx = i; break; }
                    }
                }
                int start = Math.max(0, (idx < 0 ? 0 : idx) - 5);
                int end = Math.min(srcQ.size(), start + 30);
                for (int i = start; i < end; i++) winTracks.add(srcQ.get(i));
            }
            if (winTracks.isEmpty() && current != null) winTracks.add(current);
            String tok = LocalShare.registerSession(winTracks);
            return new JSONObject()
                    .put("token", tok)
                    .put("peerId", OverrideService.myDeviceId())
                    .put("peerName", OverrideService.myDeviceName())
                    .put("port", OverrideService.currentTcpPort());
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** Builds a 30-track Override queue window centered on the currently playing track so index >= 30 never breaks. */
    static int buildOverrideWindow(List<Track> srcQ, Track current, JSONArray outArr) {
        if (current == null || outArr == null) return 0;
        int matchIdx = -1;
        if (srcQ != null) {
            for (int i = 0; i < srcQ.size(); i++) {
                Track x = srcQ.get(i);
                if (x == current || (x != null && current.id != null && !current.id.isEmpty() && current.id.equals(x.id))) {
                    matchIdx = i;
                    break;
                }
            }
        }
        if (matchIdx < 0) {
            JSONObject to = trackToOverrideJson(current);
            if (to != null) outArr.put(to);
            return 0;
        }
        int start = Math.max(0, matchIdx - 5);
        int end = Math.min(srcQ.size(), start + 30);
        int relIdx = 0;
        for (int i = start; i < end; i++) {
            JSONObject xo = trackToOverrideJson(srcQ.get(i));
            if (xo != null) {
                if (i == matchIdx) relIdx = outArr.length();
                outArr.put(xo);
            }
        }
        if (outArr.length() == 0) {
            JSONObject to = trackToOverrideJson(current);
            if (to != null) outArr.put(to);
            return 0;
        }
        return relIdx;
    }

    /** What this device is playing right now in wire form, or null when there is nothing to hand over. */
    static JSONObject currentOverrideSnapshot() {
        if (track == null || overrideRemote != null) return null;
        try {
            String src = activeOverrideSource();
            List<Track> srcQ = snapshotQueueList();
            JSONArray qArr = new JSONArray();
            int curIdx = buildOverrideWindow(srcQ, track, qArr);
            JSONObject snap = new JSONObject()
                    .put("source", src)
                    .put("track", trackToOverrideJson(track))
                    .put("queue", qArr)
                    .put("queueIndex", curIdx)
                    .put("positionMs", position())
                    .put("playing", playingLocally());
            if ("local".equals(src)) {
                JSONObject sm = buildLocalShareMeta(srcQ, track);
                if (sm != null) snap.put("share", sm);
            }
            return snap;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Another device took the song over: stop here and show where it went. */
    static void onPulledAway(String pullerName) {
        if (track == null) return;
        MainActivity act = MainActivity.activeInstance;
        String art = track.art;
        stopLocalForOverride();
        if (act != null && MainActivity.isForeground && act.overrideFx != null) {
            String n = DeviceNames.resolve(act, pullerName, "");
            act.overrideFx.showSend(n.isEmpty() ? pullerName : n, art);
        }
        finishOverrideSenderIdle(act);
    }

    private static void pushOverrideSnapshot() {
        if (track == null) {
            // nothing streamable here any more: stop advertising the previous song to the other devices
            if (!"-".equals(lastSnapshotKey)) {
                lastSnapshotKey = "-";
                try { OverrideService.updateSnapshot(new JSONObject()); } catch (Throwable ignored) {}
            }
            return;
        }
        String src = activeOverrideSource();
        boolean localPl = playingLocally();
        String key = (track.id == null ? "" : track.id) + "|" + (localPl ? "1" : "0");
        long now = SystemClock.elapsedRealtime();
        if (key.equals(lastSnapshotKey) && now - lastSnapshotPushMs < 1800L) return;
        lastSnapshotKey = key;
        lastSnapshotPushMs = now;
        try {
            JSONArray qArr = new JSONArray();
            int curIdx = buildOverrideWindow(snapshotQueueList(), track, qArr);
            JSONObject snap = new JSONObject()
                    .put("source", src)
                    .put("track", trackToOverrideJson(track))
                    .put("queue", qArr)
                    .put("queueIndex", curIdx)
                    .put("positionMs", position())
                    .put("playing", localPl);
            OverrideService.updateSnapshot(snap);
        } catch (Throwable ignored) {}
    }

    static void stopLocalForOverride() {
        if (track == null) return;
        playing = false;
        if (local()) { LocalMusic.stopForOther(); }
        else if (ytm()) { YouTubeMusic.stopForOther(); }
        else if (tidal()) { Tidal.stopForOther(); }
        else if (SpotifyWeb.web != null) {
            // Only pause the in-app Web SDK; never issue global /me/player/pause which can halt the receiver!
            SpotifyWeb.pause();
        }
    }

    /** After an Override handoff finishes animating, clear sender playback state & hide bar/player cleanly. */
    static void finishOverrideSenderIdle(MainActivity act) {
        overrideHandedOff = true;
        overrideRemote = null;
        stopLocalForOverride();
        track = null;
        playing = false;
        progress = 0;
        hasDevice = false;
        activeQueue.clear();
        try { LocalMusic.PlaybackService.stopNow(); } catch (Throwable ignored) {}
        notifyAll0();
        if (act != null && act.np != null && act.np.isOpen()) act.np.close();
    }

    static void pauseLocalPlaybackOnly() {
        stopLocalForOverride();
        optimistic();
    }

    private static String pendingOvPeerId;
    private static String pendingOvTrackId;
    private static long pendingOvUntilMs;

    static void clearPendingOverride() {
        pendingOvPeerId = null;
        pendingOvTrackId = null;
        pendingOvUntilMs = 0L;
    }

    static void onOverridePeersUpdated(MainActivity act, List<OverrideService.Peer> peers) {
        if (pendingOvPeerId == null || peers == null || track == null) return;
        if (System.currentTimeMillis() > pendingOvUntilMs || pendingOvTrackId == null || !pendingOvTrackId.equals(track.id)) {
            clearPendingOverride();
            return;
        }
        for (OverrideService.Peer pr : peers) {
            if (pr != null && pr.online && pendingOvPeerId.equals(pr.id)) {
                clearPendingOverride();
                sendOverride(pr, act, null);
                break;
            }
        }
    }

    static void sendOverride(OverrideService.Peer peer, MainActivity act, Runnable onSentUi) {
        if (peer == null || track == null) {
            toast(R.string.override_failed);
            return;
        }
        String src = activeOverrideSource();
        try {
            List<Track> srcQ = snapshotQueueList();
            JSONArray qArr = new JSONArray();
            int curIdx = buildOverrideWindow(srcQ, track, qArr);
            final String artUrl = track.art;
            final String tidSnapshot = track.id;
            final boolean wasOffline = !peer.online;
            final String dispName = DeviceNames.resolve(act != null ? act : LocalMusic.app, peer.name, "");
            final String peerLabel = dispName.isEmpty() ? (peer.name == null ? "Prism" : peer.name) : dispName;
            JSONObject payload = new JSONObject()
                    .put("cmd", "override")
                    .put("source", src)
                    .put("track", trackToOverrideJson(track))
                    .put("queue", qArr)
                    .put("queueIndex", curIdx)
                    .put("positionMs", position())
                    .put("playing", true);
            if ("local".equals(src)) {
                JSONObject sm = buildLocalShareMeta(srcQ, track);
                if (sm == null) { toast(R.string.override_failed); return; }
                payload.put("share", sm);
            }
            deliverOverride(peer, payload, wasOffline, tidSnapshot, act, peerLabel, onSentUi, artUrl);
        } catch (Throwable ignored) {
            toast(R.string.override_failed);
        }
    }

    private static void deliverOverride(OverrideService.Peer peer, JSONObject payload, boolean wasOffline, String tidSnapshot,
            MainActivity act, String peerLabel, Runnable onSentUi, String artUrl) {
        OverrideService.sendPayload(peer.id, peer.host, peer.port, peer.acctTag, payload, (ok, resp, err) -> {
            if (!ok) {
                if (wasOffline && peer.id != null && !peer.id.isEmpty()) {
                    pendingOvPeerId = peer.id;
                    pendingOvTrackId = tidSnapshot;
                    pendingOvUntilMs = System.currentTimeMillis() + 30_000L;
                    OverrideService.probe();
                    if (act != null) Toast.makeText(act, act.getString(R.string.override_offline_waiting, peerLabel), Toast.LENGTH_LONG).show();
                    else toast(R.string.override_failed);
                } else {
                    toast(R.string.override_failed);
                }
                return;
            }
            clearPendingOverride();
            String targetName = resp != null ? resp.optString("deviceName", peer.name) : peer.name;
            stopLocalForOverride();
            if (onSentUi != null) {
                onSentUi.run();
            } else {
                if (act != null && act.overrideFx != null) act.overrideFx.showSend(targetName, artUrl);
                finishOverrideSenderIdle(act);
            }
        });
    }

    static void sendOverrideControl(String action, long arg) {
        final OverrideTarget tgt = overrideRemote;
        if (tgt == null) return;
        try {
            JSONObject payload = new JSONObject()
                    .put("cmd", "control")
                    .put("action", action)
                    .put("arg", arg);
            OverrideService.sendPayload(tgt.peerId, tgt.host, tgt.port, tgt.acctTag, payload, null);
        } catch (Throwable ignored) {}
    }

    static void reclaimOverride(MainActivity act) {
        final OverrideTarget tgt = overrideRemote;
        if (tgt == null) return;
        try {
            JSONObject payload = new JSONObject().put("cmd", "control").put("action", "reclaim");
            OverrideService.sendPayload(tgt.peerId, tgt.host, tgt.port, tgt.acctTag, payload, (ok, resp, err) -> {
                String fromName = tgt.peerName;
                overrideRemote = null;
                notifyAll0();
                if (ok && resp != null && resp.optJSONObject("track") != null) {
                    try { resp.put("senderName", fromName).put("playing", true).put("rxMs", System.currentTimeMillis()); } catch (Throwable ignored) {}
                    handleIncomingOverride(act, resp);
                    toast(R.string.override_reclaimed);
                } else {
                    toggle();
                }
            });
        } catch (Throwable ignored) {
            overrideRemote = null;
            notifyAll0();
        }
    }

    static void handleIncomingOverride(MainActivity act, JSONObject msg) {
        handleIncomingOverride(act, act, msg, true);
    }

    static void handleIncomingOverrideBackground(android.content.Context ctx, JSONObject msg) {
        handleIncomingOverride(MainActivity.activeInstance, ctx, msg, MainActivity.activeInstance != null && MainActivity.isForeground);
    }

    private static final java.util.LinkedHashMap<String, Boolean> HANDLED_OVERRIDES = new java.util.LinkedHashMap<>();
    /** While this is in the future, a handoff that cannot reach the in-app player must not start music elsewhere. */
    private static long overrideStartGuardUntil;

    static void handleIncomingOverride(MainActivity act, android.content.Context ctx, JSONObject msg, boolean popUpAnim) {
        if (msg == null) return;
        // the same handoff reaches here from the socket, the launch intent and onResume: play it once
        String nonce = msg.optString("nonce", "");
        if (isRepeatedOverride(nonce, popUpAnim, act, msg)) return;
        android.content.Context app = act != null ? act.getApplicationContext() : (ctx != null ? ctx.getApplicationContext() : LocalMusic.app);
        if (app != null) adoptContext(app);
        String src = msg.optString("source");
        if (!"spotify".equals(src) && !"ytm".equals(src) && !"tidal".equals(src) && !"local".equals(src)) return;
        JSONObject shareMeta = msg.optJSONObject("share");
        String senderHost = msg.optString("senderHost", "");
        int senderPort = msg.optInt("senderPort", OverrideService.DEFAULT_TCP_PORT);
        String senderTag = msg.optString("acctTag", "");
        String senderId = msg.optString("senderId", "");
        String rawSenderForRef = msg.optString("senderName", "Prism");
        Track incoming = trackFromOverrideJson(msg.optJSONObject("track"), src, shareMeta, senderHost, senderPort, senderTag, senderId, rawSenderForRef);
        if (incoming == null) return;
        overrideHandedOff = false;
        overrideRemote = null;

        List<Track> qList = new ArrayList<>();
        JSONArray qa = msg.optJSONArray("queue");
        readIncomingQueue(qa, src, shareMeta, senderHost, senderPort, senderTag, senderId, rawSenderForRef, qList);
        if (qList.isEmpty()) qList.add(incoming);
        int idx = Math.max(0, Math.min(qList.size() - 1, msg.optInt("queueIndex", 0)));
        Track chosen = qList.get(idx);
        idx = putIncomingInPlace(isSameTrack(incoming, chosen), qList, incoming, idx);
        final long seekMs = Math.max(0L, msg.optLong("positionMs", 0L));
        String rawSender = msg.optString("senderName", "Prism");
        String senderName = DeviceNames.resolve(app, rawSender, "");
        if (senderName.isEmpty()) senderName = rawSender;
        int senderIcon = AudioInfo.connectDeviceIcon(senderName, msg.optString("senderPlatform", ""), msg.optString("ff", ""));

        playIncoming(src, qList, idx, msg, seekMs, app, senderName, senderId, act, incoming);
        if (!msg.optBoolean("playing", true)) {
            Spotify.MAIN.postDelayed(() -> { if (playing) toggle(); }, 450L);
        }
        showArrival(popUpAnim, act, senderName, senderIcon, incoming);
    }

    private static void showArrival(boolean popUpAnim, MainActivity act, String senderName, int senderIcon, Track incoming) {
        if (act != null) RemoteNowBar.cancel(act);
        if (act != null && act.overrideFx != null && act.overrideFx.getVisibility() == android.view.View.VISIBLE) {
            act.overrideFx.finishPull(true);
        }
        if (popUpAnim && act != null && act.np != null) {
            act.np.openFromOverrideReceive(senderName, senderIcon);
        } else if (act != null && act.overrideFx != null) {
            act.overrideFx.showReceive(senderName, incoming.art);
        }
    }

    /** An override can start the app from the background: make sure the services know their context. */
    static void adoptContext(android.content.Context app) {
        LocalMusic.app = app;
        YouTubeMusic.app = app;
        if (Spotify.prefs == null) Spotify.init(MainActivity.prefs(app));
        if (Tidal.prefs == null) Tidal.init(app, MainActivity.prefs(app));
    }

    private static boolean isSameTrack(Track incoming, Track chosen) {
        return chosen != null
                && ((incoming.id != null && !incoming.id.isEmpty() && incoming.id.equals(chosen.id))
                || (incoming.uri != null && !incoming.uri.isEmpty() && incoming.uri.equals(chosen.uri)));
    }

    private static void readIncomingQueue(JSONArray qa, String src, JSONObject shareMeta, String senderHost, int senderPort,
            String senderTag, String senderId, String rawSenderForRef, List<Player.Track> qList) {
        if (qa != null) {
            for (int i = 0; i < qa.length(); i++) {
                Track qt = trackFromOverrideJson(qa.optJSONObject(i), src, shareMeta, senderHost, senderPort, senderTag, senderId, rawSenderForRef);
                if (qt != null) qList.add(qt);
            }
        }
    }

    private static boolean isRepeatedOverride(String nonce, boolean popUpAnim, MainActivity act, JSONObject msg) {
        if (!nonce.isEmpty()) {
            Boolean shown = HANDLED_OVERRIDES.get(nonce);
            if (shown != null) {
                if (!shown && popUpAnim && act != null && act.np != null && track != null) {
                    HANDLED_OVERRIDES.put(nonce, true);
                    RemoteNowBar.cancel(act);
                    if (act.overrideFx != null && act.overrideFx.getVisibility() == android.view.View.VISIBLE) {
                        act.overrideFx.finishPull(true);
                    }
                    if (ytm() && YouTubeMusic.web != null) {
                        YouTubeMusic.attachWeb(act, act.root);
                    }
                    String who = DeviceNames.resolve(act, msg.optString("senderName", "Prism"), "");
                    if (who.isEmpty()) who = msg.optString("senderName", "Prism");
                    act.np.openFromOverrideReceive(who, AudioInfo.connectDeviceIcon(who, msg.optString("senderPlatform", ""), msg.optString("ff", "")));
                }
                return true;
            }
            HANDLED_OVERRIDES.put(nonce, popUpAnim && act != null && act.np != null);
            if (HANDLED_OVERRIDES.size() > 32) HANDLED_OVERRIDES.remove(HANDLED_OVERRIDES.keySet().iterator().next());
        }
        return false;
    }

    private static int putIncomingInPlace(boolean sameAsIncoming, List<Player.Track> qList, Player.Track incoming, int idx) {
        if (!sameAsIncoming) {
            int found = -1;
            for (int i = 0; i < qList.size(); i++) {
                Track qt = qList.get(i);
                if (qt != null && ((incoming.id != null && incoming.id.equals(qt.id))
                        || (incoming.uri != null && incoming.uri.equals(qt.uri)))) {
                    found = i;
                    break;
                }
            }
            if (found >= 0) {
                idx = found;
            } else {
                qList.add(0, incoming);
                idx = 0;
            }
        }
        return idx;
    }

    private static void playIncoming(String src, List<Player.Track> qList, int idx, JSONObject msg, long seekMs,
            android.content.Context app, String senderName, String senderId, MainActivity act, Player.Track incoming) {
        if ("ytm".equals(src)) {
            YouTubeMusic.wakeForBackground();
            YouTubeMusic.play(qList, idx, null, "YouTube Music", handoffPosition(msg, seekMs));
        } else if ("tidal".equals(src)) {
            TidalWeb.wakeForBackground();
            Tidal.play(qList, idx, null, "TIDAL", handoffPosition(msg, seekMs));
        } else if ("local".equals(src)) {
            String shareTitle = app != null ? app.getString(R.string.local_share_badge, senderName) : ("Music Share · " + senderName);
            LocalMusic.play(qList, idx, "lshare:" + senderId, shareTitle, handoffPosition(msg, seekMs));
            if (app != null) LocalMusic.PlaybackService.claimControl(app);
        } else {
            playIncomingSpotify(app, act, qList, idx, incoming, msg, seekMs);
        }
    }

    private static void playIncomingSpotify(android.content.Context app, MainActivity act, List<Player.Track> qList, int idx,
            Player.Track incoming, JSONObject msg, long seekMs) {
        if (app != null && (SpotifyWeb.web == null || SpotifyWeb.failed)) {
            SpotifyWeb.start(act != null ? act : app, act != null ? act.root : null);
        }
        SpotifyWeb.wakeForBackground();
        SpotifyWeb.forceActivate();
        setActiveQueue(qList);
        List<String> uris = new ArrayList<>();
        int uriIdx = 0;
        for (int i = 0; i < qList.size(); i++) {
            Track qt = qList.get(i);
            if (qt != null && qt.uri != null && !qt.uri.isEmpty()) {
                if (i == idx) uriIdx = uris.size();
                uris.add(qt.uri);
            }
        }
        if (uris.isEmpty() && incoming.uri != null && !incoming.uri.isEmpty()) {
            uris.add(incoming.uri);
            uriIdx = 0;
        }
        if (!uris.isEmpty()) {
            final List<String> finalUris = uris;
            final int finalUriIdx = uriIdx;
            overrideStartGuardUntil = SystemClock.elapsedRealtime() + 40_000L;
            Runnable begin = () -> {
                playUris(finalUris, finalUriIdx, incoming, handoffPosition(msg, seekMs));
                if (app != null) LocalMusic.PlaybackService.claimControl(app);
            };
            SpotifyWeb.whenReady(14_000L, begin, begin);
        }
        if (app != null) LocalMusic.PlaybackService.claimControl(app);
    }

    /** The sender's position plus the time that has passed here since the handoff arrived. */
    private static long handoffPosition(JSONObject msg, long sentMs) {
        long rx = msg.optLong("rxMs", 0L);
        if (rx <= 0L || !msg.optBoolean("playing", true)) return sentMs;
        return sentMs + Math.max(0L, Math.min(20_000L, System.currentTimeMillis() - rx));
    }

    static void handlePullRequest(android.content.Context ctx, JSONObject msg) {
        if (msg == null || track == null) return;
        String host = msg.optString("senderHost", "");
        String tag = msg.optString("acctTag", "");
        if (host.isEmpty() || tag.isEmpty()) return;
        OverrideService.Peer req = new OverrideService.Peer();
        req.id = msg.optString("senderId", "");
        req.name = DeviceNames.resolve(ctx, msg.optString("senderName", "Prism"), "");
        if (req.name.isEmpty()) req.name = msg.optString("senderName", "Prism");
        req.platform = msg.optString("senderPlatform", "windows");
        req.formFactor = msg.optString("ff", "");
        req.host = host;
        req.port = msg.optInt("senderPort", OverrideService.DEFAULT_TCP_PORT);
        req.acctTag = tag;
        req.hosts.add(host);
        JSONArray ips = msg.optJSONArray("ips");
        if (ips != null) {
            for (int i = 0; i < ips.length(); i++) {
                String ip = ips.optString(i, "");
                if (!ip.isEmpty() && !ip.startsWith("127.") && !req.hosts.contains(ip)) req.hosts.add(ip);
            }
        }
        MainActivity act = MainActivity.activeInstance;
        sendOverride(req, act, () -> finishOverrideSenderIdle(act));
    }

    static void handleRemoteControlBackground(android.content.Context ctx, JSONObject msg) {
        if (ctx != null && Spotify.prefs == null) Spotify.init(MainActivity.prefs(ctx));
        handleRemoteControl(MainActivity.activeInstance, msg);
    }

    static void handleRemoteControl(MainActivity act, JSONObject msg) {
        if (msg == null) return;
        String actName = msg.optString("action");
        if ("pause".equals(actName)) { if (playing) toggle(); }
        else if ("play".equals(actName)) { if (!playing) toggle(); }
        else if ("toggle".equals(actName)) toggle();
        else if ("next".equals(actName)) next();
        else if ("prev".equals(actName)) prev();
        else if ("seek".equals(actName)) seek(msg.optLong("arg", 0L));
        else if ("reclaim".equals(actName)) {
            if (playing) pauseLocalPlaybackOnly();
            if (act != null) Toast.makeText(act, msg.optString("senderName", "Prism") + " -> " + act.getString(R.string.override_reclaimed), Toast.LENGTH_SHORT).show();
        }
    }

    static boolean local() { return LocalMusic.isLocal(track); }
    static boolean ytm() { return YouTubeMusic.isYtm(track); }
    static boolean tidal() { return Tidal.isTidal(track); }

    /** Formatted live label while a YouTube Music ad is playing (empty during normal music playback). */
    static String adStatusText(android.content.Context c) {
        if (!adPlaying || !ytm() || c == null) return "";
        if (adSkippable) {
            return adRemainSec > 0
                    ? c.getString(R.string.ytm_ad_skip_time, Ui.time(adRemainSec * 1000L))
                    : c.getString(R.string.ytm_ad_skip);
        }
        return adRemainSec > 0
                ? c.getString(R.string.ytm_ad_playing_time, Ui.time(adRemainSec * 1000L))
                : c.getString(R.string.ytm_ad_playing);
    }

    static void clearAdState() {
        adPlaying = false;
        adRemainSec = 0;
        adSkippable = false;
    }
    /** Tracks the active playlist/album URI & display title so Queue can jump straight back to it. */
    static String playingSourceUri, playingSourceTitle;

    private static long lastRefresh;

    static void refresh() {
        if (overrideHandedOff && track == null) return;
        if (local()) { LocalMusic.sync(); return; }
        if (ytm()) { YouTubeMusic.sync(); return; }
        if (tidal()) { Tidal.sync(); return; }
        if (!Spotify.loggedIn() || Spotify.isRateLimited()) return;
        final long requested = SystemClock.elapsedRealtime();
        // Throttle /me/player polls so rapid UI events never burn through 2026 Dev Mode rolling rate limits
        if (requested - lastRefresh < 4000) return;
        lastRefresh = requested;
        Spotify.get("/me/player?additional_types=track,episode", new Spotify.Cb() {
            @Override public void ok(JSONObject o) {
                if (requested < lastCommand || (overrideHandedOff && track == null)) return; // stale response raced an optimistic update or override handoff
                apply(o);
            }
        });
    }

    static void apply(JSONObject json) {
        if (overrideHandedOff && track == null) return;
        if (json == null || json.length() == 0) {
            hasDevice = false;
            if (playing) { progress = position(); playing = false; }
            notifyAll0();
            return;
        }
        hasDevice = true;
        JSONObject item = json.optJSONObject("item");
        Track t = Track.from(item);
        boolean changed = t != null && (track == null || !t.id.equals(track.id));
        boolean wasPlaying = playing;
        long prevPos = position();
        if (t != null) track = t;
        playing = json.optBoolean("is_playing");
        long serverProg = json.optLong("progress_ms", 0);
        // Smooth out poll RTT jitter: if same track is continuously playing and within 1.2s of our local clock, keep local clock smooth
        if (!changed && wasPlaying && playing && Math.abs(serverProg - prevPos) <= 1200L) {
            progress = prevPos;
        } else {
            progress = serverProg;
        }
        stamp = SystemClock.elapsedRealtime();
        shuffle = json.optBoolean("shuffle_state");
        String serverRepeat = json.optString("repeat_state", "off");
        onSpotifyRepeatObserved(serverRepeat);
        JSONObject ctx = json.optJSONObject("context");
        contextUri = ctx == null ? null : ctx.optString("uri", null);
        JSONObject d = json.optJSONObject("device");
        readDevice(d);
        if (changed) {
            checkLiked();
            for (Runnable r : new ArrayList<>(trackListeners)) r.run();
        }
        notifyAll0();
    }

    private static void readDevice(JSONObject d) {
        if (d != null) {
            deviceName = d.optString("name");
            deviceType = d.optString("type");
            deviceId = d.optString("id");
            volume = d.isNull("volume_percent") ? -1 : d.optInt("volume_percent", -1);
        }
    }

    private static void optimistic() {
        lastCommand = SystemClock.elapsedRealtime();
        notifyAll0();
    }

    static void toggle() {
        if (overrideRemote != null) {
            boolean nextPl = !playing;
            playing = nextPl;
            optimistic();
            sendOverrideControl(nextPl ? "play" : "pause", 0);
            return;
        }
        if (restoredPending) {
            if (!playing) {
                android.content.Context ctx = activity != null ? activity : LocalMusic.app;
                if (ctx != null && SessionState.resumeRestored(ctx)) return;
            }
            restoredPending = false;
        }
        if (local()) { LocalMusic.toggle(); return; }
        if (ytm()) { YouTubeMusic.toggle(); return; }
        if (tidal()) { Tidal.toggle(); return; }
        if (track == null && !hasDevice) { toast(R.string.nothing_playing); return; }
        progress = position();
        stamp = SystemClock.elapsedRealtime();
        boolean wasPlaying = playing;
        playing = !playing;
        optimistic();
        if (SpotifyWeb.active()) { SpotifyWeb.togglePlay(); return; }
        command("PUT", wasPlaying ? "/me/player/pause" : "/me/player/play", null, null);
    }

    /**
     * The song {@link #next()} / {@link #prev()} would play, for showing its title while the player's title is dragged;
     * null when only the service knows (Spotify outside the known queue or shuffled, a device under Override).
     */
    static Track neighbour(boolean next) {
        if (track == null || overrideRemote != null) return null;
        List<Track> q;
        int i;
        boolean wrap = true;
        if (UnifiedPlaylist.isActive()) { q = UnifiedPlaylist.fullQueue(); i = UnifiedPlaylist.currentIndex(); }
        else if (local()) { q = LocalMusic.fullQueue(); i = LocalMusic.currentIndex(); }
        else if (ytm()) { q = YouTubeMusic.fullQueue(); i = YouTubeMusic.currentIndex(); }
        else if (tidal()) { q = Tidal.fullQueue(); i = Tidal.currentIndex(); }
        else {
            if (shuffle) return null;
            q = new ArrayList<>(activeQueue);
            i = -1;
            for (int k = 0; k < q.size() && i < 0; k++) {
                Track t = q.get(k);
                if ((t.uri != null && t.uri.equals(track.uri)) || (t.id != null && !t.id.isEmpty() && t.id.equals(track.id))) i = k;
            }
            wrap = false;
        }
        int n = q.size();
        if (n < 2 || i < 0 || i >= n) return null;
        int to = i + (next ? 1 : -1);
        if (wrap) to = (to + n) % n;
        return to < 0 || to >= n ? null : q.get(to);
    }

    static void markTrackDir(int dir) {
        lastTrackDir = dir;
        lastTrackDirMs = SystemClock.elapsedRealtime();
    }

    static void next() {
        markTrackDir(1);
        beginLoading();
        if (overrideRemote != null) { sendOverrideControl("next", 0); return; }
        if (UnifiedPlaylist.isActive()) { UnifiedPlaylist.next(); return; }
        lastUserSkipMs = SystemClock.elapsedRealtime();
        if (local()) { LocalMusic.next(); return; }
        if (ytm()) { YouTubeMusic.next(); return; }
        if (tidal()) { Tidal.next(); return; }
        if (SpotifyWeb.active()) {
            SpotifyWeb.switchTrack(SpotifyWeb::nextTrack);
            progress = 0; stamp = SystemClock.elapsedRealtime(); optimistic();
            return;
        }
        SpotifyWeb.switchTrack(() -> command("POST", "/me/player/next", null, null));
        progress = 0; stamp = SystemClock.elapsedRealtime(); optimistic(); later();
    }

    static void prev() {
        if (position() < 3000) { markTrackDir(-1); beginLoading(); }
        if (overrideRemote != null) { sendOverrideControl("prev", 0); return; }
        if (UnifiedPlaylist.isActive()) { UnifiedPlaylist.prev(); return; }
        lastUserSkipMs = SystemClock.elapsedRealtime();
        if (local()) { LocalMusic.prev(); return; }
        if (ytm()) { YouTubeMusic.prev(); return; }
        if (tidal()) { Tidal.prev(); return; }
        if (position() > 3000) { seek(0); return; }
        if (SpotifyWeb.active()) {
            SpotifyWeb.switchTrack(SpotifyWeb::prevTrack);
            progress = 0; stamp = SystemClock.elapsedRealtime(); optimistic();
            return;
        }
        SpotifyWeb.switchTrack(() -> command("POST", "/me/player/previous", null, null));
        progress = 0; stamp = SystemClock.elapsedRealtime(); optimistic(); later();
    }

    static void seek(long ms) {
        if (overrideRemote != null) {
            progress = Math.max(0, ms);
            stamp = SystemClock.elapsedRealtime();
            optimistic();
            sendOverrideControl("seek", ms);
            return;
        }
        if (local()) { LocalMusic.seek(ms); return; }
        if (ytm()) { YouTubeMusic.seek(ms); return; }
        if (tidal()) { Tidal.seek(ms); return; }
        progress = ms;
        stamp = SystemClock.elapsedRealtime();
        optimistic();
        if (SpotifyWeb.active()) { SpotifyWeb.seekTo(ms); return; }
        command("PUT", "/me/player/seek?position_ms=" + ms, null, null);
    }

    static void toggleShuffle() {
        shuffle = !shuffle;
        optimistic();
        if (UnifiedPlaylist.isActive()) { UnifiedPlaylist.setShuffle(shuffle); return; }
        if (local()) { LocalMusic.setShuffle(shuffle); return; }
        if (ytm()) { YouTubeMusic.setShuffle(shuffle); return; }
        if (tidal()) { Tidal.setShuffle(shuffle); return; }
        command("PUT", "/me/player/shuffle?state=" + shuffle, null, null);
    }

    static String activeDeviceId() {
        return SpotifyWeb.ready() ? SpotifyWeb.deviceId : deviceId;
    }

    static String repeatPath(String state) {
        String dev = activeDeviceId();
        return "/me/player/repeat?state=" + state + (dev != null && !dev.isEmpty() ? "&device_id=" + Spotify.enc(dev) : "");
    }

    static void cycleRepeat() {
        repeat = "off".equals(repeat) ? "context" : ("context".equals(repeat) ? "track" : "off");
        Spotify.prefs.edit().putString("repeat", repeat).apply();
        lastRepeatCmdMs = SystemClock.elapsedRealtime();
        repeatFixAttempts = 0;
        optimistic();
        if (local() || ytm() || tidal()) return;
        sendRepeatState(repeat, true);
    }

    private static void sendRepeatState(String state, boolean retryOn404) {
        if (local() || ytm() || tidal() || !Spotify.loggedIn()) return;
        Spotify.sendPlay("PUT", repeatPath(state), null, new Spotify.Cb() {
            @Override public void ok(JSONObject o) { }
            @Override public void err(int code, String message) {
                if (!state.equals(wantedRepeat()) || local() || ytm()) return;
                if (code == 404 && retryOn404) {
                    Spotify.MAIN.postDelayed(() -> {
                        if (state.equals(wantedRepeat()) && !local() && !ytm() && !Spotify.isRateLimited()) {
                            sendRepeatState(state, false);
                        }
                    }, 700);
                } else if (code == 404) {
                    recoverNoDevice("PUT", "/me/player/repeat?state=" + state, null, null);
                }
            }
        });
    }

    static void playContext(String contextUri, String offsetUri, Track preview) {
        playContext(contextUri, offsetUri, preview, null, 0);
    }

    /**
     * Starts playback for an album/playlist context, automatically falling back to {@code fallbackUris} if Spotify
     * rejects {@code context_uri} or {@code offset.uri} (e.g. relinked tracks or restricted Connect state).
     */
    static void playContext(String contextUri, String offsetUri, Track preview, List<String> fallbackUris, int fallbackOffset) {
        restoredPending = false;
        try {
            JSONObject b = new JSONObject().put("context_uri", contextUri);
            if (offsetUri != null && (offsetUri.startsWith("spotify:track:") || offsetUri.startsWith("spotify:episode:"))) {
                b.put("offset", new JSONObject().put("uri", offsetUri));
            }
            String fallbackBody = null;
            if (fallbackUris != null && !fallbackUris.isEmpty()) {
                JSONArray a = new JSONArray();
                for (String u : fallbackUris) a.put(u);
                fallbackBody = new JSONObject()
                        .put("uris", a)
                        .put("offset", new JSONObject().put("position", Math.max(0, Math.min(fallbackOffset, fallbackUris.size() - 1))))
                        .toString();
            }
            startPlay(b, preview, offsetUri != null ? offsetUri : contextUri, fallbackBody);
        } catch (Exception ignored) {}
    }

    // ---- volume (player-screen volume bar) ----
    private static long lastVolSend;
    private static int pendingVol = -1;

    /**
     * 0..1, or -1 if unknown. This phone (on-device songs, in-app Spotify): the media stream volume.
     * Another Spotify Connect device: that device's volume_percent.
     */
    static float volume01(android.content.Context c) {
        if (onThisPhone()) {
            android.media.AudioManager am = (android.media.AudioManager) c.getSystemService(android.content.Context.AUDIO_SERVICE);
            int max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC);
            return max <= 0 ? -1 : am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) / (float) max;
        }
        return volume < 0 ? -1 : volume / 100f;
    }

    /** One press of a volume key, as a part of the whole range; a remote device counts in percent. */
    static float volumeStep(android.content.Context c) {
        if (!onThisPhone()) return 0.05f;
        android.media.AudioManager am = (android.media.AudioManager) c.getSystemService(android.content.Context.AUDIO_SERVICE);
        return 1f / Math.max(1, am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC));
    }

    static void setVolume01(android.content.Context c, float v, boolean done) {
        v = Math.max(0f, Math.min(1f, v));
        if (onThisPhone()) {
            android.media.AudioManager am = (android.media.AudioManager) c.getSystemService(android.content.Context.AUDIO_SERVICE);
            int max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC);
            am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, Math.round(v * max), 0);
            return;
        }
        // remote device: Web API call, lightly throttled while dragging, always sent on release
        volume = Math.round(v * 100);
        long now = SystemClock.elapsedRealtime();
        if (!done && now - lastVolSend < 100) { pendingVol = volume; return; }
        lastVolSend = now;
        pendingVol = -1;
        Spotify.sendPlay("PUT", "/me/player/volume?volume_percent=" + volume, null, null);
    }

    // ---- what the sound actually comes out of ----
    private static boolean outputWatch;

    /** True when this phone itself produces the audio (an on-device song, YouTube Music, or Spotify on Prism's in-app player). */
    static boolean onThisPhone() {
        if (overrideRemote != null) return false;
        return local() || ytm() || tidal() || (SpotifyWeb.ready() && SpotifyWeb.deviceId.equals(deviceId));
    }

    /** True only when this device is actively playing audio locally (ignores remote Spotify Connect polls). */
    static boolean playingLocally() { return playing && onThisPhone(); }

    /**
     * Label for the output chip: on this phone → the connected earphones/headset/DAC by name, else "이 휴대전화";
     * on another Spotify Connect or Override device → that device's name.
     */
    static String outputName(android.content.Context c) {
        if (overrideRemote != null && overrideRemote.peerName != null && !overrideRemote.peerName.isEmpty()) {
            return overrideRemote.peerName;
        }
        if (!onThisPhone()) {
            String dn = DeviceNames.resolve(c, deviceName, "");
            return dn.isEmpty() ? (deviceName == null || deviceName.isEmpty() ? "Spotify" : deviceName) : dn;
        }
        android.media.AudioManager am = (android.media.AudioManager) c.getSystemService(android.content.Context.AUDIO_SERVICE);
        if (am != null) {
            watchOutputs(am, c);
            String external = externalOutputName(am, c);
            if (external != null) return external;
        }
        return c.getString(Ui.screenW / Ui.density >= 600 ? R.string.this_device : R.string.this_phone);
    }

    private static void watchOutputs(android.media.AudioManager audio, android.content.Context c) {
        if (!outputWatch) {
            outputWatch = true;
            audio.registerAudioDeviceCallback(new android.media.AudioDeviceCallback() {
                @Override public void onAudioDevicesAdded(android.media.AudioDeviceInfo[] d) {
                    NpuAudio.apply(c.getApplicationContext(), true);
                    notifyAll0();
                }
                @Override public void onAudioDevicesRemoved(android.media.AudioDeviceInfo[] d) {
                    NpuAudio.apply(c.getApplicationContext(), true);
                    notifyAll0();
                }
            }, Spotify.MAIN);
        }
    }

    private static String externalOutputName(android.media.AudioManager audio, android.content.Context c) {
        android.media.AudioDeviceInfo best = null;
        int bestRank = 0;
        for (android.media.AudioDeviceInfo d : audio.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS)) {
            int r = outputRank(d.getType());
            if (r > bestRank) { bestRank = r; best = d; }
        }
        if (best != null) {
            CharSequence n = best.getProductName();
            String s = n == null ? "" : n.toString().trim();
            // wired jacks report the phone model as product name: call them by what they are
            if (best.getType() == android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET
                    || best.getType() == android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES
                    || s.isEmpty() || s.equalsIgnoreCase(android.os.Build.MODEL))
                s = c.getString(R.string.wired_earphones);
            return s;
        }
        return null;
    }

    /** Which connected output Android routes media to first (higher wins); 0 = the phone's own speaker. */
    private static int outputRank(int type) {
        switch (type) {
            case android.media.AudioDeviceInfo.TYPE_USB_HEADSET:
            case android.media.AudioDeviceInfo.TYPE_USB_DEVICE: return 5;
            case android.media.AudioDeviceInfo.TYPE_BLE_HEADSET:
            case android.media.AudioDeviceInfo.TYPE_BLE_SPEAKER:
            case android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP: return 4;
            case android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET:
            case android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES: return 3;
            default: return 0;
        }
    }

    /** The context the current Spotify song plays from (playlist, album, …), from /me/player. */
    static String contextUri;
    /** Preserves the active Spotify playlist/queue so tapping another song in Now Playing never wipes upcoming tracks! */
    static final List<Track> activeQueue = new ArrayList<>();

    static void setActiveQueue(List<Track> list) {
        activeQueue.clear();
        if (list != null) {
            for (Track t : list) if (t != null && t.uri != null && !t.uri.isEmpty()) activeQueue.add(t);
        }
    }

    /**
     * Plays the {@code i}-th entry of the currently displayed queue list without losing surrounding/upcoming songs.
     * Passes the full remaining URI slice as fallbackUris so Spotify never falls back to a single-track wipe!
     */
    static void playFromActiveQueue(List<Track> list, int i) {
        if (list == null || i < 0 || i >= list.size()) return;
        Track preview = list.get(i);
        if (preview == null || preview.uri == null || preview.uri.isEmpty()) return;
        setActiveQueue(list);
        lastQueueKey = null;
        lastQueueTime = 0;
        List<String> uris = new ArrayList<>();
        int start = Math.max(0, i - 10);
        int end = Math.min(list.size(), start + 60);
        int offsetPos = 0;
        for (int k = start; k < end; k++) {
            Track x = list.get(k);
            if (x != null && x.uri != null && (x.uri.startsWith("spotify:track:") || x.uri.startsWith("spotify:episode:"))) {
                if (k == i) offsetPos = uris.size();
                uris.add(x.uri);
            }
        }
        String ctx = contextUri;
        if (ctx != null && (ctx.contains(":playlist:") || ctx.contains(":album:"))) {
            playContext(ctx, preview.uri, preview, uris, offsetPos);
            return;
        }
        if (!uris.isEmpty()) playUris(uris, offsetPos, preview);
    }

    static void playUris(List<String> uris, int index, Track preview) {
        playUris(uris, index, preview, 0L);
    }

    static void playUris(List<String> uris, int index, Track preview, long positionMs) {
        restoredPending = false;
        try {
            JSONArray a = new JSONArray();
            for (String u : uris) a.put(u);
            JSONObject b = new JSONObject().put("uris", a).put("offset", new JSONObject().put("position", Math.max(0, index)));
            if (positionMs > 800L) b.put("position_ms", positionMs);
            startPlay(b, preview, index >= 0 && index < uris.size() ? uris.get(index) : null, null);
        } catch (Exception ignored) {}
    }

    private static int playSeq;

    private static void startPlay(JSONObject body, Track preview, String openUri, String fallbackBody) {
        final int seq = ++playSeq;
        lastUserSkipMs = SystemClock.elapsedRealtime();
        overrideHandedOff = false;
        overrideRemote = null;
        UnifiedPlaylist.clearActive();
        final boolean wasPlaying = playing && !local() && !ytm() && !tidal();
        LocalMusic.stopForOther();
        YouTubeMusic.stopForOther();
        Tidal.stopForOther();
        if (body != null && body.has("context_uri")) {
            playingSourceUri = body.optString("context_uri", null);
            contextUri = playingSourceUri;
        }
        boolean changed = false;
        if (preview != null) {
            changed = track == null || !preview.id.equals(track.id);
            track = preview;
            if (changed) { liked = false; for (Runnable r : new ArrayList<>(trackListeners)) r.run(); }
        }
        playing = true;
        progress = 0;
        stamp = SystemClock.elapsedRealtime();
        optimistic();
        // play inside Prism (in-app Spotify Connect device) instead of handing off to the Spotify app
        if ((SpotifyWeb.web == null || SpotifyWeb.failed)) {
            if (activity instanceof PlayerHost) ((PlayerHost) activity).startSpotifyPlayer();
            else if (LocalMusic.app != null && Spotify.loggedIn() && Spotify.hasScope("streaming")) SpotifyWeb.start(LocalMusic.app, null);
        }
        SpotifyWeb.wakeForBackground();
        SpotifyWeb.activate();
        sendWhenReady(seq, wasPlaying, body, openUri, fallbackBody);
        // defer secondary metadata call so it never competes with the first play request
        if (changed) Spotify.MAIN.postDelayed(Player::checkLiked, 700);
    }

    private static void sendWhenReady(int seq, boolean wasPlaying, JSONObject body, String openUri, String fallbackBody) {
        SpotifyWeb.whenReady(() -> {
            if (seq != playSeq) return;
            String dev = SpotifyWeb.deviceId;
            SpotifyWeb.switchTrack(wasPlaying, () -> commandPlay(seq, "PUT", "/me/player/play?device_id=" + Spotify.enc(dev), body.toString(), openUri, fallbackBody, true, true));
            deviceId = dev;
            later();
        }, () -> {
            if (seq != playSeq) return;
            if (SystemClock.elapsedRealtime() < overrideStartGuardUntil) {
                // without a device id Spotify would resume on whichever device is active, i.e. the sender
                playing = false;
                optimistic();
                toast(R.string.override_player_not_ready);
                return;
            }
            commandPlay(seq, "PUT", "/me/player/play", body.toString(), openUri, fallbackBody, false, true);
            later();
        });
    }

    // ---- repeat survives track/context changes ----
    static String wantedRepeat() { return Spotify.prefs == null ? "off" : Spotify.prefs.getString("repeat", "off"); }

    /** Spotify resets repeat when a new context/URI starts; re-apply the user's choice over PLAY_IO with device_id. */
    static void applyWantedRepeat() {
        String w = wantedRepeat();
        repeat = w;
        if (local() || ytm() || tidal() || !Spotify.loggedIn()) return;
        sendRepeatState(w, true);
    }

    /** Self-heals Spotify server/SDK repeat drift (including track repeat) while capping retries cleanly. */
    static void onSpotifyRepeatObserved(String observedRepeat) {
        if (local() || ytm() || tidal() || !Spotify.loggedIn()) return;
        String want = wantedRepeat();
        repeat = want;
        String trackId = track == null || track.id == null ? "" : track.id;
        if (!trackId.equals(repeatFixTrackId)) {
            repeatFixTrackId = trackId;
            repeatFixAttempts = 0;
        }
        if (observedRepeat != null && observedRepeat.equals(want)) {
            repeatFixAttempts = 0;
            return;
        }
        if (Spotify.isRateLimited()) return;
        long now = SystemClock.elapsedRealtime();
        if (now - lastRepeatCmdMs > 1800L && now - lastRepeatFix > 4500L && repeatFixAttempts < 2) {
            lastRepeatFix = now;
            repeatFixAttempts++;
            applyWantedRepeat();
        }
    }

    private static void later() {
        // When in-app SpotifyWeb SDK is active, onState() delivers the updated track within ~150ms for 0 API calls
        if (!SpotifyWeb.active()) Spotify.MAIN.postDelayed(Player::refresh, 1500);
    }

    /** Forces an immediate /me/player sync, bypassing throttle and optimistic guard, so cover never gets stuck on a failed switch. */
    private static void refreshForce() {
        lastRefresh = 0;
        lastCommand = 0;
        refresh();
    }

    /** Strips any existing device_id query param so recovery never appends duplicate device_id=...&device_id=... */
    static String stripDeviceId(String path) {
        if (path == null) return "/me/player/play";
        int q = path.indexOf('?');
        if (q < 0) return path;
        String base = path.substring(0, q);
        String[] parts = path.substring(q + 1).split("&");
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p.isEmpty() || p.startsWith("device_id=")) continue;
            if (sb.length() > 0) sb.append('&');
            sb.append(p);
        }
        return sb.length() == 0 ? base : (base + "?" + sb);
    }

    /** High-priority playback command on the dedicated PLAY_IO lane, with URI-list, single-track & device recovery fallbacks. */
    private static void commandPlay(int seq, String method, String path, String body, String openUri, String fallbackBody, boolean allowFastRetry, boolean allowSingleFallback) {
        if (!Spotify.loggedIn()) { toast(R.string.login_needed); return; }
        sendPlayCommand(method, path, body, seq, allowFastRetry, openUri, fallbackBody, allowSingleFallback);
    }

    private static void sendPlayCommand(String method, String path, String body, int seq, boolean allowFastRetry, String openUri,
            String fallbackBody, boolean allowSingleFallback) {
        Spotify.sendPlay(method, path, body, new PlayResult(method, path, body, seq, allowFastRetry, openUri, fallbackBody, allowSingleFallback));
    }

    /** Follows one play command through: after-start touches when it worked, the chain of fallbacks when Spotify refused it. */
    private static final class PlayResult implements Spotify.Cb {
        final String method, path, body, openUri, fallbackBody;
        final int seq;
        final boolean allowFastRetry, allowSingleFallback;

        PlayResult(String method, String path, String body, int seq, boolean allowFastRetry, String openUri, String fallbackBody, boolean allowSingleFallback) {
            this.method = method;
            this.path = path;
            this.body = body;
            this.seq = seq;
            this.allowFastRetry = allowFastRetry;
            this.openUri = openUri;
            this.fallbackBody = fallbackBody;
            this.allowSingleFallback = allowSingleFallback;
        }

        @Override public void ok(JSONObject json) {
            if (seq == playSeq && !"off".equals(wantedRepeat())) {
                Spotify.MAIN.postDelayed(() -> {
                    if (seq == playSeq && !local() && !ytm()) applyWantedRepeat();
                }, 250);
            }
            if (seq == playSeq && SystemClock.elapsedRealtime() < overrideStartGuardUntil && SpotifyWeb.ready()) {
                Spotify.MAIN.postDelayed(() -> {
                    if (seq == playSeq && !local() && !ytm() && SpotifyWeb.ready()) {
                        SpotifyWeb.forceActivate();
                        if (!SpotifyWeb.active() || !playing) SpotifyWeb.resume();
                    }
                }, 900);
            }
        }
        @Override public void err(int code, String message) {
            if (seq != playSeq) return;
            handleRefusedPlay(code, message);
        }

        private void handleRefusedPlay(int code, String message) {
            if (code == 404) {
                retryAfterNotFound();
            } else if (code == 403 && (!Spotify.isPremium() || String.valueOf(message).toLowerCase().contains("premium"))) {
                SpotifyWeb.restoreVolume();
                toast(R.string.premium_needed);
                refreshForce();
            } else if (code == 401) {
                SpotifyWeb.restoreVolume();
                toast(R.string.login_needed);
                refreshForce();
            } else if (fallbackBody != null) {
                // Context playback rejected (400/403/5xx): fall back seamlessly to the loaded track URI list!
                String retryPath = SpotifyWeb.ready() ? ("/me/player/play?device_id=" + Spotify.enc(SpotifyWeb.deviceId)) : "/me/player/play";
                commandPlay(seq, method, retryPath, fallbackBody, openUri, null, false, allowSingleFallback);
            } else if (allowSingleFallback && openUri != null && (openUri.startsWith("spotify:track:") || openUri.startsWith("spotify:episode:"))) {
                // Fallback: if a multi-track uris payload was rejected, retry playing just the tapped track
                playSingleTrack();
            } else {
                SpotifyWeb.restoreVolume();
                if (activity != null) {
                    Toast.makeText(activity, activity.getString(R.string.playback_failed_code, code > 0 ? String.valueOf(code) : "net"), Toast.LENGTH_SHORT).show();
                }
                refreshForce();
            }
        }

        private void retryAfterNotFound() {
            if (allowFastRetry && SpotifyWeb.ready() && path.contains("device_id=")) {
                Spotify.MAIN.postDelayed(() -> {
                    if (seq == playSeq) commandPlay(seq, method, path, body, openUri, fallbackBody, false, allowSingleFallback);
                }, 250);
            } else if (fallbackBody != null) {
                // A 404 on context_uri + offset.uri can mean the track isn't matched inside the context: retry with explicit URIs
                String retryPath = SpotifyWeb.ready() ? ("/me/player/play?device_id=" + Spotify.enc(SpotifyWeb.deviceId)) : "/me/player/play";
                commandPlay(seq, method, retryPath, fallbackBody, openUri, null, false, allowSingleFallback);
            } else {
                recoverNoDevice(method, path, body, openUri);
            }
        }

        private void playSingleTrack() {
            try {
                String singleBody = new JSONObject().put("uris", new JSONArray().put(openUri)).toString();
                String retryPath = SpotifyWeb.ready() ? ("/me/player/play?device_id=" + Spotify.enc(SpotifyWeb.deviceId)) : "/me/player/play";
                commandPlay(seq, method, retryPath, singleBody, openUri, null, false, false);
            } catch (Exception ignored) {
                SpotifyWeb.restoreVolume();
                refreshForce();
            }
        }
    }

    /** Sends a player command; recovers from "no active device" by transferring or launching Spotify. */
    private static void command(String method, String path, String body, String openUri) {
        if (!Spotify.loggedIn()) { toast(R.string.login_needed); return; }
        Spotify.sendPlay(method, path, body, new Spotify.Cb() {
            @Override public void ok(JSONObject o) { }
            @Override public void err(int code, String message) {
                if (code == 404) {
                    recoverNoDevice(method, path, body, openUri);
                } else if (code == 403 && (!Spotify.isPremium() || String.valueOf(message).toLowerCase().contains("premium"))) {
                    toast(R.string.premium_needed);
                    refresh();
                } else if (code == 401) {
                    toast(R.string.login_needed);
                } else {
                    refresh();
                }
            }
        });
    }

    static JSONObject pickDeviceFromList(JSONArray ds, String localSdkId) {
        if (ds == null || localSdkId == null || localSdkId.isEmpty()) return null;
        for (int i = 0; i < ds.length(); i++) {
            JSONObject d = ds.optJSONObject(i);
            if (d != null && localSdkId.equals(d.optString("id"))) return d;
        }
        return null;
    }

    static JSONObject pickFallbackOtherDevice(JSONArray ds) {
        if (ds == null) return null;
        JSONObject pick = null;
        for (int i = 0; i < ds.length(); i++) {
            JSONObject d = ds.optJSONObject(i);
            if (d == null || d.optBoolean("is_restricted")) continue;
            if (pick == null || d.optBoolean("is_active") || "Smartphone".equalsIgnoreCase(d.optString("type"))) pick = d;
        }
        return pick;
    }

    private static void recoverNoDevice(String method, String path, String body, String openUri) {
        Spotify.getPlay("/me/player/devices", new NoDeviceRecovery(method, stripDeviceId(path), body));
    }

    private static void toastFailure(int code) {
        if (activity != null) Toast.makeText(activity, activity.getString(R.string.playback_failed_code, code > 0 ? String.valueOf(code) : "net"), Toast.LENGTH_SHORT).show();
    }

    /** Spotify knows no active device: finds one (or starts our own again) and repeats the command there. */
    private static final class NoDeviceRecovery implements Spotify.Cb {
        final String method, cleanPath, body;

        NoDeviceRecovery(String method, String cleanPath, String body) {
            this.method = method;
            this.cleanPath = cleanPath;
            this.body = body;
        }

        @Override public void ok(JSONObject json) {
            JSONArray ds = json.optJSONArray("devices");
            JSONObject liveLocal = SpotifyWeb.ready() ? pickDeviceFromList(ds, SpotifyWeb.deviceId) : null;
            if (useLiveLocalDevice(liveLocal)) return;
            boolean canRestartSdk = !SpotifyWeb.failed && (SpotifyWeb.web != null || (Spotify.loggedIn() && Spotify.hasScope("streaming")));
            if (canRestartSdk) {
                restartSdkAndRetry(ds);
                return;
            }
            JSONObject other = pickFallbackOtherDevice(ds);
            if (other != null) {
                sendToPickedDevice(method, cleanPath, body, other.optString("id"));
            } else {
                toast(SpotifyWeb.failed ? R.string.prism_player_failed : R.string.prism_player_starting);
            }
        }

        private boolean useLiveLocalDevice(JSONObject liveLocal) {
            if (liveLocal != null) {
                String id = liveLocal.optString("id");
                String sep = cleanPath.contains("?") ? "&" : "?";
                Spotify.sendPlay(method, cleanPath + sep + "device_id=" + Spotify.enc(id), body, new Spotify.Cb() {
                    @Override public void ok(JSONObject r) { later(); }
                    @Override public void err(int c, String m) {
                        toastFailure(c);
                        refresh();
                    }
                });
                return true;
            }
            return false;
        }

        private void restartSdkAndRetry(JSONArray ds) {
            toast(R.string.prism_player_starting);
            if (SpotifyWeb.deviceId != null || SpotifyWeb.web == null) {
                android.content.Context ctx = activity != null ? activity : LocalMusic.app;
                android.view.ViewGroup root = (activity instanceof PlayerHost) ? ((PlayerHost) activity).playerRoot() : null;
                SpotifyWeb.restartForStaleDevice(ctx, root);
            }
            retryWhenReady(ds);
            return;
        }

        private void retryWhenReady(JSONArray devices) {
            SpotifyWeb.whenReady(() -> {
                playOnNewDevice(devices);
            }, () -> {
                JSONObject other = pickFallbackOtherDevice(devices);
                if (other != null) {
                    sendToPickedDevice(method, cleanPath, body, other.optString("id"));
                } else if (activity != null) {
                    toast(SpotifyWeb.failed ? R.string.prism_player_failed : R.string.playback_failed);
                }
            });
        }

        private void playOnNewDevice(JSONArray devices) {
            String newId = SpotifyWeb.deviceId;
            if (newId == null || newId.isEmpty()) {
                JSONObject other = pickFallbackOtherDevice(devices);
                if (other != null) sendToPickedDevice(method, cleanPath, body, other.optString("id"));
                return;
            }
            String sep = cleanPath.contains("?") ? "&" : "?";
            String targetUrl = cleanPath + sep + "device_id=" + Spotify.enc(newId);
            Spotify.sendPlay(method, targetUrl, body, new Spotify.Cb() {
                @Override public void ok(JSONObject r) { later(); }
                @Override public void err(int c, String m) {
                    if (c == 404) {
                        if (transferThenPlay(newId, targetUrl)) return;
                    }
                    toastFailure(c);
                    refresh();
                }
            });
        }
        @Override public void err(int code, String message) {
            toastFailure(code);
        }

        /** Makes the new device the active one first, then plays there. */
        private boolean transferThenPlay(String newId, String targetUrl) {
            try {
                String trBody = new JSONObject().put("device_ids", new JSONArray().put(newId)).put("play", false).toString();
                Spotify.sendPlay("PUT", "/me/player", trBody, new Spotify.Cb() {
                    @Override public void ok(JSONObject x) {
                        Spotify.MAIN.postDelayed(() -> Spotify.sendPlay(method, targetUrl, body, new Spotify.Cb() {
                            @Override public void ok(JSONObject r2) { later(); }
                            @Override public void err(int c2, String m2) {
                                toastFailure(c2);
                                refresh();
                            }
                        }), 350);
                    }
                    @Override public void err(int c2, String m2) {
                        toastFailure(c2);
                        refresh();
                    }
                });
                return true;
            } catch (Exception ignored) {}
            return false;
        }
    }

    private static void sendToPickedDevice(String method, String cleanPath, String body, String id) {
        if (id == null || id.isEmpty()) return;
        String sep = cleanPath.contains("?") ? "&" : "?";
        Spotify.sendPlay(method, cleanPath + sep + "device_id=" + Spotify.enc(id), body, new Spotify.Cb() {
            @Override public void ok(JSONObject r) { later(); }
            @Override public void err(int c, String m) {
                if (activity != null) Toast.makeText(activity, activity.getString(R.string.playback_failed_code, c > 0 ? String.valueOf(c) : "net"), Toast.LENGTH_SHORT).show();
                refresh();
            }
        });
    }

    static void openInSpotify(String uri) {
        if (activity == null) return;
        if (uri == null) uri = "spotify:";
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(uri));
            i.putExtra(Intent.EXTRA_REFERRER, Uri.parse("android-app://" + activity.getPackageName()));
            i.setPackage("com.spotify.music");
            activity.startActivity(i);
        } catch (ActivityNotFoundException e) {
            String web = "https://open.spotify.com/";
            String[] parts = uri.split(":");
            if (parts.length >= 3) web += parts[1] + "/" + parts[2];
            try { activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(web))); } catch (Exception ignored) {}
        }
    }

    static void devices(Spotify.Cb cb) { Spotify.get("/me/player/devices", cb); }

    static void transfer(String id) {
        try {
            JSONObject b = new JSONObject().put("device_ids", new JSONArray().put(id)).put("play", playing);
            Spotify.send("PUT", "/me/player", b.toString(), new Spotify.Cb() {
                @Override public void ok(JSONObject o) { later(); }
                @Override public void err(int c, String m) { toast(R.string.playback_failed); }
            });
        } catch (Exception ignored) {}
    }

    static final java.util.Map<String, Boolean> LIKED_CACHE = java.util.Collections.synchronizedMap(new java.util.HashMap<>());
    private static String lastQueueKey;
    private static long lastQueueTime;
    private static JSONObject lastQueueObj;

    static void queue(Spotify.Cb cb) {
        String key = (track == null ? "" : track.id) + "|" + shuffle + "|" + repeat;
        long now = SystemClock.elapsedRealtime();
        if (lastQueueObj != null && key.equals(lastQueueKey) && (now - lastQueueTime < 12000L || Spotify.isRateLimited())) {
            if (cb != null) Spotify.MAIN.post(() -> cb.ok(lastQueueObj));
            return;
        }
        Spotify.get("/me/player/queue", new Spotify.Cb() {
            @Override public void ok(JSONObject o) {
                lastQueueKey = key;
                lastQueueTime = SystemClock.elapsedRealtime();
                lastQueueObj = o;
                if (cb != null) cb.ok(o);
            }
            @Override public void err(int code, String message) {
                if (lastQueueObj != null) { if (cb != null) cb.ok(lastQueueObj); return; }
                if (cb != null) cb.err(code, message);
            }
        });
    }

    private static volatile int likedEndpointMode; // 0 = unknown, 1 = /me/library/contains, 2 = /me/tracks/contains

    static void checkLiked() {
        if (local() || ytm() || tidal()) return;
        if (track == null || track.id == null) return;
        final String id = track.id;
        Boolean cached = LIKED_CACHE.get(id);
        if (cached != null) {
            liked = cached;
            notifyAll0();
            return;
        }
        if (Spotify.isRateLimited()) return;
        final String p1 = "/me/library/contains?uris=" + Spotify.enc("spotify:track:" + id);
        final String p2 = "/me/tracks/contains?ids=" + id;
        Spotify.IO.execute(() -> {
            String[] order = likedEndpointMode == 2 ? new String[]{p2} : (likedEndpointMode == 1 ? new String[]{p1} : new String[]{p1, p2});
            for (String p : order) {
                try {
                    JSONObject json = Spotify.call("GET", p, null);
                    JSONArray array = json.optJSONArray("items");
                    if (array != null && array.length() > 0) {
                        likedEndpointMode = p.startsWith("/me/library") ? 1 : 2;
                        boolean val = array.optBoolean(0);
                        LIKED_CACHE.put(id, val);
                        Spotify.MAIN.post(() -> {
                            if (track != null && id.equals(track.id)) {
                                liked = val;
                                notifyAll0();
                            }
                        });
                        return;
                    }
                } catch (Spotify.ApiError ae) {
                    if (ae.code == 429) return;
                } catch (Exception ignored) {}
            }
        });
    }

    static void toggleLike() {
        if (track == null || local()) return;
        if (ytm()) {
            toggleYtmLike();
            return;
        }
        if (tidal()) {
            toggleTidalLike();
            return;
        }
        final boolean now = !liked;
        liked = now;
        if (track.id != null) LIKED_CACHE.put(track.id, now);
        notifyAll0();
        final String id = track.id;
        sendSpotifyLike(now, id);
    }

    private static void toggleYtmLike() {
        // B1A1: YouTube Music likes go to the signed-in account (the song's thumbs-up)
        final boolean now = !liked;
        liked = now;
        if (track.id != null) LIKED_CACHE.put(track.id, now);
        notifyAll0();
        final String id = track.id;
        final String videoId = YouTubeMusic.videoIdOf(track.uri);
        YouTubeMusic.IO.execute(() -> {
            boolean ok = YouTubeMusic.rate(videoId, now ? "like" : "removelike");
            if (!ok) Spotify.MAIN.post(() -> {
                if (track != null && java.util.Objects.equals(track.id, id)) { liked = !now; notifyAll0(); }
                LIKED_CACHE.put(id, !now);
                toast(R.string.ytm_rate_failed);
            });
        });
        return;
    }

    private static void toggleTidalLike() {
        final boolean now = !liked;
        liked = now;
        if (track.id != null) LIKED_CACHE.put(track.id, now);
        notifyAll0();
        final String id = track.id;
        Tidal.toggleSaveTrack(id, now, ok -> {
            if (!ok) undoLike(now, id);
        });
        return;
    }

    /** The service refused: puts the heart back, on screen only while that song is still the current one. Main thread. */
    private static void undoLike(boolean now, String id) {
        LIKED_CACHE.put(id, !now);
        if (track != null && java.util.Objects.equals(track.id, id)) { liked = !now; notifyAll0(); }
        toast(R.string.action_failed);
    }

    private static void sendSpotifyLike(boolean now, String id) {
        Spotify.IO.execute(() -> {
            String m = now ? "PUT" : "DELETE";
            try {
                Spotify.call(m, "/me/library?uris=" + Spotify.enc("spotify:track:" + id), null);
                Spotify.invalidateCachePrefix("/me/tracks", "/me/library");
            } catch (Spotify.ApiError ae) {
                if (ae.code == 429) {
                    Spotify.MAIN.post(() -> undoLike(now, id));
                    return;
                }
                try {
                    Spotify.call(m, "/me/tracks?ids=" + id, null);
                    Spotify.invalidateCachePrefix("/me/tracks", "/me/library");
                } catch (Exception e2) {
                    Spotify.MAIN.post(() -> undoLike(now, id));
                }
            } catch (Exception e) {
                try {
                    Spotify.call(m, "/me/tracks?ids=" + id, null);
                    Spotify.invalidateCachePrefix("/me/tracks", "/me/library");
                } catch (Exception e2) {
                    Spotify.MAIN.post(() -> undoLike(now, id));
                }
            }
        });
    }

    static void toast(int res) {
        if (activity != null) Toast.makeText(activity, res, Toast.LENGTH_SHORT).show();
    }

    static void toast(CharSequence text) {
        if (activity != null) Toast.makeText(activity, text, Toast.LENGTH_SHORT).show();
    }
}
