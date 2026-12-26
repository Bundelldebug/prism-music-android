package com.oneuibook.prism;

import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** The TV's pages. */
final class TvPages {
    private TvPages() {}

    abstract static class Page extends FrameLayout {
        final TvActivity tv;
        final TvUi.Column column;
        /** Answers that belong to an earlier load are dropped. */
        int load;
        private ProgressBar spinner;

        Page(TvActivity tv) {
            super(tv);
            this.tv = tv;
            setClipChildren(false);
            column = new TvUi.Column(tv);
            column.content.setPadding(0, Ui.dp(74), 0, Ui.dp(60));
            column.onScroll = tv::scrolled;
            addView(column, new LayoutParams(-1, -1));
        }

        abstract void build();

        final void reload() {
            load++;
            column.content.removeAllViews();
            column.scrollTo(0, 0);
            busy(false);
            build();
        }

        void busy(boolean on) {
            if (on && spinner == null) {
                spinner = new ProgressBar(tv);
                spinner.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(TvUi.TEXT2));
                addView(spinner, new LayoutParams(Ui.dp(44), Ui.dp(44), Gravity.CENTER));
            }
            if (spinner != null) spinner.setVisibility(on ? VISIBLE : GONE);
        }

        /** Called when the song or its state changed. */
        void playing() {}
        void peers() {}

        TvUi.Shelf shelf(TvCatalog.Section s) {
            TvUi.Shelf shelf = new TvUi.Shelf(tv, s.title);
            List<Widgets.Item> songs = new ArrayList<>();
            for (Widgets.Item i : s.items) if (!TvCatalog.opens(i)) songs.add(i);
            int n = 0;
            for (Widgets.Item i : s.items) {
                if (n++ >= 40) break;
                Runnable open = TvCatalog.opens(i) ? () -> tv.openDetail(i) : () -> tv.play(songs, songs.indexOf(i), s.title);
                shelf.rail.row.addView(new TvUi.Card(tv, i, open, TvCatalog.opens(i) ? null : () -> tv.songMenu(i)));
            }
            return shelf;
        }

        void add(TvCatalog.Section s) {
            if (s.items.isEmpty()) return;
            busy(false);
            TvUi.Shelf v = shelf(s);
            column.content.addView(v, new LinearLayout.LayoutParams(-1, -2));
            v.setAlpha(0f);
            v.animate().alpha(1f).setDuration(260).start();
        }

        void note(int icon, String message, String button, Runnable click) {
            busy(false);
            column.content.addView(TvUi.note(tv, icon, message, button, click), new LinearLayout.LayoutParams(-1, -2));
        }

