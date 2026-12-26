package com.oneuibook.prism;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Shader;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/** B1D6: a few lines of the lyrics as a picture with the cover, to share. */
final class LyricsCard {
    static final int MAX_LINES = 5;
    private static final int WIDTH = 1080, PAD = 88, COVER = 168;

    private final Context c;
    private final Player.Track track;
    private final List<String> lines = new ArrayList<>();
    final TreeSet<Integer> chosen = new TreeSet<>();
    private final List<TextView> rows = new ArrayList<>();
    private ImageView preview;
    private Bitmap cover;
    AlertDialog dialog;

    private LyricsCard(Context c, Player.Track track) { this.c = c; this.track = track; }

    /** Opens the chooser; {@code at} is the line of the lyrics that starts chosen (-1: the first one). */
    static void open(Context c, Player.Track track, int at) {
        if (track == null) return;
        Lyrics.fetch(track, r -> {
            LyricsCard card = new LyricsCard(c, track);
            if (r == null || r.instrumental || !card.take(r, at)) { Player.toast(R.string.lyrics_none_msg); return; }
            card.show();
        });
    }

    /** Lines without words (breaks between verses) are left out. */
    boolean take(Lyrics.Result r, int at) {
        int first = 0;
        for (int i = 0; i < r.lines.size(); i++) {
            String text = r.lines.get(i).text == null ? "" : r.lines.get(i).text.trim();
            if (i == at) first = lines.size();
            if (!text.isEmpty() && !text.equals("♪")) lines.add(text);
        }
        if (lines.isEmpty()) return false;
        chosen.add(Math.min(first, lines.size() - 1));
        return true;
    }

