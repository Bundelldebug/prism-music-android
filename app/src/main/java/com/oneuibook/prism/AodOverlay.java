package com.oneuibook.prism;

import android.animation.ValueAnimator;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Build;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.DisplayCutout;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Full-screen AOD overlay matching the centered album-tinted lockscreen/AOD player layout:
 * - Static cached album-tinted gradient backdrop (subtle matte dim vs rich bright wash)
 * - Top centered single-line clock & date
 * - Large centered rounded-square album artwork
 * - Frosted translucent rounded media control card (title/artist, mini waveform, timestamps + progress bar, 5-button row)
 * - Periodic OLED burn-in micro-shift and low-frequency clock/progress updates.
 */
final class AodOverlay extends FrameLayout {
    private final MainActivity main;
    private final Cluster cluster;
    private final LinearLayout stack;
    private TextView clockView, titleView, artistView, elapsedTv, remainTv, hintView;
    private Img.ArtView artView;
    private CardView cardBox;
    private MiniWaveView miniWave;
    private SeekTrack seekBar;
    private Icons.IconView favBtn, prevBtn, playBtn, nextBtn, devBtn;

    static final String PREF_AUTO_SCREEN_OFF = "aod_on_screen_off";
    static final long AOD_TICK_MS = 5000L;
    private static final long AOD_ACTIVE_TICK_MS = 1000L;
    private static final long AOD_SHIFT_MS = 60000L;

    private boolean shown;
    private boolean autoLockActive;
    private long openedAtMs;
    private float dimP;
    private ValueAnimator dimAnim;
    private int shiftStep;
    private long lastTap;
    private float downX, downY;

    // Cached static album-tinted backdrop gradient (rebuilt only when track, dim setting, or size changes)
    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private LinearGradient bgGrad;
    private int bgGradW, bgGradH, bgTopCol, bgBotCol;
    private Bitmap frozenArt;
    private int[] frozenPal = {0xFF473E4B, 0xFF342E38, 0xFF28232C, 0xFF1F1C22};

    private static final float[] SHIFT_DX = {
            0f, 2.0f, 3.8f, 5.2f, 6.0f, 5.5f, 4.0f, 2.0f,
            0f, -2.0f, -4.0f, -5.5f, -6.0f, -5.2f, -3.8f, -2.0f
    };
    private static final float[] SHIFT_DY = {
            -6.0f, -5.4f, -4.0f, -2.0f, 0f, 2.2f, 4.2f, 5.6f,
            6.0f, 5.4f, 4.0f, 2.0f, 0f, -2.2f, -4.2f, -5.6f
    };

