package com.oneuibook.prism;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** What the TV screens show, read from whichever music service is selected. Callbacks run on the main thread. */
final class TvCatalog {
    private TvCatalog() {}

    /** One shelf. */
    static final class Section {
        final String title;
        final List<Widgets.Item> items;
        Section(String title, List<Widgets.Item> items) { this.title = title; this.items = items; }
    }

    /** An opened album, playlist or artist. */
    static final class Detail {
        String title = "", subtitle = "", meta = "", image = "";
        final List<Widgets.Item> songs = new ArrayList<>();
        final List<Section> shelves = new ArrayList<>();
        /** A shared playlist plays through its own queue, which changes service from song to song. */
        UnifiedPlaylist.Playlist shared;

        /** Hears of the further pages of a long list. */
        Consumer<List<Widgets.Item>> more;

        /** Plays from the top at once; the pages still loading join the queue, unless it has been changed by then. */
        void playAsItLoads() {
            play(0, false);
            int[] expected = {songs.size()};
            Player.Track first = songs.isEmpty() ? null : songs.get(0).track;
            if (first == null || !YouTubeMusic.isYtm(first)) return;
            more = page -> {
                List<Player.Track> queue = YouTubeMusic.queue;
                if (queue.size() != expected[0] || !first.id.equals(queue.get(0).id)) { more = null; return; }
                List<Player.Track> added = MainActivity.songsOf(page);
                YouTubeMusic.enqueue(added, false);
                expected[0] += added.size();
            };
        }

        void play(int from, boolean shuffled) {
            if (songs.isEmpty()) return;
            if (shared != null) { UnifiedPlaylist.play(shared, from, shuffled); return; }
            List<Widgets.Item> l = new ArrayList<>(songs);
            if (shuffled) java.util.Collections.shuffle(l);
            SongList.play(l, shuffled ? 0 : from, title);
        }
    }

    /** {@code add} may run several times as parts arrive; {@code done} once, after the last. */
    static void home(Context c, Consumer<Section> add, Runnable done) {
        String source = MainActivity.source(c);
        if ("ytm".equals(source)) {
            YouTubeMusic.fetchHomeSteps(m -> addAll(c, m, add), done);
        } else if ("tidal".equals(source)) {
            Tidal.fetchHome(m -> { addAll(c, m, add); done.run(); });
        } else if ("local".equals(source)) {
            localSections(c, true, add);
            done.run();
        } else {
            Steps steps = new Steps(done);
            steps.get("/me/player/recently-played?limit=50", o -> add(add, c, R.string.lib_recent, albumsOf(o.optJSONArray("items"))));
            steps.get("/me/top/tracks?limit=20&time_range=short_term", o -> add(add, c, R.string.recap_top_tracks, Pages.items(o.optJSONArray("items"))));
            steps.get("/me/playlists?limit=50", o -> add(add, c, R.string.lib_playlists, Pages.items(o.optJSONArray("items"))));
            steps.get("/me/top/artists?limit=15&time_range=medium_term", o -> add(add, c, R.string.home_artists, Pages.items(o.optJSONArray("items"))));
            steps.start();
        }
    }

    static void library(Context c, Consumer<Section> add, Runnable done) {
        String source = MainActivity.source(c);
        Steps steps = new Steps(done);
        if ("ytm".equals(source)) {
            steps.list(R.string.lib_liked, "VLLM", c, add);
            steps.list(R.string.lib_playlists, "FEmusic_liked_playlists", c, add);
            steps.list(R.string.lib_albums, "FEmusic_liked_albums", c, add);
            steps.list(R.string.lib_artists, "FEmusic_library_corpus_track_artists", c, add);
            steps.list(R.string.lib_recent, "FEmusic_history", c, add);
        } else if ("tidal".equals(source)) {
            int[] titles = {R.string.lib_liked, R.string.lib_playlists, R.string.lib_albums, R.string.lib_artists};
            String[] kinds = {"tracks", "playlists", "albums", "artists"};
            for (int i = 0; i < kinds.length; i++) {
                final int title = titles[i];
                final String kind = kinds[i];
                steps.add(next -> Tidal.fetchCollection(kind, l -> { add(add, c, title, l); next.run(); }));
            }
        } else if ("local".equals(source)) {
            localSections(c, false, add);
        } else {
            steps.get("/me/tracks?limit=50", o -> add(add, c, R.string.lib_liked, Pages.items(o.optJSONArray("items"))));
            steps.get("/me/playlists?limit=50", o -> add(add, c, R.string.lib_playlists, Pages.items(o.optJSONArray("items"))));
            steps.get("/me/albums?limit=50", o -> add(add, c, R.string.lib_albums, Pages.items(o.optJSONArray("items"))));
            steps.get("/me/following?type=artist&limit=50", o -> {
                JSONObject a = o.optJSONObject("artists");
                add(add, c, R.string.lib_artists, Pages.items(a == null ? null : a.optJSONArray("items")));
            });
        }
        steps.start();
    }

