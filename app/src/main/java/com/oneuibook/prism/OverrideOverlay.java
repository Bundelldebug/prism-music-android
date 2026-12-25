package com.oneuibook.prism;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Animated glass overlay for cross-device Override send/receive transitions.
 * Renders concentric expanding/contracting accent ripples + gliding rounded cover card + status label.
 */
final class OverrideOverlay extends FrameLayout {
    private final RingView rings;
    private final LinearLayout card;
    private Img.ArtView cover;
    private Icons.IconView badge;
    private TextView label;
    private ValueAnimator anim;
    private boolean receiving;

    OverrideOverlay(Context c) {
        super(c);
        setVisibility(GONE);
        setClickable(false);
        setFocusable(false);

        rings = new RingView(c);
        addView(rings, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        addCard(c);

        FrameLayout.LayoutParams clp = addBadgeAndLabel(c);
        addView(card, clp);
    }

    private void addCard(Context c) {
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(Ui.dp(26), Ui.dp(20), Ui.dp(26), Ui.dp(20));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xD218181E);
        bg.setCornerRadius(Ui.dpf(28));
        bg.setStroke(Math.max(1, Ui.dp(1)), 0x33FFFFFF);
        card.setBackground(bg);
        card.setElevation(Ui.dpf(18));

        cover = new Img.ArtView(c, 20);
        cover.placeholderIcon = Icons.NOTE;
        card.addView(cover, new LinearLayout.LayoutParams(Ui.dp(92), Ui.dp(92)));
    }

    private FrameLayout.LayoutParams addBadgeAndLabel(Context c) {
        FrameLayout badgeWrap = new FrameLayout(c);
        badgeWrap.setBackground(Expressive.filled(100));
        badge = new Icons.IconView(c, Icons.OVERRIDE, 18, 0xFFFFFFFF);
        badgeWrap.addView(badge, new LayoutParams(Ui.dp(34), Ui.dp(34)));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(Ui.dp(34), Ui.dp(34));
        blp.topMargin = Ui.dp(12);
        card.addView(badgeWrap, blp);

        label = Ui.text(c, "", 14f, Ui.bold, 0xFFFFFFFF);
        label.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        llp.topMargin = Ui.dp(10);
        card.addView(label, llp);

        LayoutParams clp = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        return clp;
    }

    void showSend(String peerName, String artUrl) {
        startAnim(false, getContext().getString(R.string.override_sending, peerName == null ? "" : peerName), artUrl);
    }

    void showReceive(String peerName, String artUrl) {
        startAnim(true, getContext().getString(R.string.override_received, peerName == null ? "" : peerName), artUrl);
    }

    /** Item 12: Pull-in animation started right when user taps the remote CD pill or Now Bar pull action. */
    void showPullStart(String peerName, String artUrl) {
        this.receiving = true;
        label.setText(getContext().getString(R.string.override_pulling_from, peerName == null ? "" : peerName));
        badge.setColor(0xFFFFFFFF);
        if (badge.getParent() instanceof View) ((View) badge.getParent()).setBackground(Expressive.filled(100));
        cover.setUrl(artUrl);
        setVisibility(VISIBLE);
        if (anim != null) anim.cancel();
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(920L);
        anim.setRepeatCount(ValueAnimator.INFINITE);
        anim.setInterpolator(Ui.FLUID_OUT);
        anim.addUpdateListener(a -> {
            float t = (float) a.getAnimatedValue();
            rings.progress = t;
            rings.receiving = true;
            rings.invalidate();
            float breathe = 0.94f + 0.06f * (float) Math.sin(t * Math.PI * 2.0);
            card.setAlpha(1f);
            card.setScaleX(breathe);
            card.setScaleY(breathe);
            card.setTranslationY(-Ui.dpf(18) * (1f - t));
        });
        anim.start();
    }

    /** Completes or dismisses an active pull animation cleanly. */
    void finishPull(boolean ok) {
        if (getVisibility() != VISIBLE) return;
        if (anim != null) anim.cancel();
        if (!ok) {
            card.animate().alpha(0f).scaleX(0.84f).scaleY(0.84f).setDuration(220)
                    .withEndAction(() -> setVisibility(GONE)).start();
            return;
        }
        anim = Ui.animate(0f, 1f, 360, Ui.EMPHASIZED, a -> {
            float t = (float) a.getAnimatedValue();
            rings.progress = 0.6f + 0.4f * t;
            rings.receiving = true;
            rings.invalidate();
            card.setAlpha(1f - t);
            float sc = 1f + 0.16f * t;
            card.setScaleX(sc);
            card.setScaleY(sc);
        });
        anim.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) { setVisibility(GONE); }
        });
    }

    private void startAnim(boolean isReceive, String text, String artUrl) {
        this.receiving = isReceive;
        label.setText(text);
        badge.setColor(0xFFFFFFFF);
        if (badge.getParent() instanceof View) ((View) badge.getParent()).setBackground(Expressive.filled(100));
        cover.setUrl(artUrl);
        setVisibility(VISIBLE);
        if (anim != null) anim.cancel();
        anim = Ui.animate(0f, 1f, 1450, Ui.EMPHASIZED, a -> {
            float t = (float) a.getAnimatedValue();
            rings.progress = t;
            rings.receiving = receiving;
            rings.invalidate();

            float alpha = t < 0.16f ? (t / 0.16f) : (t > 0.78f ? Math.max(0f, (1f - t) / 0.22f) : 1f);
            float scale;
            float dy;
            if (!receiving) {
                scale = t < 0.25f ? (0.86f + 0.14f * (t / 0.25f)) : (t > 0.72f ? (1f - 0.24f * ((t - 0.72f) / 0.28f)) : 1f);
                dy = t < 0.25f ? Ui.dpf(26) * (1f - t / 0.25f) : (t > 0.72f ? -Ui.dpf(52) * ((t - 0.72f) / 0.28f) : 0f);
            } else {
                scale = t < 0.28f ? (0.78f + 0.25f * (t / 0.28f)) : (t < 0.52f ? 1.03f - 0.03f * ((t - 0.28f) / 0.24f) : 1f);
                dy = t < 0.28f ? -Ui.dpf(40) * (1f - t / 0.28f) : 0f;
            }
            card.setAlpha(alpha);
            card.setScaleX(scale);
            card.setScaleY(scale);
            card.setTranslationY(dy);
        });
        anim.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) { setVisibility(GONE); }
        });
    }

    private static final class RingView extends View {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float progress;
        boolean receiving;

        RingView(Context c) {
            super(c);
            p.setStyle(Paint.Style.STROKE);
        }

        @Override protected void onDraw(Canvas c) {
            float cx = getWidth() * 0.5f, cy = getHeight() * 0.5f;
            float base = Ui.dpf(95);
            p.setStrokeWidth(Ui.dpf(2.5f));
            for (int i = 0; i < 3; i++) {
                float localT = Ui.clamp((progress - i * 0.11f) / 0.78f, 0f, 1f);
                if (localT <= 0f || localT >= 1f) continue;
                float r = receiving ? base * (2.2f - 1.55f * localT) : base * (0.45f + 1.85f * localT);
                float a = receiving ? (localT < 0.3f ? localT / 0.3f : 1f - (localT - 0.3f) / 0.7f) : (1f - localT);
                p.setColor((Ui.ACCENT & 0x00FFFFFF) | (Math.round(a * 0.75f * 255f) << 24));
                c.drawCircle(cx, cy, r, p);
            }
        }
    }
}
