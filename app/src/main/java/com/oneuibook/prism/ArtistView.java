package com.oneuibook.prism;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/**
 * B1C2 (Item 6): Complete mobile & large-screen Artist Page overhaul matching Photos 2–5
 * across both Dark and Light modes. Shared by Spotify, YouTube Music, TIDAL, and Local Music.
 */
final class ArtistView {
    private ArtistView() {}

    static final class Callbacks {
        Runnable onPlay;
        Runnable onShuffle;
        Runnable onStar;
        boolean starActive;
        boolean showStar = true;
        java.util.function.Consumer<Widgets.Item> onOpenItem;
        java.util.function.Consumer<Widgets.Item> onAddLatest;
        java.util.function.BiConsumer<List<Widgets.Item>, Integer> onPlayTrack;
        java.util.function.BiConsumer<Widgets.Item, View> onTrackMenu;

        Callbacks copy() {
            Callbacks c = new Callbacks();
            c.onPlay = onPlay;
            c.onShuffle = onShuffle;
            c.onStar = onStar;
            c.starActive = starActive;
            c.showStar = showStar;
            c.onOpenItem = onOpenItem;
            c.onAddLatest = onAddLatest;
            c.onPlayTrack = onPlayTrack;
            c.onTrackMenu = onTrackMenu;
            return c;
        }
    }

    /** The photo starts at the very top of the screen; only the desktop window keeps its toolbar clear of it. */
    static boolean fullBleed(MainActivity m) { return !(Ui.desktopUi && isWide(m)); }

    static boolean isWide(MainActivity m) {
        int w = Ui.screenW - m.sideInset() - m.contentInsetPx();
        return w / Ui.density >= 600f;
    }

    /** Updates the circular star/follow/subscribe button visually in place without rebuilding the hero. */
    static void updateStar(View root, boolean active) {
        if (root == null) return;
        View star = root.findViewWithTag("artist_star_btn");
        if (!(star instanceof FrameLayout)) return;
        FrameLayout box = (FrameLayout) star;
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(active ? Ui.alpha(Ui.ACCENT, 0.94f) : (Ui.dark ? 0x33FFFFFF : 0x1A000000));
        bg.setStroke(Math.max(1, Ui.dp(1f)), active ? 0x00000000 : (Ui.dark ? 0x44FFFFFF : 0x26000000));
        box.setBackground(bg);
        if (box.getChildCount() > 0 && box.getChildAt(0) instanceof Icons.IconView) {
            Icons.IconView iv = (Icons.IconView) box.getChildAt(0);
            iv.icon = active ? Icons.STAR_FILL : Icons.STAR;
            iv.color = active ? 0xFFFFFFFF : Ui.text();
            iv.invalidate();
        }
    }

    /** Builds the full-bleed hero + 3 circular action buttons + optional Latest Release card. */
    static View buildHero(MainActivity m, String name, String imageUrl, String subtitleMeta,
                          Widgets.Item latest, boolean latestIsSingle, Callbacks cb) {
        int estW = Math.max(Ui.dp(240), Ui.screenW - m.sideInset() - m.contentInsetPx());
        boolean wide = isWide(m);
        LinearLayout wrap = new LinearLayout(m);
        wrap.setOrientation(LinearLayout.VERTICAL);

        if (wide) {
            int H = Ui.statusInset + Math.min(Ui.dp(340), (int) (Ui.screenH * 0.44f));
            FrameLayout hero = new FrameLayout(m);
            addHeroArtAndFade(m, hero, imageUrl, true);
            LinearLayout row = new LinearLayout(m);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.BOTTOM);
            row.setPadding(Ui.dp(28), Ui.statusInset + Ui.dp(24), Ui.dp(28), Ui.dp(24));

            LinearLayout left = new LinearLayout(m);
            left.setOrientation(LinearLayout.VERTICAL);
            TextView tv = Ui.text(m, Widgets.nonEmpty(name, m.getString(R.string.artist)), 40, Ui.heavy, 0xFFFFFFFF);
            tv.setSingleLine(false);
            tv.setMaxLines(2);
            tv.setShadowLayer(Ui.dpf(10), 0f, Ui.dpf(2), 0x88000000);
            left.addView(tv, Widgets.MW);
            if (subtitleMeta != null && !subtitleMeta.isEmpty()) {
                TextView sub = Ui.text(m, subtitleMeta, 13.5f, Ui.medium, 0xE0FFFFFF);
                sub.setPadding(0, Ui.dp(4), 0, 0);
                sub.setShadowLayer(Ui.dpf(6), 0f, Ui.dpf(1), 0x77000000);
                left.addView(sub, Widgets.MW);
            }
            LinearLayout btns = buildActionCircles(m, cb, true);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.topMargin = Ui.dp(16);
            left.addView(btns, blp);
            row.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            if (latest != null) {
                View lc = buildLatestCard(m, latest, latestIsSingle, true, cb);
                LinearLayout.LayoutParams lcp = new LinearLayout.LayoutParams(Ui.dp(320), ViewGroup.LayoutParams.WRAP_CONTENT);
                lcp.leftMargin = Ui.dp(20);
                row.addView(lc, lcp);
            }
            hero.addView(row, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            wrap.addView(hero, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, H));
            return wrap;
        }

