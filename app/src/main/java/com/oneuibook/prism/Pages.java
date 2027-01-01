package com.oneuibook.prism;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/** Content screens. */
final class Pages {
    /** Names an album or playlist of a service, for the order remembered for it. */
    static String listKey(Widgets.Item item) {
        if (item == null) return null;
        String id = Widgets.nonEmpty(item.uri, item.id);
        return id == null || id.isEmpty() ? null : item.type + ":" + id;
    }

    private Pages() {}

    private static final ThreadLocal<SimpleDateFormat> ISO_UTC_FMT = new ThreadLocal<SimpleDateFormat>() {
        @Override protected SimpleDateFormat initialValue() {
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US);
            f.setTimeZone(TimeZone.getTimeZone("UTC"));
            return f;
        }
    };
    private static final ThreadLocal<SimpleDateFormat> SHORT_DATE_FMT = new ThreadLocal<SimpleDateFormat>() {
        @Override protected SimpleDateFormat initialValue() {
            return new SimpleDateFormat("MM-dd", Locale.getDefault());
        }
    };

    static List<Widgets.Item> items(JSONArray array) {
        List<Widgets.Item> l = new ArrayList<>();
        if (array == null) return l;
        for (int i = 0; i < array.length(); i++) {
            JSONObject o = array.optJSONObject(i);
            if (o == null) continue;
            JSONObject t;
            if (o.has("track") || o.has("item")) t = Spotify.itemTrack(o);
            else if (!o.has("type") && o.optJSONObject("album") != null) t = o.optJSONObject("album");
            else t = o;
            Widgets.Item it = Widgets.Item.of(t);
            if (it != null && it.id != null && it.id.length() > 0) l.add(it);
        }
        return l;
    }

    /** A page whose header "more" button opens its own menu. */
    interface MenuPage { void openMenu(RectF anchor); }

    // ------------------------------------------------------------------ on-device music
    static List<Widgets.Item> localSongs() {
        List<Widgets.Item> l = new ArrayList<>();
        for (Player.Track t : LocalMusic.songs) l.add(LocalMusic.item(t));
        return l;
    }

    static List<Widgets.Item> localGroups(boolean album) {
        List<Widgets.Item> l = new ArrayList<>();
        for (Map.Entry<String, List<Player.Track>> e : LocalMusic.group(album).entrySet())
            l.add(LocalMusic.group(e.getKey(), e.getValue(), album));
        return l;
    }

    /** The home screen's greeting: the E style opens with its own AI hero. */
    static View greetingHeader(MainActivity m, String greeting) {
        return Ui.eStyle ? AiStyle.hero(m, greeting) : Widgets.section(m, greeting);
    }

    /** Returns true (and fills {@code into}) when local mode can't show music yet. */
    static boolean localBlocked(Page page, LinearLayout into) {
        MainActivity m = page.main;
        if (!NasMusic.available(m)) {
            into.addView(Widgets.messageCard(m, Icons.NOTE, m.getString(R.string.local_permission), m.getString(R.string.allow),
                    v -> LocalMusic.requestPermission(m)));
            return true;
        }
        if (!LocalMusic.loaded) { into.addView(Widgets.spinner(m, 200)); return true; }
        if (LocalMusic.songs.isEmpty()) { into.addView(Widgets.messageCard(m, Icons.NOTE, m.getString(R.string.local_empty), null, null)); return true; }
        return false;
    }

    static void localHome(Page page) {
        MainActivity m = page.main;
        LinearLayout c = page.content;
        if (localBlocked(page, c)) return;
        if (!"classic".equals(MainActivity.prefs(m).getString("local_home", "showcase"))) { LocalHome.build(page); return; }
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        c.addView(greetingHeader(m, m.getString(h >= 5 && h < 12 ? R.string.greet_morning : (h >= 12 && h < 18 ? R.string.greet_afternoon : R.string.greet_evening))));
        if (Settings.pref(m, "home_recap", true)) c.addView(recapBanner(m, 2), Widgets.MW);
        LocalHome.addUnfinishedRow(m, c);
        List<Widgets.Item> albums = localGroups(true);
        LinearLayout row = Widgets.rail(c, 8);
        for (int i = 0; i < Math.min(10, albums.size()); i++) {
            Widgets.Item x = albums.get(i);
            x.caption = m.getString(R.string.recently_added);
            x.icon = Icons.CLOCK;
            Widgets.addToRail(row, Widgets.posterCard(m, x, v -> m.openItem(x)), Widgets.posterW());
        }
        c.addView(Widgets.section(m, m.getString(R.string.lib_albums)));
        LinearLayout r2 = Widgets.rail(c, 8);
        // rails stay short (the full lists live in the library): thousands of cards made the home screen hang
        for (Widgets.Item x : albums.subList(0, Math.min(40, albums.size()))) Widgets.addToRail(r2, Widgets.squareCard(m, x, Widgets.squareDp(), v -> m.openItem(x)), Ui.dp(Widgets.squareDp()));
        List<Widgets.Item> songs = localSongs();
        c.addView(Widgets.section(m, m.getString(R.string.all_songs)));
        Widgets.trackColumns(c, songs.subList(0, Math.min(30, songs.size())), i -> m.playList(songs, i, null));
        c.addView(Widgets.section(m, m.getString(R.string.lib_artists)));
        LinearLayout r3 = Widgets.rail(c, 8);
        List<Widgets.Item> artists = localGroups(false);
        for (Widgets.Item x : artists.subList(0, Math.min(40, artists.size()))) {
            x.type = "lartist";
            Widgets.addToRail(r3, Widgets.squareCard(m, x, Widgets.squareDp(), v -> m.openItem(x)), Ui.dp(Widgets.squareDp()));
        }
    }

    /** Album / artist / all-songs list for on-device music. */
    static final class LocalListPage extends Page {
        final Widgets.Item group;

        LocalListPage(MainActivity m, Widgets.Item group) {
            super(m, group.title, !isAlbum(group) && !(group.uri != null && group.uri.startsWith("lartist:")));   // the artist's photo carries the name
            this.group = group;
            back = true;
            headerIcons = isAlbum() ? DetailPanel.HEADER_ICONS : new int[0];
        }

        private static boolean isAlbum(Widgets.Item group) { return group.uri != null && group.uri.startsWith("lalbum"); }
        private boolean isLocalArtist() { return group != null && group.uri != null && group.uri.startsWith("lartist:"); }

        @Override boolean heroTop() { return isLocalArtist() && ArtistView.fullBleed(main); }

        @Override void applyInsets() {
            super.applyInsets();
            if (heroTop()) content.setPadding(0, 0, main.sideInset(), main.bottomPadding());
        }

        private boolean isAlbum() { return isAlbum(group); }

        /** Sort for this kind of list: albums default to track order, everything else to recently added. */
        private String sortKey() { return isAlbum() ? "lsort_album" : "lsort_list"; }
        private String sort() { return MainActivity.prefs(main).getString(sortKey(), isAlbum() ? "track" : "added"); }

        private List<Player.Track> sorted() {
            List<Player.Track> l = new ArrayList<>(group.uri == null ? LocalMusic.songs : LocalMusic.tracksFor(group.uri));
            final java.text.Collator col = java.text.Collator.getInstance();
            switch (sort()) {
                case "track":
                    java.util.Collections.sort(l, LocalMusic.albumOrder());
                    break;
                case "title": java.util.Collections.sort(l, (a, b) -> col.compare(a.name, b.name)); break;
                case "artist": java.util.Collections.sort(l, (a, b) -> col.compare(a.artist, b.artist)); break;
                case "duration": java.util.Collections.sort(l, (a, b) -> Long.compare(a.duration, b.duration)); break;
                default: java.util.Collections.sort(l, (a, b) -> Long.compare(b.added, a.added));
            }
            return l;
        }

        @Override void build() {
            List<Player.Track> tracks = sorted();
            List<Widgets.Item> l = new ArrayList<>();
            for (Player.Track t : tracks) l.add(LocalMusic.item(t));
            if (isAlbum()) { buildAlbum(tracks, l); return; }
            if (group.uri != null && group.uri.startsWith("lartist:")) {
                applyInsets();
                // Item 6: full-bleed artist hero for local artists too
                String art = tracks.isEmpty() ? null : tracks.get(0).art;
                ArtistView.Callbacks acb = new ArtistView.Callbacks();
                acb.showStar = false;
                acb.onPlay = () -> { if (!l.isEmpty()) main.playList(l, 0, group.uri); };
                acb.onShuffle = () -> { if (!l.isEmpty()) playShuffled(l); };
                acb.onPlayTrack = (list, idx) -> main.playList(list, idx, group.uri);
                acb.onTrackMenu = (it, anchor) -> main.trackMenu(it, anchor);
                String meta = Ui.songs(main, l.size());
                content.addView(ArtistView.buildHero(main, group.title, art, meta, null, false, acb), Widgets.MW);
                ArtistView.addPopularTracks(main, content, l, acb);
                addAlbums(main.getString(R.string.albums), LocalMusic.albumsOf(group.uri, null));
                return;
            }
            content.addView(playRow(l), Widgets.MW);
            if (!Ui.one()) content.addView(sortBar(), Widgets.MW);
            window = new RowWindow(main, this, DetailPanel.SongRow.height());
            content.addView(window, Widgets.MW);
            window.show(l.size(), i -> new DetailPanel.SongRow(main, l.get(i), 0, Ui.text2(), null, tracks.get(i).duration,
                    v -> main.playList(l, i, group.uri), v -> main.trackMenu(l.get(i), v)));
        }

        private String orderName() {
            for (String[] option : sortOptions()) if (option[0].equals(sort())) return option[1];
            return "";
        }

        private View playRow(List<Widgets.Item> songs) {
            if (Ui.one()) return OneList.bar(main, orderName(), v -> albumSortMenu(OneList.at(v)),
                    OneList.shuffle(main, () -> { if (!songs.isEmpty()) playShuffled(songs); }), OneList.play(main, () -> { if (!songs.isEmpty()) main.playList(songs, 0, group.uri); }));
            LinearLayout row = new LinearLayout(main);
            row.setPadding(Ui.dp(16), Ui.dp(8), Ui.dp(16), Ui.dp(10));
            row.addView(DetailPage.pillButton(main, Icons.PLAY_SMALL, main.getString(R.string.play), true, v -> main.playList(songs, 0, group.uri)),
                    new LinearLayout.LayoutParams(0, Ui.dp(48), 1f));
            row.addView(new View(main), new LinearLayout.LayoutParams(Ui.dp(12), 1));
            row.addView(DetailPage.pillButton(main, Icons.SHUFFLE, main.getString(R.string.shuffle), false, v -> playShuffled(songs)),
                    new LinearLayout.LayoutParams(0, Ui.dp(48), 1f));
            return row;
        }

        private void playShuffled(List<Widgets.Item> songs) {
            Player.shuffle = true;
            main.playList(songs, (int) (Math.random() * songs.size()), group.uri);
        }

        private void buildAlbum(List<Player.Track> tracks, List<Widgets.Item> songs) {
            detail = new DetailPanel(this, main.getString(R.string.kind_album), new DetailPanel.Host() {
                @Override public void play(List<Widgets.Item> order, int index, boolean shuffle, boolean natural) {
                    if (shuffle) playShuffled(order);
                    else main.playList(order, index, group.uri);
                }
                @Override public void menu(Widgets.Item it, int index, View anchor) { main.trackMenu(it, anchor); }
                @Override public boolean numbered() { return "track".equals(sort()); }
                @Override public int number(Widgets.Item it, int index) { return it.track.trackNo > 0 ? it.track.trackNo : index + 1; }
                @Override public String heading(int index) { return discHeading(tracks, index); }
                @Override public boolean showSort(RectF anchor) { albumSortMenu(anchor); return true; }
                @Override public String sortName() { return orderName(); }
                @Override public void add(View anchor) { detail.addAllToShared(); }
            });
            detail.build(group.title, group.subtitle, group.image, group.image);
            detail.setTracks(songs);
            if (tracks.isEmpty()) return;
            Player.Track first = tracks.get(0);
            addAlbums(main.getString(R.string.more_albums_of, first.artist), LocalMusic.albumsOf(first.artistUri, group.uri));
        }

        private void addAlbums(String title, List<Widgets.Item> albums) {
            if (albums.isEmpty()) return;
            content.addView(Widgets.section(main, title));
            LinearLayout row = Widgets.rail(content, 10);
            for (Widgets.Item a : albums.subList(0, Math.min(30, albums.size())))
                Widgets.addToRail(row, Widgets.squareCard(main, a, 140, v -> main.push(new LocalListPage(main, a))), Ui.dp(140));
        }

        /** Several discs (merged "Disc 1 / Disc 2" albums, or disc tags): a heading before each disc. */
        private String discHeading(List<Player.Track> tracks, int index) {
            if (!"track".equals(sort())) return null;
            int disc = tracks.get(index).disc;
            boolean severalDiscs = tracks.get(0).disc != tracks.get(tracks.size() - 1).disc;   // the list is in disc order
            if (!severalDiscs || (index > 0 && tracks.get(index - 1).disc == disc)) return null;
            return disc > 0 ? main.getString(R.string.disc_n, disc) : main.getString(R.string.disc_other);
        }

        private void albumSortMenu(RectF anchor) {
            List<GlassMenu.Entry> e = new ArrayList<>();
            for (String[] option : sortOptions()) {
                boolean on = option[0].equals(sort());
                e.add(new GlassMenu.Entry(option[1], on ? Icons.CHECK : 0, on, () -> setSort(option[0])));
            }
            GlassMenu.show(main, anchor, e);
        }

        private void setSort(String key) {
            MainActivity.prefs(main).edit().putString(sortKey(), key).apply();
            rebuild();
        }

        private String[][] sortOptions() {
            String title = main.getString(R.string.sort_title), added = main.getString(R.string.sort_added), length = main.getString(R.string.sort_duration);
            return isAlbum()
                    ? new String[][]{{"track", main.getString(R.string.sort_track)}, {"title", title}, {"added", added}, {"duration", length}}
                    : new String[][]{{"added", added}, {"title", title}, {"artist", main.getString(R.string.sort_artist)}, {"duration", length}};
        }

        /** Album: pick a cover for it, or go back to its own. */
        void openMenu(RectF anchor) {
            List<GlassMenu.Entry> e = new ArrayList<>();
            e.add(new GlassMenu.Entry(main.getString(R.string.cover_set), Icons.APPEARANCE, false, () -> main.pickCover(group.uri)));
            List<Widgets.Item> groupSongs = new ArrayList<>();
            for (Player.Track t : LocalMusic.tracksFor(group.uri)) groupSongs.add(LocalMusic.item(t));
            main.addQueueAllEntries(groupSongs, group.title, e);
            if (!groupSongs.isEmpty()) e.add(new GlassMenu.Entry(main.getString(R.string.xfer_action), Icons.SHARE, false,
                    () -> PlaylistTransfer.start(main, group.title, groupSongs)));
            if (LocalMusic.hasCover(group.uri))
                e.add(new GlassMenu.Entry(main.getString(R.string.cover_reset), Icons.CLOSE, false, () -> LocalMusic.clearCover(group.uri)));
            GlassMenu.show(main, anchor, e);
        }

        private View sortBar() {
            android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(main);
            hs.setHorizontalScrollBarEnabled(false);
            LinearLayout bar = new LinearLayout(main);
            bar.setGravity(Gravity.CENTER_VERTICAL);
            bar.setPadding(Ui.dp(16), Ui.dp(2), Ui.dp(16), Ui.dp(8));
            hs.addView(bar);
            String current = sort();
            for (String[] option : sortOptions())
                bar.addView(chip(option[1], option[0].equals(current), v -> setSort(option[0])), chipLp());
            return hs;
        }

        private static LinearLayout.LayoutParams chipLp() {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(34));
            lp.rightMargin = Ui.dp(8);
            return lp;
        }

        private TextView chip(String label, boolean on, View.OnClickListener click) {
            TextView t = Ui.text(main, label, 14, on ? Ui.semibold : Ui.medium, on ? 0xFFFFFFFF : Ui.text());
            t.setGravity(Gravity.CENTER);
            t.setPadding(Ui.dp(14), 0, Ui.dp(14), 0);
            t.setBackground(Ui.eStyle ? Expressive.chip(on) : Ui.round(on ? Ui.ACCENT : Ui.chip(), 100));
            t.setOnClickListener(click);
            Ui.press(t, 0.95f);
            return t;
        }
    }

    static final class LocalFoldersPage extends Page {
        LocalFoldersPage(MainActivity m) {
            super(m, m.getString(R.string.lib_folders), true);
            setGrouped(true);
            back = true;
            headerIcons = new int[0];
        }

        @Override void build() {
            MainActivity m = main;
            java.util.Map<String, List<Player.Track>> grouped = LocalMusic.groupByFolder();
            if (grouped.isEmpty()) {
                content.addView(Widgets.caption(m, m.getString(R.string.folder_empty)));
                return;
            }
            Widgets.Group g = new Widgets.Group(m, null);
            for (java.util.Map.Entry<String, List<Player.Track>> e : grouped.entrySet()) {
                String path = e.getKey();
                int count = e.getValue().size();
                int slash = path.lastIndexOf('/');
                String label = slash >= 0 ? path.substring(slash + 1) : path;
                String sub = Ui.songs(m, count) + (slash >= 0 ? " · " + path : "");
                g.row(Icons.STORAGE, Ui.ACCENT, label, sub, true, v -> {
                    Widgets.Item item = new Widgets.Item();
                    item.uri = LocalMusic.FOLDER_URI_PREFIX + path;
                    item.title = label;
                    item.subtitle = path;
                    if (!e.getValue().isEmpty()) item.image = e.getValue().get(0).art;
                    m.push(new LocalListPage(m, item));
                });
            }
            content.addView(g, Widgets.MW);
        }
    }

    static List<Widgets.Item> localSearch(String q) {
        SearchText want = new SearchText(q);
        List<List<Widgets.Item>> ranks = java.util.Arrays.asList(new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        for (Player.Track t : LocalMusic.songs) if (want.matches(t.name, t.artist, t.album)) ranks.get(want.rank(t.name)).add(LocalMusic.item(t));
        List<Widgets.Item> l = new ArrayList<>();
        for (List<Widgets.Item> r : ranks) l.addAll(r);
        return l;
    }

    /** Albums and artists of this device; albums also by their artist. */
    static List<Widgets.Item> localGroupSearch(boolean album, String q) {
        SearchText want = new SearchText(q);
        List<List<Widgets.Item>> ranks = java.util.Arrays.asList(new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        for (Widgets.Item x : localGroups(album)) if (want.matches(x.title, x.subtitle)) ranks.get(want.rank(x.title)).add(x);
        List<Widgets.Item> l = new ArrayList<>();
        for (List<Widgets.Item> r : ranks) l.addAll(r);
        return l.size() > 20 ? l.subList(0, 20) : l;
    }

    /** Shared and smart playlists by name. */
    static List<Widgets.Item> playlistSearch(android.content.Context m, String q) {
        SearchText want = new SearchText(q);
        List<Widgets.Item> l = new ArrayList<>();
        for (UnifiedPlaylist.Playlist p : UnifiedPlaylist.list(m)) if (want.matches(p.name, p.desc)) l.add(sharedItem(p));
        Map<String, long[]> stats = null;
        for (SmartPlaylist p : SmartPlaylist.all(m)) {
            if (LocalMusic.songs.isEmpty() || !want.matches(p.title(m))) continue;
            if (stats == null) stats = Recap.statsById(m);
            l.add(SmartPlaylist.item(m, p, p.evaluate(LocalMusic.songs, stats, System.currentTimeMillis())));
        }
        return l;
    }

    static Widgets.Item sharedItem(UnifiedPlaylist.Playlist pl) {
        Widgets.Item xi = new Widgets.Item();
        xi.type = "upl";
        xi.id = pl.id;
        xi.title = pl.name;
        xi.subtitle = pl.desc;
        xi.count = pl.tracks.size();
        xi.image = pl.coverArt();
        return xi;
    }

    /** Shown when Spotify is not connected yet. */
    static void connectPrompt(Page p, LinearLayout into) {
        MainActivity m = p.main;
        boolean conf = Spotify.configured();
        into.addView(Widgets.messageCard(m, Icons.PROFILE,
                m.getString(conf ? R.string.connect_message : R.string.setup_message),
                m.getString(conf ? R.string.connect_spotify : R.string.setup_spotify),
                v -> { if (Spotify.configured()) Spotify.login(m); else m.push(new Settings.AccountPage(m)); }));
    }

    // ------------------------------------------------------------------ Home
    /** Default home order: "My playlists" sits right above "My charts". */
    static final String[] HOME_DEFAULT = {"recent", "foryou", "artists", "playlists", "charts"};
    static final int[] HOME_TITLES = {R.string.home_recent, R.string.home_for_you, R.string.home_artists, R.string.home_playlists, R.string.home_charts};

    /** The saved order, or the default if it is missing / from an older version (all six keys, each once). */
    static String[] homeOrder(Context c) {
        String s = MainActivity.prefs(c).getString("home_order", null);
        if (s != null) {
            String[] o = s.split(",");
            java.util.Set<String> seen = new java.util.HashSet<>(java.util.Arrays.asList(o));
            if (o.length == HOME_DEFAULT.length && seen.size() == o.length && seen.containsAll(java.util.Arrays.asList(HOME_DEFAULT))) return o;
        }
        return HOME_DEFAULT.clone();
    }

    static int homeTitle(String key) {
        for (int i = 0; i < HOME_DEFAULT.length; i++) if (HOME_DEFAULT[i].equals(key)) return HOME_TITLES[i];
        return R.string.tab_home;
    }

    /** Liquid Glass Recap entry card on Home (self-contained glass shader/frost — never samples its own ancestor backdrop!). */
    static View recapBanner(MainActivity m, boolean localFirst) {
        return recapBanner(m, localFirst ? 2 : 0);
    }

    /** sourceMode: 0 = Spotify, 1 = YouTube Music, 2 = Local. */
    static View recapBanner(MainActivity m, int sourceMode) {
        FrameLayout wrap = new FrameLayout(m);
        wrap.setClipChildren(false);
        wrap.setClipToPadding(false);
        int side = Ui.dp(Ui.gStyle ? 20 : 18);
        wrap.setPadding(side, Ui.dp(Ui.gStyle ? 6 : 4), side, Ui.dp(Ui.gStyle ? 22 : 18));

        LinearLayout card = new BannerCard(m);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(Ui.dp(15), Ui.dp(13), Ui.dp(15), Ui.dp(13));
        card.setElevation(Ui.dpf(Ui.dark ? 0f : 1.5f));
        if (Ui.eStyle) card.setBackground(new AiStyle.TonalDrawable(28));

        addBannerBadge(m, card);
        addBannerText(m, sourceMode, card);
        card.setOnClickListener(v -> m.push(new RecapPage(m, sourceMode)));
        Ui.press(card, 0.97f);

        wrap.addView(card, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return wrap;
    }

    /** The banner's glass card: translucent surface, highlight on top, light rim. */
    private static final class BannerCard extends LinearLayout {
        private final float radDp = Ui.gStyle ? 24f : 20f;
        private final android.graphics.RectF r = new android.graphics.RectF();
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint st = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        BannerCard(Context c) {
            super(c);
            setWillNotDraw(false);
            st.setStyle(android.graphics.Paint.Style.STROKE);
        }
        @Override protected void onDraw(android.graphics.Canvas c) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0 || Ui.eStyle) return;   // Android style: a tonal card, no glass sheen or rim
            r.set(0, 0, w, h);
            float rad = Ui.dpf(radDp);
            if (Ui.one()) {
                p.setShader(null);
                p.setColor(Ui.card());
                c.drawRoundRect(r, rad, rad, p);
                return;
            }
            drawSurface(c, rad, w, h);

            // Top specular glass highlight band
            p.setShader(new android.graphics.LinearGradient(0, 0, 0, h * 0.42f,
                    new int[]{Ui.dark ? 0x1EFFFFFF : 0x80FFFFFF, 0x00FFFFFF},
                    null, android.graphics.Shader.TileMode.CLAMP));
            c.drawRoundRect(r, rad, rad, p);
            p.setShader(null);

            // 45-degree specular Liquid Glass rim stroke
            drawRim(w, h, c, rad);
        }

        private void drawSurface(Canvas c, float rad, float w, float h) {
            // Base translucent glass surface (safe inside backdrop — zero RenderNode recursion!)
            int baseCol = Ui.dark
                    ? (Ui.gStyle ? 0xFF1A1B22 : Ui.glassBlend(0xFF1C1C22, 0xE622232B, 0xCC262834))
                    : (Ui.gStyle ? 0xFFFFFFFF : Ui.glassBlend(0xFFFFFFFF, 0xF0F7F9FF, 0xE0F4F7FF));
            p.setShader(null);
            p.setColor(baseCol);
            c.drawRoundRect(r, rad, rad, p);

            // Subtle luminous accent glass sheen across upper-left corner
            p.setShader(new android.graphics.LinearGradient(0, 0, w * 0.72f, h,
                    new int[]{Ui.alpha(Ui.ACCENT, Ui.dark ? 0.22f : 0.13f),
                            Ui.alpha(Ui.ACCENT, Ui.dark ? 0.05f : 0.02f), 0x00000000},
                    new float[]{0f, 0.55f, 1f}, android.graphics.Shader.TileMode.CLAMP));
            c.drawRoundRect(r, rad, rad, p);
        }

        private void drawRim(float w, float h, Canvas c, float rad) {
            st.setStrokeWidth(Math.max(1f, Ui.dpf(0.95f)));
            st.setShader(new android.graphics.LinearGradient(0, 0, w, h,
                    new int[]{Ui.dark ? 0x48FFFFFF : 0xCCFFFFFF,
                            Ui.dark ? 0x18FFFFFF : 0x1A000000,
                            Ui.dark ? 0x36FFFFFF : 0x88FFFFFF},
                    new float[]{0f, 0.5f, 1f}, android.graphics.Shader.TileMode.CLAMP));
            r.inset(st.getStrokeWidth() * 0.5f, st.getStrokeWidth() * 0.5f);
            c.drawRoundRect(r, Math.max(0f, rad - st.getStrokeWidth() * 0.5f),
                    Math.max(0f, rad - st.getStrokeWidth() * 0.5f), st);
            st.setShader(null);
        }
    }

    private static void addBannerBadge(MainActivity m, LinearLayout card) {
        FrameLayout badge = new FrameLayout(m);
        android.graphics.drawable.GradientDrawable bBg = Ui.round(Ui.alpha(Ui.ACCENT, Ui.dark ? 0.24f : 0.14f), 13);
        bBg.setStroke(Math.max(1, Ui.dp(0.75f)), Ui.alpha(Ui.ACCENT, Ui.dark ? 0.42f : 0.24f));
        badge.setBackground(Ui.eStyle ? new Expressive.ShapeTile(1, true) : bBg);
        if (Ui.one()) badge.setBackground(Ui.round(One.circle(), 13));
        badge.addView(new Icons.IconView(m, Icons.RECAP, 21, Ui.eStyle ? 0xFFFFFFFF : Ui.one() ? One.text() : Ui.ACCENT),
                new FrameLayout.LayoutParams(Ui.dp(24), Ui.dp(24), Gravity.CENTER));
        card.addView(badge, new LinearLayout.LayoutParams(Ui.dp(42), Ui.dp(42)));
    }

    private static void addBannerText(MainActivity m, int sourceMode, LinearLayout card) {

        LinearLayout col = new LinearLayout(m);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.dp(13), 0, Ui.dp(8), 0);
        int titleRes = sourceMode == 1 ? R.string.recap_ytm : (sourceMode == 2 ? R.string.recap_local : R.string.recap_spotify);
        col.addView(Ui.text(m, m.getString(titleRes), 15.5f, Ui.bold, Ui.text()), Widgets.MW);
        TextView sub = Ui.text(m, m.getString(R.string.recap_card_sub), 12.5f, Ui.regular, Ui.text2());
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sl.topMargin = Ui.dp(2);
        col.addView(sub, sl);
        card.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        card.addView(new Icons.IconView(m, Icons.CHEVRON, 15, Ui.text3()), new LinearLayout.LayoutParams(Ui.dp(18), Ui.dp(18)));
    }

    /** YouTube Music Home screen (rich Spotify-parity layout: poster hero, track columns, albums/playlists/artists, shared playlists & charts). */
    static void ytmHome(Page page) {
        MainActivity m = page.main;
        LinearLayout c = page.content;
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        String greeting = m.getString(h >= 5 && h < 12 ? R.string.greet_morning : (h >= 12 && h < 18 ? R.string.greet_afternoon : R.string.greet_evening));
        // B1B6: the cover showcase on top, like on-device music; the greeting only in the classic home
        LinearLayout showcaseSlot = null;
        if (LocalHome.showcaseOn(m)) {
            showcaseSlot = new LinearLayout(m);
            showcaseSlot.setOrientation(LinearLayout.VERTICAL);
            c.addView(showcaseSlot, Widgets.MW);
        } else {
            c.addView(greetingHeader(m, greeting));
        }
        if (Settings.pref(m, "home_recap", true)) c.addView(recapBanner(m, 1), Widgets.MW);
        // Show user's cross-platform Shared Playlists right on Home if created
        List<UnifiedPlaylist.Playlist> upls = UnifiedPlaylist.list(m);
        addSharedPlaylists(upls, c, m);
        View sp = Widgets.spinner(m, 160);
        c.addView(sp);
        LinearLayout ipBannerSlot = new LinearLayout(m);
        ipBannerSlot.setOrientation(LinearLayout.VERTICAL);
        c.addView(ipBannerSlot, Widgets.MW);
        // Proactively check whether the user is on a Korean IP without Premium/VPN so we can guide them accurately
        warnAboutKoreaIp(m, page, ipBannerSlot);
        YtmHomeFeed feed = new YtmHomeFeed(page, sp, ipBannerSlot, showcaseSlot, greeting);
        c.addView(feed, Widgets.MW);
        YouTubeMusic.savedHome(feed::showSaved);
        YouTubeMusic.fetchHomeSteps(feed::add, feed::finish);
    }

    static void addSharedPlaylists(List<UnifiedPlaylist.Playlist> upls, LinearLayout c, MainActivity m) {
        if (!upls.isEmpty()) {
            c.addView(Widgets.section(m, m.getString(R.string.upl_title)));
            LinearLayout uRow = Widgets.rail(c, 8);
            int sz = Widgets.squareDp();
            for (UnifiedPlaylist.Playlist pl : upls) {
                Widgets.addToRail(uRow, Widgets.squareCard(m, sharedItem(pl), sz, v -> m.push(new UnifiedPlaylistDetailPage(m, pl.id))), Ui.dp(sz));
            }
        }
    }

    private static void warnAboutKoreaIp(MainActivity m, Page page, LinearLayout ipBannerSlot) {
        if (!YouTubeMusic.signedIn(m) && !YtmVpn.isBuiltInConnected() && !YtmVpn.isExternalVpnActive(m)) {
            YtmVpn.checkEgressRegion(m, false, ri -> {
                if (!page.isAttachedToWindow()) return;
                if (ri != null && ri.isKorea() && !ri.builtInVpn && !ri.externalVpn) {
                    ipBannerSlot.removeAllViews();
                    ipBannerSlot.addView(koreaIpNoticeCard(m, ri.country, ri.ip, page::rebuild), Widgets.MW);
                }
            });
        }
    }

    /** The sections of YouTube Music's home: the saved page at once, then the fresh one as its parts arrive. */
    static final class YtmHomeFeed extends LinearLayout {
        private final Page page;
        private final MainActivity main;
        private final View spinner;
        private final LinearLayout notice;
        /** B1B6: where the cover showcase goes (top of the page); null = classic home with poster cards. */
        private final LinearLayout showcaseSlot;
        private final String greeting;
        private int sectionCount;
        private boolean posterUsed, gotFresh, keepSaved;
        private String savedKey = "";

        YtmHomeFeed(Page page, View spinner, LinearLayout notice, LinearLayout showcaseSlot, String greeting) {
            super(page.main);
            setOrientation(VERTICAL);
            this.page = page;
            this.main = page.main;
            this.spinner = spinner;
            this.notice = notice;
            this.showcaseSlot = showcaseSlot;
            this.greeting = greeting;
        }

        /** The first section of albums / playlists becomes the cover showcase. */
        private boolean showcase(List<Widgets.Item> items) {
            if (showcaseSlot == null) return false;
            List<Widgets.Item> pick = LocalHome.pickShowcase(items);
            if (pick.size() < 3) return false;
            showcaseSlot.removeAllViews();
            LocalHome.addShowcase(showcaseSlot, page, pick, LocalHome.streamPlay(page), R.string.home_for_you);
            return true;
        }

        void showSaved(Map<String, List<Widgets.Item>> sections) {
            if (gotFresh || sections.isEmpty()) return;
            savedKey = keyOf(sections);
            render(sections);
        }

        /** One part of the fresh page. */
        void add(Map<String, List<Widgets.Item>> sections) {
            if (keepSaved) return;
            boolean first = !gotFresh;
            gotFresh = true;
            if (first && !savedKey.isEmpty()) {
                if (savedKey.equals(keyOf(sections))) return;                             // nothing new: leave what is there
                if (page.scroll.getScrollY() > Ui.dp(60)) { keepSaved = true; return; }   // in use: don't swap it away
                removeAllViews();
                sectionCount = 0;
                posterUsed = false;
            }
            render(sections);
        }

        void finish() {
            if (spinner.getParent() != null) ((ViewGroup) spinner.getParent()).removeView(spinner);
            boolean empty = sectionCount == 0;
            if (empty || !gotFresh) ytmHomeFailed(page, notice);
            if (!empty) addTiles();
            if (showcaseSlot != null && showcaseSlot.getChildCount() == 0) showcaseSlot.addView(greetingHeader(main, greeting));
        }

        private static String keyOf(Map<String, List<Widgets.Item>> sections) {
            StringBuilder key = new StringBuilder();
            for (Map.Entry<String, List<Widgets.Item>> e : sections.entrySet()) {
                key.append(e.getKey());
                if (e.getValue() != null) for (Widgets.Item it : e.getValue()) key.append('|').append(it.id);
            }
            return key.toString();
        }

        private void render(Map<String, List<Widgets.Item>> sections) {
            for (Map.Entry<String, List<Widgets.Item>> e : sections.entrySet()) {
                List<Widgets.Item> items = e.getValue();
                if (items == null || items.isEmpty()) continue;
                spinner.setVisibility(View.GONE);
                addSection(titleOf(e.getKey()), items);
                sectionCount++;
            }
        }

        private String titleOf(String name) {
            if (name != null && !name.isEmpty() && !"YouTube Music".equals(name)) return name;
            return main.getString(sectionCount == 0 ? R.string.ytm_quick_picks : R.string.home_for_you);
        }

        private void addSection(String title, List<Widgets.Item> items) {
            List<Widgets.Item> songs = new ArrayList<>();
            for (Widgets.Item x : items) if (x != null && x.track != null) songs.add(x);
            boolean mostlySongs = !songs.isEmpty() && songs.size() * 2 >= items.size();
            boolean poster = !posterUsed && !mostlySongs && items.size() >= 2;
            if (poster && showcase(items)) { posterUsed = true; return; }
            if (!poster || sectionCount > 0) addView(Widgets.section(main, title));
            if (poster) addPosters(title, items, songs);
            else if (mostlySongs) Widgets.trackColumns(this, songs.subList(0, Math.min(18, songs.size())), i -> main.playList(songs, i, title));
            else addSquares(title, items, songs);
        }

        private void addPosters(String title, List<Widgets.Item> items, List<Widgets.Item> songs) {
            posterUsed = true;
            LinearLayout row = Widgets.rail(this, 8);
            for (Widgets.Item it : items.subList(0, Math.min(12, items.size()))) {
                it.caption = title;
                it.icon = Icons.YTM;
                Widgets.addToRail(row, Widgets.posterCard(main, it, open(it, songs, title)), Widgets.posterW());
            }
        }

        private void addSquares(String title, List<Widgets.Item> items, List<Widgets.Item> songs) {
            LinearLayout row = Widgets.rail(this, 8);
            int size = Widgets.squareDp();
            for (Widgets.Item it : items.subList(0, Math.min(20, items.size())))
                Widgets.addToRail(row, Widgets.squareCard(main, it, size, open(it, songs, title)), Ui.dp(size));
        }

        private View.OnClickListener open(Widgets.Item it, List<Widgets.Item> songs, String title) {
            if (it.track == null) return v -> main.openItem(it);
            return v -> main.playList(songs, Math.max(0, songs.indexOf(it)), title);
        }

        /** Quick-access YTM discovery & personal tiles (matching Spotify Home's rich bottom section). */
        private void addTiles() {
            addView(Widgets.section(main, main.getString(R.string.ytm_charts)));
            LinearLayout tiles = Widgets.rail(this, 8);
            addTile(tiles, R.string.ytm_charts, "FEmusic_charts", 0xFFFF2D55, 0xFFFF7A59);
            addTile(tiles, R.string.lib_liked, "VLLM", 0xFF5E3BEE, 0xFF2E2A8F);
            addTile(tiles, R.string.lib_recent, "FEmusic_history", 0xFF0FB59D, 0xFF198754);
        }

        private void addTile(LinearLayout tiles, int label, String browseId, int from, int to) {
            String title = main.getString(label);
            int size = Widgets.squareDp();
            Widgets.addToRail(tiles, Widgets.gradientTile(main, title, null, from, to, size,
                    v -> main.push(new YtmListPage(main, title, browseId))), Ui.dp(size));
        }
    }

    /** The home feed came back empty: say why (expired sign-in, blocked region, network) and offer the way out. */
    static void ytmHomeFailed(Page page, LinearLayout slot) {
        MainActivity m = page.main;
        slot.removeAllViews();
        boolean expired = YouTubeMusic.lastHomeLoginExpired;
        if (expired) {
            slot.addView(Widgets.messageCard(m, Icons.PROFILE, m.getString(R.string.ytm_login_expired),
                    m.getString(R.string.ytm_sign_in), v -> YouTubeMusic.showSignInDialog(m, page::rebuild)));
        }
        if (YtmVpn.isKoreaIpRestriction(m, YouTubeMusic.lastHomeGeoReason)) {
            YtmVpn.RegionInfo ri = YtmVpn.cachedRegionInfo();
            slot.addView(koreaIpNoticeCard(m, ri != null ? ri.country : "", ri != null ? ri.ip : "", page::rebuild), Widgets.MW);
        } else if (!expired) {
            slot.addView(Widgets.messageCard(m, Icons.INFO, m.getString(R.string.load_failed),
                    m.getString(R.string.retry), v -> page.rebuild()));
        }
    }

    /** Actionable One UI card shown when South Korea IP restriction blocks free YouTube Music access. */
    static View koreaIpNoticeCard(MainActivity m, String country, String address, Runnable onReload) {
        LinearLayout wrap = new LinearLayout(m);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(Ui.dp(16), Ui.dp(6), Ui.dp(16), Ui.dp(14));

        LinearLayout card = new LinearLayout(m);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(Ui.dp(16), Ui.dp(15), Ui.dp(16), Ui.dp(15));
        android.graphics.drawable.GradientDrawable bg = Ui.round(Ui.card(), Ui.cardRadius());
        bg.setStroke(Math.max(1, Ui.dp(1f)), Ui.alpha(0xFFFF2D55, Ui.dark ? 0.45f : 0.30f));
        card.setBackground(bg);

        LinearLayout hdr = new LinearLayout(m);
        addNoticeHeader(hdr, m, card);

        String loc = (country != null && !country.isEmpty())
                ? m.getString(R.string.ytm_kr_block_loc, country, (address == null || address.isEmpty()) ? "-" : address)
                : m.getString(R.string.ytm_kr_block_loc_unknown);
        TextView body = Ui.text(m, m.getString(R.string.ytm_kr_block_body) + "\n" + loc, 12.5f, Ui.regular, Ui.text2());
        body.setSingleLine(false);
        body.setLineSpacing(Ui.dpf(2), 1f);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = Ui.dp(8);
        card.addView(body, blp);

        addRegionButtons(m, onReload, card);

        wrap.addView(card, Widgets.MW);
        return wrap;
    }

    private static void addNoticeHeader(LinearLayout hdr, MainActivity m, LinearLayout card) {
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        hdr.addView(new Icons.IconView(m, Icons.GLOBE, 19, 0xFFFF2D55), new LinearLayout.LayoutParams(Ui.dp(22), Ui.dp(22)));
        TextView title = Ui.text(m, m.getString(R.string.ytm_kr_block_title), 14.5f, Ui.bold, Ui.text());
        title.setSingleLine(false);
        title.setPadding(Ui.dp(8), 0, 0, 0);
        hdr.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(hdr, Widgets.MW);
    }

    private static void addRegionButtons(MainActivity m, Runnable onReload, LinearLayout card) {
        LinearLayout btnRow = new LinearLayout(m);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams brLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        brLp.topMargin = Ui.dp(12);

        TextView usBtn = Ui.text(m, m.getString(R.string.ytm_vpn_connect_us), 13f, Ui.semibold, 0xFFFFFFFF);
        usBtn.setGravity(Gravity.CENTER);
        usBtn.setPadding(Ui.dp(12), Ui.dp(10), Ui.dp(12), Ui.dp(10));
        usBtn.setBackground(Expressive.filled(100));
        usBtn.setOnClickListener(v -> {
            android.widget.Toast.makeText(m, m.getString(R.string.ytm_vpn_connecting, m.getString(R.string.ytm_vpn_us)), android.widget.Toast.LENGTH_SHORT).show();
            YtmVpn.setRegion(m, YtmVpn.REGION_US, ok -> {
                android.widget.Toast.makeText(m, ok
                        ? m.getString(R.string.ytm_vpn_connected, m.getString(R.string.ytm_vpn_us))
                        : m.getString(R.string.ytm_vpn_connect_failed, m.getString(R.string.ytm_vpn_us)), android.widget.Toast.LENGTH_LONG).show();
                if (ok && onReload != null) onReload.run();
            });
        });
        Ui.press(usBtn, 0.95f);
        LinearLayout.LayoutParams uLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        uLp.rightMargin = Ui.dp(8);
        btnRow.addView(usBtn, uLp);

        addJpButton(m, onReload, btnRow);
        card.addView(btnRow, brLp);
    }

    private static void addJpButton(MainActivity m, Runnable onReload, LinearLayout btnRow) {
        TextView jpBtn = Ui.text(m, m.getString(R.string.ytm_vpn_connect_jp), 13f, Ui.semibold, Ui.text());
        jpBtn.setGravity(Gravity.CENTER);
        jpBtn.setPadding(Ui.dp(12), Ui.dp(10), Ui.dp(12), Ui.dp(10));
        jpBtn.setBackground(Ui.round(Ui.chip(), 100));
        jpBtn.setOnClickListener(v -> {
            android.widget.Toast.makeText(m, m.getString(R.string.ytm_vpn_connecting, m.getString(R.string.ytm_vpn_jp)), android.widget.Toast.LENGTH_SHORT).show();
            YtmVpn.setRegion(m, YtmVpn.REGION_JP, ok -> {
                android.widget.Toast.makeText(m, ok
                        ? m.getString(R.string.ytm_vpn_connected, m.getString(R.string.ytm_vpn_jp))
                        : m.getString(R.string.ytm_vpn_connect_failed, m.getString(R.string.ytm_vpn_jp)), android.widget.Toast.LENGTH_LONG).show();
                if (ok && onReload != null) onReload.run();
            });
        });
        Ui.press(jpBtn, 0.95f);
        btnRow.addView(jpBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
    }

    static void tidalHome(Page page) {
        MainActivity m = page.main;
        LinearLayout content = page.content;
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        int greet = h >= 5 && h < 12 ? R.string.greet_morning : (h >= 12 && h < 18 ? R.string.greet_afternoon : R.string.greet_evening);
        boolean showcase = LocalHome.showcaseOn(m) && Tidal.loggedIn();
        if (!showcase) content.addView(greetingHeader(m, m.getString(greet)));
        if (addTidalSignInHint(content, m)) return;
        LinearLayout slot = new LinearLayout(m);
        slot.setOrientation(LinearLayout.VERTICAL);
        content.addView(slot, Widgets.MW);
        slot.addView(Widgets.spinner(m, 220));
        Tidal.fetchHome(sections -> {
            showTidalSections(slot, sections, m, page);
        });
    }

    private static boolean addTidalSignInHint(LinearLayout content, MainActivity m) {
        if (!Tidal.loggedIn()) {
            content.addView(Widgets.messageCard(m, Icons.TIDAL,
                    m.getString(R.string.tidal_client_id_help),
                    m.getString(R.string.connect_tidal),
                    v -> {
                        if (Tidal.configured()) Tidal.login(m);
                        else m.push(new Settings.TidalAccountPage(m));
                    }));
            return true;
        }
        return false;
    }

    private static void showTidalSections(LinearLayout slot, Map<String, List<Widgets.Item>> sections, MainActivity m, Page page) {
        slot.removeAllViews();
        if (sections == null || sections.isEmpty()) {
            slot.addView(Widgets.messageCard(m, Icons.TIDAL, m.getString(R.string.load_failed),
                    m.getString(R.string.retry), v -> page.rebuild()));
            return;
        }
        if (LocalHome.showcaseOn(m)) {
            List<Widgets.Item> pick = LocalHome.pickShowcase(sections.get("albums_love"), sections.get("playlists_love"),
                    sections.get("albums"), sections.get("playlists"));
            if (pick.size() >= 2) LocalHome.addShowcase(slot, page, pick, LocalHome.streamPlay(page), R.string.home_for_you);
            else slot.addView(greetingHeader(m, m.getString(R.string.tab_home)));
        }
        showTidalPicks(sections, slot, m);
        showTidalCollection(sections, slot, m);
        for (Map.Entry<String, List<Widgets.Item>> en : sections.entrySet()) {
            String k = en.getKey();
            if ("tracks".equals(k) || "albums_love".equals(k) || "playlists_love".equals(k)
                    || "albums".equals(k) || "playlists".equals(k) || "artists".equals(k)) continue;
            List<Widgets.Item> l = en.getValue();
            if (l == null || l.isEmpty()) continue;
            slot.addView(Widgets.section(m, k));
            Widgets.trackColumns(slot, l, i -> m.playList(l, i, k));
        }
    }

    private static void showTidalPicks(Map<String, List<Widgets.Item>> sections, LinearLayout slot, MainActivity m) {
        List<Widgets.Item> tracks = sections.get("tracks");
        if (tracks != null && !tracks.isEmpty()) {
            slot.addView(Widgets.section(m, m.getString(R.string.home_for_you)));
            Widgets.trackColumns(slot, tracks, i -> m.playList(tracks, i, "TIDAL"));
        }
        List<Widgets.Item> recAlbums = sections.get("albums_love");
        if (recAlbums != null && !recAlbums.isEmpty()) {
            slot.addView(Widgets.section(m, m.getString(R.string.tidal_albums_love)));
            LinearLayout row = Widgets.rail(slot, 8);
            for (Widgets.Item x : recAlbums) Widgets.addToRail(row, Widgets.squareCard(m, x, Widgets.squareDp(), v -> m.openItem(x)), Ui.dp(Widgets.squareDp()));
        }
        List<Widgets.Item> recPls = sections.get("playlists_love");
        if (recPls != null && !recPls.isEmpty()) {
            slot.addView(Widgets.section(m, m.getString(R.string.tidal_playlists_love)));
            LinearLayout row = Widgets.rail(slot, 8);
            for (Widgets.Item x : recPls) Widgets.addToRail(row, Widgets.squareCard(m, x, Widgets.squareDp(), v -> m.openItem(x)), Ui.dp(Widgets.squareDp()));
        }
    }

    private static void showTidalCollection(Map<String, List<Widgets.Item>> sections, LinearLayout slot, MainActivity m) {
        List<Widgets.Item> albums = sections.get("albums");
        if (albums != null && !albums.isEmpty()) {
            slot.addView(Widgets.section(m, m.getString(R.string.lib_albums)));
            LinearLayout row = Widgets.rail(slot, 8);
            for (Widgets.Item x : albums) Widgets.addToRail(row, Widgets.squareCard(m, x, Widgets.squareDp(), v -> m.openItem(x)), Ui.dp(Widgets.squareDp()));
        }
        List<Widgets.Item> pls = sections.get("playlists");
        if (pls != null && !pls.isEmpty()) {
            slot.addView(Widgets.section(m, m.getString(R.string.home_playlists)));
            LinearLayout row = Widgets.rail(slot, 8);
            for (Widgets.Item x : pls) Widgets.addToRail(row, Widgets.squareCard(m, x, Widgets.squareDp(), v -> m.openItem(x)), Ui.dp(Widgets.squareDp()));
        }
        List<Widgets.Item> artists = sections.get("artists");
        if (artists != null && !artists.isEmpty()) {
            slot.addView(Widgets.section(m, m.getString(R.string.home_artists)));
            LinearLayout row = Widgets.rail(slot, 8);
            for (Widgets.Item x : artists) Widgets.addToRail(row, Widgets.squareCard(m, x, Widgets.squareDp(), v -> m.openItem(x)), Ui.dp(Widgets.squareDp()));
        }
    }

    static final class HomePage extends Page {
        /** E style: the greeting is the headline, so the page title stays small at the top. */
        @Override boolean compactRoot() { return (Ui.eStyle && !back) || super.compactRoot(); }

        HomePage(MainActivity m) {
            super(m, m.getString(R.string.tab_home), true);
            onPullRefresh = () -> {
                if (main.isLocalSource()) LocalMusic.load(main, this::rebuild);
                else {
                    if (!main.isYtmSource() && !main.isTidalSource()) Spotify.invalidateUserCache();
                    rebuild();
                }
            };
        }

        @Override void build() {
            MainActivity m = main;
            LocalHome.clearWash(this);
            if (m.isLocalSource()) { localHome(this); return; }
            if (m.isYtmSource()) { ytmHome(this); return; }
            if (m.isTidalSource()) { tidalHome(this); return; }
            if (!Spotify.loggedIn()) { connectPrompt(this, content); return; }
            int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
            int greet = h >= 5 && h < 12 ? R.string.greet_morning : (h >= 12 && h < 18 ? R.string.greet_afternoon : R.string.greet_evening);
            // sections in the user's order (Settings → Content → Home order)
            Map<String, LinearLayout> slots = new java.util.HashMap<>();
            for (String k : homeOrder(m)) slots.put(k, slot());
            LinearLayout s1 = slots.get("recent"), s2 = slots.get("playlists"), s3 = slots.get("foryou"),
                    s4 = slots.get("artists"), s5 = slots.get("charts");
            LinearLayout sUnified = slot();
            LinearLayout sListenAgain = slot();
            LinearLayout sSavedAlbums = slot();
            LinearLayout sLikedSongs = slot();
            LinearLayout sTopArtistRel = slot();
            LinearLayout sFollowed = slot();
            LinearLayout sLongTop = slot();
            boolean showcase = LocalHome.showcaseOn(m);
            if (!showcase) {
                s1.addView(greetingHeader(m, m.getString(greet)));
                if (Settings.pref(m, "home_recap", true)) s1.addView(recapBanner(m, false), Widgets.MW);
            }
            addSharedPlaylists(UnifiedPlaylist.list(m), sUnified, m);
            View sp = Widgets.spinner(m, 192);
            s1.addView(sp);
            loadRecent(s1, sListenAgain, sp, m, showcase, m.getString(greet));

            loadRail(s2, R.string.home_playlists, "/me/playlists?limit=50", "items", 92);

            s3.addView(Widgets.section(m, m.getString(R.string.home_for_you)));
            // Share exact query string with RecapPage so Home & Recap reuse 1 cached response (zero duplicate calls!)
            loadTopTracks(s3, m);

            loadSavedAlbums(sSavedAlbums, m);
            loadTrackColumns(sLikedSongs, R.string.lib_liked, "/me/tracks?limit=20", true, m);

            if (Settings.pref(m, "home_artists", true))
                loadTopArtistsAndReleases(s4, sTopArtistRel, m);

            loadFollowedArtists(sFollowed, m);
            loadTrackColumns(sLongTop, R.string.all_time_favorites, "/me/top/tracks?limit=20&time_range=long_term", false, m);

            addCharts(s5, m);
        }

        /** B1B6: the recently played albums become the cover showcase, with the Recap card under it. */
        private boolean showcaseRecent(LinearLayout s1, List<Widgets.Item> albums, String greeting) {
            List<Widgets.Item> pick = LocalHome.pickShowcase(albums);
            if (pick.size() >= 2) LocalHome.addShowcase(s1, this, pick, LocalHome.streamPlay(this), R.string.home_recent);
            else s1.addView(greetingHeader(main, greeting));
            if (Settings.pref(main, "home_recap", true)) s1.addView(recapBanner(main, false), Widgets.MW);
            return pick.size() >= 2;
        }

        private void loadRecent(LinearLayout s1, LinearLayout sListenAgain, View sp, MainActivity m, boolean showcase, String greeting) {
            Spotify.get("/me/player/recently-played?limit=50", new Spotify.Cb() {
                @Override public void ok(JSONObject json) {
                    s1.removeView(sp);
                    JSONArray array = json.optJSONArray("items");
                    Map<String, Widgets.Item> albums = new LinkedHashMap<>();
                    List<Widgets.Item> recentTracks = new ArrayList<>();
                    java.util.Set<String> seenTr = new java.util.HashSet<>();
                    SimpleDateFormat in = ISO_UTC_FMT.get();
                    SimpleDateFormat out = SHORT_DATE_FMT.get();
                    if (array != null) for (int i = 0; i < array.length(); i++) {
                        JSONObject it = array.optJSONObject(i);
                        JSONObject tr = it == null ? null : it.optJSONObject("track");
                        if (tr != null && recentTracks.size() < 20 && seenTr.add(tr.optString("id"))) {
                            recentTracks.add(Widgets.Item.of(tr));
                        }
                        JSONObject al = tr == null ? null : tr.optJSONObject("album");
                        if (al == null || albums.size() >= 12 || albums.containsKey(al.optString("id"))) continue;
                        Widgets.Item x = Widgets.Item.of(al);
                        try {
                            String pa = it.optString("played_at");
                            Date d = in.parse(pa.length() > 19 ? pa.substring(0, 19) : pa);
                            x.caption = out.format(d);
                        } catch (Exception e) { x.caption = ""; }
                        x.icon = Icons.CLOCK;
                        albums.put(al.optString("id"), x);
                    }
                    // Item 5: zero-extra-API "Listen again" track shelf from the same recently-played payload
                    if (!recentTracks.isEmpty()) {
                        sListenAgain.addView(Widgets.section(m, m.getString(R.string.listen_again)));
                        Widgets.trackColumns(sListenAgain, recentTracks, i -> m.playList(recentTracks, i, null));
                    } else {
                        sListenAgain.setVisibility(GONE);
                    }
                    if (showcase && showcaseRecent(s1, new ArrayList<>(albums.values()), greeting)) return;
                    if (albums.isEmpty()) { if (!showcase) s1.setVisibility(GONE); return; }
                    if (showcase) s1.addView(Widgets.section(m, m.getString(R.string.home_recent)));
                    LinearLayout row = Widgets.rail(s1, 8);
                    for (Widgets.Item x : albums.values())
                        Widgets.addToRail(row, Widgets.posterCard(m, x, v -> m.openItem(x)), Widgets.posterW());
                }
                @Override public void err(int code, String msg) {
                    sListenAgain.setVisibility(GONE);
                    if (!showcase) { s1.setVisibility(GONE); return; }
                    s1.removeView(sp);
                    showcaseRecent(s1, new ArrayList<>(), greeting);
                }
            });
        }

        private void loadSavedAlbums(LinearLayout slot, MainActivity m) {
            slot.addView(Widgets.section(m, m.getString(R.string.saved_albums)));
            Spotify.get("/me/albums?limit=20", new Spotify.Cb() {
                @Override public void ok(JSONObject o) {
                    JSONArray arr = o.optJSONArray("items");
                    List<Widgets.Item> l = new ArrayList<>();
                    if (arr != null) for (int i = 0; i < arr.length(); i++) {
                        JSONObject it = arr.optJSONObject(i);
                        JSONObject al = it == null ? null : it.optJSONObject("album");
                        if (al != null) l.add(Widgets.Item.of(al));
                    }
                    if (l.isEmpty()) { slot.setVisibility(GONE); return; }
                    LinearLayout row = Widgets.rail(slot, 8);
                    for (Widgets.Item x : l) Widgets.addToRail(row, Widgets.squareCard(m, x, Widgets.squareDp(), v -> m.openItem(x)), Ui.dp(Widgets.squareDp()));
                }
                @Override public void err(int c, String e) { slot.setVisibility(GONE); }
            });
        }

        private void loadTrackColumns(LinearLayout slot, int titleRes, String path, boolean unwrapTrack, MainActivity m) {
            slot.addView(Widgets.section(m, m.getString(titleRes)));
            Spotify.get(path, new Spotify.Cb() {
                @Override public void ok(JSONObject o) {
                    JSONArray arr = o.optJSONArray("items");
                    List<Widgets.Item> l = new ArrayList<>();
                    if (arr != null) for (int i = 0; i < arr.length(); i++) {
                        JSONObject it = arr.optJSONObject(i);
                        JSONObject tr = unwrapTrack && it != null ? it.optJSONObject("track") : it;
                        if (tr != null) l.add(Widgets.Item.of(tr));
                    }
                    if (l.isEmpty()) { slot.setVisibility(GONE); return; }
                    Widgets.trackColumns(slot, l, i -> m.playList(l, i, null));
                }
                @Override public void err(int c, String e) { slot.setVisibility(GONE); }
            });
        }

        private void loadTopArtistsAndReleases(LinearLayout slot, LinearLayout relSlot, MainActivity m) {
            slot.addView(Widgets.section(m, m.getString(R.string.home_artists)));
            Spotify.get("/me/top/artists?limit=15&time_range=medium_term", new Spotify.Cb() {
                @Override public void ok(JSONObject o) {
                    List<Widgets.Item> l = items(o.optJSONArray("items"));
                    if (l.isEmpty()) { slot.setVisibility(GONE); relSlot.setVisibility(GONE); return; }
                    LinearLayout row = Widgets.rail(slot, 8);
                    for (Widgets.Item x : l) Widgets.addToRail(row, Widgets.squareCard(m, x, Widgets.squareDp(), v -> m.openItem(x)), Ui.dp(Widgets.squareDp()));
                    Widgets.Item seed = l.get(0);
                    if (seed.id != null && !seed.id.isEmpty()) {
                        relSlot.addView(Widgets.section(m, m.getString(R.string.releases_by, Widgets.nonEmpty(seed.title, ""))));
                        Spotify.get("/artists/" + seed.id + "/albums?include_groups=album,single&limit=10", new Spotify.Cb() {
                            @Override public void ok(JSONObject ao) {
                                List<Widgets.Item> al = items(ao.optJSONArray("items"));
                                if (al.isEmpty()) { relSlot.setVisibility(GONE); return; }
                                LinearLayout r = Widgets.rail(relSlot, 8);
                                for (Widgets.Item x : al) Widgets.addToRail(r, Widgets.squareCard(m, x, Widgets.squareDp(), v -> m.openItem(x)), Ui.dp(Widgets.squareDp()));
                            }
                            @Override public void err(int c, String e) { relSlot.setVisibility(GONE); }
                        });
                    }
                }
                @Override public void err(int c, String e) { slot.setVisibility(GONE); relSlot.setVisibility(GONE); }
            });
        }

        private void loadFollowedArtists(LinearLayout slot, MainActivity m) {
            slot.addView(Widgets.section(m, m.getString(R.string.followed_artists)));
            Spotify.get("/me/following?type=artist&limit=20", new Spotify.Cb() {
                @Override public void ok(JSONObject o) {
                    JSONObject ar = o.optJSONObject("artists");
                    List<Widgets.Item> l = items(ar == null ? null : ar.optJSONArray("items"));
                    if (l.isEmpty()) { slot.setVisibility(GONE); return; }
                    LinearLayout row = Widgets.rail(slot, 8);
                    for (Widgets.Item x : l) Widgets.addToRail(row, Widgets.squareCard(m, x, Widgets.squareDp(), v -> m.openItem(x)), Ui.dp(Widgets.squareDp()));
                }
                @Override public void err(int c, String e) { slot.setVisibility(GONE); }
            });
        }

        private void loadTopTracks(LinearLayout s3, MainActivity m) {
            Spotify.get("/me/top/tracks?limit=20&time_range=short_term", new Spotify.Cb() {
                @Override public void ok(JSONObject o) {
                    List<Widgets.Item> l = items(o.optJSONArray("items"));
                    if (l.isEmpty()) { s3.setVisibility(GONE); return; }
                    Widgets.trackColumns(s3, l, i -> m.playList(l, i, null));
                }
                @Override public void err(int c, String e) { s3.setVisibility(GONE); }
            });
        }

        private void addCharts(LinearLayout s5, MainActivity m) {
            s5.addView(Widgets.section(m, m.getString(R.string.home_charts)));
            LinearLayout charts = Widgets.rail(s5, 8);
            String[][] ranges = {{"short_term", m.getString(R.string.chart_short)}, {"medium_term", m.getString(R.string.chart_medium)}, {"long_term", m.getString(R.string.chart_long)}};
            int[][] cols = {{0xFF32D74B, 0xFF8BE36A}, {0xFF5E3BEE, 0xFF2E2A8F}, {0xFFFF375F, 0xFFFF8A65}};
            for (int i = 0; i < ranges.length; i++) {
                final String range = ranges[i][0], label = ranges[i][1];
                Widgets.addToRail(charts, Widgets.gradientTile(m, label, null, cols[i][0], cols[i][1], Widgets.squareDp(),
                        v -> m.push(new ListPage(m, label, "top:" + range))), Ui.dp(Widgets.squareDp()));
            }
        }

        private void loadRail(LinearLayout slot, int titleRes, String path, String key, int size) {
            MainActivity m = main;
            slot.addView(Widgets.section(m, m.getString(titleRes)));
            Spotify.get(path, new Spotify.Cb() {
                @Override public void ok(JSONObject o) {
                    List<Widgets.Item> l = items(o.optJSONArray(key));
                    if (l.isEmpty()) { slot.setVisibility(GONE); return; }
                    LinearLayout row = Widgets.rail(slot, 8);
                    for (Widgets.Item x : l) Widgets.addToRail(row, Widgets.squareCard(m, x, Widgets.squareDp(), v -> m.openItem(x)), Ui.dp(Widgets.squareDp()));
                }
                @Override public void err(int c, String e) { slot.setVisibility(GONE); }
            });
        }
    }

    // ------------------------------------------------------------------ Explore
    static final class ExplorePage extends Page {
        static final String[] QUERIES = {"top hits", "k-pop", "pop", "hip hop", "r&b", "j-pop", "rock", "indie", "jazz", "classical", "ballad", "electronic"};
        private LinearLayout body;
        private int req;
        private int currentIdx = 0;
        private int seedSalt = 0;

        ExplorePage(MainActivity m) { super(m, m.getString(R.string.tab_explore), true); }

        @Override void build() {
            MainActivity m = main;
            if (m.isLocalSource()) { buildLocal(); return; }
            if (m.isYtmSource()) { buildYtm(); return; }
            if (m.isTidalSource()) { buildTidal(); return; }
            if (!Spotify.loggedIn()) { connectPrompt(this, content); return; }

            // Replace first genre chip with dynamic personalized "For you" feed
            String[] rawGenres = m.getResources().getStringArray(R.array.genres);
            String[] labels = new String[rawGenres.length];
            labels[0] = m.getString(R.string.exp_for_you);
            for (int i = 1; i < rawGenres.length; i++) labels[i] = rawGenres[i];

            LinearLayout bar = new LinearLayout(m);
            bar.setOrientation(LinearLayout.HORIZONTAL);
            bar.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bl.topMargin = Ui.dp(10);
            bl.bottomMargin = Ui.dp(10);

            Widgets.Chips chips = new Widgets.Chips(m, labels, idx -> { currentIdx = idx; load(idx); });
            bar.addView(chips, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            View refreshBtn = makeRefreshChip(m, () -> { seedSalt++; load(currentIdx); });
            LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(34));
            rl.leftMargin = Ui.dp(6);
            rl.rightMargin = Ui.dp(16);
            bar.addView(refreshBtn, rl);
            content.addView(bar, bl);

            body = new LinearLayout(m);
            body.setOrientation(LinearLayout.VERTICAL);
            content.addView(body, Widgets.MW);
            load(currentIdx);
        }

        private static View makeRefreshChip(Context c, Runnable onClick) {
            LinearLayout b = new LinearLayout(c);
            b.setOrientation(LinearLayout.HORIZONTAL);
            b.setGravity(Gravity.CENTER);
            b.setPadding(Ui.dp(12), 0, Ui.dp(12), 0);
            b.setBackground(Ui.round(Ui.chip(), 100));
            b.addView(new Icons.IconView(c, Icons.REPEAT, 14, Ui.ACCENT), new LinearLayout.LayoutParams(Ui.dp(16), Ui.dp(16)));
            TextView t = Ui.text(c, c.getString(R.string.exp_refresh), 12, Ui.semibold, Ui.ACCENT);
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tl.leftMargin = Ui.dp(5);
            b.addView(t, tl);
            b.setOnClickListener(v -> onClick.run());
            Ui.press(b, 0.94f);
            return b;
        }

        private void buildYtm() {
            MainActivity m = main;
            String[] genres = m.getResources().getStringArray(R.array.genres);
            Widgets.Chips chips = new Widgets.Chips(m, genres, idx -> loadYtmGenre(idx));
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cl.topMargin = Ui.dp(10);
            cl.bottomMargin = Ui.dp(10);
            content.addView(chips, cl);
            body = new LinearLayout(m);
            body.setOrientation(LinearLayout.VERTICAL);
            content.addView(body, Widgets.MW);
            loadYtmGenre(0);
        }

        private void loadYtmGenre(int idx) {
            final int requestId = ++req;
            MainActivity m = main;
            body.removeAllViews();
            body.addView(Widgets.spinner(m, 200));
            if (loadYtmFeed(idx, requestId, m)) return;
            YouTubeMusic.searchAll(QUERIES[idx % QUERIES.length] + " music", bundle -> {
                if (requestId != req) return;
                body.removeAllViews();
                if (bundle == null || bundle.isEmpty()) {
                    body.addView(Widgets.caption(m, m.getString(R.string.load_failed)));
                    return;
                }
                List<Widgets.Item> collections = new ArrayList<>(bundle.albums);
                collections.addAll(bundle.playlists);
                Widgets.Item heroItem = !collections.isEmpty() ? collections.get(0)
                        : (!bundle.tracks.isEmpty() ? bundle.tracks.get(0) : null);
                if (heroItem != null) body.addView(hero(heroItem));
                if (!bundle.tracks.isEmpty()) {
                    body.addView(Widgets.section(m, m.getString(R.string.exp_fresh_tracks)));
                    addTrackCard(body, bundle.tracks, Math.min(10, bundle.tracks.size()));
                }
                if (collections.size() > 1) {
                    body.addView(Widgets.section(m, m.getString(R.string.exp_discover_albums)));
                    addGrid(body, collections, 1);
                }
                animateBodyIn();
            });
        }

        private boolean loadYtmFeed(int idx, int requestId, MainActivity m) {
            if (idx == 0) {
                YouTubeMusic.fetchExploreCharts(list -> {
                    if (requestId != req) return;
                    body.removeAllViews();
                    if (list == null || list.isEmpty()) {
                        body.addView(Widgets.caption(m, m.getString(R.string.load_failed)));
                        return;
                    }
                    List<Widgets.Item> tracks = new ArrayList<>();
                    List<Widgets.Item> albums = new ArrayList<>();
                    for (Widgets.Item x : list) {
                        if (x.track != null) tracks.add(x);
                        else if ("ytm_album".equals(x.type) || "ytm_playlist".equals(x.type)) albums.add(x);
                    }
                    Widgets.Item heroItem = !albums.isEmpty() ? albums.get(0) : list.get(0);
                    body.addView(hero(heroItem));
                    if (!tracks.isEmpty()) {
                        body.addView(Widgets.section(m, m.getString(R.string.ytm_charts)));
                        addTrackCard(body, tracks, Math.min(12, tracks.size()));
                    }
                    if (albums.size() > 1) {
                        body.addView(Widgets.section(m, m.getString(R.string.exp_discover_albums)));
                        addGrid(body, albums, 1);
                    }
                    animateBodyIn();
                });
                return true;
            }
            return false;
        }

        private void buildTidal() {
            MainActivity m = main;
            if (!Tidal.loggedIn()) {
                content.addView(Widgets.messageCard(m, Icons.TIDAL,
                        m.getString(R.string.tidal_client_id_help),
                        m.getString(R.string.connect_tidal),
                        v -> {
                            if (Tidal.configured()) Tidal.login(m);
                            else m.push(new Settings.TidalAccountPage(m));
                        }));
                return;
            }
            String[] labels = m.getResources().getStringArray(R.array.genres);
            Widgets.Chips chips = new Widgets.Chips(m, labels, this::loadTidalGenre);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.topMargin = Ui.dp(10);
            clp.bottomMargin = Ui.dp(10);
            content.addView(chips, clp);
            body = slot();
            loadTidalGenre(0);
        }

        private void loadTidalGenre(int idx) {
            final int requestId = ++req;
            MainActivity m = main;
            body.removeAllViews();
            body.addView(Widgets.spinner(m, 240));
            String query = QUERIES[idx % QUERIES.length];
            Tidal.search(query, bundle -> {
                if (requestId != req) return;
                body.removeAllViews();
                if (bundle == null || bundle.isEmpty()) {
                    body.addView(Widgets.caption(m, m.getString(R.string.load_failed)));
                    return;
                }
                List<Widgets.Item> collections = new ArrayList<>(bundle.albums);
                collections.addAll(bundle.playlists);
                Widgets.Item heroItem = !collections.isEmpty() ? collections.get(0)
                        : (!bundle.tracks.isEmpty() ? bundle.tracks.get(0) : null);
                if (heroItem != null) body.addView(hero(heroItem));
                if (!bundle.tracks.isEmpty()) {
                    body.addView(Widgets.section(m, m.getString(R.string.exp_fresh_tracks)));
                    addTrackCard(body, bundle.tracks, Math.min(12, bundle.tracks.size()));
                }
                if (collections.size() > 1) {
                    body.addView(Widgets.section(m, m.getString(R.string.exp_discover_albums)));
                    addGrid(body, collections, 1);
                }
                animateBodyIn();
            });
        }

        private void load(int idx) {
            final int requestId = ++req;
            final int salt = seedSalt;
            MainActivity m = main;
            body.animate().alpha(0f).setDuration(120).withEndAction(() -> {
                if (requestId != req) return;
                body.removeAllViews();
                body.addView(Widgets.spinner(m, 260));
                body.setAlpha(1f);
                if (idx == 0) {
                    loadForYou(requestId, salt);
                } else {
                    loadGenre(idx, requestId, salt);
                }
            }).start();
        }

        private void loadForYou(int my, int salt) {
            MainActivity m = main;
            Spotify.IO.execute(() -> {
                findForYou(salt, my, m);
            });
        }

        private void findForYou(int salt, int requestId, MainActivity m) {
            java.util.Random rng = new java.util.Random(System.nanoTime() ^ ((long) (salt + 1) * 0x9E3779B97F4A7C15L));
            java.util.Set<String> recentTrackIds = new java.util.HashSet<>();
            java.util.LinkedHashMap<String, JSONObject> seedArtists = new java.util.LinkedHashMap<>();
            java.util.LinkedHashMap<String, JSONObject> fallbackAlbums = new java.util.LinkedHashMap<>();
            java.util.List<String> seedGenres = new java.util.ArrayList<>();

            // 1) Fetch recently-played & top-artists IN PARALLEL (exact same URLs as Home -> instant 0-call cache hits!)
            java.util.concurrent.Future<JSONObject> fRec = fetchQuietly("/me/player/recently-played?limit=50");
            java.util.concurrent.Future<JSONObject> fTop = fetchQuietly("/me/top/artists?limit=15&time_range=medium_term");
            readRecent(fRec, recentTrackIds, fallbackAlbums, seedArtists);
            readTopArtists(fTop, seedArtists, seedGenres);

            java.util.List<JSONObject> artistList = new java.util.ArrayList<>(seedArtists.values());
            java.util.Collections.shuffle(artistList, rng);
            java.util.Collections.shuffle(seedGenres, rng);

            String becauseArtistName = null;
            String favId = null;
            if (!artistList.isEmpty()) {
                JSONObject fav = artistList.get(0);
                becauseArtistName = fav.optString("name", "");
                favId = fav.optString("id", "");
            }

            // 2) Build 1 focused discovery query & run in parallel with the favorite artist's albums (2 calls total, 0 when cached)
            java.util.List<String> queries = new java.util.ArrayList<>();
            java.util.Set<String> usedGenres = new java.util.HashSet<>();
            chooseQueries(seedGenres, usedGenres, queries, artistList, rng);

            java.util.concurrent.Future<JSONObject> fFavAlbums = (favId != null && !favId.isEmpty())
                    ? fetchQuietly("/artists/" + favId + "/albums?include_groups=album,single&limit=10") : null;

            final int off = (salt % 2) * 10;
            java.util.List<java.util.concurrent.Future<JSONObject>> fSearches = new java.util.ArrayList<>();
            startSearches(queries, fSearches, off);

            showFound(fFavAlbums, fSearches, recentTrackIds, fallbackAlbums, rng, requestId, m, becauseArtistName);
        }

        /** Waits for the running requests, mixes what they found and hands it to the page. */
        private void showFound(java.util.concurrent.Future<JSONObject> fFavAlbums, java.util.List<java.util.concurrent.Future<JSONObject>> fSearches,
                java.util.Set<String> recentTrackIds, java.util.LinkedHashMap<String, JSONObject> fallbackAlbums, java.util.Random rng,
                int requestId, MainActivity m, String becauseArtistName) {
            java.util.LinkedHashMap<String, JSONObject> becauseAlbums = new java.util.LinkedHashMap<>();
            java.util.LinkedHashMap<String, JSONObject> freshTracksMap = new java.util.LinkedHashMap<>();
            java.util.LinkedHashMap<String, JSONObject> discoverAlbums = new java.util.LinkedHashMap<>();

            readFavouriteAlbums(fFavAlbums, becauseAlbums);

            readSearches(fSearches, recentTrackIds, freshTracksMap, becauseAlbums, discoverAlbums);

            if (discoverAlbums.isEmpty() && !fallbackAlbums.isEmpty()) discoverAlbums.putAll(fallbackAlbums);

            JSONArray trackArr = shuffledArray(freshTracksMap.values(), 8, rng);
            JSONArray discArr = shuffledArray(discoverAlbums.values(), 18, rng);
            JSONArray becArr = new JSONArray();
            for (JSONObject o : becauseAlbums.values()) becArr.put(o);

            Spotify.MAIN.post(() -> {
                showForYou(requestId, trackArr, discArr, becArr, m, becauseArtistName);
            });
        }

        /** Runs a cached GET on the Spotify pool; the future holds null when it fails. */
        private static java.util.concurrent.Future<JSONObject> fetchQuietly(String path) {
            return Spotify.IO.submit(() -> {
                try { return Spotify.callCached(path); } catch (Exception e) { return null; }
            });
        }

        private static JSONArray shuffledArray(java.util.Collection<JSONObject> values, int max, java.util.Random rng) {
            java.util.List<JSONObject> shuffled = new java.util.ArrayList<>(values);
            java.util.Collections.shuffle(shuffled, rng);
            JSONArray out = new JSONArray();
            for (int i = 0; i < Math.min(max, shuffled.size()); i++) out.put(shuffled.get(i));
            return out;
        }

        private void readRecent(java.util.concurrent.Future<JSONObject> fRec, java.util.Set<String> recentTrackIds,
                LinkedHashMap<String, JSONObject> fallbackAlbums, LinkedHashMap<String, JSONObject> seedArtists) {
            try {
                JSONObject recObj = fRec.get(6, java.util.concurrent.TimeUnit.SECONDS);
                JSONArray rec = recObj == null ? null : recObj.optJSONArray("items");
                if (rec != null) {
                    for (int i = 0; i < rec.length(); i++) {
                        JSONObject tr = rec.optJSONObject(i);
                        if (tr != null && tr.optJSONObject("track") != null) tr = tr.optJSONObject("track");
                        if (tr == null) continue;
                        String tid = tr.optString("id");
                        if (!tid.isEmpty()) recentTrackIds.add(tid);
                        JSONObject al = tr.optJSONObject("album");
                        if (al != null && !al.optString("id").isEmpty()) fallbackAlbums.putIfAbsent(al.optString("id"), al);
                        JSONArray ars = tr.optJSONArray("artists");
                        if (ars != null && ars.length() > 0) {
                            JSONObject ar = ars.optJSONObject(0);
                            if (ar != null && !ar.optString("id").isEmpty()) seedArtists.putIfAbsent(ar.optString("id"), ar);
                        }
                    }
                }
            } catch (Exception ignored) {}
        }

        private void readTopArtists(java.util.concurrent.Future<JSONObject> fTop, LinkedHashMap<String, JSONObject> seedArtists,
                List<String> seedGenres) {
            try {
                JSONObject topObj = fTop.get(6, java.util.concurrent.TimeUnit.SECONDS);
                JSONArray ta = topObj == null ? null : topObj.optJSONArray("items");
                if (ta != null) {
                    for (int i = 0; i < ta.length(); i++) {
                        JSONObject ar = ta.optJSONObject(i);
                        if (ar == null) continue;
                        String id = ar.optString("id");
                        if (!id.isEmpty()) seedArtists.put(id, ar);
                        JSONArray gs = ar.optJSONArray("genres");
                        if (gs != null) {
                            for (int j = 0; j < gs.length(); j++) {
                                String g = gs.optString(j, "").trim();
                                if (!g.isEmpty()) seedGenres.add(g);
                            }
                        }
                    }
                }
            } catch (Exception ignored) {}
        }

        private void chooseQueries(List<String> seedGenres, java.util.Set<String> usedGenres, List<String> queries,
                List<JSONObject> artistList, java.util.Random rng) {
            for (String g : seedGenres) {
                if (usedGenres.add(g.toLowerCase(java.util.Locale.ROOT))) {
                    queries.add("genre:\"" + g + "\"");
                    break;
                }
            }
            if (queries.isEmpty() && !artistList.isEmpty()) {
                String nm = artistList.get(0).optString("name", "").trim();
                if (!nm.isEmpty()) queries.add(nm);
            }
            if (queries.isEmpty()) {
                queries.add(GENRE_QUERY[1 + rng.nextInt(GENRE_QUERY.length - 1)]);
            }
        }

        private void startSearches(List<String> queries, List<java.util.concurrent.Future<JSONObject>> fSearches, int off) {
            for (String query : queries) {
                final String fq = query;
                fSearches.add(Spotify.IO.submit(() -> {
                    try {
                        JSONObject r = Spotify.callCached("/search?type=track&limit=10&offset=" + off + "&q=" + Spotify.enc(fq));
                        JSONObject trs = r == null ? null : r.optJSONObject("tracks");
                        JSONArray a = trs == null ? null : trs.optJSONArray("items");
                        if ((a == null || a.length() == 0) && off > 0) {
                            r = Spotify.callCached("/search?type=track&limit=10&offset=0&q=" + Spotify.enc(fq));
                        }
                        return r;
                    } catch (Exception e) { return null; }
                }));
            }
        }

        private void readFavouriteAlbums(java.util.concurrent.Future<JSONObject> fFavAlbums, LinkedHashMap<String, JSONObject> becauseAlbums) {
            if (fFavAlbums != null) {
                try {
                    JSONObject favRes = fFavAlbums.get(8, java.util.concurrent.TimeUnit.SECONDS);
                    JSONArray al = favRes == null ? null : favRes.optJSONArray("items");
                    java.util.Set<String> seenNames = new java.util.HashSet<>();
                    if (al != null) {
                        for (int i = 0; i < al.length(); i++) {
                            JSONObject a = al.optJSONObject(i);
                            if (a != null && seenNames.add(a.optString("name").toLowerCase(java.util.Locale.ROOT))) {
                                becauseAlbums.put(a.optString("id"), a);
                            }
                        }
                    }
                } catch (Exception ignored) {}
            }
        }

        private void readSearches(List<java.util.concurrent.Future<JSONObject>> fSearches, java.util.Set<String> recentTrackIds,
                LinkedHashMap<String, JSONObject> freshTracksMap, LinkedHashMap<String, JSONObject> becauseAlbums,
                LinkedHashMap<String, JSONObject> discoverAlbums) {
            for (java.util.concurrent.Future<JSONObject> fs : fSearches) {
                try {
                    JSONObject r = fs.get(8, java.util.concurrent.TimeUnit.SECONDS);
                    JSONObject t = r == null ? null : r.optJSONObject("tracks");
                    JSONArray array = t == null ? null : t.optJSONArray("items");
                    if (array == null) continue;
                    for (int i = 0; i < array.length(); i++) {
                        JSONObject tr = array.optJSONObject(i);
                        if (tr == null) continue;
                        String tid = tr.optString("id");
                        if (!tid.isEmpty() && !recentTrackIds.contains(tid)) freshTracksMap.putIfAbsent(tid, tr);
                        JSONObject al = tr.optJSONObject("album");
                        if (al != null) {
                            String aid = al.optString("id");
                            if (!aid.isEmpty() && !becauseAlbums.containsKey(aid)) discoverAlbums.putIfAbsent(aid, al);
                        }
                    }
                } catch (Exception ignored) {}
            }
        }

        private void showForYou(int requestId, JSONArray trackArr, JSONArray discArr, JSONArray becArr, MainActivity m, String finalBecause) {
            if (requestId != req) return;
            body.removeAllViews();
            List<Widgets.Item> tracks = items(trackArr);
            List<Widgets.Item> disc = items(discArr);
            List<Widgets.Item> bec = items(becArr);
            if (disc.isEmpty() && tracks.isEmpty() && bec.isEmpty()) {
                body.addView(Widgets.caption(m, m.getString(R.string.load_failed)));
                return;
            }
            Widgets.Item heroItem = !disc.isEmpty() ? disc.get(0) : (!bec.isEmpty() ? bec.get(0) : null);
            if (heroItem != null) body.addView(hero(heroItem));

            if (!tracks.isEmpty()) {
                body.addView(Widgets.section(m, m.getString(R.string.exp_fresh_tracks)));
                addTrackCard(body, tracks, Math.min(6, tracks.size()));
            }
            if (!bec.isEmpty() && finalBecause != null && !finalBecause.isEmpty()) {
                body.addView(Widgets.section(m, m.getString(R.string.exp_because, finalBecause)));
                LinearLayout row = Widgets.rail(body, 10);
                int sz = Widgets.squareDp();
                for (Widgets.Item x : bec) {
                    Widgets.addToRail(row, Widgets.squareCard(m, x, sz, v -> m.openItem(x)), Ui.dp(sz));
                }
            }
            if (disc.size() > 1) {
                body.addView(Widgets.section(m, m.getString(R.string.exp_discover_albums)));
                addGrid(body, disc, 1);
            }
            animateBodyIn();
        }

        private void loadGenre(int idx, int requestId, int salt) {
            MainActivity m = main;
            fetchAlbumsAndTracks(GENRE_QUERY[idx % GENRE_QUERY.length], salt, (albums, tracks, err) -> {
                if (requestId != req) return;
                body.removeAllViews();
                if (err != null && albums.isEmpty() && tracks.isEmpty()) {
                    body.addView(Widgets.caption(m, m.getString(R.string.load_failed)));
                    return;
                }
                if (albums.isEmpty() && tracks.isEmpty()) {
                    body.addView(Widgets.caption(m, m.getString(R.string.empty)));
                    return;
                }
                if (!albums.isEmpty()) body.addView(hero(albums.get(0)));
                if (!tracks.isEmpty()) {
                    body.addView(Widgets.section(m, m.getString(R.string.exp_fresh_tracks)));
                    addTrackCard(body, tracks, Math.min(5, tracks.size()));
                }
                if (albums.size() > 1) {
                    body.addView(Widgets.section(m, m.getString(R.string.exp_discover_albums)));
                    addGrid(body, albums, 1);
                }
                animateBodyIn();
            });
        }

        private void animateBodyIn() {
            body.setAlpha(0f);
            body.setTranslationY(Ui.dp(10));
            body.animate().alpha(1f).translationY(0).setDuration(320).setInterpolator(Ui.EMPHASIZED).start();
        }

        private void addTrackCard(LinearLayout parent, List<Widgets.Item> tracks, int limit) {
            MainActivity m = main;
            LinearLayout card = new LinearLayout(m);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(Ui.round(Ui.card(), Ui.gStyle ? 26 : 14));
            card.setClipToOutline(true);
            for (int i = 0; i < limit; i++) {
                final int idx = i;
                Widgets.Item it = tracks.get(i);
                card.addView(Widgets.trackRow(m, it, 0, v -> m.playList(tracks, idx, null),
                        v -> m.trackMenu(it, v)), Widgets.MW);
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = lp.rightMargin = Ui.dp(16);
            parent.addView(card, lp);
        }

        interface GenreResult { void onDone(List<Widgets.Item> albums, List<Widgets.Item> tracks, Exception err); }

        /** Search filters per chip: fresh tracks in the genre (albums are always readable, unlike others' playlists). */
        private static final int THIS_YEAR = java.time.Year.now().getValue();
        private static final String RECENT = "year:" + (THIS_YEAR - 1) + "-" + THIS_YEAR, LATELY = "year:" + (THIS_YEAR - 2) + "-" + THIS_YEAR;
        static final String[] GENRE_QUERY = {RECENT, "genre:\"k-pop\" " + LATELY, "genre:pop " + LATELY,
                "genre:\"hip hop\" " + LATELY, "genre:r&b " + LATELY, "genre:\"j-pop\" " + LATELY, "genre:rock " + LATELY,
                "genre:indie " + LATELY, "genre:jazz", "genre:classical", "genre:\"k-ballad\"", "genre:edm " + LATELY};

        /** Dynamic genre exploration: 2 cached pages fetched IN PARALLEL for fast 1-RTT display. */
        private void fetchAlbumsAndTracks(String q, int salt, GenreResult cb) {
            Spotify.IO.execute(() -> {
                findAlbumsAndTracks(salt, q, cb);
            });
        }

        private void findAlbumsAndTracks(int salt, String query, Pages.ExplorePage.GenreResult cb) {
            java.util.Random rng = new java.util.Random(System.nanoTime() ^ ((long) (salt + 3) * 0x517CC1B727220A95L));
            java.util.LinkedHashMap<String, JSONObject> albums = new java.util.LinkedHashMap<>();
            java.util.LinkedHashMap<String, JSONObject> trackMap = new java.util.LinkedHashMap<>();
            java.util.Map<String, Integer> pop = new java.util.HashMap<>();
            final Exception[] first = {null};
            final int startOff = (salt % 2) * 10;
            java.util.List<java.util.concurrent.Future<JSONObject>> fPages = new java.util.ArrayList<>();
            startPages(startOff, fPages, query, first);
            readPages(fPages, trackMap, albums, rng, pop);
            java.util.List<JSONObject> alList = new java.util.ArrayList<>(albums.values());
            alList.sort((x, y) -> Integer.compare(pop.getOrDefault(y.optString("id"), 0), pop.getOrDefault(x.optString("id"), 0)));
            java.util.List<JSONObject> trList = new java.util.ArrayList<>(trackMap.values());
            java.util.Collections.shuffle(trList, rng);
            JSONArray alOut = new JSONArray();
            for (JSONObject o : alList) alOut.put(o);
            JSONArray trOut = new JSONArray();
            for (JSONObject o : trList) trOut.put(o);
            final Exception fe = first[0];
            Spotify.MAIN.post(() -> cb.onDone(items(alOut), items(trOut), fe));
        }

        private void startPages(int startOff, List<java.util.concurrent.Future<JSONObject>> fPages, String query, Exception[] first) {
            for (int page = 0; page < 2; page++) {
                final int p = page;
                final int off = startOff + p * 10;
                fPages.add(Spotify.IO.submit(() -> {
                    try {
                        JSONObject r = Spotify.callCached("/search?type=track&limit=10&offset=" + off + "&q=" + Spotify.enc(query));
                        JSONObject t = r == null ? null : r.optJSONObject("tracks");
                        JSONArray a = t == null ? null : t.optJSONArray("items");
                        if ((a == null || a.length() == 0) && off > 0 && p == 0) {
                            r = Spotify.callCached("/search?type=track&limit=10&offset=0&q=" + Spotify.enc(query));
                        }
                        return r;
                    } catch (Exception e) {
                        if (p == 0) first[0] = e;
                        return null;
                    }
                }));
            }
        }

        private void readPages(List<java.util.concurrent.Future<JSONObject>> fPages, LinkedHashMap<String, JSONObject> trackMap,
                LinkedHashMap<String, JSONObject> albums, java.util.Random rng, Map<String, Integer> pop) {
            for (java.util.concurrent.Future<JSONObject> fp : fPages) {
                try {
                    JSONObject r = fp.get(8, java.util.concurrent.TimeUnit.SECONDS);
                    JSONObject t = r == null ? null : r.optJSONObject("tracks");
                    JSONArray array = t == null ? null : t.optJSONArray("items");
                    if (array == null) continue;
                    for (int i = 0; i < array.length(); i++) {
                        JSONObject tr = array.optJSONObject(i);
                        if (tr == null) continue;
                        trackMap.putIfAbsent(tr.optString("id"), tr);
                        JSONObject al = tr.optJSONObject("album");
                        if (al == null) continue;
                        String id = al.optString("id");
                        if (!albums.containsKey(id)) albums.put(id, al);
                        int jitter = rng.nextInt(18);
                        pop.put(id, Math.max(pop.containsKey(id) ? pop.get(id) : 0, tr.optInt("popularity") + jitter));
                    }
                } catch (Exception ignored) {}
            }
        }

        /** Local explore: refreshable spotlight hero + rediscover tracks + album grid. */
        private void buildLocal() {
            if (localBlocked(this, content)) return;
            MainActivity m = main;
            LinearLayout topBar = new LinearLayout(m);
            topBar.setOrientation(LinearLayout.HORIZONTAL);
            topBar.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
            topBar.setPadding(Ui.dp(16), Ui.dp(10), Ui.dp(16), Ui.dp(8));
            body = new LinearLayout(m);
            body.setOrientation(LinearLayout.VERTICAL);
            topBar.addView(makeRefreshChip(m, () -> { seedSalt++; renderLocalBody(); }),
                    new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(34)));
            content.addView(topBar, Widgets.MW);
            content.addView(body, Widgets.MW);
            renderLocalBody();
        }

        private void renderLocalBody() {
            MainActivity m = main;
            body.removeAllViews();
            List<Widgets.Item> items = new ArrayList<>(localGroups(true));
            if (items.isEmpty()) { body.addView(Widgets.caption(m, m.getString(R.string.empty))); return; }
            java.util.Random rng = new java.util.Random(System.nanoTime() ^ ((long) (seedSalt + 1) * 0x9E3779B97F4A7C15L));
            if (seedSalt > 0) java.util.Collections.shuffle(items, rng);
            body.addView(hero(items.get(0)));
            if (!LocalMusic.songs.isEmpty()) {
                List<Player.Track> pool = new ArrayList<>(LocalMusic.songs);
                java.util.Collections.shuffle(pool, rng);
                List<Widgets.Item> picks = new ArrayList<>();
                for (int i = 0; i < Math.min(5, pool.size()); i++) picks.add(LocalMusic.item(pool.get(i)));
                body.addView(Widgets.section(m, m.getString(R.string.exp_fresh_tracks)));
                addTrackCard(body, picks, picks.size());
            }
            if (items.size() > 1) {
                body.addView(Widgets.section(m, m.getString(R.string.exp_discover_albums)));
                addGrid(body, items, 1);
            }
        }

        /** Cards after the hero: 2 columns on a phone, more on unfolded / tablet / desktop screens (never stretched huge). */
        private void addGrid(LinearLayout parent, List<Widgets.Item> items, int startIdx) {
            int avail = Widgets.contentW(main) - Ui.dp(32);
            int maxCols = Ui.desktopUi ? 6 : 5;
            int minCardDp = Ui.desktopUi ? 195 : 210;
            int cols = Math.max(2, Math.min(maxCols, avail / Ui.dp(minCardDp)));
            int gap = Ui.dp(12), colW = (avail - gap * (cols - 1)) / cols;
            LinearLayout grid = null;
            for (int i = startIdx; i < items.size(); i++) {
                int k = (i - startIdx) % cols;
                if (k == 0) {
                    grid = new LinearLayout(main);
                    LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    gl.setMargins(Ui.dp(16), Ui.dp(12), Ui.dp(16), 0);
                    parent.addView(grid, gl);
                }
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(colW, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (k < cols - 1) lp.rightMargin = gap;
                grid.addView(gridCard(items.get(i), colW), lp);
            }
        }

        private View hero(Widgets.Item item) {
            MainActivity m = main;
            // phone: tall 1:0.89 card; unfolded / tablet: a wide banner that leaves room for the grid below
            int w = Widgets.contentW(m) - Ui.dp(32);
            boolean wideScreen = w / Ui.density >= 560;
            int h = wideScreen ? (int) Math.min(w * 0.42f, Ui.screenH * 0.42f) : (int) Math.min(w * 0.89f, Ui.screenH * 0.62f);
            FrameLayout frame = new FrameLayout(m);
            Img.ArtView art = new Img.ArtView(m, 20);
            art.setUrl(item.raw != null ? Spotify.image(item.raw, 640) : item.image);
            frame.addView(art, new FrameLayout.LayoutParams(w, h));
            frame.addView(new Shade(m, 20, 0.38f), new FrameLayout.LayoutParams(w, h));
            LinearLayout col = new LinearLayout(m);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setPadding(Ui.dp(20), 0, Ui.dp(20), Ui.dp(18));
            TextView d = Ui.text(m, Widgets.nonEmpty(item.subtitle, ""), 12, Ui.regular, 0xCCFFFFFF);
            col.addView(d, Widgets.MW);
            TextView label = Ui.text(m, item.title, 24, Ui.bold, 0xFFFFFFFF);
            label.setSingleLine(false);
            label.setMaxLines(2);
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tl.topMargin = Ui.dp(6);
            col.addView(label, tl);
            if (item.count >= 0) {
                TextView n = Ui.text(m, Ui.songs(m, item.count), 14, Ui.medium, 0xE6FFFFFF);
                LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                ll.topMargin = Ui.dp(6);
                col.addView(n, ll);
            }
            frame.addView(col, new FrameLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, h);
            lp.leftMargin = Ui.dp(16);
            frame.setLayoutParams(lp);
            frame.setOnClickListener(v -> m.openItem(item));
            Ui.press(frame, 0.97f);
            return frame;
        }

        private View gridCard(Widgets.Item item, int w) {
            MainActivity m = main;
            LinearLayout v = new LinearLayout(m);
            v.setOrientation(LinearLayout.VERTICAL);
            FrameLayout frame = new FrameLayout(m);
            int h = (int) (w * 0.92f);
            Img.ArtView art = new Img.ArtView(m, 16);
            art.setUrl(item.image);
            frame.addView(art, new FrameLayout.LayoutParams(w, h));
            if (item.count >= 0) {
                TextView chip = Ui.text(m, Ui.songs(m, item.count), 11.5f, Ui.semibold, 0xFFFFFFFF);
                chip.setPadding(Ui.dp(8), 0, Ui.dp(8), 0);
                chip.setGravity(Gravity.CENTER);
                chip.setBackground(Ui.round(0x66000000, 100));
                FrameLayout.LayoutParams cl = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(22), Gravity.END);
                cl.setMargins(0, Ui.dp(8), Ui.dp(8), 0);
                frame.addView(chip, cl);
            }
            v.addView(frame, new LinearLayout.LayoutParams(w, h));
            TextView t = Ui.text(m, item.title, 13, Ui.medium, Ui.text());
            t.setSingleLine(false);
            t.setMaxLines(2);
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT);
            tl.topMargin = Ui.dp(7);
            v.addView(t, tl);
            v.setOnClickListener(x -> m.openItem(item));
            Ui.press(v, 0.96f);
            return v;
        }
    }

    /** Bottom darkening gradient for text over artwork. */
    static final class Shade extends View {
        final float r, from;
        final Paint p = new Paint();
        final RectF rect = new RectF();
        Shade(Context c, float radiusDp, float from) { super(c); r = Ui.dpf(radiusDp); this.from = from; }
        @Override protected void onDraw(Canvas c) {
            p.setShader(new LinearGradient(0, getHeight() * from, 0, getHeight(), 0x00000000, 0xC0000000, Shader.TileMode.CLAMP));
            rect.set(0, 0, getWidth(), getHeight());
            c.drawRoundRect(rect, r, r, p);
        }
    }

    // ------------------------------------------------------------------ Library
    static final class LibraryPage extends Page {
        LibraryPage(MainActivity m) {
            super(m, m.getString(R.string.tab_library), true);
            setGrouped(true);
        }

        @Override void build() {
            MainActivity m = main;
            int uplCount = UnifiedPlaylist.list(m).size();
            String uplBadge = uplCount > 0 ? String.valueOf(uplCount) : null;
            if (m.isLocalSource()) {
                Widgets.Group lg = new Widgets.Group(m, null);
                lg.row(Icons.RECAP, Ui.ACCENT, m.getString(R.string.recap_local), null, true, v -> m.push(new RecapPage(m, true)));
                lg.row(Icons.LIST, Ui.ACCENT, m.getString(R.string.upl_title), uplBadge, true, v -> m.push(new UnifiedPlaylistsPage(m)));
                lg.row(Icons.NOTE, Ui.ACCENT, m.getString(R.string.all_songs), null, true, v -> { Widgets.Item all = new Widgets.Item(); all.title = m.getString(R.string.all_songs); m.push(new LocalListPage(m, all)); });
                lg.row(Icons.ALBUM, Ui.ACCENT, m.getString(R.string.lib_albums), null, true, v -> m.push(new LocalGroupsPage(m, true)));
                lg.row(Icons.ARTIST, Ui.ACCENT, m.getString(R.string.lib_artists), null, true, v -> m.push(new LocalGroupsPage(m, false)));
                lg.row(Icons.STORAGE, Ui.ACCENT, m.getString(R.string.lib_folders), null, true, v -> m.push(new LocalFoldersPage(m)));
                content.addView(lg, Widgets.MW);
                LinearLayout s = slot();
                if (!localBlocked(this, s)) s.addView(Widgets.caption(m, Ui.songs(m, LocalMusic.songs.size())));
                return;
            }
            if (m.isYtmSource()) {
                buildYtmLibrary(m, uplBadge);
                return;
            }
            if (m.isTidalSource()) {
                if (buildTidalLibrary(m, uplBadge)) return;
                return;
            }
            buildSpotifyLibrary(m, uplBadge);
        }

        private void buildYtmLibrary(MainActivity m, String uplBadge) {
            Widgets.Group yg = new Widgets.Group(m, m.getString(R.string.source_ytm));
            yg.row(Icons.RECAP, Ui.ACCENT, m.getString(R.string.recap_ytm), null, true, v -> m.push(new RecapPage(m, 1)));
            yg.row(Icons.LIST, Ui.ACCENT, m.getString(R.string.upl_title), uplBadge, true, v -> m.push(new UnifiedPlaylistsPage(m)));
            yg.row(Icons.HEART, Ui.ACCENT, m.getString(R.string.lib_liked), null, true, v -> m.push(new YtmListPage(m, m.getString(R.string.lib_liked), "VLLM")));
            yg.row(Icons.QUEUE, Ui.ACCENT, m.getString(R.string.lib_playlists), null, true, v -> m.push(new YtmListPage(m, m.getString(R.string.lib_playlists), "FEmusic_liked_playlists")));
            yg.row(Icons.ALBUM, Ui.ACCENT, m.getString(R.string.lib_albums), null, true, v -> m.push(new YtmListPage(m, m.getString(R.string.lib_albums), "FEmusic_liked_albums")));
            yg.row(Icons.ARTIST, Ui.ACCENT, m.getString(R.string.lib_artists), null, true, v -> m.push(new YtmListPage(m, m.getString(R.string.lib_artists), "FEmusic_library_corpus_track_artists")));
            yg.row(Icons.CLOCK, Ui.ACCENT, m.getString(R.string.lib_recent), null, true, v -> m.push(new YtmListPage(m, m.getString(R.string.lib_recent), "FEmusic_history")));
            String accVal = YouTubeMusic.signedIn(m) ? YouTubeMusic.accountLabel(m) : m.getString(R.string.not_connected);
            yg.row(Icons.PROFILE, Ui.ACCENT, m.getString(R.string.ytm_account), accVal, true, v -> m.push(new Settings.YouTubeMusicAccountPage(m)));
            content.addView(yg, Widgets.MW);

            boolean authed = YouTubeMusic.signedIn(m);
            content.addView(Widgets.section(m, m.getString(authed ? R.string.lib_recently_saved : R.string.ytm_quick_picks)));
            LinearLayout slot = slot();
            slot.addView(Widgets.spinner(m, 140));
            java.util.function.Consumer<List<Widgets.Item>> renderList = list -> {
                slot.removeAllViews();
                List<Widgets.Item> tracks = new ArrayList<>();
                if (list != null) for (Widgets.Item x : list) if (x.track != null) tracks.add(x);
                if (tracks.isEmpty()) {
                    // Fallback to YTM Home quick picks so the library is never empty
                    YouTubeMusic.fetchHome(secs -> {
                        List<Widgets.Item> fb = new ArrayList<>();
                        if (secs != null) for (List<Widgets.Item> v : secs.values()) for (Widgets.Item x : v) if (x.track != null) fb.add(x);
                        if (fb.isEmpty()) { slot.addView(Widgets.caption(m, m.getString(R.string.empty))); return; }
                        renderYtmTrackCard(m, slot, fb, m.getString(R.string.ytm_quick_picks));
                    });
                    return;
                }
                renderYtmTrackCard(m, slot, tracks, m.getString(R.string.source_ytm));
            };
            if (authed) YouTubeMusic.fetchBrowseList("FEmusic_history", renderList);
            else YouTubeMusic.fetchExploreCharts(renderList);
        }

        private boolean buildTidalLibrary(MainActivity m, String uplBadge) {
            Widgets.Group tg = new Widgets.Group(m, m.getString(R.string.source_tidal));
            tg.row(Icons.LIST, Ui.ACCENT, m.getString(R.string.upl_title), uplBadge, true, v -> m.push(new UnifiedPlaylistsPage(m)));
            tg.row(Icons.HEART, Ui.ACCENT, m.getString(R.string.lib_liked), null, true, v -> m.push(new TidalListPage(m, m.getString(R.string.lib_liked), "tracks")));
            tg.row(Icons.QUEUE, Ui.ACCENT, m.getString(R.string.lib_playlists), null, true, v -> m.push(new TidalListPage(m, m.getString(R.string.lib_playlists), "playlists")));
            tg.row(Icons.ALBUM, Ui.ACCENT, m.getString(R.string.lib_albums), null, true, v -> m.push(new TidalListPage(m, m.getString(R.string.lib_albums), "albums")));
            tg.row(Icons.ARTIST, Ui.ACCENT, m.getString(R.string.lib_artists), null, true, v -> m.push(new TidalListPage(m, m.getString(R.string.lib_artists), "artists")));
            String accVal = Tidal.loggedIn() ? Tidal.accountLabel(m) : m.getString(R.string.not_connected);
            tg.row(Icons.TIDAL, Tidal.brandColor(), m.getString(R.string.tidal_account), accVal, true, v -> m.push(new Settings.TidalAccountPage(m)));
            content.addView(tg, Widgets.MW);
            if (!Tidal.loggedIn()) {
                content.addView(Widgets.messageCard(m, Icons.TIDAL, m.getString(R.string.tidal_client_id_help),
                        m.getString(R.string.connect_tidal),
                        v -> { if (Tidal.configured()) Tidal.login(m); else m.push(new Settings.TidalAccountPage(m)); }));
                return true;
            }
            content.addView(Widgets.section(m, m.getString(R.string.lib_recently_saved)));
            LinearLayout list = slot();
            list.addView(Widgets.spinner(m, 120));
            Tidal.fetchCollection("tracks", items -> {
                list.removeAllViews();
                if (items == null || items.isEmpty()) { list.addView(Widgets.caption(m, m.getString(R.string.empty))); return; }
                LinearLayout card = new LinearLayout(m);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setBackground(Ui.round(Ui.card(), Ui.gStyle ? 26 : 13));
                card.setClipToOutline(true);
                for (int i = 0; i < Math.min(20, items.size()); i++) {
                    final int idx = i;
                    card.addView(Widgets.trackRow(m, items.get(i), 0, v -> m.playList(items, idx, "TIDAL"), v -> m.trackMenu(items.get(idx), v)), Widgets.MW);
                }
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                clp.leftMargin = clp.rightMargin = Ui.dp(16);
                list.addView(card, clp);
            });
            return false;
        }

        private void buildSpotifyLibrary(MainActivity m, String uplBadge) {
            Widgets.Group group = new Widgets.Group(m, null);
            fillLibraryRows(group, m, uplBadge);
            content.addView(group, Widgets.MW);
            if (!Spotify.loggedIn()) {
                View card = Widgets.messageCard(m, Icons.PROFILE, m.getString(R.string.lib_signin), m.getString(R.string.connect_spotify),
                        v -> { if (Spotify.configured()) Spotify.login(m); else m.push(new Settings.AccountPage(m)); });
                LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) card.getLayoutParams();
                lp.topMargin = Math.max(Ui.dp(40), Ui.screenH / 2 - Ui.dp(330));
                content.addView(card);
                return;
            }
            content.addView(Widgets.section(m, m.getString(R.string.lib_recently_saved)));
            LinearLayout list = slot();
            list.addView(Widgets.spinner(m, 120));
            Spotify.get("/me/tracks?limit=20", new Spotify.Cb() {
                @Override public void ok(JSONObject json) {
                    list.removeAllViews();
                    List<Widgets.Item> l = items(json.optJSONArray("items"));
                    if (l.isEmpty()) { list.addView(Widgets.caption(m, m.getString(R.string.empty))); return; }
                    LinearLayout card = new LinearLayout(m);
                    card.setOrientation(LinearLayout.VERTICAL);
                    card.setBackground(Ui.round(Ui.card(), Ui.gStyle ? 26 : 13));
                    card.setClipToOutline(true);
                    for (int i = 0; i < l.size(); i++) {
                        final int idx = i;
                        card.addView(Widgets.trackRow(m, l.get(i), 0, v -> m.playList(l, idx, null), v -> m.trackMenu(l.get(idx), v)), Widgets.MW);
                    }
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    lp.leftMargin = lp.rightMargin = Ui.dp(16);
                    list.addView(card, lp);
                }
                @Override public void err(int c, String e) {
                    list.removeAllViews();
                    list.addView(Widgets.caption(m, m.getString(R.string.load_failed)));
                }
            });
        }

        private void fillLibraryRows(Widgets.Group g, MainActivity m, String uplBadge) {
            g.row(Icons.RECAP, Ui.ACCENT, m.getString(R.string.recap_spotify), null, true, v -> m.push(new RecapPage(m, false)));
            g.row(Icons.LIST, Ui.ACCENT, m.getString(R.string.upl_title), uplBadge, true, v -> m.push(new UnifiedPlaylistsPage(m)));
            g.row(Icons.HEART, Ui.ACCENT, m.getString(R.string.lib_liked), null, true, v -> open(R.string.lib_liked, "liked"));
            g.row(Icons.QUEUE, Ui.ACCENT, m.getString(R.string.lib_playlists), null, true, v -> open(R.string.lib_playlists, "playlists"));
            g.row(Icons.ALBUM, Ui.ACCENT, m.getString(R.string.lib_albums), null, true, v -> open(R.string.lib_albums, "albums"));
            g.row(Icons.ARTIST, Ui.ACCENT, m.getString(R.string.lib_artists), null, true, v -> open(R.string.lib_artists, "artists"));
            g.row(Icons.CLOCK, Ui.ACCENT, m.getString(R.string.lib_recent), null, true, v -> open(R.string.lib_recent, "recent"));
        }

        private void open(int title, String kind) {
            if (!Spotify.loggedIn()) { Player.toast(R.string.login_needed); return; }
            main.push(new ListPage(main, main.getString(title), kind));
        }

        private static void renderYtmTrackCard(MainActivity m, LinearLayout into, List<Widgets.Item> list, String srcTitle) {
            LinearLayout card = new LinearLayout(m);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(Ui.round(Ui.card(), Ui.cardRadius()));
            card.setClipToOutline(true);
            for (int i = 0; i < Math.min(20, list.size()); i++) {
                final int idx = i;
                Widgets.Item it = list.get(i);
                card.addView(Widgets.trackRow(m, it, 0, v -> m.playList(list, idx, srcTitle), v -> m.trackMenu(it, v)), Widgets.MW);
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = lp.rightMargin = Ui.dp(16);
            into.addView(card, lp);
        }
    }

    /** YouTube Music Library & Playlist browser page (Liked songs, Playlists, Albums, Artists, History). */
    static final class YtmListPage extends Page {
        final String browseId;

        YtmListPage(MainActivity m, String title, String browseId) {
            super(m, title, true);
            this.browseId = browseId;
            back = true;
            headerIcons = new int[0];
        }

        @Override void build() {
            MainActivity m = main;
            if (!YouTubeMusic.signedIn(m) && (browseId.startsWith("FE") || "VLLM".equals(browseId))) {
                content.addView(Widgets.messageCard(m, Icons.PROFILE, m.getString(R.string.ytm_lib_signin),
                        m.getString(R.string.ytm_sign_in), v -> YouTubeMusic.showSignInDialog(m, this::rebuild)));
                return;
            }
            LinearLayout list = slot();
            list.addView(Widgets.spinner(m, 140));
            YouTubeMusic.fetchBrowseList(browseId, first -> showFirst(list, first), more -> {
                if (window != null) appendSongs(more);
                else addMixed(list, more);
            });
        }

        private final List<Widgets.Item> songs = new ArrayList<>();

        private void showFirst(LinearLayout list, List<Widgets.Item> first) {
            list.removeAllViews();
            songs.clear();
            if (first == null || first.isEmpty()) { list.addView(Widgets.caption(main, main.getString(R.string.empty))); return; }
            boolean onlySongs = true;
            for (Widgets.Item x : first) onlySongs &= x.track != null;
            if (onlySongs) showSongs(list, first);
            else addMixed(list, first);
        }

        private void showSongs(LinearLayout list, List<Widgets.Item> first) {
            songs.addAll(first);
            list.addView(playRow(), Widgets.MW);
            window = new RowWindow(main, this, DetailPanel.SongRow.height());
            list.addView(window, Widgets.MW);
            window.show(songs.size(), i -> {
                Widgets.Item it = songs.get(i);
                return new DetailPanel.SongRow(main, it, 0, Ui.text2(), null, it.track.duration, v -> playFrom(i), v -> main.trackMenu(it, v));
            });
        }

        private void appendSongs(List<Widgets.Item> more) {
            for (Widgets.Item x : more) if (x.track != null) songs.add(x);
            window.grow(songs.size());
        }

        private void addMixed(LinearLayout list, List<Widgets.Item> more) {
            boolean hasSong = false;
            for (Widgets.Item x : more) hasSong |= x.track != null;
            if (songs.isEmpty() && hasSong) list.addView(playRow(), Widgets.MW);
            for (Widgets.Item item : more) {
                if (item.track == null) {
                    View row = entityRow(main, item);
                    row.setOnClickListener(v -> main.openItem(item));
                    list.addView(row, Widgets.MW);
                    continue;
                }
                int index = songs.size();
                songs.add(item);
                list.addView(Widgets.trackRow(main, item, 0, v -> playFrom(index), v -> main.trackMenu(item, v)), Widgets.MW);
            }
        }

        private void playFrom(int index) { main.playYtmList(songs, index, "ytm:browse:" + browseId, title); }

        private View playRow() {
            if (Ui.one()) return OneList.bar(main, null, null, OneList.shuffle(main, () -> { Player.shuffle = true; playFrom((int) (Math.random() * songs.size())); }), OneList.play(main, () -> playFrom(0)));
            LinearLayout row = new LinearLayout(main);
            row.setPadding(Ui.dp(16), Ui.dp(6), Ui.dp(16), Ui.dp(10));
            row.addView(DetailPage.pillButton(main, Icons.PLAY_SMALL, main.getString(R.string.play), true, v -> playFrom(0)),
                    new LinearLayout.LayoutParams(0, Ui.dp(46), 1f));
            row.addView(new View(main), new LinearLayout.LayoutParams(Ui.dp(10), 1));
            row.addView(DetailPage.pillButton(main, Icons.SHUFFLE, main.getString(R.string.shuffle), false, v -> {
                Player.shuffle = true;
                playFrom((int) (Math.random() * songs.size()));
            }), new LinearLayout.LayoutParams(0, Ui.dp(46), 1f));
            return row;
        }
    }

    /** Compact circular source badge (Spotify green / YouTube Music red / Local accent) for unified playlists & queues. */
    static View sourceBadgeView(Context c, String source, boolean onDark) {
        int col = UnifiedPlaylist.sourceColor(source);
        int ic = UnifiedPlaylist.sourceIcon(source);
        FrameLayout badge = new FrameLayout(c);
        android.graphics.drawable.GradientDrawable bg = Ui.round(Ui.alpha(col, onDark ? 0.24f : (Ui.dark ? 0.22f : 0.14f)), 100);
        bg.setStroke(Math.max(1, Ui.dp(0.75f)), Ui.alpha(col, onDark ? 0.60f : 0.36f));
        badge.setBackground(bg);
        badge.addView(new Icons.IconView(c, ic, 12.5f, col),
                new FrameLayout.LayoutParams(Ui.dp(15), Ui.dp(15), Gravity.CENTER));
        return badge;
    }

    /** Cross-platform Unified Playlists list page (Spotify + YouTube Music + Local). */
    static final class UnifiedPlaylistsPage extends Page {
        UnifiedPlaylistsPage(MainActivity m) {
            super(m, m.getString(R.string.upl_title), true);
            back = true;
            headerIcons = new int[0];
        }

        @Override void build() {
            MainActivity m = main;
            LinearLayout createRow = new LinearLayout(m);
            createRow.setPadding(Ui.dp(16), Ui.dp(8), Ui.dp(16), Ui.dp(10));
            createRow.addView(DetailPage.pillButton(m, Icons.QUEUE, m.getString(R.string.upl_create), true,
                    v -> m.createUnifiedPlaylistDialog(created -> rebuild())),
                    new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(46)));
            content.addView(createRow, Widgets.MW);

            List<UnifiedPlaylist.Playlist> pls = UnifiedPlaylist.list(m);
            if (pls.isEmpty()) {
                content.addView(Widgets.messageCard(m, Icons.LIST, m.getString(R.string.upl_empty),
                        m.getString(R.string.upl_create), v -> m.createUnifiedPlaylistDialog(created -> rebuild())));
            } else {
                for (UnifiedPlaylist.Playlist pl : pls) {
                    Widgets.Item item = new Widgets.Item();
                    item.type = "upl";
                    item.id = pl.id;
                    item.title = pl.name;
                    item.subtitle = pl.desc;
                    item.count = pl.tracks.size();
                    item.image = pl.coverArt();
                    View row = entityRow(m, item);
                    row.setOnClickListener(v -> m.push(new UnifiedPlaylistDetailPage(m, pl.id)));
                    content.addView(row, Widgets.MW);
                }
            }
            Widgets.Group syncG = new Widgets.Group(m, null);
            syncG.row(Icons.DOWNLOAD, Ui.ACCENT, m.getString(R.string.upl_backup_export), null, true, v -> m.exportUnifiedPlaylists());
            syncG.row(Icons.QUEUE, Ui.ACCENT, m.getString(R.string.upl_backup_import), null, true, v -> m.importUnifiedPlaylists(this::rebuild));
            syncG.row(Icons.LIST, Ui.ACCENT, m.getString(R.string.m3u_import_title), null, true, v -> m.importM3uPlaylist(this::rebuild));
            LinearLayout.LayoutParams sglp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sglp.topMargin = Ui.dp(14);
            content.addView(syncG, sglp);
            content.addView(Widgets.caption(m, m.getString(R.string.upl_sync_note)));
        }
    }

    /** Detail page for a cross-platform Unified Playlist: shows each track's playback source badge (Spotify/YTM/Local) on the right edge! */
    static final class UnifiedPlaylistDetailPage extends Page {
        final String playlistId;

        UnifiedPlaylistDetailPage(MainActivity m, String playlistId) {
            super(m, m.getString(R.string.upl_title), false);
            this.playlistId = playlistId;
            back = true;
            headerIcons = DetailPanel.HEADER_ICONS;
        }

        @Override boolean largeTop() { return false; }

        @Override void build() {
            MainActivity m = main;
            UnifiedPlaylist.Playlist playlist = UnifiedPlaylist.get(m, playlistId);
            if (playlist == null) {
                content.addView(Widgets.caption(m, m.getString(R.string.empty)));
                return;
            }
            title = playlist.name;
            m.syncHeader();

            detail = new DetailPanel(this, serviceCounts(playlist), new DetailPanel.Host() {
                @Override public void play(List<Widgets.Item> order, int index, boolean shuffle, boolean natural) {
                    if (playlist.tracks.isEmpty()) { Player.toast(R.string.empty); return; }
                    UnifiedPlaylist.Playlist list = natural ? playlist : asShown(playlist, order);
                    UnifiedPlaylist.play(list, shuffle ? (int) (Math.random() * list.tracks.size()) : index, shuffle);
                }
                @Override public String sortKey() { return "unified:" + playlistId; }
                @Override public java.util.function.Consumer<List<Integer>> remover() { return places -> removePlaces(playlist, places, R.string.pl_removed); }
                @Override public void menu(Widgets.Item it, int index, View anchor) { trackRowMenu(playlist, playlist.tracks.get(index), index, anchor); }
                @Override public boolean numbered() { return false; }
                @Override public int addIcon() { return Icons.APPEARANCE; }
                @Override public void add(View anchor) {
                    float[] o = Glass.abs(anchor);
                    RectF a = new RectF(o[0], o[1], o[0] + anchor.getWidth(), o[1] + anchor.getHeight());
                    List<GlassMenu.Entry> es = new ArrayList<>();
                    es.add(new GlassMenu.Entry(m.getString(R.string.pl_edit), Icons.APPEARANCE, false, () -> m.editUnifiedPlaylistDialog(playlist, () -> rebuild())));
                    es.add(new GlassMenu.Entry(m.getString(R.string.m3u_export_title), Icons.DOWNLOAD, false, () -> m.exportM3uPlaylist(playlist)));
                    GlassMenu.show(m, a, es);
                }
                @Override public View badge(Widgets.Item it) { return sourceBadgeView(m, playlist.tracks.get(songs.indexOf(it)).source, false); }
            });
            detail.build(playlist.name, Widgets.nonEmpty(playlist.desc, m.getString(R.string.upl_subtitle)), playlist.coverArt(), playlist.coverArt());
            songs.clear();
            for (UnifiedPlaylist.Entry e : playlist.tracks) songs.add(e.toItem());
            if (songs.isEmpty()) detail.clearList().addView(Widgets.caption(m, m.getString(R.string.upl_empty)));
            else {
                detail.setTracks(songs);
                addSuggestions(playlist);
            }
        }

        private final List<Widgets.Item> songs = new ArrayList<>();

        // ------------------------------------------------------------ B1E6: songs that would suit the list
        private static final int SUGGESTED = 6;
        private final List<Player.Track> suggested = new ArrayList<>();
        private LinearLayout suggestBox;

        private void addSuggestions(UnifiedPlaylist.Playlist playlist) {
            LinearLayout box = new LinearLayout(main);
            box.setOrientation(LinearLayout.VERTICAL);
            suggestBox = box;
            content.addView(box, Widgets.MW);
            findSuggestions(playlist);
        }

        /** Songs of this phone first; when they are few, the YouTube Music mix of one of the list's songs fills up. */
        private void findSuggestions(UnifiedPlaylist.Playlist playlist) {
            LinearLayout box = suggestBox;
            List<Player.Track> list = new ArrayList<>(), online = new ArrayList<>(), library = new ArrayList<>(LocalMusic.songs);
            java.util.Set<String> have = new java.util.HashSet<>();
            for (Widgets.Item it : songs) {
                list.add(it.track);
                have.add(it.track.uri);
                if (YouTubeMusic.isYtm(it.track)) online.add(it.track);
            }
            Spotify.IO.execute(() -> {
                java.util.Random luck = new java.util.Random();
                List<Player.Track> found = SimilarSongs.fitting(list, library, 30, luck);
                if (found.size() < SUGGESTED * 2 && !online.isEmpty()) {
                    for (Player.Track t : YouTubeMusic.radio(YouTubeMusic.videoIdOf(online.get(luck.nextInt(online.size())).uri)))
                        if (have.add(t.uri)) found.add(t);
                }
                Spotify.MAIN.post(() -> {
                    if (box != suggestBox) return;   // the page was built anew meanwhile
                    suggested.clear();
                    suggested.addAll(found);
                    showSuggestions(playlist);
                });
            });
        }

        void showSuggestions(UnifiedPlaylist.Playlist playlist) {
            suggestBox.removeAllViews();
            if (suggested.isEmpty()) return;
            suggestBox.addView(Widgets.section(main, main.getString(R.string.upl_fit)));
            suggestBox.addView(Widgets.caption(main, main.getString(R.string.upl_fit_note)));
            UnifiedPlaylist.Playlist shown = new UnifiedPlaylist.Playlist();
            shown.id = "";
            shown.name = main.getString(R.string.upl_fit);
            for (Player.Track t : suggested.subList(0, Math.min(SUGGESTED, suggested.size()))) shown.tracks.add(UnifiedPlaylist.Entry.fromTrack(t));
            for (int i = 0; i < shown.tracks.size(); i++) {
                int at = i;
                LinearLayout row = (LinearLayout) Widgets.trackRow(main, shown.tracks.get(i).toItem(), 0, v -> UnifiedPlaylist.play(shown, at, false), null);
                Icons.IconView add = new Icons.IconView(main, Icons.PLUS, 20, Ui.text2());
                add.setContentDescription(main.getString(R.string.upl_add_track));
                add.setOnClickListener(v -> { Ui.tick(v); addSuggested(playlist, suggested.get(at)); });
                row.addView(add, new LinearLayout.LayoutParams(Ui.dp(44), Ui.dp(44)));
                suggestBox.addView(row, Widgets.MW);
            }
            LinearLayout foot = new LinearLayout(main);
            foot.setGravity(Gravity.CENTER);
            foot.setPadding(0, Ui.dp(10), 0, Ui.dp(6));
            foot.addView(DetailPage.pillButton(main, Icons.SHUFFLE, main.getString(R.string.upl_fit_more), false, v -> otherSuggestions(playlist)));
            suggestBox.addView(foot, Widgets.MW);
        }

        /** The next six of what was found, then a new search. */
        private void otherSuggestions(UnifiedPlaylist.Playlist playlist) {
            suggested.subList(0, Math.min(SUGGESTED, suggested.size())).clear();
            if (suggested.isEmpty()) findSuggestions(playlist);
            else showSuggestions(playlist);
        }

        /** The songs on screen stay where they are; the new one joins the end of the list. */
        void addSuggested(UnifiedPlaylist.Playlist playlist, Player.Track t) {
            UnifiedPlaylist.Entry e = UnifiedPlaylist.Entry.fromTrack(t);
            if (!UnifiedPlaylist.addEntry(main, playlist.id, e)) { Player.toast(R.string.action_failed); return; }
            suggested.remove(t);
            Widgets.Item it = e.toItem();
            songs.add(it);
            detail.append(java.util.Collections.singletonList(it));
            detail.setKind(serviceCounts(playlist));
            showSuggestions(playlist);
            Player.toast(R.string.upl_added);
        }

        /** The playlist with the songs on screen in the order on screen (sorted, or only what a search found). */
        private UnifiedPlaylist.Playlist asShown(UnifiedPlaylist.Playlist playlist, List<Widgets.Item> order) {
            UnifiedPlaylist.Playlist p = new UnifiedPlaylist.Playlist();
            p.id = playlist.id;
            p.name = playlist.name;
            for (Widgets.Item it : order) p.tracks.add(playlist.tracks.get(songs.indexOf(it)));
            return p;
        }

        private void askDuplicates(UnifiedPlaylist.Playlist playlist) {
            List<Integer> twice = UnifiedPlaylist.duplicates(playlist);
            if (twice.isEmpty()) { Player.toast(R.string.upl_dup_none); return; }
            StringBuilder names = new StringBuilder();
            for (int i : twice) names.append(playlist.tracks.get(i).title).append(" — ").append(playlist.tracks.get(i).artist).append('\n');
            new android.app.AlertDialog.Builder(main)
                    .setTitle(main.getString(R.string.upl_dup_title, twice.size()))
                    .setMessage(names.toString().trim())
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.upl_dup_remove, (d, w) -> removePlaces(playlist, twice, R.string.upl_dup_removed))
                    .show();
        }

        private void removePlaces(UnifiedPlaylist.Playlist playlist, List<Integer> places, int said) {
            List<UnifiedPlaylist.Entry> before = UnifiedPlaylist.removeTracks(main, playlist.id, places);
            if (before == null) return;
            rebuild();
            int left = before.size() - places.size();
            UndoPill.offer(main, said, () -> UnifiedPlaylist.putTracksBack(main, playlist.id, before, left));
        }

        /** B1D3: a picture of your own as the cover; it is saved off the main thread. */
        private void pickCover(UnifiedPlaylist.Playlist playlist) {
            main.pickPlaylistCover(image -> Spotify.IO.execute(() -> {
                boolean ok = LocalMusic.saveSquare(playlist.coverFile(), image);
                Spotify.MAIN.post(() -> { if (ok) rebuild(); else Player.toast(R.string.action_failed); });
            }));
        }

        /** How many songs come from each service, e.g. "Spotify 3 · YouTube Music 4". */
        private String serviceCounts(UnifiedPlaylist.Playlist playlist) {
            int spotify = 0, ytm = 0, tidal = 0, local = 0;
            for (UnifiedPlaylist.Entry e : playlist.tracks) {
                if (UnifiedPlaylist.SRC_YTM.equals(e.source)) ytm++;
                else if (UnifiedPlaylist.SRC_LOCAL.equals(e.source)) local++;
                else if (UnifiedPlaylist.SRC_TIDAL.equals(e.source)) tidal++;
                else spotify++;
            }
            List<String> parts = new ArrayList<>();
            if (spotify > 0) parts.add("Spotify " + spotify);
            if (ytm > 0) parts.add("YouTube Music " + ytm);
            if (tidal > 0) parts.add("TIDAL " + tidal);
            if (local > 0) parts.add(main.getString(R.string.source_local) + " " + local);
            return android.text.TextUtils.join(" · ", parts);
        }

        private void trackRowMenu(UnifiedPlaylist.Playlist playlist, UnifiedPlaylist.Entry en, int idx, View anchor) {
            float[] o = Glass.abs(anchor);
            RectF a = new RectF(o[0], o[1], o[0] + anchor.getWidth(), o[1] + anchor.getHeight());
            List<GlassMenu.Entry> entries = new ArrayList<>();
            entries.add(new GlassMenu.Entry(main.getString(R.string.play), Icons.PLAY_SMALL, false, () -> UnifiedPlaylist.play(playlist, idx, false)));
            if (idx > 0) {
                entries.add(new GlassMenu.Entry(main.getString(R.string.pl_move_up), Icons.CHEVRON_UP, false, () -> {
                    UnifiedPlaylist.moveTrack(main, playlist.id, idx, idx - 1);
                    rebuild();
                }));
            }
            if (idx < playlist.tracks.size() - 1) {
                entries.add(new GlassMenu.Entry(main.getString(R.string.pl_move_down), Icons.CHEVRON, false, () -> {
                    UnifiedPlaylist.moveTrack(main, playlist.id, idx, idx + 1);
                    rebuild();
                }));
            }
            if (en.albumUri != null && !en.albumUri.isEmpty()) {
                entries.add(new GlassMenu.Entry(main.getString(R.string.go_album), Icons.ALBUM, false, () -> main.openUri(en.albumUri, en.album)));
            }
            if (en.artistUri != null && !en.artistUri.isEmpty()) {
                entries.add(new GlassMenu.Entry(main.getString(R.string.go_artist), Icons.ARTIST, false, () -> main.openUri(en.artistUri, en.artist)));
            } else if (UnifiedPlaylist.SRC_YTM.equals(en.source) && en.artist != null && !en.artist.isEmpty()) {
                entries.add(new GlassMenu.Entry(main.getString(R.string.go_artist), Icons.ARTIST, false, () -> main.openYtmArtistByName(en.artist)));
            }
            entries.add(new GlassMenu.Entry(main.getString(R.string.pl_remove_track), Icons.CLOSE, false, () -> {
                UnifiedPlaylist.removeTrack(main, playlist.id, idx);
                rebuild();
                UndoPill.offer(main, R.string.pl_removed, () -> UnifiedPlaylist.putTrackBack(main, playlist.id, idx, en));
            }));
            GlassMenu.show(main, a, entries);
        }

        void openMenu(RectF anchor) {
            UnifiedPlaylist.Playlist playlist = UnifiedPlaylist.get(main, playlistId);
            if (playlist == null) return;
            List<GlassMenu.Entry> entries = new ArrayList<>();
            if (!playlist.tracks.isEmpty()) {
                entries.add(new GlassMenu.Entry(main.getString(R.string.play), Icons.PLAY_SMALL, false, () -> UnifiedPlaylist.play(playlist, 0, false)));
                entries.add(new GlassMenu.Entry(main.getString(R.string.shuffle), Icons.SHUFFLE, false, () -> UnifiedPlaylist.play(playlist, (int) (Math.random() * playlist.tracks.size()), true)));
            }
            main.addQueueAllEntries(songs, playlist.name, entries);
            entries.add(new GlassMenu.Entry(main.getString(R.string.pl_edit), Icons.APPEARANCE, false, () -> main.editUnifiedPlaylistDialog(playlist, this::rebuild)));
            if (!songs.isEmpty()) entries.add(new GlassMenu.Entry(main.getString(R.string.xfer_action), Icons.SHARE, false,
                    () -> PlaylistTransfer.start(main, playlist.name, new ArrayList<>(songs))));
            entries.add(new GlassMenu.Entry(main.getString(R.string.cover_set), Icons.APPEARANCE, false, () -> pickCover(playlist)));
            if (playlist.coverFile().exists()) entries.add(new GlassMenu.Entry(main.getString(R.string.cover_reset), Icons.CLOSE, false, () -> {
                playlist.coverFile().delete();
                rebuild();
            }));
            if (songs.size() > 1) entries.add(new GlassMenu.Entry(main.getString(R.string.upl_dup_action), Icons.CHECK, false, () -> askDuplicates(playlist)));
            entries.add(new GlassMenu.Entry(main.getString(R.string.upl_delete), Icons.CLOSE, false, () -> {
                int at = UnifiedPlaylist.list(main).indexOf(playlist);
                UnifiedPlaylist.delete(main, playlist.id);
                main.popDeleted();
                UndoPill.offer(main, R.string.upl_deleted, () -> UnifiedPlaylist.putBack(main, playlist, at));
            }));
            GlassMenu.show(main, anchor, entries);
        }
    }

    /** Dedicated YouTube Music Album / Playlist / Artist detail page (matches Spotify DetailPage & full-bleed Artist hierarchy). */
    static final class YtmDetailPage extends Page {
        final Widgets.Item item;
        private final List<Widgets.Item> tracks = new ArrayList<>();
        private Img.ArtView coverArt;
        private TextView titleView;
        private LinearLayout listSlot, shelvesSlot;

        YtmDetailPage(MainActivity m, Widgets.Item it) {
            super(m, Widgets.nonEmpty(it == null ? null : it.title, m.getString(R.string.source_ytm)), false);
            this.item = it;
            back = true;
            headerIcons = isArtist() ? new int[]{Icons.MORE} : DetailPanel.HEADER_ICONS;
        }

        @Override boolean largeTop() { return false; }

        private boolean isArtist() { return item != null && "ytm_artist".equals(item.type); }
        private boolean wideArtist() { return (Ui.screenW - main.sideInset() - main.contentInsetPx()) / Ui.density >= 600; }

        @Override boolean heroTop() { return isArtist() && ArtistView.fullBleed(main); }

        @Override void applyInsets() {
            super.applyInsets();
            if (heroTop()) content.setPadding(0, 0, main.sideInset(), main.bottomPadding());
        }

        @Override void build() {
            MainActivity m = main;
            if (isArtist()) {
                applyInsets();
                buildArtistHeader(m);
                listSlot.addView(Widgets.spinner(m, 140));
            } else buildListHeader(m);
            String browseId = item.id;
            if ((browseId == null || browseId.isEmpty()) && item.uri != null && item.uri.startsWith("ytm:browse:")) {
                browseId = item.uri.substring(11);
            }
            YouTubeMusic.fetchDetail(browseId, item.title, item.subtitle, item.image, item.type, this::showDetail, this::appendSongs);
        }

        private boolean isAlbum() { return "ytm_album".equals(item.type); }

        private void buildListHeader(MainActivity m) {
            detail = new DetailPanel(this, m.getString(isAlbum() ? R.string.kind_album : R.string.kind_playlist), new DetailPanel.Host() {
                @Override public void play(List<Widgets.Item> order, int index, boolean shuffle, boolean natural) { playFrom(order, index, shuffle); }
                @Override public void menu(Widgets.Item it, int index, View anchor) { m.trackMenu(it, anchor); }
                @Override public boolean numbered() { return isAlbum(); }
                @Override public String sortKey() { return listKey(item); }
                @Override public void add(View anchor) { detail.addAllToShared(); }
            });
            detail.build(item.title, item.subtitle, item.image, item.image);
            detail.loading();
            shelvesSlot = slot();
        }

        private LinearLayout artistHeroSlot;

        private void showDetail(YouTubeMusic.DetailData d) {
            if (d == null) { showLoadFailed(); return; }
            applyHeaderData(d);
            tracks.clear();
            tracks.addAll(d.tracks);
            if (isArtist()) {
                renderYtmArtistHero(d);
                showArtistSongs(d);
            } else if (tracks.isEmpty() && !d.shelves.isEmpty()) detail.clearList();
            else detail.setTracks(tracks);
            if (detail != null) {
                Runnable tell = () -> { if (d.hides()) detail.tellHidden(d.told, d.sent); };
                if (d.complete) tell.run(); else d.onComplete = tell;
            }
            showShelves(d);
        }

        private void renderYtmArtistHero(YouTubeMusic.DetailData d) {
            if (artistHeroSlot == null) return;
            artistHeroSlot.removeAllViews();
            Widgets.Item latest = null;
            boolean isSingle = false;
            for (Map.Entry<String, List<Widgets.Item>> e : d.shelves.entrySet()) {
                String k = e.getKey() == null ? "" : e.getKey().toLowerCase(java.util.Locale.ROOT);
                List<Widgets.Item> vs = e.getValue();
                if (vs == null || vs.isEmpty()) continue;
                if (k.contains("앨범") || k.contains("album") || k.contains("アルバム") || k.contains("싱글") || k.contains("single") || k.contains("シングル")) {
                    latest = vs.get(0);
                    isSingle = k.contains("싱글") || k.contains("single") || k.contains("シングル");
                    if (!isSingle) break;
                }
            }
            ArtistView.Callbacks acb = new ArtistView.Callbacks();
            acb.showStar = true;
            acb.starActive = subscribed != null && subscribed;
            acb.onPlay = () -> playAll(0, false);
            acb.onShuffle = () -> playAll(0, true);
            acb.onStar = this::toggleSubscribe;
            acb.onOpenItem = main::openItem;
            String meta = (d.subscriberText != null && !d.subscriberText.isEmpty())
                    ? main.getString(R.string.subscribers_label, d.subscriberText)
                    : d.subtitle;
            artistHeroSlot.addView(ArtistView.buildHero(main, Widgets.nonEmpty(d.title, item.title),
                    Widgets.nonEmpty(d.image, item.image), meta, latest, isSingle, acb), Widgets.MW);
        }

        private void showLoadFailed() {
            LinearLayout box = detail != null ? detail.clearList() : listSlot;
            box.removeAllViews();
            box.addView(Widgets.caption(main, main.getString(R.string.load_failed)));
        }

        /** The next page of a long playlist. */
        private void appendSongs(List<Widgets.Item> more) {
            tracks.addAll(more);
            if (detail != null) detail.append(more);
        }

        private void applyHeaderData(YouTubeMusic.DetailData d) {
            if (d.title != null && !d.title.isEmpty()) {
                item.title = d.title;
                title = d.title;
                if (detail != null) detail.setTitle(d.title);
                else if (titleView != null) titleView.setText(d.title);
                main.syncHeader();
            }
            if (detail != null) applyArtistLink(d);
            if (d.channelId != null) {
                subChannel = d.channelId;
                if (!subBusy) subscribed = d.subscribed;
                syncSubscribeUi();
            }
            if (d.image == null || d.image.isEmpty()) return;
            String before = item.image;
            item.image = d.image;
            if (detail != null) detail.setArt(before, d.image);
            else if (coverArt != null) coverArt.setUrl(d.image);
        }

        private void applyArtistLink(YouTubeMusic.DetailData d) {
            detail.setSubtitle(d.subtitle);
            if (d.subtitle == null || d.subtitle.isEmpty() || d.artistBrowseId == null || d.artistBrowseId.isEmpty()) return;
            String artistName = d.subtitle.split("·|•")[0].trim();
            detail.onSubtitleClick(v -> main.openUri("ytm:browse:" + d.artistBrowseId, artistName));
        }

        private void showArtistSongs(YouTubeMusic.DetailData detail) {
            listSlot.removeAllViews();
            if (tracks.isEmpty()) {
                if (detail.shelves.isEmpty()) listSlot.addView(Widgets.caption(main, main.getString(R.string.empty)));
                return;
            }
            ArtistView.Callbacks acb = new ArtistView.Callbacks();
            acb.onPlayTrack = (list, idx) -> playAll(idx, false);
            acb.onTrackMenu = main::trackMenu;
            acb.onOpenItem = main::openItem;
            ArtistView.addPopularTracks(main, listSlot, tracks, acb);
        }

        private void addArtistRows(int from, int to) {
            for (int i = from; i < to; i++) {
                final int index = i;
                Widgets.Item song = tracks.get(i);
                listSlot.addView(Widgets.trackRow(main, song, 0, v -> playAll(index, false), v -> main.trackMenu(song, v)), Widgets.MW);
            }
        }

        private void showShelves(YouTubeMusic.DetailData detail) {
            shelvesSlot.removeAllViews();
            ArtistView.Callbacks acb = new ArtistView.Callbacks();
            acb.onOpenItem = main::openItem;
            acb.onPlayTrack = (list, idx) -> main.playYtmList(list, idx, "ytm:browse:" + detail.browseId, title);
            for (Map.Entry<String, List<Widgets.Item>> shelf : detail.shelves.entrySet()) {
                List<Widgets.Item> shelfItems = shelf.getValue();
                if (shelfItems == null || shelfItems.isEmpty()) continue;
                String low = shelf.getKey() == null ? "" : shelf.getKey().toLowerCase(java.util.Locale.ROOT);
                if (low.contains("동영상") || low.contains("video") || low.contains("動画")) {
                    final List<Widgets.Item> playable = new ArrayList<>();
                    for (Widgets.Item x : shelfItems) if (x.track != null) playable.add(x);
                    final String shelfTitle = shelf.getKey();
                    ArtistView.Callbacks vcb = acb.copy();
                    vcb.onPlayTrack = (list, idx) -> main.playYtmList(playable, Math.max(0, Math.min(idx, playable.size() - 1)), "ytm:browse:" + detail.browseId, shelfTitle);
                    ArtistView.addVideoShelf(main, shelvesSlot, shelfTitle, shelfItems, vcb);
                    continue;
                }
                shelvesSlot.addView(Widgets.section(main, shelf.getKey()));
                LinearLayout rail = Widgets.rail(shelvesSlot, 10);
                int cardSize = Widgets.squareDp();
                List<Widgets.Item> playable = new ArrayList<>();
                for (Widgets.Item x : shelfItems) if (x.track != null) playable.add(x);
                for (Widgets.Item x : shelfItems) {
                    View.OnClickListener click = x.track != null
                            ? (v -> main.playYtmList(playable, Math.max(0, playable.indexOf(x)), "ytm:browse:" + detail.browseId, shelf.getKey()))
                            : (v -> main.openItem(x));
                    Widgets.addToRail(rail, Widgets.squareCard(main, x, cardSize, click), Ui.dp(cardSize));
                }
            }
            // Item 6: Artist info chips + bio (deduplicate subscriber text vs subtitle)
            List<String> chips = new ArrayList<>();
            if (detail.subscriberText != null && !detail.subscriberText.isEmpty())
                chips.add(main.getString(R.string.subscribers_label, detail.subscriberText));
            if (detail.subtitle != null && !detail.subtitle.isEmpty()
                    && (detail.subscriberText == null || detail.subscriberText.isEmpty() || !detail.subtitle.contains(detail.subscriberText)))
                chips.add(detail.subtitle);
            ArtistView.addInfoSection(main, shelvesSlot, chips, detail.meta);
        }

        /** Full-bleed Artist Hero (Photos 2–5) across both phone and tablet / unfolded foldable. */
        private void buildArtistHeader(MainActivity m) {
            artistHeroSlot = slot();
            ArtistView.Callbacks acb = new ArtistView.Callbacks();
            acb.showStar = true;
            acb.starActive = subscribed != null && subscribed;
            acb.onPlay = () -> playAll(0, false);
            acb.onShuffle = () -> playAll(0, true);
            acb.onStar = this::toggleSubscribe;
            acb.onOpenItem = m::openItem;
            artistHeroSlot.addView(ArtistView.buildHero(m, Widgets.nonEmpty(item.title, ""), item.image, item.subtitle, null, false, acb), Widgets.MW);
            listSlot = slot();
            shelvesSlot = slot();
        }

        private void buildWideHeader(int W, MainActivity m) {
            int colW = (int) Math.min(W * 0.36f, Math.min(Ui.dp(400), Ui.screenH * 0.55f));
            LinearLayout split = new LinearLayout(m);
            split.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout left = new LinearLayout(m);
            left.setOrientation(LinearLayout.VERTICAL);
            left.setPadding(Ui.dp(20), Ui.dp(8), Ui.dp(8), 0);
            FrameLayout card = new FrameLayout(m);
            coverArt = new Img.ArtView(m, 24);
            coverArt.placeholderIcon = Icons.ARTIST;
            if (item.image != null && !item.image.isEmpty()) coverArt.setUrl(item.image);
            card.addView(coverArt, new FrameLayout.LayoutParams(colW, colW));
            card.setElevation(Ui.dpf(4));
            card.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View v, android.graphics.Outline o) {
                    o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), Ui.dpf(24));
                }
            });
            left.addView(card, new LinearLayout.LayoutParams(colW, colW));
            titleView = Ui.text(m, Widgets.nonEmpty(item.title, ""), 30, Ui.heavy, Ui.text());
            titleView.setSingleLine(false);
            titleView.setMaxLines(3);
            titleView.setPadding(Ui.dp(4), Ui.dp(18), 0, Ui.dp(14));
            left.addView(titleView, new LinearLayout.LayoutParams(colW, ViewGroup.LayoutParams.WRAP_CONTENT));
            addHeaderButtons(m, left, colW);
            // Item 8: also show Subscribe button on tablet / unfolded foldable wide artist layout
            subBtn = (LinearLayout) DetailPage.pillButton(m, Icons.YTM, m.getString(R.string.ytm_subscribe), false, v -> toggleSubscribe());
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(colW, Ui.dp(44));
            slp.topMargin = Ui.dp(10);
            left.addView(subBtn, slp);
            syncSubscribeUi();
            split.addView(left, new LinearLayout.LayoutParams(colW + Ui.dp(28), ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout right = new LinearLayout(m);
            right.setOrientation(LinearLayout.VERTICAL);
            split.addView(right, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            content.addView(split, Widgets.MW);
            slotHost = right;
            listSlot = slot();
            shelvesSlot = slot();
        }

        private void addHeaderButtons(MainActivity m, LinearLayout left, int colW) {
            LinearLayout btns = new LinearLayout(m);
            btns.addView(DetailPage.pillButton(m, Icons.PLAY_SMALL, m.getString(R.string.play), true, v -> playAll(0, false)),
                    new LinearLayout.LayoutParams(0, Ui.dp(46), 1f));
            btns.addView(new View(m), new LinearLayout.LayoutParams(Ui.dp(10), 1));
            btns.addView(DetailPage.pillButton(m, Icons.SHUFFLE, m.getString(R.string.shuffle), false, v -> playAll(0, true)),
                    new LinearLayout.LayoutParams(0, Ui.dp(46), 1f));
            left.addView(btns, new LinearLayout.LayoutParams(colW, Ui.dp(46)));
        }

        private void buildTallHeader(int W, MainActivity m) {
            int H = Math.min((int) (W * 0.92f), Ui.dp(460));
            FrameLayout hero = new FrameLayout(m);
            coverArt = new Img.ArtView(m, 0);
            coverArt.placeholderIcon = Icons.ARTIST;
            if (item.image != null && !item.image.isEmpty()) coverArt.setUrl(item.image);
            hero.addView(coverArt, new FrameLayout.LayoutParams(W, H));
            hero.addView(new Shade(m, 0, 0.45f), new FrameLayout.LayoutParams(W, H));
            titleView = Ui.text(m, Widgets.nonEmpty(item.title, ""), 34, Ui.heavy, 0xFFFFFFFF);
            titleView.setSingleLine(false);
            titleView.setMaxLines(2);
            FrameLayout.LayoutParams nl = new FrameLayout.LayoutParams(W - Ui.dp(110), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
            nl.setMargins(Ui.dp(20), 0, 0, Ui.dp(22));
            hero.addView(titleView, nl);
            FrameLayout play = new FrameLayout(m);
            play.setBackground(Ui.eStyle ? new Expressive.Fill(1f, 20f, 28f) : Ui.round(Ui.ACCENT, 100));
            play.setElevation(Ui.dpf(6));
            play.addView(new Icons.IconView(m, Icons.PLAY_SMALL, 24, 0xFFFFFFFF), new FrameLayout.LayoutParams(Ui.dp(56), Ui.dp(56)));
            FrameLayout.LayoutParams pl = new FrameLayout.LayoutParams(Ui.dp(56), Ui.dp(56), Gravity.BOTTOM | Gravity.END);
            pl.setMargins(0, 0, Ui.dp(20), Ui.dp(20));
            hero.addView(play, pl);
            play.setOnClickListener(v -> playAll(0, false));
            Ui.press(play, 0.9f);
            content.addView(hero, new LinearLayout.LayoutParams(W, H));

            LinearLayout row = new LinearLayout(m);
            row.setPadding(Ui.dp(16), Ui.dp(16), Ui.dp(16), 0);
            row.addView(DetailPage.pillButton(m, Icons.SHUFFLE, m.getString(R.string.shuffle), false, v -> playAll(0, true)),
                    new LinearLayout.LayoutParams(0, Ui.dp(44), 1f));
            row.addView(new View(m), new LinearLayout.LayoutParams(Ui.dp(10), 1));
            // B1A2: subscribe on the signed-in YouTube Music account (was: open the channel in the YouTube Music app)
            subBtn = (LinearLayout) DetailPage.pillButton(m, Icons.YTM, m.getString(R.string.ytm_subscribe), false, v -> toggleSubscribe());
            row.addView(subBtn, new LinearLayout.LayoutParams(0, Ui.dp(44), 1f));
            syncSubscribeUi();
            content.addView(row, Widgets.MW);

            listSlot = slot();
            shelvesSlot = slot();
        }

        private LinearLayout subBtn;
        private String subChannel;
        private Boolean subscribed;
        private boolean subBusy;

        private void syncSubscribeUi() {
            boolean on = subscribed != null && subscribed;
            if (artistHeroSlot != null) ArtistView.updateStar(artistHeroSlot, on);
            if (subBtn == null) return;
            int textColor = DetailPage.pillInk(on);
            subBtn.setBackground(Ui.eStyle ? new Expressive.Fill(on ? 1f : 0f, 100f, 12f) : Ui.round(DetailPage.pillFill(on), 100));
            if (subBtn.getChildCount() >= 2) {
                Icons.IconView iv = (Icons.IconView) subBtn.getChildAt(0);
                iv.color = textColor;
                iv.invalidate();
                TextView tv = (TextView) subBtn.getChildAt(1);
                tv.setText(main.getString(on ? R.string.ytm_subscribed : R.string.ytm_subscribe));
                tv.setTextColor(textColor);
            }
            subBtn.setAlpha(subBusy ? 0.6f : 1f);
        }

        private void toggleSubscribe() {
            if (subBusy) return;
            if (!YouTubeMusic.signedIn(main)) { Player.toast(R.string.ytm_login_needed); return; }
            String cid = subChannel;
            if (cid == null || cid.isEmpty()) {
                String bid = YouTubeMusic.normalizeArtistBrowseId(item.id);
                cid = bid.startsWith("UC") ? bid : null;
            }
            if (cid == null) { Player.toast(R.string.action_failed); return; }
            final String ch = cid;
            final boolean target = !(subscribed != null && subscribed);
            subBusy = true;
            subscribed = target;   // optimistic, rolled back on failure
            syncSubscribeUi();
            Spotify.IO.execute(() -> {
                boolean ok = YouTubeMusic.subscribe(ch, target);
                Spotify.MAIN.post(() -> {
                    subBusy = false;
                    if (!ok) { subscribed = !target; Player.toast(R.string.action_failed); }
                    else Player.toast(target ? R.string.ytm_subscribed_toast : R.string.ytm_unsubscribed_toast);
                    syncSubscribeUi();
                });
            });
        }

        private void playAll(int idx, boolean shuffle) { playFrom(tracks, idx, shuffle); }

        private void playFrom(List<Widgets.Item> order, int idx, boolean shuffle) {
            if (order.isEmpty()) { Player.toast(R.string.empty); return; }
            Player.shuffle = shuffle;
            int at = shuffle ? (int) (Math.random() * order.size()) : idx;
            String srcUri = (item.uri != null && item.uri.startsWith("ytm:browse:")) ? item.uri : ("ytm:browse:" + item.id);
            main.playYtmList(order, at, srcUri, Widgets.nonEmpty(item.title, main.getString(R.string.source_ytm)));
        }

        void openMenu(android.graphics.RectF anchor) {
            List<GlassMenu.Entry> entries = new ArrayList<>();
            if (!tracks.isEmpty()) {
                entries.add(new GlassMenu.Entry(main.getString(R.string.play), Icons.PLAY_SMALL, false, () -> playAll(0, false)));
                entries.add(new GlassMenu.Entry(main.getString(R.string.shuffle), Icons.SHUFFLE, false, () -> playAll(0, true)));
                main.addQueueAllEntries(tracks, title, entries);
            }
            String bid = item.id;
            if (bid != null && !bid.isEmpty()) {
                String webUrl = "ytm_artist".equals(item.type)
                        ? ("https://music.youtube.com/channel/" + bid)
                        : ("https://music.youtube.com/browse/" + bid);
                entries.add(new GlassMenu.Entry(main.getString(R.string.open_in_ytm), Icons.LINK, false, () -> {
                    try { main.startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(webUrl))); } catch (Exception ignored) {}
                }));
            }
            if (!tracks.isEmpty()) entries.add(new GlassMenu.Entry(main.getString(R.string.xfer_action), Icons.SHARE, false,
                    () -> PlaylistTransfer.start(main, title, new ArrayList<>(tracks))));
            if (!entries.isEmpty()) GlassMenu.show(main, anchor, entries);
        }
    }

    // ------------------------------------------------------------------ Generic list
    static final class ListPage extends Page {
        final String kind;
        private String next;
        private boolean loading;
        private final List<Widgets.Item> all = new ArrayList<>();
        private LinearLayout list;

        ListPage(MainActivity m, String title, String kind) {
            super(m, title, true);
            this.kind = kind;
            back = true;
            headerIcons = new int[0];
        }

        @Override void build() {
            list = slot();
            String path;
            switch (kind) {
                case "liked": path = "/me/tracks?limit=50"; break;
                case "playlists": path = "/me/playlists?limit=50"; break;
                case "albums": path = "/me/albums?limit=50"; break;
                case "artists": path = "/me/following?type=artist&limit=50"; break;
                case "recent": path = "/me/player/recently-played?limit=50"; break;
                default: path = "/me/top/tracks?limit=50&time_range=" + kind.substring(4); break;
            }
            if (isTracks()) addPlayButtons();
            else if ("playlists".equals(kind)) addCreatePlaylistButton();
            more(path);
        }

        private void addCreatePlaylistButton() {
            LinearLayout row = new LinearLayout(main);
            row.setPadding(Ui.dp(16), Ui.dp(8), Ui.dp(16), Ui.dp(10));
            row.addView(DetailPage.pillButton(main, Icons.QUEUE, main.getString(R.string.pl_create), true,
                    v -> main.createPlaylistDialog(this::rebuild)), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(46)));
            content.addView(row, 0 + (bigTitle != null ? 1 : 0));
        }

        private boolean isTracks() { return kind.equals("liked") || kind.equals("recent") || kind.startsWith("top:"); }

        private void addPlayButtons() {
            if (Ui.one()) {
                content.addView(OneList.bar(main, null, null, OneList.shuffle(main, () -> { if (!all.isEmpty()) main.shuffleList(all); }),
                        OneList.play(main, () -> { if (!all.isEmpty()) main.playList(all, 0, "liked".equals(kind) ? "liked" : null); })), bigTitle != null ? 1 : 0, Widgets.MW);
                return;
            }
            LinearLayout row = new LinearLayout(main);
            row.setPadding(Ui.dp(16), Ui.dp(8), Ui.dp(16), Ui.dp(10));
            row.addView(DetailPage.pillButton(main, Icons.PLAY_SMALL, main.getString(R.string.play), true, v -> { if (!all.isEmpty()) main.playList(all, 0, "liked".equals(kind) ? "liked" : null); }),
                    new LinearLayout.LayoutParams(0, Ui.dp(48), 1f));
            View gap = new View(main);
            row.addView(gap, new LinearLayout.LayoutParams(Ui.dp(12), 1));
            row.addView(DetailPage.pillButton(main, Icons.SHUFFLE, main.getString(R.string.shuffle), false, v -> {
                if (all.isEmpty()) return;
                main.shuffleList(all);
            }), new LinearLayout.LayoutParams(0, Ui.dp(48), 1f));
            content.addView(row, 0 + (bigTitle != null ? 1 : 0));
        }

        private void more(String path) {
            if (path == null || loading) return;
            loading = true;
            View sp = Widgets.spinner(main, 90);
            list.addView(sp);
            Spotify.get(path, new Spotify.Cb() {
                @Override public void ok(JSONObject json) {
                    loading = false;
                    list.removeView(sp);
                    JSONObject src = json.optJSONObject("artists") != null ? json.optJSONObject("artists") : json;
                    JSONArray array = src.optJSONArray("items");
                    String name = src.optString("next", null);
                    next = name == null || "null".equals(name) ? null : name;
                    List<Widgets.Item> l = items(array);
                    int base = all.size();
                    all.addAll(l);
                    if (all.isEmpty()) { list.addView(Widgets.caption(main, main.getString(R.string.empty))); return; }
                    for (int i = 0; i < l.size(); i++) {
                        final int idx = base + i;
                        Widgets.Item it = l.get(i);
                        if (isTracks()) {
                            list.addView(Widgets.trackRow(main, it, 0, v -> main.playList(all, idx, "liked".equals(kind) ? "liked" : null), v -> main.trackMenu(it, v)), Widgets.MW);
                        } else {
                            list.addView(entityRow(main, it), Widgets.MW);
                        }
                    }
                }
                @Override public void err(int c, String e) {
                    loading = false;
                    list.removeView(sp);
                    list.addView(Widgets.caption(main, main.getString(R.string.load_failed)));
                }
            });
        }

        @Override void onScrolled(int y) {
            if (next != null && !loading && y + scroll.getHeight() > content.getHeight() - Ui.dp(600)) more(next);
        }
    }

    static View entityRow(MainActivity m, Widgets.Item item) {
        LinearLayout row = new LinearLayout(m);
        row.setGravity(Gravity.CENTER_VERTICAL);
        boolean one = Ui.one();
        if (one) row.setPadding(Ui.dp(OneList.SIDE), Ui.dp(11), Ui.dp(8), Ui.dp(11));
        else row.setPadding(Ui.dp(16), Ui.dp(7), Ui.dp(16), Ui.dp(7));
        Img.ArtView art = new Img.ArtView(m, 8);
        boolean isArt = "artist".equals(item.type) || "lartist".equals(item.type) || "ytm_artist".equals(item.type);
        art.circle = isArt;
        if (art.circle) art.placeholderIcon = Icons.ARTIST;
        art.setUrl(item.image);
        int side = Ui.dp(one ? OneList.COVER : 58);
        row.addView(art, new LinearLayout.LayoutParams(side, side));
        LinearLayout col = new LinearLayout(m);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.dp(one ? OneList.GAP : 14), 0, Ui.dp(6), 0);
        col.addView(Ui.text(m, item.title, one ? 17 : 16, Ui.regular, Ui.text()), Widgets.MW);
        String sub = item.subtitle;
        if ("artist".equals(item.type) || "lartist".equals(item.type) || ("ytm_artist".equals(item.type) && (sub == null || sub.isEmpty())))
            sub = m.getString(R.string.artist);
        else if (item.count >= 0) sub = (sub == null || sub.isEmpty() ? "" : sub + " · ") + Ui.songs(m, item.count);
        TextView s = Ui.text(m, Widgets.nonEmpty(sub, ""), 13, Ui.regular, Ui.text2());
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sl.topMargin = Ui.dp(one ? 1 : 3);
        col.addView(s, sl);
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (!one) row.addView(new Icons.IconView(m, Icons.CHEVRON, 15, Ui.text3()), new LinearLayout.LayoutParams(Ui.dp(18), Ui.dp(18)));
        else if (CardMenu.offers(item)) {
            Icons.IconView more = new Icons.IconView(m, Icons.MORE_VERT, 18, Ui.text2());
            more.setContentDescription(m.getString(R.string.more));
            more.setOnClickListener(v -> CardMenu.open(m, item, v));
            row.addView(more, new LinearLayout.LayoutParams(Ui.dp(40), Ui.dp(40)));
        }
        row.setBackground(Widgets.ripple());
        row.setOnClickListener(v -> m.openItem(item));
        CardMenu.attach(row, item);
        return row;
    }

    // ------------------------------------------------------------------ Detail (playlist / album / artist)
    static final class DetailPage extends Page {
        final Widgets.Item item;
        private final List<Widgets.Item> tracks = new ArrayList<>();
        private LinearLayout list;

        DetailPage(MainActivity m, Widgets.Item it) {
            super(m, it.title, false);
            item = it;
            back = true;
            headerIcons = "artist".equals(it.type) ? new int[]{Icons.MORE} : DetailPanel.HEADER_ICONS;
        }

        @Override boolean largeTop() { return false; }

        /** The G style has no colour of its own on buttons: the strong one is the text's colour. */
        static int pillFill(boolean strong) { return !strong ? Ui.chip() : Ui.one() ? One.text() : Ui.ACCENT; }

        static int pillInk(boolean strong) { return Ui.one() ? (strong ? One.page() : One.text()) : strong ? 0xFFFFFFFF : Ui.ACCENT; }

        static View pillButton(Context c, int icon, String label, boolean accent, View.OnClickListener click) {
            LinearLayout b = new LinearLayout(c);
            b.setGravity(Gravity.CENTER);
            b.setBackground(Ui.eStyle ? new Expressive.Fill(accent ? 1f : 0f, 100f, 12f) : Ui.round(pillFill(accent), 100));
            int fg = pillInk(accent);
            b.addView(new Icons.IconView(c, icon, 17, fg), new LinearLayout.LayoutParams(Ui.dp(20), Ui.dp(20)));
            TextView t = Ui.text(c, label, 16, Ui.semibold, fg);
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tl.leftMargin = Ui.dp(6);
            b.addView(t, tl);
            b.setOnClickListener(click);
            Ui.press(b, 0.96f);
            return b;
        }

        @Override boolean heroTop() { return "artist".equals(item == null ? null : item.type) && ArtistView.fullBleed(main); }

        @Override void applyInsets() {
            super.applyInsets();
            // the artist photo runs edge-to-edge under the status bar on BOTH phone and wide/tablet screens
            if (heroTop()) content.setPadding(0, 0, main.sideInset(), main.bottomPadding());
        }

        @Override void build() {
            MainActivity m = main;
            boolean artist = "artist".equals(item.type);
            if (artist) { applyInsets(); buildArtist(); return; }
            detail = new DetailPanel(this, m.getString(isAlbumItem() ? R.string.kind_album : R.string.kind_playlist), new DetailPanel.Host() {
                @Override public void play(List<Widgets.Item> order, int index, boolean shuffle, boolean natural) {
                    if (natural) playAt(index, shuffle);
                    else if (shuffle) m.shuffleList(order);
                    else m.playList(order, index, null);
                }
                @Override public void menu(Widgets.Item it, int index, View anchor) {
                    if ("playlist".equals(item.type)) playlistTrackMenu(it, index, anchor);
                    else m.trackMenu(it, anchor);
                }
                @Override public boolean numbered() { return numbered; }
                @Override public String sortKey() { return listKey(item); }
                @Override public void add(View anchor) { detail.addAllToShared(); }
            });
            numbered = isAlbumItem();
            detail.build(item.title, albumSubtitle(), item.image, Spotify.image(item.raw, 640));
            linkArtist();
            detail.loading();
            if (isAlbumItem()) loadAlbum(); else loadPlaylist();
        }

        /** Track numbers instead of covers (albums). */
        private boolean numbered;

        /** "Artist, 2021" for an album, the owner or description for a playlist. */
        private String albumSubtitle() {
            String subtitle = Widgets.nonEmpty(item.subtitle, "");
            if (!isAlbumItem() || item.raw == null) return subtitle;
            String released = item.raw.optString("release_date", "");
            return released.length() < 4 ? subtitle : (subtitle.isEmpty() ? "" : subtitle + ", ") + released.substring(0, 4);
        }

        private void linkArtist() {
            JSONArray artists = item.raw == null ? null : item.raw.optJSONArray("artists");
            JSONObject first = artists == null ? null : artists.optJSONObject(0);
            if (first == null || first.optString("uri").isEmpty()) return;
            detail.onSubtitleClick(v -> main.openUri(first.optString("uri"), first.optString("name")));
        }

        private boolean isAlbumItem() {
            return "album".equals(item.type) || (item.uri != null && item.uri.startsWith("spotify:album:"));
        }

        private int loadGen;

        private void showTracks(List<Widgets.Item> l, boolean numbered) {
            this.numbered = numbered;
            tracks.clear();
            tracks.addAll(l);
            detail.setTracks(tracks);
        }

        private void appendTracks(List<Widgets.Item> more) {
            if (more == null || more.isEmpty()) return;
            tracks.addAll(more);
            detail.append(more);
        }

        private void loadNextPages(String firstNext, JSONObject albumSrc) {
            if (firstNext == null || firstNext.isEmpty() || "null".equals(firstNext)) return;
            final int gen = loadGen;
            Spotify.IO.execute(() -> {
                String nextUrl = firstNext;
                for (int page = 0; page < 40 && nextUrl != null && !nextUrl.isEmpty() && !"null".equals(nextUrl); page++) {
                    if (gen != loadGen || Spotify.isRateLimited()) break;
                    try {
                        // Spotify Feb 2026 Dev Mode enforces limit <= 50 on /playlists/{id}/items
                        String reqUrl = nextUrl.replace("limit=100", "limit=50");
                        JSONObject json = Spotify.callCached(reqUrl);
                        if (gen != loadGen || json == null) break;
                        List<Widgets.Item> more = items(json.optJSONArray("items"));
                        if (more.isEmpty()) break;
                        if (albumSrc != null) decorateAlbumTracks(more, albumSrc);
                        final List<Widgets.Item> batch = more;
                        Spotify.MAIN.post(() -> {
                            if (gen == loadGen && isAttachedToWindow()) appendTracks(batch);
                        });
                        String n = json.optString("next", "");
                        if (n.equals(nextUrl) || tracks.size() + batch.size() >= 2000) break;
                        nextUrl = n;
                    } catch (Throwable ignored) {
                        break;
                    }
                }
            });
        }

        /** Track menu inside a Spotify playlist: includes remove & reorder actions for owned/editable playlists. */
        private void playlistTrackMenu(Widgets.Item item, int idx, View anchor) {
            float[] o = Glass.abs(anchor);
            android.graphics.RectF a = new android.graphics.RectF(o[0], o[1], o[0] + anchor.getWidth(), o[1] + anchor.getHeight());
            List<GlassMenu.Entry> entries = new ArrayList<>();
            entries.add(new GlassMenu.Entry(main.getString(R.string.play), Icons.PLAY_SMALL, false, () -> playAt(idx, false)));
            entries.add(new GlassMenu.Entry(main.getString(R.string.add_to_queue), Icons.LIST, false, () ->
                    Spotify.send("POST", "/me/player/queue?uri=" + Spotify.enc(item.uri), null, new Spotify.Cb() {
                        @Override public void ok(JSONObject o2) { Player.toast(R.string.added_to_queue); }
                        @Override public void err(int c, String m) { Player.toast(R.string.action_failed); }
                    })));
            addPlaylistEditEntries(item, entries, idx);
            JSONObject al = item.raw == null ? null : item.raw.optJSONObject("album");
            if (al != null && al.optString("uri", null) != null)
                entries.add(new GlassMenu.Entry(main.getString(R.string.go_album), Icons.ALBUM, false, () -> main.openUri(al.optString("uri"), al.optString("name"))));
            JSONArray ar = item.raw == null ? null : item.raw.optJSONArray("artists");
            if (ar != null && ar.length() > 0)
                entries.add(new GlassMenu.Entry(main.getString(R.string.go_artist), Icons.ARTIST, false, () -> main.openUri(ar.optJSONObject(0).optString("uri"), ar.optJSONObject(0).optString("name"))));
            entries.add(new GlassMenu.Entry(main.getString(R.string.open_in_spotify), Icons.LINK, false, () -> Player.openInSpotify(item.uri)));
            GlassMenu.show(main, a, entries);
        }

        private void addPlaylistEditEntries(Widgets.Item it, List<GlassMenu.Entry> entries, int idx) {
            if (it.uri != null && it.uri.startsWith("spotify:track:")) {
                entries.add(new GlassMenu.Entry(main.getString(R.string.pl_add_track), Icons.QUEUE, false, () -> main.addToPlaylistDialog(it.uri)));
                if (idx > 0) {
                    entries.add(new GlassMenu.Entry(main.getString(R.string.pl_move_up), Icons.CHEVRON_UP, false, () ->
                            Spotify.reorderPlaylistTrack(item.id, idx, idx - 1, new Spotify.Cb() {
                                @Override public void ok(JSONObject r) { loadPlaylist(); }
                                @Override public void err(int c, String m) { Player.toast(c == 403 ? R.string.pl_relogin_scope : R.string.action_failed); }
                            })));
                }
                if (idx < tracks.size() - 1) {
                    entries.add(new GlassMenu.Entry(main.getString(R.string.pl_move_down), Icons.CHEVRON, false, () ->
                            Spotify.reorderPlaylistTrack(item.id, idx, idx + 2, new Spotify.Cb() {
                                @Override public void ok(JSONObject r) { loadPlaylist(); }
                                @Override public void err(int c, String m) { Player.toast(c == 403 ? R.string.pl_relogin_scope : R.string.action_failed); }
                            })));
                }
                entries.add(new GlassMenu.Entry(main.getString(R.string.pl_remove_track), Icons.CLOSE, false, () ->
                        Spotify.removeTrackFromPlaylist(item.id, it.uri, new Spotify.Cb() {
                            @Override public void ok(JSONObject r) { Player.toast(R.string.pl_removed); loadPlaylist(); }
                            @Override public void err(int c, String m) { Player.toast(c == 403 ? R.string.pl_relogin_scope : R.string.action_failed); }
                        })));
            }
        }

        private boolean isOwnedPlaylist() {
            if (isAlbumItem() || item.raw == null) return false;
            if (item.raw.optBoolean("collaborative", false)) return true;
            JSONObject ow = item.raw.optJSONObject("owner");
            String me = Spotify.userId();
            return ow != null && !me.isEmpty() && me.equals(ow.optString("id"));
        }

        private void failed(int code, String msg) {
            // Only hide third-party playlists when Spotify explicitly refuses them with 403 (NEVER on 429 and NEVER own playlists!)
            if (code == 403 && "playlist".equals(item.type) && !isOwnedPlaylist()) {
                Spotify.block(item.id);
            }
            LinearLayout box = detail.clearList();
            String codeLabel;
            if (code == 429 && !Spotify.lastRateReason.isEmpty()) codeLabel = Spotify.lastRateReason;
            else codeLabel = code > 0 ? ("HTTP " + code) : (msg != null && !msg.isEmpty() ? msg : "net");
            String text;
            if (code == 429) {
                text = main.getString(R.string.rate_limited_retry, codeLabel);
            } else if (isAlbumItem()) {
                text = main.getString(R.string.album_tracks_unavailable, codeLabel);
            } else {
                text = main.getString(R.string.playlist_tracks_unavailable, codeLabel);
            }
            // Never bypass 429 cooldown! Only retry right away if the rate-limit window has actually expired.
            box.addView(Widgets.messageCard(main, Icons.REPEAT, text, main.getString(R.string.retry), v -> {
                if (Spotify.isRateLimited()) {
                    int rem = (int) Math.max(1, (Spotify.cooldownUntil - System.currentTimeMillis() + 999L) / 1000L);
                    android.widget.Toast.makeText(main, main.getString(R.string.rate_limit_wait, rem), android.widget.Toast.LENGTH_SHORT).show();
                    return;
                }
                detail.loading();
                if (isAlbumItem()) loadAlbum(); else loadPlaylist();
            }));
            TextView openBtn = Ui.text(main, main.getString(R.string.open_in_spotify), 14, Ui.semibold, Ui.ACCENT);
            openBtn.setGravity(Gravity.CENTER);
            openBtn.setPadding(Ui.dp(16), Ui.dp(10), Ui.dp(16), Ui.dp(14));
            openBtn.setOnClickListener(v -> Player.openInSpotify(item.uri));
            box.addView(openBtn, Widgets.MW);
        }

        private void loadPlaylist() {
            final int opened = ++loadGen;
            Spotify.getSavedFirst("/playlists/" + item.id, new Spotify.Cb() {
                private int gen = opened;
                @Override public void ok(JSONObject o) {
                    if (gen != loadGen) return;
                    gen = ++loadGen;   // the fresh answer may follow a saved one: that one's further pages stop
                    JSONObject t = o.optJSONObject("items");
                    if (t == null) t = o.optJSONObject("tracks");
                    JSONArray a = t == null ? null : t.optJSONArray("items");
                    if (a == null) { fallbackPlaylist(0, ""); return; }
                    showTracks(items(a), false);
                    loadNextPages(t.optString("next", null), null);
                }
                @Override public void err(int c, String e) {
                    if (gen != loadGen) return;
                    if (c == 429) { failed(429, e); return; }
                    fallbackPlaylist(c, e);
                }
            });
        }

        private void fallbackPlaylist(int prevCode, String prevErr) {
            if (prevCode == 429 || Spotify.isRateLimited()) { failed(429, prevErr); return; }
            final int gen = loadGen;
            // Feb 2026 Spotify Web API enforces max limit=50 on GET /playlists/{id}/items (limit=100 fails with 400!)
            Spotify.getFirst(new Spotify.Cb() {
                @Override public void ok(JSONObject o) {
                    if (gen != loadGen) return;
                    showTracks(items(o.optJSONArray("items")), false);
                    loadNextPages(o.optString("next", null), null);
                }
                @Override public void err(int c, String e) { failed(c != 0 ? c : prevCode, e != null && !e.isEmpty() ? e : prevErr); }
            }, "/playlists/" + item.id + "/items?limit=50", "/playlists/" + item.id + "/tracks?limit=50");
        }

        private void loadAlbum() {
            final int opened = ++loadGen;
            Spotify.getSavedFirst("/albums/" + item.id, new Spotify.Cb() {
                private int gen = opened;
                @Override public void ok(JSONObject json) {
                    if (gen != loadGen) return;
                    gen = ++loadGen;   // the fresh answer may follow a saved one: that one's further pages stop
                    JSONObject t = json.optJSONObject("tracks");
                    JSONArray a = t == null ? null : t.optJSONArray("items");
                    List<Widgets.Item> l = items(a);
                    if (l.isEmpty()) { loadAlbumTracksFallback(json, 0, ""); return; }
                    decorateAlbumTracks(l, json);
                    showTracks(l, true);
                    loadNextPages(t.optString("next", null), json);
                }
                @Override public void err(int c, String e) {
                    if (gen != loadGen) return;
                    if (c == 429) { failed(429, e); return; }
                    loadAlbumTracksFallback(item.raw, c, e);
                }
            });
        }

        private void decorateAlbumTracks(List<Widgets.Item> items, JSONObject src) {
            String img = src != null ? Spotify.image(src, 120) : item.image;
            for (Widgets.Item it : items) {
                if (it.image == null || it.image.isEmpty()) it.image = img;
                if (src != null && it.raw != null && it.raw.optJSONObject("album") == null) {
                    try {
                        it.raw.put("album", new JSONObject()
                                .put("id", src.optString("id", item.id))
                                .put("name", src.optString("name", item.title))
                                .put("uri", src.optString("uri", item.uri))
                                .put("images", src.optJSONArray("images")));
                    } catch (Exception ignored) {}
                }
            }
        }

        private void loadAlbumTracksFallback(JSONObject albumObj, int prevCode, String prevErr) {
            if (prevCode == 429 || Spotify.isRateLimited()) { failed(429, prevErr); return; }
            Spotify.getFirst(new Spotify.Cb() {
                @Override public void ok(JSONObject o) {
                    List<Widgets.Item> l = items(o.optJSONArray("items"));
                    if (l.isEmpty()) { loadAlbumSearchFallback(albumObj, prevCode, prevErr); return; }
                    JSONObject src = albumObj != null ? albumObj : item.raw;
                    decorateAlbumTracks(l, src);
                    showTracks(l, true);
                    loadNextPages(o.optString("next", null), src);
                }
                @Override public void err(int c, String e) {
                    if (c == 429) { failed(429, e); return; }
                    loadAlbumSearchFallback(albumObj, c != 0 ? c : prevCode, e != null && !e.isEmpty() ? e : prevErr);
                }
            }, "/albums/" + item.id + "/tracks?limit=50", "/albums/" + item.id + "/tracks?limit=10");
        }

        /** Final album fallback: recover tracks via /search?type=track matched strictly by album ID (works even if /albums/{id} fails!). */
        private void loadAlbumSearchFallback(JSONObject albumObj, int errCode, String errMsg) {
            if (item.title == null || item.title.trim().isEmpty()) { failed(errCode, errMsg); return; }
            Spotify.IO.execute(() -> {
                searchAlbums(albumObj, errCode, errMsg);
            });
        }

        private void searchAlbums(JSONObject albumObj, int errCode, String errMsg) {
            JSONArray found = new JSONArray();
            String wantAlbumId = item.id == null ? "" : item.id;
            String wantTitle = normArtistName(item.title);
            String[] qs = {"album:\"" + item.title + "\"", item.title};
            collectAlbums(qs, wantAlbumId, wantTitle, found);
            List<Widgets.Item> l = items(found);
            java.util.Collections.sort(l, (a, b) -> {
                int da = a.raw == null ? 0 : a.raw.optInt("disc_number", 1);
                int db = b.raw == null ? 0 : b.raw.optInt("disc_number", 1);
                if (da != db) return Integer.compare(da, db);
                int ta = a.raw == null ? 0 : a.raw.optInt("track_number", 0);
                int tb = b.raw == null ? 0 : b.raw.optInt("track_number", 0);
                return Integer.compare(ta, tb);
            });
            if (!l.isEmpty()) {
                decorateAlbumTracks(l, albumObj != null ? albumObj : item.raw);
                Spotify.MAIN.post(() -> showTracks(l, true));
            } else {
                Spotify.MAIN.post(() -> failed(errCode, errMsg));
            }
        }

        private void collectAlbums(String[] qs, String wantAlbumId, String wantTitle, JSONArray found) {
            for (String query : qs) {
                try {
                    JSONObject s = Spotify.callCached("/search?type=track&limit=10&q=" + Spotify.enc(query));
                    JSONObject trs = s == null ? null : s.optJSONObject("tracks");
                    JSONArray array = trs == null ? null : trs.optJSONArray("items");
                    if (array == null) continue;
                    for (int i = 0; i < array.length(); i++) {
                        JSONObject tr = array.optJSONObject(i);
                        if (tr == null) continue;
                        JSONObject al = tr.optJSONObject("album");
                        if (al == null) continue;
                        boolean idMatch = !wantAlbumId.isEmpty() && wantAlbumId.equals(al.optString("id"));
                        boolean nameMatch = !wantTitle.isEmpty() && wantTitle.equals(normArtistName(al.optString("name")));
                        if (idMatch || nameMatch) found.put(tr);
                    }
                    if (found.length() > 0) break;
                } catch (Exception ignored) {}
            }
        }

        // ------------------------------------------------------------ artist
        private LinearLayout topSlot;
        private LinearLayout spHeroSlot;
        private Widgets.Item spLatestShown;
        private LinearLayout[] discogSlots;
        private LinearLayout discogStatusSlot;
        private ReleaseRail[] discogRails = new ReleaseRail[4];
        /** name|day|songs → id of the release that is shown for it */
        private final java.util.HashMap<String, String> discogLooks = new java.util.HashMap<>();
        private final String[] RELEASE_GROUPS = {"album", "single", "compilation", "appears_on"};
        private final int[] RELEASE_BUCKETS = {0, 1, 3, 2};
        /** Other people's albums a busy artist sings on can run into the hundreds. */
        private static final int APPEARS_MAX = 50;
        private int discogGen;
        private final Object discogLock = new Object();
        private final List<LinkedHashMap<String, JSONObject>> discogBuckets = new ArrayList<>(4);
        private boolean following;
        private boolean followBusy;
        private LinearLayout followBtn;
        private Icons.IconView followIcon;
        private TextView followLabel;

        /** Unfolded foldable / tablet: photo + name + buttons in a left column, songs and releases on the right. */
        private boolean wideArtist() { return (Ui.screenW - main.sideInset() - main.contentInsetPx()) / Ui.density >= 600; }

        private View makeFollowButton(MainActivity m) {
            followBtn = new LinearLayout(m);
            followBtn.setGravity(Gravity.CENTER);
            followIcon = new Icons.IconView(m, Icons.HEART, 17, Ui.ACCENT);
            followBtn.addView(followIcon, new LinearLayout.LayoutParams(Ui.dp(20), Ui.dp(20)));
            followLabel = Ui.text(m, m.getString(R.string.follow), 15, Ui.semibold, Ui.ACCENT);
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tl.leftMargin = Ui.dp(6);
            followBtn.addView(followLabel, tl);
            syncFollowUi();
            followBtn.setOnClickListener(v -> toggleFollow());
            Ui.press(followBtn, 0.96f);
            Spotify.isFollowingArtist(item.id, f -> {
                following = f != null && f;
                syncFollowUi();
            });
            return followBtn;
        }

        private void syncFollowUi() {
            if (spHeroSlot != null) ArtistView.updateStar(spHeroSlot, following);
            if (followBtn == null) return;
            int fg = following ? 0xFFFFFFFF : Ui.ACCENT;
            followBtn.setBackground(Ui.eStyle ? new Expressive.Fill(following ? 1f : 0f, 100f, 12f) : Ui.round(following ? Ui.ACCENT : Ui.chip(), 100));
            followIcon.icon = following ? Icons.HEART_FILL : Icons.HEART;
            followIcon.color = fg;
            followIcon.invalidate();
            followLabel.setText(main.getString(following ? R.string.following : R.string.follow));
            followLabel.setTextColor(fg);
        }

        private void toggleFollow() {
            if (followBusy || !Spotify.loggedIn()) {
                if (!Spotify.loggedIn()) Player.toast(R.string.login_needed);
                return;
            }
            if (!Spotify.hasScope("user-library-modify") && !Spotify.hasScope("user-follow-modify")) {
                Player.toast(R.string.follow_relogin);
                return;
            }
            followBusy = true;
            final boolean target = !following;
            Spotify.setFollowArtist(item.id, target, new Spotify.Cb() {
                @Override public void ok(JSONObject o) {
                    followBusy = false;
                    following = target;
                    syncFollowUi();
                }
                @Override public void err(int c, String e) {
                    followBusy = false;
                    Player.toast(c == 401 || c == 403 ? R.string.follow_relogin : R.string.action_failed);
                }
            });
        }

        private void loadArtistEvents(LinearLayout slot) {
            MainActivity m = main;
            Spotify.fetchArtistEvents(item.title, arr -> {
                showArtistEvents(slot, m, arr);
            });
        }

        private void showArtistEvents(LinearLayout slot, MainActivity m, JSONArray array) {
            slot.removeAllViews();
            if (array == null || array.length() == 0) {
                slot.setVisibility(GONE);
                return;
            }
            slot.setVisibility(VISIBLE);
            slot.addView(Widgets.section(m, m.getString(R.string.artist_events)));
            LinearLayout card = new LinearLayout(m);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(Ui.round(Ui.card(), Ui.gStyle ? 26 : 14));
            card.setClipToOutline(true);
            int count = Math.min(6, array.length());
            for (int i = 0; i < count; i++) {
                addEventRow(array, i, m, card);
            }
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cl.leftMargin = cl.rightMargin = Ui.dp(16);
            slot.addView(card, cl);
        }

        private void addEventRow(JSONArray array, int i, MainActivity m, LinearLayout card) {
            JSONObject ev = array.optJSONObject(i);
            if (ev == null) return;
            if (i > 0) {
                View div = new View(m);
                div.setBackgroundColor(Ui.separator());
                LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1);
                dl.leftMargin = Ui.dp(16);
                card.addView(div, dl);
            }
            String dt = ev.optString("datetime", "");
            String dateStr = dt.length() >= 10 ? dt.substring(0, 10).replace('-', '.') : "";
            JSONObject vObj = ev.optJSONObject("venue");
            String venueName = vObj == null ? "" : vObj.optString("name", "");
            String city = vObj == null ? "" : vObj.optString("city", "");
            String country = vObj == null ? "" : vObj.optString("country", "");
            String loc = city.isEmpty() ? country : (country.isEmpty() ? city : city + ", " + country);
            String title = ev.optString("title", "").trim();
            if (title.isEmpty()) title = venueName.isEmpty() ? item.title : venueName;
            String sub = venueName.isEmpty() || venueName.equals(title) ? loc : (loc.isEmpty() ? venueName : venueName + " · " + loc);
            final String evUrl = ev.optString("url", "");

            LinearLayout row = new LinearLayout(m);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Ui.dp(16), Ui.dp(13), Ui.dp(14), Ui.dp(13));
            row.setBackground(Widgets.ripple());

            fillEventRow(dateStr, m, row, title, sub, evUrl);
            card.addView(row, Widgets.MW);
        }

        private void fillEventRow(String dateStr, MainActivity m, LinearLayout row, String title, String sub, String evUrl) {
            if (!dateStr.isEmpty()) {
                TextView badge = Ui.text(m, dateStr, 11, Ui.semibold, Ui.ACCENT);
                badge.setGravity(Gravity.CENTER);
                badge.setPadding(Ui.dp(10), Ui.dp(6), Ui.dp(10), Ui.dp(6));
                badge.setBackground(Ui.round(Ui.alpha(Ui.ACCENT, 0.14f), 100));
                LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                bl.rightMargin = Ui.dp(12);
                row.addView(badge, bl);
            }
            LinearLayout col = new LinearLayout(m);
            col.setOrientation(LinearLayout.VERTICAL);
            TextView tv = Ui.text(m, title, 15, Ui.semibold, Ui.text());
            col.addView(tv, Widgets.MW);
            if (!sub.isEmpty()) {
                TextView sv = Ui.text(m, sub, 13, Ui.regular, Ui.text2());
                LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                sl.topMargin = Ui.dp(2);
                col.addView(sv, sl);
            }
            row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            if (!evUrl.isEmpty()) {
                row.addView(new Icons.IconView(m, Icons.CHEVRON, 15, Ui.text3()), new LinearLayout.LayoutParams(Ui.dp(18), Ui.dp(18)));
                row.setOnClickListener(x -> {
                    try {
                        android.content.Intent intent = new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(evUrl));
                        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                        m.startActivity(intent);
                    } catch (Exception ignored) {}
                });
            }
        }

        private void buildArtistWide() {
            MainActivity m = main;
            int W = Ui.screenW - m.sideInset() - m.contentInsetPx();
            int colW = (int) Math.min(W * 0.36f, Math.min(Ui.dp(400), Ui.screenH * 0.55f));
            LinearLayout split = new LinearLayout(m);
            split.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout left = addArtistColumn(m, colW);
            split.addView(left, new LinearLayout.LayoutParams(colW + Ui.dp(28), ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout right = new LinearLayout(m);
            right.setOrientation(LinearLayout.VERTICAL);
            split.addView(right, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            content.addView(split, Widgets.MW);
            // every section below lands in the right-hand column
            slotHost = right;
            topSlot = slot();
            topSlot.addView(Widgets.section(m, m.getString(R.string.popular_songs)));
            list = slot();
            list.addView(Widgets.spinner(m, 120));
            initArtistDiscog();
            loadArtistEvents(slot());
            loadArtistTracks();
        }

        private LinearLayout addArtistColumn(MainActivity m, int colW) {
            LinearLayout left = new LinearLayout(m);
            left.setOrientation(LinearLayout.VERTICAL);
            left.setPadding(Ui.dp(20), Ui.dp(8), Ui.dp(8), 0);
            FrameLayout card = new FrameLayout(m);
            Img.ArtView photo = new Img.ArtView(m, 24);
            photo.placeholderIcon = Icons.ARTIST;
            photo.setUrl(Spotify.image(item.raw, 640));
            card.addView(photo, new FrameLayout.LayoutParams(colW, colW));
            card.setElevation(Ui.dpf(4));
            card.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View v, android.graphics.Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), Ui.dpf(24)); }
            });
            left.addView(card, new LinearLayout.LayoutParams(colW, colW));
            TextView name = Ui.text(m, item.title, 30, Ui.heavy, Ui.text());
            name.setSingleLine(false);
            name.setMaxLines(3);
            name.setPadding(Ui.dp(4), Ui.dp(18), 0, Ui.dp(14));
            left.addView(name, new LinearLayout.LayoutParams(colW, ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout btns = new LinearLayout(m);
            btns.addView(pillButton(m, Icons.PLAY_SMALL, m.getString(R.string.play), true, v -> playAt(0, false)), new LinearLayout.LayoutParams(0, Ui.dp(46), 1f));
            btns.addView(new View(m), new LinearLayout.LayoutParams(Ui.dp(10), 1));
            btns.addView(pillButton(m, Icons.SHUFFLE, m.getString(R.string.shuffle), false, v -> playAt(0, true)), new LinearLayout.LayoutParams(0, Ui.dp(46), 1f));
            left.addView(btns, new LinearLayout.LayoutParams(colW, Ui.dp(46)));
            LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(colW, Ui.dp(44));
            fl.topMargin = Ui.dp(10);
            left.addView(makeFollowButton(m), fl);
            return left;
        }

        private void renderSpotifyHero(Widgets.Item latest, boolean isSingle) {
            if (spHeroSlot == null) return;
            spHeroSlot.removeAllViews();
            ArtistView.Callbacks acb = new ArtistView.Callbacks();
            acb.showStar = true;
            acb.starActive = following;
            acb.onPlay = () -> playAt(0, false);
            acb.onShuffle = () -> playAt(0, true);
            acb.onStar = this::toggleFollow;
            acb.onOpenItem = main::openItem;
            String heroImg = Widgets.nonEmpty(Spotify.image(item.raw, 640), item.image);
            spHeroSlot.addView(ArtistView.buildHero(main, item.title, heroImg, item.subtitle, latest, isSingle, acb), Widgets.MW);
        }

        private void buildArtist() {
            MainActivity m = main;
            spHeroSlot = slot();
            spLatestShown = null;
            renderSpotifyHero(null, false);
            Spotify.isFollowingArtist(item.id, f -> {
                following = f != null && f;
                syncFollowUi();
            });

            topSlot = slot();
            list = slot();
            list.addView(Widgets.spinner(m, 120));
            initArtistDiscog();
            // Artist info chips (followers + genres from already-fetched item.raw — 0 extra API calls!)
            List<String> infoChips = new ArrayList<>();
            if (item.raw != null) {
                JSONObject fol = item.raw.optJSONObject("followers");
                long fc = fol == null ? 0 : fol.optLong("total", 0);
                if (fc > 0) infoChips.add(m.getString(R.string.followers_count, String.format(java.util.Locale.getDefault(), "%,d", fc)));
                JSONArray genres = item.raw.optJSONArray("genres");
                if (genres != null) {
                    for (int i = 0; i < Math.min(4, genres.length()); i++) {
                        String g = genres.optString(i, "");
                        if (!g.isEmpty()) infoChips.add(g);
                    }
                }
            }
            if (!infoChips.isEmpty()) ArtistView.addInfoSection(m, slot(), infoChips, null);
            loadArtistEvents(slot());
            loadArtistTracks();
        }

        private void addPlayButton(MainActivity m, FrameLayout hero, int W, int H) {
            FrameLayout play = new FrameLayout(m);
            play.setBackground(Ui.eStyle ? new Expressive.Fill(1f, 20f, 28f) : Ui.round(Ui.ACCENT, 100));
            play.setElevation(Ui.dpf(6));
            play.addView(new Icons.IconView(m, Icons.PLAY_SMALL, 24, 0xFFFFFFFF), new FrameLayout.LayoutParams(Ui.dp(56), Ui.dp(56)));
            FrameLayout.LayoutParams pl = new FrameLayout.LayoutParams(Ui.dp(56), Ui.dp(56), Gravity.BOTTOM | Gravity.END);
            pl.setMargins(0, 0, Ui.dp(20), Ui.dp(20));
            hero.addView(play, pl);
            play.setOnClickListener(v -> playAt(0, false));
            Ui.press(play, 0.9f);
            content.addView(hero, new LinearLayout.LayoutParams(W, H));
        }

        /** Sets up the 4 horizontal 9.5.7 release slots (album / single / appears_on / compilation) and starts loading. */
        private void initArtistDiscog() {
            final int gen = ++discogGen;
            synchronized (discogLock) {
                discogBuckets.clear();
                for (int i = 0; i < 4; i++) discogBuckets.add(new LinkedHashMap<>());
                discogLooks.clear();
            }
            discogSlots = new LinearLayout[]{slot(), slot(), slot(), slot()};
            discogRails = new ReleaseRail[4];
            discogStatusSlot = slot();
            discogStatusSlot.addView(Widgets.spinner(main, 64));
            loadAllArtistGroups(gen);
        }

        private void loadArtistTracks() {
            final int gen = discogGen;
            Spotify.IO.execute(() -> {
                // /artists/{id}/top-tracks was removed in Spotify's Feb 2026 dev-mode update -> go straight to 1 cached search!
                findArtistTracks(gen);
            });
        }

        private void findArtistTracks(int gen) {
            JSONArray trArr = new JSONArray();
            String wantId = item.id == null ? "" : item.id;
            String wantName = normArtistName(item.title);
            readArtistTracks(trArr);
            // Fallback for artists whose localized/punctuation name doesn't match quoted artist:"..."
            if (trArr.length() == 0 && item.title != null && !item.title.trim().isEmpty()) {
                try {
                    String q2 = "/search?type=track&limit=10&q=" + Spotify.enc(item.title);
                    JSONObject t2 = Spotify.callCached(q2).optJSONObject("tracks");
                    JSONArray a2 = t2 == null ? null : t2.optJSONArray("items");
                    if (a2 != null) {
                        for (int i = 0; i < a2.length(); i++) {
                            JSONObject tr = a2.optJSONObject(i);
                            if (tr != null && artistMatchRank(tr.optJSONArray("artists"), wantId, wantName) > 0) trArr.put(tr);
                        }
                    }
                } catch (Exception ignored) {}
            }
            // Immediately seed release rails from these proven tracks (0 extra API calls!) so albums appear the
            // instant Popular Songs appear, even if /artists/{id}/albums or /search?type=album is 403/429!
            if (trArr.length() > 0 && mergeTracksIntoDiscog(gen, trArr, true)) {
                Spotify.MAIN.post(() -> renderDiscogBuckets(gen));
            }
            final JSONArray ft = trArr;
            Spotify.MAIN.post(() -> showTopTracks(items(ft)));
        }

        private void readArtistTracks(JSONArray trArr) {
            try {
                String wantId = item.id == null ? "" : item.id;
                String wantName = normArtistName(item.title);
                String q = "/search?type=track&limit=10&q=" + Spotify.enc("artist:\"" + item.title + "\"");
                JSONObject t = Spotify.callCached(q).optJSONObject("tracks");
                JSONArray a = t == null ? null : t.optJSONArray("items");
                if (a != null) {
                    for (int i = 0; i < a.length(); i++) {
                        JSONObject tr = a.optJSONObject(i);
                        if (tr != null && artistMatchRank(tr.optJSONArray("artists"), wantId, wantName) > 0) trArr.put(tr);
                    }
                }
            } catch (Exception ignored) {}
        }

        /** Horizontal 4-row peeking popular tracks shelf matching Photo 2. */
        private void showTopTracks(List<Widgets.Item> items) {
            list.removeAllViews();
            topSlot.removeAllViews();
            tracks.clear();
            tracks.addAll(items);
            if (items.isEmpty()) { topSlot.setVisibility(GONE); list.setVisibility(GONE); return; }
            topSlot.setVisibility(VISIBLE);
            list.setVisibility(VISIBLE);
            ArtistView.Callbacks acb = new ArtistView.Callbacks();
            acb.onPlayTrack = (l, idx) -> playAt(idx, false);
            acb.onTrackMenu = main::trackMenu;
            acb.onOpenItem = main::openItem;
            ArtistView.addPopularTracks(main, list, items, acb);
        }

        /**
         * 9.5.7 horizontal rail UI with clean per-group paced loading (now that SpotifyWeb SDK eliminates /me/player polling!):
         *   0) Instant 0-call seed from loadArtistTracks()
         *   1) Every release from GET /artists/{id}/albums, group by group and page by page (Spotify hands out 10 at a time):
         *      the first page of each group first, so all shelves fill early. "Appears on" stops at {@link #APPEARS_MAX}.
         *   2) Free-text album search (/search?type=album&q=<name>) fallback when direct endpoint is blocked
         *   3) Second page of track search (offset=10) if still sparse
         */
        private void loadAllArtistGroups(int gen) {
            // a thread of its own: a long list may have to sit out a pause, and the shared ones load everything else
            new Thread(() -> findReleases(gen), "prism-releases").start();
        }

        private void findReleases(int gen) {
            ReleaseSearch direct = new ReleaseSearch(gen);
            // Step 1: the artist's own list, to its end (revisits are served from the 30-minute cache without a request)
            if (!direct.wantId.isEmpty() && !Spotify.isRateLimited()) direct.run();

            // Step 2: Free-text album search (only when direct endpoint failed/blocked and not rate-limited)
            boolean rateLimited = searchReleases(direct.rateLimited, direct.worked, direct.wantId, direct.wantName, gen, direct.errLog);

            // Step 3: Second page of track search to catch more releases when direct album endpoint is blocked
            readMoreTracks(rateLimited, direct.worked, gen);

            final boolean partialFail = rateLimited || direct.errLog.length() > 0;
            final String errSummary = direct.errLog.length() > 0 ? direct.errLog.toString() : "empty";
            Spotify.MAIN.post(() -> finishDiscog(gen, partialFail, errSummary));
        }

        /** Reads the artist's releases group by group from the direct endpoint and remembers how that went. */
        private final class ReleaseSearch {
            final int gen;
            final String wantId = item.id == null ? "" : item.id;
            final String wantName = normArtistName(item.title);
            final String mkt = (Spotify.country != null && Spotify.country.length() == 2) ? ("&market=" + Spotify.enc(Spotify.country)) : "";
            final StringBuilder errLog = new StringBuilder();
            boolean rateLimited, worked;
            private String workingMkt = "";
            private boolean stop;
            private int waits;

            ReleaseSearch(int gen) { this.gen = gen; }

            void run() {
                int[] next = new int[RELEASE_GROUPS.length];
                next[0] = readPage(0, 0);
                next[1] = readPage(1, 0);
                if (!worked && !stop && !mkt.isEmpty()) {   // some accounts only get releases with an explicit market
                    workingMkt = mkt;
                    next[0] = readPage(0, 0);
                    next[1] = readPage(1, 0);
                }
                next[2] = readPage(2, 0);
                next[3] = readPage(3, 0);
                for (int g = 0; g < next.length; g++) {
                    while (next[g] > 0 && !(g == 3 && next[g] >= APPEARS_MAX)) next[g] = readPage(g, next[g]);
                }
            }

            /** Shows one page of a group. Returns where the next page starts, 0 when there is none. */
            private int readPage(int group, int off) {
                if (stop || gen != discogGen || !main.holds(DetailPage.this)) return 0;
                JSONObject page = fetchPage(RELEASE_GROUPS[group], off);
                JSONArray items = page == null ? null : page.optJSONArray("items");
                if (items == null || items.length() == 0) return 0;
                worked = true;
                boolean changed = mergeAlbumsIntoDiscog(gen, items, RELEASE_BUCKETS[group], wantId, wantName);
                if (changed) Spotify.MAIN.post(() -> renderDiscogBuckets(gen));
                int next = off + items.length();
                boolean more = page.has("total") ? next < page.optInt("total") : !page.isNull("next") && !page.optString("next").isEmpty();
                return more ? next : 0;
            }

            private JSONObject fetchPage(String group, int off) {
                while (true) {
                    try {
                        return Spotify.callCached("/artists/" + wantId + "/albums?include_groups=" + group + "&limit=10&offset=" + off + workingMkt);
                    } catch (Spotify.ApiError ae) {
                        if (ae.code == 429 && worked && waitForQuota()) continue;
                        if (ae.code == 429) rateLimited = true;
                        if (errLog.length() == 0) {
                            errLog.append(ae.code == 429 && !Spotify.lastRateReason.isEmpty() ? Spotify.lastRateReason : ("albums " + ae.code));
                        }
                    } catch (Exception ignored) {
                        if (errLog.length() == 0) errLog.append("albums net");
                    }
                    stop = true;
                    return null;
                }
            }

            /** Halfway through a long list Spotify may ask for a pause: sit out a short one, then go on where it stopped. */
            private boolean waitForQuota() {
                long left = Spotify.cooldownUntil - System.currentTimeMillis();
                if (left > 35_000L || ++waits > 3) return false;
                android.os.SystemClock.sleep(Math.max(1000L, left + 300L));
                return true;
            }
        }

        private boolean searchReleases(boolean rateLimited, boolean directWorked, String wantId, String wantName, int gen, StringBuilder errLog) {
            if (!rateLimited && !Spotify.isRateLimited() && !directWorked && item.title != null && !item.title.trim().isEmpty()) {
                for (int off = 0; off < 10 && !rateLimited; off += 10) {
                    try {
                        JSONObject s = Spotify.callCached("/search?type=album&limit=10&offset=" + off + "&q=" + Spotify.enc(item.title));
                        JSONObject albObj = s == null ? null : s.optJSONObject("albums");
                        JSONArray array = albObj == null ? null : albObj.optJSONArray("items");
                        if (array == null || array.length() == 0) break;
                        boolean changed = false;
                        for (int i = 0; i < array.length(); i++) {
                            JSONObject al = array.optJSONObject(i);
                            if (al == null) continue;
                            int rank = artistMatchRank(al.optJSONArray("artists"), wantId, wantName);
                            if (rank == 0) continue;
                            int bucket = classifyBucket(al, rank == 2);
                            if (putDiscog(gen, bucket, al)) changed = true;
                        }
                        if (changed) Spotify.MAIN.post(() -> renderDiscogBuckets(gen));
                        if (array.length() < 10) break;
                    } catch (Spotify.ApiError ae) {
                        if (ae.code == 429) rateLimited = true;
                        if (errLog.length() > 0) errLog.append(" · ");
                        errLog.append(ae.code == 429 && !Spotify.lastRateReason.isEmpty() ? Spotify.lastRateReason : ("search " + ae.code));
                        break;
                    } catch (Exception ignored) { break; }
                }
            }
            return rateLimited;
        }

        private void readMoreTracks(boolean rateLimited, boolean directWorked, int gen) {
            if (!rateLimited && !directWorked && discogCount(gen) < 8 && item.title != null && !item.title.trim().isEmpty()) {
                try {
                    JSONObject s = Spotify.callCached("/search?type=track&limit=10&offset=10&q=" + Spotify.enc("artist:\"" + item.title + "\""));
                    JSONObject trObj = s == null ? null : s.optJSONObject("tracks");
                    JSONArray a = trObj == null ? null : trObj.optJSONArray("items");
                    if (a != null && a.length() > 0 && mergeTracksIntoDiscog(gen, a, false)) {
                        Spotify.MAIN.post(() -> renderDiscogBuckets(gen));
                    }
                } catch (Exception ignored) {}
            }
        }

        private int discogCount(int gen) {
            synchronized (discogLock) {
                if (gen != discogGen || discogBuckets.size() < 4) return 0;
                int n = 0;
                for (LinkedHashMap<String, JSONObject> b : discogBuckets) n += b.size();
                return n;
            }
        }

        private boolean putDiscog(int gen, int bucket, JSONObject al) {
            if (al == null || bucket < 0 || bucket >= 4) return false;
            String id = al.optString("id", "");
            String uri = al.optString("uri", "");
            if (id.isEmpty() && uri.startsWith("spotify:album:")) id = uri.substring("spotify:album:".length());
            String name = al.optString("name", "").trim();
            if (id.isEmpty() || name.isEmpty()) return false;
            // Spotify lists one release several times (one per region): same name, day and number of songs. A single and
            // an album that only share their name are two releases and both stay.
            String look = name.toLowerCase(java.util.Locale.ROOT) + "|" + al.optString("release_date", "") + "|" + al.optInt("total_tracks", 0);
            synchronized (discogLock) {
                if (gen != discogGen || discogBuckets.size() < 4) return false;
                String known = discogLooks.containsKey(look) ? discogLooks.get(look) : id;
                // Avoid placing the exact same release in two different rails (prefer album/single over appears_on)
                for (int bi = 0; bi < 4; bi++) {
                    if (!discogBuckets.get(bi).containsKey(known)) continue;
                    if (bi <= bucket) return false;
                    discogBuckets.get(bi).remove(known);
                }
                discogLooks.put(look, id);
                discogBuckets.get(bucket).put(id, al);
                return true;
            }
        }

        private boolean mergeAlbumsIntoDiscog(int gen, JSONArray array, int forcedBucket, String wantId, String wantName) {
            boolean changed = false;
            for (int i = 0; i < array.length(); i++) {
                JSONObject al = array.optJSONObject(i);
                if (al == null) continue;
                int bucket = forcedBucket;
                if (bucket < 0) {
                    String grp = al.optString("album_group", "").toLowerCase(java.util.Locale.ROOT);
                    if ("album".equals(grp)) bucket = 0;
                    else if ("single".equals(grp)) bucket = 1;
                    else if ("appears_on".equals(grp)) bucket = 2;
                    else if ("compilation".equals(grp)) bucket = 3;
                    else {
                        int rank = artistMatchRank(al.optJSONArray("artists"), wantId, wantName);
                        bucket = classifyBucket(al, rank == 2);
                    }
                }
                if (putDiscog(gen, bucket, al)) changed = true;
            }
            return changed;
        }

        private boolean mergeTracksIntoDiscog(int gen, JSONArray trArr, boolean trustArtist) {
            boolean changed = false;
            String wantId = item.id == null ? "" : item.id;
            String wantName = normArtistName(item.title);
            for (int i = 0; i < trArr.length(); i++) {
                JSONObject tr = trArr.optJSONObject(i);
                if (tr == null) continue;
                JSONObject al = tr.optJSONObject("album");
                if (al == null) continue;
                JSONArray alArtists = al.optJSONArray("artists");
                int arRank = artistMatchRank(alArtists, wantId, wantName);
                int trRank = artistMatchRank(tr.optJSONArray("artists"), wantId, wantName);
                if (!trustArtist && arRank == 0 && trRank == 0) continue;
                boolean isAppears = (arRank == 2) || (arRank == 0 && trRank > 0 && alArtists != null && alArtists.length() > 0);
                int bucket = classifyBucket(al, isAppears);
                if (putDiscog(gen, bucket, al)) changed = true;
            }
            return changed;
        }

        private void renderDiscogBuckets(int gen) {
            if (gen != discogGen || discogSlots == null || discogSlots.length < 4) return;
            String[] titles = {main.getString(R.string.albums), main.getString(R.string.singles_eps),
                    main.getString(R.string.appears_on), main.getString(R.string.compilations)};
            JSONArray[] snaps = new JSONArray[4];
            int total = 0;
            synchronized (discogLock) {
                if (gen != discogGen || discogBuckets.size() < 4) return;
                for (int bi = 0; bi < 4; bi++) {
                    JSONArray a = new JSONArray();
                    for (JSONObject o : discogBuckets.get(bi).values()) a.put(o);
                    snaps[bi] = a;
                    total += a.length();
                }
            }
            if (total > 0 && discogStatusSlot != null) discogStatusSlot.removeAllViews();
            for (int bi = 0; bi < 4; bi++) {
                List<Widgets.Item> l = items(snaps[bi]);
                if (l.isEmpty()) { if (discogRails[bi] != null) discogRails[bi].clear(); continue; }
                // Newest releases first (YYYY-MM-DD lexicographical descending)
                java.util.Collections.sort(l, (a, b) -> {
                    String da = a.raw == null ? "" : a.raw.optString("release_date", "");
                    String db = b.raw == null ? "" : b.raw.optString("release_date", "");
                    return db.compareTo(da);
                });
                if (discogRails[bi] == null) discogRails[bi] = new ReleaseRail(discogSlots[bi], titles[bi]);
                discogRails[bi].show(l);
                if (bi == 0 && spLatestShown == null && !l.isEmpty()) {
                    spLatestShown = l.get(0);
                    renderSpotifyHero(spLatestShown, false);
                } else if (bi == 1 && spLatestShown == null && !l.isEmpty()) {
                    spLatestShown = l.get(0);
                    renderSpotifyHero(spLatestShown, true);
                }
            }
        }

        private void finishDiscog(int gen, boolean partialFail, String errSummary) {
            if (gen != discogGen) return;
            renderDiscogBuckets(gen);
            if (discogStatusSlot == null) return;
            discogStatusSlot.removeAllViews();
            int count = discogCount(gen);
            if (count > 0 && !partialFail) return;
            int msgRes = count > 0 ? R.string.artist_releases_partial : R.string.artist_releases_retry;
            TextView retry = Ui.text(main, main.getString(msgRes, errSummary), 13, Ui.medium, count > 0 ? Ui.ACCENT : Ui.text2());
            retry.setSingleLine(false);
            retry.setPadding(Ui.dp(20), Ui.dp(10), Ui.dp(20), Ui.dp(10));
            retry.setBackground(Widgets.ripple());
            retry.setOnClickListener(v -> {
                // Item 6 (429 protection): NEVER reset Spotify.cooldownUntil! Respect active Retry-After window.
                if (Spotify.isRateLimited()) {
                    Player.toast(R.string.rate_limited);
                    return;
                }
                if (discogStatusSlot != null) {
                    discogStatusSlot.removeAllViews();
                    discogStatusSlot.addView(Widgets.spinner(main, 64));
                }
                loadAllArtistGroups(discogGen);
                if (tracks.isEmpty()) loadArtistTracks();
            });
            discogStatusSlot.addView(retry, Widgets.MW);
        }

        private static String normArtistName(String s) {
            if (s == null) return "";
            return s.trim().toLowerCase(java.util.Locale.ROOT).replaceAll("\\s+", " ");
        }

        /** Returns 1 if primary artist matches, 2 if featured/secondary artist matches, 0 if no match. */
        private static int artistMatchRank(JSONArray artists, String wantId, String wantName) {
            if (artists == null) return 0;
            String wantCompact = wantName.replaceAll("[\\s\\p{Punct}]+", "");
            for (int i = 0; i < artists.length(); i++) {
                JSONObject ar = artists.optJSONObject(i);
                if (ar == null) continue;
                String id = ar.optString("id", "");
                String nm = normArtistName(ar.optString("name", ""));
                boolean match = (!wantId.isEmpty() && wantId.equals(id))
                        || (!wantName.isEmpty() && wantName.equals(nm))
                        || (!wantCompact.isEmpty() && wantCompact.length() >= 3 && wantCompact.equals(nm.replaceAll("[\\s\\p{Punct}]+", "")));
                if (match) return i == 0 ? 1 : 2;
            }
            return 0;
        }

        private static int classifyBucket(JSONObject al, boolean isAppearsOn) {
            if (isAppearsOn) return 2;
            String tp = al.optString("album_type", "album").toLowerCase(java.util.Locale.ROOT);
            if ("single".equals(tp)) return 1;
            if ("compilation".equals(tp)) return 3;
            return 0;
        }

        /** A shelf of releases. Cards are only made for the part that is near the screen: some artists have hundreds. */
        private final class ReleaseRail {
            private final LinearLayout slot;
            private final String title;
            private final int size = Widgets.squareDp();
            private List<Widgets.Item> items = new ArrayList<>();
            private LinearLayout row;
            private android.widget.HorizontalScrollView scroller;
            private int shown;

            ReleaseRail(LinearLayout slot, String title) { this.slot = slot; this.title = title; }

            void clear() {
                slot.removeAllViews();
                row = null;
                items = new ArrayList<>();
                shown = 0;
            }

            void show(List<Widgets.Item> now) {
                boolean first = row == null, sameStart = !first && now.size() >= shown;
                for (int i = 0; sameStart && i < shown; i++) sameStart = now.get(i).id.equals(items.get(i).id);
                boolean sameCount = now.size() == items.size();
                items = now;
                if (sameStart) {   // later pages only add older releases at the end: what is on show stays
                    if (!sameCount) {
                        slot.removeViewAt(0);
                        slot.addView(Widgets.section(main, title + "  " + now.size()), 0);
                    }
                } else {
                    int x = first ? 0 : scroller.getScrollX();
                    slot.removeAllViews();
                    slot.addView(Widgets.section(main, title + "  " + now.size()));
                    row = Widgets.rail(slot, 10);
                    scroller = (android.widget.HorizontalScrollView) row.getParent();
                    scroller.setOnScrollChangeListener((v, l, t, ol, ot) -> fill(l, false));
                    shown = 0;
                    if (x > 0) scroller.post(() -> scroller.scrollTo(x, 0));
                    fill(x, first);
                }
                int step = Ui.dp(size) + Ui.dp((Integer) row.getTag());
                row.setMinimumWidth(row.getPaddingLeft() + step * now.size() + row.getPaddingRight());
                fill(scroller.getScrollX(), first);
            }

            /** Makes the cards up to two screens past {@code x}. */
            private void fill(int x, boolean animate) {
                int step = Ui.dp(size) + Ui.dp((Integer) row.getTag());
                int want = Math.min(items.size(), (x + 3 * Math.max(Ui.dp(320), Ui.screenW)) / Math.max(1, step) + 1);
                while (shown < want) {
                    Widgets.Item x1 = items.get(shown++);
                    if (x1.type == null || x1.type.isEmpty()) x1.type = "album";
                    if ((x1.uri == null || x1.uri.isEmpty()) && x1.id != null && !x1.id.isEmpty()) x1.uri = "spotify:album:" + x1.id;
                    String date = x1.raw == null ? "" : x1.raw.optString("release_date", "");
                    x1.subtitle = date.length() >= 4 ? date.substring(0, 4) : "";
                    x1.count = -1;
                    Widgets.addToRail(row, Widgets.squareCard(main, x1, size, v -> main.openItem(x1)), Ui.dp(size), animate);
                }
            }
        }

        private void playAt(int idx, boolean shuffle) {
            if (shuffle && !tracks.isEmpty()) {
                main.shuffleList(tracks);
                return;
            }
            if (shuffle) {
                Spotify.sendPlay("PUT", "/me/player/shuffle?state=true", null, null);
                Player.shuffle = true;
            }
            String ctxUri = (item.uri != null && !item.uri.isEmpty())
                    ? item.uri
                    : ("spotify:" + (isAlbumItem() ? "album" : item.type) + ":" + item.id);
            Widgets.Item first = tracks.isEmpty() ? null : tracks.get(Math.min(idx, tracks.size() - 1));
            Player.Track preview = first == null ? null : Player.Track.from(first.raw);
            if ("artist".equals(item.type)) {
                if (!tracks.isEmpty()) main.playList(tracks, idx, null);
                else Player.playContext(ctxUri, null, null);
                return;
            }
            // Build a clean playable URI window so if Spotify rejects context_uri / offset.uri, playback seamlessly falls back to uris!
            List<String> fallbackUris = new ArrayList<>();
            int fallbackPos = 0;
            if (!tracks.isEmpty()) {
                int from = Math.max(0, idx - 15), to = Math.min(tracks.size(), idx + 50);
                for (int i = from; i < to; i++) {
                    Widgets.Item it = tracks.get(i);
                    String u = it == null ? null : it.uri;
                    if (u == null || !(u.startsWith("spotify:track:") || u.startsWith("spotify:episode:"))) continue;
                    if (i == idx) fallbackPos = fallbackUris.size();
                    fallbackUris.add(u);
                }
            }
            String offUri = (shuffle || first == null) ? null : first.uri;
            Player.playContext(ctxUri, offUri, shuffle ? null : preview, fallbackUris.isEmpty() ? null : fallbackUris, fallbackPos);
        }

        @Override void onScrolled(int y) {}

        void openMenu(android.graphics.RectF anchor) {
            List<GlassMenu.Entry> entries = new ArrayList<>();
            if ("artist".equals(item.type)) {
                entries.add(new GlassMenu.Entry(main.getString(following ? R.string.following : R.string.follow),
                        following ? Icons.HEART_FILL : Icons.HEART, following, this::toggleFollow));
            } else if ("playlist".equals(item.type)) {
                entries.add(new GlassMenu.Entry(main.getString(R.string.pl_edit), Icons.APPEARANCE, false, () -> {
                    String curDesc = item.raw == null ? "" : item.raw.optString("description", "");
                    main.editPlaylistDialog(item.id, item.title, curDesc, item.image, (newName, newDesc) -> {
                        item.title = newName;
                        title = newName;
                        if (item.raw != null) {
                            try { item.raw.put("name", newName).put("description", newDesc); } catch (Exception ignored) {}
                        }
                        main.syncHeader();
                        refreshPlaylistHeader();
                    });
                }));
                entries.add(new GlassMenu.Entry(main.getString(R.string.pl_cover_change), Icons.ALBUM, false, () ->
                        main.pickPlaylistCover(uri -> Spotify.uploadPlaylistImage(main, item.id, uri, new Spotify.Cb() {
                            @Override public void ok(JSONObject r) {
                                Player.toast(R.string.pl_cover_updated);
                                refreshPlaylistHeader();
                            }
                            @Override public void err(int c, String m) {
                                Player.toast(c == 401 || c == 403 ? R.string.pl_cover_relogin : R.string.pl_cover_failed);
                            }
                        }))));
            }
            entries.add(new GlassMenu.Entry(main.getString(R.string.open_in_spotify), Icons.LINK, false, () -> Player.openInSpotify(item.uri)));
            entries.add(new GlassMenu.Entry(main.getString(R.string.shuffle), Icons.SHUFFLE, false, () -> playAt(0, true)));
            if (!"artist".equals(item.type)) main.addQueueAllEntries(tracks, title, entries);
            if (!"artist".equals(item.type) && !tracks.isEmpty()) entries.add(new GlassMenu.Entry(main.getString(R.string.xfer_action), Icons.SHARE, false,
                    () -> PlaylistTransfer.start(main, title, new ArrayList<>(tracks))));
            GlassMenu.show(main, anchor, entries);
        }

        private void refreshPlaylistHeader() {
            Spotify.get("/playlists/" + item.id, new Spotify.Cb() {
                @Override public void ok(JSONObject o) {
                    if (o != null) {
                        item.raw = o;
                        String newImg = Spotify.image(o, 640);
                        if (newImg != null && !newImg.isEmpty()) item.image = newImg;
                    }
                    rebuild();
                }
                @Override public void err(int c, String m) { rebuild(); }
            });
        }
    }

    // ------------------------------------------------------------------ Recap (Spotify + YouTube Music + Local + Prism All)
    static final class RecapPage extends Page {
        private int sourceMode; // 0 = Spotify, 1 = YouTube Music, 2 = Local, 3 = Prism (전체 통합)
        private int periodIdx; // Non-Spotify: 0=분기별, 1=연말, 2=이번 달, 3=전체; Spotify: 0=4주, 1=6개월, 2=전체, 3=연말
        private String selectedQuarter;
        private String selectedYear;
        private String selectedSpWrappedId;
        private LinearLayout subFilterHost;
        private LinearLayout body;
        private int req;

        RecapPage(MainActivity m, boolean localFirst) {
            this(m, localFirst ? (m.isYtmSource() ? 1 : 2) : (Spotify.loggedIn() ? 0 : (m.isYtmSource() ? 1 : 2)));
        }

        RecapPage(MainActivity m, int initialMode) {
            super(m, m.getString(R.string.recap_title), true);
            this.sourceMode = Math.max(0, Math.min(3, initialMode));
            this.periodIdx = this.sourceMode == 0 ? 2 : 3;
            back = true;
            headerIcons = new int[0];
        }

        @Override void build() {
            MainActivity m = main;
            // 4-way Source switcher pills: Prism / Spotify / YT Music / Local
            LinearLayout srcRow = new LinearLayout(m);
            srcRow.setOrientation(LinearLayout.HORIZONTAL);
            srcRow.setPadding(Ui.dp(16), Ui.dp(6), Ui.dp(16), Ui.dp(8));
            srcRow.addView(segPill(m, m.getString(R.string.recap_prism), sourceMode == 3, v -> { sourceMode = 3; periodIdx = 3; selectedQuarter = null; selectedYear = null; rebuild(); }),
                    new LinearLayout.LayoutParams(0, Ui.dp(36), 1f));
            srcRow.addView(new View(m), new LinearLayout.LayoutParams(Ui.dp(5), 1));
            srcRow.addView(segPill(m, "Spotify", sourceMode == 0, v -> { sourceMode = 0; periodIdx = 2; selectedSpWrappedId = null; rebuild(); }),
                    new LinearLayout.LayoutParams(0, Ui.dp(36), 1f));
            srcRow.addView(new View(m), new LinearLayout.LayoutParams(Ui.dp(5), 1));
            srcRow.addView(segPill(m, "YT Music", sourceMode == 1, v -> { sourceMode = 1; periodIdx = 3; selectedQuarter = null; selectedYear = null; rebuild(); }),
                    new LinearLayout.LayoutParams(0, Ui.dp(36), 1f));
            srcRow.addView(new View(m), new LinearLayout.LayoutParams(Ui.dp(5), 1));
            srcRow.addView(segPill(m, m.getString(R.string.recap_local), sourceMode == 2, v -> { sourceMode = 2; periodIdx = 3; selectedQuarter = null; selectedYear = null; rebuild(); }),
                    new LinearLayout.LayoutParams(0, Ui.dp(36), 1f));
            content.addView(srcRow, Widgets.MW);
            if (sourceMode != 0) content.addView(wrappedCard(m), Widgets.MW);
            Widgets.Group history = new Widgets.Group(m, null);
            history.row(Icons.CLOCK, Ui.ACCENT, m.getString(R.string.history_title), null, true, v -> m.push(new HistoryPage(m)));
            LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(Widgets.MW);
            hl.bottomMargin = Ui.dp(12);
            content.addView(history, hl);

            String[] periods = sourceMode != 0
                    ? new String[]{m.getString(R.string.recap_quarter), m.getString(R.string.recap_yearend), m.getString(R.string.recap_month), m.getString(R.string.recap_all)}
                    : new String[]{m.getString(R.string.chart_short), m.getString(R.string.chart_medium), m.getString(R.string.chart_long), m.getString(R.string.recap_yearend)};
            periodIdx = Math.max(0, Math.min(periods.length - 1, periodIdx));
            Widgets.Chips pChips = new Widgets.Chips(m, periods, idx -> { periodIdx = idx; refreshSubFilters(); load(); });
            pChips.set(periodIdx, false);
            LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            pl.bottomMargin = Ui.dp(8);
            content.addView(pChips, pl);

            subFilterHost = new LinearLayout(m);
            subFilterHost.setOrientation(LinearLayout.VERTICAL);
            content.addView(subFilterHost, Widgets.MW);
            refreshSubFilters();

            body = new LinearLayout(m);
            body.setOrientation(LinearLayout.VERTICAL);
            content.addView(body, Widgets.MW);
            load();
        }

        /** B1A1: the year-end story (Wrapped-style) for the chosen year and service. */
        private View wrappedCard(MainActivity m) {
            final String year = selectedYear != null ? selectedYear : Recap.currentYear();
            LinearLayout card = new LinearLayout(m);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(Ui.dp(20), Ui.dp(18), Ui.dp(20), Ui.dp(18));
            android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TL_BR, new int[]{0xFF3A1C71, 0xFFD76D77, 0xFFFFAF7B});
            bg.setCornerRadius(Ui.dpf(24));
            card.setBackground(new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{bg, Widgets.ripple()}));
            card.addView(Ui.text(m, m.getString(R.string.wr_intro_title, year), 22, Ui.heavy, 0xFFFFFFFF));
            android.widget.TextView sub = Ui.text(m, m.getString(R.string.wr_open_sub), 14, Ui.medium, 0xE6FFFFFF);
            LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sl.topMargin = Ui.dp(4);
            card.addView(sub, sl);
            android.widget.TextView go = Ui.text(m, m.getString(R.string.wr_open), 14.5f, Ui.bold, 0xFF111111);
            go.setPadding(Ui.dp(16), Ui.dp(8), Ui.dp(16), Ui.dp(8));
            go.setBackground(Ui.round(0xFFFFFFFF, 100));
            LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            gl.topMargin = Ui.dp(14);
            card.addView(go, gl);
            card.setOnClickListener(v -> WrappedStory.open(m, year, activeSourceKey()));
            FrameLayout wrap = new FrameLayout(m);
            wrap.setPadding(Ui.dp(16), Ui.dp(4), Ui.dp(16), Ui.dp(12));
            wrap.addView(card, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return wrap;
        }

        private String activeSourceKey() {
            if (sourceMode == 1) return "ytm";
            if (sourceMode == 2) return "local";
            if (sourceMode == 0) return "spotify";
            return "all";
        }

        private String formatQuarterLabel(MainActivity m, String qk) {
            if (qk == null) return "";
            int qPos = qk.indexOf("-Q");
            if (qPos > 0) {
                try {
                    int qn = Integer.parseInt(qk.substring(qPos + 2));
                    return m.getString(R.string.recap_quarter_fmt, qk.substring(0, qPos), qn);
                } catch (Exception ignored) {}
            }
            return qk;
        }

        private void refreshSubFilters() {
            if (subFilterHost == null) return;
            subFilterHost.removeAllViews();
            MainActivity m = main;
            if (sourceMode == 0) return;
            String sk = activeSourceKey();
            if (periodIdx == 0) {
                List<String> qs = Recap.availableQuarters(m, sk);
                if (selectedQuarter == null || !qs.contains(selectedQuarter)) selectedQuarter = qs.get(0);
                String[] lbls = new String[qs.size()];
                for (int i = 0; i < qs.size(); i++) lbls[i] = formatQuarterLabel(m, qs.get(i));
                Widgets.Chips subChips = new Widgets.Chips(m, lbls, idx -> {
                    selectedQuarter = qs.get(idx);
                    load();
                });
                subChips.set(Math.max(0, qs.indexOf(selectedQuarter)), false);
                LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                slp.bottomMargin = Ui.dp(10);
                subFilterHost.addView(subChips, slp);
            } else if (periodIdx == 1) {
                List<String> ys = Recap.availableYears(m, sk);
                if (selectedYear == null || !ys.contains(selectedYear)) selectedYear = ys.get(0);
                String[] lbls = new String[ys.size()];
                for (int i = 0; i < ys.size(); i++) lbls[i] = m.getString(R.string.recap_year_fmt, ys.get(i));
                Widgets.Chips subChips = new Widgets.Chips(m, lbls, idx -> {
                    selectedYear = ys.get(idx);
                    load();
                });
                subChips.set(Math.max(0, ys.indexOf(selectedYear)), false);
                LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                slp.bottomMargin = Ui.dp(10);
                subFilterHost.addView(subChips, slp);
            }
        }

        private static TextView segPill(Context c, String label, boolean sel, View.OnClickListener click) {
            TextView tv = Ui.text(c, label, 12.5f, sel ? Ui.bold : Ui.medium, !sel ? Ui.text() : DetailPage.pillInk(true));
            tv.setGravity(Gravity.CENTER);
            tv.setBackground(Ui.one() ? Ui.round(DetailPage.pillFill(sel), 100) : Expressive.chip(sel));
            tv.setOnClickListener(click);
            Ui.press(tv, 0.95f);
            return tv;
        }

        private static LinearLayout rankedListCard(Context c) {
            LinearLayout card = new LinearLayout(c);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(Ui.round(Ui.card(), Ui.cardRadius()));
            card.setClipToOutline(true);
            return card;
        }

        private static LinearLayout.LayoutParams cardParams() {
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.leftMargin = clp.rightMargin = Ui.dp(16);
            return clp;
        }

        static boolean isYearEndSpotifyTitle(String name) {
            if (name == null) return false;
            String low = name.toLowerCase(Locale.US);
            return low.contains("your top songs") || low.contains("wrapped")
                    || name.contains("내 최애 곡") || name.contains("연말결산") || name.contains("연말 결산")
                    || name.contains("トップソング")
                    || (low.matches(".*20\\d\\d.*") && (low.contains("top songs") || name.contains("최애") || name.contains("인기") || name.contains("리캡")));
        }

        private static int extractYearFromTitle(String name) {
            if (name == null) return 0;
            java.util.regex.Matcher mt = java.util.regex.Pattern.compile("20(\\d\\d)").matcher(name);
            return mt.find() ? (2000 + Integer.parseInt(mt.group(1))) : 0;
        }

        static List<Widgets.Item> filterOfficialSpotifyRecapPlaylists(JSONObject plsObj) {
            List<Widgets.Item> out = new ArrayList<>();
            JSONArray array = plsObj == null ? null : plsObj.optJSONArray("items");
            if (array == null) return out;
            java.util.HashSet<String> seen = new java.util.HashSet<>();
            addIfRecap(array, seen, out);
            out.sort((a, b) -> {
                int ya = isYearEndSpotifyTitle(a.title) ? Math.max(1, extractYearFromTitle(a.title)) : 0;
                int yb = isYearEndSpotifyTitle(b.title) ? Math.max(1, extractYearFromTitle(b.title)) : 0;
                return Integer.compare(yb, ya);
            });
            return out;
        }

        private static void addIfRecap(JSONArray array, java.util.HashSet<String> seen, List<Widgets.Item> out) {
            for (int i = 0; i < array.length(); i++) {
                JSONObject json = array.optJSONObject(i);
                if (json == null) continue;
                JSONObject own = json.optJSONObject("owner");
                String oid = own != null ? own.optString("id", "") : "";
                String odn = own != null ? own.optString("display_name", "") : "";
                String name = json.optString("name", "");
                String low = name.toLowerCase(Locale.US);
                boolean bySpotify = "spotify".equalsIgnoreCase(oid) || "spotify".equalsIgnoreCase(odn);
                boolean officialTitle = low.contains("top songs") || low.contains("wrapped") || low.contains("your top")
                        || low.contains("on repeat") || low.contains("repeat rewind")
                        || low.contains("best of") || name.contains("인기곡") || name.contains("인기 곡")
                        || name.contains("최애 곡") || name.contains("최애곡")
                        || name.contains("연말결산") || name.contains("연말 결산") || name.contains("리캡")
                        || name.contains("トップソング") || name.contains("まとめ");
                if ((bySpotify && officialTitle) || isYearEndSpotifyTitle(name)) {
                    String peerId = json.optString("id");
                    if (!peerId.isEmpty() && !seen.add(peerId)) continue;
                    Widgets.Item it = new Widgets.Item();
                    it.type = "playlist";
                    it.id = peerId;
                    it.uri = json.optString("uri");
                    it.title = name;
                    it.subtitle = odn.isEmpty() ? "Spotify" : odn;
                    it.image = Spotify.image(json, 300);
                    it.raw = json;
                    out.add(it);
                }
            }
        }

        private static JSONObject fetchSpotifyPlaylistsPaged() {
            JSONObject first = null;
            try { first = Spotify.callCached("/me/playlists?limit=50"); } catch (Exception ignored) {}
            if (first == null) return null;
            try {
                String next = first.optString("next", "");
                JSONArray items = first.optJSONArray("items");
                if (next != null && !next.isEmpty() && !"null".equals(next) && items != null && items.length() >= 50) {
                    JSONObject second = Spotify.callCached("/me/playlists?limit=50&offset=50");
                    JSONArray arr2 = second == null ? null : second.optJSONArray("items");
                    if (arr2 != null && arr2.length() > 0) {
                        JSONArray merged = new JSONArray();
                        for (int i = 0; i < items.length(); i++) merged.put(items.opt(i));
                        for (int i = 0; i < arr2.length(); i++) merged.put(arr2.opt(i));
                        JSONObject copy = new JSONObject(first.toString());
                        copy.put("items", merged);
                        return copy;
                    }
                }
            } catch (Exception ignored) {}
            return first;
        }

        private static List<Widgets.Item> fetchPlaylistTracksSync(String plId) {
            if (plId == null || plId.isEmpty()) return java.util.Collections.emptyList();
            JSONObject o = null;
            try { o = Spotify.callCached("/playlists/" + Spotify.enc(plId) + "/items?limit=50"); } catch (Exception ignored) {}
            if (o == null || o.optJSONArray("items") == null || o.optJSONArray("items").length() == 0) {
                try { o = Spotify.callCached("/playlists/" + Spotify.enc(plId) + "/tracks?limit=50"); } catch (Exception ignored) {}
            }
            if (o == null) return java.util.Collections.emptyList();
            return items(o.optJSONArray("items"));
        }

        private String currentOnDevicePeriodParam() {
            if (periodIdx == 0) return selectedQuarter != null ? ("quarter:" + selectedQuarter) : "quarter";
            if (periodIdx == 1) return selectedYear != null ? ("year:" + selectedYear) : "year";
            if (periodIdx == 2) return "month";
            return "all";
        }

        private void load() {
            final int requestId = ++req;
            MainActivity m = main;
            body.removeAllViews();
            if (sourceMode == 1) {
                loadYtmRecap(m, requestId);
                return;
            }
            if (sourceMode == 2 || sourceMode == 3) {
                renderOnDeviceRecap(m, sourceMode == 3 ? "all" : "local", currentOnDevicePeriodParam());
                return;
            }

            // Spotify Recap mode
            if (!Spotify.loggedIn()) {
                connectPrompt(this, body);
                return;
            }
            loadSpotifyRecap(m, requestId);
        }

        private void loadYtmRecap(MainActivity m, int my) {
            // YouTube Music Recap: Official Recap on 이번 달 / 전체 기간, plus 분기별 / 연말 리캡 via on-device YTM history + official playlists!
            body.addView(Widgets.spinner(m, 160));
            final String p = currentOnDevicePeriodParam();
            final boolean preferHistoryPeriod = (periodIdx == 0 || periodIdx == 1);
            YouTubeMusic.fetchOfficialRecap(off -> {
                showYtmRecap(my, preferHistoryPeriod, off, m, p);
            });
            return;
        }

        private void showYtmRecap(int requestId, boolean preferHistoryPeriod, YouTubeMusic.OfficialRecap off, MainActivity m, String p) {
            if (requestId != req) return;
            body.removeAllViews();
            if (!preferHistoryPeriod && off != null && off.fromOfficial && (!off.topTracks.isEmpty() || !off.playlists.isEmpty())) {
                showOfficialRecap(off, m);
                return;
            }
            if (off != null && !off.playlists.isEmpty()) {
                body.addView(Widgets.section(m, m.getString(R.string.recap_official_playlists)));
                LinearLayout row = Widgets.rail(body, 10);
                int sz = Widgets.squareDp();
                for (Widgets.Item pl : off.playlists) {
                    Widgets.addToRail(row, Widgets.squareCard(m, pl, sz, v -> m.openItem(pl)), Ui.dp(sz));
                }
            }
            renderOnDeviceRecap(m, "ytm", p);
        }

        private void showOfficialRecap(YouTubeMusic.OfficialRecap off, MainActivity m) {
            String topAr = off.topArtists.isEmpty() ? "" : off.topArtists.get(0).title;
            body.addView(heroCard(m, off.headline(m), m.getString(R.string.recap_all), off.statSummary(m), topAr, true));
            if (!off.playlists.isEmpty()) {
                body.addView(Widgets.section(m, m.getString(R.string.recap_official_playlists)));
                LinearLayout row = Widgets.rail(body, 10);
                int sz = Widgets.squareDp();
                for (Widgets.Item pl : off.playlists) {
                    Widgets.addToRail(row, Widgets.squareCard(m, pl, sz, v -> m.openItem(pl)), Ui.dp(sz));
                }
            }
            if (!off.topArtists.isEmpty()) {
                body.addView(Widgets.section(m, m.getString(R.string.recap_top_artists)));
                LinearLayout aCard = rankedListCard(m);
                for (int i = 0; i < Math.min(15, off.topArtists.size()); i++) {
                    Widgets.Item ar = off.topArtists.get(i);
                    aCard.addView(Widgets.rankedArtistRow(m, ar, i + 1, v -> {
                        if ("ytm_artist".equals(ar.type) || (ar.uri != null && ar.uri.startsWith("ytm:browse:"))) m.openItem(ar);
                        else { m.onSearch(); m.onQuery(ar.title, true); }
                    }), Widgets.MW);
                }
                body.addView(aCard, cardParams());
            }
            if (!off.topTracks.isEmpty()) {
                body.addView(Widgets.section(m, m.getString(R.string.recap_top_tracks)));
                LinearLayout card = rankedListCard(m);
                for (int i = 0; i < Math.min(20, off.topTracks.size()); i++) {
                    final int idx = i;
                    Widgets.Item it = off.topTracks.get(i);
                    card.addView(Widgets.rankedTrackRow(m, it, i + 1,
                            v -> m.playList(off.topTracks, idx, off.headline(m)), v -> m.trackMenu(it, v)), Widgets.MW);
                }
                body.addView(card, cardParams());
            }
        }

        private void loadSpotifyRecap(MainActivity m, int my) {
            body.addView(Widgets.spinner(m, 180));
            final boolean isYearEnd = (periodIdx == 3);
            final String range = periodIdx == 0 ? "short_term" : (periodIdx == 1 ? "medium_term" : "long_term");
            Spotify.IO.execute(() -> {
                readSpotifyRecap(range, isYearEnd, my, m);
            });
        }

        private void readSpotifyRecap(String range, boolean isYearEnd, int requestId, MainActivity m) {
            JSONObject trObj = null, arObj = null;
            JSONObject plObj = fetchSpotifyPlaylistsPaged();
            final List<Widgets.Item> offPls = filterOfficialSpotifyRecapPlaylists(plObj);
            try { trObj = Spotify.callCached("/me/top/tracks?limit=20&time_range=" + range); } catch (Exception ignored) {}
            try { arObj = Spotify.callCached("/me/top/artists?limit=15&time_range=" + range); } catch (Exception ignored) {}
            final List<Widgets.Item> topT = items(trObj == null ? null : trObj.optJSONArray("items"));
            final List<Widgets.Item> topA = items(arObj == null ? null : arObj.optJSONArray("items"));

            Widgets.Item pickedWrapped = null;
            List<Widgets.Item> wrappedTracks = java.util.Collections.emptyList();
            if (isYearEnd && !offPls.isEmpty()) {
                for (Widgets.Item wpl : offPls) {
                    if (selectedSpWrappedId != null && selectedSpWrappedId.equals(wpl.id)) { pickedWrapped = wpl; break; }
                }
                if (pickedWrapped == null) {
                    for (Widgets.Item wpl : offPls) {
                        if (isYearEndSpotifyTitle(wpl.title)) { pickedWrapped = wpl; break; }
                    }
                    if (pickedWrapped == null) pickedWrapped = offPls.get(0);
                    selectedSpWrappedId = pickedWrapped.id;
                }
                wrappedTracks = fetchPlaylistTracksSync(pickedWrapped.id);
            }
            final Widgets.Item finalWrapped = pickedWrapped;
            final List<Widgets.Item> finalWrappedTracks = wrappedTracks;

            Spotify.MAIN.post(() -> {
                showSpotifyRecap(requestId, isYearEnd, offPls, finalWrapped, m, finalWrappedTracks, topT, topA);
            });
        }

        private void showSpotifyRecap(int requestId, boolean isYearEnd, List<Widgets.Item> offPls, Widgets.Item finalWrapped, MainActivity m,
                List<Widgets.Item> finalWrappedTracks, List<Widgets.Item> topT, List<Widgets.Item> topA) {
            if (requestId != req) return;
            body.removeAllViews();
            if (isYearEnd) {
                if (showYearEndRecap(offPls, finalWrapped, m, finalWrappedTracks, topT, topA)) return;
            }

            if (topT.isEmpty() && topA.isEmpty() && offPls.isEmpty()) {
                body.addView(Widgets.messageCard(m, Icons.RECAP, m.getString(R.string.recap_empty), null, null));
                return;
            }
            String topArtist = topA.isEmpty() ? "" : topA.get(0).title;
            String periodLabel = periodIdx == 0 ? m.getString(R.string.chart_short) : (periodIdx == 1 ? m.getString(R.string.chart_medium) : m.getString(R.string.chart_long));
            body.addView(heroCard(m, m.getString(R.string.recap_spotify), periodLabel, Ui.songs(m, topT.size()), topArtist, false));
            showRecapLists(offPls, m, topA, topT);
        }

        private boolean showYearEndRecap(List<Widgets.Item> offPls, Widgets.Item finalWrapped, MainActivity m,
                List<Widgets.Item> finalWrappedTracks, List<Widgets.Item> topT, List<Widgets.Item> topA) {
            addYearEndPicker(offPls, finalWrapped, m);
            List<Widgets.Item> showTracks = !finalWrappedTracks.isEmpty() ? finalWrappedTracks : topT;
            if (finalWrapped != null && !showTracks.isEmpty()) {
                String topArtist = !topA.isEmpty() ? topA.get(0).title : (showTracks.get(0).subtitle != null ? showTracks.get(0).subtitle : "");
                body.addView(heroCard(m, m.getString(R.string.recap_spotify_wrapped), finalWrapped.title,
                        Ui.songs(m, showTracks.size()), topArtist, false));
                if (!offPls.isEmpty()) {
                    body.addView(Widgets.section(m, m.getString(R.string.recap_official_playlists)));
                    LinearLayout row = Widgets.rail(body, 10);
                    int sz = Widgets.squareDp();
                    for (Widgets.Item pl : offPls) Widgets.addToRail(row, Widgets.squareCard(m, pl, sz, v -> m.openItem(pl)), Ui.dp(sz));
                }
                if (!topA.isEmpty()) {
                    body.addView(Widgets.section(m, m.getString(R.string.recap_top_artists)));
                    LinearLayout aCard = rankedListCard(m);
                    for (int i = 0; i < topA.size(); i++) {
                        Widgets.Item x = topA.get(i);
                        aCard.addView(Widgets.rankedArtistRow(m, x, i + 1, v -> m.openItem(x)), Widgets.MW);
                    }
                    body.addView(aCard, cardParams());
                }
                body.addView(Widgets.section(m, m.getString(R.string.recap_top_tracks)));
                LinearLayout card = rankedListCard(m);
                for (int i = 0; i < showTracks.size(); i++) {
                    final int idx = i;
                    card.addView(Widgets.rankedTrackRow(m, showTracks.get(i), i + 1,
                            v -> m.playList(showTracks, idx, finalWrapped.title), v -> m.trackMenu(showTracks.get(idx), v)), Widgets.MW);
                }
                body.addView(card, cardParams());
                return true;
            }
            // Fallback to Prism's recorded yearly Spotify stats if user has no saved Wrapped playlist
            Recap.Summary spYear = Recap.spotifySummary(m, "year");
            if (spYear.totalPlays > 0) {
                renderOnDeviceRecap(m, "spotify", "year");
                return true;
            }
            return false;
        }

        private void addYearEndPicker(List<Widgets.Item> offPls, Widgets.Item finalWrapped, MainActivity m) {
            if (offPls.size() > 1) {
                String[] wNames = new String[offPls.size()];
                int curIdx = 0;
                for (int i = 0; i < offPls.size(); i++) {
                    wNames[i] = offPls.get(i).title;
                    if (finalWrapped != null && finalWrapped.id.equals(offPls.get(i).id)) curIdx = i;
                }
                Widgets.Chips wChips = new Widgets.Chips(m, wNames, idx -> {
                    selectedSpWrappedId = offPls.get(idx).id;
                    load();
                });
                wChips.set(curIdx, false);
                LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                wlp.bottomMargin = Ui.dp(10);
                body.addView(wChips, wlp);
            }
        }

        private void showRecapLists(List<Widgets.Item> offPls, MainActivity m, List<Widgets.Item> topA, List<Widgets.Item> topT) {
            if (!offPls.isEmpty()) {
                body.addView(Widgets.section(m, m.getString(R.string.recap_official_playlists)));
                LinearLayout row = Widgets.rail(body, 10);
                int sz = Widgets.squareDp();
                for (Widgets.Item pl : offPls) Widgets.addToRail(row, Widgets.squareCard(m, pl, sz, v -> m.openItem(pl)), Ui.dp(sz));
            }
            if (!topA.isEmpty()) {
                body.addView(Widgets.section(m, m.getString(R.string.recap_top_artists)));
                LinearLayout aCard = rankedListCard(m);
                for (int i = 0; i < topA.size(); i++) {
                    Widgets.Item x = topA.get(i);
                    aCard.addView(Widgets.rankedArtistRow(m, x, i + 1, v -> m.openItem(x)), Widgets.MW);
                }
                body.addView(aCard, cardParams());
            }
            if (!topT.isEmpty()) {
                body.addView(Widgets.section(m, m.getString(R.string.recap_top_tracks)));
                LinearLayout card = rankedListCard(m);
                for (int i = 0; i < topT.size(); i++) {
                    final int idx = i;
                    card.addView(Widgets.rankedTrackRow(m, topT.get(i), i + 1, v -> m.playList(topT, idx, null), v -> m.trackMenu(topT.get(idx), v)), Widgets.MW);
                }
                body.addView(card, cardParams());
            }
        }

        private void renderOnDeviceRecap(MainActivity m, String sourceKey, String p) {
            boolean isYtm = "ytm".equals(sourceKey);
            boolean isSp = "spotify".equals(sourceKey);
            Recap.Summary summary = Recap.summaryForSource(m, p, sourceKey);
            if (summary.totalPlays == 0) {
                body.addView(Widgets.messageCard(m, Icons.RECAP, m.getString(R.string.recap_empty),
                        isYtm && !YouTubeMusic.signedIn(m) ? m.getString(R.string.ytm_sign_in) : null,
                        isYtm && !YouTubeMusic.signedIn(m) ? v -> YouTubeMusic.showSignInDialog(m, this::load) : null));
                return;
            }
            String statTime = summary.totalMs >= 3600_000L
                    ? m.getString(R.string.recap_hours, summary.totalMs / 3600_000f)
                    : m.getString(R.string.recap_mins, Math.max(1, (int) (summary.totalMs / 60_000L)));
            String kicker;
            if (p != null && p.startsWith("quarter")) {
                String qk = p.length() > 8 ? p.substring(8) : Recap.currentQuarterKey();
                kicker = formatQuarterLabel(m, qk);
            } else if (p != null && p.startsWith("year")) {
                String yk = p.length() > 5 ? p.substring(5) : Recap.currentYear();
                kicker = m.getString(R.string.recap_year_fmt, yk);
            } else {
                kicker = m.getString(isYtm ? R.string.recap_ytm : (isSp ? R.string.recap_spotify : ("all".equals(sourceKey) ? R.string.recap_prism : R.string.recap_local)));
            }
            String subStat = m.getString(R.string.recap_plays, summary.totalPlays)
                    + " · " + m.getString(R.string.recap_unique_stats, summary.uniqueTracks, summary.uniqueArtists);
            if (p != null && p.startsWith("year") && summary.peakMonth > 0) {
                subStat += "\n" + m.getString(R.string.recap_peak_month, summary.peakMonth);
            }
            String topAr = summary.topArtists.isEmpty() ? "" : summary.topArtists.get(0).name;
            body.addView(heroCard(m, kicker, statTime, subStat, topAr, isYtm));

            addTopArtists(summary, m, isYtm, isSp);
            if (!summary.topTracks.isEmpty()) {
                addTopTracks(m, summary, kicker);
            }
            addTopAlbums(summary, m, isYtm, isSp);
        }

        private void addTopArtists(Recap.Summary summary, MainActivity m, boolean isYtm, boolean isSp) {
            if (!summary.topArtists.isEmpty()) {
                body.addView(Widgets.section(m, m.getString(R.string.recap_top_artists)));
                LinearLayout aCard = rankedListCard(m);
                for (int i = 0; i < Math.min(15, summary.topArtists.size()); i++) {
                    Recap.Entry ar = summary.topArtists.get(i);
                    Widgets.Item item = new Widgets.Item();
                    item.type = isYtm ? "ytm_artist" : "lartist";
                    item.title = ar.name;
                    item.subtitle = m.getString(R.string.recap_plays, ar.plays);
                    item.image = ar.art;
                    aCard.addView(Widgets.rankedArtistRow(m, item, i + 1, v -> {
                        if (!isYtm && !isSp) {
                            String uri = "lartist:" + ar.name;
                            if (!LocalMusic.tracksFor(uri).isEmpty()) { m.openUri(uri, ar.name); return; }
                        }
                        m.onSearch();
                        m.onQuery(ar.name, true);
                    }), Widgets.MW);
                }
                body.addView(aCard, cardParams());
            }
        }

        private void addTopTracks(MainActivity m, Recap.Summary summary, String kicker) {
            body.addView(Widgets.section(m, m.getString(R.string.recap_top_tracks)));
            List<Widgets.Item> playItems = new ArrayList<>();
            for (Recap.Entry entry : summary.topTracks) {
                boolean entryYtm = entry.uri != null && entry.uri.startsWith("ytm:");
                boolean entrySp = (entry.uri != null && entry.uri.startsWith("spotify:")) || (entry.id != null && entry.id.startsWith("sp:"));
                Widgets.Item item = new Widgets.Item();
                item.id = entry.id;
                item.uri = entry.uri;
                item.title = entry.name;
                item.subtitle = entry.artist + " · " + m.getString(R.string.recap_plays, entry.plays);
                item.image = entry.art;
                if (entrySp) {
                    item.type = "track";
                } else {
                    Player.Track tr = new Player.Track();
                    tr.id = entry.id; tr.uri = entry.uri; tr.name = entry.name; tr.artist = entry.artist; tr.album = entry.album;
                    tr.art = entry.art; tr.artSmall = entry.art; tr.duration = entry.durationMs;
                    item.type = entryYtm ? "ytm_track" : "ltrack";
                    item.track = tr;
                }
                playItems.add(item);
            }
            LinearLayout card = rankedListCard(m);
            for (int i = 0; i < Math.min(20, playItems.size()); i++) {
                final int idx = i;
                Widgets.Item it = playItems.get(i);
                card.addView(Widgets.rankedTrackRow(m, it, i + 1, v -> m.playList(playItems, idx, kicker),
                        v -> m.trackMenu(it, v)), Widgets.MW);
            }
            body.addView(card, cardParams());
        }

        private void addTopAlbums(Recap.Summary summary, MainActivity m, boolean isYtm, boolean isSp) {
            if (!summary.topAlbums.isEmpty()) {
                body.addView(Widgets.section(m, m.getString(R.string.recap_top_albums)));
                LinearLayout row = Widgets.rail(body, 10);
                int sz = Widgets.squareDp();
                for (int i = 0; i < Math.min(10, summary.topAlbums.size()); i++) {
                    Recap.Entry al = summary.topAlbums.get(i);
                    Widgets.Item item = new Widgets.Item();
                    item.type = "album";
                    item.title = al.name;
                    item.subtitle = al.artist + " · " + m.getString(R.string.recap_plays, al.plays);
                    item.image = al.art;
                    Widgets.addToRail(row, Widgets.squareCard(m, item, sz, v -> {
                        if (!isYtm && !isSp) {
                            for (Widgets.Item g : localGroups(true)) {
                                if (al.name != null && al.name.equalsIgnoreCase(g.title)) { m.openItem(g); return; }
                            }
                        }
                        m.onSearch();
                        m.onQuery(al.name, true);
                    }), Ui.dp(sz));
                }
            }
        }

        private static View heroCard(Context c, String kicker, String bigStat, String subStat, String topArtist, boolean ytmTheme) {
            final int accent = ytmTheme ? Ui.resolveAccent(c, Ui.accentKey(MainActivity.prefs(c), "ytm")) : Ui.ACCENT;
            LinearLayout box = new HeroBox(c, accent);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(Ui.dp(20), Ui.dp(18), Ui.dp(20), Ui.dp(18));
            box.setElevation(Ui.dpf(Ui.dark ? 0f : 1.5f));
            box.addView(Ui.text(c, kicker, 12.5f, Ui.semibold, accent), Widgets.MW);
            TextView big = Ui.text(c, bigStat, 25f, Ui.heavy, Ui.text());
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bl.topMargin = Ui.dp(4);
            box.addView(big, bl);
            String line2 = topArtist != null && !topArtist.isEmpty() ? (subStat + " · #1 " + topArtist) : subStat;
            TextView sub = Ui.text(c, line2, 13.5f, Ui.medium, Ui.text2());
            LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sl.topMargin = Ui.dp(6);
            box.addView(sub, sl);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(Ui.dp(16), Ui.dp(4), Ui.dp(16), Ui.dp(8));
            box.setLayoutParams(lp);
            return box;
        }

        private static final class HeroBox extends LinearLayout {
            private final float radDp = Ui.gStyle ? 24f : 20f;
            private final int accent;
            private final RectF r = new RectF();
            private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint st = new Paint(Paint.ANTI_ALIAS_FLAG);
            private LinearGradient washGrad;
            private int washW, washH, washAccent;
            HeroBox(Context c, int accent) { super(c); this.accent = accent; setWillNotDraw(false); st.setStyle(Paint.Style.STROKE); }
            @Override protected void onDraw(Canvas cv) {
                float w = getWidth(), h = getHeight();
                if (w <= 0 || h <= 0) return;
                r.set(0, 0, w, h);
                float rad = Ui.dpf(radDp);
                p.setShader(null);
                p.setColor(Ui.card());
                cv.drawRoundRect(r, rad, rad, p);
                // Subtle accent surface wash (cached shader for 0 per-frame allocations)
                int wi = Math.round(w), hi = Math.round(h);
                if (washGrad == null || washW != wi || washH != hi || washAccent != accent) {
                    washW = wi; washH = hi; washAccent = accent;
                    washGrad = new LinearGradient(0, 0, w * 0.85f, h,
                            new int[]{Ui.alpha(accent, Ui.dark ? 0.24f : 0.12f), Ui.alpha(accent, Ui.dark ? 0.06f : 0.02f)},
                            null, Shader.TileMode.CLAMP);
                }
                p.setShader(washGrad);
                cv.drawRoundRect(r, rad, rad, p);
                p.setShader(null);
                st.setStrokeWidth(Math.max(1f, Ui.dpf(0.95f)));
                st.setColor(Ui.dark ? 0x2EFFFFFF : 0x1A000000);
                float half = st.getStrokeWidth() * 0.5f;
                r.inset(half, half);
                cv.drawRoundRect(r, Math.max(0f, rad - half), Math.max(0f, rad - half), st);
            }
        }
    }

    // ------------------------------------------------------------------ Search
    static final class SearchPage extends Page {
        private static final String PREF_HISTORY = "search_history_v1";
        private LinearLayout suggestSlot;
        private LinearLayout mine, results, byLyrics;
        private String pending = "";
        private volatile int req;
        private int sugReq;
        private final Runnable run = this::doSearch;
        private final Runnable runSug = this::doSuggestions;

        SearchPage(MainActivity m) {
            super(m, m.getString(R.string.search), true);
            headerIcons = new int[0];
        }

        @Override void build() {
            suggestSlot = slot();
            mine = slot();
            results = slot();
            byLyrics = slot();
            showBrowse();
        }

        private List<String> getHistory() {
            String raw = MainActivity.prefs(main).getString(PREF_HISTORY, "");
            List<String> out = new ArrayList<>();
            if (!raw.isEmpty()) {
                for (String s : raw.split("\n")) {
                    String t = s.trim();
                    if (!t.isEmpty() && !out.contains(t)) out.add(t);
                }
            }
            return out;
        }

        private void pushHistory(String q) {
            if (q == null || q.trim().isEmpty()) return;
            String clean = q.trim().replace("\n", " ");
            List<String> h = getHistory();
            h.remove(clean);
            h.add(0, clean);
            while (h.size() > 10) h.remove(h.size() - 1);
            MainActivity.prefs(main).edit().putString(PREF_HISTORY, String.join("\n", h)).apply();
        }

        private void showBrowse() {
            MainActivity m = main;
            suggestSlot.removeAllViews();
            results.removeAllViews();
            byLyrics.removeAllViews();
            mine.removeAllViews();
            List<String> hist = getHistory();
            if (!hist.isEmpty()) {
                addRecentSearches(m, hist);
            }
            results.addView(Widgets.section(m, m.getString(R.string.browse_genres)));
            String[] g = m.getResources().getStringArray(R.array.genres);
            int[][] cols = {{0xFFFF375F, 0xFFFF9F0A}, {0xFF5E5CE6, 0xFFBF5AF2}, {0xFF30B0C7, 0xFF32D74B}, {0xFFFF9F0A, 0xFFFFD60A},
                    {0xFF0A84FF, 0xFF64D2FF}, {0xFFBF5AF2, 0xFFFF375F}, {0xFF8E8E93, 0xFF3A3A3C}, {0xFF34C759, 0xFF30D158},
                    {0xFFAC8E68, 0xFF5E4B3C}, {0xFF1C1C1E, 0xFF5E5CE6}, {0xFFFF6482, 0xFFFFB3C1}, {0xFF00C7BE, 0xFF0A84FF}};
            int avail = Widgets.contentW(m) - 2 * genreSide();
            int gcols = Math.max(2, Math.min(Ui.desktopUi ? 6 : 4, avail / Ui.dp(Ui.desktopUi ? 195 : 200)));
            int colW = (avail - Ui.dp(12) * (gcols - 1)) / gcols;
            LinearLayout grid = null;
            addGenreCard(g, gcols, grid, m, cols, colW);
        }

        private static int genreSide() { return Ui.dp(Ui.one() ? 24 : 16); }   // under its title

        private void addRecentSearches(MainActivity m, List<String> hist) {
            LinearLayout hRow = new LinearLayout(m);
            hRow.setOrientation(LinearLayout.HORIZONTAL);
            hRow.setGravity(Gravity.CENTER_VERTICAL);
            TextView sec = Widgets.section(m, m.getString(R.string.search_recent));
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            slp.setMargins(Ui.dp(Ui.one() ? 24 : 18), Ui.dp(20), Ui.dp(8), Ui.dp(10));
            hRow.addView(sec, slp);
            TextView clr = Ui.text(m, m.getString(R.string.search_clear), 13, Ui.semibold, Ui.one() ? One.second() : Ui.ACCENT);
            clr.setPadding(Ui.dp(16), Ui.dp(18), Ui.dp(Ui.one() ? 24 : 18), Ui.dp(8));
            clr.setOnClickListener(v -> { MainActivity.prefs(m).edit().remove(PREF_HISTORY).apply(); showBrowse(); });
            hRow.addView(clr);
            results.addView(hRow, Widgets.MW);
            LinearLayout chipRail = Widgets.rail(results, 8);
            for (String term : hist) {
                TextView chip = Ui.text(m, term, 13.5f, Ui.medium, Ui.text());
                chip.setPadding(Ui.dp(14), Ui.dp(8), Ui.dp(14), Ui.dp(8));
                chip.setBackground(Expressive.chip(false));
                chip.setOnClickListener(v -> pickSuggestion(term));
                Ui.press(chip, 0.95f);
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                clp.rightMargin = Ui.dp(8);
                chipRail.addView(chip, clp);
            }
        }

        private void addGenreCard(String[] g, int gcols, LinearLayout grid, MainActivity m, int[][] cols, int colW) {
            for (int i = 1; i < g.length; i++) {
                if ((i - 1) % gcols == 0) {
                    grid = new LinearLayout(m);
                    LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    gl.setMargins(genreSide(), 0, genreSide(), Ui.dp(12));
                    results.addView(grid, gl);
                }
                final String label = g[i];
                final String query = ExplorePage.QUERIES[i];
                TextView tile = Ui.text(m, label, 17, Ui.bold, 0xFFFFFFFF);
                tile.setGravity(Gravity.BOTTOM | Gravity.START);
                tile.setPadding(Ui.dp(14), 0, Ui.dp(14), Ui.dp(12));
                android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable.Orientation.TL_BR, new int[]{cols[i % cols.length][0], cols[i % cols.length][1]});
                gd.setCornerRadius(Ui.dpf(12));
                tile.setBackground(gd);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(colW, Ui.dp(96));
                if ((i - 1) % gcols < gcols - 1) lp.rightMargin = Ui.dp(12);
                tile.setOnClickListener(v -> pickSuggestion(query));
                Ui.press(tile, 0.96f);
                grid.addView(tile, lp);
            }
        }

        private void pickSuggestion(String q) {
            pushHistory(q);
            if (Ui.desktopUi && main.desktopToolbar != null) {
                main.desktopToolbar.setSearchText(q);
            } else {
                main.dock.field.setText(q);
                main.dock.field.setSelection(q.length());
            }
            query(q, true);
        }

        /** The text last submitted with Enter / a pick; suggestions stay closed until the text changes. */
        private String committed = null;

        void query(String q, boolean now) {
            String next = q == null ? "" : q.trim();
            // a text-change echo of what was just submitted (IME commit, setText) must not reopen suggestions
            if (!now && committed != null && committed.equals(next)) return;
            pending = next;
            removeCallbacks(run);
            removeCallbacks(runSug);
            if (pending.isEmpty()) { committed = null; req++; sugReq++; if (results != null) showBrowse(); return; }
            if (now) {
                committed = pending;
                pushHistory(pending);
                // 9.5.31: also invalidate the online suggestion request still in flight — when it came back
                // (same text) it redrew the suggestion box after Enter
                sugReq++;
                if (suggestSlot != null) suggestSlot.removeAllViews();
                post(run);
            } else {
                committed = null;
                postDelayed(runSug, 120);
                postDelayed(run, 420);
            }
        }

        /** Live recommended search terms (local library matches + recent matches + YouTube/Google Suggest API). */
        private void doSuggestions() {
            final int requestId = ++sugReq;
            final String query = pending;
            if (query.isEmpty() || suggestSlot == null) return;
            List<String> instant = new ArrayList<>();
            SearchText want = new SearchText(query);
            for (String h : getHistory()) {
                if (want.matches(h) && !instant.contains(h)) instant.add(h);
                if (instant.size() >= 3) break;
            }
            for (Player.Track t : LocalMusic.songs) {
                if (want.matches(t.name) && !instant.contains(t.name)) instant.add(t.name);
                else if (want.matches(t.artist) && !instant.contains(t.artist)) instant.add(t.artist);
                if (instant.size() >= 5) break;
            }
            renderSuggestions(instant);
            YouTubeMusic.fetchSuggestions(query, remote -> {
                if (requestId != sugReq || !query.equals(pending) || query.equals(committed)) return;
                List<String> merged = new ArrayList<>(instant);
                for (String r : remote) {
                    if (!merged.contains(r)) merged.add(r);
                    if (merged.size() >= 7) break;
                }
                renderSuggestions(merged);
            });
        }

        private void renderSuggestions(List<String> list) {
            if (suggestSlot == null) return;
            suggestSlot.removeAllViews();
            if (list == null || list.isEmpty()) return;
            MainActivity m = main;
            suggestSlot.addView(Widgets.section(m, m.getString(R.string.search_suggestions)));
            LinearLayout card = new LinearLayout(m);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(Ui.round(Ui.card(), Ui.cardRadius()));
            card.setClipToOutline(true);
            for (int i = 0; i < list.size(); i++) {
                final String term = list.get(i);
                if (i > 0) {
                    View sep = new View(m);
                    sep.setBackgroundColor(Ui.separator());
                    LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1);
                    sl.leftMargin = Ui.dp(48);
                    card.addView(sep, sl);
                }
                LinearLayout row = new LinearLayout(m);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(Ui.dp(16), Ui.dp(12), Ui.dp(16), Ui.dp(12));
                row.setBackground(Widgets.ripple());
                row.addView(new Icons.IconView(m, Icons.SEARCH, 16, Ui.text2()), new LinearLayout.LayoutParams(Ui.dp(20), Ui.dp(20)));
                TextView tv = Ui.text(m, term, 15, Ui.medium, Ui.text());
                tv.setPadding(Ui.dp(12), 0, Ui.dp(8), 0);
                row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                row.addView(new Icons.IconView(m, Icons.CHEVRON, 14, Ui.text3()), new LinearLayout.LayoutParams(Ui.dp(16), Ui.dp(16)));
                row.setOnClickListener(v -> pickSuggestion(term));
                card.addView(row, Widgets.MW);
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = lp.rightMargin = Ui.dp(16);
            suggestSlot.addView(card, lp);
        }

        private void doSearch() {
            final int requestId = ++req;
            final String query = pending;
            MainActivity m = main;
            results.removeAllViews();
            searchLyrics(m, query, requestId);
            showMyPlaylists(m, playlistSearch(m, query));
            if (m.isLocalSource()) {
                List<Widgets.Item> tr = localSearch(query);
                rail(R.string.artists, localGroupSearch(false, query));
                rail(R.string.albums, localGroupSearch(true, query));
                if (tr.isEmpty() && (results.getChildCount() > 0 || mine.getChildCount() > 0)) return;
                if (tr.isEmpty()) { results.addView(Widgets.caption(m, m.getString(R.string.no_results))); return; }
                results.addView(Widgets.section(m, m.getString(R.string.songs)));
                for (int i = 0; i < Math.min(100, tr.size()); i++) {
                    final int idx = i;
                    results.addView(Widgets.trackRow(m, tr.get(i), 0, v -> m.playList(tr, idx, null), null), Widgets.MW);
                }
                return;
            }
            if (m.isYtmSource()) {
                searchYtm(m, query, requestId);
                return;
            }
            if (m.isTidalSource()) {
                if (searchTidal(m, query, requestId)) return;
                return;
            }
            searchSpotify(m, query, requestId);
        }

        /** B1D8: the listener's own playlists come first, whatever service is chosen. */
        private void showMyPlaylists(MainActivity m, List<Widgets.Item> lists) {
            mine.removeAllViews();
            if (lists.isEmpty()) return;
            mine.addView(Widgets.section(m, m.getString(R.string.search_my_playlists)));
            LinearLayout row = Widgets.rail(mine, 10);
            for (Widgets.Item x : lists) Widgets.addToRail(row, Widgets.squareCard(m, x, 120,
                    v -> m.push("smart".equals(x.type) ? new SmartPlaylist.DetailPage(m, x.id) : new UnifiedPlaylistDetailPage(m, x.id))), Ui.dp(120));
        }

        /** B1D7: below the other results, whatever service is chosen. */
        private void searchLyrics(MainActivity m, String query, int requestId) {
            byLyrics.removeAllViews();
            List<Player.Track> library = new ArrayList<>(LocalMusic.songs);
            Spotify.IO.execute(() -> {
                List<LyricsSearch.Hit> hits = LyricsSearch.find(m, query, library, () -> requestId != req);
                if (!hits.isEmpty()) post(() -> { if (requestId == req) showLyricHits(m, hits); });
            });
        }

        private void showLyricHits(MainActivity m, List<LyricsSearch.Hit> hits) {
            if (m.isLocalSource() && localSearch(pending).isEmpty() && results.getChildCount() == 1) results.removeAllViews();   // "no results" would not be true
            byLyrics.addView(Widgets.section(m, m.getString(R.string.search_in_lyrics)));
            List<Widgets.Item> songs = new ArrayList<>();
            for (LyricsSearch.Hit h : hits) songs.add(h.item);
            for (int i = 0; i < songs.size(); i++) {
                final int idx = i;
                byLyrics.addView(Widgets.trackRow(m, songs.get(i), 0, v -> m.playList(songs, idx, null), v -> m.trackMenu(songs.get(idx), v)), Widgets.MW);
            }
        }

        private void searchYtm(MainActivity m, String q, int my) {
            results.addView(Widgets.spinner(m, 160));
            YouTubeMusic.searchAll(q, bundle -> {
                showYtmResults(my, bundle, m, q);
            });
        }

        private void showYtmResults(int requestId, YouTubeMusic.SearchBundle bundle, MainActivity m, String query) {
            if (requestId != req) return;
            results.removeAllViews();
            if (bundle != null && bundle.geoBlocked) {
                YtmVpn.RegionInfo ri = YtmVpn.cachedRegionInfo();
                results.addView(koreaIpNoticeCard(m, ri != null ? ri.country : "KR", ri != null ? ri.ip : "", this::doSearch), Widgets.MW);
            }
            if (bundle == null || bundle.isEmpty()) {
                if (bundle == null || !bundle.geoBlocked) results.addView(Widgets.caption(m, m.getString(R.string.no_results)));
                return;
            }
            if (bundle.topResult != null) {
                results.addView(Widgets.section(m, m.getString(R.string.ytm_top_result)));
                final Widgets.Item top = bundle.topResult;
                if (top.track != null) {
                    List<Widgets.Item> single = new ArrayList<>();
                    single.add(top);
                    results.addView(Widgets.trackRow(m, top, 0, v -> m.playList(single, 0, query), v -> m.trackMenu(top, v)), Widgets.MW);
                } else {
                    results.addView(entityRow(m, top), Widgets.MW);
                }
            }
            addTracksAndVideos(bundle, m, query);
            rail(R.string.playlists, bundle.playlists);
        }

        private void addTracksAndVideos(YouTubeMusic.SearchBundle bundle, MainActivity m, String query) {
            if (!bundle.tracks.isEmpty()) {
                results.addView(Widgets.section(m, m.getString(R.string.songs)));
                int showN = Math.min(15, bundle.tracks.size());
                for (int i = 0; i < showN; i++) {
                    final int idx = i;
                    Widgets.Item it = bundle.tracks.get(i);
                    results.addView(Widgets.trackRow(m, it, 0, v -> m.playList(bundle.tracks, idx, query), v -> m.trackMenu(it, v)), Widgets.MW);
                }
            }
            rail(R.string.artists, bundle.artists);
            rail(R.string.albums, bundle.albums);
            if (!bundle.videos.isEmpty()) {
                results.addView(Widgets.section(m, m.getString(R.string.ytm_videos)));
                int showV = Math.min(8, bundle.videos.size());
                for (int i = 0; i < showV; i++) {
                    final int idx = i;
                    Widgets.Item it = bundle.videos.get(i);
                    results.addView(Widgets.trackRow(m, it, 0, v -> m.playList(bundle.videos, idx, query), v -> m.trackMenu(it, v)), Widgets.MW);
                }
            }
        }

        private boolean searchTidal(MainActivity m, String query, int requestId) {
            if (!Tidal.loggedIn()) {
                results.addView(Widgets.messageCard(m, Icons.TIDAL, m.getString(R.string.tidal_client_id_help),
                        m.getString(R.string.connect_tidal), v -> m.push(new Settings.TidalAccountPage(m))));
                return true;
            }
            results.addView(Widgets.spinner(m, 160));
            Tidal.search(query, bundle -> {
                if (requestId != req) return;
                results.removeAllViews();
                if (bundle == null || bundle.isEmpty()) {
                    results.addView(Widgets.caption(m, m.getString(R.string.no_results)));
                    return;
                }
                if (bundle.topResult != null) {
                    results.addView(Widgets.section(m, m.getString(R.string.ytm_top_result)));
                    final Widgets.Item top = bundle.topResult;
                    if (top.track != null) {
                        List<Widgets.Item> single = new ArrayList<>();
                        single.add(top);
                        results.addView(Widgets.trackRow(m, top, 0, v -> m.playList(single, 0, query), v -> m.trackMenu(top, v)), Widgets.MW);
                    } else {
                        results.addView(entityRow(m, top), Widgets.MW);
                    }
                }
                if (!bundle.tracks.isEmpty()) {
                    results.addView(Widgets.section(m, m.getString(R.string.songs)));
                    for (int i = 0; i < Math.min(15, bundle.tracks.size()); i++) {
                        final int idx = i;
                        Widgets.Item it = bundle.tracks.get(i);
                        results.addView(Widgets.trackRow(m, it, 0, v -> m.playList(bundle.tracks, idx, query), v -> m.trackMenu(it, v)), Widgets.MW);
                    }
                }
                rail(R.string.artists, bundle.artists);
                rail(R.string.albums, bundle.albums);
                rail(R.string.playlists, bundle.playlists);
            });
            return false;
        }

        private void searchSpotify(MainActivity m, String query, int requestId) {
            results.addView(Widgets.spinner(m, 160));
            Spotify.get("/search?type=track,artist,album,playlist&limit=8&q=" + Spotify.enc(query), new Spotify.Cb() {
                @Override public void ok(JSONObject json) {
                    if (requestId != req) return;
                    results.removeAllViews();
                    List<Widgets.Item> tr = items(sub(json, "tracks"));
                    List<Widgets.Item> ar = items(sub(json, "artists"));
                    List<Widgets.Item> al = items(sub(json, "albums"));
                    List<Widgets.Item> pl = items(sub(json, "playlists"));
                    if (tr.isEmpty() && ar.isEmpty() && al.isEmpty() && pl.isEmpty()) {
                        results.addView(Widgets.caption(m, m.getString(R.string.no_results)));
                        return;
                    }
                    if (!tr.isEmpty()) {
                        results.addView(Widgets.section(m, m.getString(R.string.songs)));
                        for (int i = 0; i < tr.size(); i++) {
                            final int idx = i;
                            results.addView(Widgets.trackRow(m, tr.get(i), 0, v -> m.playList(tr, idx, null), v -> m.trackMenu(tr.get(idx), v)), Widgets.MW);
                        }
                    }
                    rail(R.string.artists, ar);
                    rail(R.string.albums, al);
                    rail(R.string.playlists, pl);
                }
                @Override public void err(int c, String e) {
                    if (requestId != req) return;
                    results.removeAllViews();
                    results.addView(Widgets.caption(m, m.getString(Spotify.loggedIn() ? R.string.load_failed : R.string.login_needed)));
                }
            });
        }

        private JSONArray sub(JSONObject o, String k) {
            JSONObject x = o.optJSONObject(k);
            return x == null ? null : x.optJSONArray("items");
        }

        private void rail(int title, List<Widgets.Item> l) {
            if (l.isEmpty()) return;
            results.addView(Widgets.section(main, main.getString(title)));
            LinearLayout row = Widgets.rail(results, 10);
            for (Widgets.Item x : l) Widgets.addToRail(row, Widgets.squareCard(main, x, 120, v -> main.openItem(x)), Ui.dp(120));
        }
    }

    // ------------------------------------------------------------------ TIDAL Collection List & Detail
    static final class TidalListPage extends Page {
        final String kind;

        TidalListPage(MainActivity m, String title, String kind) {
            super(m, title, true);
            this.kind = kind;
            back = true;
            headerIcons = new int[0];
        }

        @Override void build() {
            MainActivity m = main;
            if (!Tidal.loggedIn()) {
                content.addView(Widgets.messageCard(m, Icons.TIDAL, m.getString(R.string.tidal_client_id_help),
                        m.getString(R.string.connect_tidal), v -> m.push(new Settings.TidalAccountPage(m))));
                return;
            }
            LinearLayout list = slot();
            list.addView(Widgets.spinner(m, 180));
            Tidal.fetchCollection(kind, items -> {
                list.removeAllViews();
                if (items == null || items.isEmpty()) {
                    list.addView(Widgets.caption(m, m.getString(R.string.empty)));
                    return;
                }
                if ("tracks".equals(kind)) {
                    for (int i = 0; i < items.size(); i++) {
                        final int idx = i;
                        Widgets.Item it = items.get(i);
                        list.addView(Widgets.trackRow(m, it, 0, v -> m.playList(items, idx, title), v -> m.trackMenu(it, v)), Widgets.MW);
                    }
                } else {
                    for (Widgets.Item it : items) list.addView(entityRow(m, it), Widgets.MW);
                }
            });
        }
    }

    static final class TidalDetailPage extends Page implements MenuPage {
        final Widgets.Item item;

        TidalDetailPage(MainActivity m, Widgets.Item item) {
            super(m, item == null ? "TIDAL" : Widgets.nonEmpty(item.title, "TIDAL"), false);
            this.item = item;
            back = true;
            headerIcons = (item != null && "tidal_artist".equals(item.type)) ? new int[0] : DetailPanel.HEADER_ICONS;
        }

        @Override public void openMenu(RectF anchor) {
            if (detail == null || detail.songs().isEmpty()) return;
            List<GlassMenu.Entry> entries = new ArrayList<>();
            main.addQueueAllEntries(detail.songs(), title, entries);
            entries.add(new GlassMenu.Entry(main.getString(R.string.xfer_action), Icons.SHARE, false,
                    () -> PlaylistTransfer.start(main, title, detail.songs())));
            GlassMenu.show(main, anchor, entries);
        }

        @Override boolean heroTop() { return "tidal_artist".equals(type()) && ArtistView.fullBleed(main); }

        @Override void applyInsets() {
            super.applyInsets();
            if (heroTop()) content.setPadding(0, 0, main.sideInset(), main.bottomPadding());
        }

        private String type() { return item != null && item.type != null ? item.type : "tidal_album"; }

        private String kind() {
            if ("tidal_artist".equals(type())) return main.getString(R.string.artist);
            return main.getString("tidal_album".equals(type()) ? R.string.kind_album : R.string.kind_playlist);
        }

        @Override void build() {
            MainActivity m = main;
            String contextUri = item != null ? item.uri : null;
            if ("tidal_artist".equals(type())) {
                applyInsets();
                // Item 6: dedicated full-bleed Artist overhaul for TIDAL too
                LinearLayout heroSlot = slot();
                LinearLayout tracksSlot = slot();
                tracksSlot.addView(Widgets.spinner(m, 120));
                LinearLayout shelvesSlot = slot();
                Tidal.fetchDetail(type(), item != null && item.id != null ? item.id : "", d -> {
                    heroSlot.removeAllViews();
                    tracksSlot.removeAllViews();
                    shelvesSlot.removeAllViews();
                    ArtistView.Callbacks acb = new ArtistView.Callbacks();
                    acb.showStar = false;
                    acb.onPlay = () -> { if (!d.tracks.isEmpty()) m.playList(d.tracks, 0, contextUri); };
                    acb.onShuffle = () -> {
                        if (d.tracks.isEmpty()) return;
                        List<Widgets.Item> q = new ArrayList<>(d.tracks);
                        java.util.Collections.shuffle(q, new java.util.Random());
                        m.playList(q, 0, contextUri);
                    };
                    acb.onOpenItem = m::openItem;
                    acb.onPlayTrack = (list, idx) -> m.playList(list, idx, contextUri);
                    acb.onTrackMenu = m::trackMenu;
                    Widgets.Item latest = null;
                    for (List<Widgets.Item> vals : d.shelves.values()) {
                        if (vals != null && !vals.isEmpty()) { latest = vals.get(0); break; }
                    }
                    String artUrl = Widgets.nonEmpty(d.image, item == null ? "" : item.image);
                    heroSlot.addView(ArtistView.buildHero(m, Widgets.nonEmpty(d.title, title), artUrl,
                            Widgets.nonEmpty(d.subtitle, d.meta), latest, false, acb), Widgets.MW);
                    ArtistView.addPopularTracks(m, tracksSlot, d.tracks, acb);
                    showShelves(shelvesSlot, d.shelves);
                    if (d.meta != null && !d.meta.isEmpty()) ArtistView.addInfoSection(m, shelvesSlot, null, d.meta);
                });
                return;
            }
            detail = new DetailPanel(this, kind(), new DetailPanel.Host() {
                @Override public void play(List<Widgets.Item> order, int index, boolean shuffle, boolean natural) {
                    List<Widgets.Item> queue = order;
                    if (shuffle) {
                        queue = new ArrayList<>(order);
                        java.util.Collections.shuffle(queue, new java.util.Random());
                    }
                    m.playList(queue, shuffle ? 0 : index, contextUri);
                }
                @Override public void menu(Widgets.Item it, int index, View anchor) { m.trackMenu(it, anchor); }
                @Override public boolean numbered() { return "tidal_album".equals(type()); }
                @Override public String sortKey() { return listKey(item); }
                @Override public void add(View anchor) { detail.addAllToShared(); }
            });
            String art = item == null ? null : item.image;
            detail.build(title, item == null ? "" : item.subtitle, art, art);
            detail.loading();
            LinearLayout shelvesSlot = slot();
            int[] early = {0};
            Tidal.fetchDetail(type(), item != null && item.id != null ? item.id : "", d -> {
                early[0] = d.tracks.size();
                describe(d, art);
                detail.setTracks(d.tracks);
            }, d -> {
                describe(d, art);
                if (early[0] > 0 && early[0] <= d.tracks.size()) detail.append(new ArrayList<>(d.tracks.subList(early[0], d.tracks.size())));
                else if (d.tracks.isEmpty() && !d.shelves.isEmpty()) detail.clearList();
                else detail.setTracks(d.tracks);
                showShelves(shelvesSlot, d.shelves);
            });
        }

        private void describe(Tidal.DetailData d, String art) {
            detail.setTitle(d.title);
            detail.setSubtitle(Widgets.nonEmpty(d.subtitle, d.meta));
            detail.setArt(art, d.image);
        }

        private void showShelves(LinearLayout slot, Map<String, List<Widgets.Item>> shelves) {
            for (Map.Entry<String, List<Widgets.Item>> shelf : shelves.entrySet()) {
                List<Widgets.Item> shelfItems = shelf.getValue();
                if (shelfItems == null || shelfItems.isEmpty()) continue;
                slot.addView(Widgets.section(main, shelf.getKey()));
                LinearLayout rail = Widgets.rail(slot, 8);
                for (Widgets.Item x : shelfItems)
                    Widgets.addToRail(rail, Widgets.squareCard(main, x, Widgets.squareDp(), v -> main.openItem(x)), Ui.dp(Widgets.squareDp()));
            }
        }
    }
}