    private void show() {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(20), Ui.dp(8), Ui.dp(20), 0);
        preview = new ImageView(c);
        preview.setAdjustViewBounds(true);
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        preview.setClipToOutline(true);
        preview.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View v, android.graphics.Outline o) {
                android.graphics.drawable.Drawable d = preview.getDrawable();
                if (d == null || d.getIntrinsicHeight() <= 0) return;
                float fit = Math.min(v.getWidth() / (float) d.getIntrinsicWidth(), v.getHeight() / (float) d.getIntrinsicHeight());
                int w = Math.round(d.getIntrinsicWidth() * fit), h = Math.round(d.getIntrinsicHeight() * fit), x = (v.getWidth() - w) / 2, y = (v.getHeight() - h) / 2;
                o.setRoundRect(x, y, x + w, y + h, Ui.dpf(16));
            }
        });
        preview.setMaxHeight(Ui.dp(220));
        box.addView(preview, new LinearLayout.LayoutParams(-1, -2));
        TextView hint = Ui.text(c, c.getString(R.string.lyrics_card_pick, MAX_LINES), 13f, Ui.regular, Ui.text2());
        hint.setPadding(0, Ui.dp(12), 0, Ui.dp(6));
        box.addView(hint);
        LinearLayout list = new LinearLayout(c);
        list.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < lines.size(); i++) {
            final int at = i;
            TextView row = Ui.text(c, lines.get(i), 16f, Ui.semibold, Ui.text());
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinHeight(Ui.dp(48));
            row.setPadding(Ui.dp(14), Ui.dp(8), Ui.dp(14), Ui.dp(8));
            row.setOnClickListener(v -> toggle(at));
            rows.add(row);
            list.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
        ScrollView scroll = new ScrollView(c);
        scroll.addView(list);
        box.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        dialog = new AlertDialog.Builder(c).setTitle(R.string.lyrics_card).setView(box)
                .setPositiveButton(R.string.share, (d, w) -> TrackActions.shareImage(c, render(track, cover, words()), "prism_lyrics"))
                .setNegativeButton(android.R.string.cancel, null).create();
        dialog.show();
        sync();
        scroll.post(() -> scroll.scrollTo(0, Math.max(0, rows.get(chosen.first()).getTop() - Ui.dp(24))));
        String art = Widgets.nonEmpty(track.art, Widgets.nonEmpty(track.artSmall, ""));
        if (!art.isEmpty()) Img.load(art, b -> { cover = b; if (dialog.isShowing()) sync(); });
    }

    void toggle(int i) {
        if (chosen.contains(i)) { if (chosen.size() > 1) chosen.remove(i); }
        else if (chosen.size() < MAX_LINES) chosen.add(i);
        else { Player.toast(c.getString(R.string.lyrics_card_full, MAX_LINES)); return; }
        sync();
    }

    List<String> words() {
        List<String> out = new ArrayList<>();
        for (int i : chosen) out.add(lines.get(i));
        return out;
    }

    private void sync() {
        for (int i = 0; i < rows.size(); i++) {
            boolean on = chosen.contains(i);
            TextView row = rows.get(i);
            row.setSelected(on);
            row.setTextColor(on ? Ui.text() : Ui.text2());
            row.setBackground(on ? Ui.round(Ui.ACCENT & 0x00FFFFFF | 0x33000000, 14) : null);
        }
        preview.setImageBitmap(render(track, cover, words()));
        preview.invalidateOutline();
    }

    /** The picture: cover, title and artist above the lines, on one dark tone of the cover. */
    static Bitmap render(Player.Track t, Bitmap cover, List<String> words) {
        float[] hsv = new float[3];
        Color.colorToHSV(DetailPanel.vivid(Img.palette(cover)), hsv);
        hsv[1] = Math.min(hsv[1], 0.62f);
        hsv[2] = 0.34f;   // white stays readable on every hue
        TextPaint big = paint(62f, Ui.heavy, 0xFFFFFFFF), name = paint(42f, Ui.bold, 0xFFFFFFFF), by = paint(36f, Ui.medium, 0xCCFFFFFF), mark = paint(30f, Ui.semibold, 0x99FFFFFF);
        int inner = WIDTH - PAD * 2;
        // Korean may break between any two letters: the joiner keeps its words whole
        String body = TextUtils.join("\n", words).replaceAll("(?<=[가-힣])(?=[가-힣])", "\u2060");
        StaticLayout text = StaticLayout.Builder.obtain(body, 0, body.length(), big, inner)
                .setLineSpacing(14f, 1.08f).setBreakStrategy(Layout.BREAK_STRATEGY_BALANCED).setIncludePad(false).build();
        int top = PAD + COVER + 72, height = Math.max(WIDTH, top + text.getHeight() + 150 + PAD);
        Bitmap out = Bitmap.createBitmap(WIDTH, height, Bitmap.Config.ARGB_8888);
        Canvas g = new Canvas(out);
        g.drawColor(Color.HSVToColor(hsv));
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        if (cover != null) {
            BitmapShader sh = new BitmapShader(soft(cover), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            float k = COVER / (float) Math.min(cover.getWidth(), cover.getHeight());
            Matrix m = new Matrix();
            m.setScale(k, k);
            m.postTranslate(PAD - (cover.getWidth() * k - COVER) / 2f, PAD - (cover.getHeight() * k - COVER) / 2f);
            sh.setLocalMatrix(m);
            p.setShader(sh);
        } else p.setColor(0x26FFFFFF);
        g.drawRoundRect(PAD, PAD, PAD + COVER, PAD + COVER, 28f, 28f, p);
        float x = PAD + COVER + 36, room = WIDTH - PAD - x;
        g.drawText(NowPlaying.ellipsize(t.name == null ? "" : t.name, name, room), x, PAD + 76, name);
        g.drawText(NowPlaying.ellipsize(LocalMusic.knownArtist(t.artist), by, room), x, PAD + 128, by);
        g.save();
        g.translate(PAD, top);
        text.draw(g);
        g.restore();
        g.drawText(LocalMusic.app.getString(R.string.app_name), PAD, height - PAD, mark);
        return out;
    }

    /** A picture kept on the graphics chip cannot be drawn into a file. */
    private static Bitmap soft(Bitmap b) {
        return b.getConfig() == Bitmap.Config.HARDWARE ? b.copy(Bitmap.Config.ARGB_8888, false) : b;
    }

    private static TextPaint paint(float size, android.graphics.Typeface face, int color) {
        TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        p.setTextSize(size);
        p.setTypeface(face);
        p.setColor(color);
        return p;
    }
}
