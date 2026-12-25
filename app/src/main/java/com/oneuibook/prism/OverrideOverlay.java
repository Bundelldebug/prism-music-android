package com.oneuibook.prism;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * B1C2 (Item 8): Fluid Glass Portal & Floating Arrival Pill for cross-device Override send/pull/receive.
 * Continuous breathing ambient glow (zero repeat jump), frosted translucent pill, and 10s safety timeout on pull.
 */
final class OverrideOverlay extends FrameLayout {
    private final PortalBgView portal;
    private final LinearLayout card;
    private Img.ArtView cover;
    private Icons.IconView badge;
    private TextView titleLabel;
    private TextView subLabel;
    private ValueAnimator anim;
    private final Runnable pullTimeoutRun = () -> finishPull(false);

    OverrideOverlay(Context c) {
        super(c);
        setVisibility(GONE);
        setClickable(false);
        setFocusable(false);

        portal = new PortalBgView(c);
        addView(portal, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        card = new LinearLayout(c);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(Ui.dp(14), Ui.dp(12), Ui.dp(20), Ui.dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xC4161822);
        bg.setCornerRadius(Ui.dpf(28));
        bg.setStroke(Math.max(1, Ui.dp(1)), 0x3DFFFFFF);
        card.setBackground(bg);
        card.setElevation(Ui.dpf(18));

        FrameLayout coverWrap = new FrameLayout(c);
        cover = new Img.ArtView(c, 14);
        cover.placeholderIcon = Icons.NOTE;
        coverWrap.addView(cover, new LayoutParams(Ui.dp(58), Ui.dp(58)));

        FrameLayout badgeWrap = new FrameLayout(c);
        badgeWrap.setBackground(Expressive.filled(100));
        badge = new Icons.IconView(c, Icons.OVERRIDE, 12, 0xFFFFFFFF);
        badgeWrap.addView(badge, new LayoutParams(Ui.dp(22), Ui.dp(22), Gravity.CENTER));
        LayoutParams blp = new LayoutParams(Ui.dp(22), Ui.dp(22), Gravity.BOTTOM | Gravity.END);
        coverWrap.addView(badgeWrap, blp);
        card.addView(coverWrap, new LinearLayout.LayoutParams(Ui.dp(58), Ui.dp(58)));

        LinearLayout texts = new LinearLayout(c);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(Ui.dp(14), 0, 0, 0);
        titleLabel = Ui.text(c, "", 14.5f, Ui.bold, 0xFFFFFFFF);
        titleLabel.setSingleLine(false);
        titleLabel.setMaxLines(2);
        texts.addView(titleLabel, Widgets.MW);
        subLabel = Ui.text(c, "", 12f, Ui.medium, 0xB8FFFFFF);
        subLabel.setPadding(0, Ui.dp(2), 0, 0);
        texts.addView(subLabel, Widgets.MW);
        card.addView(texts, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LayoutParams clp = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        clp.leftMargin = Ui.dp(24);
        clp.rightMargin = Ui.dp(24);
        addView(card, clp);
    }

    private void cancelAll() {
        removeCallbacks(pullTimeoutRun);
        if (anim != null) { anim.cancel(); anim = null; }
        card.animate().cancel();
    }

    void showSend(String peerName, String artUrl) {
        startAnim(false, getContext().getString(R.string.override_sending, peerName == null ? "" : peerName),
                peerName == null ? "" : peerName, artUrl);
    }

    void showReceive(String peerName, String artUrl) {
        startAnim(true, getContext().getString(R.string.override_received, peerName == null ? "" : peerName),
                peerName == null ? "" : peerName, artUrl);
    }

    /** Smooth continuous breathing ambient portal + rotating arc (no jump on repeat), with 10s safety timeout. */
    void showPullStart(String peerName, String artUrl) {
        cancelAll();
        String nm = peerName == null ? "" : peerName;
        titleLabel.setText(getContext().getString(R.string.override_pulling_from, nm));
        subLabel.setText(nm);
        subLabel.setVisibility(nm.isEmpty() ? GONE : VISIBLE);
        badge.setColor(0xFFFFFFFF);
        if (badge.getParent() instanceof View) ((View) badge.getParent()).setBackground(Expressive.filled(100));
        cover.setUrl(artUrl);
        portal.pullMode = true;
        portal.alphaMul = 0f;
        setVisibility(VISIBLE);
        card.setAlpha(0f);
        card.setScaleX(0.88f);
        card.setScaleY(0.88f);
        card.setTranslationY(-Ui.dpf(14));
        card.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f).setDuration(320)
                .setInterpolator(Ui.M3_SPATIAL).start();

        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(1800L);
        anim.setRepeatCount(ValueAnimator.INFINITE);
        anim.setRepeatMode(ValueAnimator.RESTART);
        anim.setInterpolator(new android.view.animation.LinearInterpolator());
        anim.addUpdateListener(a -> {
            float t = (float) a.getAnimatedValue();
            portal.phase = t;
            portal.alphaMul = Math.min(1f, portal.alphaMul + 0.08f);
            portal.invalidate();
            float breathe = 1f + 0.025f * (float) Math.sin(t * Math.PI * 2.0);
            cover.setScaleX(breathe);
            cover.setScaleY(breathe);
        });
        anim.start();
        postDelayed(pullTimeoutRun, 10_000L);
    }

    /** Completes or dismisses an active pull animation smoothly in sync with NowPlaying arrival. */
    void finishPull(boolean ok) {
        if (getVisibility() != VISIBLE) return;
        cancelAll();
        cover.setScaleX(1f);
        cover.setScaleY(1f);
        if (!ok) {
            card.animate().alpha(0f).scaleX(0.86f).scaleY(0.86f).translationY(Ui.dpf(12)).setDuration(200)
                    .withEndAction(() -> { setVisibility(GONE); portal.alphaMul = 0f; }).start();
            return;
        }
        anim = Ui.animate(0f, 1f, 220, Ui.EMPHASIZED, a -> {
            float t = (float) a.getAnimatedValue();
            portal.alphaMul = 1f - t;
            portal.phase += 0.03f;
            portal.invalidate();
            card.setAlpha(1f - t);
            float sc = 1f + 0.08f * t;
            card.setScaleX(sc);
            card.setScaleY(sc);
            card.setTranslationY(-Ui.dpf(18) * t);
        });
        anim.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) { setVisibility(GONE); }
        });
    }

    private void startAnim(boolean isReceive, String text, String sub, String artUrl) {
        cancelAll();
        titleLabel.setText(text);
        subLabel.setText(sub);
        subLabel.setVisibility(sub.isEmpty() ? GONE : VISIBLE);
        badge.setColor(0xFFFFFFFF);
        if (badge.getParent() instanceof View) ((View) badge.getParent()).setBackground(Expressive.filled(100));
        cover.setUrl(artUrl);
        portal.pullMode = isReceive;
        setVisibility(VISIBLE);
        anim = Ui.animate(0f, 1f, 1180, Ui.EMPHASIZED, a -> {
            float t = (float) a.getAnimatedValue();
            portal.phase = t;
            float alpha = t < 0.16f ? (t / 0.16f) : (t > 0.72f ? Math.max(0f, (1f - t) / 0.28f) : 1f);
            portal.alphaMul = alpha;
            portal.invalidate();

            float scale;
            float dy;
            if (!isReceive) {
                scale = t < 0.24f ? (0.86f + 0.14f * (t / 0.24f)) : (t > 0.70f ? (1f - 0.14f * ((t - 0.70f) / 0.30f)) : 1f);
                dy = t < 0.24f ? Ui.dpf(20) * (1f - t / 0.24f) : (t > 0.70f ? -Ui.dpf(34) * ((t - 0.70f) / 0.30f) : 0f);
            } else {
                scale = t < 0.26f ? (0.82f + 0.21f * (t / 0.26f)) : (t < 0.50f ? 1.03f - 0.03f * ((t - 0.26f) / 0.24f) : 1f);
                dy = t < 0.26f ? -Ui.dpf(24) * (1f - t / 0.26f) : 0f;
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

    private static final class PortalBgView extends View {
        final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF arcRect = new RectF();
        float phase;
        float alphaMul;
        boolean pullMode;
        private int lastAccent;
        private float lastR = -1f;
        private RadialGradient glow;

        PortalBgView(Context c) {
            super(c);
            arcPaint.setStyle(Paint.Style.STROKE);
            arcPaint.setStrokeCap(Paint.Cap.ROUND);
        }

        @Override protected void onDraw(Canvas c) {
            if (alphaMul <= 0.01f) return;
            float cx = getWidth() * 0.5f, cy = getHeight() * 0.5f;
            float pulse = 0.90f + 0.14f * (float) Math.sin(phase * Math.PI * 2.0);
            float r = Ui.dpf(185) * pulse;
            if (Math.abs(lastR - r) > 4f || lastAccent != Ui.ACCENT || glow == null) {
                lastR = r;
                lastAccent = Ui.ACCENT;
                glow = new RadialGradient(cx, cy, r,
                        new int[]{Ui.alpha(Ui.ACCENT, 0.34f), Ui.alpha(Ui.ACCENT, 0.12f), 0x00000000},
                        new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP);
                glowPaint.setShader(glow);
            }
            glowPaint.setAlpha(Math.round(alphaMul * 255f));
            c.drawCircle(cx, cy, r, glowPaint);

            if (pullMode) {
                float ar = Ui.dpf(108) * (0.98f + 0.04f * (float) Math.sin(phase * Math.PI * 2.0));
                arcRect.set(cx - ar, cy - ar, cx + ar, cy + ar);
                arcPaint.setStrokeWidth(Ui.dpf(2.5f));
                arcPaint.setColor(Ui.alpha(Ui.ACCENT, 0.55f * alphaMul));
                float startDeg = phase * 360f;
                c.drawArc(arcRect, startDeg, 78f, false, arcPaint);
                arcPaint.setColor(Ui.alpha(0xFFFFFFFF, 0.25f * alphaMul));
                c.drawArc(arcRect, startDeg + 180f, 52f, false, arcPaint);
            }
        }
    }
}