    /** Playlists mixing songs of every service, kept on this device. */
    static Section shared(Context c) {
        List<Widgets.Item> l = new ArrayList<>();
        for (UnifiedPlaylist.Playlist p : UnifiedPlaylist.list(c)) {
            Widgets.Item i = new Widgets.Item();
            i.type = "upl";
            i.id = p.id;
            i.uri = "upl:" + p.id;
            i.title = p.name;
            i.count = p.tracks.size();
            i.image = p.coverArt();
            l.add(i);
        }
        return new Section(c.getString(R.string.upl_title), l);
    }

    static void charts(Context c, Consumer<Section> add, Runnable done) {
        if (!"ytm".equals(MainActivity.source(c))) { done.run(); return; }
        YouTubeMusic.fetchExploreCharts(l -> {
            List<Widgets.Item> songs = new ArrayList<>(), rest = new ArrayList<>();
            if (l != null) for (Widgets.Item i : l) (i.track != null ? songs : rest).add(i);
            add(add, c, R.string.ytm_charts, songs);
            add(add, c, R.string.exp_discover_albums, rest);
            done.run();
        });
    }

    /** B1E1: the listener's own playlists come first, whatever service is chosen, like on the phone. */
    static void search(Context c, String query, Consumer<List<Section>> cb) {
        List<Section> own = new ArrayList<>();
        add(own::add, c, R.string.search_my_playlists, Pages.playlistSearch(c, query));
        searchSource(c, query, l -> {
            if (l == null && own.isEmpty()) { cb.accept(null); return; }
            if (l != null) own.addAll(l);
            cb.accept(own);
        });
    }

    private static void searchSource(Context c, String query, Consumer<List<Section>> cb) {
        String source = MainActivity.source(c);
        List<Section> out = new ArrayList<>();
        Consumer<Section> add = out::add;
        if ("ytm".equals(source)) {
            YouTubeMusic.searchAll(query, b -> {
                if (b != null) {
                    add(add, c, R.string.songs, b.tracks);
                    add(add, c, R.string.artists, b.artists);
                    add(add, c, R.string.albums, b.albums);
                    add(add, c, R.string.playlists, b.playlists);
                    add(add, c, R.string.tv_videos, b.videos);
                }
                cb.accept(out);
            });
        } else if ("tidal".equals(source)) {
            Tidal.search(query, b -> {
                if (b != null) {
                    add(add, c, R.string.songs, b.tracks);
                    add(add, c, R.string.artists, b.artists);
                    add(add, c, R.string.albums, b.albums);
                    add(add, c, R.string.playlists, b.playlists);
                }
                cb.accept(out);
            });
        } else if ("local".equals(source)) {
            String q = query.toLowerCase(java.util.Locale.ROOT);
            add(add, c, R.string.songs, matching(Pages.localSongs(), q));
            add(add, c, R.string.albums, matching(Pages.localGroups(true), q));
            add(add, c, R.string.artists, matching(Pages.localGroups(false), q));
            cb.accept(out);
        } else {
            Spotify.get("/search?type=track,artist,album,playlist&limit=8&q=" + Spotify.enc(query), new Spotify.Cb() {
                @Override public void ok(JSONObject o) {
                    String[] keys = {"tracks", "artists", "albums", "playlists"};
                    int[] titles = {R.string.songs, R.string.artists, R.string.albums, R.string.playlists};
                    for (int i = 0; i < keys.length; i++) {
                        JSONObject part = o.optJSONObject(keys[i]);
                        add(add, c, titles[i], Pages.items(part == null ? null : part.optJSONArray("items")));
                    }
                    cb.accept(out);
                }
                @Override public void err(int code, String message) { cb.accept(null); }
            });
        }
    }

    /** True for an entry that opens a page instead of playing. */
    static boolean opens(Widgets.Item i) {
        return i.track == null && !"track".equals(i.type) && !"episode".equals(i.type);
    }

    static void detail(Context c, Widgets.Item item, Consumer<Detail> cb) { detail(c, item, false, cb); }

