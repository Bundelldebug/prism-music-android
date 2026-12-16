package com.oneuibook.prism;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.media.tv.TvContract;
import android.net.Uri;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * B1B4: Prism on the Android TV home screen — a "Prism" row (recently played, smart playlists, albums) and a
 * "continue listening" card in Watch Next for the song that was stopped part-way. Music on this device only.
 * Cards open {@link TvActivity} with {@link #ACTION_PLAY} and a {@link PrismBrowser} media id.
 */
final class TvHome {
    private TvHome() {}

    static final String ACTION_PLAY = "com.oneuibook.prism.PLAY_MEDIA";
    static final String EXTRA_MEDIA = "media_id";
    private static final String PREF_CHANNEL = "tv_channel_id";
    private static final String WATCH_NEXT_ID = "prism_continue";
    private static final long MIN_GAP_MS = 10 * 60_000L;
    private static final int MAX_SONGS = 6, MAX_ALBUMS = 6;
    private static long lastSync;

    /** Rebuilds the row; at most every ten minutes unless forced. Any thread; the work runs on Spotify.IO. */
    static void sync(Context c, boolean force) {
        long now = System.currentTimeMillis();
        if (!FormFactor.isTv(c) || (!force && now - lastSync < MIN_GAP_MS)) return;
        lastSync = now;
        Context app = c.getApplicationContext();
        Spotify.IO.execute(() -> {
            try { rebuild(app); } catch (Throwable ignored) {}
        });
    }

    /** Media id of a card the user picked on the home screen, or null when the intent is something else. */
    static String mediaIdOf(Intent i) {
        if (i == null || !ACTION_PLAY.equals(i.getAction())) return null;
        String id = i.getStringExtra(EXTRA_MEDIA);
        if (id == null || id.length() > 400) return null;
        // only folders of our own tree; anything else could ask for something we never offered
        for (String p : new String[]{PrismBrowser.RECENT, PrismBrowser.SMART + ":", "album:", PrismBrowser.SONGS})
            if (id.startsWith(p)) return id;
        return null;
    }

    // ------------------------------------------------------------------ the row
    static final class Card {
        String mediaId, title, sub, art;
        int type;
        long duration;
    }

    /** What the row shows: recently played songs, smart playlists that have songs, then recent albums. Pure. */
    static List<Card> cards(Context c, Map<String, long[]> stats) {
        List<Card> out = new ArrayList<>();
        List<Player.Track> recent = LocalHome.recentlyPlayed(stats);
        for (int i = 0; i < Math.min(MAX_SONGS, recent.size()); i++) {
            Player.Track t = recent.get(i);
            Card k = new Card();
            k.mediaId = PrismBrowser.RECENT + "|" + t.id;
            k.title = t.name;
            k.sub = t.artist;
            k.art = t.art;
            k.type = TvContract.PreviewPrograms.TYPE_TRACK;
            k.duration = t.duration;
            out.add(k);
        }
        long now = System.currentTimeMillis();
        for (SmartPlaylist p : SmartPlaylist.all(c)) {
            List<Player.Track> songs = p.evaluate(LocalMusic.songs, stats, now);
            if (songs.isEmpty()) continue;
            Card k = new Card();
            k.mediaId = PrismBrowser.SMART + ":" + p.id;
            k.title = p.title(c);
            k.sub = c.getString(R.string.smart_limit_n, songs.size());
            k.art = songs.get(0).art;
            k.type = TvContract.PreviewPrograms.TYPE_PLAYLIST;
            out.add(k);
        }
        List<Widgets.Item> albums = LocalHome.showcaseAlbums(stats);
        for (int i = 0; i < Math.min(MAX_ALBUMS, albums.size()); i++) {
            Widgets.Item a = albums.get(i);
            Card k = new Card();
            k.mediaId = "album:" + a.uri;
            k.title = a.title;
            k.sub = a.subtitle;
            k.art = a.image;
            k.type = TvContract.PreviewPrograms.TYPE_ALBUM;
            out.add(k);
        }
        return out;
    }

    private static void rebuild(Context c) throws Exception {
        if (!LocalMusic.loaded) {
            CountDownLatch done = new CountDownLatch(1);
            Spotify.MAIN.post(() -> LocalMusic.load(c, done::countDown));
            if (!done.await(20, TimeUnit.SECONDS)) return;
        }
        List<Card> list = cards(c, Recap.statsById(c));
        long channel = ensureChannel(c);
        if (channel < 0) return;
        ContentResolver cr = c.getContentResolver();
        cr.delete(TvContract.buildPreviewProgramsUriForChannel(channel), null, null);
        int weight = list.size();
        for (Card k : list) {
            ContentValues v = new ContentValues();
            v.put(TvContract.PreviewPrograms.COLUMN_CHANNEL_ID, channel);
            v.put(TvContract.PreviewPrograms.COLUMN_TYPE, k.type);
            v.put(TvContract.PreviewPrograms.COLUMN_TITLE, k.title);
            v.put(TvContract.PreviewPrograms.COLUMN_SHORT_DESCRIPTION, k.sub);
            v.put(TvContract.PreviewPrograms.COLUMN_AUTHOR, k.sub);
            v.put(TvContract.PreviewPrograms.COLUMN_POSTER_ART_ASPECT_RATIO, TvContract.PreviewPrograms.ASPECT_RATIO_1_1);
            Uri art = posterUri(c, k.art);
            if (art != null) v.put(TvContract.PreviewPrograms.COLUMN_POSTER_ART_URI, art.toString());
            v.put(TvContract.PreviewPrograms.COLUMN_INTENT_URI, playIntent(c, k.mediaId).toUri(Intent.URI_INTENT_SCHEME));
            v.put(TvContract.PreviewPrograms.COLUMN_INTERNAL_PROVIDER_ID, k.mediaId);
            v.put(TvContract.PreviewPrograms.COLUMN_WEIGHT, weight--);
            if (k.duration > 0) v.put(TvContract.PreviewPrograms.COLUMN_DURATION_MILLIS, (int) Math.min(Integer.MAX_VALUE, k.duration));
            cr.insert(TvContract.PreviewPrograms.CONTENT_URI, v);
        }
    }

    /** Our one preview channel; made (with the app icon as its logo) the first time. -1 when the TV has no provider. */
    private static long ensureChannel(Context c) {
        ContentResolver cr = c.getContentResolver();
        long id = MainActivity.prefs(c).getLong(PREF_CHANNEL, -1);
        if (id >= 0) {
            try (Cursor cur = cr.query(TvContract.buildChannelUri(id), new String[]{TvContract.Channels._ID}, null, null, null)) {
                if (cur != null && cur.moveToFirst()) return id;
            } catch (Exception ignored) {}
        }
        ContentValues v = new ContentValues();
        v.put(TvContract.Channels.COLUMN_TYPE, TvContract.Channels.TYPE_PREVIEW);
        v.put(TvContract.Channels.COLUMN_DISPLAY_NAME, c.getString(R.string.app_name));
        v.put(TvContract.Channels.COLUMN_APP_LINK_INTENT_URI, new Intent(c, TvActivity.class).toUri(Intent.URI_INTENT_SCHEME));
        v.put(TvContract.Channels.COLUMN_INTERNAL_PROVIDER_ID, "prism_home");
        Uri made;
        try { made = cr.insert(TvContract.Channels.CONTENT_URI, v); } catch (Exception e) { return -1; }
        if (made == null) return -1;
        id = ContentUris.parseId(made);
        MainActivity.prefs(c).edit().putLong(PREF_CHANNEL, id).apply();
        try (OutputStream o = cr.openOutputStream(TvContract.buildChannelLogoUri(id))) {
            Drawable d = c.getPackageManager().getApplicationIcon(c.getPackageName());
            Bitmap b = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888);
            d.setBounds(0, 0, 256, 256);
            d.draw(new Canvas(b));
            if (o != null) b.compress(Bitmap.CompressFormat.PNG, 100, o);
        } catch (Exception ignored) {}
        // the first channel of an app becomes its default row; this asks the launcher to show it
        try { TvContract.requestChannelBrowsable(c, id); } catch (Exception ignored) {}
        return id;
    }

    static Intent playIntent(Context c, String mediaId) {
        return new Intent(c, TvActivity.class).setAction(ACTION_PLAY).putExtra(EXTRA_MEDIA, mediaId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    // ------------------------------------------------------------------ continue listening
    /** Called when the TV app goes to the background: a device song stopped part-way gets a Watch Next card. */
    static void updateContinue(Context c) {
        if (!FormFactor.isTv(c)) return;
        Player.Track t = Player.track;
        long pos = Player.position();
        boolean show = t != null && LocalMusic.isLocal(t) && !Player.playing && pos > 15_000 && t.duration - pos > 20_000;
        String mediaId = show ? "album:" + t.albumUri + "|" + t.id : null;
        String art = show ? t.art : null;
        String title = show ? t.name : null, artist = show ? t.artist : null;
        long duration = show ? t.duration : 0;
        Context app = c.getApplicationContext();
        Spotify.IO.execute(() -> {
            try {
                ContentResolver cr = app.getContentResolver();
                cr.delete(TvContract.WatchNextPrograms.CONTENT_URI,
                        TvContract.WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID + "=?", new String[]{WATCH_NEXT_ID});
                if (!show) return;
                ContentValues v = new ContentValues();
                v.put(TvContract.WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE, TvContract.WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE);
                v.put(TvContract.WatchNextPrograms.COLUMN_TYPE, TvContract.PreviewPrograms.TYPE_TRACK);
                v.put(TvContract.WatchNextPrograms.COLUMN_TITLE, title);
                v.put(TvContract.WatchNextPrograms.COLUMN_SHORT_DESCRIPTION, artist);
                v.put(TvContract.WatchNextPrograms.COLUMN_AUTHOR, artist);
                v.put(TvContract.WatchNextPrograms.COLUMN_POSTER_ART_ASPECT_RATIO, TvContract.PreviewPrograms.ASPECT_RATIO_1_1);
                Uri a = posterUri(app, art);
                if (a != null) v.put(TvContract.WatchNextPrograms.COLUMN_POSTER_ART_URI, a.toString());
                v.put(TvContract.WatchNextPrograms.COLUMN_DURATION_MILLIS, (int) Math.min(Integer.MAX_VALUE, duration));
                v.put(TvContract.WatchNextPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS, (int) Math.min(Integer.MAX_VALUE, pos));
                v.put(TvContract.WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS, System.currentTimeMillis());
                v.put(TvContract.WatchNextPrograms.COLUMN_INTENT_URI,
                        playIntent(app, mediaId).putExtra("seek_ms", pos).toUri(Intent.URI_INTENT_SCHEME));
                v.put(TvContract.WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID, WATCH_NEXT_ID);
                cr.insert(TvContract.WatchNextPrograms.CONTENT_URI, v);
            } catch (Throwable ignored) {}
        });
    }

    // ------------------------------------------------------------------ cover pictures
    /**
     * The launcher draws the cards itself, so it needs a picture it can open: web covers as they are, device
     * covers copied to a PNG that {@link TvArtProvider} hands out read-only. Worker thread.
     */
    static Uri posterUri(Context c, String art) {
        if (art == null || art.isEmpty()) return null;
        if (art.startsWith("https://")) return Uri.parse(art);
        try {
            String name = hash(art) + ".png";
            File f = new File(TvArtProvider.dir(c), name);
            if (!f.exists()) {
                Bitmap b = bitmapNow(art);
                if (b == null) return null;
                File tmp = new File(f.getPath() + ".tmp");
                try (FileOutputStream o = new FileOutputStream(tmp)) {
                    Bitmap.createScaledBitmap(b, 400, 400, true).compress(Bitmap.CompressFormat.PNG, 100, o);
                }
                if (!tmp.renameTo(f)) { tmp.delete(); return null; }
            }
            return new Uri.Builder().scheme(ContentResolver.SCHEME_CONTENT).authority(TvArtProvider.AUTHORITY).appendPath(name).build();
        } catch (Exception e) {
            return null;
        }
    }

    private static Bitmap bitmapNow(String art) throws InterruptedException {
        final Bitmap[] out = new Bitmap[1];
        CountDownLatch got = new CountDownLatch(1);
        Img.load(art, b -> { out[0] = b; got.countDown(); });
        got.await(8, TimeUnit.SECONDS);
        return out[0];
    }

    static String hash(String s) throws Exception {
        byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes("UTF-8"));
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 12; i++) b.append(String.format("%02x", d[i]));
        return b.toString();
    }
}
