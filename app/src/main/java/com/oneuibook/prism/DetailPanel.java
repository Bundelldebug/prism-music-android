package com.oneuibook.prism;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * The album / playlist screen every source shares: large cover, centred title, artist and a one-line summary,
 * shuffle · play · add, then the songs. The whole page takes a light (or dark) wash of the cover's colour.
 */
final class DetailPanel {
    /** What differs between Spotify, YouTube Music, TIDAL, on-device music and shared playlists. */
    interface Host {
        /** Plays {@code order} from {@code index}; {@code natural} = it is the list exactly as the service has it. */
        void play(List<Widgets.Item> order, int index, boolean shuffle, boolean natural);
        /** The song's ⋮ menu; {@code index} is its place in the service's own order. */
        void menu(Widgets.Item it, int index, View anchor);
        /** Numbers instead of covers, as on an album. */
        boolean numbered();
        default int addIcon() { return Icons.PLUS; }
        default void add(View anchor) {}
        /** A small mark before the time (the service a shared playlist's song comes from), or null. */
        default View badge(Widgets.Item it) { return null; }
        /** The number shown at the left of an album's song. */
        default int number(Widgets.Item it, int index) { return index + 1; }
        /** Text of a heading to put before this song ("Disc 2"), or null; only in the natural order. */
        default String heading(int index) { return null; }
        /** True when the page has its own sort menu and has shown it. */
        default boolean showSort(RectF anchor) { return false; }
        /** How the songs are ordered, when {@link #showSort} takes care of that; else null. */
        default String sortName() { return null; }
        /** What names this list between visits, so that its order is remembered; null = not remembered. */
        default String sortKey() { return null; }
        /** Takes the songs at these places (the service's own order) out of the list; null = this list cannot be changed. */
        default java.util.function.Consumer<List<Integer>> remover() { return null; }
    }

    static final int[] HEADER_ICONS = {Icons.SEARCH, Icons.SORT, Icons.MORE};
    private static final String SORT_NONE = "none", SORT_TITLE = "title", SORT_ARTIST = "artist", SORT_LENGTH = "duration",
            SORT_ALBUM = "album", SORT_ADDED = "added";
    private static final String PREF_SORTS = "list_sorts";
    private static final int MAX_SORTS = 200;

    private static final int NEUTRAL_WASH = 0xFFF0F0F3;

    private final Page page;
    private final MainActivity main;
    private final Host host;
    private String kind;
    private final List<Widgets.Item> tracks = new ArrayList<>();
    private List<Widgets.Item> shown = tracks;
    /** What each row holds: the position of a song in {@link #shown}, or the text of a heading. */
    private final List<Object> cells = new ArrayList<>();
    private String sort = SORT_NONE, filter = "";
    /** B1D2: the same order chosen once more turns the list around. */
    private boolean reversed;

    private Img.ArtView cover;
    TextView titleView;
    private TextView subView, metaView;
    private FrameLayout searchBox;
    private EditText searchField;
    /** The cover, title and buttons: folded away while searching so only the songs are left. */
    private LinearLayout head;
    /** B1B6: 0 = cover and buttons shown, 1 = search bar open and the cover folded away. */
    private final Ui.Spring reveal = new Ui.Spring(380f, 0.8f, 0.001f);
    private int headHeight;
    private boolean searching;
    private LinearLayout listSlot;
    private TextView note;
    private RowWindow rows;
    private int accent = Ui.text2();

    DetailPanel(Page page, String kind, Host host) {
        this.page = page;
        this.main = page.main;
        this.kind = kind;
        this.host = host;
        recallSort();
    }

    // ---------------------------------------------------------------- header
    void build(String title, String subtitle, String smallArt, String bigArt) {
        head = new LinearLayout(main);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setGravity(Gravity.CENTER_HORIZONTAL);
        head.addView(buildCover(), coverParams());
        if (Ui.one()) addOneHead(title, subtitle);
        else addHead(title, subtitle);
        page.content.addView(head, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        listGone(head);
        page.content.addView(buildSearch(), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0));   // own params: its height animates
        if (Ui.one()) page.content.addView(bar = oneBar(), Widgets.MW);
        listSlot = page.slot();
        if (!Ui.gStyle && !Ui.dark) page.setStage(NEUTRAL_WASH);   // the white play button must stand out before the cover's colour is known
        setArt(smallArt, bigArt);
        syncSubVisibility();
    }

    /** G style: a smaller cover on the plain page, quiet words, and the buttons in the line over the songs. */
    private void addOneHead(String title, String subtitle) {
        head.addView(titleView = centred(title, 19, Ui.regular, Ui.text(), 2), textParams(12));
        head.addView(subView = centred(subtitle, 13, Ui.regular, Ui.text(), 1), textParams(14));
        head.addView(metaView = centred(kind, 12, Ui.regular, Ui.text2(), 1), textParams(5));
        head.addView(new View(main), new LinearLayout.LayoutParams(1, Ui.dp(32)));
    }

