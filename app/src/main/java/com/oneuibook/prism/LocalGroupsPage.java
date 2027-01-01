package com.oneuibook.prism;

import android.content.SharedPreferences;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Albums or artists of the music on this device. B1E3: a search, an order, a list or a grid of covers, and only the
 * rows near the screen are made, so a library of thousands opens at once.
 */
final class LocalGroupsPage extends Page {
    private static final int ROW_DP = 72, GAP_DP = 12, SIDE_DP = 16, CARD_TEXT_DP = 66;
    private static final String[] ALBUM_SORTS = {"title", "artist", "added", "count"}, ARTIST_SORTS = {"title", "added", "count"};

    /** An album or artist with what it can be ordered by. */
    static final class Entry {
        final Widgets.Item item;
        final long added;
        Entry(Widgets.Item item, long added) { this.item = item; this.added = added; }
    }

    private final boolean album;
    private List<Entry> all = new ArrayList<>();
    private String query = "";
    private LinearLayout list;
    private TextView count;

    LocalGroupsPage(MainActivity m, boolean album) {
        super(m, m.getString(album ? R.string.lib_albums : R.string.lib_artists), true);
        this.album = album;
        back = true;
        headerIcons = new int[0];
    }

    private SharedPreferences prefs() { return MainActivity.prefs(main); }
    private String sortKey() { return album ? "lib_sort_album" : "lib_sort_artist"; }
    private String gridKey() { return album ? "lib_grid_album" : "lib_grid_artist"; }
    private boolean grid() { return prefs().getBoolean(gridKey(), Ui.one() && album); }

    @Override void build() {
        LinearLayout body = slot();
        if (Pages.localBlocked(this, body)) return;
        all = entries(album);
        View search = searchField();
        body.addView(search, Widgets.MW);
        if (Ui.one()) {
            search.setVisibility(query.isEmpty() ? View.GONE : View.VISIBLE);
            bar = new FrameLayout(main);
            body.addView(bar, Widgets.MW);
            oneBar(search);
            addList(body);
            return;
        }
        String[] sorts = album ? ALBUM_SORTS : ARTIST_SORTS;
        String[] names = new String[sorts.length];
        for (int i = 0; i < sorts.length; i++) names[i] = main.getString(nameOf(sorts[i]));
        Widgets.Chips chips = new Widgets.Chips(main, names, i -> { prefs().edit().putString(sortKey(), sorts[i]).apply(); fill(); });
        chips.set(Math.max(0, Arrays.asList(sorts).indexOf(prefs().getString(sortKey(), "title"))), false);
        body.addView(chips, Widgets.MW);
        body.addView(countRow(), Widgets.MW);
        addList(body);
    }

    private void addList(LinearLayout body) {
        list = new LinearLayout(main);
        list.setOrientation(LinearLayout.VERTICAL);
        body.addView(list, Widgets.MW);
        fill();
    }

    private FrameLayout bar;

    /** G style: the order, the search, list or covers, and everything played. */
    private void oneBar(View search) {
        bar.removeAllViews();
        bar.addView(OneList.bar(main, main.getString(nameOf(prefs().getString(sortKey(), "title"))), v -> {
                    List<GlassMenu.Entry> e = new ArrayList<>();
                    for (String s : album ? ALBUM_SORTS : ARTIST_SORTS) {
                        boolean on = s.equals(prefs().getString(sortKey(), "title"));
                        e.add(new GlassMenu.Entry(main.getString(nameOf(s)), on ? Icons.CHECK : 0, on, () -> {
                            prefs().edit().putString(sortKey(), s).apply();
                            oneBar(search);
                            fill();
                        }));
                    }
                    GlassMenu.show(main, OneList.at(v), e);
                },
                OneList.circle(main, Icons.SEARCH, main.getString(R.string.search), v -> {
                    boolean show = search.getVisibility() != View.VISIBLE;
                    EditText field = (EditText) ((FrameLayout) search).getChildAt(0);
                    InputMethodManager keys = main.getSystemService(InputMethodManager.class);
                    search.setVisibility(show ? View.VISIBLE : View.GONE);
                    if (show) { field.requestFocus(); keys.showSoftInput(field, 0); }
                    else { field.setText(""); keys.hideSoftInputFromWindow(field.getWindowToken(), 0); }
                }),
                OneList.circle(main, grid() ? Icons.QUEUE : Icons.ALBUM_STACK, main.getString(grid() ? R.string.view_list : R.string.view_grid), v -> {
                    prefs().edit().putBoolean(gridKey(), !grid()).apply();
                    oneBar(search);
                    fill();
                }),
                OneList.shuffle(main, () -> { List<Widgets.Item> l = songs(); if (!l.isEmpty()) main.shuffleList(l); }),
                OneList.play(main, () -> { List<Widgets.Item> l = songs(); if (!l.isEmpty()) main.playList(l, 0, null); })), Widgets.MW);
    }

    /** The songs of every album or artist shown, in the order shown. */
    private List<Widgets.Item> songs() {
        List<Widgets.Item> out = new ArrayList<>();
        for (Entry e : arrange(all, query, prefs().getString(sortKey(), "title"))) out.addAll(LocalHome.albumSongs(e.item.uri));
        return out;
    }

    private int nameOf(String sort) {
        switch (sort) {
            case "artist": return R.string.sort_artist;
            case "added": return R.string.sort_added;
            case "count": return R.string.sort_count;
            default: return album ? R.string.sort_title : R.string.sort_name;
        }
    }