    /** {@code whole}: a long YouTube Music list is handed over once every page is in, not after the first. */
    static void detail(Context c, Widgets.Item item, boolean whole, Consumer<Detail> cb) {
        String uri = item.uri == null ? "" : item.uri, type = item.type == null ? "" : item.type;
        Detail d = new Detail();
        d.title = Widgets.nonEmpty(item.title, "");
        d.subtitle = Widgets.nonEmpty(item.subtitle, "");
        d.image = Widgets.nonEmpty(item.image, "");
        if ("smart".equals(type)) {
            SmartPlaylist p = SmartPlaylist.get(c, item.id);
            if (p == null) { cb.accept(null); return; }
            d.title = p.title(c);
            for (Player.Track t : p.evaluate(c)) d.songs.add(LocalMusic.item(t));
            cb.accept(d);
        } else if (type.startsWith("lalbum")) {
            d.songs.addAll(LocalHome.albumSongs(uri));
            cb.accept(d);
        } else if (type.startsWith("lartist")) {
            for (Player.Track t : LocalMusic.tracksFor(uri)) d.songs.add(LocalMusic.item(t));
            cb.accept(d);
        } else if ("upl".equals(type)) {
            UnifiedPlaylist.Playlist p = UnifiedPlaylist.get(c, item.id);
            d.shared = p;
            if (p != null) for (UnifiedPlaylist.Entry e : p.tracks) d.songs.add(entryItem(e));
            cb.accept(d);
        } else if (type.startsWith("ytm_") || uri.startsWith("ytm:browse:")) {
            String id = uri.startsWith("ytm:browse:") ? uri.substring(11) : item.id;
            YouTubeMusic.fetchDetail(id, d.title, d.subtitle, d.image, type, y -> {
                if (y == null) { cb.accept(null); return; }
                describe(d, y.title, y.subtitle, y.meta, y.image);
                d.songs.addAll(y.tracks);
                addShelves(c, y.shelves, d);
                cb.accept(d);
            }, whole ? null : more -> {
                if (more == null) return;
                d.songs.addAll(more);
                if (d.more != null) d.more.accept(more);
            });
        } else if (type.startsWith("tidal_") || uri.startsWith("tidal:")) {
            Tidal.fetchDetail(type, item.id, t -> {
                if (t == null) { cb.accept(null); return; }
                describe(d, t.title, t.subtitle, t.meta, t.image);
                d.songs.addAll(t.tracks);
                addShelves(c, t.shelves, d);
                cb.accept(d);
            });
        } else {
            spotifyDetail(c, item, type, d, cb);
        }
    }

    private static void spotifyDetail(Context c, Widgets.Item item, String type, Detail d, Consumer<Detail> cb) {
        Spotify.IO.execute(() -> {
            boolean ok = false;
            try {
                if ("artist".equals(type)) readArtist(c, item, d);
                else readList(item, "album".equals(type), d);
                ok = !d.songs.isEmpty() || !d.shelves.isEmpty();
            } catch (Exception ignored) {}
            final boolean loaded = ok;
            Spotify.MAIN.post(() -> cb.accept(loaded ? d : null));
        });
    }

    private static void readList(Widgets.Item item, boolean album, Detail d) throws Exception {
        JSONObject o = Spotify.callCached((album ? "/albums/" : "/playlists/") + item.id);
        JSONObject page = o.optJSONObject(album ? "tracks" : "items");
        if (page == null) page = o.optJSONObject("tracks");
        if (page == null || page.optJSONArray("items") == null) page = Spotify.callCached("/playlists/" + item.id + "/items?limit=50");
        for (int pages = 0; page != null && pages < 10; pages++) {
            for (Widgets.Item i : Pages.items(page.optJSONArray("items"))) {
                if (album && i.raw != null && i.raw.optJSONObject("album") == null) {
                    i.image = Spotify.image(o, 120);
                    i.raw.put("album", new JSONObject().put("id", item.id).put("name", o.optString("name"))
                            .put("uri", item.uri).put("images", o.optJSONArray("images")));
                }
                d.songs.add(i);
            }
            String next = page.optString("next", "");
            page = next.startsWith(Spotify.API) ? Spotify.callCached(next.substring(Spotify.API.length())) : null;
        }
    }

    private static void readArtist(Context c, Widgets.Item item, Detail d) throws Exception {
        JSONObject t = Spotify.callCached("/search?type=track&limit=10&q=" + Spotify.enc("artist:\"" + item.title + "\"")).optJSONObject("tracks");
        d.songs.addAll(Pages.items(t == null ? null : t.optJSONArray("items")));
        try {
            addReleases(d, c.getString(R.string.albums), item.id, "album");
            addReleases(d, c.getString(R.string.singles_eps), item.id, "single");
        } catch (Exception ignored) {} // the songs are still worth showing
    }

    /** Spotify hands out 10 releases at a time; the page waits for its shelves, so this stops at 50 each. */
    private static void addReleases(Detail d, String title, String artistId, String group) throws Exception {
        List<Widgets.Item> all = new ArrayList<>();
        Section shelf = new Section(title, all);
        for (int off = 0; off < 50; off += 10) {
            JSONObject page = Spotify.callCached("/artists/" + artistId + "/albums?include_groups=" + group + "&limit=10&offset=" + off);
            all.addAll(Pages.items(page.optJSONArray("items")));
            if (!all.isEmpty() && !d.shelves.contains(shelf)) d.shelves.add(shelf);
            if (off + 10 >= page.optInt("total")) break;
        }
    }

