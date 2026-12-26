package com.oneuibook.prism;

import android.graphics.RectF;
import android.view.View;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** B1C8: holding the card (or row) of an album or playlist plays or queues it without opening it first. */
final class CardMenu {
    private CardMenu() {}

    static void attach(View card, Widgets.Item item) {
        if (!(card.getContext() instanceof MainActivity) || !offers(item)) return;
        card.setOnLongClickListener(v -> {
            open((MainActivity) v.getContext(), item, v);
            return true;
        });
    }

    /** Lists of songs that can be fetched from here: not songs, a service's artists, or names out of the history. */
    static boolean offers(Widgets.Item i) {
        if (i == null || i.track != null || i.action != null || i.type == null) return false;
        String uri = i.uri == null ? "" : i.uri;
        switch (i.type) {
            case "lalbum": case "lartist": return !uri.isEmpty();
            case "upl": case "smart": case "album": case "playlist": case "tidal_album": case "tidal_playlist":
                return i.id != null && !i.id.isEmpty();
            case "ytm_album": case "ytm_playlist":
                return uri.startsWith("ytm:browse:") || (i.id != null && !i.id.isEmpty());
            default: return false;
        }
    }

    static List<GlassMenu.Entry> entries(MainActivity m, Widgets.Item item) {
        List<GlassMenu.Entry> entries = new ArrayList<>();
        entries.add(new GlassMenu.Entry(m.getString(R.string.play), Icons.PLAY_SMALL, false, () -> start(m, item, false)));
        entries.add(new GlassMenu.Entry(m.getString(R.string.shuffle), Icons.SHUFFLE, false,
                () -> start(m, item, true)));
        if (TrackActions.canEnqueueAll()) {
            entries.add(new GlassMenu.Entry(m.getString(R.string.menu_play_next), Icons.PLAY_NEXT, false,
                    () -> songs(m, item, true, d -> TrackActions.enqueue(MainActivity.songsOf(d.songs), d.title, true))));
            if (Player.track != null) entries.add(new GlassMenu.Entry(m.getString(R.string.add_to_queue), Icons.ADD_QUEUE, false,
                    () -> songs(m, item, true, d -> TrackActions.enqueue(MainActivity.songsOf(d.songs), d.title, false))));
        }
        return entries;
    }

    /** Shuffling needs every song first; playing in order starts with the first page of a long list. */
    static void start(MainActivity m, Widgets.Item item, boolean shuffle) {
        songs(m, item, shuffle, d -> play(m, item, d, shuffle));
    }

    private static void play(MainActivity m, Widgets.Item item, TvCatalog.Detail d, boolean shuffle) {
        int from = shuffle ? (int) (Math.random() * d.songs.size()) : 0;
        boolean onDevice = item.type.startsWith("l") || "smart".equals(item.type);
        if (!onDevice) {
            if (shuffle) d.play(from, true);
            else d.playAsItLoads();
            return;
        }
        Player.shuffle = shuffle;
        m.playList(d.songs, from, item.uri);
    }

    static void open(MainActivity m, Widgets.Item item, View card) {
        float[] o = Glass.abs(card);
        float half = Ui.dpf(24), x = o[0] + Math.min(card.getWidth(), Ui.dpf(120)) / 2f, y = o[1] + Math.min(card.getHeight(), card.getWidth()) / 2f;
        GlassMenu.show(m, new RectF(x - half, y - half, x + half, y + half), entries(m, item));
    }

    private static void songs(MainActivity m, Widgets.Item item, boolean whole, Consumer<TvCatalog.Detail> then) {
        boolean[] here = {false};
        Spotify.MAIN.postDelayed(() -> { if (!here[0]) Player.toast(R.string.loading); }, 500);
        Consumer<TvCatalog.Detail> got = d -> {
            here[0] = true;
            if (m.isDestroyed()) return;
            if (d == null) Player.toast(R.string.load_failed);
            else if (d.songs.isEmpty()) Player.toast(R.string.empty);
            else then.accept(d);
        };
        SmartPlaylist smart = "smart".equals(item.type) ? SmartPlaylist.get(m, item.id) : null;
        if (smart == null) { TvCatalog.detail(m, item, whole, got); return; }
        TvCatalog.Detail d = new TvCatalog.Detail();
        d.title = smart.title(m);
        for (Player.Track t : smart.evaluate(LocalMusic.songs, Recap.statsById(m), System.currentTimeMillis())) d.songs.add(LocalMusic.item(t));
        got.accept(d);
    }
}
