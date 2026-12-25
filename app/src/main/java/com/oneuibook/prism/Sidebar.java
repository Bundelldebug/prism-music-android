package com.oneuibook.prism;

import android.content.Context;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * Tablet & GoogleBook OS / Desktop sidebar:
 * - On tablets: docked panel with search pill, 4 tabs, and collapsible Library section.
 * - On GoogleBook OS / Desktop (`Ui.desktopUi`): PC-like inset floating Liquid Glass card (18dp radius,
 *   8dp outer margin) with Prism mark, collapsible Library & Unified Playlists, and pinned bottom
 *   source/profile + Settings anchor.
 */
final class Sidebar extends FrameLayout {
    private final MainActivity m;
    private final List<LinearLayout> tabRows = new ArrayList<>();
    private LinearLayout libBox;
    private Icons.IconView libChevron;
    private boolean libOpen = true;

    private final boolean desktop;
    private LinearLayout plBox;
    private Icons.IconView plChevron;
    private boolean plOpen = true;
    private TextView profileName, profileSub, profileAvatar;
    private View cardRoot;

    static float widthFor(int W) {
        if (Ui.desktopUi) return Ui.clamp(W * 0.175f, Ui.dpf(224), Ui.dpf(276));
        return Ui.clamp(W * 0.23f, Ui.dpf(232), Ui.dpf(276));
    }

