package com.oneuibook.prism;

import android.animation.TimeInterpolator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.widget.TextView;

/** Theme, metrics, typography and small animation helpers shared by every screen. */
final class Ui {
    private Ui() {}

    static float density = 3f;
    static float fontScale = 1f;
    static boolean dark;
    static boolean glass = true;
    static int screenW, screenH;
    static int statusInset, navInset, imeInset;
    static int captionInset, leftInset, rightInset;
    static boolean isGoogleBook;
    static boolean desktopUi;
    static String desktopUiMode = "auto";
    static Boolean forceGoogleBookForTest;

    static final int ACCENT_DEFAULT = 0xFFE92D44;
    static int ACCENT = ACCENT_DEFAULT;
    static final String[] ACCENT_KEYS = {"red", "blue", "violet", "teal", "green", "orange", "pink", "dynamic"};
    static final int[] ACCENT_COLORS = {0xFFE92D44, 0xFF387AFF, 0xFF7B61FF, 0xFF0FB59D, 0xFF28B457, 0xFFF26D21, 0xFFE84593, 0};
    static final int[] ACCENT_LABELS = {R.string.accent_red, R.string.accent_blue, R.string.accent_violet, R.string.accent_teal,
            R.string.accent_green, R.string.accent_orange, R.string.accent_pink, R.string.accent_dynamic};
    static final TimeInterpolator EMPHASIZED = new PathInterpolator(0.2f, 0f, 0f, 1f);
    static final TimeInterpolator DECEL = new PathInterpolator(0.05f, 0.7f, 0.1f, 1f);
    /** Ease in and out (Material's fast-out-slow-in) and its decelerating half: the A style player's timed moves. */
    static final TimeInterpolator FLUID = new PathInterpolator(0.4f, 0f, 0.2f, 1f);
    static final TimeInterpolator FLUID_OUT = new PathInterpolator(0f, 0f, 0.2f, 1f);
    static final TimeInterpolator STANDARD = new PathInterpolator(0.2f, 0f, 0f, 1f);
    static final TimeInterpolator ACCEL = new PathInterpolator(0.3f, 0f, 0.8f, 0.15f);
    // Flat G-style motion curves
    static final TimeInterpolator ONEUI_RECOIL_PRESS = new PathInterpolator(0f, 0f, 1f, 1f);
    static final TimeInterpolator ONEUI_RECOIL_RELEASE = new PathInterpolator(0.22f, 0.25f, 0f, 1f);
    static final TimeInterpolator ONEUI_SINE_80 = new PathInterpolator(0.33f, 0f, 0.20f, 1f);
    static final TimeInterpolator ONEUI_SINE_90 = new PathInterpolator(0.33f, 0f, 0.10f, 1f);
    static final TimeInterpolator ONEUI_POPUP_ENTER = new PathInterpolator(0.365f, 0.483f, 0f, 1.215f);
    // E-style (Google AI / Material 3 Expressive) motion curves
    static final TimeInterpolator M3_SPATIAL = new PathInterpolator(0.42f, 1.67f, 0.21f, 0.90f);
    static final TimeInterpolator M3_SPATIAL_SLOW = new PathInterpolator(0.39f, 1.29f, 0.35f, 0.98f);
    static final TimeInterpolator M3_EFFECTS = new PathInterpolator(0.31f, 0.94f, 0.34f, 1.00f);

    static Typeface regular, medium, semibold, bold, heavy;

    static String accentPrefKey(String source) {
        if ("local".equals(source)) return "accent_color_local";
        if ("ytm".equals(source)) return "accent_color_ytm";
        if ("tidal".equals(source)) return "accent_color_tidal";
        return "accent_color_spotify";
    }

    static String accentKey(SharedPreferences p, String source) {
        if (p == null) return "red";
        String k = p.getString(accentPrefKey(source), null);
        if (k != null && !k.isEmpty()) return k;
        return p.getString("accent_color", "red");
    }

    static String accentKey(SharedPreferences p) {
        if (p == null) return "red";
        String src = p.getString("source", Spotify.loggedIn() ? "spotify" : "local");
        return accentKey(p, src);
    }

    static void setAccentForSource(Context c, String source, String key) {
        if (c == null || key == null) return;
        String src = (source == null || source.isEmpty()) ? MainActivity.source(c) : source;
        SharedPreferences p = MainActivity.prefs(c);
        p.edit().putString(accentPrefKey(src), key).apply();
        if (src.equals(MainActivity.source(c))) ACCENT = resolveAccent(c, key);
    }

