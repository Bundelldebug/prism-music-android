package com.oneuibook.prism;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * B1B4: the home of music on this device, rebuilt as a cover showcase — big album covers to swipe through at the
 * top (the screen behind them takes the cover's colour; title, artist, play and shuffle under each), then short rows:
 * smart playlists, recently played, most played and artists.
 */
final class LocalHome {
    private LocalHome() {}

    static final int SHOWCASE_MAX = 8;
    static final int ROW_SONGS = 12;

    /** What the play / shuffle buttons under the middle cover do with it. */
    interface Play { void play(Widgets.Item album, boolean shuffle); }

    /**
     * B1B6: the cover showcase is the home of every service (unless {@code local_home} = classic): Spotify, YouTube Music
     * and TIDAL put their albums and playlists in it too.
     */
    static boolean showcaseOn(Context c) { return !"classic".equals(MainActivity.prefs(c).getString("local_home", "showcase")); }

    /** Play / shuffle for a streaming album or playlist: its songs are fetched first, then played like on its page. */
    static Play streamPlay(Page page) {
        return (album, shuffle) -> CardMenu.start(page.main, album, shuffle);
    }

    /** Albums and playlists (not songs, artists or videos) that can stand in the showcase. */
    static boolean showcaseable(Widgets.Item i) {
        if (i == null || i.track != null || i.image == null || i.image.isEmpty()) return false;
        String type = i.type == null ? "" : i.type, uri = i.uri == null ? "" : i.uri;
        if (type.contains("artist") || type.contains("track") || "episode".equals(type) || "video".equals(type)) return false;
        if (uri.startsWith("ytm:browse:UC") || uri.startsWith("spotify:artist:") || uri.startsWith("tidal:artist:")) return false;
        return type.contains("album") || type.contains("playlist") || uri.startsWith("ytm:browse:");
    }

    /** Up to {@link #SHOWCASE_MAX} showcaseable entries from these lists, in order, each once. */
    @SafeVarargs
    static List<Widgets.Item> pickShowcase(List<Widgets.Item>... lists) {
        List<Widgets.Item> out = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (List<Widgets.Item> l : lists) {
            if (l == null) continue;
            for (Widgets.Item i : l) {
                if (out.size() >= SHOWCASE_MAX) return out;
                String key = Widgets.nonEmpty(i == null ? null : i.uri, i == null ? "" : Widgets.nonEmpty(i.id, i.title));
                if (showcaseable(i) && seen.add(key)) out.add(i);
            }
        }
        return out;
    }

    /** A sharper copy of a service's small cover for the big showcase card. */
    static String bigArt(Widgets.Item i) {
        String u = i.image == null ? "" : i.image;
        if (i.raw != null && i.raw.optJSONArray("images") != null) {
            String sp = Spotify.image(i.raw, 640);
            if (sp != null && !sp.isEmpty()) return sp;
        }
        if (u.contains("googleusercontent.com") || u.contains("ggpht.com")) return u.replaceAll("=w\\d+-h\\d+", "=w640-h640");
        if (u.contains("resources.tidal.com")) return u.replaceAll("/\\d+x\\d+\\.jpg", "/640x640.jpg");
        return u;
    }

    static void build(Page page) {
        MainActivity m = page.main;
        LinearLayout c = page.content;
        Map<String, long[]> stats = Recap.statsById(m);
        List<Widgets.Item> albums = showcaseAlbums(stats);
        if (Ui.one()) addPlaces(m, c);
        if (!albums.isEmpty()) addShowcase(c, page, albums, null, R.string.lib_albums);
        String[] rows = rows(m);
        for (int i = 0; i < rows.length; i++) {
            addRow(m, c, rows[i], stats);
            if (i == 1 && Settings.pref(m, "home_recap", true)) c.addView(Pages.recapBanner(m, 2), Widgets.MW);
        }
        if (!Ui.one()) addLibraryLinks(m, c);
    }

    /** The covers at the top of a home; in the G style a shelf of tiles like every other. */
    static void addShowcase(LinearLayout into, Page page, List<Widgets.Item> albums, Play player, int title) {
        if (!Ui.one()) { into.addView(new Showcase(page, albums, player), Widgets.MW); return; }
        MainActivity m = page.main;
        into.addView(player == null ? sectionWithMore(m, m.getString(title), v -> m.push(new LocalGroupsPage(m, true))) : Widgets.section(m, m.getString(title)));
        LinearLayout rail = Widgets.rail(into, 8);
        for (Widgets.Item a : albums) Widgets.addToRail(rail, Widgets.squareCard(m, a, OneList.SHELF_TILE, v -> m.openItem(a)), Ui.dp(OneList.SHELF_TILE));
    }

    /** G style: the ways into the library as chips at the top. */
    private static void addPlaces(MainActivity m, LinearLayout c) {
        int[] names = {R.string.all_songs, R.string.lib_albums, R.string.lib_artists, R.string.history_title};
        List<String> words = new ArrayList<>();
        for (int n : names) words.add(m.getString(n));
        c.addView(OneList.chips(m, words, i -> {
            switch (names[i]) {
                case R.string.lib_albums: m.push(new LocalGroupsPage(m, true)); break;
                case R.string.lib_artists: m.push(new LocalGroupsPage(m, false)); break;
                case R.string.history_title: m.push(new HistoryPage(m)); break;
                default:
                    Widgets.Item all = new Widgets.Item();
                    all.title = m.getString(R.string.all_songs);
                    m.push(new Pages.LocalListPage(m, all));
            }
        }), Widgets.MW);
    }

    // ------------------------------------------------------------------ B1E2: the listener's order of the rows
    static final String PREF_ROWS = "local_home_rows";
    static final String[] ROWS = {"continue", "smart", "shared", "recent", "most", "artists"};
    static final int[] ROW_TITLES = {R.string.home_continue, R.string.smart_title, R.string.upl_title, R.string.home_recent, R.string.home_most_played, R.string.lib_artists};

    /** All rows in the chosen order; a hidden one starts with "-". The PC keeps the same text in prefs.localHomeRows. */
    static String[] rows(Context c) { return rows(MainActivity.prefs(c).getString(PREF_ROWS, "")); }

    static String[] rows(String saved) {
        List<String> known = new ArrayList<>(java.util.Arrays.asList(ROWS)), out = new ArrayList<>();
        for (String r : saved.split(",")) if (known.remove(r.startsWith("-") ? r.substring(1) : r)) out.add(r);
        out.addAll(known);   // rows of a newer version
        return out.toArray(new String[0]);
    }

    private static void addRow(MainActivity m, LinearLayout c, String row, Map<String, long[]> stats) {
        switch (row) {
            case "continue": addUnfinishedRow(m, c); break;
            case "smart": addSmartRow(m, c, stats); break;
            case "shared": Pages.addSharedPlaylists(UnifiedPlaylist.list(m), c, m); break;
            case "recent": addSongRow(m, c, R.string.home_recent, recentlyPlayed(stats)); break;
            case "most": addSongRow(m, c, R.string.home_most_played, mostPlayed(stats)); break;
            case "artists": addArtistRow(m, c, stats); break;
            default: break;   // hidden
        }
    }

    // ------------------------------------------------------------------ what goes where (pure)
    /** Albums played most lately first, then the newest ones, at most {@link #SHOWCASE_MAX}. */
    static List<Widgets.Item> showcaseAlbums(Map<String, long[]> stats) {
        Map<String, List<Player.Track>> groups = LocalMusic.group(true);
        Map<String, Long> lastPlayed = new HashMap<>(), added = new HashMap<>();
        for (Map.Entry<String, List<Player.Track>> e : groups.entrySet()) {
            long lp = 0, ad = 0;
            for (Player.Track t : e.getValue()) {
                long[] s = stats.get(t.id);
                if (s != null) lp = Math.max(lp, s[1]);
                ad = Math.max(ad, t.added);
            }
            lastPlayed.put(e.getKey(), lp);
            added.put(e.getKey(), ad);
        }
        List<String> keys = new ArrayList<>(groups.keySet());
        Collections.sort(keys, (a, b) -> {
            int c = Long.compare(lastPlayed.get(b), lastPlayed.get(a));
            return c != 0 ? c : Long.compare(added.get(b), added.get(a));
        });
        List<Widgets.Item> out = new ArrayList<>();
        for (String k : keys.subList(0, Math.min(SHOWCASE_MAX, keys.size()))) out.add(LocalMusic.group(k, groups.get(k), true));
        return out;
    }

    static List<Player.Track> recentlyPlayed(Map<String, long[]> stats) {
        List<Player.Track> l = new ArrayList<>();
        for (Player.Track t : LocalMusic.songs) { long[] s = stats.get(t.id); if (s != null && s[1] > 0) l.add(t); }
        Collections.sort(l, (a, b) -> Long.compare(stats.get(b.id)[1], stats.get(a.id)[1]));
        return l.size() > ROW_SONGS ? new ArrayList<>(l.subList(0, ROW_SONGS)) : l;
    }

    static List<Player.Track> mostPlayed(Map<String, long[]> stats) {
        List<Player.Track> l = new ArrayList<>();
        for (Player.Track t : LocalMusic.songs) { long[] s = stats.get(t.id); if (s != null && s[0] > 0) l.add(t); }
        Collections.sort(l, (a, b) -> {
            int c = Long.compare(stats.get(b.id)[0], stats.get(a.id)[0]);
            return c != 0 ? c : Long.compare(stats.get(b.id)[1], stats.get(a.id)[1]);
        });
        return l.size() > ROW_SONGS ? new ArrayList<>(l.subList(0, ROW_SONGS)) : l;
    }

    /** Artists by how much they were played, then by how many songs are here. */
    static List<Widgets.Item> artists(Map<String, long[]> stats) {
        Map<String, List<Player.Track>> groups = LocalMusic.group(false);
        Map<String, Long> plays = new LinkedHashMap<>();
        for (Map.Entry<String, List<Player.Track>> e : groups.entrySet()) {
            long p = 0;
            for (Player.Track t : e.getValue()) { long[] s = stats.get(t.id); if (s != null) p += s[0]; }
            plays.put(e.getKey(), p);
        }
        List<String> keys = new ArrayList<>(groups.keySet());
        Collections.sort(keys, (a, b) -> {
            int c = Long.compare(plays.get(b), plays.get(a));
            return c != 0 ? c : Integer.compare(groups.get(b).size(), groups.get(a).size());
        });
        List<Widgets.Item> out = new ArrayList<>();
        for (String k : keys.subList(0, Math.min(30, keys.size()))) out.add(LocalMusic.group(k, groups.get(k), false));
        return out;
    }

    // ------------------------------------------------------------------ rows
    /** B1E1: mixes and audio books left in the middle; a tap goes on there, holding offers the beginning. */
    static void addUnfinishedRow(MainActivity m, LinearLayout c) {
        List<Widgets.Item> left = LongSongs.cards(m);
        if (left.isEmpty()) return;
        View head = Widgets.section(m, m.getString(R.string.home_continue));
        c.addView(head);
        LinearLayout rail = Widgets.rail(c, 8);
        int size = Ui.dp(Widgets.squareDp());
        for (Widgets.Item it : left) {
            Runnable play = () -> m.playList(new ArrayList<>(Collections.singletonList(it)), 0, null);
            LinearLayout card = (LinearLayout) Widgets.squareCard(m, it, Widgets.squareDp(), v -> play.run());
            android.widget.ProgressBar bar = new android.widget.ProgressBar(m, null, android.R.attr.progressBarStyleHorizontal);
            bar.setMax(1000);
            bar.setProgress((int) (1000 * LongSongs.placeOf(it.track) / it.track.duration));
            android.graphics.drawable.ClipDrawable done = new android.graphics.drawable.ClipDrawable(Ui.round(0xFFFFFFFF, 4), Gravity.START, android.graphics.drawable.ClipDrawable.HORIZONTAL);
            android.graphics.drawable.LayerDrawable look = new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{Ui.round(0x80000000, 4), done});
            look.setId(0, android.R.id.background);
            look.setId(1, android.R.id.progress);
            bar.setProgressDrawable(look);
            android.widget.FrameLayout.LayoutParams bl = new android.widget.FrameLayout.LayoutParams(size - Ui.dp(20), Ui.dp(4), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            bl.bottomMargin = Ui.dp(10);
            ((ViewGroup) card.getChildAt(0)).addView(bar, bl);
            card.setOnLongClickListener(v -> {
                List<GlassMenu.Entry> e = new ArrayList<>();
                e.add(new GlassMenu.Entry(m.getString(R.string.play_from_start), Icons.PLAY_SMALL, false, () -> { LongSongs.forget(it.track); play.run(); }));
                e.add(new GlassMenu.Entry(m.getString(R.string.long_forget), Icons.CLOSE, false, () -> { LongSongs.forget(it.track); rail.removeView(card); if (rail.getChildCount() == 0) head.setVisibility(View.GONE); }));
                float[] o = Glass.abs(v);
                float half = Ui.dpf(24), x = o[0] + v.getWidth() / 2f, y = o[1] + size / 2f;
                GlassMenu.show(m, new android.graphics.RectF(x - half, y - half, x + half, y + half), e);
                return true;
            });
            Widgets.addToRail(rail, card, size);
        }
    }

    private static void addSmartRow(MainActivity m, LinearLayout c, Map<String, long[]> stats) {
        c.addView(sectionWithMore(m, m.getString(R.string.smart_title), v -> m.push(new SmartPlaylist.ListPage(m))));
        LinearLayout rail = Widgets.rail(c, 8);
        long now = System.currentTimeMillis();
        for (SmartPlaylist p : SmartPlaylist.all(m)) {
            List<Player.Track> songs = p.evaluate(LocalMusic.songs, stats, now);
            Widgets.Item it = SmartPlaylist.item(m, p, songs);
            Widgets.addToRail(rail, Widgets.squareCard(m, it, Widgets.squareDp(), v -> m.push(new SmartPlaylist.DetailPage(m, p.id))),
                    Ui.dp(Widgets.squareDp()));
        }
    }

    private static void addSongRow(MainActivity m, LinearLayout c, int title, List<Player.Track> tracks) {
        if (tracks.isEmpty()) return;
        List<Widgets.Item> items = new ArrayList<>();
        for (Player.Track t : tracks) items.add(LocalMusic.item(t));
        c.addView(Widgets.section(m, m.getString(title)));
        Widgets.trackColumns(c, items, i -> m.playList(items, i, null));
    }

    private static void addArtistRow(MainActivity m, LinearLayout c, Map<String, long[]> stats) {
        List<Widgets.Item> artists = artists(stats);
        if (artists.isEmpty()) return;
        c.addView(sectionWithMore(m, m.getString(R.string.lib_artists), v -> m.push(new LocalGroupsPage(m, false))));
        LinearLayout rail = Widgets.rail(c, 8);
        for (Widgets.Item x : artists) {
            Widgets.addToRail(rail, Widgets.squareCard(m, x, Widgets.squareDp() - 18, v -> m.openItem(x)), Ui.dp(Widgets.squareDp() - 18));
        }
    }

    private static void addLibraryLinks(MainActivity m, LinearLayout c) {
        Widgets.Group g = new Widgets.Group(m, null);
        g.row(Icons.NOTE, Ui.ACCENT, m.getString(R.string.all_songs), String.valueOf(LocalMusic.songs.size()), true, v -> {
            Widgets.Item all = new Widgets.Item();
            all.title = m.getString(R.string.all_songs);
            m.push(new Pages.LocalListPage(m, all));
        });
        g.row(Icons.ALBUM, Ui.ACCENT, m.getString(R.string.lib_albums), String.valueOf(LocalMusic.group(true).size()), true,
                v -> m.push(new LocalGroupsPage(m, true)));
        g.row(Icons.CLOCK, Ui.ACCENT, m.getString(R.string.history_title), null, true, v -> m.push(new HistoryPage(m)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Widgets.MW);
        lp.topMargin = Ui.dp(22);
        c.addView(g, lp);
    }

    /** An on-device album by disc and track number. */
    static List<Widgets.Item> albumSongs(String uri) {
        List<Player.Track> tracks = LocalMusic.tracksFor(uri);
        Collections.sort(tracks, LocalMusic.albumOrder());
        List<Widgets.Item> songs = new ArrayList<>();
        for (Player.Track t : tracks) songs.add(LocalMusic.item(t));
        return songs;
    }

    /** A section title with a "See all" link on the right. */
    static View sectionWithMore(MainActivity m, String title, View.OnClickListener more) {
        LinearLayout row = new LinearLayout(m);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = Widgets.section(m, title);
        LinearLayout.LayoutParams tl = (LinearLayout.LayoutParams) t.getLayoutParams();
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rl.setMargins(0, tl.topMargin, tl.rightMargin, tl.bottomMargin);
        tl.setMargins(tl.leftMargin, 0, 0, 0);
        row.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ((LinearLayout.LayoutParams) t.getLayoutParams()).leftMargin = tl.leftMargin;
        if (Ui.one()) {
            Icons.IconView go = new Icons.IconView(m, Icons.CHEVRON, 20, Ui.text());
            go.setContentDescription(m.getString(R.string.see_all));
            row.addView(go, new LinearLayout.LayoutParams(Ui.dp(24), Ui.dp(24)));
            row.setOnClickListener(more);
            Ui.press(row, 0.99f);
            row.setLayoutParams(rl);
            return row;
        }
        TextView link = Ui.text(m, m.getString(R.string.see_all), 14.5f, Ui.semibold, Ui.ACCENT);
        link.setPadding(Ui.dp(10), Ui.dp(6), 0, Ui.dp(6));
        link.setOnClickListener(more);
        Ui.press(link, 0.94f);
        row.addView(link);
        row.setLayoutParams(rl);
        return row;
    }

    // ================================================================== the showcase
    /**
     * Swipeable covers. The middle one is large; its neighbours peek in at the sides, smaller and dimmer. Title,
     * artist, play/shuffle and page dots under it follow the middle cover; the colour wash behind follows too.
     */
    static final class Showcase extends LinearLayout {

        private final Page page;
        private final List<Widgets.Item> albums;
        private final FrameLayout stage;
        private final Img.ArtView[] covers;
        private final int[] tints;
        private final TextView title, artist;
        private final Dots dots;
        private final Ui.Spring pos = new Ui.Spring(300f, 0.86f, 0.0005f);
        /** Null = albums on this device. */
        private final Play player;
        private int current = -1;
        private int washColor;
        private ValueAnimator washFade;

        Showcase(Page page, List<Widgets.Item> albums, Play player) {
            super(page.main);
            this.page = page;
            this.albums = albums;
            this.player = player;
            MainActivity m = page.main;
            setOrientation(VERTICAL);
            setGravity(Gravity.CENTER_HORIZONTAL);
            setClipChildren(false);
            covers = new Img.ArtView[albums.size()];
            tints = new int[albums.size()];
            stage = new FrameLayout(m) {
                @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
                    super.onLayout(changed, l, t, r, b);
                    place();
                }
            };
            stage.setClipChildren(false);
            int size = coverSize();
            for (int i = 0; i < covers.length; i++) {
                final int at = i;
                Img.ArtView v = new Img.ArtView(m, 22);
                v.placeholderIcon = Icons.ALBUM;
                v.setElevation(Ui.dpf(16));
                v.setOutlineProvider(new android.view.ViewOutlineProvider() {
                    @Override public void getOutline(View view, android.graphics.Outline o) { o.setRoundRect(0, 0, view.getWidth(), view.getHeight(), Ui.dpf(22)); }
                });
                v.onBitmap = b -> onCover(at, b);
                v.setUrl(player == null ? albums.get(i).image : bigArt(albums.get(i)));
                stage.addView(v, new FrameLayout.LayoutParams(size, size, Gravity.CENTER));
                covers[i] = v;
            }
            LayoutParams sl = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, size + Ui.dp(24));
            sl.topMargin = Ui.dp(6);
            addView(stage, sl);

            title = Ui.text(m, "", 23, Ui.bold, Ui.text());
            title.setGravity(Gravity.CENTER);
            title.setLetterSpacing(-0.02f);
            artist = Ui.text(m, "", 15.5f, Ui.medium, Ui.text2());
            artist.setGravity(Gravity.CENTER);
            LayoutParams tl = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tl.setMargins(Ui.dp(28), Ui.dp(10), Ui.dp(28), 0);
            addView(title, tl);
            LayoutParams al = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            al.setMargins(Ui.dp(28), Ui.dp(2), Ui.dp(28), 0);
            addView(artist, al);
            addView(buttons(m), buttonParams());
            dots = new Dots(m, albums.size());
            LayoutParams dl = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(18));
            dl.topMargin = Ui.dp(12);
            addView(dots, dl);
            pos.onUpdate = this::place;
            pos.onEnd = this::settled;
            showText(0, false);
        }

        int coverSize() {
            int pane = Ui.screenW - page.main.sideInset() - page.main.contentInsetPx();
            return Math.round(Math.min(pane * 0.66f, Math.min(Ui.dpf(320), Ui.screenH * 0.36f)));
        }

        int index() { return Math.max(0, Math.min(albums.size() - 1, Math.round(pos.value))); }

        private View buttons(MainActivity m) {
            LinearLayout row = new LinearLayout(m);
            row.addView(Pages.DetailPage.pillButton(m, Icons.PLAY_SMALL, m.getString(R.string.play), true, v -> play(false)),
                    new LinearLayout.LayoutParams(0, Ui.dp(46), 1f));
            row.addView(new View(m), new LinearLayout.LayoutParams(Ui.dp(12), 1));
            row.addView(Pages.DetailPage.pillButton(m, Icons.SHUFFLE, m.getString(R.string.shuffle), false, v -> play(true)),
                    new LinearLayout.LayoutParams(0, Ui.dp(46), 1f));
            return row;
        }

        private LayoutParams buttonParams() {
            int w = Math.min(coverSize() + Ui.dp(40), Ui.dp(360));
            LayoutParams lp = new LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = Ui.dp(16);
            return lp;
        }

        void play(boolean shuffle) {
            Widgets.Item album = albums.get(index());
            if (player != null) { player.play(album, shuffle); return; }
            List<Widgets.Item> songs = albumSongs(album.uri);
            if (songs.isEmpty()) return;
            Player.shuffle = shuffle;
            page.main.playList(songs, shuffle ? (int) (Math.random() * songs.size()) : 0, album.uri);
        }

        /** Positions, sizes and dims the covers for where the swipe is now. */
        void place() {
            int w = stage.getWidth();
            if (w == 0) return;
            int size = coverSize();
            float gap = size * 0.78f;
            for (int i = 0; i < covers.length; i++) {
                float d = i - pos.value;
                float ad = Math.min(Math.abs(d), 2.2f);
                float scale = 1f - 0.16f * Math.min(ad, 1f) - 0.06f * Math.max(0f, ad - 1f);
                Img.ArtView v = covers[i];
                v.setTranslationX(d * gap + Math.signum(d) * (1f - scale) * size * -0.1f);
                v.setScaleX(scale);
                v.setScaleY(scale);
                v.setAlpha(ad > 2.1f ? 0f : 1f - 0.42f * Math.min(ad, 1f));
                v.setTranslationZ(-ad * Ui.dpf(6));
                v.setVisibility(ad > 2.1f ? INVISIBLE : VISIBLE);
            }
            dots.at = pos.value;
            dots.invalidate();
            int idx = index();
            if (idx != current) showText(idx, true);
        }

        private void settled() {
            int idx = index();
            if (tints[idx] != 0) washTo(tints[idx]);
        }

        private void showText(int idx, boolean animate) {
            current = idx;
            Widgets.Item a = albums.get(idx);
            Runnable set = () -> {
                title.setText(a.title);
                artist.setText(a.subtitle == null ? "" : a.subtitle);
            };
            if (!animate) { set.run(); return; }
            title.animate().cancel();
            title.setAlpha(0.2f);
            artist.setAlpha(0.2f);
            set.run();
            title.animate().alpha(1f).setDuration(220).start();
            artist.animate().alpha(1f).setDuration(220).start();
            if (tints[idx] != 0) washTo(tints[idx]);
        }

        private void onCover(int at, Bitmap b) {
            if (b == null || Ui.eStyle) return;
            int base = DetailPanel.vivid(Img.palette(b));
            tints[at] = base;
            if (at == index()) washTo(base);
        }

        /** The colour behind the covers moves to this cover's. */
        private void washTo(int base) {
            int target = Ui.mix(base, Ui.dark ? 0xFF000000 : 0xFFFFFFFF, Ui.dark ? 0.62f : 0.74f) | 0xFF000000;
            if (target == washColor) return;
            int from = washColor == 0 ? Ui.bg() : washColor;
            if (washFade != null) washFade.cancel();
            washFade = Ui.animate(0f, 1f, 420, Ui.DECEL, va -> applyWash(Ui.mix(from, target, (float) va.getAnimatedValue()) | 0xFF000000));
        }

        /**
         * The page behind takes the colour: full under the status bar, the title and the covers, then fading into the
         * page's own background by the buttons. The header reads the same colour (the page's stage).
         */
        private void applyWash(int color) {
            washColor = color;
            if (!isLaidOut() || stage.getBottom() == 0) { post(() -> { if (washColor == color && isLaidOut()) applyWash(color); }); return; }
            int[] me = new int[2], pg = new int[2];
            getLocationInWindow(me);
            page.getLocationInWindow(pg);
            int scrolled = page.scroll.getScrollY();
            float end = me[1] - pg[1] + scrolled + stage.getBottom() + Ui.dpf(150);
            Wash w = page.getBackground() instanceof Wash ? (Wash) page.getBackground() : new Wash();
            w.set(color, Ui.bg(), end);
            page.stage = color;
            if (page.getBackground() != w) page.setBackground(w);
            page.main.onPageStage(page);
        }

        // ---------------------------------------------------------- swiping
        private float downX, downY, startPos;
        private boolean dragging;
        private VelocityTracker vt;
        /** A finger resting on the middle cover opens the menu every other card has (B1C8). */
        private final Runnable held = this::openMenu;
        private boolean holding;

        private void openMenu() {
            holding = true;
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            CardMenu.open(page.main, albums.get(index()), covers[index()]);
        }

        @Override public boolean onInterceptTouchEvent(MotionEvent e) {
            if (e.getY() > stage.getBottom()) return false;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getX(); downY = e.getY(); startPos = pos.value; dragging = false;
                    pos.halt();
                    return false;
                case MotionEvent.ACTION_MOVE:
                    float dx = e.getX() - downX, dy = e.getY() - downY;
                    int slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
                    if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.2f) {
                        dragging = true;
                        getParent().requestDisallowInterceptTouchEvent(true);
                        return true;
                    }
                    return false;
                default: return false;
            }
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (vt == null) vt = VelocityTracker.obtain();
            vt.addMovement(e);
            float gap = coverSize() * 0.78f;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getX(); downY = e.getY(); startPos = pos.value;
                    pos.halt();
                    waitForHold(downX, downY);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    if (holding) return true;
                    float dx = e.getX() - downX;
                    if (!dragging && Math.abs(dx) > ViewConfiguration.get(getContext()).getScaledTouchSlop()) {
                        removeCallbacks(held);
                        dragging = true;
                        getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    if (dragging) {
                        float p = startPos - dx / gap;
                        float max = albums.size() - 1;
                        if (p < 0) p *= 0.35f;            // rubber band at both ends
                        if (p > max) p = max + (p - max) * 0.35f;
                        pos.snap(p);
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    vt.computeCurrentVelocity(1000);
                    float v = vt.getXVelocity();
                    vt.recycle();
                    vt = null;
                    removeCallbacks(held);
                    if (!dragging && !holding && e.getActionMasked() == MotionEvent.ACTION_UP) { tap(e.getX()); return true; }
                    dragging = false;
                    float aim = pos.value - v / gap * 0.22f;
                    int to = Math.max(0, Math.min(albums.size() - 1, Math.round(aim)));
                    if (Math.abs(to - startPos) > 1 && Math.abs(v) < Ui.dpf(2400)) to = Math.round(startPos) + (int) Math.signum(to - startPos);
                    pos.velocity = -v / gap;
                    pos.to(to);
                    return true;
                }
                default: return true;
            }
        }

        private void waitForHold(float x, float y) {
            removeCallbacks(held);
            holding = false;
            if (y < stage.getBottom() && Math.abs(x - getWidth() / 2f) <= coverSize() / 2f && CardMenu.offers(albums.get(index())))
                postDelayed(held, ViewConfiguration.getLongPressTimeout());
        }

        @Override protected void onDetachedFromWindow() {
            removeCallbacks(held);
            super.onDetachedFromWindow();
        }

        /** A tap on the middle cover opens the album; on a side one, brings it to the middle. */
        private void tap(float x) {
            float mid = getWidth() / 2f, half = coverSize() / 2f;
            int idx = index();
            if (Math.abs(x - mid) <= half) page.main.openItem(albums.get(idx));
            else go(idx + (x > mid ? 1 : -1));
        }

        void go(int to) {
            to = Math.max(0, Math.min(albums.size() - 1, to));
            pos.to(to);
        }
    }

    /** The page background while the showcase is on it: the cover colour down to {@code end}, then the page colour. */
    static final class Wash extends android.graphics.drawable.Drawable {
        private final Paint p = new Paint();
        private int color, bg;
        private float end;

        void set(int color, int bg, float end) {
            this.color = color; this.bg = bg; this.end = end;
            p.setShader(new LinearGradient(0, 0, 0, end, new int[]{color, color, bg}, new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
            invalidateSelf();
        }

        @Override public void draw(Canvas c) { c.drawRect(getBounds(), p); }
        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(android.graphics.ColorFilter f) {}
        @Override public int getOpacity() { return android.graphics.PixelFormat.OPAQUE; }
    }

    /** Takes the showcase colour off a page that shows something else now. */
    static void clearWash(Page page) {
        if (!(page.getBackground() instanceof Wash)) return;
        page.stage = 0;
        page.setGrouped(page.grouped);
        page.main.onPageStage(page);
    }

    /** Page dots under the showcase; the current one stretches into a pill. */
    static final class Dots extends View {
        private final int count;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float at;

        Dots(Context c, int count) {
            super(c);
            this.count = count;
        }

        @Override protected void onDraw(Canvas c) {
            if (count < 2) return;
            float r = Ui.dpf(3.2f), gap = Ui.dpf(7), wide = Ui.dpf(18);
            float total = (count - 1) * (r * 2 + gap) + wide;
            float x = (getWidth() - total) / 2f, cy = getHeight() / 2f;
            for (int i = 0; i < count; i++) {
                float near = Math.max(0f, 1f - Math.abs(i - at));
                float w = r * 2 + (wide - r * 2) * near;
                p.setColor(Ui.mix(Ui.text3(), Ui.text(), near) | 0xFF000000);
                c.drawRoundRect(x, cy - r, x + w, cy + r, r, r, p);
                x += w + gap;
            }
        }
    }
}
