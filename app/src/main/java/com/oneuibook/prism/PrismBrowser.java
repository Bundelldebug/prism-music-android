package com.oneuibook.prism;

import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaDescription;
import android.media.browse.MediaBrowser.MediaItem;
import android.os.Bundle;
import android.provider.MediaStore;
import android.service.media.MediaBrowserService;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * B1B4: the library for Android Auto (and other media browsers the user allows: the system media controls,
 * assistants). Music on this device only — recently played, smart playlists, albums, artists, all songs — plus
 * shared Prism playlists. Songs are played through the same media session as the phone; voice requests
 * ("play … on Prism") arrive as {@link #playFromSearch}.
 */
public final class PrismBrowser extends MediaBrowserService {
    static PrismBrowser running;

    static final String ROOT = "root", RECENT = "recent", SMART = "smart", ALBUMS = "albums", ARTISTS = "artists",
            SONGS = "songs", SHARED = "shared";
    static final int MAX_ITEMS = 400;

    /** Who may browse: Android Auto, the system media controls, assistants, and Prism itself. */
    static final Set<String> CALLERS = new HashSet<>(java.util.Arrays.asList(
            "com.google.android.projection.gearhead", "com.google.android.carassistant",
            "com.android.systemui", "com.google.android.googlequicksearchbox", "com.google.android.apps.automotive.media",
            "com.android.car.media", "com.google.android.wearable.app", "com.google.android.apps.wearables.maestro.companion"));

    private static final String STYLE_SUPPORTED = "android.media.browse.CONTENT_STYLE_SUPPORTED";
    private static final String STYLE_BROWSABLE = "android.media.browse.CONTENT_STYLE_BROWSABLE_HINT";
    private static final String STYLE_PLAYABLE = "android.media.browse.CONTENT_STYLE_PLAYABLE_HINT";
    private static final int STYLE_LIST = 1, STYLE_GRID = 2;

    @Override public void onCreate() {
        super.onCreate();
        running = this;
        Player.adoptContext(getApplicationContext());
        setSessionToken(LocalMusic.ensureSession(this).getSessionToken());
        if (!LocalMusic.loaded) LocalMusic.load(this, () -> notifyChildrenChanged(ROOT));
    }

    @Override public void onDestroy() {
        running = null;
        super.onDestroy();
    }

    @Override public BrowserRoot onGetRoot(String clientPackageName, int clientUid, Bundle rootHints) {
        if (!allowed(clientPackageName, clientUid)) return null;
        Bundle extras = new Bundle();
        extras.putBoolean(STYLE_SUPPORTED, true);
        extras.putInt(STYLE_BROWSABLE, STYLE_GRID);
        extras.putInt(STYLE_PLAYABLE, STYLE_LIST);
        return new BrowserRoot(ROOT, extras);
    }

    private boolean allowed(String pkg, int uid) {
        if (pkg == null) return false;
        if (pkg.equals(getPackageName()) || uid == android.os.Process.myUid() || uid == android.os.Process.SYSTEM_UID) return true;
        return CALLERS.contains(pkg);
    }

    @Override public void onLoadChildren(String parentId, Result<List<MediaItem>> result) {
        if (!LocalMusic.loaded && LocalMusic.hasPermission(this)) {
            result.detach();
            LocalMusic.load(this, () -> result.sendResult(children(this, parentId)));
            return;
        }
        result.sendResult(children(this, parentId));
    }

    // ------------------------------------------------------------------ the tree
    static List<MediaItem> children(Context c, String parentId) {
        List<MediaItem> out = new ArrayList<>();
        if (parentId == null) return out;
        if (ROOT.equals(parentId)) {
            out.add(folder(c, RECENT, c.getString(R.string.home_recent), null, STYLE_LIST));
            out.add(folder(c, SMART, c.getString(R.string.smart_title), null, STYLE_GRID));
            out.add(folder(c, ALBUMS, c.getString(R.string.lib_albums), null, STYLE_GRID));
            out.add(folder(c, ARTISTS, c.getString(R.string.lib_artists), null, STYLE_GRID));
            out.add(folder(c, SONGS, c.getString(R.string.all_songs), null, STYLE_LIST));
            if (!UnifiedPlaylist.list(c).isEmpty()) out.add(folder(c, SHARED, c.getString(R.string.xfer_shared), null, STYLE_GRID));
            return out;
        }
        switch (parentId) {
            case SMART:
                for (SmartPlaylist p : SmartPlaylist.all(c)) {
                    List<Player.Track> l = p.evaluate(c);
                    out.add(folder(c, SMART + ":" + p.id, p.title(c), c.getString(R.string.smart_limit_n, l.size()), STYLE_LIST));
                }
                return out;
            case ALBUMS:
            case ARTISTS: {
                boolean album = ALBUMS.equals(parentId);
                for (Map.Entry<String, List<Player.Track>> e : LocalMusic.group(album).entrySet()) {
                    Widgets.Item g = LocalMusic.group(e.getKey(), e.getValue(), album);
                    out.add(folder(c, (album ? "album:" : "artist:") + e.getKey(), g.title, album ? g.subtitle : null, STYLE_LIST));
                    if (out.size() >= MAX_ITEMS) break;
                }
                return out;
            }
            case SHARED:
                for (UnifiedPlaylist.Playlist p : UnifiedPlaylist.list(c))
                    out.add(folder(c, SHARED + ":" + p.id, p.name, c.getString(R.string.smart_limit_n, p.tracks.size()), STYLE_LIST));
                return out;
            default:
                break;
        }
        if (parentId.startsWith(SHARED + ":")) {
            UnifiedPlaylist.Playlist p = UnifiedPlaylist.get(c, parentId.substring(SHARED.length() + 1));
            if (p == null) return out;
            for (int i = 0; i < p.tracks.size() && i < MAX_ITEMS; i++) {
                UnifiedPlaylist.Entry e = p.tracks.get(i);
                MediaDescription d = new MediaDescription.Builder().setMediaId(parentId + "|#" + i)
                        .setTitle(e.title).setSubtitle(e.artist).build();
                out.add(new MediaItem(d, MediaItem.FLAG_PLAYABLE));
            }
            return out;
        }
        for (Player.Track t : tracksOf(c, parentId)) {
            out.add(song(c, parentId, t));
            if (out.size() >= MAX_ITEMS) break;
        }
        return out;
    }

    /** The songs a folder holds, in the order they play. */
    static List<Player.Track> tracksOf(Context c, String parentId) {
        if (SONGS.equals(parentId)) {
            List<Player.Track> l = new ArrayList<>(LocalMusic.songs);
            final java.text.Collator col = java.text.Collator.getInstance();
            Collections.sort(l, (a, b) -> col.compare(a.name, b.name));
            return l;
        }
        if (RECENT.equals(parentId)) return LocalHome.recentlyPlayed(Recap.statsById(c));
        if (parentId.startsWith(SMART + ":")) {
            SmartPlaylist p = SmartPlaylist.get(c, parentId.substring(SMART.length() + 1));
            return p == null ? new ArrayList<>() : p.evaluate(c);
        }
        if (parentId.startsWith("album:")) {
            List<Player.Track> l = LocalMusic.tracksFor(parentId.substring(6));
            Collections.sort(l, (a, b) -> a.disc != b.disc ? Integer.compare(a.disc, b.disc)
                    : Integer.compare(a.trackNo == 0 ? Integer.MAX_VALUE : a.trackNo, b.trackNo == 0 ? Integer.MAX_VALUE : b.trackNo));
            return l;
        }
        if (parentId.startsWith("artist:")) return LocalMusic.tracksFor(parentId.substring(7));
        return new ArrayList<>();
    }

    private static Bitmap smallBrowserIcon(Bitmap src) {
        if (src == null || src.isRecycled()) return null;
        int w = src.getWidth(), h = src.getHeight();
        if (w <= 0 || h <= 0) return null;
        if (w <= 64 && h <= 64) return src;
        float sc = 64f / Math.max(w, h);
        try {
            return Bitmap.createScaledBitmap(src, Math.max(1, Math.round(w * sc)), Math.max(1, Math.round(h * sc)), true);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static MediaItem folder(Context c, String id, String title, String sub, int childStyle) {
        Bundle extras = new Bundle();
        extras.putInt(STYLE_BROWSABLE, childStyle == STYLE_GRID ? STYLE_GRID : STYLE_LIST);
        extras.putInt(STYLE_PLAYABLE, STYLE_LIST);
        MediaDescription.Builder b = new MediaDescription.Builder().setMediaId(id).setTitle(title).setSubtitle(sub).setExtras(extras);
        List<Player.Track> first = id.startsWith("album:") || id.startsWith("artist:") || id.startsWith(SMART + ":") ? tracksOf(c, id) : null;
        Bitmap art = first == null || first.isEmpty() ? null : smallBrowserIcon(Img.cached(first.get(0).artSmall));
        if (art != null) b.setIconBitmap(art);
        return new MediaItem(b.build(), MediaItem.FLAG_BROWSABLE);
    }

    private static MediaItem song(Context c, String parentId, Player.Track t) {
        MediaDescription.Builder b = new MediaDescription.Builder().setMediaId(parentId + "|" + t.id)
                .setTitle(t.name).setSubtitle(t.artist).setDescription(t.album);
        Bitmap art = smallBrowserIcon(Img.cached(t.artSmall));
        if (art != null) b.setIconBitmap(art);
        return new MediaItem(b.build(), MediaItem.FLAG_PLAYABLE);
    }

    // ------------------------------------------------------------------ playing
    /** "parent|songId" plays that song with the rest of its folder queued after it. */
    static void playMediaId(Context c, String mediaId) { playMediaId(c, mediaId, 0L); }

    static void playMediaId(Context c, String mediaId, long seekMs) {
        Player.adoptContext(c.getApplicationContext());
        if (mediaId == null) return;
        int bar = mediaId.lastIndexOf('|');
        String parent = bar < 0 ? mediaId : mediaId.substring(0, bar);
        String song = bar < 0 ? null : mediaId.substring(bar + 1);
        if (parent.startsWith(SHARED + ":")) {
            UnifiedPlaylist.Playlist p = UnifiedPlaylist.get(c, parent.substring(SHARED.length() + 1));
            int at = 0;
            try { if (song != null && song.startsWith("#")) at = Integer.parseInt(song.substring(1)); } catch (NumberFormatException ignored) {}
            if (p != null && !p.tracks.isEmpty()) UnifiedPlaylist.play(p, Math.max(0, Math.min(at, p.tracks.size() - 1)), false);
            return;
        }
        Runnable go = () -> {
            List<Player.Track> list = tracksOf(c, parent);
            if (list.isEmpty()) return;
            int idx = 0;
            for (int i = 0; song != null && i < list.size(); i++) if (song.equals(list.get(i).id)) { idx = i; break; }
            LocalMusic.play(list, idx, parent.startsWith("album:") ? parent.substring(6) : null, null, Math.max(0L, seekMs));
        };
        if (LocalMusic.loaded) go.run(); else LocalMusic.load(c, go);
    }

    /** Play with nothing chosen (the car's play button on a fresh start): everything on the device, shuffled. */
    static void playSomething(Context c) {
        Player.adoptContext(c.getApplicationContext());
        Runnable go = () -> {
            if (LocalMusic.songs.isEmpty()) return;
            List<Player.Track> all = new ArrayList<>(LocalMusic.songs);
            Collections.shuffle(all);
            LocalMusic.play(all, 0, null, null);
        };
        if (LocalMusic.loaded) go.run(); else LocalMusic.load(c, go);
    }

    /** A spoken request. An empty one plays something; otherwise the best match on this device. */
    static void playFromSearch(Context c, String query, Bundle extras) { playFromSearch(c, query, extras, true); }

    /** @param sayNone show a note when nothing matches (off where the search page already shows that) */
    static void playFromSearch(Context c, String query, Bundle extras, boolean sayNone) {
        Player.adoptContext(c.getApplicationContext());
        Runnable go = () -> {
            if (query == null || query.trim().isEmpty()) { playSomething(c); return; }
            List<Player.Track> hits = search(query, extras);
            if (hits.isEmpty()) { if (sayNone) Player.toast(c.getString(R.string.voice_none, query)); return; }
            LocalMusic.play(hits, 0, null, null);
        };
        if (LocalMusic.loaded) go.run(); else LocalMusic.load(c, go);
    }

    /**
     * Songs for a spoken or typed request. Assistants say what was asked for (artist, album or song) in the extras;
     * without them the words are matched against titles, artists and albums — whole albums and artists come in
     * their own order, single songs first.
     */
    static List<Player.Track> search(String query, Bundle extras) {
        String focus = extras == null ? null : extras.getString(MediaStore.EXTRA_MEDIA_FOCUS);
        String artist = extras == null ? null : extras.getString(MediaStore.EXTRA_MEDIA_ARTIST);
        String album = extras == null ? null : extras.getString(MediaStore.EXTRA_MEDIA_ALBUM);
        String title = extras == null ? null : extras.getString(MediaStore.EXTRA_MEDIA_TITLE);
        List<Player.Track> out = new ArrayList<>();
        if (MediaStore.Audio.Artists.ENTRY_CONTENT_TYPE.equals(focus) && artist != null) return byField(artist, 1);
        if (MediaStore.Audio.Albums.ENTRY_CONTENT_TYPE.equals(focus) && album != null) return sortedAlbum(byField(album, 2));
        if (title != null && !title.isEmpty()) {
            for (Player.Track t : LocalMusic.songs)
                if (same(t.name, title) && (artist == null || contains(t.artist, artist))) out.add(t);
            if (!out.isEmpty()) return out;
        }
        String q = norm(query);
        if (q.isEmpty()) return out;
        List<Player.Track> exactTitle = new ArrayList<>(), titleHit = new ArrayList<>(), artistHit = new ArrayList<>(), albumHit = new ArrayList<>();
        for (Player.Track t : LocalMusic.songs) {
            String n = norm(t.name), a = norm(t.artist), al = norm(t.album);
            if (n.equals(q) || q.equals(n + " " + a) || q.equals(a + " " + n)) exactTitle.add(t);
            else if (!n.isEmpty() && (n.contains(q) || q.contains(n) && n.length() > 2)) titleHit.add(t);
            else if (!a.isEmpty() && (a.equals(q) || a.contains(q))) artistHit.add(t);
            else if (!al.isEmpty() && (al.equals(q) || al.contains(q))) albumHit.add(t);
        }
        out.addAll(exactTitle);
        out.addAll(titleHit);
        if (out.isEmpty() && !albumHit.isEmpty() && artistHit.isEmpty()) return sortedAlbum(albumHit);
        out.addAll(artistHit);
        out.addAll(albumHit);
        return out;
    }

    private static List<Player.Track> byField(String value, int field) {
        List<Player.Track> out = new ArrayList<>();
        for (Player.Track t : LocalMusic.songs) if (contains(field == 1 ? t.artist : t.album, value)) out.add(t);
        return out;
    }

    private static List<Player.Track> sortedAlbum(List<Player.Track> l) {
        Collections.sort(l, (a, b) -> {
            int c = String.valueOf(a.albumUri).compareTo(String.valueOf(b.albumUri));
            if (c != 0) return c;
            if (a.disc != b.disc) return Integer.compare(a.disc, b.disc);
            return Integer.compare(a.trackNo == 0 ? Integer.MAX_VALUE : a.trackNo, b.trackNo == 0 ? Integer.MAX_VALUE : b.trackNo);
        });
        return l;
    }

    static String norm(String s) {
        return PlaylistTransfer.norm(s == null ? "" : s.toLowerCase(Locale.ROOT));
    }

    private static boolean same(String a, String b) { return norm(a).equals(norm(b)); }

    private static boolean contains(String hay, String needle) {
        String h = norm(hay), n = norm(needle);
        return !n.isEmpty() && h.contains(n);
    }
}