    private static void describe(Detail d, String title, String subtitle, String meta, String image) {
        d.title = Widgets.nonEmpty(title, d.title);
        d.subtitle = Widgets.nonEmpty(subtitle, d.subtitle);
        d.meta = Widgets.nonEmpty(meta, "");
        d.image = Widgets.nonEmpty(image, d.image);
    }

    private static void addShelves(Context c, Map<String, List<Widgets.Item>> shelves, Detail d) {
        for (Map.Entry<String, List<Widgets.Item>> e : shelves.entrySet())
            if (e.getValue() != null && !e.getValue().isEmpty()) d.shelves.add(new Section(e.getKey(), e.getValue()));
    }

    private static Widgets.Item entryItem(UnifiedPlaylist.Entry e) {
        Widgets.Item i = new Widgets.Item();
        i.type = "track";
        i.id = e.id;
        i.uri = e.uri;
        i.title = e.title;
        i.subtitle = e.artist;
        i.image = e.art;
        i.track = e.toTrack();
        return i;
    }

    private static List<Widgets.Item> smartLists(Context c) {
        List<Widgets.Item> l = new ArrayList<>();
        Map<String, long[]> stats = Recap.statsById(c);
        for (SmartPlaylist p : SmartPlaylist.all(c)) {
            Widgets.Item i = SmartPlaylist.item(c, p, p.evaluate(LocalMusic.songs, stats, System.currentTimeMillis()));
            if (i.count > 0) l.add(i);
        }
        return l;
    }

    private static void localSections(Context c, boolean home, Consumer<Section> add) {
        if (!LocalMusic.loaded) return;
        if (home) add(add, c, R.string.home_continue, LongSongs.cards(c));
        else if (!LocalMusic.songs.isEmpty()) add(add, c, R.string.smart_title, smartLists(c));
        add(add, c, home ? R.string.recently_added : R.string.lib_albums, Pages.localGroups(true));
        add(add, c, R.string.lib_artists, Pages.localGroups(false));
        add(add, c, R.string.all_songs, Pages.localSongs());
    }

    private static void addAll(Context c, Map<String, List<Widgets.Item>> sections, Consumer<Section> add) {
        if (sections == null) return;
        for (Map.Entry<String, List<Widgets.Item>> e : sections.entrySet()) {
            if (e.getValue() == null || e.getValue().isEmpty()) continue;
            String title = e.getKey();
            add.accept(new Section(title == null || title.isEmpty() || "YouTube Music".equals(title) ? c.getString(R.string.home_for_you) : title, e.getValue()));
        }
    }

    private static void add(Consumer<Section> to, Context c, int title, List<Widgets.Item> items) {
        if (items != null && !items.isEmpty()) to.accept(new Section(c.getString(title), items));
    }

    /** Recently played songs as the albums they came from. */
    private static List<Widgets.Item> albumsOf(JSONArray plays) {
        Map<String, Widgets.Item> out = new java.util.LinkedHashMap<>();
        for (int i = 0; plays != null && i < plays.length(); i++) {
            JSONObject p = plays.optJSONObject(i), t = p == null ? null : p.optJSONObject("track");
            JSONObject a = t == null ? null : t.optJSONObject("album");
            if (a != null && !out.containsKey(a.optString("id"))) out.put(a.optString("id"), Widgets.Item.of(a));
        }
        return new ArrayList<>(out.values());
    }

    private static List<Widgets.Item> matching(List<Widgets.Item> all, String q) {
        SearchText want = new SearchText(q);
        List<Widgets.Item> out = new ArrayList<>();
        for (Widgets.Item i : all) {
            if (want.matches(i.title, i.subtitle)) out.add(i);
            if (out.size() >= 50) break;
        }
        return out;
    }

    /** Requests one after the other, so the shelves keep their order. */
    private static final class Steps {
        private final List<Consumer<Runnable>> steps = new ArrayList<>();
        private final Runnable done;
        private int at;

        Steps(Runnable done) { this.done = done; }

        void add(Consumer<Runnable> step) { steps.add(step); }

        void get(String path, Consumer<JSONObject> use) {
            add(next -> Spotify.get(path, new Spotify.Cb() {
                @Override public void ok(JSONObject o) { use.accept(o); next.run(); }
                @Override public void err(int code, String message) { next.run(); }
            }));
        }

        void list(int title, String browseId, Context c, Consumer<Section> add) {
            add(next -> {
                boolean[] went = {false};
                YouTubeMusic.fetchBrowseList(browseId, l -> {
                    if (went[0]) return;
                    went[0] = true;
                    TvCatalog.add(add, c, title, l);
                    next.run();
                });
            });
        }

        void start() {
            if (at >= steps.size()) { done.run(); return; }
            steps.get(at++).accept(this::start);
        }
    }
}
