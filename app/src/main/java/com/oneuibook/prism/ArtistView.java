package com.oneuibook.prism;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * B1C2 (Item 8): Full-bleed Artist Page overhaul matching Photos 2–5 across phone & tablet/foldable.
 * Shared across Spotify, YouTube Music, TIDAL, and Local Music artists.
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
        java.util.function.BiConsumer<List<Widgets.Item>, Integer> onPlayTrack;
        java.util.function.BiConsumer<Widgets.Item, View> onTrackMenu;
    }

    static boolean isWide(MainActivity m) {
        int w = Ui.screenW - m.sideInset() - m.contentInsetPx();
        return w / Ui.density >= 600f;
    }

    /** Builds the top full-bleed hero + 3 circular action buttons + optional Latest Release card. */
    static View buildHero(MainActivity m, String name, String imageUrl, String subtitleMeta,
                          Widgets.Item latest, boolean latestIsSingle, Callbacks cb) {
        int W = Math.max(Ui.dp(240), Ui.screenW - m.sideInset() - m.contentInsetPx());
        boolean wide = isWide(m);
        LinearLayout wrap = new LinearLayout(m);
        wrap.setOrientation(LinearLayout.VERTICAL);

        if (wide) {
            int H = Math.min(Ui.dp(310), (int) (Ui.screenH * 0.40f));
            FrameLayout hero = new FrameLayout(m);
            addHeroArtAndFade(m, hero, imageUrl, W, H);
            LinearLayout row = new LinearLayout(m);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.BOTTOM);
            row.setPadding(Ui.dp(28), Ui.dp(24), Ui.dp(28), Ui.dp(24));

            LinearLayout left = new LinearLayout(m);
            left.setOrientation(LinearLayout.VERTICAL);
            TextView tv = Ui.text(m, Widgets.nonEmpty(name, m.getString(R.string.artist)), 40, Ui.heavy, 0xFFFFFFFF);
            tv.setSingleLine(false);
            tv.setMaxLines(2);
            left.addView(tv, Widgets.MW);
            if (subtitleMeta != null && !subtitleMeta.isEmpty()) {
                TextView sub = Ui.text(m, subtitleMeta, 13.5f, Ui.medium, 0xCCFFFFFF);
                sub.setPadding(0, Ui.dp(4), 0, 0);
                left.addView(sub, Widgets.MW);
            }
            LinearLayout btns = buildActionCircles(m, cb, false);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.topMargin = Ui.dp(16);
            left.addView(btns, blp);
            row.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            if (latest != null) {
                View lc = buildLatestCard(m, latest, latestIsSingle, true, cb);
                LinearLayout.LayoutParams lcp = new LinearLayout.LayoutParams(Ui.dp(310), ViewGroup.LayoutParams.WRAP_CONTENT);
                lcp.leftMargin = Ui.dp(20);
                row.addView(lc, lcp);
            }
            hero.addView(row, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            wrap.addView(hero, new LinearLayout.LayoutParams(W, H));
            return wrap;
        }

        // Phone layout matching Photo 2
        int H = Math.min((int) (W * 0.88f), Ui.dp(390));
        FrameLayout hero = new FrameLayout(m);
        addHeroArtAndFade(m, hero, imageUrl, W, H);
        LinearLayout overlay = new LinearLayout(m);
        overlay.setOrientation(LinearLayout.VERTICAL);
        overlay.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM);
        overlay.setPadding(Ui.dp(24), 0, Ui.dp(24), Ui.dp(8));

        int phoneTitleCol = Ui.dark ? 0xFFFFFFFF : Ui.text();
        int phoneSubCol = Ui.dark ? 0xCCFFFFFF : Ui.text2();
        TextView tv = Ui.text(m, Widgets.nonEmpty(name, m.getString(R.string.artist)), 32, Ui.heavy, phoneTitleCol);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(false);
        tv.setMaxLines(2);
        overlay.addView(tv, Widgets.MW);
        if (subtitleMeta != null && !subtitleMeta.isEmpty()) {
            TextView sub = Ui.text(m, subtitleMeta, 13, Ui.medium, phoneSubCol);
            sub.setGravity(Gravity.CENTER);
            sub.setPadding(0, Ui.dp(4), 0, 0);
            overlay.addView(sub, Widgets.MW);
        }
        hero.addView(overlay, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        wrap.addView(hero, new LinearLayout.LayoutParams(W, H));

        LinearLayout btns = buildActionCircles(m, cb, true);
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

    private static void addHeroArtAndFade(Context c, FrameLayout hero, String url, int W, int H) {
        Img.ArtView art = new Img.ArtView(c, 0);
        art.placeholderIcon = Icons.ARTIST;
        if (url != null && !url.isEmpty()) art.setUrl(url);
        hero.addView(art, new FrameLayout.LayoutParams(W, H));
        View fade = new View(c);
        int bg = Ui.bg();
        int trans = bg & 0x00FFFFFF;
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x22000000, trans, Ui.alpha(bg, 0.72f), bg});
        fade.setBackground(g);
        hero.addView(fade, new FrameLayout.LayoutParams(W, H));
    }

    static LinearLayout buildActionCircles(Context c, Callbacks cb, boolean centered) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        View shuf = circleBtn(c, Icons.SHUFFLE, 48, 20, false, false, v -> { if (cb.onShuffle != null) cb.onShuffle.run(); });
        row.addView(shuf, new LinearLayout.LayoutParams(Ui.dp(48), Ui.dp(48)));

        View play = circleBtn(c, Icons.PLAY_SMALL, 66, 28, true, false, v -> { if (cb.onPlay != null) cb.onPlay.run(); });
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(Ui.dp(66), Ui.dp(66));
        plp.leftMargin = Ui.dp(14);
        plp.rightMargin = Ui.dp(14);
        row.addView(play, plp);

        if (cb.showStar) {
            View star = circleBtn(c, cb.starActive ? Icons.STAR_FILL : Icons.STAR, 48, 20, false, cb.starActive, v -> { if (cb.onStar != null) cb.onStar.run(); });
            star.setTag("artist_star_btn");
            row.addView(star, new LinearLayout.LayoutParams(Ui.dp(48), Ui.dp(48)));
        }
        return row;
    }

    private static View circleBtn(Context c, int icon, int sizeDp, int iconDp, boolean primary, boolean active, View.OnClickListener click) {
        FrameLayout box = new FrameLayout(c);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        if (primary) {
            bg.setColor(0xFFFFFFFF);
            box.setElevation(Ui.dpf(6));
        } else {
            bg.setColor(active ? Ui.alpha(Ui.ACCENT, 0.92f) : (Ui.dark ? 0x33FFFFFF : 0x26000000));
            bg.setStroke(Math.max(1, Ui.dp(1f)), Ui.dark ? 0x44FFFFFF : 0x22000000);
        }
        box.setBackground(bg);
        int ink = primary ? 0xFF111111 : (active ? 0xFFFFFFFF : Ui.text());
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
        GradientDrawable bg = Ui.round(onHero ? 0x33FFFFFF : (Ui.dark ? 0xFF1E1F22 : Ui.card()), 22);
        bg.setStroke(Math.max(1, Ui.dp(0.8f)), onHero ? 0x38FFFFFF : Ui.separator());
        card.setBackground(bg);

        Img.ArtView art = new Img.ArtView(c, 12);
        art.setUrl(latest.image);
        card.addView(art, new LinearLayout.LayoutParams(Ui.dp(76), Ui.dp(76)));

        LinearLayout info = new LinearLayout(c);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setPadding(Ui.dp(14), 0, Ui.dp(10), 0);
        int fg = onHero ? 0xFFFFFFFF : Ui.text();
        int fg2 = onHero ? 0xCCFFFFFF : Ui.text2();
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
        pbg.setColor(onHero ? 0x2EFFFFFF : Ui.chip());
        plus.setBackground(pbg);
        plus.addView(new Icons.IconView(c, Icons.PLUS, 18, fg), new FrameLayout.LayoutParams(Ui.dp(36), Ui.dp(36), Gravity.CENTER));
        plus.setOnClickListener(v -> { if (cb.onOpenItem != null) cb.onOpenItem.accept(latest); });
        card.addView(plus, new LinearLayout.LayoutParams(Ui.dp(36), Ui.dp(36)));

        card.setOnClickListener(v -> { if (cb.onOpenItem != null) cb.onOpenItem.accept(latest); });
        Ui.press(card, 0.97f);
        return card;
    }

    /** Multi-column 4-row peeking horizontal list for 인기 음악 (Photo 2). */
    static void addPopularTracks(MainActivity m, LinearLayout host, List<Widgets.Item> tracks, Callbacks cb) {
        if (tracks == null || tracks.isEmpty()) return;
        host.addView(Widgets.section(m, m.getString(R.string.popular_music)));
        HorizontalScrollView hsv = new HorizontalScrollView(m);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(m);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(Ui.dp(16), 0, Ui.dp(16), Ui.dp(8));

        int availW = Math.max(Ui.dp(240), Ui.screenW - m.sideInset() - m.contentInsetPx());
        int colW = isWide(m) ? Math.min(Ui.dp(360), (int) (availW * 0.44f)) : (int) (availW * 0.84f);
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
                item.setPadding(Ui.dp(4), Ui.dp(6), Ui.dp(4), Ui.dp(6));
                Img.ArtView art = new Img.ArtView(m, 8);
                art.setUrl(tr.image);
                item.addView(art, new LinearLayout.LayoutParams(Ui.dp(50), Ui.dp(50)));
                LinearLayout meta = new LinearLayout(m);
                meta.setOrientation(LinearLayout.VERTICAL);
                meta.setPadding(Ui.dp(12), 0, Ui.dp(6), 0);
                meta.addView(Ui.text(m, Widgets.nonEmpty(tr.title, ""), 15, Ui.semibold, Ui.text()), Widgets.MW);
                meta.addView(Ui.text(m, Widgets.nonEmpty(tr.subtitle, ""), 13, Ui.regular, Ui.text2()), Widgets.MW);
                item.addView(meta, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                Icons.IconView more = new Icons.IconView(m, Icons.MORE_VERT, 18, Ui.text2());
                more.setPadding(Ui.dp(6), Ui.dp(6), Ui.dp(6), Ui.dp(6));
                more.setOnClickListener(v -> { if (cb.onTrackMenu != null) cb.onTrackMenu.accept(tr, v); });
                item.addView(more, new LinearLayout.LayoutParams(Ui.dp(32), Ui.dp(32)));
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