    private View searchField() {
        EditText field = new EditText(main);
        field.setHint(album ? R.string.find_album : R.string.find_artist);
        field.setSingleLine(true);
        field.setTextSize(15);
        field.setTypeface(Ui.medium);
        field.setTextColor(Ui.text());
        field.setHintTextColor(Ui.text2());
        field.setPadding(Ui.dp(18), 0, Ui.dp(18), 0);
        field.setBackground(Ui.round(Ui.chip(), 100));
        field.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        field.setText(query);
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int before, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int after) {}
            @Override public void afterTextChanged(Editable s) {
                String now = s.toString().trim();
                if (now.equals(query)) return;
                query = now;
                fill();
            }
        });
        field.setOnEditorActionListener((v, action, event) -> {
            main.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(v.getWindowToken(), 0);
            v.clearFocus();
            return true;
        });
        FrameLayout box = new FrameLayout(main);
        box.setPadding(Ui.dp(SIDE_DP), Ui.dp(6), Ui.dp(SIDE_DP), Ui.dp(12));
        box.addView(field, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(44)));
        return box;
    }

    /** How many there are, and the switch between list and covers. */
    private View countRow() {
        LinearLayout row = new LinearLayout(main);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(SIDE_DP + 2), Ui.dp(4), Ui.dp(SIDE_DP - 10), Ui.dp(2));
        count = Ui.text(main, "", 13, Ui.regular, Ui.text2());
        row.addView(count, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView view = Ui.text(main, "", 14, Ui.semibold, Ui.ACCENT);
        view.setGravity(Gravity.CENTER);
        view.setPadding(Ui.dp(12), 0, Ui.dp(12), 0);
        view.setText(grid() ? R.string.view_list : R.string.view_grid);
        view.setOnClickListener(v -> {
            prefs().edit().putBoolean(gridKey(), !grid()).apply();
            view.setText(grid() ? R.string.view_list : R.string.view_grid);
            fill();
        });
        Ui.press(view, 0.95f);
        row.addView(view, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(44)));
        return row;
    }

    static List<Entry> entries(boolean album) {
        List<Entry> out = new ArrayList<>();
        for (Map.Entry<String, List<Player.Track>> e : LocalMusic.group(album).entrySet()) {
            long added = 0;
            for (Player.Track t : e.getValue()) added = Math.max(added, t.added);
            out.add(new Entry(LocalMusic.group(e.getKey(), e.getValue(), album), added));
        }
        return out;
    }

    static List<Entry> arrange(List<Entry> all, String query, String sort) {
        SearchText want = new SearchText(query);
        List<Entry> out = new ArrayList<>();
        for (Entry e : all) if (want.matches(e.item.title, e.item.subtitle)) out.add(e);
        Collator col = Collator.getInstance();
        Comparator<Entry> byTitle = (a, b) -> col.compare(a.item.title, b.item.title), by = byTitle;
        if ("artist".equals(sort)) by = ((Comparator<Entry>) (a, b) -> col.compare(a.item.subtitle, b.item.subtitle)).thenComparing(byTitle);
        else if ("added".equals(sort)) by = ((Comparator<Entry>) (a, b) -> Long.compare(b.added, a.added)).thenComparing(byTitle);
        else if ("count".equals(sort)) by = ((Comparator<Entry>) (a, b) -> Integer.compare(b.item.count, a.item.count)).thenComparing(byTitle);
        out.sort(by);
        return out;
    }

    private void fill() {
        List<Entry> shown = arrange(all, query, prefs().getString(sortKey(), "title"));
        if (count != null) count.setText(main.getString(album ? R.string.n_albums : R.string.n_artists, shown.size()));
        window = null;   // a list that is gone must not be asked for its place while scrolling
        list.removeAllViews();
        if (shown.isEmpty()) { list.addView(Widgets.caption(main, main.getString(R.string.no_results))); return; }
        if (!grid()) {
            window = new RowWindow(main, this, Ui.dp(Ui.one() ? OneList.ROW : ROW_DP));
            window.show(shown.size(), i -> Pages.entityRow(main, shown.get(i).item));
        } else if (Ui.one()) {
            float wide = Widgets.contentW(main) / Ui.density;
            int side = OneList.tileSide(wide), gap = OneList.tileGap(wide), columns = OneList.columns(wide, !album);
            int cell = (Widgets.contentW(main) - Ui.dp(2 * side) - (columns - 1) * Ui.dp(gap)) / columns;
            window = new RowWindow(main, this, cell + Ui.dp(OneList.TILE_WORDS + OneList.tileUnder(wide)));
            window.show((shown.size() + columns - 1) / columns, i -> cards(shown, i * columns, columns, cell, side, gap));
        } else {
            int width = Widgets.contentW(main) - Ui.dp(2 * SIDE_DP);
            int columns = Math.max(3, width / Ui.dp(150));
            int cell = (width - (columns - 1) * Ui.dp(GAP_DP)) / columns;
            window = new RowWindow(main, this, cell + Ui.dp(CARD_TEXT_DP));
            window.show((shown.size() + columns - 1) / columns, i -> cards(shown, i * columns, columns, cell, SIDE_DP, GAP_DP));
        }
        list.addView(window, Widgets.MW);
    }

    private View cards(List<Entry> shown, int from, int columns, int cell, int sideDp, int gapDp) {
        LinearLayout row = new LinearLayout(main);
        row.setPadding(Ui.dp(sideDp), 0, 0, 0);
        row.setClipToPadding(false);
        for (int i = from; i < Math.min(shown.size(), from + columns); i++) {
            Widgets.Item it = shown.get(i).item;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(cell, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = Ui.dp(gapDp);
            row.addView(Widgets.squareCard(main, it, Math.round(cell / Ui.density), v -> main.openItem(it)), lp);
        }
        return row;
    }
}
