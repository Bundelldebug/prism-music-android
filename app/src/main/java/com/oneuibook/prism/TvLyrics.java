package com.oneuibook.prism;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Shader;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/** Lyrics without touch: the sung line stays in one place and fills up word by word. Used on TV and watch. */
final class TvLyrics extends View {
    private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG), small = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fade = new Paint();
    private final boolean centred;
    private final float gap, anchor;
    private final List<StaticLayout> lines = new ArrayList<>(), under = new ArrayList<>();
    private final Ui.Spring offset = new Ui.Spring(120f, 0.95f, 0.5f);
    private Lyrics.Result result;
    private String trackId;
    private String message = "";
    private int laidWidth = -1, current = -1;
    Runnable onChange;
    /** Whose song is shown; this device's own unless a remote sets another. */
    Source source = new Source() {
        @Override public Player.Track track() { return Player.track; }
        @Override public long position() { return Player.position(); }
        @Override public boolean playing() { return Player.playing; }
    };

    interface Source {
        Player.Track track();
        long position();
        boolean playing();
    }

    TvLyrics(Context c, float sizeSp, boolean centred) {
        super(c);
        this.centred = centred;
        text.setTypeface(Ui.heavy);
        text.setTextSize(Ui.sp(sizeSp));
        small.setTypeface(Ui.medium);
        small.setTextSize(Ui.sp(sizeSp * 0.56f));
        gap = Ui.sp(sizeSp * 0.8f);
        anchor = centred ? 0.45f : 0.38f;
        fade.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        offset.onUpdate = this::invalidate;
    }

    boolean hasLyrics() { return result != null && !result.lines.isEmpty(); }

    /** Loads the lyrics of the song that plays now, if they are not shown already. */
    void follow() {
        Player.Track t = source.track();
        String id = t == null ? null : t.id;
        if (java.util.Objects.equals(id, trackId)) return;
        trackId = id;
        show(null, "");
        if (t == null || !Settings.pref(getContext(), "lyrics", true)) return;
        message = getContext().getString(R.string.loading);
        Lyrics.fetch(t, r -> {
            if (!java.util.Objects.equals(trackId, t.id)) return;
            show(r, getContext().getString(R.string.no_lyrics));
        });
    }

    private void show(Lyrics.Result r, String none) {
        result = r;
        message = none;
        laidWidth = current = -1;
        offset.snap(0);
        invalidate();
        if (onChange != null) onChange.run();
    }

    private void lay() {
        int w = getWidth() - getPaddingLeft() - getPaddingRight();
        if (w == laidWidth || w <= 0 || result == null) return;
        laidWidth = w;
        lines.clear();
        under.clear();
        for (Lyrics.Line l : result.lines) {
            lines.add(layout(l.text == null || l.text.isEmpty() ? "♪" : l.text, text, w));
            under.add(l.trans == null || l.trans.isEmpty() ? null : layout(l.trans, small, w));
        }
    }

    private StaticLayout layout(String s, TextPaint p, int w) {
        return StaticLayout.Builder.obtain(s, 0, s.length(), p, w)
                .setAlignment(centred ? Layout.Alignment.ALIGN_CENTER : Layout.Alignment.ALIGN_NORMAL).setIncludePad(false).build();
    }

    private float height(int i) {
        StaticLayout u = under.get(i);
        return lines.get(i).getHeight() + (u == null ? 0 : u.getHeight() + gap * 0.2f);
    }

    private float top(int i) {
        float y = 0;
        for (int k = 0; k < i; k++) y += height(k) + gap;
        return y;
    }

    @Override protected void onDraw(Canvas c) {
        if (!hasLyrics()) {
            if (message.isEmpty()) return;
            small.setColor(0x99FFFFFF);
            small.setTextAlign(centred ? Paint.Align.CENTER : Paint.Align.LEFT);
            c.drawText(message, centred ? getWidth() / 2f : getPaddingLeft(), getHeight() * 0.48f, small);
            small.setTextAlign(Paint.Align.LEFT);
            return;
        }
        lay();
        long pos = source.position() + Lyrics.syncOffsetMs(getContext(), trackId);
        follow(pos);
        int save = c.saveLayer(0, 0, getWidth(), getHeight(), null);
        float y = getHeight() * anchor - offset.value;
        for (int i = 0; i < lines.size(); i++) {
            float h = height(i);
            if (y + h > 0 && y < getHeight()) drawLine(c, i, y, pos);
            y += h + gap;
        }
        fade.setShader(new LinearGradient(0, 0, 0, getHeight(), new int[]{0, 0xFF000000, 0xFF000000, 0},
                new float[]{0f, 0.2f, 0.75f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, getWidth(), getHeight(), fade);
        c.restoreToCount(save);
        if (source.playing() && result.synced) postInvalidateDelayed(33);
    }

    private void follow(long pos) {
        int now = -1;
        if (result.synced) {
            for (int i = 0; i < result.lines.size() && result.lines.get(i).time <= pos; i++) now = i;
        } else if (source.track() != null && source.track().duration > 0) {
            now = Math.round((result.lines.size() - 1) * Ui.clamp(pos / (float) source.track().duration, 0f, 1f));
        }
        if (now == current) return;
        boolean first = current < 0;
        current = now;
        float to = top(Math.max(0, now));
        if (first) offset.snap(to); else offset.to(to);
    }

    private void drawLine(Canvas c, int i, float y, long pos) {
        StaticLayout l = lines.get(i);
        Lyrics.Line line = result.lines.get(i);
        boolean now = result.synced && i == current;
        c.save();
        c.translate(getPaddingLeft(), y);
        text.setColor(!result.synced ? 0xE6FFFFFF : now && line.words != null ? 0x73FFFFFF : now ? 0xFFFFFFFF : 0x59FFFFFF);
        l.draw(c);
        if (now && line.words != null) fillWords(c, l, line, pos);
        StaticLayout u = under.get(i);
        if (u != null) {
            small.setColor(now ? 0xCCFFFFFF : 0x4DFFFFFF);
            c.translate(0, l.getHeight() + gap * 0.2f);
            u.draw(c);
        }
        c.restore();
    }

    private void fillWords(Canvas c, StaticLayout l, Lyrics.Line line, long pos) {
        float sung = 0;
        for (Lyrics.Word w : line.words) {
            if (pos >= w.start + w.duration) sung += w.text.length();
            else { if (pos > w.start) sung += w.text.length() * (pos - w.start) / (float) w.duration; break; }
        }
        int length = l.getText().length(), whole = Math.min(length, (int) sung);
        text.setColor(0xFFFFFFFF);
        for (int k = 0; k < l.getLineCount(); k++) {
            int from = l.getLineStart(k), end = l.getLineEnd(k);
            if (whole < from) break;
            float right = whole >= end ? l.getLineRight(k) : l.getPrimaryHorizontal(whole);
            if (whole < end - 1) right += (l.getPrimaryHorizontal(whole + 1) - right) * (sung - whole);
            c.save();
            c.clipRect(0, l.getLineTop(k), Math.max(0, right), l.getLineBottom(k));
            l.draw(c);
            c.restore();
        }
    }
}
