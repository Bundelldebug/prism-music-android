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
    private boolean grid() { return prefs().getBoolean(gridKey(), false); }

    @Override void build() {
        LinearLayout body = slot();
        if (Pages.localBlocked(this, body)) return;
        all = entries(album);
        body.addView(searchField(), Widgets.MW);
        String[] sorts = album ? ALBUM_SORTS : ARTIST_SORTS;
        String[] names = new String[sorts.length];
        for (int i = 0; i < sorts.length; i++) names[i] = main.getString(nameOf(sorts[i]));
        Widgets.Chips chips = new Widgets.Chips(main, names, i -> { prefs().edit().putString(sortKey(), sorts[i]).apply(); fill(); });
        chips.set(Math.max(0, Arrays.asList(sorts).indexOf(prefs().getString(sortKey(), "title"))), false);
        body.addView(chips, Widgets.MW);
        body.addView(countRow(), Widgets.MW);
        list = new LinearLayout(main);
        list.setOrientation(LinearLayout.VERTICAL);
        body.addView(list, Widgets.MW);
        fill();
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
        count.setText(main.getString(album ? R.string.n_albums : R.string.n_artists, shown.size()));
        window = null;   // a list that is gone must not be asked for its place while scrolling
        list.removeAllViews();
        if (shown.isEmpty()) { list.addView(Widgets.caption(main, main.getString(R.string.no_results))); return; }
        if (!grid()) {
            window = new RowWindow(main, this, Ui.dp(ROW_DP));
            window.show(shown.size(), i -> Pages.entityRow(main, shown.get(i).item));
        } else {
            int width = Widgets.contentW(main) - Ui.dp(2 * SIDE_DP);
            int columns = Math.max(3, width / Ui.dp(150));
            int cell = (width - (columns - 1) * Ui.dp(GAP_DP)) / columns;
            window = new RowWindow(main, this, cell + Ui.dp(CARD_TEXT_DP));
            window.show((shown.size() + columns - 1) / columns, i -> cards(shown, i * columns, columns, cell));
        }
        list.addView(window, Widgets.MW);
    }

    private View cards(List<Entry> shown, int from, int columns, int cell) {
        LinearLayout row = new LinearLayout(main);
        row.setPadding(Ui.dp(SIDE_DP), 0, 0, 0);
        row.setClipToPadding(false);
        for (int i = from; i < Math.min(shown.size(), from + columns); i++) {
            Widgets.Item it = shown.get(i).item;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(cell, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = Ui.dp(GAP_DP);
            row.addView(Widgets.squareCard(main, it, Math.round(cell / Ui.density), v -> main.openItem(it)), lp);
        }
        return row;
    }
}