    private LinearLayout bar;

    private LinearLayout oneBar() {
        return OneList.bar(main, sortName(), v -> sortMenu(OneList.at(v)),
                OneList.circle(main, host.addIcon(), main.getString(R.string.upl_add_track), host::add),
                OneList.shuffle(main, () -> playAll(true)), OneList.play(main, () -> playAll(false)));
    }

    private String sortName() {
        String own = host.sortName();
        if (own != null) return own;
        switch (sort) {
            case SORT_TITLE: return main.getString(R.string.sort_title);
            case SORT_ARTIST: return main.getString(R.string.sort_artist);
            case SORT_ALBUM: return main.getString(R.string.smart_f_album);
            case SORT_LENGTH: return main.getString(R.string.sort_duration);
            case SORT_ADDED: return main.getString(R.string.sort_added);
            default: return main.getString(host.numbered() ? R.string.sort_track : R.string.sort_default);
        }
    }

    private void addHead(String title, String subtitle) {
        titleView = centred(title, 22, Ui.bold, Ui.text(), 3);
        head.addView(titleView, textParams(20));
        subView = centred(subtitle, 17, Ui.medium, Ui.text2(), 1);
        head.addView(subView, textParams(5));
        metaView = centred(kind, 12.5f, Ui.semibold, Ui.text2(), 1);
        head.addView(metaView, textParams(6));
        head.addView(buildButtons(), buttonsParams());
    }