    private final BroadcastReceiver screenOffRx = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent intent) {
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {
                if (autoLockActive && (SystemClock.uptimeMillis() - openedAtMs < 1500L)) return;
                closeImmediate();
            }
        }
    };
    private boolean screenOffRxRegistered;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!shown) return;
            syncClock();
            syncProgress();
            long interval = (!dimMode() && Player.playing) ? AOD_ACTIVE_TICK_MS : AOD_TICK_MS;
            postDelayed(this, interval);
        }
    };

    private final Runnable shift = new Runnable() {
        @Override public void run() {
            if (!shown) return;
            shiftStep = (shiftStep + 1) % SHIFT_DX.length;
            cluster.animate()
                    .translationX(Ui.dpf(SHIFT_DX[shiftStep]))
                    .translationY(Ui.dpf(SHIFT_DY[shiftStep]))
                    .setDuration(240)
                    .setInterpolator(Ui.ONEUI_SINE_80)
                    .start();
            postDelayed(this, AOD_SHIFT_MS);
        }
    };

    private final Runnable playerL = this::syncTrackAndState;

    AodOverlay(MainActivity m) {
        super(m);
        main = m;
        setWillNotDraw(false);
        setClickable(true);
        setVisibility(GONE);

        cluster = new Cluster(m);
        addView(cluster, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        stack = new LinearLayout(m);
        stack.setOrientation(LinearLayout.VERTICAL);
        stack.setGravity(Gravity.CENTER_HORIZONTAL);
        stack.setClipChildren(false);
        cluster.addView(stack, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        addClockAndCover(m);

        // Card Row 1: centered Title + Artist with top-right mini waveform balanced by left spacer
        addHeaderRow(m);

        // Card Row 2: elapsed time — seek track — remaining time
        addProgressRow(m);

        // Card Row 3: 5 balanced action buttons (favorite, prev, play/pause, next, output device)
        addControlRow(m);

        hintView = Ui.text(m, m.getString(R.string.aod_hint), 11f, Ui.regular, 0x55FFFFFF);
        hintView.setGravity(Gravity.CENTER);
        cluster.addView(hintView);
    }

    private void addClockAndCover(MainActivity m) {
        clockView = Ui.text(m, "12:00", 15.5f, Ui.semibold, 0xEBFFFFFF);
        clockView.setLetterSpacing(0.01f);
        clockView.setGravity(Gravity.CENTER);
        stack.addView(clockView);

        artView = new Img.ArtView(m, 18);
        artView.placeholderIcon = Icons.NOTE;
        artView.setElevation(Ui.dpf(8));
        stack.addView(artView);

        cardBox = new CardView(m);
        cardBox.setOrientation(LinearLayout.VERTICAL);
        cardBox.setClipChildren(false);
        stack.addView(cardBox);
    }

    private void addHeaderRow(MainActivity m) {
        FrameLayout headerRow = new FrameLayout(m);
        LinearLayout titleCol = new LinearLayout(m);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.setGravity(Gravity.CENTER_HORIZONTAL);
        titleCol.setPadding(Ui.dp(24), 0, Ui.dp(24), 0);

        titleView = Ui.text(m, "", 15.5f, Ui.bold, 0xFFFFFFFF);
        titleView.setGravity(Gravity.CENTER);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        titleCol.addView(titleView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        artistView = Ui.text(m, "", 13f, Ui.regular, 0xCCFFFFFF);
        artistView.setGravity(Gravity.CENTER);
        artistView.setSingleLine(true);
        artistView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams arLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        arLp.topMargin = Ui.dp(2);
        titleCol.addView(artistView, arLp);
        headerRow.addView(titleCol, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        miniWave = new MiniWaveView(m);
        FrameLayout.LayoutParams wvLp = new FrameLayout.LayoutParams(Ui.dp(18), Ui.dp(16), Gravity.TOP | Gravity.END);
        wvLp.topMargin = Ui.dp(2);
        headerRow.addView(miniWave, wvLp);
        cardBox.addView(headerRow, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void addProgressRow(MainActivity m) {
        LinearLayout progRow = new LinearLayout(m);
        progRow.setOrientation(LinearLayout.HORIZONTAL);
        progRow.setGravity(Gravity.CENTER_VERTICAL);
        elapsedTv = Ui.text(m, "--:--", 10.5f, Ui.medium, 0xB8FFFFFF);
        elapsedTv.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        seekBar = new SeekTrack(m);
        remainTv = Ui.text(m, "--:--", 10.5f, Ui.medium, 0xB8FFFFFF);
        remainTv.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        progRow.addView(elapsedTv, new LinearLayout.LayoutParams(Ui.dp(38), ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(0, Ui.dp(22), 1f);
        sbLp.leftMargin = Ui.dp(6);
        sbLp.rightMargin = Ui.dp(6);
        progRow.addView(seekBar, sbLp);
        progRow.addView(remainTv, new LinearLayout.LayoutParams(Ui.dp(42), ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams prLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        prLp.topMargin = Ui.dp(8);
        cardBox.addView(progRow, prLp);
    }

    private void addControlRow(MainActivity m) {
        LinearLayout ctrlRow = new LinearLayout(m);
        ctrlRow.setOrientation(LinearLayout.HORIZONTAL);
        ctrlRow.setGravity(Gravity.CENTER_VERTICAL);
        favBtn = cardBtn(m, Icons.STAR, 21f, this::toggleFavorite);
        prevBtn = cardBtn(m, Icons.PREV, 24f, Player::prev);
        playBtn = cardBtn(m, Icons.PAUSE, 28f, Player::toggle);
        nextBtn = cardBtn(m, Icons.NEXT, 24f, Player::next);
        devBtn = cardBtn(m, Icons.HEADPHONES, 21f, this::openOutputPicker);
        Icons.IconView[] btns = {favBtn, prevBtn, playBtn, nextBtn, devBtn};
        for (Icons.IconView b : btns) {
            ctrlRow.addView(b, new LinearLayout.LayoutParams(0, Ui.dp(42), 1f));
        }
        LinearLayout.LayoutParams crLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        crLp.topMargin = Ui.dp(6);
        cardBox.addView(ctrlRow, crLp);
    }

    private boolean dimMode() {
        return Settings.pref(main, "aod_dim", true);
    }

    private Icons.IconView cardBtn(MainActivity m, int ic, float sizeDp, Runnable action) {
        Icons.IconView v = new Icons.IconView(m, ic, sizeDp, 0xFFFFFFFF);
        final float[] downPos = {0f, 0f};
        v.setOnTouchListener((view, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    lastTap = 0L;
                    downPos[0] = e.getX();
                    downPos[1] = e.getY();
                    view.animate().scaleX(0.86f).scaleY(0.86f).setDuration(80).start();
                    return true;
                case MotionEvent.ACTION_UP:
                    view.animate().scaleX(1f).scaleY(1f).setDuration(200).setInterpolator(Ui.ONEUI_RECOIL_RELEASE).start();
                    if (e.getX() >= -Ui.dpf(10) && e.getX() <= view.getWidth() + Ui.dpf(10)
                            && e.getY() >= -Ui.dpf(10) && e.getY() <= view.getHeight() + Ui.dpf(10)
                            && Math.hypot(e.getX() - downPos[0], e.getY() - downPos[1]) < Ui.dpf(22)) {
                        if (action != null) action.run();
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    view.animate().scaleX(1f).scaleY(1f).setDuration(160).start();
                    return true;
                default:
                    return true;
            }
        });
        return v;
    }

    private void toggleFavorite() {
        if (Player.track == null) return;
        if (!Player.local() && !Player.ytm()) {
            Player.toggleLike();
            syncTrackAndState();
        } else {
            Toast.makeText(main, Player.outputName(main), Toast.LENGTH_SHORT).show();
        }
    }

    private void openOutputPicker() {
        float[] loc = Glass.abs(devBtn);
        RectF anchor = new RectF(loc[0], loc[1], loc[0] + devBtn.getWidth(), loc[1] + devBtn.getHeight());
        if (!Player.local() && !Player.ytm() && Spotify.loggedIn() && main.np != null) {
            main.np.deviceMenuAt(anchor);
        } else {
            Toast.makeText(main, Player.outputName(main), Toast.LENGTH_SHORT).show();
        }
    }

    boolean isOpen() { return shown; }
    boolean isAutoLockActive() { return shown && autoLockActive; }

    void open() { open(false); }

    void open(boolean fromScreenOff) {
        if (shown) return;
        shown = true;
        autoLockActive = fromScreenOff;
        openedAtMs = SystemClock.uptimeMillis();
        setVisibility(VISIBLE);
        bringToFront();
        shiftStep = 0;
        cluster.animate().cancel();
        cluster.setTranslationX(0f);
        cluster.setTranslationY(0f);
        bgGrad = null;
        syncClock();
        syncTrackAndState();
        Player.listeners.add(playerL);
        Player.trackListeners.add(playerL);
        registerScreenOff();
        if (main.np != null) main.np.setAodFreeze(true, 1f);
        applyWindowMode(true, fromScreenOff);
        hintView.animate().cancel();
        hintView.setAlpha(dimMode() ? 0.45f : 0.6f);
        animateDim(1f, fromScreenOff ? 220 : 380, null);
        removeCallbacks(tick);
        removeCallbacks(shift);
        post(tick);
        postDelayed(shift, AOD_SHIFT_MS);
        hintView.animate().alpha(0.18f).setStartDelay(2400).setDuration(700).start();
    }

    void close() {
        if (!shown) return;
        shown = false;
        autoLockActive = false;
        removeCallbacks(tick);
        removeCallbacks(shift);
        cluster.animate().cancel();
        Player.listeners.remove(playerL);
        Player.trackListeners.remove(playerL);
        unregisterScreenOff();
        applyWindowMode(false, false);
        animateDim(0f, 320, () -> {
            if (!shown) {
                if (main.np != null) main.np.setAodFreeze(false, 0f);
                setVisibility(GONE);
            }
        });
    }

    /** Instant dismissal when the user presses the power button (SCREEN_OFF / onPause). */
    void closeImmediate() {
        if (!shown && getVisibility() != VISIBLE) return;
        shown = false;
        autoLockActive = false;
        if (dimAnim != null) dimAnim.cancel();
        removeCallbacks(tick);
        removeCallbacks(shift);
        cluster.animate().cancel();
        Player.listeners.remove(playerL);
        Player.trackListeners.remove(playerL);
        unregisterScreenOff();
        applyWindowMode(false, false);
        dimP = 0f;
        if (main.np != null) main.np.setAodFreeze(false, 0f);
        setVisibility(GONE);
    }

    private void registerScreenOff() {
        if (screenOffRxRegistered) return;
        try {
            IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_OFF);
            if (Build.VERSION.SDK_INT >= 33) getContext().registerReceiver(screenOffRx, f, Context.RECEIVER_EXPORTED);
            else getContext().registerReceiver(screenOffRx, f);
            screenOffRxRegistered = true;
        } catch (Throwable ignored) {}
    }

    private void unregisterScreenOff() {
        if (!screenOffRxRegistered) return;
        try { getContext().unregisterReceiver(screenOffRx); } catch (Throwable ignored) {}
        screenOffRxRegistered = false;
    }

    private void animateDim(float to, long ms, Runnable end) {
        if (dimAnim != null) dimAnim.cancel();
        dimAnim = Ui.animate(dimP, to, ms, Ui.ONEUI_SINE_80, a -> {
            dimP = (float) a.getAnimatedValue();
            applyDimVisuals();
            invalidate();
        });
        if (end != null) {
            dimAnim.addListener(new android.animation.AnimatorListenerAdapter() {
                boolean canceled;
                @Override public void onAnimationCancel(android.animation.Animator a) { canceled = true; }
                @Override public void onAnimationEnd(android.animation.Animator a) { if (!canceled) end.run(); }
            });
        }
    }

    private void applyDimVisuals() {
        float k = Ui.clamp(dimP, 0f, 1f);
        boolean dim = dimMode();
        if (main.np != null) main.np.setAodFreeze(shown || k > 0.01f, k);
        cluster.setAlpha(Ui.clamp(k * 1.4f, 0f, 1f));
        artView.setAlpha(dim ? 0.78f : 1f);
        artView.setElevation(Ui.dpf(dim ? 2f : 8f));
        clockView.setTextColor(dim ? 0xD8FFFFFF : 0xF5FFFFFF);
        titleView.setTextColor(dim ? 0xE6FFFFFF : 0xFFFFFFFF);
        artistView.setTextColor(dim ? 0x99FFFFFF : 0xCCFFFFFF);
        elapsedTv.setTextColor(dim ? 0x80FFFFFF : 0xC4FFFFFF);
        remainTv.setTextColor(dim ? 0x80FFFFFF : 0xC4FFFFFF);
        cardBox.setDim(dim);
        seekBar.setDim(dim);
        miniWave.setDim(dim);
        int ctrlCol = dim ? 0xB8FFFFFF : 0xEBFFFFFF;
        prevBtn.setColor(ctrlCol);
        playBtn.setColor(dim ? 0xD4FFFFFF : 0xFFFFFFFF);
        nextBtn.setColor(ctrlCol);
        devBtn.setColor(dim ? 0x99FFFFFF : 0xD8FFFFFF);
        favBtn.setColor(Player.liked ? (dim ? 0xE6FFD60A : 0xFFFFD60A) : (dim ? 0x99FFFFFF : 0xD8FFFFFF));
    }

    @Override protected void onDraw(Canvas c) {
        float k = Ui.clamp(dimP, 0f, 1f);
        if (k <= 0.001f) return;
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        boolean dim = dimMode();
        int pal0 = frozenArt != null ? frozenPal[0] : (dim ? 0xFF3E3542 : 0xFF28425B);
        int pal2 = frozenArt != null ? frozenPal[2] : (dim ? 0xFF27212B : 0xFF1A2D40);
        int topCol = dim ? Ui.mix(0xFF141217, pal0, 0.34f) : Ui.mix(0xFF20344A, pal0, 0.68f);
        int botCol = dim ? Ui.mix(0xFF0E0C10, pal2, 0.28f) : Ui.mix(0xFF132232, pal2, 0.62f);
        if (bgGrad == null || bgGradW != w || bgGradH != h || bgTopCol != topCol || bgBotCol != botCol) {
            bgGradW = w; bgGradH = h; bgTopCol = topCol; bgBotCol = botCol;
            bgGrad = new LinearGradient(0, 0, w * 0.25f, h, topCol, botCol, Shader.TileMode.CLAMP);
        }
        bgPaint.setShader(bgGrad);
        bgPaint.setAlpha(Math.round(255 * k));
        c.drawRect(0, 0, w, h, bgPaint);
        bgPaint.setShader(null);
    }

    private void applyWindowMode(boolean enter, boolean showOnLock) {
        try {
            main.setShowWhenLocked(enter && showOnLock);
            main.setTurnScreenOn(enter && showOnLock);
        } catch (Throwable ignored) {}
        Window w = main.getWindow();
        if (w == null) return;
        if (enter) w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else w.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        WindowManager.LayoutParams lp = w.getAttributes();
        boolean autoBright = Settings.pref(main, "aod_auto_bright", false);
        boolean dim = dimMode();
        lp.screenBrightness = (enter && !autoBright && dim) ? 0.08f : WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
        w.setAttributes(lp);
        WindowInsetsController c = w.getInsetsController();
        if (c != null) {
            if (enter) {
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                c.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
            } else {
                c.show(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
            }
        }
    }

    private int safeTopInset() {
        int top = Ui.statusInset;
        try {
            WindowInsets wi = getRootWindowInsets();
            if (wi != null) {
                DisplayCutout dc = wi.getDisplayCutout();
                if (dc != null) top = Math.max(top, dc.getSafeInsetTop());
            }
        } catch (Throwable ignored) {}
        return Math.max(top, Ui.dp(18));
    }

    private void syncClock() {
        Date now = new Date();
        Locale loc = getResources().getConfiguration().getLocales().get(0);
        String lang = loc.getLanguage();
        String hm = new SimpleDateFormat("h:mm", loc).format(now);
        String datePart;
        if (Locale.KOREAN.getLanguage().equals(lang)) {
            datePart = new SimpleDateFormat("M월 d일 (E)", Locale.KOREAN).format(now);
        } else if (Locale.JAPANESE.getLanguage().equals(lang)) {
            hm = new SimpleDateFormat("H:mm", loc).format(now);
            datePart = new SimpleDateFormat("M月d日(E)", Locale.JAPANESE).format(now);
        } else {
            datePart = new SimpleDateFormat("EEE, MMM d", loc).format(now);
        }
        clockView.setText(hm + "  " + datePart);
    }

    private void syncTrackAndState() {
        Player.Track t = Player.track;
        if (t == null) {
            artView.setUrl(null);
            titleView.setText(main.getString(R.string.nothing_playing));
            artistView.setText("");
            frozenArt = null;
            frozenPal = new int[]{0xFF473E4B, 0xFF342E38, 0xFF28232C, 0xFF1F1C22};
            bgGrad = null;
            invalidate();
        } else {
            String u = t.art != null ? t.art : t.artSmall;
            artView.setUrl(u);
            Img.load(u, b -> {
                if (b != null) {
                    Bitmap tiny = Bitmap.createScaledBitmap(b, 24, 24, true);
                    frozenArt = Bitmap.createScaledBitmap(tiny, 96, 96, true);
                    if (tiny != b && tiny != frozenArt) tiny.recycle();
                    frozenPal = Img.palette(b);
                    bgGrad = null;
                    invalidate();
                }
            });
            titleView.setText(Widgets.nonEmpty(t.name, main.getString(R.string.nothing_playing)));
            artistView.setText(Widgets.nonEmpty(t.artist, ""));
        }
        favBtn.set(Player.liked ? Icons.STAR_FILL : Icons.STAR, false);
        playBtn.set(Player.playing ? Icons.PAUSE : Icons.PLAY, false);
        devBtn.set(AudioInfo.deviceIcon(AudioInfo.current(main)), false);
        miniWave.setActive(Player.playing && !dimMode());
        applyDimVisuals();
        syncProgress();
    }

    private void syncProgress() {
        Player.Track t = Player.track;
        if (t == null || t.duration <= 0) {
            seekBar.frac = 0f;
            seekBar.invalidate();
            elapsedTv.setText("--:--");
            remainTv.setText("--:--");
            return;
        }
        long pos = Player.position();
        long rem = Math.max(0L, t.duration - pos);
        seekBar.frac = Ui.clamp(pos / (float) t.duration, 0f, 1f);
        seekBar.invalidate();
        elapsedTv.setText(Ui.time(pos));
        remainTv.setText("-" + Ui.time(rem));
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX();
                downY = e.getY();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (downY - e.getY() > Ui.dpf(72) && Math.abs(e.getX() - downX) < Ui.dpf(80)) {
                    close();
                    return true;
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (Math.hypot(e.getX() - downX, e.getY() - downY) < Ui.dpf(18)) {
                    long now = SystemClock.uptimeMillis();
                    if (now - lastTap < 340) {
                        lastTap = 0;
                        close();
                    } else {
                        lastTap = now;
                        hintView.animate().cancel();
                        hintView.setAlpha(0.65f);
                        hintView.animate().alpha(0.18f).setStartDelay(2000).setDuration(700).start();
                    }
                }
                return true;
        }
        return true;
    }

    /** Centered responsive layout for portrait unfolded, landscape, and compact folded cover screens. */
    private final class Cluster extends FrameLayout {
        Cluster(Context c) {
            super(c);
            setClipChildren(false);
        }

        private void sizeViews(int W, int H) {
            boolean land = W > H;
            float minDp = Math.min(W, H) / Ui.density;
            int topSafe = safeTopInset();
            int botSafe = Math.max(Ui.navInset, Ui.dp(14));
            int availH = Math.max(Ui.dp(240), H - topSafe - botSafe - Ui.dp(24));

            float artMaxW = land ? W * 0.34f : (minDp >= 560 ? W * 0.66f : W - Ui.dp(44));
            float artMaxH = land ? availH * 0.44f : (minDp >= 560 ? availH * 0.44f : availH * 0.40f);
            float artCap = Ui.dpf(land ? 236 : (minDp >= 560 ? 340 : 296));
            int artPx = Math.max(Ui.dp(120), Math.round(Math.min(artCap, Math.min(artMaxW, artMaxH))));

            int cardCap = Ui.dp(land ? 400 : (minDp >= 560 ? 380 : 360));
            int cardMaxW = land ? Math.round(W * 0.56f) : (minDp >= 560 ? Math.round(W * 0.74f) : W - Ui.dp(32));
            int cardPx = Math.max(Math.min(W - Ui.dp(24), Math.max(artPx + Ui.dp(16), Ui.dp(268))), Math.min(cardCap, cardMaxW));
            cardPx = Math.min(cardPx, W - Ui.dp(24));

            int gapTop = Ui.dp(land ? 12 : (Ui.cover() ? 14 : 22));
            int gapMid = Ui.dp(land ? 12 : (Ui.cover() ? 14 : 20));
            int cardPadH = Ui.dp(land ? 18 : 20);
            int cardPadV = Ui.dp(land ? 12 : 14);
            cardBox.setPadding(cardPadH, cardPadV, cardPadH, Ui.dp(land ? 10 : 12));

            clockView.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(artPx, artPx);
            aLp.topMargin = gapTop;
            artView.setLayoutParams(aLp);
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(cardPx, ViewGroup.LayoutParams.WRAP_CONTENT);
            cLp.topMargin = gapMid;
            cardBox.setLayoutParams(cLp);
        }

        @Override protected void onMeasure(int ws, int hs) {
            int W = MeasureSpec.getSize(ws), H = MeasureSpec.getSize(hs);
            setMeasuredDimension(W, H);
            sizeViews(W, H);
            stack.measure(MeasureSpec.makeMeasureSpec(W, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(H, MeasureSpec.AT_MOST));
            hintView.measure(MeasureSpec.makeMeasureSpec(W - Ui.dp(36), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(Ui.dp(18), MeasureSpec.EXACTLY));
        }

        @Override protected void onLayout(boolean ch, int l, int t, int r, int b) {
            int W = r - l, H = b - t;
            int topSafe = safeTopInset();
            int botSafe = Math.max(Ui.navInset, Ui.dp(12));
            int sw = stack.getMeasuredWidth(), sh = stack.getMeasuredHeight();
            int sx = (W - sw) / 2;
            int minTop = topSafe + Ui.dp(8);
            int maxTop = Math.max(minTop, H - botSafe - Ui.dp(26) - sh);
            int sy = Math.max(minTop, Math.min(maxTop, (H - sh) / 2));
            stack.layout(sx, sy, sx + sw, sy + sh);
            hintView.layout(Ui.dp(18), H - botSafe - Ui.dp(20), W - Ui.dp(18), H - botSafe - Ui.dp(2));
        }
    }

    /** Translucent frosted rounded container card matching Photos 1–4 without GPU shader overhead. */
    private static final class CardView extends LinearLayout {
        private final Paint fillP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rimP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rf = new RectF();
        private boolean dim;

        CardView(Context c) {
            super(c);
            setWillNotDraw(false);
            rimP.setStyle(Paint.Style.STROKE);
            rimP.setStrokeWidth(Math.max(1f, Ui.dpf(0.95f)));
        }

        void setDim(boolean d) {
            if (dim == d) return;
            dim = d;
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float rad = Ui.dpf(24f);
            rf.set(0, 0, w, h);
            fillP.setColor(dim ? 0x1EFFFFFF : 0x26FFFFFF);
            c.drawRoundRect(rf, rad, rad, fillP);
            float half = rimP.getStrokeWidth() * 0.5f;
            rf.inset(half, half);
            rimP.setColor(dim ? 0x26FFFFFF : 0x42FFFFFF);
            c.drawRoundRect(rf, Math.max(0f, rad - half), Math.max(0f, rad - half), rimP);
        }
    }

    /** Subtle 5-bar waveform indicator in the top-right corner of the AOD control card. */
    private static final class MiniWaveView extends View {
        private static final float[] WEIGHTS = {0.38f, 0.72f, 1.0f, 0.64f, 0.42f};
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF bar = new RectF();
        private boolean active, dim;

        MiniWaveView(Context c) { super(c); }

        void setActive(boolean a) { if (active != a) { active = a; invalidate(); } }
        void setDim(boolean d) { if (dim != d) { dim = d; invalidate(); } }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            p.setColor(dim ? 0x55FFFFFF : 0xAAFFFFFF);
            float bw = Math.max(1.5f, Ui.dpf(1.8f));
            float gap = (w - bw * WEIGHTS.length) / Math.max(1, WEIGHTS.length - 1);
            float cy = h * 0.5f;
            double phase = active ? (SystemClock.uptimeMillis() % 1800L) / 1800.0 * Math.PI * 2.0 : 0.0;
            for (int i = 0; i < WEIGHTS.length; i++) {
                float pulse = active ? (0.72f + 0.28f * (float) Math.sin(phase + i * 1.15)) : 0.72f;
                float bh = Math.max(bw * 1.4f, h * 0.84f * WEIGHTS[i] * pulse);
                float x = i * (bw + gap);
                bar.set(x, cy - bh * 0.5f, x + bw, cy + bh * 0.5f);
                c.drawRoundRect(bar, bw * 0.5f, bw * 0.5f, p);
            }
        }
    }

    /** Rounded interactive progress track inside the AOD card. */
    private final class SeekTrack extends View {
        float frac;
        private boolean dim;
        private boolean dragging;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        SeekTrack(Context c) { super(c); }

        void setDim(boolean d) { if (dim != d) { dim = d; invalidate(); } }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float cy = h * 0.5f;
            float th = Ui.dpf(4f);
            r.set(0, cy - th * 0.5f, w, cy + th * 0.5f);
            p.setColor(dim ? 0x26FFFFFF : 0x3AFFFFFF);
            c.drawRoundRect(r, th * 0.5f, th * 0.5f, p);
            float fw = w * Ui.clamp(frac, 0f, 1f);
            if (fw > 0.5f) {
                r.right = Math.max(th, fw);
                p.setColor(dim ? 0x99FFFFFF : 0xD8FFFFFF);
                c.drawRoundRect(r, th * 0.5f, th * 0.5f, p);
            }
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            Player.Track t = Player.track;
            if (t == null || t.duration <= 0) return true;
            float x = Ui.clamp(e.getX() / Math.max(1f, getWidth()), 0f, 1f);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    lastTap = 0L;
                    dragging = true;
                    frac = x;
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (dragging) { frac = x; invalidate(); }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (dragging) {
                        dragging = false;
                        Player.seek((long) (t.duration * x));
                        syncProgress();
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    syncProgress();
                    return true;
            }
            return true;
        }
    }
}
