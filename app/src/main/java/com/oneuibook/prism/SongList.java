package com.oneuibook.prism;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Starting a list of songs, and reading the queue, whichever service the music comes from. */
final class SongList {
    private SongList() {}

    /** The songs around the current one. */
    static final class Queue {
        final List<Player.Track> tracks;
        final int index;
        Queue(List<Player.Track> tracks, int index) { this.tracks = tracks; this.index = index; }
    }

    static void queue(Consumer<Queue> cb) {
        if (UnifiedPlaylist.isActive()) cb.accept(new Queue(UnifiedPlaylist.fullQueue(), UnifiedPlaylist.currentIndex()));
        else if (Player.ytm()) cb.accept(new Queue(YouTubeMusic.fullQueue(), YouTubeMusic.currentIndex()));
        else if (Player.tidal()) cb.accept(new Queue(Tidal.fullQueue(), Tidal.currentIndex()));
        else if (Player.local()) cb.accept(new Queue(LocalMusic.fullQueue(), LocalMusic.currentIndex()));
        else if (Player.track == null) cb.accept(new Queue(new ArrayList<>(), -1));
        else Player.queue(new Spotify.Cb() {
            @Override public void ok(org.json.JSONObject o) {
                List<Player.Track> l = new ArrayList<>();
                java.util.Set<String> seen = new java.util.HashSet<>();
                if (Player.track != null) { l.add(Player.track); seen.add(String.valueOf(Player.track.id)); }
                org.json.JSONArray a = o.optJSONArray("queue");
                for (int i = 0; a != null && i < a.length(); i++) {
                    Player.Track t = Player.Track.from(a.optJSONObject(i));
                    // Spotify pads a short queue by repeating it
                    if (t != null && seen.add(String.valueOf(t.id))) l.add(t);
                }
                cb.accept(new Queue(l, l.isEmpty() ? -1 : 0));
            }
            @Override public void err(int code, String message) {
                List<Player.Track> l = new ArrayList<>();
                if (Player.track != null) l.add(Player.track);
                cb.accept(new Queue(l, l.isEmpty() ? -1 : 0));
            }
        });
    }

    static void jumpTo(Queue q, int i) {
        if (i < 0 || i >= q.tracks.size()) return;
        if (UnifiedPlaylist.isActive()) UnifiedPlaylist.jumpTo(i);
        else if (Player.ytm()) YouTubeMusic.jumpTo(i);
        else if (Player.tidal()) Tidal.jumpTo(i);
        else if (Player.local()) LocalMusic.jumpTo(i);
        else Player.playFromActiveQueue(q.tracks, i);
    }

    static void playYtm(List<Widgets.Item> items, int idx, String sourceUri, String sourceTitle) {
        if (items == null || items.isEmpty()) return;
        List<Player.Track> l = new ArrayList<>();
        int target = 0;
        for (int i = 0; i < items.size(); i++) {
            Widgets.Item it = items.get(i);
            if (it != null && it.track != null && YouTubeMusic.isYtm(it.track)) {
                if (i == idx) target = l.size();
                l.add(it.track);
            }
        }
        if (!l.isEmpty()) YouTubeMusic.play(l, target, sourceUri, sourceTitle);
    }

    /** Plays the list from {@code idx}; false when that entry is an album, playlist or artist to open instead. */
    static boolean play(List<Widgets.Item> items, int idx, String ctx) {
        if (items == null || items.isEmpty()) return true;
        Player.beginLoading();
        idx = Math.max(0, Math.min(idx, items.size() - 1));
        Widgets.Item tapped = items.get(idx);
        if (playTrackItems(tapped, items, idx, ctx)) return true;
        if (tapped != null && ("ytm_album".equals(tapped.type) || "ytm_playlist".equals(tapped.type) || "ytm_artist".equals(tapped.type))) {
            return false;
        }
        Widgets.Item cur = items.get(idx);
        Player.playingSourceUri = ctx;
        Player.playingSourceTitle = cur != null ? cur.title : null;
        int from = Math.max(0, idx - 15), to = Math.min(items.size(), idx + 50);
        List<String> uris = new ArrayList<>();
        List<Player.Track> trackSnap = new ArrayList<>();
        int targetPos = -1;
        targetPos = collectQueue(from, to, items, idx, targetPos, uris, trackSnap);
        targetPos = findTapped(targetPos, cur, uris, trackSnap);
        if (uris.isEmpty()) { Player.toast(R.string.playback_failed); return true; }
        Player.setActiveQueue(trackSnap);
        Player.playUris(uris, Math.max(0, targetPos), Player.Track.from(cur.raw));
        return true;
    }

    private static boolean playTrackItems(Widgets.Item tapped, List<Widgets.Item> items, int idx, String ctx) {
        if (tapped != null && tapped.track != null) {
            if (YouTubeMusic.isYtm(tapped.track)) {
                playYtm(items, idx, null, ctx);
                return true;
            }
            if (Tidal.isTidal(tapped.track)) {
                List<Player.Track> tl = new ArrayList<>();
                int target = 0;
                for (int i = 0; i < items.size(); i++) {
                    Widgets.Item it = items.get(i);
                    if (it != null && it.track != null && Tidal.isTidal(it.track)) {
                        if (i == idx) target = tl.size();
                        tl.add(it.track);
                    }
                }
                if (!tl.isEmpty()) Tidal.play(tl, target, ctx, tl.get(target).album);
                return true;
            }
            playLocalItems(items, idx, ctx);
            return true;
        }
        return false;
    }

    private static void playLocalItems(List<Widgets.Item> items, int idx, String ctx) {
        List<Player.Track> l = new ArrayList<>();
        int target = 0;
        for (int i = 0; i < items.size(); i++) {
            Widgets.Item it = items.get(i);
            if (it != null && it.track != null) {
                if (i == idx) target = l.size();
                l.add(it.track);
            }
        }
        String srcTitle = (!l.isEmpty() && target < l.size()) ? l.get(target).album : null;
        LocalMusic.play(l, target, ctx, srcTitle);
    }

    private static int collectQueue(int from, int to, List<Widgets.Item> items, int idx, int targetPos, List<String> uris, List<Player.Track> trackSnap) {
        for (int i = from; i < to; i++) {
            Widgets.Item item = items.get(i);
            String u = item == null ? null : item.uri;
            // Only send valid Spotify playable URIs: a single local/null URI makes PUT /me/player/play fail with 400!
            if (u == null || !(u.startsWith("spotify:track:") || u.startsWith("spotify:episode:"))) continue;
            if (i == idx) targetPos = uris.size();
            uris.add(u);
            Player.Track tr = item.raw != null ? Player.Track.from(item.raw) : null;
            if (tr == null) {
                tr = new Player.Track();
                tr.id = item.id; tr.uri = item.uri; tr.name = item.title; tr.artist = item.subtitle; tr.art = item.image; tr.artSmall = item.image;
            }
            trackSnap.add(tr);
        }
        return targetPos;
    }

    private static int findTapped(int targetPos, Widgets.Item cur, List<String> uris, List<Player.Track> trackSnap) {
        if (targetPos < 0) {
            String cu = cur == null ? null : cur.uri;
            if (cu != null && (cu.startsWith("spotify:track:") || cu.startsWith("spotify:episode:"))) {
                uris.clear();
                uris.add(cu);
                trackSnap.clear();
                Player.Track tr = cur.raw != null ? Player.Track.from(cur.raw) : null;
                if (tr != null) trackSnap.add(tr);
                targetPos = 0;
            }
        }
        return targetPos;
    }
}