    Sidebar(MainActivity m) {
        super(m);
        this.m = m;
        this.desktop = Ui.desktopUi;
        setClickable(true);   // touches never fall through to the page beneath

        LinearLayout outerHost;
        outerHost = applyDesktopLook(m);

        ScrollView scroll = new ScrollView(m);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(OVER_SCROLL_NEVER);
        addDesktopFooterSpace(m, outerHost, scroll);

        LinearLayout col = new LinearLayout(m);
        col.setOrientation(LinearLayout.VERTICAL);
        if (desktop) {
            col.setPadding(0, Ui.dp(2), 0, Ui.dp(8));
        } else {
            col.setPadding(Ui.dp(11), Ui.statusInset + Ui.dp(12), Ui.dp(11), m.bottomPadding());
        }
        scroll.addView(col, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        if (!desktop) {
            addTitleAndSearch(m, col);
        }

        // Primary tabs (3 in desktop mode because Settings is pinned to bottom bar; 4 in tablet mode)
        addPrimaryTabs(m, col);

        // "Library" section with a chevron that folds it
        addLibrarySection(m, col);

        addDesktopFooter(m, col, outerHost);
    }

    private LinearLayout applyDesktopLook(MainActivity m) {
        LinearLayout outerHost;
        if (desktop) {
            outerHost = addDesktopCard(m);
        } else {
            setBackgroundColor(Ui.gStyle ? Ui.groupedBg() : (Ui.dark ? 0xFF151517 : 0xFFF3F3F7));
            // Desktop-style hairline right divider separating sidebar from the main content stage
            View divider = new View(m);
            divider.setBackgroundColor(Ui.separator());
            addView(divider, new LayoutParams(Math.max(1, Ui.dp(1)), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END));
            outerHost = new LinearLayout(m);
            outerHost.setOrientation(LinearLayout.VERTICAL);
            addView(outerHost, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        return outerHost;
    }

    private void addDesktopFooter(MainActivity m, LinearLayout col, LinearLayout outerHost) {
        if (desktop) {
            // "Playlists" section (Unified Playlists) mirroring PC sidebar
            addPlaylistSection(m, col);

            // Pinned Bottom Profile / Source Anchor + Settings gear button
            addBottomBar(m, outerHost);
        }
    }

    private LinearLayout addDesktopCard(MainActivity m) {
        LinearLayout outerHost;
        setBackgroundColor(0x00000000);
        int topSafe = Math.max(Ui.statusInset, Ui.captionInset);
        FrameLayout card = new FrameLayout(m);
        cardRoot = card;
        // opaque: through a translucent card its own shadow shows as a square frame inside it
        int fillCol = Ui.gStyle
                ? (Ui.dark ? 0xFF17171A : 0xFFFFFFFF)
                : (Ui.dark ? 0xFF18181C : 0xFFF6F7FB);
        GradientDrawable bg = Ui.round(fillCol, 18f);
        bg.setStroke(Math.max(1, Ui.dp(0.9f)), Ui.dark ? 0x28FFFFFF : 0x18000000);
        card.setBackground(bg);
        card.setElevation(Ui.dpf(6));
        card.setClipToOutline(true);
        card.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), Ui.dpf(18f));
            }
        });
        LayoutParams clp = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        clp.setMargins(Ui.dp(8), topSafe + Ui.dp(8), 0, Math.max(Ui.dp(8), Ui.navInset + Ui.dp(8)));
        addView(card, clp);

        outerHost = new LinearLayout(m);
        outerHost.setOrientation(LinearLayout.VERTICAL);
        outerHost.setPadding(Ui.dp(10), Ui.dp(12), Ui.dp(10), Ui.dp(10));
        card.addView(outerHost, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return outerHost;
    }

    private void addDesktopFooterSpace(MainActivity m, LinearLayout outerHost, ScrollView sv) {
        if (desktop) {
            // Top brand row pinned above scroll area like PC #sidebar .sb-top
            LinearLayout top = new LinearLayout(m);
            top.setGravity(Gravity.CENTER_VERTICAL);
            top.setPadding(Ui.dp(6), 0, Ui.dp(2), Ui.dp(10));
            Icons.IconView mark = new Icons.IconView(m, Icons.PRISM, 18, Ui.ACCENT);
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(Ui.dp(20), Ui.dp(20));
            mlp.rightMargin = Ui.dp(7);
            top.addView(mark, mlp);
            TextView brand = Ui.text(m, m.getString(R.string.app_name), 16.5f, Ui.heavy, Ui.text());
            brand.setLetterSpacing(-0.025f);
            top.addView(brand, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            Icons.IconView close = new Icons.IconView(m, Icons.SIDEBAR, 16, Ui.text2());
            GradientDrawable cb = Ui.round(Ui.dark ? 0x1AFFFFFF : 0x14000000, 100);
            close.setBackground(cb);
            close.setOnClickListener(v -> m.closeSidebar());
            Ui.press(close, 0.9f);
            attachHover(close, cb, Ui.dark ? 0x1AFFFFFF : 0x14000000, Ui.dark ? 0x2EFFFFFF : 0x22000000);
            top.addView(close, new LinearLayout.LayoutParams(Ui.dp(30), Ui.dp(30)));
            outerHost.addView(top, Widgets.MW);
            outerHost.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        } else {
            outerHost.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
    }

    private void addTitleAndSearch(MainActivity m, LinearLayout col) {
        // title row: app name + compact desktop sidebar toggle button
        LinearLayout top = new LinearLayout(m);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(Ui.dp(8), 0, Ui.dp(2), Ui.dp(12));
        top.addView(Ui.text(m, m.getString(R.string.app_name), 19, Ui.bold, Ui.text()), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Icons.IconView close = new Icons.IconView(m, Icons.SIDEBAR, 19, Ui.text());
        GradientDrawable cb = Ui.round(Ui.card(), 100);
        cb.setStroke(Math.max(1, Ui.dp(0.8f)), Ui.dark ? 0x2BFFFFFF : 0x1A000000);
        close.setBackground(cb);
        close.setElevation(Ui.dpf(1.5f));
        close.setOnClickListener(v -> m.closeSidebar());
        Ui.press(close, 0.9f);
        top.addView(close, new LinearLayout.LayoutParams(Ui.dp(38), Ui.dp(38)));
        col.addView(top, Widgets.MW);

        // search field: compact PC-style search pill (desktop puts inline search in DesktopToolbar)
        addSearchField(m, col);
    }

    private void addSearchField(MainActivity m, LinearLayout col) {
        LinearLayout search = new LinearLayout(m);
        search.setGravity(Gravity.CENTER_VERTICAL);
        search.setPadding(Ui.dp(12), 0, Ui.dp(12), 0);
        GradientDrawable sbg = Ui.round(Ui.dark ? 0xFF262629 : 0xFFE6E6EC, 100);
        sbg.setStroke(Math.max(1, Ui.dp(0.6f)), Ui.dark ? 0x1EFFFFFF : 0x10000000);
        search.setBackground(sbg);
        search.addView(new Icons.IconView(m, Icons.SEARCH, 16, Ui.text2()), new LinearLayout.LayoutParams(Ui.dp(20), Ui.dp(20)));
        TextView hint = Ui.text(m, m.getString(R.string.search), 14.5f, Ui.regular, Ui.text2());
        hint.setPadding(Ui.dp(8), 0, 0, 0);
        search.addView(hint);
        search.setOnClickListener(v -> m.sidebarSearch());
        Ui.press(search, 0.97f);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(38));
        slp.bottomMargin = Ui.dp(14);
        col.addView(search, slp);
    }

    private void addPrimaryTabs(MainActivity m, LinearLayout col) {
        int[] titles = {R.string.tab_home, R.string.tab_explore, R.string.tab_library, R.string.tab_settings};
        int tabCount = desktop ? 3 : 4;
        for (int i = 0; i < tabCount; i++) {
            final int idx = i;
            LinearLayout r = row(Dock.TAB_ICONS[i], m.getString(titles[i]), v -> m.sidebarTab(idx));
            tabRows.add(r);
            col.addView(r, rowLp());
        }
    }

    private void addLibrarySection(MainActivity m, LinearLayout col) {
        LinearLayout head = new LinearLayout(m);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(Ui.dp(10), Ui.dp(desktop ? 15 : 22), Ui.dp(10), Ui.dp(5));
        head.addView(Ui.text(m, m.getString(R.string.tab_library), desktop ? 11.5f : 13, desktop ? Ui.bold : Ui.medium, Ui.text2()),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        libChevron = new Icons.IconView(m, Icons.CHEVRON, desktop ? 12 : 14, Ui.text2());
        libChevron.setRotation(90);
        head.addView(libChevron, new LinearLayout.LayoutParams(Ui.dp(18), Ui.dp(18)));
        head.setOnClickListener(v -> toggleLibrary());
        col.addView(head, Widgets.MW);
        libBox = new LinearLayout(m);
        libBox.setOrientation(LinearLayout.VERTICAL);
        col.addView(libBox, Widgets.MW);
        buildLibrary();
    }

    private void addPlaylistSection(MainActivity m, LinearLayout col) {
        LinearLayout pHead = new LinearLayout(m);
        pHead.setGravity(Gravity.CENTER_VERTICAL);
        pHead.setPadding(Ui.dp(10), Ui.dp(15), Ui.dp(10), Ui.dp(5));
        pHead.addView(Ui.text(m, m.getString(R.string.lib_playlists), 11.5f, Ui.bold, Ui.text2()),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        plChevron = new Icons.IconView(m, Icons.CHEVRON, 12, Ui.text2());
        plChevron.setRotation(90);
        pHead.addView(plChevron, new LinearLayout.LayoutParams(Ui.dp(18), Ui.dp(18)));
        pHead.setOnClickListener(v -> togglePlaylists());
        col.addView(pHead, Widgets.MW);
        plBox = new LinearLayout(m);
        plBox.setOrientation(LinearLayout.VERTICAL);
        col.addView(plBox, Widgets.MW);
        refreshPlaylists();
    }

    private void addBottomBar(MainActivity m, LinearLayout outerHost) {
        View sep = new View(m);
        sep.setBackgroundColor(Ui.separator());
        LinearLayout.LayoutParams sepLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(0.8f)));
        sepLp.topMargin = Ui.dp(8);
        sepLp.bottomMargin = Ui.dp(8);
        outerHost.addView(sep, sepLp);

        LinearLayout bottomBar = new LinearLayout(m);
        bottomBar.setGravity(Gravity.CENTER_VERTICAL);
        addProfileButton(m, bottomBar);

        Icons.IconView gear = new Icons.IconView(m, Icons.SETTINGS, 16, Ui.text2());
        GradientDrawable gBg = Ui.round(0x00000000, 9f);
        gear.setBackground(gBg);
        attachHover(gear, gBg, 0x00000000, Ui.dark ? 0x14FFFFFF : 0x0B000000);
        gear.setOnClickListener(v -> m.sidebarTab(3));
        LinearLayout.LayoutParams gearLp = new LinearLayout.LayoutParams(Ui.dp(32), Ui.dp(32));
        gearLp.leftMargin = Ui.dp(4);
        bottomBar.addView(gear, gearLp);

        outerHost.addView(bottomBar, Widgets.MW);
        refreshProfile();
    }

    private void addProfileButton(MainActivity m, LinearLayout bottomBar) {

        LinearLayout profBtn = new LinearLayout(m);
        profBtn.setGravity(Gravity.CENTER_VERTICAL);
        profBtn.setPadding(Ui.dp(6), Ui.dp(5), Ui.dp(6), Ui.dp(5));
        GradientDrawable pBg = Ui.round(0x00000000, 11f);
        profBtn.setBackground(pBg);
        attachHover(profBtn, pBg, 0x00000000, Ui.dark ? 0x14FFFFFF : 0x0B000000);

        profileAvatar = new TextView(m);
        profileAvatar.setGravity(Gravity.CENTER);
        profileAvatar.setTextSize(11f);
        profileAvatar.setTypeface(Ui.heavy);
        profileAvatar.setTextColor(0xFFFFFFFF);
        GradientDrawable avBg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{Ui.ACCENT, Ui.alpha(Ui.ACCENT, 0.72f)});
        avBg.setShape(GradientDrawable.OVAL);
        profileAvatar.setBackground(avBg);
        LinearLayout.LayoutParams avLp = new LinearLayout.LayoutParams(Ui.dp(28), Ui.dp(28));
        avLp.rightMargin = Ui.dp(9);
        profBtn.addView(profileAvatar, avLp);

        LinearLayout meta = new LinearLayout(m);
        meta.setOrientation(LinearLayout.VERTICAL);
        profileName = Ui.text(m, "", 12.5f, Ui.bold, Ui.text());
        profileSub = Ui.text(m, "", 10.5f, Ui.regular, Ui.text2());
        meta.addView(profileName, Widgets.MW);
        meta.addView(profileSub, Widgets.MW);
        profBtn.addView(meta, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        profBtn.setOnClickListener(v -> {
            float[] o = Glass.abs(profBtn);
            m.onHeaderButton(m.sourceIcon(), new RectF(o[0], o[1], o[0] + profBtn.getWidth(), o[1] + profBtn.getHeight()));
        });
        bottomBar.addView(profBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
    }

    void refreshProfile() {
        if (!desktop || profileName == null || profileSub == null || profileAvatar == null) return;
        String name, sub, initial;
        if (m.isYtmSource()) {
            name = YouTubeMusic.signedIn(m) ? YouTubeMusic.accountLabel(m) : "YouTube Music";
            sub = "YouTube Music";
            initial = "Y";
        } else if (m.isTidalSource()) {
            name = Tidal.loggedIn() ? Tidal.accountLabel(m) : "TIDAL";
            sub = "TIDAL";
            initial = "T";
        } else if (m.isSpotifySource()) {
            name = Spotify.loggedIn() ? Widgets.nonEmpty(Spotify.userName, "Spotify") : "Spotify";
            sub = Spotify.loggedIn() ? "Spotify" : m.getString(R.string.not_connected);
            initial = name.isEmpty() ? "S" : name.substring(0, 1).toUpperCase(java.util.Locale.US);
        } else {
            name = m.getString(R.string.source_local);
            sub = m.getString(R.string.tab_library);
            initial = "P";
        }
        profileName.setText(name);
        profileSub.setText(sub);
        profileAvatar.setText(initial);
    }

    void refreshPlaylists() {
        if (!desktop || plBox == null) return;
        plBox.removeAllViews();
        List<UnifiedPlaylist.Playlist> pls = UnifiedPlaylist.list(m);
        for (UnifiedPlaylist.Playlist pl : pls) {
            if (pl == null) continue;
            plBox.addView(row(Icons.QUEUE, pl.name, v -> m.push(new Pages.UnifiedPlaylistDetailPage(m, pl.id))), rowLp());
        }
        if (pls.isEmpty()) {
            TextView empty = Ui.text(m, m.getString(R.string.upl_empty), 11.5f, Ui.regular, Ui.text2());
            empty.setPadding(Ui.dp(10), Ui.dp(4), Ui.dp(10), Ui.dp(4));
            plBox.addView(empty, Widgets.MW);
        }
    }

    /** Library shortcuts follow the music source (Spotify lists or on-device songs). */
    void buildLibrary() {
        libBox.removeAllViews();
        if (m.isLocalSource()) {
            libBox.addView(row(Icons.RECAP, m.getString(R.string.recap_local), v -> m.push(new Pages.RecapPage(m, true))), rowLp());
            libBox.addView(row(Icons.NOTE, m.getString(R.string.all_songs), v -> m.openLibrarySection("all")), rowLp());
            libBox.addView(row(Icons.ALBUM, m.getString(R.string.lib_albums), v -> m.openLibrarySection("lalbums")), rowLp());
            libBox.addView(row(Icons.ARTIST, m.getString(R.string.lib_artists), v -> m.openLibrarySection("lartists")), rowLp());
            return;
        }
        if (m.isYtmSource()) {
            libBox.addView(row(Icons.RECAP, m.getString(R.string.recap_ytm), v -> m.push(new Pages.RecapPage(m, 1))), rowLp());
            libBox.addView(row(Icons.HEART, m.getString(R.string.lib_liked), v -> m.push(new Pages.YtmListPage(m, m.getString(R.string.lib_liked), "VLLM"))), rowLp());
            libBox.addView(row(Icons.QUEUE, m.getString(R.string.lib_playlists), v -> m.push(new Pages.YtmListPage(m, m.getString(R.string.lib_playlists), "FEmusic_liked_playlists"))), rowLp());
            libBox.addView(row(Icons.ALBUM, m.getString(R.string.lib_albums), v -> m.push(new Pages.YtmListPage(m, m.getString(R.string.lib_albums), "FEmusic_liked_albums"))), rowLp());
            libBox.addView(row(Icons.ARTIST, m.getString(R.string.lib_artists), v -> m.push(new Pages.YtmListPage(m, m.getString(R.string.lib_artists), "FEmusic_library_corpus_track_artists"))), rowLp());
            libBox.addView(row(Icons.CLOCK, m.getString(R.string.lib_recent), v -> m.push(new Pages.YtmListPage(m, m.getString(R.string.lib_recent), "FEmusic_history"))), rowLp());
            return;
        }
        if (m.isTidalSource()) {
            libBox.addView(row(Icons.HEART, m.getString(R.string.lib_liked), v -> m.push(new Pages.TidalListPage(m, m.getString(R.string.lib_liked), "tracks"))), rowLp());
            libBox.addView(row(Icons.QUEUE, m.getString(R.string.lib_playlists), v -> m.push(new Pages.TidalListPage(m, m.getString(R.string.lib_playlists), "playlists"))), rowLp());
            libBox.addView(row(Icons.ALBUM, m.getString(R.string.lib_albums), v -> m.push(new Pages.TidalListPage(m, m.getString(R.string.lib_albums), "albums"))), rowLp());
            libBox.addView(row(Icons.ARTIST, m.getString(R.string.lib_artists), v -> m.push(new Pages.TidalListPage(m, m.getString(R.string.lib_artists), "artists"))), rowLp());
            return;
        }
        libBox.addView(row(Icons.RECAP, m.getString(R.string.recap_spotify), v -> m.push(new Pages.RecapPage(m, false))), rowLp());
        libBox.addView(row(Icons.HEART, m.getString(R.string.lib_liked), v -> m.openLibrarySection("liked")), rowLp());
        libBox.addView(row(Icons.QUEUE, m.getString(R.string.lib_playlists), v -> m.openLibrarySection("playlists")), rowLp());
        libBox.addView(row(Icons.ALBUM, m.getString(R.string.lib_albums), v -> m.openLibrarySection("albums")), rowLp());
        libBox.addView(row(Icons.ARTIST, m.getString(R.string.lib_artists), v -> m.openLibrarySection("artists")), rowLp());
        libBox.addView(row(Icons.CLOCK, m.getString(R.string.lib_recent), v -> m.openLibrarySection("recent")), rowLp());
    }

    private void toggleLibrary() {
        libOpen = !libOpen;
        libChevron.animate().rotation(libOpen ? 90 : 0).setDuration(240).setInterpolator(Ui.EMPHASIZED).start();
        if (libOpen) {
            libBox.setVisibility(VISIBLE);
            libBox.setAlpha(0f);
            libBox.setTranslationY(-Ui.dpf(8));
            libBox.animate().alpha(1f).translationY(0).setDuration(260).setInterpolator(Ui.EMPHASIZED).withEndAction(null).start();
        } else {
            libBox.animate().alpha(0f).translationY(-Ui.dpf(8)).setDuration(180).setInterpolator(Ui.EMPHASIZED)
                    .withEndAction(() -> libBox.setVisibility(GONE)).start();
        }
    }

    private void togglePlaylists() {
        if (plBox == null || plChevron == null) return;
        plOpen = !plOpen;
        plChevron.animate().rotation(plOpen ? 90 : 0).setDuration(240).setInterpolator(Ui.EMPHASIZED).start();
        if (plOpen) {
            plBox.setVisibility(VISIBLE);
            plBox.setAlpha(0f);
            plBox.setTranslationY(-Ui.dpf(8));
            plBox.animate().alpha(1f).translationY(0).setDuration(260).setInterpolator(Ui.EMPHASIZED).withEndAction(null).start();
        } else {
            plBox.animate().alpha(0f).translationY(-Ui.dpf(8)).setDuration(180).setInterpolator(Ui.EMPHASIZED)
                    .withEndAction(() -> plBox.setVisibility(GONE)).start();
        }
    }

    private LinearLayout.LayoutParams rowLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(desktop ? 34 : 40));
        lp.bottomMargin = Ui.dp(2);
        return lp;
    }

    private LinearLayout row(int icon, String title, View.OnClickListener click) {
        LinearLayout r = new LinearLayout(getContext());
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(Ui.dp(10), 0, Ui.dp(10), 0);
        r.addView(new Icons.IconView(getContext(), icon, desktop ? 17 : 19, Ui.ACCENT),
                new LinearLayout.LayoutParams(Ui.dp(desktop ? 19 : 22), Ui.dp(desktop ? 19 : 22)));
        TextView t = Ui.text(getContext(), title, desktop ? 13.5f : 15, Ui.regular, Ui.text());
        t.setPadding(Ui.dp(desktop ? 9 : 12), 0, 0, 0);
        r.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        r.setOnClickListener(click);
        GradientDrawable hoverBg = Ui.round(0x00000000, desktop ? 9f : 100f);
        r.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(Ui.pressed()), hoverBg, Ui.round(0xFFFFFFFF, desktop ? 9f : 100f)));
        if (desktop) attachHover(r, hoverBg, 0x00000000, Ui.dark ? 0x12FFFFFF : 0x0B000000);
        return r;
    }

    private static void attachHover(View v, GradientDrawable bg, int normalCol, int hoverCol) {
        v.setOnHoverListener((view, ev) -> {
            if (ev.getActionMasked() == MotionEvent.ACTION_HOVER_ENTER) bg.setColor(hoverCol);
            else if (ev.getActionMasked() == MotionEvent.ACTION_HOVER_EXIT) bg.setColor(normalCol);
            return false;
        });
    }

    /** Highlights the current tab with a capsule (accent-tinted in G style, grey in A style). */
    void setSelected(int tab) {
        for (int i = 0; i < tabRows.size(); i++) {
            LinearLayout row = tabRows.get(i);
            boolean on = i == tab;
            int selCol = Ui.gStyle ? Ui.alpha(Ui.ACCENT, Ui.dark ? 0.25f : 0.15f) : (Ui.dark ? 0x26FFFFFF : 0x16000000);
            float rad = desktop ? 9f : 100f;
            GradientDrawable base = Ui.round(on ? selCol : 0x00000000, rad);
            row.setBackground(new android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(Ui.pressed()), base, Ui.round(0xFFFFFFFF, rad)));
            if (desktop) attachHover(row, base, on ? selCol : 0x00000000, on ? selCol : (Ui.dark ? 0x12FFFFFF : 0x0B000000));
            TextView t = (TextView) row.getChildAt(1);
            t.setTypeface(on ? Ui.bold : Ui.regular);
            t.setTextColor(on && Ui.gStyle ? Ui.ACCENT : Ui.text());
        }
    }
}
