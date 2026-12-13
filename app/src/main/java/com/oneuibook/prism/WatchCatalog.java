package com.oneuibook.prism;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Lists small enough for a watch. Runs on the phone when one is in reach and on the watch itself otherwise; either
 * way the watch only sees titles and positions, and asks for an entry by its position. Main thread only.
 */
final class WatchCatalog {
    private WatchCatalog() {}

    private static final int SHELVES = 10, ITEMS = 25, SONGS = 100;
    private static List<TvCatalog.Section> sections = new ArrayList<>();
    private static TvCatalog.Detail detail;
    private static int load;

    static void answer(Context c, JSONObject q, Consumer<JSONObject> reply) {
        switch (q.optString("cmd")) {
            case "browse": browse(c, "home".equals(q.optString("what")), reply); break;
            case "open": open(c, q.optInt("shelf"), q.optInt("item"), reply); break;
            case "play_song": playSong(c, q.optInt("shelf"), q.optInt("item")); reply.accept(ok(true)); break;
            case "play_opened":
                if (detail != null) { wake(c); detail.play(q.optInt("item"), q.optBoolean("shuffled")); }
                reply.accept(ok(detail != null));
                break;
            default: reply.accept(ok(false));
        }
    }

    static JSONObject ok(boolean ok) {
        try { return new JSONObject().put("ok", ok); } catch (JSONException e) { throw new IllegalStateException(e); }
    }

    private static void browse(Context c, boolean home, Consumer<JSONObject> reply) {
        final int mine = ++load;
        List<TvCatalog.Section> found = new ArrayList<>();
        Runnable finish = () -> {
            if (mine != load) { reply.accept(ok(false)); return; }
            if (!home) found.add(TvCatalog.shared(c));
            sections = new ArrayList<>();
            for (TvCatalog.Section s : found) if (!s.items.isEmpty() && sections.size() < SHELVES) sections.add(s);
            reply.accept(describe());
        };
        if ("local".equals(MainActivity.source(c)) && !LocalMusic.loaded && LocalMusic.hasPermission(c)) {
            LocalMusic.load(c, () -> browse(c, home, reply));
            return;
        }
        if (home) TvCatalog.home(c, found::add, finish); else TvCatalog.library(c, found::add, finish);
    }

    private static JSONObject describe() {
        try {
            JSONArray out = new JSONArray();
            for (TvCatalog.Section s : sections) {
                JSONArray items = new JSONArray();
                for (int i = 0; i < Math.min(ITEMS, s.items.size()); i++) items.put(describe(s.items.get(i)).put("open", TvCatalog.opens(s.items.get(i))));
                out.put(new JSONObject().put("title", s.title).put("items", items));
            }
            return ok(true).put("shelves", out);
        } catch (JSONException e) {
            return ok(false);
        }
    }

    private static JSONObject describe(Widgets.Item i) throws JSONException {
        return new JSONObject().put("t", i.title == null ? "" : i.title).put("s", i.subtitle == null ? "" : i.subtitle)
                .put("a", i.image != null && i.image.startsWith("https://") ? i.image : "");
    }

    private static Widgets.Item at(int shelf, int item) {
        if (shelf < 0 || shelf >= sections.size()) return null;
        List<Widgets.Item> l = sections.get(shelf).items;
        return item < 0 || item >= l.size() ? null : l.get(item);
    }

    private static void open(Context c, int shelf, int item, Consumer<JSONObject> reply) {
        Widgets.Item i = at(shelf, item);
        if (i == null) { reply.accept(ok(false)); return; }
        TvCatalog.detail(c, i, d -> {
            detail = d;
            if (d == null) { reply.accept(ok(false)); return; }
            try {
                JSONArray songs = new JSONArray();
                for (int k = 0; k < Math.min(SONGS, d.songs.size()); k++) songs.put(describe(d.songs.get(k)));
                reply.accept(ok(true).put("title", d.title).put("songs", songs));
            } catch (JSONException e) {
                reply.accept(ok(false));
            }
        });
    }

    private static void playSong(Context c, int shelf, int item) {
        Widgets.Item i = at(shelf, item);
        if (i == null) return;
        List<Widgets.Item> songs = new ArrayList<>();
        for (Widgets.Item x : sections.get(shelf).items) if (!TvCatalog.opens(x)) songs.add(x);
        wake(c);
        SongList.play(songs, Math.max(0, songs.indexOf(i)), sections.get(shelf).title);
    }

    /** The app may be closed: the hidden players have to be running before a song is asked for. */
    private static void wake(Context c) {
        if (FormFactor.isWatch(c)) return;
        LocalMusic.app = YouTubeMusic.app = c.getApplicationContext();
        String s = MainActivity.source(c);
        if ("ytm".equals(s)) YouTubeMusic.wakeForBackground();
        else if ("tidal".equals(s)) TidalWeb.wakeForBackground();
        else if ("spotify".equals(s)) {
            if (SpotifyWeb.web == null || SpotifyWeb.failed) SpotifyWeb.start(Player.activity != null ? Player.activity : c, null);
            SpotifyWeb.wakeForBackground();
            SpotifyWeb.forceActivate();
        }
    }
}
