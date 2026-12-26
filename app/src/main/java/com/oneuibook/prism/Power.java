package com.oneuibook.prism;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.PowerManager;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.List;

/**
 * B1B8 battery: when decorative motion may run, and at what beat.
 *
 * <p>Every slow animation on a screen used to count its own time, so a 10 fps background next to a 10 fps clock made
 * the phone draw 20 different frames. {@link #next} puts them on one shared grid ({@link #SLOW} is a multiple of
 * {@link #SMOOTH}): whatever moves, moves in the same frame.
 *
 * <p>Saving (the phone's own power saver, or always when the user says so) stops the motion that only decorates.
 * Progress, lyrics and anything that answers a touch go on.
 */
final class Power {
    private Power() {}

    static final String PREF = "battery_saver";
    static final String AUTO = "auto", ON = "on", OFF = "off";
    /** Frame spacing of small shimmers (~30 fps; see {@link #smooth} for waves, discs and lyrics) and of the drifting background (~10 fps). */
    static final long SMOOTH = 33L, SLOW = 99L;
    /** The soft glow around the Android style's bar, which hardly moves (~15 fps). */
    static final long GLOW = 66L;

    private static volatile boolean systemSaving, saving;
    private static String mode = AUTO;
    /** Main thread; called after {@link #saving()} changed. */
    static final List<Runnable> listeners = new ArrayList<>();

    static void init(Context c) {
        Context app = c.getApplicationContext();
        mode = MainActivity.prefs(app).getString(PREF, AUTO);
        PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
        systemSaving = pm != null && pm.isPowerSaveMode();
        saving = wanted();
        BroadcastReceiver rx = new BroadcastReceiver() {
            @Override public void onReceive(Context ctx, Intent i) {
                systemSaving = pm != null && pm.isPowerSaveMode();
                refresh();
            }
        };
        IntentFilter f = new IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(rx, f, Context.RECEIVER_NOT_EXPORTED);
        else app.registerReceiver(rx, f);
    }

    static String mode() { return mode; }

    static void setMode(Context c, String m) {
        mode = ON.equals(m) || OFF.equals(m) ? m : AUTO;
        MainActivity.prefs(c).edit().putString(PREF, mode).apply();
        refresh();
    }

    private static boolean wanted() { return ON.equals(mode) || (AUTO.equals(mode) && systemSaving); }

    private static void refresh() {
        boolean want = wanted();
        if (want == saving) return;
        long at = motionMs();
        saving = want;
        if (want) heldAt = at;
        else behind = SystemClock.uptimeMillis() - at;
        for (Runnable r : new ArrayList<>(listeners)) r.run();
    }

    static boolean saving() { return saving; }

    // ---- the clock decorative motion follows: it stands still while saving and goes on from there afterwards ----
    private static volatile long heldAt = SystemClock.uptimeMillis(), behind;

    static long motionMs() { return saving ? heldAt : SystemClock.uptimeMillis() - behind; }

    private static final android.graphics.Rect seen = new android.graphics.Rect();

    /** Main thread: some of the view is inside the scrolled part of the page, not just attached somewhere below it. */
    static boolean onScreen(android.view.View v) { return v.isShown() && v.getGlobalVisibleRect(seen); }

    // ---- B1E9: visible motion follows the screen's own frames, not a clock of its own ----
    private static float frameMs = 1000f / 60f;
    private static long rateAt = -10_000L, beat;

    /**
     * Milliseconds to wait before asking for the next frame of a wave, a disc or a gliding line: every frame of a 60 Hz
     * screen, every second one at 120 Hz. A fixed 33 ms fell between the screen's frames, so a step took sometimes two
     * and sometimes three of them, which is seen as stutter. Views that move together share the same frames.
     */
    static long smooth(android.view.View v) { return smooth(v, 1); }

    /** Every {@code half}-th of those frames, for large soft pictures (2 = ~30 a second). */
    static long smooth(android.view.View v, int half) {
        long now = SystemClock.uptimeMillis(), at = android.view.animation.AnimationUtils.currentAnimationTimeMillis();
        if (v != null && now - rateAt >= 1000L) {
            rateAt = now;
            android.view.Display d = v.getDisplay();
            float hz = d == null ? 60f : d.getRefreshRate();
            frameMs = 1000f / (hz >= 30f ? hz : 60f);
        }
        int every = Math.max(1, Math.round(1000f / 60f / frameMs));
        int phase = Math.abs(at - beat) > 1000L ? 0 : Math.floorMod(Math.round((at - beat) / frameMs), every);
        if (phase == 0) beat = at;
        return Math.max(1L, Math.round(at + (every * half - phase - 0.5f) * frameMs) - now);
    }

    /** Runs {@code r} in the next frame of moving things, or after {@code idle} while nothing moves. */
    static void again(android.view.View v, Runnable r, boolean moving, long idle) {
        if (moving) v.postOnAnimationDelayed(r, smooth(v));
        else v.postDelayed(r, next(idle));
    }

    /**
     * Milliseconds until the next beat of {@code period}. A frame drawn a moment before a beat already is that beat's
     * frame: it waits for the one after, or half of the views would draw a second time right away.
     */
    static long next(long period) {
        long left = period - SystemClock.uptimeMillis() % period;
        return left < 9L ? left + period : left;
    }
}