        /** Explains why the selected service has nothing to show; false when it can be used. */
        boolean blocked() {
            String s = MainActivity.source(tv);
            if ("spotify".equals(s) && !Spotify.loggedIn()) note(Icons.SPOTIFY, tv.getString(R.string.tv_need_signin, "Spotify"), tv.getString(R.string.link_from_phone), tv::showLink);
            else if ("tidal".equals(s) && !Tidal.loggedIn()) note(Icons.TIDAL, tv.getString(R.string.tv_need_signin, tv.getString(R.string.source_tidal)), tv.getString(R.string.link_from_phone), tv::showLink);
            else if ("local".equals(s) && !LocalMusic.hasPermission(tv)) note(Icons.NOTE, tv.getString(R.string.local_permission), tv.getString(R.string.allow), tv::askMusicPermission);
            else if ("local".equals(s) && LocalMusic.loaded && LocalMusic.songs.isEmpty()) note(Icons.NOTE, tv.getString(R.string.tv_local_empty), tv.getString(R.string.tv_choose_source), tv::chooseSource);
            else return false;
            return true;
        }
    }

    // ------------------------------------------------------------------ home
    static final class Home extends Page {
        private TvUi.Shelf elsewhere;
        private String shownPeers = "";

        Home(TvActivity tv) { super(tv); }

        @Override void build() {
            elsewhere = null;
            shownPeers = "";
            peers();
            if (!MainActivity.prefs(tv).getBoolean("tv_welcomed", false)) welcome();
            if (blocked()) return;
            if ("local".equals(MainActivity.source(tv)) && !LocalMusic.loaded) { busy(true); return; }
            busy(true);
            final int mine = load;
            boolean[] any = {false};
            TvCatalog.home(tv, s -> { if (mine == load) { any[0] = true; add(s); } }, () -> {
                if (mine != load) return;
                busy(false);
                if (!any[0]) note(Icons.INFO, tv.getString(R.string.load_failed), tv.getString(R.string.retry), this::reload);
            });
        }

        /** First start: one step that brings everything over from the phone. */
        private void welcome() {
            LinearLayout v = new LinearLayout(tv);
            v.setOrientation(LinearLayout.VERTICAL);
            v.setClipChildren(false);
            v.setPadding(Ui.dp(28), Ui.dp(24), Ui.dp(28), Ui.dp(24));
            v.setBackground(Ui.round(TvUi.PLATE, 24));
            v.addView(TvUi.label(tv, tv.getString(R.string.tv_welcome), 24f, TvUi.TEXT, true));
            TextView t = TvUi.label(tv, tv.getString(R.string.tv_welcome_sub), 15f, TvUi.TEXT2, false);
            t.setSingleLine(false);
            t.setPadding(0, Ui.dp(8), 0, Ui.dp(16));
            v.addView(t);
            LinearLayout row = new LinearLayout(tv);
            row.setClipChildren(false);
            row.addView(new TvUi.Pill(tv, Icons.DEVICE_PHONE, tv.getString(R.string.link_from_phone), tv::showLink));
            row.addView(new TvUi.Pill(tv, 0, tv.getString(R.string.tv_choose_source), tv::chooseSource), TvUi.gap(-2, -2, 12, 0));
            row.addView(new TvUi.Pill(tv, 0, tv.getString(R.string.tv_later), () -> {
                MainActivity.prefs(tv).edit().putBoolean("tv_welcomed", true).apply();
                reload();
                tv.focusTabs();
            }), TvUi.gap(-2, -2, 12, 0));
            v.addView(row);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.setMargins(Ui.dp(TvUi.SIDE), Ui.dp(14), Ui.dp(TvUi.SIDE), Ui.dp(4));
            column.content.addView(v, lp);
        }

        /** Songs playing on the person's other devices, one press away from continuing here. */
        @Override void peers() {
            List<OverrideService.Peer> l = new ArrayList<>();
            StringBuilder key = new StringBuilder();
            if (OverrideService.enabled(tv)) for (OverrideService.Peer p : OverrideService.getPeers()) {
                if (!p.online || !p.playing || p.trackTitle == null || p.trackTitle.isEmpty()) continue;
                l.add(p);
                key.append(p.id).append(p.trackId).append('|');
            }
            if (key.toString().equals(shownPeers)) return;
            shownPeers = key.toString();
            boolean had = elsewhere != null && elsewhere.hasFocus();
            TvUi.removeFrom(elsewhere);
            elsewhere = null;
            if (!l.isEmpty()) {
                elsewhere = new TvUi.Shelf(tv, tv.getString(R.string.tv_elsewhere));
                for (OverrideService.Peer p : l) {
                    Widgets.Item i = new Widgets.Item();
                    i.type = "track";
                    i.title = p.trackTitle;
                    i.subtitle = OverridePull.nameOf(tv, p);
                    i.image = p.trackArt;
                    elsewhere.rail.row.addView(new TvUi.Card(tv, i, () -> tv.pull(p), null));
                }
                elsewhere.showArt();
                column.content.addView(elsewhere, 0, new LinearLayout.LayoutParams(-1, -2));
            }
            if (had) { if (elsewhere != null) elsewhere.requestFocus(); else tv.focusTabs(); }
        }
    }

    // ------------------------------------------------------------------ explore
    static final class Explore extends Page {
        private LinearLayout results;
        private int chosen;

        Explore(TvActivity tv) { super(tv); }

        @Override void build() {
            if (blocked()) return;
            if ("local".equals(MainActivity.source(tv))) {
                TvCatalog.library(tv, this::add, () -> {});
                return;
            }
            String[] names = tv.getResources().getStringArray(R.array.genres);
            TvUi.Rail chips = new TvUi.Rail(tv, 10);
            for (int i = 0; i < names.length; i++) {
                final int at = i;
                TvUi.Pill p = new TvUi.Pill(tv, 0, names[i], () -> choose(at));
                p.setChosen(i == chosen);
                chips.row.addView(p);
            }
            column.content.addView(chips, new LinearLayout.LayoutParams(-1, -2));
            results = null;
            show();
        }

        private void choose(int i) {
            if (i == chosen) return;
            chosen = i;
            android.view.ViewGroup row = ((TvUi.Rail) column.content.getChildAt(0)).row;
            for (int k = 0; k < row.getChildCount(); k++) ((TvUi.Pill) row.getChildAt(k)).setChosen(k == i);
            show();
        }

        private void show() {
            final int mine = ++load;
            while (column.content.getChildCount() > 1) column.content.removeViewAt(1);
            busy(true);
            if (chosen == 0 && "ytm".equals(MainActivity.source(tv))) {
                TvCatalog.charts(tv, s -> { if (mine == load) add(s); }, () -> {
                    if (mine != load) return;
                    busy(false);
                    if (column.content.getChildCount() == 1) note(Icons.INFO, tv.getString(R.string.load_failed), tv.getString(R.string.retry), this::show);
                });
                return;
            }
            String query = "spotify".equals(MainActivity.source(tv)) ? Pages.ExplorePage.GENRE_QUERY[chosen % Pages.ExplorePage.GENRE_QUERY.length]
                    : Pages.ExplorePage.QUERIES[chosen % Pages.ExplorePage.QUERIES.length] + " music";
            TvCatalog.search(tv, query, l -> {
                if (mine != load) return;
                busy(false);
                if (l == null || l.isEmpty()) { note(Icons.INFO, tv.getString(R.string.load_failed), tv.getString(R.string.retry), this::show); return; }
                for (TvCatalog.Section s : l) add(s);
            });
        }
    }

    // ------------------------------------------------------------------ library
    static final class Library extends Page {
        Library(TvActivity tv) { super(tv); }

        @Override void build() {
            TvCatalog.Section shared = TvCatalog.shared(tv);
            if (blocked()) { add(shared); return; }
            if ("ytm".equals(MainActivity.source(tv)) && !YouTubeMusic.signedIn(tv)) {
                note(Icons.YTM, tv.getString(R.string.tv_need_signin, tv.getString(R.string.source_ytm)), tv.getString(R.string.link_from_phone), tv::showLink);
                add(shared);
                return;
            }
            busy(true);
            final int mine = load;
            TvCatalog.library(tv, s -> { if (mine == load) add(s); }, () -> {
                if (mine != load) return;
                busy(false);
                add(shared);
                if (column.content.getChildCount() == 0) note(Icons.LIBRARY, tv.getString(R.string.empty), null, null);
            });
        }
    }

    // ------------------------------------------------------------------ search
    static final class Search extends Page {
        private EditText field;
        private LinearLayout suggestions;
        private final Runnable suggest = this::suggest;

        Search(TvActivity tv) { super(tv); }

        @Override void build() {
            field = new EditText(tv);
            field.setSingleLine(true);
            field.setTextSize(20);
            field.setTextColor(TvUi.TEXT);
            field.setHintTextColor(TvUi.TEXT3);
            field.setHint(R.string.tv_search_hint);
            field.setInputType(InputType.TYPE_CLASS_TEXT);
            field.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
            field.setPadding(Ui.dp(24), 0, Ui.dp(24), 0);
            field.setBackground(Ui.round(TvUi.PLATE, 999));
            field.setOnFocusChangeListener((v, on) -> field.setBackground(Ui.round(on ? 0x52FFFFFF : TvUi.PLATE, 999)));
            field.setOnEditorActionListener((v, id, e) -> {
                if (e != null && e.getAction() != KeyEvent.ACTION_DOWN) return true;
                run(field.getText().toString());
                return true;
            });
            field.addTextChangedListener(new android.text.TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
                @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
                @Override public void afterTextChanged(android.text.Editable s) {
                    removeCallbacks(suggest);
                    postDelayed(suggest, 280);
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Ui.dp(54));
            lp.setMargins(Ui.dp(140), Ui.dp(14), Ui.dp(140), Ui.dp(4));
            column.content.addView(field, lp);
            TvUi.Rail rail = new TvUi.Rail(tv, 10);
            suggestions = rail.row;
            column.content.addView(rail, new LinearLayout.LayoutParams(-1, Ui.dp(72)));
            words(history());
        }

        private List<String> history() {
            List<String> l = new ArrayList<>();
            for (String s : MainActivity.prefs(tv).getString("tv_searches", "").split("\n")) if (!s.isEmpty()) l.add(s);
            return l;
        }

        private void words(List<String> l) {
            suggestions.removeAllViews();
            for (int i = 0; i < Math.min(10, l.size()); i++) {
                final String w = l.get(i);
                suggestions.addView(new TvUi.Pill(tv, Icons.SEARCH, w, () -> { field.setText(w); removeCallbacks(suggest); run(w); }));
            }
        }

        private void suggest() {
            String q = field.getText().toString().trim();
            if (q.isEmpty()) { words(history()); return; }
            if ("local".equals(MainActivity.source(tv))) { search(q); return; }   // words that are still being typed are no search to remember
            YouTubeMusic.fetchSuggestions(q, l -> { if (l != null && !l.isEmpty() && q.equals(field.getText().toString().trim())) words(l); });
        }

        void run(String raw) {
            String q = raw.trim();
            if (q.isEmpty()) return;
            if (field != null && !q.equals(field.getText().toString().trim())) field.setText(q);
            removeCallbacks(suggest);
            List<String> h = history();
            h.remove(q);
            h.add(0, q);
            MainActivity.prefs(tv).edit().putString("tv_searches", android.text.TextUtils.join("\n", h.subList(0, Math.min(12, h.size())))).apply();
            search(q);
        }

        private void search(String q) {
            final int mine = ++load;
            while (column.content.getChildCount() > 2) column.content.removeViewAt(2);
            busy(true);
            TvCatalog.search(tv, q, l -> {
                if (mine != load) return;
                busy(false);
                if (l == null) { note(Icons.INFO, tv.getString(R.string.load_failed), tv.getString(R.string.retry), () -> run(q)); return; }
                if (l.isEmpty()) { note(Icons.SEARCH, tv.getString(R.string.no_results), null, null); return; }
                for (TvCatalog.Section s : l) add(s);
            });
        }
    }

    // ------------------------------------------------------------------ album, playlist, artist
    static final class Detail extends Page {
        private final Widgets.Item item;
        private TvCatalog.Detail detail;
        private final List<TvUi.Row> rows = new ArrayList<>();
        private final List<Widgets.Item> shown = new ArrayList<>();
        private Img.ArtView cover;

        Detail(TvActivity tv, Widgets.Item item) { super(tv); this.item = item; }

        @Override void build() {
            rows.clear();
            shown.clear();
            column.centred = true;
            LinearLayout side = new LinearLayout(tv);
            side.setOrientation(LinearLayout.VERTICAL);
            side.setClipChildren(false);
            boolean artist = item.type != null && item.type.contains("artist");
            cover = new Img.ArtView(tv, 14);
            cover.circle = artist;
            cover.onBitmap = tv::tint;
            side.addView(cover, new LinearLayout.LayoutParams(Ui.dp(228), Ui.dp(228)));
            cover.upgradeTo(Widgets.nonEmpty(item.image, ""));
            TextView t = TvUi.label(tv, item.title, 23f, TvUi.TEXT, true);
            t.setSingleLine(false);
            t.setMaxLines(2);
            side.addView(t, TvUi.gap(Ui.dp(260), -2, 0, 18));
            TextView sub = TvUi.label(tv, item.subtitle, 14f, TvUi.TEXT2, false);
            sub.setSingleLine(false);
            sub.setMaxLines(2);
            side.addView(sub, TvUi.gap(Ui.dp(260), -2, 0, 6));
            LinearLayout buttons = new LinearLayout(tv);
            buttons.setClipChildren(false);
            side.addView(buttons, TvUi.gap(-2, -2, 0, 18));
            LayoutParams sl = new LayoutParams(Ui.dp(270), -2, Gravity.START | Gravity.CENTER_VERTICAL);
            sl.leftMargin = Ui.dp(TvUi.SIDE);
            while (getChildCount() > 1) removeViewAt(1);
            addView(side, sl);
            LayoutParams cl = (LayoutParams) column.getLayoutParams();
            cl.leftMargin = Ui.dp(TvUi.SIDE + 292);
            column.setLayoutParams(cl);
            column.content.setPadding(0, Ui.dp(48), Ui.dp(TvUi.SIDE), Ui.dp(60));
            busy(true);
            final int mine = load;
            TvCatalog.detail(tv, item, d -> {
                if (mine != load) return;
                busy(false);
                if (d == null || d.songs.isEmpty() && d.shelves.isEmpty()) {
                    note(Icons.INFO, tv.getString(d == null ? R.string.load_failed : R.string.empty), tv.getString(R.string.retry), this::reload);
                    passFocus(column);
                    return;
                }
                detail = d;
                t.setText(d.title);
                sub.setText(d.meta.isEmpty() ? d.subtitle : d.subtitle.isEmpty() ? d.meta : d.subtitle + " · " + d.meta);
                if (!d.image.isEmpty()) cover.upgradeTo(d.image);
                if (!d.songs.isEmpty()) {
                    TvUi.Pill play = new TvUi.Pill(tv, Icons.PLAY, tv.getString(R.string.play), () -> { tv.started(); d.play(0, false); });
                    buttons.addView(play);
                    buttons.addView(new TvUi.Pill(tv, Icons.SHUFFLE, tv.getString(R.string.shuffle), () -> { tv.started(); d.play(0, true); }), TvUi.gap(-2, -2, 10, 0));
                    passFocus(play);
                }
                fill(artist ? 8 : 80);
                passFocus(column);
                playing();
            });
        }

        private void passFocus(android.view.View to) {
            if (isFocused()) to.requestFocus();
            setFocusable(isFocused());
        }

        /** Long playlists grow as the list is walked down. */
        private void fill(int more) {
            int from = rows.size(), to = Math.min(detail.songs.size(), from + more);
            boolean sameCover = item.type != null && item.type.contains("album");
            for (int i = from; i < to; i++) {
                final int at = i;
                Widgets.Item s = detail.songs.get(i);
                long ms = s.track != null ? s.track.duration : s.raw == null ? 0 : s.raw.optLong("duration_ms");
                TvUi.Row r = new TvUi.Row(tv, Icons.NOTE, sameCover ? null : Widgets.nonEmpty(s.image, ""), s.title, s.subtitle,
                        ms > 0 ? Ui.time(ms) : "", () -> { tv.started(); detail.play(at, false); });
                r.setOnLongClickListener(v -> { tv.songMenu(s); return true; });
                android.view.View.OnFocusChangeListener f = r.getOnFocusChangeListener();
                r.setOnFocusChangeListener((v, on) -> {
                    f.onFocusChange(v, on);
                    if (on && at >= rows.size() - 12 && rows.size() < detail.songs.size()) post(() -> fill(60));
                });
                rows.add(r);
                shown.add(s);
                column.content.addView(r, at, TvUi.gap(-1, -2, 0, 2));
            }
            if (from == 0) for (TvCatalog.Section s : detail.shelves) add(s);
        }

        @Override void playing() {
            for (int i = 0; i < rows.size(); i++) rows.get(i).setCurrent(Widgets.isCurrentTrack(shown.get(i)));
        }
    }

    // ------------------------------------------------------------------ settings
    static final class Settings extends Page {
        Settings(TvActivity tv) { super(tv); }

        @Override void build() {
            column.centred = true;
            column.content.setPadding(Ui.dp(170), Ui.dp(84), Ui.dp(170), Ui.dp(60));
            android.content.SharedPreferences p = MainActivity.prefs(tv);
            head(R.string.link_title);
            row(Icons.DEVICE_PHONE, tv.getString(R.string.link_from_phone), tv.getString(R.string.link_from_phone_sub), "", tv::showLink);

            head(R.string.set_account);
            String s = MainActivity.source(tv);
            row(Icons.CONTENT, tv.getString(R.string.tv_source), null, sourceName(s), tv::chooseSource);
            row(Icons.YTM, tv.getString(R.string.source_ytm), null, YouTubeMusic.signedIn(tv) ? YouTubeMusic.accountLabel(tv) : tv.getString(R.string.not_connected),
                    () -> tv.accountMenu("ytm"));
            row(Icons.SPOTIFY, "Spotify", null, Spotify.loggedIn() ? Widgets.nonEmpty(Spotify.userName, tv.getString(R.string.connected)) : tv.getString(R.string.not_connected),
                    () -> tv.accountMenu("spotify"));
            row(Icons.TIDAL, tv.getString(R.string.source_tidal), null, Tidal.loggedIn() ? Tidal.accountLabel(tv) : tv.getString(R.string.not_connected),
                    () -> tv.accountMenu("tidal"));

            head(R.string.override_group);
            toggle(Icons.OVERRIDE, R.string.override_title, OverrideService.PREF_ENABLED, false, () -> {
                if (OverrideService.enabled(tv) && !OverrideService.hasValidPasskey(tv)) tv.askPasskey();
                tv.syncOverride();
                tv.askLocalNetwork();
            });
            row(Icons.LINK, tv.getString(R.string.override_passkey_title), null,
                    tv.getString(OverrideService.hasValidPasskey(tv) ? R.string.override_passkey_set : R.string.override_passkey_unset), tv::askPasskey);
            row(Icons.DEVICE_TV, tv.getString(R.string.override_own_name), null, DeviceNames.localDeviceName(tv), tv::askName);

            head(R.string.set_playback);
            toggle(Icons.LYRICS, R.string.lyrics, "lyrics", true, null);
            toggle(Icons.YTM, R.string.ytm_adblock, YouTubeMusic.PREF_ADBLOCK, true, YouTubeMusic::syncAdBlock);

            head(R.string.set_about);
            String[] langs = {"system", "ko", "en", "ja"}, names = {tv.getString(R.string.tv_system), "한국어", "English", "日本語"};
            String lang = p.getString("lang", "system");
            int at = Math.max(0, java.util.Arrays.asList(langs).indexOf(lang));
            row(Icons.GLOBE, tv.getString(R.string.set_language), null, names[at], () -> {
                p.edit().putString("lang", langs[(at + 1) % langs.length]).apply();
                tv.recreate();
            });
            row(Icons.DOWNLOAD, tv.getString(R.string.tv_update), null, MainActivity.version(), tv::checkUpdate);
        }

        private String sourceName(String s) {
            return "ytm".equals(s) ? tv.getString(R.string.source_ytm) : "tidal".equals(s) ? tv.getString(R.string.source_tidal)
                    : "local".equals(s) ? tv.getString(R.string.source_local) : "Spotify";
        }

        private void head(int title) {
            TextView t = TvUi.label(tv, tv.getString(title), 14f, TvUi.TEXT2, true);
            column.content.addView(t, TvUi.gap(-1, -2, 14, column.content.getChildCount() == 0 ? 6 : 26));
        }

        private TvUi.Row row(int icon, String title, String sub, String end, Runnable click) {
            TvUi.Row r = new TvUi.Row(tv, icon, null, title, sub, end, click);
            column.content.addView(r, TvUi.gap(-1, -2, 0, 4));
            return r;
        }

        private void toggle(int icon, int title, String pref, boolean def, Runnable changed) {
            android.content.SharedPreferences p = MainActivity.prefs(tv);
            TvUi.Row[] r = new TvUi.Row[1];
            r[0] = row(icon, tv.getString(title), null, onOff(p.getBoolean(pref, def)), () -> {
                boolean on = !p.getBoolean(pref, def);
                p.edit().putBoolean(pref, on).apply();
                r[0].set(onOff(on));
                if (changed != null) changed.run();
            });
        }

        private String onOff(boolean on) { return tv.getString(on ? R.string.eq_state_on : R.string.eq_state_off); }
    }
}