    static void syncAccent(Context c) {
        if (c == null) return;
        GFx.apply(c);
        ACCENT = resolveAccent(c, accentKey(MainActivity.prefs(c), MainActivity.source(c)));
    }

    static int resolveAccent(Context c, String key) {
        // the E style has its own colour system; the user's accent returns with the other styles
        if (eStyle) {
            if (GFx.oneColour()) return dark ? mix(GFx.base(GFx.BLUE), 0xFFFFFFFF, 0.14f) : GFx.deep();
            return dark ? 0xFF4C8DF6 : 0xFF0B57D0;
        }
        if ("dynamic".equals(key)) {
            try {
                int col = c.getColor(dark ? android.R.color.system_accent1_300 : android.R.color.system_accent1_600);
                return (col & 0xFFFFFF) | 0xFF000000;
            } catch (Throwable ignored) {
                return ACCENT_DEFAULT;
            }
        }
        for (int i = 0; i < ACCENT_KEYS.length; i++)
            if (ACCENT_KEYS[i].equals(key) && ACCENT_COLORS[i] != 0) return ACCENT_COLORS[i];
        return ACCENT_DEFAULT;
    }

    static void init(Context c, SharedPreferences p) {
        density = c.getResources().getDisplayMetrics().density;
        fontScale = Math.min(1.3f, c.getResources().getConfiguration().fontScale);
        screenW = c.getResources().getDisplayMetrics().widthPixels;
        screenH = c.getResources().getDisplayMetrics().heightPixels;
        String style = p.getString("player_style", "prism");
        eStyle = "google".equals(style);
        gStyle = "oneui".equals(style) || eStyle;
        String theme = p.getString("theme", "system");
        if ("dark".equals(theme)) dark = true;
        else if ("light".equals(theme)) dark = false;
        else dark = (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        glass = p.getBoolean("glass", true);
        glassT = readGlassT(p);
        unfoldTablet = "tablet".equals(p.getString("unfold_ui", "fold"));
        coverRightRail = p.getBoolean("cover_right_rail", false);
        desktopUiMode = p.getString("desktop_ui_mode", "auto");
        isGoogleBook = detectGoogleBook(c);
        desktopUi = computeDesktopUi(c, screenW, screenH);
        GFx.apply(c);
        ACCENT = resolveAccent(c, accentKey(p));
        Typeface base = Typeface.SANS_SERIF;
        if (eStyle) {
            Typeface gs = Typeface.create("google-sans-flex", Typeface.NORMAL);
            if (gs == null || gs.equals(Typeface.DEFAULT)) gs = Typeface.create("google-sans", Typeface.NORMAL);
            if (gs != null && !gs.equals(Typeface.DEFAULT)) base = gs;
        }
        regular = Typeface.create(base, 400, false);
        medium = Typeface.create(base, 500, false);
        semibold = Typeface.create(base, 600, false);
        bold = Typeface.create(base, 700, false);
        heavy = Typeface.create(base, 800, false);
    }

    static int dp(float v) { return Math.round(v * density); }

    /**
     * Galaxy Z Fold8 cover screen (16:10) and similar short-and-wide portrait phones: phone width class,
     * but much less height than a 19.5:9 phone, so cards are made shorter to keep content on screen.
     */
    static boolean cover() {
        float wd = screenW / density;
        float ratio = screenH / (float) Math.max(1, screenW);
        return wd < 600 && ratio > 1f && ratio <= 1.75f;
    }

    /** Wide foldable inner screen (4:3 aspect ratio, e.g. Galaxy Z Fold8 unfolded). */
    static boolean wideInner() {
        float wd = screenW / density, hd = screenH / density;
        float minD = Math.min(wd, hd), maxD = Math.max(wd, hd);
        return minD >= 600 && (maxD / Math.max(1f, minD)) <= 1.45f;
    }

    /** Detects Googlebook OS / Aluminium OS / Android Desktop PC form factor. */
    static boolean detectGoogleBook(Context c) {
        if (forceGoogleBookForTest != null) return forceGoogleBookForTest;
        if (c != null) {
            try {
                android.content.pm.PackageManager pm = c.getPackageManager();
                if (pm != null && (pm.hasSystemFeature("android.hardware.type.pc")
                        || pm.hasSystemFeature("org.chromium.arc")
                        || pm.hasSystemFeature("org.chromium.arc.device_management")
                        || pm.hasSystemFeature("com.google.android.feature.GOOGLEBOOK")
                        || pm.hasSystemFeature("com.google.android.feature.DESKTOP"))) {
                    return true;
                }
            } catch (Throwable ignored) {}
        }
        String sig = ((android.os.Build.BRAND == null ? "" : android.os.Build.BRAND) + " "
                + (android.os.Build.PRODUCT == null ? "" : android.os.Build.PRODUCT) + " "
                + (android.os.Build.MODEL == null ? "" : android.os.Build.MODEL) + " "
                + (android.os.Build.DEVICE == null ? "" : android.os.Build.DEVICE) + " "
                + (android.os.Build.DISPLAY == null ? "" : android.os.Build.DISPLAY))
                .toLowerCase(java.util.Locale.US);
        return sig.contains("googlebook") || sig.contains("aluminium") || sig.contains("alos");
    }

    /** True when an actual non-virtual physical QWERTY keyboard or desktop no-touch configuration is attached. */
    static boolean hasDesktopInput(Context c) {
        if (c == null) return false;
        Configuration cfg = c.getResources().getConfiguration();
        if (cfg.touchscreen == Configuration.TOUCHSCREEN_NOTOUCH
                || cfg.navigation == Configuration.NAVIGATION_TRACKBALL) {
            return true;
        }
        try {
            for (int id : android.view.InputDevice.getDeviceIds()) {
                android.view.InputDevice dev = android.view.InputDevice.getDevice(id);
                if (dev != null && !dev.isVirtual()
                        && dev.getKeyboardType() == android.view.InputDevice.KEYBOARD_TYPE_ALPHABETIC
                        && (dev.getSources() & android.view.InputDevice.SOURCE_KEYBOARD) == android.view.InputDevice.SOURCE_KEYBOARD) {
                    return true;
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }

    /** Computes whether Prism should render the PC-like desktop shell for the current window size. */
    static boolean computeDesktopUi(Context c, int wPx, int hPx) {
        float d = Math.max(1f, density);
        float wd = wPx / d, hd = hPx / d;
        if ("tablet".equals(desktopUiMode)) return false;
        if ("desktop".equals(desktopUiMode)) return wd >= 680f && hd >= 440f;
        return (isGoogleBook || (wd >= 840f && hd >= 520f && hasDesktopInput(c))) && wd >= 680f && hd >= 440f;
    }

    /** Updates screen metrics & desktop UI mode on freeform resize / fold / configuration changes. */
    static void updateWindowMetrics(Context c, int wPx, int hPx) {
        if (c != null) {
            density = c.getResources().getDisplayMetrics().density;
            fontScale = Math.min(1.3f, c.getResources().getConfiguration().fontScale);
            isGoogleBook = detectGoogleBook(c);
        }
        if (wPx > 0) screenW = wPx;
        if (hPx > 0) screenH = hPx;
        desktopUi = computeDesktopUi(c, screenW, screenH);
    }
    static float dpf(float v) { return v * density; }
    static float sp(float v) { return v * density * fontScale; }

    // ---- palette (Style A, Flat G & Google AI E) ----
    static int bg() { return eStyle ? (dark ? 0xFF000000 : 0xFFFDFDFE) : (dark ? (gStyle ? 0xFF010102 : 0xFF000000) : (gStyle ? 0xFFF2F2F5 : 0xFFFFFFFF)); }
    static int groupedBg() { return eStyle ? (dark ? 0xFF000000 : 0xFFFDFDFE) : (dark ? (gStyle ? 0xFF010102 : 0xFF000000) : (gStyle ? 0xFFF2F2F5 : 0xFFF2F2F7)); }
    static int card() { return eStyle ? (dark ? 0xFF14161A : 0xFFF1F4FB) : (dark ? (gStyle ? 0xFF17171A : 0xFF1C1C1E) : 0xFFFFFFFF); }
    static int text() { return eStyle ? (dark ? 0xFFE3E3E3 : 0xFF1F1F1F) : (dark ? (gStyle ? 0xFFFCFCFF : 0xFFFFFFFF) : (gStyle ? 0xFF010102 : 0xFF000000)); }
    static int text2() { return eStyle ? (dark ? 0xFFA8ABB0 : 0xFF5E6166) : (dark ? (gStyle ? 0xFF99999E : 0x99EBEBF5) : (gStyle ? 0xFF77777A : 0x993C3C43)); }
    static int text3() { return dark ? 0x66EBEBF5 : 0x4D3C3C43; }
    static int chip() { return eStyle ? (dark ? 0xFF1A1D23 : eTone(0xFFE6ECF8, 0.1f)) : (dark ? (gStyle ? 0xFF252528 : 0xFF1C1C1E) : (gStyle ? 0xFFE8E8ED : 0xFFF2F1F6)); }
    static int separator() { return eStyle ? (dark ? 0x1FFFFFFF : 0x14000000) : (dark ? (gStyle ? 0x1EFFFFFF : 0x33FFFFFF) : (gStyle ? 0x10000000 : 0x1F000000)); }
    static int placeholder() { return dark ? 0xFF2C2C2E : 0xFFE9E9EE; }
    static int glassTint() { return dark ? 0x5C1C1C1E : 0x5CFAFAFC; }
    static int glassStroke() { return dark ? 0x33FFFFFF : 0x24000000; }
    static int gStroke() { return eStyle ? (dark ? 0x26FFFFFF : 0x14000000) : (dark ? 0x1FFFFFFF : 0x12000000); }
    static int gOutlineTop() { return eStyle ? (dark ? 0x30FFFFFF : 0xD8FFFFFF) : (dark ? 0x24FFFFFF : 0xB2FFFFFF); }
    static float cardRadius() { return eStyle ? 28f : (gStyle ? 26f : 16f); }
    /**
     * Glass level, one setting for every floating surface so the tab bar and the music bar always match.
     * "high" = high transparency (Prism's original look), "medium" = denser frost.
     */
    /**
     * Glass transparency 0..1, one setting for every floating surface so the tab bar and the music bar always match.
     * 1 = the old "high" level (Prism's original look), .5 = the default (the old "medium" frost),
     * 0 = opaque. Piecewise blend opaque → medium → high.
     */
    static float glassT = 0.5f;
    /** Unfolded foldables: true = the tablet UI (top tabs, sidebar) instead of the foldable right-hand rail. */
    static boolean unfoldTablet;
    /** Wide foldable cover screen: group navigation/search controls along the right safe edge. */
    static boolean coverRightRail;
    /**
     * App style. A (false) = the glass look; G (true) = frosted translucent pills: same shapes and springy motion,
     * no refraction / lens / rim. Stored as player_style ("prism" = A, "oneui" = G).
     */
    static boolean gStyle;
    /** E style (Google AI Energy): grayscale frosted pills with hue-shifted luminous auras & M3 Expressive motion. */
    static boolean eStyle;

    // ---- E style colour roles (Material 3 tonal system around the energy blue) ----
    static int surfaceHigh() { return dark ? 0xFF1D2026 : eTone(0xFFEDF1F9, 0.07f); }
    static int primary() {
        if (GFx.oneColour()) return dark ? mix(GFx.base(GFx.BLUE), 0xFFFFFFFF, 0.52f) : GFx.deep();
        return dark ? 0xFFA8C7FA : 0xFF0B57D0;
    }
    static int onPrimary() {
        if (GFx.oneColour()) return dark ? mix(GFx.base(GFx.BLUE), 0xFF000000, 0.72f) : 0xFFFFFFFF;
        return dark ? 0xFF062E6F : 0xFFFFFFFF;
    }
    static int primaryContainer() {
        if (GFx.oneColour()) return dark ? mix(GFx.base(GFx.BLUE), 0xFF000000, 0.54f) : mix(GFx.base(GFx.BLUE), 0xFFFFFFFF, 0.76f);
        return dark ? 0xFF122659 : 0xFFD3E3FD;
    }
    static int onPrimaryContainer() {
        if (GFx.oneColour()) return dark ? mix(GFx.base(GFx.BLUE), 0xFFFFFFFF, 0.76f) : mix(GFx.base(GFx.BLUE), 0xFF000000, 0.74f);
        return dark ? 0xFFD3E3FD : 0xFF041E49;
    }
    /** A light neutral surface of the Android style, leaning towards the chosen main colour. */
    private static int eTone(int google, float amount) {
        return GFx.oneColour() ? mix(0xFFF1F1F3, GFx.base(GFx.BLUE), amount) : google;
    }

    /** Smoked fill for surfaces on the dark player: a light or accent tint only colours it a little. */
    static int stageTint(int t) {
        float a = (t >>> 24) / 255f;
        return (mix(0xFF1E2128, t | 0xFF000000, Math.min(0.14f, a * 0.35f)) & 0x00FFFFFF) | 0xCC000000;
    }

    /** G/E style fill: frosted blur surface, responsive to glassT. */
    static int gTint(int t) {
        if (eStyle) return dark ? 0xDC0E1014 : 0xE8FFFFFF;
        int a = t >>> 24;
        if (a >= 242) return t;
        int rgb = (dark ? 0xFF3A3A3D : 0xFFFCFCFF) & 0xFFFFFF;
        int minA = Math.round(lerp(dark ? 236f : 244f, dark ? 182f : 188f, glassT));
        int ga = Math.max(a, minA);
        return (ga << 24) | rgb;
    }
    static int glassBlend(int opaque, int medium, int high) {
        return glassT >= 0.5f ? mix(medium, high, (glassT - 0.5f) * 2f) : mix(opaque, medium, glassT * 2f);
    }
    static int barTint() {
        if (eStyle) return dark ? 0xDC0E1014 : 0xE8FFFFFF;
        if (gStyle) {
            return dark ? glassBlend(0xFF20222A, 0xD820222A, 0xA820222A) : glassBlend(0xFFFFFFFF, 0xECFFFFFF, 0xC8FFFFFF);
        }
        return dark ? glassBlend(0xFF1C1C1E, 0xA61C1C1E, 0x521C1C1E) : glassBlend(0xFFFAFAFC, 0xA8FAFAFC, 0x40FFFFFF);
    }
    static float barBlur() { return glassT >= 0.5f ? lerp(6f, 2f, (glassT - 0.5f) * 2f) : 6f; }
    static int menuTint() {
        return dark ? glassBlend(0xF51C1C1E, 0xB81C1C1E, 0x8C1C1C1E) : glassBlend(0xF5FAFAFC, 0xBDFAFAFC, 0x8CFAFAFC);
    }
    static float readGlassT(SharedPreferences p) {
        if (p.contains("glass_t")) return clamp(p.getFloat("glass_t", 0.5f), 0f, 1f);
        String old = p.getString("glass_level", null);      // migrate the old two-level choice
        return "high".equals(old) ? 1f : 0.5f;
    }

    static int pressed() { return dark ? (gStyle ? 0x33FFFFFF : 0x1FFFFFFF) : (gStyle ? 0x1A000000 : 0x0F000000); }

    static int alpha(int color, float a) {
        return (Math.round(Color.alpha(color) * Math.max(0f, Math.min(1f, a))) << 24) | (color & 0xFFFFFF);
    }

    static int mix(int a, int b, float t) {
        t = Math.max(0f, Math.min(1f, t));
        int ar = (a >> 16) & 255, ag = (a >> 8) & 255, ab = a & 255, aa = a >>> 24;
        int br = (b >> 16) & 255, bg = (b >> 8) & 255, bb = b & 255, ba = b >>> 24;
        return ((int) (aa + (ba - aa) * t) << 24) | ((int) (ar + (br - ar) * t) << 16)
                | ((int) (ag + (bg - ag) * t) << 8) | (int) (ab + (bb - ab) * t);
    }

    static float lerp(float a, float b, float t) { return a + (b - a) * t; }
    static float clamp(float v, float lo, float hi) { return v < lo ? lo : (v > hi ? hi : v); }

    static TextView text(Context c, CharSequence s, float sizeSp, Typeface tf, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        t.setTypeface(tf);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setGravity(Gravity.CENTER_VERTICAL);
        return t;
    }

    static GradientDrawable round(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dpf(radiusDp));
        return g;
    }

    /** Press feedback: in G style uses linear press (100ms) and cubic spring release (350ms). */
    static void press(View v, float scale) {
        v.setOnTouchListener((view, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    view.animate().scaleX(eStyle ? Math.min(scale, 0.95f) : scale).scaleY(eStyle ? Math.min(scale, 0.95f) : scale)
                            .setDuration(gStyle ? 100 : 140)
                            .setInterpolator(gStyle ? ONEUI_RECOIL_PRESS : STANDARD).start();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    view.animate().scaleX(1f).scaleY(1f)
                            .setDuration(gStyle ? 350 : 420)
                            .setInterpolator(eStyle ? M3_SPATIAL : (gStyle ? ONEUI_RECOIL_RELEASE : new Overshoot(1.6f))).start();
                    break;
            }
            return false;
        });
    }

    static final class Overshoot implements TimeInterpolator {
        final float tension;
        Overshoot(float t) { tension = t; }
        @Override public float getInterpolation(float t) {
            t -= 1.0f;
            return t * t * ((tension + 1) * t + tension) + 1.0f;
        }
    }

    static ValueAnimator animate(float from, float to, long ms, TimeInterpolator in, ValueAnimator.AnimatorUpdateListener l) {
        ValueAnimator a = ValueAnimator.ofFloat(from, to);
        a.setDuration(ms);
        a.setInterpolator(in);
        a.addUpdateListener(l);
        a.start();
        return a;
    }

    /** Children appearing in a container (loaded sections, cards, rows) fade up into place. */
    static android.animation.LayoutTransition appear() {
        android.animation.LayoutTransition t = new android.animation.LayoutTransition();
        android.animation.ObjectAnimator in = android.animation.ObjectAnimator.ofPropertyValuesHolder((Object) null,
                android.animation.PropertyValuesHolder.ofFloat(View.ALPHA, 0f, 1f),
                android.animation.PropertyValuesHolder.ofFloat(View.TRANSLATION_Y, dpf(14), 0f));
        in.setInterpolator(EMPHASIZED);
        t.setAnimator(android.animation.LayoutTransition.APPEARING, in);
        t.setDuration(android.animation.LayoutTransition.APPEARING, 340);
        t.setStagger(android.animation.LayoutTransition.APPEARING, 28);
        t.setStartDelay(android.animation.LayoutTransition.APPEARING, 0);
        // keep it cheap: no animated re-layout of siblings or parents
        t.disableTransitionType(android.animation.LayoutTransition.CHANGE_APPEARING);
        t.disableTransitionType(android.animation.LayoutTransition.CHANGE_DISAPPEARING);
        t.disableTransitionType(android.animation.LayoutTransition.DISAPPEARING);
        t.setAnimateParentHierarchy(false);
        return t;
    }

    static String time(long ms) {
        long s = Math.max(0, ms / 1000);
        return (s / 60) + ":" + (s % 60 < 10 ? "0" : "") + (s % 60);
    }

    /** Critically-damped-ish spring driven by Choreographer (framework has no SpringAnimation without AndroidX). */
    static final class Spring implements Choreographer.FrameCallback {
        float value, target, velocity;
        float stiffness, damping;
        float precision;
        boolean running;
        private long last;
        Runnable onUpdate, onEnd;

        Spring(float stiffness, float dampingRatio, float precision) {
            this.stiffness = stiffness;
            this.damping = dampingRatio;
            this.precision = precision;
        }

        void to(float t) {
            target = t;
            if (!running) {
                running = true;
                frames = 0;
                last = 0;
                Choreographer.getInstance().postFrameCallback(this);
            }
        }

        void snap(float v) {
            if (running) Choreographer.getInstance().removeFrameCallback(this);
            running = false;
            value = target = v;
            velocity = 0;
            if (onUpdate != null) onUpdate.run();
        }

        /** Stops where it is (a finger takes over); nothing is called back. */
        void halt() {
            if (running) Choreographer.getInstance().removeFrameCallback(this);
            running = false;
            velocity = 0;
        }

        private int frames;

        @Override public void doFrame(long now) {
            float dt = last == 0 ? 1f / 120f : Math.min((now - last) / 1e9f, 1f / 30f);
            last = now;
            int steps = 6;
            float h = dt / steps;
            float w0 = (float) Math.sqrt(stiffness);
            float c = 2f * damping * w0;
            for (int i = 0; i < steps; i++) {
                float a = -stiffness * (value - target) - c * velocity;
                velocity += a * h;
                value += velocity * h;
            }
            // B1A7: a spring that went NaN or never settles would repost itself every frame forever (CPU/battery,
            // and a hung test): after ~20 s of frames, or on NaN, land on the target
            frames++;
            boolean broken = Float.isNaN(value) || Float.isNaN(velocity) || Float.isInfinite(value) || Float.isInfinite(velocity);
            if (broken || frames > 2400 || (Math.abs(velocity) < precision * 6 && Math.abs(value - target) < precision)) {
                frames = 0;
                value = Float.isNaN(target) ? 0f : target;
                velocity = 0;
                running = false;
                if (onUpdate != null) onUpdate.run();
                if (onEnd != null) onEnd.run();
                return;
            }
            if (onUpdate != null) onUpdate.run();
            if (running) Choreographer.getInstance().postFrameCallback(this);   // onUpdate may have halted it
        }
    }
}
