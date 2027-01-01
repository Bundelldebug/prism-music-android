package com.oneuibook.prism;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Card / row / chip builders shared by the pages. */
final class Widgets {
    private Widgets() {}

    static final LinearLayout.LayoutParams MW = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);

    /** Generic list entity (playlist / album / artist / track / custom). */
    /** Where a view is on screen, for menus that open from it. */
    static RectF rectOf(View v) {
        float[] o = Glass.abs(v);
        return new RectF(o[0], o[1], o[0] + v.getWidth(), o[1] + v.getHeight());
    }

    static final class Item {
        String type, id, uri, title, subtitle, caption, image;
        int count = -1;
        int icon;
        int color;
        JSONObject raw;
        Runnable action;
        /** Set for on-device songs (no Spotify JSON). */
        Player.Track track;

        static Item of(JSONObject json) {
            if (json == null) return null;
            Item i = new Item();
            i.raw = json;
            i.type = json.optString("type");
            i.id = json.optString("id");
            i.uri = json.optString("uri");
            if ((i.id == null || i.id.isEmpty()) && i.uri != null && i.uri.startsWith("spotify:")) {
                String[] parts = i.uri.split(":");
                if (parts.length >= 3) {
                    if (i.type == null || i.type.isEmpty()) i.type = parts[1];
                    i.id = parts[2];
                }
            }
            if ((i.uri == null || i.uri.isEmpty()) && i.id != null && !i.id.isEmpty() && i.type != null && !i.type.isEmpty()) {
                i.uri = "spotify:" + i.type + ":" + i.id;
            }
            i.title = json.optString("name");
            i.image = Spotify.image(json, 300);
            describe(i, json);
            return i;
        }

        private static void describe(Widgets.Item i, JSONObject json) {
            switch (i.type) {
                case "playlist": {
                    JSONObject ow = json.optJSONObject("owner");
                    String desc = android.text.Html.fromHtml(json.optString("description", ""), 0).toString();
                    i.subtitle = desc.length() > 0 ? desc : (ow == null ? "" : ow.optString("display_name"));
                    i.count = Spotify.total(json);
                    break;
                }
                case "album":
                    i.subtitle = Spotify.artists(json);
                    i.count = json.optInt("total_tracks", -1);
                    break;
                case "artist":
                    i.subtitle = "";
                    break;
                case "track":
                case "episode":
                    i.subtitle = Spotify.artists(json);
                    break;
            }
        }
    }

    static TextView section(Context c, String title) {
        TextView t = Ui.text(c, title, Ui.one() ? 18f : 20.5f, Ui.one() ? Ui.semibold : Ui.bold, Ui.text());
        t.setLetterSpacing(Ui.one() ? 0f : -0.022f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        int side = Ui.dp(Ui.one() ? 24 : Ui.gStyle ? 22 : 18);
        lp.setMargins(side, Ui.dp(Ui.one() ? 38 : Ui.gStyle ? 28 : 24), side, Ui.dp(Ui.one() ? 12 : Ui.gStyle ? 14 : 11));
        t.setLayoutParams(lp);
        Expressive.decorateTitle(t);
        return t;
    }

    static TextView caption(Context c, String text) {
        TextView t = Ui.text(c, text, 13, Ui.regular, Ui.text2());
        t.setSingleLine(false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        int side = Ui.dp(Ui.gStyle ? 24 : 20);
        lp.setMargins(side, Ui.dp(Ui.gStyle ? 8 : 4), side, Ui.dp(Ui.gStyle ? 12 : 8));
        t.setLayoutParams(lp);
        return t;
    }

    /** Horizontal rail: returns the inner LinearLayout (already wrapped in a scroller added to parent). */
    static LinearLayout rail(LinearLayout parent, int spacingDp) {
        int gap = Ui.one() ? 12 : Ui.gStyle ? spacingDp + 4 : spacingDp;
        int pad = Ui.one() ? 22 : Ui.gStyle ? 20 : 16;
        HorizontalScrollView hs = new HorizontalScrollView(parent.getContext());
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        hs.setClipToPadding(false);
        LinearLayout row = new LinearLayout(parent.getContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(Ui.dp(pad), 0, Ui.dp(Math.max(4, pad - gap)), 0);
        hs.addView(row);
        parent.addView(hs, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        row.setTag(gap);
        return row;
    }

    private static LinearLayout.LayoutParams railLp(LinearLayout row, int w) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = Ui.dp(row.getTag() instanceof Integer ? (Integer) row.getTag() : 8);
        return lp;
    }

    /** Card sizes: poster ~58% of the width, squares ~38%. */
    /** Width pages can actually use: the screen minus the foldable's right-hand rail. */
    static int contentW(MainActivity m) { return Ui.screenW - (m == null ? 0 : m.sideInset() + m.contentInsetPx()); }

    /** Never taller than ~40% of the screen: on short-and-wide screens (unfolded foldable, landscape tablet) the rows below stay in view. */
    static int posterW() {
        boolean desktopTablet = Ui.screenW / Ui.density >= 840f;
        float ratioW = Ui.cover() ? 0.54f : (desktopTablet ? 0.34f : 0.585f);
        int capW = desktopTablet ? Ui.dp(248) : Ui.dp(300);
        return Math.min((int) (Ui.screenH * 0.40f / 1.33f), Math.min(capW, (int) (Math.min(Ui.screenW, Ui.dp(760)) * ratioW)));
    }
    static int squareDp() {
        boolean desktopTablet = Ui.screenW / Ui.density >= 840f;
        float ratioW = Ui.cover() ? 0.36f : (desktopTablet ? 0.22f : 0.38f);
        int capDp = desktopTablet ? 156 : 184;
        return (int) (Math.min(Ui.screenH * 0.25f, Math.min(Ui.dp(capDp), Math.min(Ui.screenW, Ui.dp(760)) * ratioW)) / Ui.density);
    }

    /** Tall poster card with cinematic multi-stop bottom gradient, translucent date pill, and crisp rim (home "greeting" row). */
    static View posterCard(Context c, Item item, View.OnClickListener click) {
        int w = posterW(), h = (int) (w * (Ui.cover() ? 1.08f : 1.30f));
        float rad = Ui.one() ? One.COVER_RADIUS : Ui.gStyle ? 24f : 20f;
        FrameLayout frame = new FrameLayout(c);
        frame.setElevation(Ui.dpf(Ui.dark ? 2f : 4f));
        frame.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), Ui.dpf(rad));
            }
        });
        frame.setClipToOutline(true);
        Img.ArtView art = new Img.ArtView(c, rad);
        art.setUrl(item.raw != null ? Spotify.image(item.raw, 640) : item.image);
        frame.addView(art, new FrameLayout.LayoutParams(w, h));
        View shade = addShade(c, rad);
        frame.addView(shade, new FrameLayout.LayoutParams(w, h));
        LinearLayout txt = new LinearLayout(c);
        txt.setOrientation(LinearLayout.VERTICAL);
        txt.setPadding(Ui.dp(15), 0, Ui.dp(14), Ui.dp(15));
        addCaption(item, c, txt);
        addPosterTitle(c, item, txt, frame, w);
        frame.setLayoutParams(new LinearLayout.LayoutParams(w, h));
        frame.setOnClickListener(click);
        CardMenu.attach(frame, item);
        Ui.press(frame, Ui.gStyle ? 0.98f : 0.96f);
        return frame;
    }

    private static View addShade(Context c, float rad) {
        View shade = new View(c) {
            final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
            final RectF r = new RectF();
            LinearGradient grad;
            int gw, gh;
            @Override protected void onDraw(Canvas cv) {
                float radPx = Ui.dpf(rad);
                int wi = getWidth(), hi = getHeight();
                if (grad == null || gw != wi || gh != hi) {
                    gw = wi; gh = hi;
                    grad = new LinearGradient(0, hi * 0.38f, 0, hi,
                            new int[]{0x00000000, 0x1A000000, 0x70000000, 0xBF000000},
                            new float[]{0f, 0.36f, 0.72f, 1f}, Shader.TileMode.CLAMP);
                }
                p.setShader(grad);
                r.set(0, 0, wi, hi);
                cv.drawRoundRect(r, radPx, radPx, p);
                rim.setStyle(Paint.Style.STROKE);
                rim.setStrokeWidth(Math.max(1f, Ui.dpf(0.85f)));
                rim.setColor(0x2EFFFFFF);
                float half = rim.getStrokeWidth() * 0.5f;
                r.inset(half, half);
                cv.drawRoundRect(r, Math.max(0f, radPx - half), Math.max(0f, radPx - half), rim);
            }
        };
        return shade;
    }

    private static void addCaption(Widgets.Item item, Context c, LinearLayout txt) {
        if (item.caption != null && !item.caption.isEmpty()) {
            LinearLayout capRow = new LinearLayout(c);
            capRow.setGravity(Gravity.CENTER_VERTICAL);
            capRow.setPadding(Ui.dp(8), Ui.dp(3.5f), Ui.dp(9), Ui.dp(3.5f));
            capRow.setBackground(Ui.round(0x40000000, 100));
            Icons.IconView ic = new Icons.IconView(c, item.icon != 0 ? item.icon : Icons.CLOCK, 11, 0xE6FFFFFF);
            capRow.addView(ic, new LinearLayout.LayoutParams(Ui.dp(13), Ui.dp(13)));
            TextView cap = Ui.text(c, item.caption, 11.5f, Ui.semibold, 0xEBFFFFFF);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.leftMargin = Ui.dp(4);
            capRow.addView(cap, clp);
            txt.addView(capRow, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
    }

    private static void addPosterTitle(Context c, Widgets.Item item, LinearLayout txt, FrameLayout frame, int w) {
        TextView t = Ui.text(c, item.title, 17f, Ui.bold, 0xFFFFFFFF);
        t.setLetterSpacing(-0.018f);
        t.setSingleLine(false);
        t.setMaxLines(2);
        t.setLineSpacing(0f, 1.08f);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = Ui.dp(6);
        txt.addView(t, tlp);
        frame.addView(txt, new FrameLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
    }

    /** Square artwork with subtle framed border & refined title / subtitle / count (playlist & album rails). */
    static View squareCard(Context c, Item item, int sizeDp, View.OnClickListener click) {
        int s = Ui.dp(sizeDp);
        int w = "ytm_track".equals(item.type) ? Img.thumbW(item.image, s) : s;   // a video's card is as tall as the others, but 16:9
        float rad = Ui.one() ? One.COVER_RADIUS : Ui.gStyle ? 20f : 13f;
        LinearLayout v = new LinearLayout(c);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setMinimumWidth(w);
        FrameLayout frame = new FrameLayout(c);
        Img.ArtView art = new Img.ArtView(c, rad);
        art.circle = "artist".equals(item.type) || "lartist".equals(item.type) || "ytm_artist".equals(item.type);
        if (art.circle) art.placeholderIcon = Icons.ARTIST;
        art.setUrl(item.image);
        frame.addView(art, new FrameLayout.LayoutParams(w, s));
        if (!art.circle) {
            View border = new View(c);
            GradientDrawable bd = Ui.round(0x00000000, rad);
            bd.setStroke(Math.max(1, Ui.dp(0.7f)), Ui.one() ? One.coverOutline() : Ui.dark ? 0x1EFFFFFF : 0x12000000);
            border.setBackground(bd);
            frame.addView(border, new FrameLayout.LayoutParams(w, s));
        }
        addCardTexts(v, frame, w, s, c, item, art);
        v.setOnClickListener(click);
        CardMenu.attach(v, item);
        Ui.press(v, Ui.gStyle ? 0.98f : 0.96f);
        return v;
    }

    private static void addCardTexts(LinearLayout v, FrameLayout frame, int w, int s, Context c, Widgets.Item item, Img.ArtView art) {
        v.addView(frame, new LinearLayout.LayoutParams(w, s));
        TextView label = Ui.text(c, item.title, Ui.one() ? 14f : 13.5f, Ui.one() ? Ui.regular : Ui.semibold, Ui.text());
        label.setLetterSpacing(Ui.one() ? 0f : -0.012f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(8);
        int in = Ui.one() && !art.circle ? Ui.dp(8) : 0;
        label.setPadding(in, 0, in, 0);
        if (art.circle) label.setGravity(Gravity.CENTER);
        v.addView(label, lp);
        if (Ui.one()) {   // who and how many share one line
            boolean who = item.subtitle != null && !item.subtitle.isEmpty();
            String line = (who ? item.subtitle : "") + (who && item.count >= 0 ? " · " : "") + (item.count >= 0 ? Ui.songs(c, item.count) : "");
            if (line.isEmpty()) return;
            TextView st = Ui.text(c, line, 12f, Ui.regular, Ui.text2());
            st.setPadding(in, 0, in, 0);
            if (art.circle) st.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT);
            sl.topMargin = Ui.dp(2);
            v.addView(st, sl);
            return;
        }
        if (item.subtitle != null && item.subtitle.length() > 0) {
            TextView st = Ui.text(c, item.subtitle, 11.5f, Ui.regular, Ui.text2());
            LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT);
            sl.topMargin = Ui.dp(2);
            v.addView(st, sl);
        }
        if (item.count >= 0) {
            LinearLayout row = new LinearLayout(c);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.addView(new Icons.IconView(c, Icons.HEADPHONES, 10, Ui.text2()), new LinearLayout.LayoutParams(Ui.dp(12), Ui.dp(12)));
            TextView n = Ui.text(c, Ui.songs(c, item.count), 11, Ui.regular, Ui.text2());
            LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            nl.leftMargin = Ui.dp(3);
            row.addView(n, nl);
            LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(s, ViewGroup.LayoutParams.WRAP_CONTENT);
            rl.topMargin = Ui.dp(2);
            v.addView(row, rl);
        }
    }

    static void addToRail(LinearLayout row, View card, int widthPx) {
        addToRail(row, card, widthPx, true);
    }

    static void addToRail(LinearLayout row, View card, int widthPx, boolean animate) {
        row.addView(card, railLp(row, Math.max(widthPx, card.getMinimumWidth())));
        // cards rise in one after another; done per card so a row can't be left half-animated
        int i = row.getChildCount() - 1;
        if (animate && i < 8) {
            card.setAlpha(0f);
            card.setTranslationY(Ui.dpf(18));
            card.animate().alpha(1f).translationY(0f).setStartDelay(i * 35L).setDuration(380)
                    .setInterpolator(Ui.gStyle ? Ui.ONEUI_SINE_80 : Ui.EMPHASIZED)
                    .withEndAction(() -> { card.setAlpha(1f); card.setTranslationY(0f); }).start();
        }
    }

    /** Colourful gradient tile with subtle corner watermark & refined label (charts row). */
    static View gradientTile(Context c, String label, String caption, int c1, int c2, int sizeDp, View.OnClickListener click) {
        int s = Ui.dp(sizeDp);
        float rad = Ui.one() ? One.COVER_RADIUS : Ui.gStyle ? 20f : 13f;
        LinearLayout v = new LinearLayout(c);
        v.setOrientation(LinearLayout.VERTICAL);
        FrameLayout tile = new FrameLayout(c);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{c1, c2});
        g.setCornerRadius(Ui.dpf(rad));
        g.setStroke(Math.max(1, Ui.dp(0.8f)), 0x2EFFFFFF);
        tile.setBackground(g);
        tile.setClipToOutline(true);
        Icons.IconView wm = new Icons.IconView(c, Icons.WAVE, 44, 0x24FFFFFF);
        FrameLayout.LayoutParams wlp = new FrameLayout.LayoutParams(Ui.dp(52), Ui.dp(52), Gravity.TOP | Gravity.END);
        wlp.setMargins(0, Ui.dp(6), Ui.dp(6), 0);
        tile.addView(wm, wlp);
        TextView t = Ui.text(c, label, 16, Ui.heavy, 0xFFFFFFFF);
        t.setLetterSpacing(-0.015f);
        t.setSingleLine(false);
        t.setMaxLines(2);
        t.setGravity(Gravity.START | Gravity.BOTTOM);
        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        flp.setMargins(Ui.dp(12), 0, Ui.dp(12), Ui.dp(12));
        tile.addView(t, flp);
        v.addView(tile, new LinearLayout.LayoutParams(s, s));
        if (caption != null && !caption.isEmpty() && !caption.equals(label)) {
            TextView cap = Ui.text(c, caption, 13f, Ui.semibold, Ui.text());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(s, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = Ui.dp(8);
            v.addView(cap, lp);
        }
        v.setOnClickListener(click);
        Ui.press(v, 0.96f);
        return v;
    }

    private static String normTrackKey(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        if (raw.startsWith("spotify:track:")) return raw.substring(14);
        if (raw.startsWith("sp:")) return raw.substring(3);
        if (raw.startsWith("ytm:track:")) return "ytm:" + raw.substring(10);
        return raw;
    }

    /** True when {@code it} represents the currently loaded/playing {@link Player#track}. */
    static boolean isCurrentTrack(Item item) {
        Player.Track current = Player.track;
        if (current == null || item == null) return false;
        if (item.track != null) {
            if (item.track == current) return true;
            if (item.track.id != null && !item.track.id.isEmpty() && item.track.id.equals(current.id)) return true;
        }
        String cid = current.id == null ? "" : current.id;
        String curi = current.uri == null ? "" : current.uri;
        if (!curi.isEmpty() && curi.equals(item.uri)) return true;
        String nc = normTrackKey(cid);
        if (!nc.isEmpty()) {
            String ni = normTrackKey(item.id);
            if (!ni.isEmpty() && (nc.equals(ni) || nc.equals("ytm:" + ni) || ni.equals("ytm:" + nc))) return true;
            String nu = normTrackKey(item.uri);
            if (!nu.isEmpty() && (nc.equals(nu) || nc.equals("ytm:" + nu) || nu.equals("ytm:" + nc))) return true;
        }
        return false;
    }

    /** Lightweight 4-bar equalizer indicator for active track rows inside Albums & Playlists. */
    static final class RowWaveView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final boolean onArt;
        private boolean activePlaying;
        private boolean running;
        /** G style: columns of dots instead of bars. */
        private final OneMotion.Dots dots;
        private final Runnable frame = new Runnable() {
            @Override public void run() {
                if (!running || !activePlaying || !isAttachedToWindow() || getWindowVisibility() != VISIBLE) { running = false; return; }
                // a row further down the page keeps still until it is scrolled into view
                boolean move = !Power.saving() && Power.onScreen(RowWaveView.this);
                if (move) invalidate();
                if (dots != null) { if (move) dots.move(); postDelayed(this, move ? Power.next(100L) : 264L); return; }
                Power.again(RowWaveView.this, this, move, 264L);
            }
        };

        RowWaveView(Context c, boolean onArt) {
            super(c);
            this.onArt = onArt;
            dots = Ui.one() ? new OneMotion.Dots(c, onArt ? 0xFFFFFFFF : Ui.text()) : null;
        }

        void syncPlaying(boolean playingNow) {
            activePlaying = playingNow;
            if (playingNow && isAttachedToWindow() && getVisibility() == VISIBLE && getWindowVisibility() == VISIBLE) {
                if (!running) {
                    running = true;
                    removeCallbacks(frame);
                    post(frame);
                }
            } else {
                running = false;
                removeCallbacks(frame);
                invalidate();
            }
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (activePlaying && getVisibility() == VISIBLE) syncPlaying(true);
        }

        @Override protected void onDetachedFromWindow() {
            running = false;
            removeCallbacks(frame);
            super.onDetachedFromWindow();
        }

        @Override public void onVisibilityAggregated(boolean visible) {
            super.onVisibilityAggregated(visible);
            if (visible && activePlaying) syncPlaying(true);
            else { running = false; removeCallbacks(frame); }
        }

        @Override protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            if (dots != null) { dots.paint(c, Math.min(w, h)); return; }
            int bars = 4;
            float bw = Ui.dpf(2.2f), gap = Ui.dpf(2f);
            float totalW = bars * bw + (bars - 1) * gap;
            float x0 = (w - totalW) * 0.5f;
            float maxH = Math.min(h * 0.85f, Ui.dpf(14f)), minH = Ui.dpf(3.2f), cy = h * 0.5f;
            double t = Power.motionMs() / 1000.0;
            float[] freqs = {5.4f, 7.1f, 6.2f, 4.9f};
            float[] phases = {0.0f, 1.4f, 2.7f, 0.8f};
            float[] idle = {0.35f, 0.62f, 0.44f, 0.30f};
            if (!onArt && Ui.eStyle) {
                p.setColor(0xFFFFFFFF);
                p.setShader(new LinearGradient(0, cy - maxH / 2f, 0, cy + maxH / 2f,
                        GFx.colors(GFx.BLUE), GFx.stops(0.45f), Shader.TileMode.CLAMP));
            } else {
                p.setShader(null);
                p.setColor(onArt ? 0xFFFFFFFF : Ui.ACCENT);
            }
            for (int i = 0; i < bars; i++) {
                float k = activePlaying
                        ? (0.5f + 0.5f * (float) Math.sin(t * freqs[i] + phases[i]) * (0.78f + 0.22f * (float) Math.cos(t * 2.3 + i)))
                        : idle[i];
                float bh = minH + (maxH - minH) * Ui.clamp(k, 0f, 1f);
                float bx = x0 + i * (bw + gap);
                r.set(bx, cy - bh * 0.5f, bx + bw, cy + bh * 0.5f);
                c.drawRoundRect(r, bw * 0.5f, bw * 0.5f, p);
            }
        }
    }

    /** In the middle of a cover or a number's place. */
    static FrameLayout.LayoutParams waveAt() {
        return Ui.one() ? new FrameLayout.LayoutParams(Ui.dp(24), Ui.dp(24), Gravity.CENTER) : new FrameLayout.LayoutParams(Ui.dp(18), Ui.dp(16), Gravity.CENTER);
    }

    static void bindPlayingIndicator(final View row, final Item item, final TextView titleTv,
                                             final TextView indexTv, final View waveContainer, final RowWaveView wave) {
        final Runnable sync = () -> {
            boolean active = isCurrentTrack(item);
            row.setActivated(active);
            row.setTag(active ? "playing_row:1" : "playing_row:0");
            if (!Ui.one()) {   // G style: only the dots on the cover say so
                titleTv.setTextColor(active ? Ui.ACCENT : Ui.text());
                titleTv.setTypeface(active ? Ui.semibold : Ui.medium);
            }
            if (active && !Ui.one()) {
                int tintCol = Ui.eStyle && GFx.oneColour()
                        ? Ui.alpha(GFx.base(GFx.BLUE), Ui.dark ? 0.16f : 0.09f)
                        : Ui.alpha(Ui.ACCENT, Ui.dark ? 0.14f : 0.08f);
                android.graphics.drawable.Drawable bg = Ui.round(tintCol, Ui.eStyle ? 18f : 14f);
                row.setBackground(new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{bg, ripple()}));
            } else {
                row.setBackground(ripple());
            }
            if (indexTv != null) indexTv.setVisibility(active ? View.INVISIBLE : View.VISIBLE);
            waveContainer.setVisibility(active ? View.VISIBLE : View.GONE);
            wave.syncPlaying(active && Player.playing);
        };
        sync.run();
        row.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) {
                if (!Player.listeners.contains(sync)) Player.listeners.add(sync);
                sync.run();
            }
            @Override public void onViewDetachedFromWindow(View v) {
                Player.listeners.remove(sync);
                wave.syncPlaying(false);
            }
        });
    }

    /** Track row: artwork, title, artist and a trailing "more" glyph. */
    static View trackRow(Context c, Item item, int index, View.OnClickListener click, View.OnClickListener more) {
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int hPad = Ui.dp(Ui.one() ? 24 : Ui.gStyle ? 20 : 16);
        int vPad = Ui.dp(Ui.one() ? 11 : Ui.gStyle ? 10 : 7);
        row.setPadding(hPad, vPad, Ui.dp(Ui.gStyle ? 10 : 6), vPad);
        PlayMark mark = index > 0 ? addIndexMark(c, row, index) : addArtMark(c, row, item, Ui.one() ? (int) One.ROW_COVER_RADIUS : Ui.gStyle ? 13 : 8, Ui.one() ? 48 : 46, 0);
        TextView t = addRowTexts(c, item, row, more, hPad, vPad);
        bindPlayingIndicator(row, item, t, mark.index, mark.box, mark.wave);
        row.setOnClickListener(click);
        if (Ui.gStyle) Ui.press(row, 0.99f);
        return row;
    }

    /** What a row shows in place of its number / over its cover while its track plays. */
    private static final class PlayMark {
        final TextView index;
        final View box;
        final RowWaveView wave;
        PlayMark(TextView index, View box, RowWaveView wave) { this.index = index; this.box = box; this.wave = wave; }
    }

    private static PlayMark addIndexMark(Context c, LinearLayout row, int index) {
        FrameLayout slot = new FrameLayout(c);
        TextView n = Ui.text(c, String.valueOf(index), 14, Ui.semibold, Ui.text2());
        n.setSingleLine(false);
        n.setMaxLines(1);
        n.setEllipsize(null);
        n.setGravity(Gravity.CENTER);
        slot.addView(n, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        RowWaveView wave = new RowWaveView(c, false);
        wave.setVisibility(View.GONE);
        slot.addView(wave, waveAt());
        row.addView(slot, new LinearLayout.LayoutParams(Ui.dp(28), Ui.dp(46)));
        return new PlayMark(n, wave, wave);
    }

    private static PlayMark addArtMark(Context c, LinearLayout row, Item item, int artRad, int sizeDp, int leftDp) {
        FrameLayout slot = new FrameLayout(c);
        Img.ArtView art = new Img.ArtView(c, artRad);
        art.setUrl(item.image);
        slot.addView(art, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout ov = new FrameLayout(c);
        ov.setBackground(Ui.round(0x78000000, artRad));
        ov.setVisibility(View.GONE);
        RowWaveView wave = new RowWaveView(c, true);
        ov.addView(wave, waveAt());
        slot.addView(ov, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Img.thumbW(item.image, Ui.dp(sizeDp)), Ui.dp(sizeDp));   // a video keeps its 16:9 picture
        lp.leftMargin = Ui.dp(leftDp);
        row.addView(slot, lp);
        return new PlayMark(null, ov, wave);
    }

    private static TextView addRowTexts(Context c, Widgets.Item item, LinearLayout row, View.OnClickListener more, int hPad, int vPad) {
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.dp(Ui.one() ? 16 : Ui.gStyle ? 15 : 13), 0, Ui.dp(6), 0);
        TextView label = Ui.text(c, item.title, Ui.one() ? 17 : 15, Ui.one() ? Ui.regular : Ui.medium, Ui.text());
        label.setLetterSpacing(Ui.one() ? 0f : -0.01f);
        col.addView(label, MW);
        TextView s = Ui.text(c, item.subtitle, Ui.one() ? 13f : 12.5f, Ui.regular, Ui.text2());
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sl.topMargin = Ui.dp(Ui.one() ? 1f : Ui.gStyle ? 3.5f : 2.5f);
        col.addView(s, sl);
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (more != null) {
            Icons.IconView m = new Icons.IconView(c, Ui.one() ? Icons.MORE_VERT : Icons.MORE, 18, Ui.text2());
            row.addView(m, new LinearLayout.LayoutParams(Ui.dp(40), Ui.dp(40)));
            m.setOnClickListener(more);
            holdForMenu(row, m);
        } else {
            row.setPadding(hPad, vPad, hPad, vPad);
        }
        return label;
    }

    /** Holding a song anywhere opens the menu its three dots open, growing out of those dots. */
    static void holdForMenu(View row, View button) {
        row.setOnLongClickListener(v -> button.performClick());
    }

    /** Ranked track row (used in Recap): rank badge + album artwork thumbnail + title/artist + menu. */
    static View rankedTrackRow(Context c, Item item, int rank, View.OnClickListener click, View.OnClickListener more) {
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int hPad = Ui.dp(Ui.gStyle ? 16 : 14);
        int vPad = Ui.dp(Ui.gStyle ? 9 : 7);
        row.setPadding(hPad, vPad, Ui.dp(Ui.gStyle ? 10 : 6), vPad);

        TextView n = Ui.text(c, String.valueOf(rank), 14, Ui.bold, rank <= 3 ? Ui.ACCENT : Ui.text2());
        n.setSingleLine(false);
        n.setMaxLines(1);
        n.setEllipsize(null);
        n.setGravity(Gravity.CENTER);
        row.addView(n, new LinearLayout.LayoutParams(Ui.dp(24), Ui.dp(44)));

        PlayMark mark = addArtMark(c, row, item, Ui.gStyle ? 12 : 8, 44, 6);

        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.dp(12), 0, Ui.dp(6), 0);
        TextView label = Ui.text(c, item.title, 15, Ui.medium, Ui.text());
        label.setLetterSpacing(-0.01f);
        col.addView(label, MW);
        TextView s = Ui.text(c, item.subtitle, 12.5f, Ui.regular, Ui.text2());
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sl.topMargin = Ui.dp(Ui.gStyle ? 3.5f : 2.5f);
        col.addView(s, sl);
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (more != null) {
            Icons.IconView m = new Icons.IconView(c, Icons.MORE, 18, Ui.text2());
            row.addView(m, new LinearLayout.LayoutParams(Ui.dp(40), Ui.dp(40)));
            m.setOnClickListener(more);
            holdForMenu(row, m);
        } else {
            row.setPadding(hPad, vPad, hPad, vPad);
        }
        bindPlayingIndicator(row, item, label, null, mark.box, mark.wave);
        row.setOnClickListener(click);
        if (Ui.gStyle) Ui.press(row, 0.99f);
        return row;
    }

    /** Ranked artist row (used in Recap): rank badge + circular avatar + artist name/sub + chevron. */
    static View rankedArtistRow(Context c, Item item, int rank, View.OnClickListener click) {
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int hPad = Ui.dp(Ui.gStyle ? 16 : 14);
        int vPad = Ui.dp(Ui.gStyle ? 9 : 7);
        row.setPadding(hPad, vPad, Ui.dp(14), vPad);

        TextView n = Ui.text(c, String.valueOf(rank), 14, Ui.bold, rank <= 3 ? Ui.ACCENT : Ui.text2());
        n.setSingleLine(false);
        n.setMaxLines(1);
        n.setEllipsize(null);
        n.setGravity(Gravity.CENTER);
        row.addView(n, new LinearLayout.LayoutParams(Ui.dp(24), Ui.dp(44)));

        Img.ArtView art = new Img.ArtView(c, 22);
        addArtistTexts(art, item, row, c);

        Icons.IconView chev = new Icons.IconView(c, Icons.CHEVRON, 16, Ui.text3());
        row.addView(chev, new LinearLayout.LayoutParams(Ui.dp(24), Ui.dp(24)));

        row.setBackground(ripple());
        row.setOnClickListener(click);
        if (Ui.gStyle) Ui.press(row, 0.99f);
        return row;
    }

    private static void addArtistTexts(Img.ArtView art, Widgets.Item item, LinearLayout row, Context c) {
        art.circle = true;
        art.placeholderIcon = Icons.ARTIST;
        art.setUrl(item.image);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(Ui.dp(44), Ui.dp(44));
        alp.leftMargin = Ui.dp(6);
        row.addView(art, alp);

        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.dp(12), 0, Ui.dp(6), 0);
        TextView t = Ui.text(c, item.title, 15, Ui.medium, Ui.text());
        t.setLetterSpacing(-0.01f);
        col.addView(t, MW);
        String sub = (item.subtitle != null && !item.subtitle.isEmpty()) ? item.subtitle : c.getString(R.string.artist);
        TextView s = Ui.text(c, sub, 12.5f, Ui.regular, Ui.text2());
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sl.topMargin = Ui.dp(Ui.gStyle ? 3.5f : 2.5f);
        col.addView(s, sl);
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
    }

    /** Card-framed columns of three track rows ("made for you" list; denser PC-like columns on wide tablets). */
    static void trackColumns(LinearLayout parent, List<Item> items, java.util.function.Consumer<Integer> play) {
        LinearLayout row = rail(parent, 10);
        if (Ui.one()) row.setPadding(0, 0, 0, 0);   // the rows keep their own 24dp
        boolean desktopTablet = Ui.screenW / Ui.density >= 840f;
        int colW = desktopTablet ? Ui.dp(344) : Math.min((int) (Ui.screenW * 0.85f), Ui.dp(420));
        LinearLayout col = null;
        // G style: four songs under each other on the plain page; the others keep three on a card
        boolean plain = Ui.one();
        int high = plain ? 4 : 3;
        for (int i = 0; i < items.size(); i++) {
            if (i % high == 0) {
                col = new LinearLayout(parent.getContext());
                col.setOrientation(LinearLayout.VERTICAL);
                col.setPadding(0, Ui.dp(4), 0, Ui.dp(4));
                GradientDrawable bg = Ui.round(Ui.card(), Ui.gStyle ? 22f : 15f);
                bg.setStroke(Math.max(1, Ui.dp(0.6f)), Ui.dark ? 0x18FFFFFF : 0x0E000000);
                if (!plain) {
                    col.setBackground(bg);
                    col.setClipToOutline(true);
                }
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(colW, ViewGroup.LayoutParams.WRAP_CONTENT);
                clp.rightMargin = Ui.dp(plain ? 0 : 10);
                row.addView(col, clp);
            }
            final int idx = i;
            if (!plain && i % high != 0) {
                View sep = new View(parent.getContext());
                sep.setBackgroundColor(Ui.separator());
                LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(0.5f)));
                sl.leftMargin = Ui.dp(74);
                sl.rightMargin = Ui.dp(14);
                col.addView(sep, sl);
            }
            col.addView(trackRow(parent.getContext(), items.get(i), 0, v -> play.accept(idx), null), MW);
        }
    }

    static GradientDrawable chipBg(int color) {
        GradientDrawable g = Ui.round(color, 100);
        if (Ui.gStyle && !Ui.one() && color != Ui.ACCENT) g.setStroke(Math.max(1, Ui.dp(0.8f)), Ui.dark ? 0x29FFFFFF : 0x1A000000);
        return g;
    }

    /** Selectable pill chips (explore filter row). */
    static final class Chips extends HorizontalScrollView {
        interface OnPick { void pick(int i); }
        final LinearLayout row;
        final List<TextView> views = new ArrayList<>();
        int selected;

        Chips(Context c, String[] labels, OnPick pick) {
            super(c);
            setHorizontalScrollBarEnabled(false);
            setOverScrollMode(OVER_SCROLL_NEVER);
            row = new LinearLayout(c);
            row.setBaselineAligned(false);   // mixed Korean / Latin labels must not shift chips off the row
            row.setPadding(Ui.dp(Ui.one() ? 22 : 16), 0, Ui.dp(Ui.one() ? 14 : 8), 0);
            addView(row);
            for (int i = 0; i < labels.length; i++) {
                TextView label = Ui.text(c, labels[i], 14, Ui.one() ? Ui.regular : Ui.medium, Ui.text());
                label.setGravity(Gravity.CENTER);
                label.setPadding(Ui.dp(16), 0, Ui.dp(16), 0);
                label.setMinWidth(Ui.dp(62));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(Ui.one() ? 32 : 37));
                lp.rightMargin = Ui.dp(8);
                final int idx = i;
                label.setOnClickListener(v -> { set(idx, true); pick.pick(idx); });
                Ui.press(label, 0.94f);
                row.addView(label, lp);
                views.add(label);
            }
            set(0, false);
        }

        void set(int i, boolean animate) {
            int prev = selected;
            selected = i;
            for (int k = 0; k < views.size(); k++) {
                TextView label = views.get(k);
                boolean on = k == i;
                if (Ui.one()) {
                    label.setBackground(OneList.chip(on));
                    label.setTypeface(on ? Ui.semibold : Ui.regular);
                    continue;
                }
                if (Ui.eStyle) {
                    Expressive.Fill bg = ((Expressive.Fill) Expressive.chip(on)).hue(k);
                    label.setBackground(bg);
                    label.setTextColor(on ? GFx.ink(k) : Ui.text());
                    if (animate && on && k != prev) Ui.animate(0f, 1f, 260, Ui.STANDARD, a -> bg.setSelection((float) a.getAnimatedValue()));
                } else if (animate && (k == i || k == prev)) {
                    final int from = k == prev ? Ui.ACCENT : Ui.chip(), to = on ? Ui.ACCENT : Ui.chip();
                    final int tf = k == prev ? 0xFFFFFFFF : Ui.text(), tt = on ? 0xFFFFFFFF : Ui.text();
                    Ui.animate(0f, 1f, 220, Ui.STANDARD, a -> {
                        float f = (float) a.getAnimatedValue();
                        label.setBackground(chipBg(Ui.mix(from, to, f)));
                        label.setTextColor(Ui.mix(tf, tt, f));
                    });
                } else {
                    label.setBackground(chipBg(on ? Ui.ACCENT : Ui.chip()));
                    label.setTextColor(on ? 0xFFFFFFFF : Ui.text());
                }
                label.setTypeface(on ? Ui.semibold : Ui.medium);
            }
        }
    }

    /** Grouped (inset) list section like the settings screen. */
    static final class Group extends LinearLayout {
        final LinearLayout card;
        int rows, badges;

        Group(Context c, String header) {
            super(c);
            setOrientation(VERTICAL);
            if (header != null) {
                TextView h = Ui.text(c, header, Ui.one() ? 14f : Ui.gStyle ? 13.5f : 14f, Ui.gStyle ? Ui.semibold : Ui.regular, Ui.eStyle ? Ui.primary() : Ui.text2());
                h.setPadding(Ui.dp(Ui.one() ? 24 : Ui.gStyle ? 28 : 33), Ui.dp(Ui.gStyle ? 26 : 24), Ui.dp(28), Ui.dp(Ui.gStyle ? 10 : 8));
                addView(h, MW);
            } else {
                View sp = new View(c);
                addView(sp, new LayoutParams(1, Ui.dp(Ui.gStyle ? 20 : 14)));
            }
            card = Ui.eStyle ? new Expressive.Segments(c) : new LinearLayout(c);
            card.setOrientation(VERTICAL);
            if (Ui.one()) card.setPadding(0, Ui.dp(4), 0, Ui.dp(4));
            GradientDrawable cardBg = Ui.round(Ui.card(), Ui.cardRadius());
            cardBg.setStroke(Math.max(1, Ui.dp(0.6f)), Ui.dark ? 0x18FFFFFF : 0x0E000000);
            if (Ui.one()) cardBg = Ui.round(Ui.card(), Ui.cardRadius());
            if (!Ui.eStyle) {
                card.setBackground(cardBg);
                card.setClipToOutline(true);
            }
            LayoutParams lp = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = lp.rightMargin = Ui.dp(Ui.one() ? 10 : Ui.gStyle ? 18 : 16);
            addView(card, lp);
        }

        View row(int icon, int iconColor, String title, String value, boolean chevron, View.OnClickListener click) {
            Context c = getContext();
            if (rows++ > 0 && !Ui.eStyle) {
                View sep = new View(c);
                sep.setBackgroundColor(Ui.separator());
                LayoutParams sl = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(0.5f)));
                sl.leftMargin = icon != 0 ? Ui.dp(Ui.one() ? 62 : Ui.gStyle ? 68 : 52) : Ui.dp(Ui.gStyle ? 22 : 16);
                if (Ui.gStyle) sl.rightMargin = Ui.dp(22);
                card.addView(sep, sl);
            }
            LinearLayout r = new LinearLayout(c);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(Ui.dp(Ui.gStyle ? 20 : 16), Ui.dp(Ui.gStyle ? 10 : 8), Ui.dp(Ui.gStyle ? 18 : 14), Ui.dp(Ui.gStyle ? 10 : 8));
            r.setMinimumHeight(Ui.dp(Ui.gStyle ? 60 : 54));
            addRowIcon(icon, c, iconColor, r);
            boolean stackValue = value != null && value.length() > 10;
            TextView t = Ui.text(c, title, Ui.one() ? 17f : Ui.gStyle ? 16f : 16.5f, Ui.gStyle && !Ui.one() ? Ui.medium : Ui.regular, Ui.text());
            t.setSingleLine(false);
            t.setMaxLines(2);
            if (stackValue) {
                LinearLayout textCol = new LinearLayout(c);
                textCol.setOrientation(LinearLayout.VERTICAL);
                textCol.addView(t, MW);
                TextView v = Ui.text(c, value, 13f, Ui.regular, Ui.text2());
                v.setSingleLine(false);
                v.setMaxLines(2);
                v.setPadding(0, Ui.dp(2), 0, 0);
                textCol.addView(v, MW);
                r.addView(textCol, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                r.setTag(v);
                addRowEnd(null, c, r, chevron, click);
            } else {
                r.addView(t, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                addRowEnd(value, c, r, chevron, click);
            }
            card.addView(r, MW);
            return r;
        }

        private void addRowIcon(int icon, Context c, int iconColor, LinearLayout row) {
            if (icon != 0) {
                if (Ui.gStyle && !Ui.one()) {
                    FrameLayout badge = new FrameLayout(c);
                    int tileHue = GFx.hue(badges);
                    badge.setBackground(Ui.eStyle ? new Expressive.ShapeTile(badges++, true).hue(tileHue) : Ui.round(Ui.alpha(iconColor, Ui.dark ? 0.22f : 0.12f), 100));
                    Icons.IconView iv = new Icons.IconView(c, icon, 18, Ui.eStyle ? GFx.ink(tileHue) : iconColor);
                    badge.addView(iv, new FrameLayout.LayoutParams(Ui.dp(20), Ui.dp(20), Gravity.CENTER));
                    LayoutParams il = new LayoutParams(Ui.dp(Ui.eStyle ? 36 : 34), Ui.dp(Ui.eStyle ? 36 : 34));
                    il.rightMargin = Ui.dp(12);
                    row.addView(badge, il);
                } else {
                    Icons.IconView iv = new Icons.IconView(c, icon, 21, Ui.one() ? Ui.text() : iconColor);
                    LayoutParams il = new LayoutParams(Ui.dp(22), Ui.dp(22));
                    il.rightMargin = Ui.dp(Ui.one() ? 18 : 14);
                    row.addView(iv, il);
                }
            }
        }

        private void addRowEnd(String value, Context c, LinearLayout row, boolean chevron, View.OnClickListener click) {
            if (value != null) {
                TextView v = Ui.text(c, value, 14.5f, Ui.regular, Ui.text2());
                v.setMaxWidth(Ui.dp(116));
                Ui.marquee(v);
                LayoutParams vl = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                vl.leftMargin = Ui.dp(8);
                row.addView(v, vl);
                row.setTag(v);
            }
            if (chevron) {
                Icons.IconView ch = new Icons.IconView(c, Icons.CHEVRON, 15, Ui.text3());
                LayoutParams cl = new LayoutParams(Ui.dp(18), Ui.dp(18));
                cl.leftMargin = Ui.dp(6);
                row.addView(ch, cl);
            }
            if (click != null) {
                if (!Ui.eStyle) row.setBackground(ripple());
                row.setOnClickListener(click);
                if (Ui.gStyle) Ui.press(row, 0.99f);
            }
        }

        /** Row with a trailing checkmark (radio-style option). */
        View option(String title, boolean checked, View.OnClickListener click) {
            View r = row(0, 0, title, null, false, click);
            Icons.IconView ck = new Icons.IconView(getContext(), Icons.CHECK, Ui.eStyle ? 15 : 18, Ui.eStyle ? 0xFFFFFFFF : Ui.ACCENT);
            if (Ui.eStyle) ck.setBackground(new Expressive.ShapeTile(1, true));
            ck.setVisibility(checked ? VISIBLE : INVISIBLE);
            ((LinearLayout) r).addView(ck, new LayoutParams(Ui.dp(Ui.eStyle ? 28 : 22), Ui.dp(Ui.eStyle ? 28 : 22)));
            return r;
        }
    }

    static android.graphics.drawable.Drawable ripple() {
        return new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(Ui.pressed()), null,
                new android.graphics.drawable.ColorDrawable(0xFFFFFFFF));
    }

    /** Records a view's own drawing so a glass thumb can refract it. */
    private static final class Track {
        final android.graphics.RenderNode node = new android.graphics.RenderNode("track");
        android.graphics.RecordingCanvas begin(int w, int h) { node.setPosition(0, 0, w, h); return node.beginRecording(w, h); }
        void end() { node.endRecording(); }
    }

    /**
     * Switch whose thumb turns into a glass lens while pressed/dragged
     * magnifying and refracting the track beneath it, then settles back to a white knob.
     */
    /**
     * One glass knob for switches and sliders, lift l 0 → 1: opaque white glass (the resting knob, same shape and
     * shadow) → a clear magnifying lens. Every value blends; the glass is never faded in or out.
     * Sized for a ~26–46dp knob: no dispersion (it showed as a coloured ring at this size), modest bend.
     */
    static void liftKnob(Glass.Surface g, RectF knob, float l, float magMax) {
        float k = Ui.clamp(l, 0f, 1f);
        g.shapes(knob, knob.height() / 2f, null, 0, null, 0);
        g.alpha = 1f;
        // G style: a plain white knob (no clearing lens); the size spring stays
        g.tint = Ui.gStyle ? 0xFFFFFFFF : Ui.mix(0xFFFFFFFF, Ui.dark ? 0x26FFFFFF : 0x14FFFFFF, k);
        g.refractDp = 2f + 6f * k;
        g.edgeDp = 8f + 4f * k;
        g.outerDp = 4f;
        g.outerRefractDp = 1f + 1.5f * k;
        g.chroma = 0f;
        g.rim = 0.3f + 0.25f * k;
        g.mag = 1f + magMax * l;
        g.magX = knob.centerX();
        g.magY = knob.centerY();
        g.shadowAlpha = 0.16f + 0.06f * k;
    }

    /**
     * Faithful port of Kyant0/AndroidLiquidGlass {@code LiquidToggle.kt}:
     * - 64dp × 28dp capsule track (accent #34C759 light / #30D158 dark; track #787878@20% light / #787880@36% dark)
     * - 40dp × 24dp horizontal capsule thumb (2dp padding, 20dp drag travel)
     * - Damped drag physics (initialScale=1f, pressedScale=1.45f, critically damped non-bouncy settle) with velocity droplet stretch
     * - Optical Liquid Glass thumb: opaque white at rest (alpha = 1 - progress) morphing into clear refractive lens
     *   (refract 5dp, edge 10dp, chromatic aberration, ambient highlight, inner & outer shadow) over the live track.
     */
    static final class Toggle extends View {
        boolean on;
        float pos;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint rimP = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF r = new RectF(), knob = new RectF();
        java.util.function.Consumer<Boolean> change;
        final Ui.Spring press = new Ui.Spring(460f, 1.0f, 0.002f);
        final Ui.Spring move = new Ui.Spring(380f, 1.0f, 0.002f);
        private final Glass.Surface glass = new Glass.Surface();
        private final Track track = new Track();
        private float downX;
        private boolean dragged;

        Toggle(Context c, boolean on) {
            super(c);
            this.on = on;
            pos = on ? 1f : 0f;
            move.snap(pos);
            press.snap(0f);
            press.onUpdate = this::invalidate;
            move.onUpdate = () -> { pos = move.value; invalidate(); };
            rimP.setStyle(Paint.Style.STROKE);
            glass.blur = true;
            glass.blurDp = 8f;
            glass.refractDp = 5f;
            glass.edgeDp = 10f;
            glass.chroma = 0.55f;
            glass.rim = 0.52f;
            glass.tint = 0xFFFFFFFF;
            glass.shadowAlpha = 0.14f;
            glass.strokeColor = 0x16000000;
        }

        @Override protected void onMeasure(int w, int h) { setMeasuredDimension(Ui.dp(64), Ui.dp(36)); }


        @Override public boolean onTouchEvent(android.view.MotionEvent e) {
            float dragWidth = Math.max(1f, Ui.dpf(20));
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    downX = e.getX();
                    dragged = false;
                    press.to(1f);
                    return true;
                case android.view.MotionEvent.ACTION_MOVE: {
                    float dx = e.getX() - downX;
                    if (Math.abs(dx) > Ui.dpf(3)) dragged = true;
                    if (dragged) move.to(Ui.clamp((on ? 1f : 0f) + dx / dragWidth, 0f, 1f));
                    return true;
                }
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL: {
                    boolean next = dragged ? pos >= 0.5f : !on;
                    if (e.getActionMasked() == android.view.MotionEvent.ACTION_CANCEL) next = on;
                    boolean changed = next != on;
                    on = next;
                    move.to(on ? 1f : 0f);
                    postDelayed(() -> press.to(0f), 110);
                    if (changed && change != null) change.accept(on);
                    return true;
                }
            }
            return true;
        }

        /** G style: a short track with a round knob that grows a little under the finger. */
        private void drawOneSwitch(Canvas c, float pr) {
            float w = Ui.dpf(48), h = Ui.dpf(28), top = (getHeight() - h) / 2f, k = Ui.clamp(pos, 0f, 1f);
            r.set(getWidth() - w, top, getWidth(), top + h);
            p.setColor(Ui.mix(Ui.dark ? 0xFF4D4D52 : 0xFFC4C4C8, Ui.ACCENT, k));
            c.drawRoundRect(r, h / 2f, h / 2f, p);
            float d = Ui.dpf(22) * (1f + 0.08f * pr), cx = Ui.lerp(r.left + h / 2f, r.right - h / 2f, k);
            p.setColor(0xFFFFFFFF);
            c.drawCircle(cx, r.centerY(), d / 2f, p);
        }

        private void drawTrack(Canvas c) {
            float trackH = Ui.dpf(28);
            float top = (getHeight() - trackH) * 0.5f;
            r.set(0f, top, getWidth(), top + trackH);
            int off = Ui.dark ? 0x5C787880 : 0x33787878;
            int onCol = Ui.gStyle ? Ui.ACCENT : (Ui.dark ? 0xFF30D158 : 0xFF34C759);
            p.setColor(Ui.mix(off, onCol, Ui.clamp(pos, 0f, 1f)));
            c.drawRoundRect(r, trackH * 0.5f, trackH * 0.5f, p);
        }

        @Override protected void onDraw(Canvas c) {
            if (Ui.eStyle) {
                Expressive.drawSwitch(c, getWidth(), getHeight(), pos, press.value);
                return;
            }
            float pr = Ui.clamp(press.value, 0f, 1f);
            if (Ui.one()) { drawOneSwitch(c, pr); return; }
            float pad = Ui.dpf(2);
            float baseW = Ui.dpf(40), baseH = Ui.dpf(24);
            float dragW = Math.max(0f, getWidth() - baseW - pad * 2f);
            float cx = pad + baseW * 0.5f + dragW * Ui.clamp(pos, 0f, 1f);
            float cy = getHeight() * 0.5f;

            // Kyant0 DampedDragAnimation pressScale (1.0 -> 1.45) + horizontal velocity droplet stretch
            float sc = Ui.lerp(1f, 1.42f, pr);
            float vel = Ui.clamp(move.velocity * 0.04f, -0.2f, 0.2f);
            float sx = sc / (1f - Math.abs(vel) * 0.75f);
            float sy = sc * (1f - Math.abs(vel) * 0.25f);
            float kw = baseW * sx;
            float kh = baseH * sy;
            knob.set(cx - kw * 0.5f, cy - kh * 0.5f, cx + kw * 0.5f, cy + kh * 0.5f);

            if (drawGlassKnob(c, kh, pr, cx, cy)) return;
            drawTrack(c);
            // Software / G-style fallback matching Kyant0 capsule geometry + translucent refractive preview when pressed
            drawPlainKnob(pr, c, kh);
        }

        private boolean drawGlassKnob(Canvas c, float kh, float pr, float cx, float cy) {
            if (c.isHardwareAccelerated() && Glass.shadersOk && Ui.glass && !Ui.gStyle) {
                android.graphics.RecordingCanvas rc = track.begin(getWidth(), getHeight());
                try { drawTrack(rc); } finally { track.end(); }
                c.drawRenderNode(track.node);

                glass.shapes(knob, kh * 0.5f, null, 0, null, 0);
                glass.alpha = 1f;
                glass.blur = pr < 0.95f;
                glass.blurDp = 8f * (1f - pr);
                glass.refractDp = 5f * pr;
                glass.edgeDp = 10f * Math.max(0.25f, pr);
                glass.outerDp = 4f;
                glass.outerRefractDp = 2.5f * pr;
                glass.chroma = 0.55f * pr;
                glass.rim = 0.24f + 0.42f * pr;
                glass.mag = 1f + 0.14f * pr;
                glass.magX = cx;
                glass.magY = cy;
                glass.tint = Ui.mix(0xFFFFFFFF, Ui.dark ? 0x1EFFFFFF : 0x14FFFFFF, pr);
                glass.shadowAlpha = 0.12f + 0.06f * pr;
                glass.extra = track.node;
                glass.draw(c, this, null);
                return true;
            }
            return false;
        }

        private void drawPlainKnob(float pr, Canvas c, float kh) {
            int fillCol = Ui.gStyle ? 0xFFFFFFFF : Ui.mix(0xFFFFFFFF, 0x55FFFFFF, pr);
            p.setColor(fillCol);
            p.setShadowLayer(Ui.dpf(3.5f), 0, Ui.dpf(1.2f), 0x24000000);
            c.drawRoundRect(knob, kh * 0.5f, kh * 0.5f, p);
            p.clearShadowLayer();
            if (pr > 0.02f && !Ui.gStyle) {
                rimP.setStrokeWidth(Ui.dpf(1.2f));
                rimP.setColor(Ui.alpha(0xFFFFFFFF, 0.78f * pr));
                c.drawRoundRect(knob, kh * 0.5f, kh * 0.5f, rimP);
            }
        }
    }

    /** Slider with a white pill thumb that becomes a glass lens while dragging. */
    static final class GlassSlider extends View {
        float value;
        int steps;
        java.util.function.Consumer<Float> change;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF(), knob = new RectF();
        private final Ui.Spring lens = new Ui.Spring(520f, 0.72f, 0.002f);
        private final Glass.Surface glass = new Glass.Surface();
        private final Track track = new Track();

        GlassSlider(Context c, float value, int steps) {
            super(c);
            this.value = value;
            this.steps = steps;
            lens.onUpdate = this::invalidate;
            glass.blur = false;
            glass.refractDp = 10f;
            glass.edgeDp = 12f;
            glass.chroma = 0.7f;
            glass.rim = 0.55f;
            glass.tint = 0x10FFFFFF;
            glass.shadowAlpha = 0.18f;
            glass.strokeColor = 0x1A000000;
        }

        @Override protected void onMeasure(int w, int h) {
            setMeasuredDimension(MeasureSpec.getSize(w), Ui.dp(40));
        }

        private float pad() { return Ui.dpf(18); }

        @Override public boolean onTouchEvent(android.view.MotionEvent e) {
            float v = Ui.clamp((e.getX() - pad()) / (getWidth() - pad() * 2), 0f, 1f);
            if (steps > 0) v = Math.round(v * steps) / (float) steps;
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    getParent().requestDisallowInterceptTouchEvent(true);
                    lens.to(1f);
                    // fall through
                case android.view.MotionEvent.ACTION_MOVE:
                    if (v != value) { value = v; if (change != null) change.accept(value); }
                    invalidate();
                    return true;
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    lens.to(0f);
                    return true;
            }
            return true;
        }

        private void drawTrack(Canvas c) {
            float cy = getHeight() / 2f, x = pad() + (getWidth() - pad() * 2) * value;
            float half = Ui.dpf(Ui.gStyle ? 3f : 2.5f);
            r.set(pad(), cy - half, getWidth() - pad(), cy + half);
            p.setColor(Ui.dark ? 0xFF3A3A3C : 0xFFE5E5EA);
            c.drawRoundRect(r, r.height() / 2, r.height() / 2, p);
            r.right = x;
            p.setColor(Ui.ACCENT);
            c.drawRoundRect(r, r.height() / 2, r.height() / 2, p);
        }

        @Override protected void onDraw(Canvas c) {
            float l = lens.value;
            float cx = pad() + (getWidth() - pad() * 2) * value, cy = getHeight() / 2f;
            if (Ui.eStyle) {
                Expressive.drawSlider(c, pad(), getWidth() - pad(), cy, value, l, Ui.dpf(16), Ui.dpf(36), Ui.primaryContainer(), Ui.dark ? GFx.tail(GFx.BLUE) : GFx.base(GFx.BLUE));
                return;
            }
            if (drawUnifiedSlider(l, cy, c, cx)) return;
            float w = Ui.lerp(Ui.dpf(30), Ui.dpf(46), l), h = Ui.lerp(Ui.dpf(20), Ui.dpf(32), l);
            knob.set(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f);
            if (drawGlassSlider(c, l)) return;
            drawTrack(c);
            p.setColor(0xFFFFFFFF);
            p.setShadowLayer(Ui.dpf(3), 0, Ui.dpf(1), 0x33000000);
            c.drawRoundRect(knob, h / 2, h / 2, p);
            p.clearShadowLayer();
        }

        private boolean drawUnifiedSlider(float l, float cy, Canvas c, float cx) {
            if (Ui.gStyle) {
                // One UI 9.x SESL expand seekbar: track expands 5dp -> 13dp while dragging, thumb 9dp -> 12dp with 2dp accent stroke
                float half = Ui.dpf(Ui.lerp(2.5f, 6.5f, l));
                r.set(pad(), cy - half, getWidth() - pad(), cy + half);
                p.setColor(Ui.dark ? 0xFF3A3A3D : 0xFFE4E4E7);
                c.drawRoundRect(r, half, half, p);
                r.right = Math.max(pad() + half * 2f, cx);
                p.setColor(Ui.ACCENT);
                c.drawRoundRect(r, half, half, p);
                float rad = Ui.lerp(Ui.dpf(9.5f), Ui.dpf(12.5f), l);
                p.setColor(0xFFFFFFFF);
                p.setShadowLayer(Ui.dpf(4), 0, Ui.dpf(1.5f), 0x33000000);
                c.drawCircle(cx, cy, rad, p);
                p.clearShadowLayer();
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(Ui.dpf(2f));
                p.setColor(Ui.ACCENT);
                c.drawCircle(cx, cy, rad - Ui.dpf(1f), p);
                p.setStyle(Paint.Style.FILL);
                return true;
            }
            return false;
        }

        private boolean drawGlassSlider(Canvas c, float l) {
            if (c.isHardwareAccelerated() && Glass.shadersOk && Ui.glass) {
                android.graphics.RecordingCanvas rc = track.begin(getWidth(), getHeight());
                try { drawTrack(rc); } finally { track.end(); }
                c.drawRenderNode(track.node);
                liftKnob(glass, knob, l, 0.16f);
                glass.extra = track.node;
                glass.draw(c, this, null);
                return true;
            }
            return false;
        }
    }
    /** Accent arc spinner. */
    static final class Spinner extends View {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF r = new RectF();
        Spinner(Context c) {
            super(c);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(Ui.dpf(2.6f));
            p.setColor(Ui.ACCENT);
        }
        @Override protected void onDraw(Canvas c) {
            if (Ui.eStyle) {
                AiStyle.loader(c, getWidth() / 2f, getHeight() / 2f, Ui.dpf(17), (android.os.SystemClock.uptimeMillis() % 100000) / 1000f);
                if (isShown()) postInvalidateOnAnimation();
                return;
            }
            p.setColor(Ui.ACCENT);
            float s = Ui.dpf(22);
            r.set(getWidth() / 2f - s / 2, getHeight() / 2f - s / 2, getWidth() / 2f + s / 2, getHeight() / 2f + s / 2);
            long t = android.os.SystemClock.uptimeMillis();
            float start = (t % 900) / 900f * 360f;
            float sweep = 40 + 200 * (float) Math.abs(Math.sin(t / 600.0));
            c.drawArc(r, start, sweep, false, p);
            if (isShown()) postInvalidateOnAnimation();
        }
    }

    static View spinner(Context c, int heightDp) {
        Spinner s = new Spinner(c);
        s.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(heightDp)));
        return s;
    }

    /** Centred message card with an icon and optional button (sign-in prompts, errors). */
    static View messageCard(Context c, int icon, String message, String button, View.OnClickListener click) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(Ui.dp(22), Ui.dp(26), Ui.dp(22), Ui.dp(24));
        GradientDrawable boxBg = Ui.round(Ui.card(), Ui.gStyle ? 26 : 22);
        boxBg.setStroke(Math.max(1, Ui.dp(0.75f)), Ui.dark ? 0x1AFFFFFF : 0x10000000);
        box.setBackground(Ui.eStyle ? new AiStyle.TonalDrawable(30) : boxBg);
        box.setElevation(Ui.dpf(1.5f));
        FrameLayout iconBadge = new FrameLayout(c);
        iconBadge.setBackground(Ui.eStyle ? new Expressive.ShapeTile(1, true) : Ui.round(Ui.alpha(Ui.ACCENT, Ui.dark ? 0.18f : 0.10f), 100));
        Icons.IconView iv = new Icons.IconView(c, icon, 26, Ui.eStyle ? 0xFFFFFFFF : Ui.ACCENT);
        iconBadge.addView(iv, new FrameLayout.LayoutParams(Ui.dp(28), Ui.dp(28), Gravity.CENTER));
        box.addView(iconBadge, new LinearLayout.LayoutParams(Ui.dp(52), Ui.dp(52)));
        TextView label = Ui.text(c, message, 14.5f, Ui.medium, Ui.text());
        label.setSingleLine(false);
        label.setGravity(Gravity.CENTER);
        label.setLineSpacing(Ui.dpf(2), 1f);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tl.topMargin = Ui.dp(14);
        box.addView(label, tl);
        if (button != null) {
            TextView b = Ui.text(c, button, 15, Ui.semibold, 0xFFFFFFFF);
            b.setGravity(Gravity.CENTER);
            b.setPadding(Ui.dp(22), 0, Ui.dp(22), 0);
            b.setBackground(Expressive.filled(100));
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(42));
            bl.topMargin = Ui.dp(16);
            box.addView(b, bl);
            b.setOnClickListener(click);
            Ui.press(b, 0.95f);
        }
        FrameLayout wrap = new FrameLayout(c);
        FrameLayout.LayoutParams wl = new FrameLayout.LayoutParams(Math.min(Ui.dp(300), Ui.screenW - Ui.dp(64)), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL);
        wrap.addView(box, wl);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(24);
        wrap.setLayoutParams(lp);
        return wrap;
    }

    static String nonEmpty(String s, String alt) { return TextUtils.isEmpty(s) ? alt : s; }
}