        // Phone layout matching Photo 2 — full-bleed top hero, readable title in both dark & light mode
        int H = Math.max(Ui.dp(310), Math.min((int) (estW * 0.90f), Ui.dp(410)));
        FrameLayout hero = new FrameLayout(m);
        addHeroArtAndFade(m, hero, imageUrl, false);
        LinearLayout overlay = new LinearLayout(m);
        overlay.setOrientation(LinearLayout.VERTICAL);
        overlay.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM);
        overlay.setPadding(Ui.dp(24), 0, Ui.dp(24), Ui.dp(10));

        TextView tv = Ui.text(m, Widgets.nonEmpty(name, m.getString(R.string.artist)), 32, Ui.heavy, Ui.dark ? 0xFFFFFFFF : Ui.text());
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(false);
        tv.setMaxLines(2);
        if (Ui.dark) tv.setShadowLayer(Ui.dpf(12), 0f, Ui.dpf(2), 0x66000000);
        overlay.addView(tv, Widgets.MW);
        if (subtitleMeta != null && !subtitleMeta.isEmpty()) {
            TextView sub = Ui.text(m, subtitleMeta, 13, Ui.medium, Ui.dark ? 0xCCFFFFFF : Ui.text2());
            sub.setGravity(Gravity.CENTER);
            sub.setPadding(0, Ui.dp(4), 0, 0);
            overlay.addView(sub, Widgets.MW);
        }
        hero.addView(overlay, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        wrap.addView(hero, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, H));

        LinearLayout btns = buildActionCircles(m, cb, false);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.gravity = Gravity.CENTER_HORIZONTAL;
        blp.topMargin = Ui.dp(14);
        blp.bottomMargin = Ui.dp(18);
        wrap.addView(btns, blp);

        if (latest != null) {
            View lc = buildLatestCard(m, latest, latestIsSingle, false, cb);
            LinearLayout.LayoutParams lcp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lcp.setMargins(Ui.dp(16), 0, Ui.dp(16), Ui.dp(8));
            wrap.addView(lc, lcp);
        }
        return wrap;
    }

    private static void addHeroArtAndFade(Context c, FrameLayout hero, String url, boolean wideDarkScrim) {
        Img.ArtView art = new Img.ArtView(c, 0);
        art.placeholderIcon = Icons.ARTIST;
        art.cropBiasY = 0.18f;
        if (url != null && !url.isEmpty()) art.setUrl(url);
        hero.addView(art, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        View fade = new View(c);
        int[] cols;
        if (wideDarkScrim) {
            // Guaranteed readable scrim on wide hero in both Dark and Light themes, soft blend at bottom
            cols = new int[]{0x38000000, 0x0A000000, 0x62000000, 0xC4000000};
        } else {
            int bg = Ui.bg();
            int trans = bg & 0x00FFFFFF;
            cols = new int[]{0x38000000, trans, Ui.alpha(bg, 0.35f), Ui.alpha(bg, 0.85f), bg};
        }
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, cols);
        fade.setBackground(g);
        hero.addView(fade, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    static LinearLayout buildActionCircles(Context c, Callbacks cb, boolean onDarkHero) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        View shuf = circleBtn(c, Icons.SHUFFLE, 48, 20, false, false, onDarkHero, v -> { if (cb.onShuffle != null) cb.onShuffle.run(); });
        row.addView(shuf, new LinearLayout.LayoutParams(Ui.dp(48), Ui.dp(48)));

        View play = circleBtn(c, Icons.PLAY_SMALL, 66, 28, true, false, onDarkHero, v -> { if (cb.onPlay != null) cb.onPlay.run(); });
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(Ui.dp(66), Ui.dp(66));
        plp.leftMargin = Ui.dp(14);
        plp.rightMargin = Ui.dp(14);
        row.addView(play, plp);

        if (cb.showStar) {
            View star = circleBtn(c, cb.starActive ? Icons.STAR_FILL : Icons.STAR, 48, 20, false, cb.starActive, onDarkHero,
                    v -> { if (cb.onStar != null) cb.onStar.run(); });
            star.setTag("artist_star_btn");
            row.addView(star, new LinearLayout.LayoutParams(Ui.dp(48), Ui.dp(48)));
        }
        return row;
    }

    private static View circleBtn(Context c, int icon, int sizeDp, int iconDp, boolean primary, boolean active, boolean onDarkHero, View.OnClickListener click) {
        FrameLayout box = new FrameLayout(c);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        int ink;
        if (primary) {
            // White play circle on dark hero/dark theme; dark/accent play circle on light theme so it never vanishes
            boolean useWhite = onDarkHero || Ui.dark;
            bg.setColor(useWhite ? 0xFFFFFFFF : Ui.text());
            ink = useWhite ? 0xFF111111 : 0xFFFFFFFF;
            box.setElevation(Ui.dpf(6));
        } else {
            boolean darkSurface = onDarkHero || Ui.dark;
            bg.setColor(active ? Ui.alpha(Ui.ACCENT, 0.94f) : (darkSurface ? 0x33FFFFFF : 0x1A000000));
            bg.setStroke(Math.max(1, Ui.dp(1f)), active ? 0x00000000 : (darkSurface ? 0x44FFFFFF : 0x26000000));
            ink = active ? 0xFFFFFFFF : (onDarkHero ? 0xFFFFFFFF : Ui.text());
        }
        box.setBackground(bg);
        Icons.IconView iv = new Icons.IconView(c, icon, iconDp, ink);
        box.addView(iv, new FrameLayout.LayoutParams(Ui.dp(sizeDp), Ui.dp(sizeDp), Gravity.CENTER));
        box.setOnClickListener(click);
        Ui.press(box, 0.91f);
        return box;
    }

    static View buildLatestCard(Context c, Widgets.Item latest, boolean isSingle, boolean onHero, Callbacks cb) {
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(Ui.dp(12), Ui.dp(12), Ui.dp(14), Ui.dp(12));
        GradientDrawable bg = Ui.round(onHero ? 0x38000000 : (Ui.dark ? 0xFF1E1F22 : Ui.card()), 22);
        bg.setStroke(Math.max(1, Ui.dp(0.8f)), onHero ? 0x44FFFFFF : Ui.separator());
        card.setBackground(bg);

        Img.ArtView art = new Img.ArtView(c, 12);
        art.setUrl(latest.image);
        card.addView(art, new LinearLayout.LayoutParams(Ui.dp(76), Ui.dp(76)));

        LinearLayout info = new LinearLayout(c);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setPadding(Ui.dp(14), 0, Ui.dp(10), 0);
        int fg = onHero ? 0xFFFFFFFF : Ui.text();
        int fg2 = onHero ? 0xD8FFFFFF : Ui.text2();
        if (latest.caption != null && !latest.caption.isEmpty()) {
            info.addView(Ui.text(c, latest.caption, 12.5f, Ui.medium, fg2), Widgets.MW);
        }
        TextView ttl = Ui.text(c, Widgets.nonEmpty(latest.title, ""), 16, Ui.bold, fg);
        ttl.setSingleLine(true);
        ttl.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(ttl, Widgets.MW);
        info.addView(Ui.text(c, c.getString(isSingle ? R.string.latest_single : R.string.latest_album), 12.5f, Ui.regular, fg2), Widgets.MW);
        card.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        FrameLayout plus = new FrameLayout(c);
        GradientDrawable pbg = new GradientDrawable();
        pbg.setShape(GradientDrawable.OVAL);
        pbg.setColor(onHero ? 0x33FFFFFF : Ui.chip());
        plus.setBackground(pbg);
        plus.addView(new Icons.IconView(c, Icons.PLUS, 18, fg), new FrameLayout.LayoutParams(Ui.dp(38), Ui.dp(38), Gravity.CENTER));
        plus.setOnClickListener(v -> {
            if (cb.onAddLatest != null) cb.onAddLatest.accept(latest);
            else if (cb.onOpenItem != null) cb.onOpenItem.accept(latest);
        });
        card.addView(plus, new LinearLayout.LayoutParams(Ui.dp(38), Ui.dp(38)));

        card.setOnClickListener(v -> { if (cb.onOpenItem != null) cb.onOpenItem.accept(latest); });
        Ui.press(card, 0.97f);
        return card;
    }

    /** Multi-column 4-row peeking horizontal list for 인기 음악 (Photo 2) with optional "Show all" expansion. */
    static void addPopularTracks(MainActivity m, LinearLayout host, List<Widgets.Item> tracks, Callbacks cb) {
        if (tracks == null || tracks.isEmpty()) return;
        LinearLayout head = new LinearLayout(m);
        head.setGravity(Gravity.CENTER_VERTICAL);
        View sec = Widgets.section(m, m.getString(R.string.popular_music));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (sec.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) sec.getLayoutParams();
            slp.setMargins(mlp.leftMargin, mlp.topMargin, mlp.rightMargin, mlp.bottomMargin);
        }
        head.addView(sec, slp);
        final boolean hasMore = tracks.size() > 20;
        final LinearLayout expandedBox = new LinearLayout(m);
        expandedBox.setOrientation(LinearLayout.VERTICAL);
        expandedBox.setVisibility(View.GONE);
        if (hasMore) {
            TextView showAll = Ui.text(m, m.getString(R.string.show_all), 14, Ui.semibold, Ui.ACCENT);
            showAll.setPadding(Ui.dp(16), Ui.dp(10), Ui.dp(16), Ui.dp(10));
            showAll.setOnClickListener(v -> {
                boolean open = expandedBox.getVisibility() == View.VISIBLE;
                if (!open && expandedBox.getChildCount() == 0) {
                    for (int i = 20; i < tracks.size(); i++) {
                        final int idx = i;
                        final Widgets.Item tr = tracks.get(i);
                        expandedBox.addView(Widgets.trackRow(m, tr, 0,
                                rv -> { if (cb.onPlayTrack != null) cb.onPlayTrack.accept(tracks, idx); },
                                rv -> { if (cb.onTrackMenu != null) cb.onTrackMenu.accept(tr, rv); }), Widgets.MW);
                    }
                }
                expandedBox.setVisibility(open ? View.GONE : View.VISIBLE);
            });
            head.addView(showAll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        host.addView(head, Widgets.MW);

        HorizontalScrollView hsv = new HorizontalScrollView(m);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(m);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(Ui.dp(16), 0, Ui.dp(16), Ui.dp(8));

        int availW = Math.max(Ui.dp(240), Ui.screenW - m.sideInset() - m.contentInsetPx());
        int colW = isWide(m) ? Math.min(Ui.dp(360), (int) (availW * 0.44f)) : (int) (availW * 0.86f);
        int maxItems = Math.min(tracks.size(), 20);
        for (int start = 0; start < maxItems; start += 4) {
            LinearLayout col = new LinearLayout(m);
            col.setOrientation(LinearLayout.VERTICAL);
            int end = Math.min(start + 4, maxItems);
            for (int i = start; i < end; i++) {
                final int idx = i;
                final Widgets.Item tr = tracks.get(i);
                LinearLayout item = new LinearLayout(m);
                item.setGravity(Gravity.CENTER_VERTICAL);
                item.setPadding(Ui.dp(4), Ui.dp(5), Ui.dp(2), Ui.dp(5));
                Img.ArtView art = new Img.ArtView(m, 8);
                art.setUrl(tr.image);
                item.addView(art, new LinearLayout.LayoutParams(Ui.dp(50), Ui.dp(50)));
                LinearLayout meta = new LinearLayout(m);
                meta.setOrientation(LinearLayout.VERTICAL);
                meta.setPadding(Ui.dp(12), 0, Ui.dp(4), 0);
                meta.addView(Ui.text(m, Widgets.nonEmpty(tr.title, ""), 15, Ui.semibold, Ui.text()), Widgets.MW);
                meta.addView(Ui.text(m, Widgets.nonEmpty(tr.subtitle, ""), 13, Ui.regular, Ui.text2()), Widgets.MW);
                item.addView(meta, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                FrameLayout moreWrap = new FrameLayout(m);
                moreWrap.addView(new Icons.IconView(m, Icons.MORE_VERT, 18, Ui.text2()), new FrameLayout.LayoutParams(Ui.dp(44), Ui.dp(44), Gravity.CENTER));
                moreWrap.setBackground(Widgets.ripple());
                moreWrap.setOnClickListener(v -> { if (cb.onTrackMenu != null) cb.onTrackMenu.accept(tr, v); });
                item.addView(moreWrap, new LinearLayout.LayoutParams(Ui.dp(44), Ui.dp(44)));
                item.setBackground(Widgets.ripple());
                item.setOnClickListener(v -> { if (cb.onPlayTrack != null) cb.onPlayTrack.accept(tracks, idx); });
                col.addView(item, Widgets.MW);
            }
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(colW, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.rightMargin = Ui.dp(14);
            row.addView(col, clp);
        }
        hsv.addView(row);
        host.addView(hsv, Widgets.MW);
        if (hasMore) host.addView(expandedBox, Widgets.MW);
    }

    /** Wide 16:9 video card carousel (Photo 4). */
    static void addVideoShelf(MainActivity m, LinearLayout host, String title, List<Widgets.Item> items, Callbacks cb) {
        if (items == null || items.isEmpty()) return;
        host.addView(Widgets.section(m, title));
        LinearLayout rail = Widgets.rail(host, 12);
        int cw = Ui.dp(236), ch = Ui.dp(132);
        for (int i = 0; i < items.size(); i++) {
            final int idx = i;
            final Widgets.Item it = items.get(i);
            LinearLayout card = new LinearLayout(m);
            card.setOrientation(LinearLayout.VERTICAL);
            Img.ArtView art = new Img.ArtView(m, 14);
            art.setUrl(it.image);
            card.addView(art, new LinearLayout.LayoutParams(cw, ch));
            TextView ttl = Ui.text(m, Widgets.nonEmpty(it.title, ""), 14, Ui.semibold, Ui.text());
            ttl.setPadding(0, Ui.dp(8), 0, 0);
            card.addView(ttl, Widgets.MW);
            if (it.subtitle != null && !it.subtitle.isEmpty()) {
                card.addView(Ui.text(m, it.subtitle, 12.5f, Ui.regular, Ui.text2()), Widgets.MW);
            }
            card.setOnClickListener(v -> {
                if (it.track != null && cb.onPlayTrack != null) cb.onPlayTrack.accept(items, idx);
                else if (cb.onOpenItem != null) cb.onOpenItem.accept(it);
            });
            Ui.press(card, 0.96f);
            Widgets.addToRail(rail, card, cw);
        }
    }

    /** Artist Info pill chips + expandable bio (Photo 5). */
    static void addInfoSection(MainActivity m, LinearLayout host, List<String> chips, String bio) {
        if ((chips == null || chips.isEmpty()) && (bio == null || bio.trim().isEmpty())) return;
        host.addView(Widgets.section(m, m.getString(R.string.artist_info)));
        if (chips != null && !chips.isEmpty()) {
            HorizontalScrollView hsv = new HorizontalScrollView(m);
            hsv.setHorizontalScrollBarEnabled(false);
            LinearLayout row = new LinearLayout(m);
            row.setPadding(Ui.dp(16), Ui.dp(2), Ui.dp(16), Ui.dp(10));
            for (String label : chips) {
                if (label == null || label.trim().isEmpty()) continue;
                TextView pill = Ui.text(m, label, 13, Ui.semibold, Ui.text());
                pill.setPadding(Ui.dp(14), Ui.dp(9), Ui.dp(14), Ui.dp(9));
                pill.setBackground(Ui.round(Ui.chip(), 100));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.rightMargin = Ui.dp(8);
                row.addView(pill, lp);
            }
            hsv.addView(row);
            host.addView(hsv, Widgets.MW);
        }
        if (bio != null && !bio.trim().isEmpty()) {
            TextView tv = Ui.text(m, bio.trim(), 13.5f, Ui.regular, Ui.text2());
            tv.setSingleLine(false);
            tv.setMaxLines(4);
            tv.setLineSpacing(0, 1.32f);
            tv.setPadding(Ui.dp(20), Ui.dp(4), Ui.dp(20), Ui.dp(16));
            tv.setOnClickListener(v -> tv.setMaxLines(tv.getMaxLines() <= 4 ? 40 : 4));
            host.addView(tv, Widgets.MW);
        }
    }
}