    private View buildCover() {
        cover = new Img.ArtView(main, 12);
        cover.setElevation(Ui.one() ? 0f : Ui.dpf(14));
        cover.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), Ui.dpf(12)); }
        });
        cover.onBitmap = this::tintFrom;
        return cover;
    }

    private int paneWidth() { return Ui.screenW - main.sideInset() - main.contentInsetPx(); }

    private LinearLayout.LayoutParams coverParams() {
        int size = Math.round(Math.min(paneWidth() * (Ui.one() ? 0.6f : 0.76f), Math.min(Ui.dpf(340), Ui.screenH * 0.42f)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
        lp.topMargin = Ui.dp(14);
        return lp;
    }

    private TextView centred(String text, float size, android.graphics.Typeface face, int color, int lines) {
        TextView t = Ui.text(main, Widgets.nonEmpty(text, ""), size, face, color);
        t.setSingleLine(lines == 1);
        t.setMaxLines(lines);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    private static LinearLayout.LayoutParams textParams(int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(Ui.dp(28), Ui.dp(topDp), Ui.dp(28), 0);
        return lp;
    }

    private LinearLayout.LayoutParams buttonsParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Math.min(paneWidth(), Ui.dp(420)), Ui.dp(52));
        lp.setMargins(0, Ui.dp(20), 0, Ui.dp(14));
        return lp;
    }

    private View buildButtons() {
        LinearLayout row = new LinearLayout(main);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(24), 0, Ui.dp(24), 0);
        row.setClipToPadding(false);
        row.addView(circle(Icons.SHUFFLE, R.string.shuffle, v -> playAll(true)), new LinearLayout.LayoutParams(Ui.dp(50), Ui.dp(50)));
        LinearLayout.LayoutParams play = new LinearLayout.LayoutParams(0, Ui.dp(50), 1f);
        play.setMargins(Ui.dp(15), 0, Ui.dp(15), 0);
        row.addView(playButton(), play);
        row.addView(circle(host.addIcon(), R.string.upl_add_track, host::add), new LinearLayout.LayoutParams(Ui.dp(50), Ui.dp(50)));
        return row;
    }

    private View playButton() {
        LinearLayout b = new LinearLayout(main);
        b.setGravity(Gravity.CENTER);
        int ink = Ui.eStyle ? 0xFFFFFFFF : (Ui.dark ? 0xFF000000 : 0xFF111114);
        b.setBackground(Ui.eStyle ? new Expressive.Fill(1f, 100f, 12f) : Ui.round(0xFFFFFFFF, 100));
        b.setElevation(Ui.eStyle || Ui.dark ? 0f : Ui.dpf(1.5f));
        b.addView(new Icons.IconView(main, Icons.PLAY_SMALL, 18, ink), new LinearLayout.LayoutParams(Ui.dp(20), Ui.dp(20)));
        TextView label = Ui.text(main, main.getString(R.string.play), 16, Ui.semibold, ink);
        label.setPadding(Ui.dp(7), 0, 0, 0);
        b.addView(label);
        b.setOnClickListener(v -> playAll(false));
        Ui.press(b, 0.96f);
        return b;
    }

    private View circle(int icon, int description, View.OnClickListener click) {
        FrameLayout b = new FrameLayout(main);
        if (Ui.eStyle) b.setBackground(new Expressive.Fill(0f, 100f, 12f));
        else {
            android.graphics.drawable.GradientDrawable disc = Ui.round(Ui.dark ? 0x1FFFFFFF : 0x8CFFFFFF, 100);
            disc.setStroke(Math.max(1, Ui.dp(0.75f)), Ui.dark ? 0x24FFFFFF : 0xB3FFFFFF);
            b.setBackground(disc);
        }
        b.addView(new Icons.IconView(main, icon, 21, Ui.text()), new FrameLayout.LayoutParams(Ui.dp(26), Ui.dp(26), Gravity.CENTER));
        b.setContentDescription(main.getString(description));
        b.setOnClickListener(click);
        Ui.press(b, 0.92f);
        return b;
    }

    void setTitle(String title) { if (title != null && !title.isEmpty()) titleView.setText(title); }

    void setSubtitle(String subtitle) {
        if (subtitle != null && !subtitle.isEmpty()) subView.setText(subtitle);
        syncSubVisibility();
    }

    /** For a longer text than an artist's name, such as the rules of a smart playlist. */
    void wrapSubtitle() {
        subView.setSingleLine(false);
        subView.setMaxLines(4);
        subView.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f);
    }

    void onSubtitleClick(View.OnClickListener click) { subView.setOnClickListener(click); }

    private void syncSubVisibility() { subView.setVisibility(subView.length() == 0 ? View.GONE : View.VISIBLE); }

    /** The small cover the previous screen already had shows at once; the large one replaces it when it arrives. */
    void setArt(String small, String big) {
        String best = big == null || big.isEmpty() ? small : big;
        if (best == null || best.isEmpty() || best.equals(cover.url)) return;
        if (cover.bitmap() == null && small != null && Img.cached(small) != null) cover.setBitmap(Img.cached(small), false);
        cover.upgradeTo(best);
    }

    // ---------------------------------------------------------------- colour of the page
    private void tintFrom(Bitmap b) {
        if (b == null || Ui.gStyle) return;
        int base = vivid(Img.palette(b));
        int wash = Ui.mix(base, Ui.dark ? 0xFF000000 : 0xFFFFFFFF, Ui.dark ? 0.76f : 0.84f) | 0xFF000000;
        int from = page.stage != 0 ? page.stage : Ui.bg();
        setAccent(readable(base));
        if (from == wash) return;
        if (!page.isAttachedToWindow()) { page.setStage(wash); return; }
        ValueAnimator fade = Ui.animate(0f, 1f, 420, Ui.DECEL, a -> page.setStage(Ui.mix(from, wash, (float) a.getAnimatedValue()) | 0xFF000000));
        fade.setStartDelay(0);
    }

    /** The most colourful corner of the cover. */
    static int vivid(int[] palette) {
        int best = palette[0];
        float bestSat = -1f;
        float[] hsv = new float[3];
        for (int c : palette) {
            Color.colorToHSV(c, hsv);
            if (hsv[1] > bestSat) { bestSat = hsv[1]; best = c; }
        }
        return best;
    }

    /** The cover's hue, dark enough for the light wash or light enough for the dark one. */
    static int readable(int base) {
        float[] hsv = new float[3];
        Color.colorToHSV(base, hsv);
        boolean grey = hsv[1] < 0.12f;
        hsv[1] = grey ? hsv[1] : (Ui.dark ? 0.32f : Math.max(0.5f, Math.min(0.8f, hsv[1])));
        hsv[2] = Ui.dark ? 0.82f : 0.42f;
        return Color.HSVToColor(hsv);
    }

    private void setAccent(int color) {
        if (accent == color) return;
        accent = color;
        subView.setTextColor(color);
        metaView.setTextColor(color);
        if (rows != null) showRows();
    }

    /** 0 while the large title is in sight, 1 once it has gone under the header. */
    float titleProgress(int scrollY) {
        float folded = Ui.clamp(reveal.value, 0f, 1f);   // the small title takes over while the cover folds away
        if (titleView == null || titleView.getHeight() == 0) return folded;
        float gone = head.getTop() + titleView.getBottom() - Ui.statusInset - Ui.dpf(40);
        float scrolled = Ui.clamp((scrollY - gone) / Ui.dpf(22), 0f, 1f);
        return Math.max(scrolled, folded);
    }

    // ---------------------------------------------------------------- songs
    void loading() {
        if (rows != null && page.window == rows) page.window = null;
        rows = null;
        listSlot.removeAllViews();
        listSlot.addView(new Skeleton(main), Widgets.MW);
    }

    /** Something else in place of the songs (an error card, an empty note). */
    LinearLayout clearList() {
        // B1B6: the page kept scrolling the removed list, whose rows then read past the shorter result and crashed
        if (rows != null && page.window == rows) page.window = null;
        rows = null;
        listSlot.removeAllViews();
        return listSlot;
    }

    /** B1E5: says so when the service sent fewer songs than it counts. */
    void tellHidden(int told, int got) {
        if (note != null) page.content.removeView(note);
        if (tracks.isEmpty()) clearList();
        note = Widgets.caption(main, main.getString(R.string.ytm_hidden, told, got));
        page.content.addView(note, page.content.indexOfChild(listSlot));
    }

    void setTracks(List<Widgets.Item> list) {
        tracks.clear();
        tracks.addAll(list);
        picked.retainAll(tracks);
        syncPickBar();
        syncMeta();
        if (tracks.isEmpty()) { clearList().addView(Widgets.caption(main, main.getString(R.string.empty))); return; }
        arrange();
    }

    /** The next page of a long list arrived: the songs on screen stay where they are. */
    void append(List<Widgets.Item> more) {
        if (more == null || more.isEmpty()) return;
        if (rows == null && shown != tracks) { tracks.addAll(more); syncMeta(); arrange(); return; }
        if (rows == null) { List<Widgets.Item> all = new ArrayList<>(tracks); all.addAll(more); setTracks(all); return; }
        tracks.addAll(more);
        syncMeta();
        if (!natural()) { arrange(); return; }
        fillCells(tracks.size() - more.size());
        rows.grow(cells.size());
    }

    void setKind(String kind) { this.kind = kind; syncMeta(); }

    private void syncMeta() {
        long totalMs = 0;
        for (Widgets.Item it : tracks) totalMs += durationOf(it);
        StringBuilder meta = new StringBuilder(Widgets.nonEmpty(kind, ""));
        if (!tracks.isEmpty()) {
            if (meta.length() > 0) meta.append(" · ");
            meta.append(Ui.songs(main, tracks.size()));
        }
        if (totalMs >= 60_000L) meta.append(" · ").append(lengthText(totalMs / 60_000L));
        metaView.setText(meta);
    }

    private String lengthText(long minutes) {
        return minutes < 60 ? main.getString(R.string.n_minutes, minutes) : main.getString(R.string.n_hours_minutes, minutes / 60, minutes % 60);
    }

    private static long durationOf(Widgets.Item it) {
        if (it.track != null) return it.track.duration;
        return it.raw == null ? 0L : it.raw.optLong("duration_ms");
    }

    private static String artistOf(Widgets.Item it) { return Widgets.nonEmpty(it.subtitle, ""); }

    private boolean natural() { return SORT_NONE.equals(sort) && !reversed && filter.isEmpty(); }

    /** Works out the list in the chosen order with only the songs that match the search, then shows it. */
    private void arrange() {
        shown = natural() ? tracks : arranged(filter);
        if (shown.isEmpty()) clearList().addView(Widgets.caption(main, main.getString(R.string.detail_no_match)));
        else showRows();
    }

    private List<Widgets.Item> arranged(String filter) {
        List<Widgets.Item> out = new ArrayList<>();
        SearchText want = new SearchText(filter);
        for (Widgets.Item it : tracks) {
            if (want.matches(it.title, artistOf(it), it.track == null ? "" : it.track.album)) out.add(it);
        }
        Comparator<Widgets.Item> order = comparator();
        if (order != null) Collections.sort(out, order);
        if (reversed) Collections.reverse(out);
        return out;
    }

    private Comparator<Widgets.Item> comparator() {
        Collator words = Collator.getInstance();
        switch (sort) {
            case SORT_TITLE: return (a, b) -> words.compare(Widgets.nonEmpty(a.title, ""), Widgets.nonEmpty(b.title, ""));
            case SORT_ARTIST: return (a, b) -> words.compare(artistOf(a), artistOf(b));
            case SORT_ALBUM: {
                java.util.Map<Widgets.Item, String> names = new java.util.IdentityHashMap<>();
                for (Widgets.Item it : tracks) names.put(it, albumOf(it));
                return (a, b) -> words.compare(names.get(a), names.get(b));
            }
            case SORT_ADDED: return (a, b) -> Long.compare(addedOf(b), addedOf(a));
            case SORT_LENGTH: return (a, b) -> Long.compare(durationOf(a), durationOf(b));
            default: return null;
        }
    }

    private static String albumOf(Widgets.Item it) {
        Player.Track t = it.track != null ? it.track : it.raw == null ? null : Player.Track.from(it.raw);
        return t == null ? "" : Widgets.nonEmpty(t.albumGroup != null ? t.albumGroup : t.album, "");
    }

    private static long addedOf(Widgets.Item it) { return it.track == null ? 0L : it.track.added; }

    // ---------------------------------------------------------------- the order, remembered for each list
    private static org.json.JSONObject keptSorts(MainActivity m) {
        try { return new org.json.JSONObject(MainActivity.prefs(m).getString(PREF_SORTS, "{}")); }
        catch (Exception unreadable) { return new org.json.JSONObject(); }
    }

    private void recallSort() {
        String key = host.sortKey();
        if (key == null) return;
        String kept = keptSorts(main).optString(key, SORT_NONE);
        reversed = kept.startsWith("-");
        sort = reversed ? kept.substring(1) : kept;
    }

    private void keepSort() {
        String key = host.sortKey();
        if (key == null) return;
        org.json.JSONObject all = keptSorts(main);
        all.remove(key);   // so that the lists used last stand at the end
        try { if (!SORT_NONE.equals(sort) || reversed) all.put(key, (reversed ? "-" : "") + sort); } catch (Exception ignored) {}
        while (all.length() > MAX_SORTS) all.remove(all.keys().next());
        MainActivity.prefs(main).edit().putString(PREF_SORTS, all.toString()).apply();
    }

    private void showRows() {
        if (rows == null) {
            listSlot.removeAllViews();
            rows = new RowWindow(main, page, SongRow.height());
            listSlot.addView(rows, Widgets.MW);
        }
        if (page.detail == this) page.window = rows;
        cells.clear();
        fillCells(0);
        rows.show(cells.size(), this::cell);
    }

    /** One row of the list; a row the list no longer has (a stale scroll) comes back empty instead of crashing. */
    private View cell(int row) {
        if (row < 0 || row >= cells.size()) return new View(main);
        Object c = cells.get(row);
        if (c instanceof String) return heading((String) c);
        int position = (Integer) c;
        return position < shown.size() ? song(position) : new View(main);
    }

    private void fillCells(int from) {
        for (int i = from; i < shown.size(); i++) {
            String heading = natural() ? host.heading(i) : null;
            if (heading != null) cells.add(heading);
            cells.add(i);
        }
    }

    private View heading(String text) {
        TextView t = Ui.text(main, text, 15, Ui.semibold, accent);
        t.setGravity(Gravity.BOTTOM);
        t.setPadding(Ui.dp(18), 0, Ui.dp(18), Ui.dp(9));
        return t;
    }

    private View song(int position) {
        Widgets.Item it = shown.get(position);
        int found = natural() ? position : tracks.indexOf(it);
        int index = found < 0 ? position : found;
        if (picking) return pickRow(it, index);
        View.OnClickListener more = v -> host.menu(it, index, v);
        return new SongRow(main, it, host.numbered() ? host.number(it, index) : 0, accent, host.badge(it), durationOf(it),
                v -> host.play(shown, position, false, natural()), more);
    }

    private void playAll(boolean shuffle) {
        if (shown.isEmpty() && !tracks.isEmpty()) { Player.toast(R.string.empty); return; }
        host.play(shown, 0, shuffle, natural());
    }

    /** Offers the app's shared playlists for every song of this album / playlist. */
    List<Widgets.Item> songs() { return new ArrayList<>(tracks); }

    void addAllToShared() { addToShared(tracks); }

    private void addToShared(List<Widgets.Item> songs) {
        List<UnifiedPlaylist.Entry> entries = new ArrayList<>();
        for (Widgets.Item it : songs) {
            Player.Track t = it.track != null ? it.track : (it.raw == null ? null : Player.Track.from(it.raw));
            UnifiedPlaylist.Entry e = UnifiedPlaylist.Entry.fromTrack(t);
            if (e != null && !e.uri.isEmpty()) entries.add(e);
        }
        if (entries.isEmpty()) { Player.toast(R.string.empty); return; }
        main.addToUnifiedPlaylistDialog(entries);
    }

    // ---------------------------------------------------------------- B1D3: several songs at once
    private boolean picking;
    private final java.util.Set<Widgets.Item> picked = Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    private PickBar pickBar;

    void addPickEntry(List<GlassMenu.Entry> menu) {
        if (!tracks.isEmpty() && !picking) menu.add(new GlassMenu.Entry(main.getString(R.string.pick_songs), Icons.CHECK, false, this::startPicking));
    }

    boolean isPicking() { return picking; }

    void startPicking() {
        if (picking || rows == null) return;
        picking = true;
        UndoPill.drop();
        pickBar = new PickBar(main, this::endPicking, this::pickAll, this::pickMenu);
        pickBar.enter(page, main.bottomPadding());
        syncPickBar();
        showRows();
    }

    void endPicking() {
        if (!picking) return;
        picking = false;
        picked.clear();
        page.removeView(pickBar);
        pickBar = null;
        if (rows != null) showRows();
    }

    /** The page was built anew or closed: the bar lies over the page and would stay behind. */
    private void listGone(View part) {
        part.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) {}
            @Override public void onViewDetachedFromWindow(View v) { if (picking) Spotify.MAIN.post(DetailPanel.this::endPicking); }
        });
    }

    private void syncPickBar() { if (pickBar != null) pickBar.show(picked.size()); }

    /** Every song on screen (what a search found); once more lets go of them. */
    void pickAll() {
        if (picked.containsAll(shown)) picked.removeAll(new ArrayList<>(shown));
        else picked.addAll(shown);
        syncPickBar();
        if (!shown.isEmpty()) showRows();
    }

    private View pickRow(Widgets.Item it, int index) {
        PickBar.Mark mark = new PickBar.Mark(main, Ui.alpha(accent, 0.6f));
        SongRow row = new SongRow(main, it, host.numbered() ? host.number(it, index) : 0, accent, host.badge(it), durationOf(it), null, null);
        Runnable sync = () -> {
            boolean on = picked.contains(it);
            mark.set(on);
            row.setSelected(on);
        };
        sync.run();
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(24), Ui.dp(24));
        lp.leftMargin = Ui.dp(10);
        row.addView(mark, lp);
        row.setOnClickListener(v -> {
            if (!picked.remove(it)) picked.add(it);
            sync.run();
            syncPickBar();
        });
        return row;
    }

    /** The chosen songs in the order of the list, also the ones a search hides right now. */
    List<Widgets.Item> pickedSongs() {
        List<Widgets.Item> out = new ArrayList<>(arranged(""));
        out.removeIf(it -> !picked.contains(it));
        return out;
    }

    private void pickMenu(View anchor) {
        List<Widgets.Item> songs = pickedSongs();
        if (songs.isEmpty()) { Player.toast(R.string.pick_none); return; }
        List<GlassMenu.Entry> e = new ArrayList<>();
        if (TrackActions.canEnqueueAll()) {
            e.add(new GlassMenu.Entry(main.getString(R.string.menu_play_next), Icons.PLAY_NEXT, false, () -> enqueuePicked(songs, true)));
            if (Player.track != null) e.add(new GlassMenu.Entry(main.getString(R.string.add_to_queue), Icons.ADD_QUEUE, false, () -> enqueuePicked(songs, false)));
        }
        e.add(new GlassMenu.Entry(main.getString(R.string.upl_add_track), Icons.PLUS, false, () -> { endPicking(); addToShared(songs); }));
        java.util.function.Consumer<List<Integer>> remover = host.remover();
        if (remover != null) e.add(new GlassMenu.Entry(main.getString(R.string.pl_remove_track), Icons.CLOSE, false, () -> {
            List<Integer> places = new ArrayList<>();
            for (int i = 0; i < tracks.size(); i++) if (picked.contains(tracks.get(i))) places.add(i);
            endPicking();
            remover.accept(places);
        }));
        GlassMenu.fromPill(main, pickBar, e);
    }

    private void enqueuePicked(List<Widgets.Item> songs, boolean next) {
        endPicking();
        TrackActions.enqueue(MainActivity.songsOf(songs), titleView.getText().toString(), next);
    }

    // ---------------------------------------------------------------- header buttons: sort and search
    void sortMenu(RectF anchor) {
        if (host.showSort(anchor)) return;
        List<GlassMenu.Entry> e = new ArrayList<>();
        addSort(e, SORT_NONE, host.numbered() ? R.string.sort_track : R.string.sort_default);
        addSort(e, SORT_TITLE, R.string.sort_title);
        addSort(e, SORT_ARTIST, R.string.sort_artist);
        if (differ(DetailPanel::albumOf)) addSort(e, SORT_ALBUM, R.string.smart_f_album);
        addSort(e, SORT_LENGTH, R.string.sort_duration);
        if (differ(DetailPanel::addedOf)) addSort(e, SORT_ADDED, R.string.sort_added);
        GlassMenu.show(main, anchor, e);
    }

    private void addSort(List<GlassMenu.Entry> menu, String key, int label) {
        boolean on = key.equals(sort);
        String text = main.getString(label);
        if (on) text += " · " + main.getString(reversed ? R.string.sort_reversed : R.string.sort_again);
        menu.add(new GlassMenu.Entry(text, on ? Icons.CHECK : 0, on, () -> {
            reversed = on && !reversed;
            sort = key;
            keepSort();
            if (bar != null) ((TextView) bar.findViewById(R.id.list_order)).setText(sortName());
            if (!tracks.isEmpty()) arrange();
        }));
    }

    /** Whether the songs differ in this at all: one album has nothing to sort by album. */
    private boolean differ(java.util.function.Function<Widgets.Item, Object> of) {
        for (Widgets.Item it : tracks) if (!of.apply(it).equals(of.apply(tracks.get(0)))) return true;
        return false;
    }

    private View buildSearch() {
        searchBox = new FrameLayout(main);
        searchBox.setPadding(Ui.dp(16), Ui.dp(6), Ui.dp(16), Ui.dp(10));
        searchBox.setClipChildren(false);
        searchBox.setClipToPadding(false);
        searchField = new EditText(main);
        searchField.setHint(R.string.detail_search_hint);
        searchField.setSingleLine(true);
        searchField.setTextSize(15);
        searchField.setTypeface(Ui.medium);
        searchField.setTextColor(Ui.text());
        searchField.setHintTextColor(Ui.text2());
        searchField.setPadding(Ui.dp(18), 0, Ui.dp(18), 0);
        searchField.setBackground(Ui.round(Ui.one() ? Ui.chip() : Ui.dark ? 0x1FFFFFFF : 0x8CFFFFFF, 100));
        searchField.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        searchField.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int before, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int after) {}
            @Override public void afterTextChanged(Editable s) { setFilter(s.toString().trim()); }
        });
        searchField.setOnEditorActionListener((v, action, event) -> { keyboard().hideSoftInputFromWindow(v.getWindowToken(), 0); return true; });
        searchBox.addView(searchField, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(44)));
        searchBox.setVisibility(View.GONE);
        reveal.onUpdate = () -> applyReveal(reveal.value);
        reveal.onEnd = this::revealSettled;
        return searchBox;
    }

    private static int searchHeight() { return Ui.dp(6 + 44 + 10); }

    private android.view.inputmethod.InputMethodManager keyboard() {
        return (android.view.inputmethod.InputMethodManager) main.getSystemService(Context.INPUT_METHOD_SERVICE);
    }

    private void setFilter(String text) {
        if (text.equals(filter)) return;
        filter = text;
        if (!tracks.isEmpty()) arrange();
    }

    boolean isSearching() { return searching; }

    void toggleSearch() {
        if (searching) closeSearch(); else openSearch();
    }

    /** B1B6: the search bar grows in under the header while the cover, title and buttons fold away. */
    private void openSearch() {
        searching = true;
        if (reveal.value <= 0.001f) headHeight = head.getHeight();
        searchBox.setVisibility(View.VISIBLE);
        page.scroll.smoothScrollTo(0, 0);
        reveal.stiffness = 380f;
        reveal.damping = 0.8f;
        reveal.to(1f);
        searchField.requestFocus();
        searchField.postDelayed(() -> { if (searching) keyboard().showSoftInput(searchField, 0); }, 60);
    }

    void closeSearch() {
        if (!searching) return;
        searching = false;
        keyboard().hideSoftInputFromWindow(searchField.getWindowToken(), 0);
        searchField.clearFocus();
        searchField.setText("");
        if (headHeight <= 0) headHeight = measureHead();
        reveal.stiffness = 380f;
        reveal.damping = 0.9f;
        reveal.to(0f);
    }

    private int measureHead() {
        head.measure(View.MeasureSpec.makeMeasureSpec(page.content.getWidth() > 0 ? page.content.getWidth() : Ui.screenW, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        return head.getMeasuredHeight();
    }

    private void applyReveal(float p) {
        float shut = Ui.clamp(p, 0f, 1f);
        if (headHeight > 0) setHeight(head, Math.max(0, Math.round(headHeight * (1f - shut))));
        head.setAlpha(Ui.clamp(1f - shut * 1.6f, 0f, 1f));
        head.setPivotY(head.getHeight());
        float shrink = 1f - 0.08f * shut;
        head.setScaleX(shrink);
        head.setScaleY(shrink);
        setHeight(searchBox, Math.max(0, Math.round(searchHeight() * p)));
        searchField.setAlpha(Ui.clamp(p * 1.5f - 0.2f, 0f, 1f));
        searchField.setPivotX(searchField.getWidth() / 2f);
        searchField.setScaleX(0.9f + 0.1f * p);
        searchField.setTranslationY(-Ui.dpf(12) * (1f - p));
        page.invalidate();
        if (page == main.currentPage()) main.updateScrollChrome(page);
    }

    private void revealSettled() {
        if (searching) return;
        head.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        head.setAlpha(1f);
        head.setScaleX(1f);
        head.setScaleY(1f);
        searchBox.setVisibility(View.GONE);
        headHeight = 0;
        if (page == main.currentPage()) main.updateScrollChrome(page);
    }

    private static void setHeight(View v, int h) {
        ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (lp == null || lp.height == h) return;
        lp.height = h;
        v.setLayoutParams(lp);
    }

    // ---------------------------------------------------------------- one song
    static final class SongRow extends LinearLayout {
        private final Paint line = new Paint();
        private final View text;

        static int height() { return Ui.dp(Ui.one() ? OneList.ROW : 62); }

        SongRow(Context c, Widgets.Item item, int number, int accent, View badge, long durationMs, OnClickListener click, OnClickListener more) {
            super(c);
            setGravity(Gravity.CENTER_VERTICAL);
            boolean one = Ui.one();
            setPadding(Ui.dp(!one ? 16 : number > 0 ? 0 : OneList.SIDE), 0, Ui.dp(more == null ? (one ? OneList.SIDE : 16) : (one ? 8 : 4)), 0);
            setWillNotDraw(false);
            line.setColor(one ? Ui.separator() : Ui.alpha(accent, 0.16f));
            TextView index = number > 0 ? number(c, number, accent) : null;
            Widgets.RowWaveView wave = new Widgets.RowWaveView(c, number <= 0);
            FrameLayout lead = new FrameLayout(c);
            View waveHolder = number > 0 ? numberLead(lead, index, wave) : coverLead(lead, item, wave);
            addView(lead, new LayoutParams(number > 0 ? Ui.dp(one ? OneList.NUMBER : 28) : Img.thumbW(item.image, Ui.dp(48)), Ui.dp(48)));
            TextView title = Ui.text(c, item.title, !one ? 15 : number > 0 ? 18 : 17, one ? Ui.regular : Ui.medium, Ui.text());
            text = texts(c, title, item.subtitle, accent, !one ? 13 : number > 0 ? 0 : OneList.GAP);
            addView(text, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            if (badge != null) addView(badge, new LayoutParams(Ui.dp(22), Ui.dp(22)));
            if (durationMs > 0) addView(length(c, durationMs, accent));
            if (more != null) {
                View button = moreButton(c, accent, more);
                addView(button, new LayoutParams(Ui.dp(38), Ui.dp(44)));
                Widgets.holdForMenu(this, button);
            }
            Widgets.bindPlayingIndicator(this, item, title, index, waveHolder, wave);
            setOnClickListener(click);
        }

        private static TextView number(Context c, int number, int accent) {
            TextView t = Ui.one() ? Ui.text(c, String.valueOf(number), 17, Ui.regular, Ui.text()) : Ui.text(c, String.valueOf(number), 14.5f, Ui.medium, accent);
            t.setGravity(Gravity.CENTER);
            return t;
        }

        private static View numberLead(FrameLayout lead, TextView index, View wave) {
            lead.addView(index, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            lead.addView(wave, Widgets.waveAt());
            return wave;
        }

        private static View coverLead(FrameLayout lead, Widgets.Item it, View wave) {
            Img.ArtView art = new Img.ArtView(lead.getContext(), 8);
            art.setUrl(it.image);
            lead.addView(art, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            FrameLayout shade = new FrameLayout(lead.getContext());
            shade.setBackground(Ui.round(0x78000000, 8));
            shade.addView(wave, Widgets.waveAt());
            lead.addView(shade, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            return shade;
        }

        private static View texts(Context c, TextView title, String artist, int accent, int gapDp) {
            LinearLayout column = new LinearLayout(c);
            column.setOrientation(VERTICAL);
            column.setPadding(Ui.dp(gapDp), 0, Ui.dp(8), 0);
            title.setLetterSpacing(Ui.one() ? 0f : -0.01f);
            column.addView(title, Widgets.MW);
            TextView sub = Ui.text(c, Widgets.nonEmpty(artist, ""), Ui.one() ? 13f : 12.5f, Ui.regular, accent);
            sub.setPadding(0, Ui.dp(Ui.one() ? 1 : 3), 0, 0);
            column.addView(sub, Widgets.MW);
            return column;
        }

        private static View length(Context c, long durationMs, int accent) {
            TextView t = Ui.text(c, Ui.time(durationMs), Ui.one() ? 13f : 12.5f, Ui.one() ? Ui.regular : Ui.medium, accent);
            t.setPadding(Ui.dp(6), 0, Ui.dp(2), 0);
            return t;
        }

        private static View moreButton(Context c, int accent, OnClickListener more) {
            Icons.IconView b = new Icons.IconView(c, Icons.MORE_VERT, 18, accent);
            b.setContentDescription(c.getString(R.string.more));
            b.setOnClickListener(more);
            return b;
        }

        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            float y = getHeight() - Math.max(1f, Ui.dpf(0.6f));
            c.drawRect(text.getLeft() + text.getPaddingLeft(), y, getWidth() - (Ui.one() ? Ui.dp(OneList.DIVIDER_END) : 0), getHeight(), line);
        }
    }

    // ---------------------------------------------------------------- placeholder while the songs load
    /** Grey rows with a slow sheen, shaped like the list that is coming. */
    static final class Skeleton extends View {
        private static final int ROWS = 6;
        private final Paint block = new Paint(Paint.ANTI_ALIAS_FLAG);

        Skeleton(Context c) { super(c); }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            setMeasuredDimension(MeasureSpec.getSize(widthSpec), SongRow.height() * ROWS);
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), sweep = (android.os.SystemClock.uptimeMillis() % 1500) / 1500f;
            int dim = Ui.dark ? 0x14FFFFFF : 0x12000000, lit = Ui.dark ? 0x2BFFFFFF : 0x06000000;
            float x = Ui.lerp(-w, w, sweep);
            block.setShader(new LinearGradient(x, 0, x + w, 0, new int[]{dim, lit, dim}, null, Shader.TileMode.CLAMP));
            float left = Ui.dpf(Ui.one() ? OneList.SIDE : 16), textLeft = left + Ui.dpf(Ui.one() ? OneList.COVER + OneList.GAP : 61), round = Ui.dpf(5);
            for (int i = 0; i < ROWS; i++) {
                float mid = SongRow.height() * (i + 0.5f);
                c.drawRoundRect(left, mid - Ui.dpf(24), left + Ui.dpf(48), mid + Ui.dpf(24), Ui.dpf(8), Ui.dpf(8), block);
                c.drawRoundRect(textLeft, mid - Ui.dpf(13), textLeft + w * (0.34f + 0.07f * (i % 3)), mid - Ui.dpf(2), round, round, block);
                c.drawRoundRect(textLeft, mid + Ui.dpf(5), textLeft + w * (0.22f + 0.05f * (i % 2)), mid + Ui.dpf(13), round, round, block);
            }
            if (isShown()) postInvalidateDelayed(32);
        }
    }
}
