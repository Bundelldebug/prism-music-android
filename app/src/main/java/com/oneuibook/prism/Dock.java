package com.oneuibook.prism;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RecordingCanvas;
import android.graphics.RectF;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputType;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;

/**
 * Floating bottom chrome: glass tab pill with a draggable refracting lens, the detached search
 * bubble (metaball-joined while the lens is lifted), and the glass mini player. Scrolling down minimises
 * everything into one row; search mode morphs the search bubble into a field.
 */
final class Dock extends FrameLayout implements Energy.Quiet {
    interface Listener {
        void onTab(int index, boolean reselect);
        /** G style: the microphone beside the search field. */
        default void onVoiceSearch() {}
        void onMini();
        void onSearch();
        void onExitSearch();
        void onQuery(String q, boolean submit);
        /** Tablet: the sidebar button at the start of the tab pill. */
        default void onSidebar() {}
        /** The music bar is pulled up ({@link #PULL_START}, MOVE, END); false = not handled, the flick opens the player. */
        default boolean onMiniPull(int phase, float v) { return false; }
        /** Tablet music bar's right-hand buttons: {@link #MINI_MORE}, {@link #MINI_LYRICS}, {@link #MINI_QUEUE}, {@link #MINI_DEVICE}, {@link #MINI_VOLUME}. */
        default void onMiniAction(int which, RectF anchor) {}
        /** Desktop mini progress bar scrub. */
        default void onMiniSeek(long posMs) {}
        /** Rotating circular CD pill tapped: pull active Override playback from another Prism device. */
        default void onPullRemoteOverride(OverrideService.Peer peer) {}
    }

    static final int MINI_MORE = 0, MINI_LYRICS = 1, MINI_QUEUE = 2, MINI_DEVICE = 3, MINI_VOLUME = 4;

    // ---- tablet sidebar ----
    /** Width the open sidebar takes from the left, and its 0..1 progress (content area = [sideW·sideP, W]). */
    private float sideW, sideP;

    void setSidebar(float widthPx, float progress) {
        sideW = widthPx;
        sideP = progress;
        invalidate();
    }

    private float contentLeft() { return tablet ? sideW * sideP : 0f; }
    /** Tablet tab pill: room for the sidebar button before the four tabs (folds away in search mode). */
    private float lead() { return tablet ? Ui.dpf(46) * (1f - search) : 0f; }

    static final int[] TAB_ICONS = {Icons.HOME, Icons.EXPLORE, Icons.LIBRARY, Icons.SETTINGS};

    private final Glass.Backdrop backdrop;
    private Listener listener;
    private final String[] labels;
    int selected;

    // geometry state
    float collapse, search;          // 0..1 animated
    private ValueAnimator collapseAnim, searchAnim;
    private int imeOffset;
    final RectF pill = new RectF(), circle = new RectF(), lens = new RectF(), mini = new RectF();
    private final RectF tmp = new RectF();

    private final Glass.Surface barGlass = new Glass.Surface();
    private final Glass.Surface lensGlass = new Glass.Surface();
    private final Glass.Surface miniGlass = new Glass.Surface();
    private final RenderNode contentNode = new RenderNode("dock-content");

    private final Ui.Spring lensX = new Ui.Spring(420f, 0.72f, 0.4f);
    private final Ui.Spring lift = new Ui.Spring(560f, 0.78f, 0.002f);
    private final Ui.Spring miniPress = new Ui.Spring(700f, 0.9f, 0.002f);
    private final Ui.Spring searchPress = new Ui.Spring(700f, 0.9f, 0.002f);
    private final Ui.Spring barPress = new Ui.Spring(520f, 0.85f, 0.002f);
    private float touchX, touchY;
    private VelocityTracker vt;
    private float lensVel;

    private final TextPaint label = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint title = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint sub = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint art = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Matrix artM = new Matrix();
    private Bitmap artBmp;
    private float artPop = 1f;
    /** 0 = square cover, 1 = a video's 16:9 picture; glides when the song changes between the two. */
    private float artWide;
    private float artWideTo;
    private ValueAnimator artWideAnim;
    private String artUrl;

    // Remote active-peer rotating CD Liquid Glass pill
    OverrideService.Peer remoteCdPeer;
    private float remoteCdShow;
    private ValueAnimator remoteCdAnim;
    private Bitmap remoteCdBmp;
    private String remoteCdArtUrl;
    private final Glass.Surface cdGlass = new Glass.Surface();
    final RectF cdRect = new RectF();
    private final Paint cdArtPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Matrix cdArtM = new Matrix();
    private final CdDiscView cdDiscView;
    private boolean cdSpinning;
    /** One turn in 9 s, ~30 steps a second on the shared beat instead of every frame of a 120 Hz panel. */
    private final Runnable cdSpin = new Runnable() {
        @Override public void run() {
            if (!cdSpinning) return;
            if (!Power.saving()) cdDiscView.setRotation(Power.motionMs() % 9000L / 9000f * 360f);
            Power.again(cdDiscView, this, !Power.saving(), 1000L);
        }
    };

    private void spinCd(boolean on) {
        on &= android.animation.ValueAnimator.areAnimatorsEnabled();
        if (on == cdSpinning) return;
        cdSpinning = on;
        removeCallbacks(cdSpin);
        if (on) post(cdSpin);
    }

    EditText field;
    private boolean miniVisible;
    private float miniShow;          // animated 0..1
    private ValueAnimator miniShowAnim;

    // touch
    private static final int T_NONE = 0, T_TAB = 1, T_SEARCH = 2, T_MINI = 3, T_MINI_PLAY = 4, T_MINI_NEXT = 5, T_HOME_CIRCLE = 6,
            T_MINI_PREV = 7, T_MINI_SHUF = 8, T_MINI_REP = 9, T_SIDE = 10, T_MINI_MORE = 11, T_MINI_LYR = 12, T_MINI_QUEUE = 13,
            T_REMOTE_CD = 14, T_MINI_DEVICE = 15, T_MINI_VOLUME = 16, T_MINI_SEEK = 17, T_SEARCH_KEY = 18;
    private int touch = T_NONE;
    private int hoverTouch = T_NONE;
    private float hoverX, hoverY;
    private float downX, downY;
    private boolean dragging;
    private final Energy.Pulse energyPulse = new Energy.Pulse(this::invalidate);

    // ---- the folded player's transport buttons: press squash, burst, glyph morph and track slide ----
    static final int B_SHUF = 0, B_PREV = 1, B_PLAY = 2, B_NEXT = 3, B_REP = 4;
    private final GFx.Tap[] taps = {new GFx.Tap(this::invalidate), new GFx.Tap(this::invalidate), new GFx.Tap(this::invalidate),
            new GFx.Tap(this::invalidate), new GFx.Tap(this::invalidate)};
    /** 0 = the play triangle, 1 = the pause bars. */
    private float playK = Player.playing ? 1f : 0f;
    private boolean playShown = Player.playing;
    private ValueAnimator playAnim, trackAnim;
    private String trackShown;
    private float trackIn = 1f;
    private int trackDir = 1;

    private static int tapOf(int t) {
        return t == T_MINI_PLAY ? B_PLAY : t == T_MINI_NEXT ? B_NEXT : t == T_MINI_PREV ? B_PREV
                : t == T_MINI_SHUF ? B_SHUF : t == T_MINI_REP ? B_REP : -1;
    }

    /** Follows the player: the play glyph morphs and a new song slides into the pill. */
    private void syncTransport() {
        boolean live = isAttachedToWindow() && getWindowVisibility() == VISIBLE && ValueAnimator.areAnimatorsEnabled();
        if (Player.playing != playShown) {
            playShown = Player.playing;
            if (playAnim != null) playAnim.cancel();
            float to = playShown ? 1f : 0f;
            if (live) playAnim = Ui.animate(playK, to, 520, Ui.EMPHASIZED, a -> { playK = (float) a.getAnimatedValue(); invalidate(); });
            else playK = to;
        }
        String id = Player.track == null ? null : Player.track.uri;
        if (id == null ? trackShown != null : !id.equals(trackShown)) {
            boolean swap = trackShown != null && id != null;
            trackShown = id;
            if (trackAnim != null) trackAnim.cancel();
            trackIn = 1f;
            if (swap && live) {
                trackIn = 0f;
                trackAnim = Ui.animate(0f, 1f, 440, Ui.EMPHASIZED, a -> {
                    trackIn = (float) a.getAnimatedValue();
                    if (trackIn >= 1f) trackDir = 1;
                    invalidate();
                });
            }
        }
    }

    /** One transport button of the folded player. */
    private void transport(Canvas c, int b, float cx, float cy, float size, int color, float show) {
        GFx.Tap tap = taps[b];
        boolean e = Ui.eStyle;
        if (e) {
            GFx.halo(c, cx, cy, Ui.dpf(21), tap.press.value, GFx.base(GFx.BLUE), show);
            GFx.burst(c, cx, cy, Ui.dpf(18), tap.burst, true, b == B_PLAY || b == B_NEXT || b == B_PREV ? Ui.text() : Ui.ACCENT, show);
        }
        float s = size * tap.scale();
        if (b == B_PLAY) GFx.playPause(c, cx, cy, s, playK, color);
        else if (b == B_NEXT || b == B_PREV) GFx.skip(c, cx, cy, s, tap.skip, b == B_PREV, color);
        else {
            int icon = b == B_SHUF ? Icons.SHUFFLE : "track".equals(Player.repeat) ? Icons.REPEAT_ONE : Icons.REPEAT;
            Icons.draw(c, icon, cx, cy, s, color);
        }
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (Ui.eStyle) Energy.Driver.I.add(this);
    }



    Dock(Context c, Glass.Backdrop backdrop, String[] labels) {
        super(c);
        this.backdrop = backdrop;
        this.labels = labels;
        setWillNotDraw(false);
        setClipChildren(false);
        label.setTypeface(Ui.semibold);
        label.setTextSize(Ui.sp(10.5f));
        label.setTextAlign(Paint.Align.CENTER);
        title.setTypeface(Ui.semibold);
        title.setTextSize(Ui.sp(14f));
        sub.setTypeface(Ui.regular);
        sub.setTextSize(Ui.sp(12f));

        // the tab pill is mostly white glass with only a light frost, so text behind stays legible
        setUpGlass();
        lensGlass.strokeColor = Ui.dark ? 0x40FFFFFF : 0x1A000000;

        Runnable inv = this::invalidate;
        lensX.onUpdate = inv;
        lift.onUpdate = inv;
        miniPress.onUpdate = inv;
        searchPress.onUpdate = inv;
        barPress.onUpdate = inv;
        setUpSearchField(c);
        addView(field, new LayoutParams(1, 1));
        cdDiscView = new CdDiscView(c);
        cdDiscView.setVisibility(GONE);
        addView(cdDiscView, new LayoutParams(1, 1));
        Player.listeners.add(playerListener);
        onPlayer();
    }

    private void setUpSearchField(Context c) {

        field = new EditText(c);
        field.setBackground(null);
        field.setSingleLine(true);
        field.setHint(R.string.search_hint);
        field.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        field.setTextColor(Ui.text());
        field.setHintTextColor(Ui.text2());
        field.setTypeface(Ui.regular);
        field.setInputType(InputType.TYPE_CLASS_TEXT);
        field.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        field.setGravity(Gravity.CENTER_VERTICAL);
        field.setPadding(0, 0, 0, 0);
        field.setVisibility(GONE);
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int d) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int d) {}
            @Override public void afterTextChanged(Editable e) { if (listener != null) listener.onQuery(e.toString(), false); }
        });
        field.setOnEditorActionListener((v, id, ev) -> {
            if (id == EditorInfo.IME_ACTION_SEARCH || (ev != null && ev.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                if (listener != null) listener.onQuery(field.getText().toString(), true);
                hideIme();
                return true;
            }
            return false;
        });
    }

    private void setUpGlass() {
        barGlass.blurDp = 2.5f;
        barGlass.refractDp = 17f;
        barGlass.edgeDp = 26f;
        barGlass.outerDp = 7f;
        barGlass.outerRefractDp = 12f;
        barGlass.chroma = 0f;  // dispersion only on the lens: 5 extra samples per pixel across the whole bar ran hot
        barGlass.vibrance = 1.35f;
        barGlass.rim = 0.32f;
        // the music bar is far clearer and lets the colours behind come through vividly
        miniMaterial(miniGlass);
        cdGlass.blurDp = 2.2f;
        cdGlass.refractDp = 18f;
        cdGlass.edgeDp = 24f;
        cdGlass.outerDp = 7f;
        cdGlass.outerRefractDp = 12f;
        cdGlass.chroma = 0f;
        cdGlass.vibrance = 1.65f;
        cdGlass.rim = 0.45f;
        lensGlass.blur = false;
        lensGlass.refractDp = 22f;
        lensGlass.edgeDp = 28f;
        lensGlass.outerDp = 8f;
        lensGlass.outerRefractDp = 14f;
        lensGlass.chroma = 0.9f;
        lensGlass.rim = 0.6f;
        lensGlass.tint = Ui.dark ? 0x0FFFFFFF : 0x0AFFFFFF;
        lensGlass.shadowAlpha = 0.16f;
    }

    private final Runnable playerListener = this::onPlayer;

    void setListener(Listener l) { listener = l; }

    void select(int i, boolean animate) {
        selected = i;
        layoutGeometry();
        float cx = slotCenter(i);
        if (animate) lensX.to(cx); else lensX.snap(cx);
        invalidate();
    }

    void setImeOffset(int px) {
        if (px == imeOffset) return;
        imeOffset = px;
        invalidate();
    }

    // ---- state animations ----
    private float collapseTarget;

    /** True while the dock's own animations run (redraw needed even when the page is idle). */
    boolean animating() {
        return (morphAnim != null && morphAnim.isRunning()) || lensX.running || lift.running || miniPress.running || searchPress.running || barPress.running
                || (collapseAnim != null && collapseAnim.isRunning()) || (searchAnim != null && searchAnim.isRunning())
                || (miniShowAnim != null && miniShowAnim.isRunning())
                || (remoteCdAnim != null && remoteCdAnim.isRunning())
                || artPop < 1f || (aiBar != null && aiBar.animating());
    }

    // ---- G style: the song's pill and the search field under it; the tabs stand at the top of the screen (OneHeader) ----
    private boolean one;
    private OneBar oneBar;
    OneBar bar() {
        if (oneBar == null) { oneBar = new OneBar(this); oneBar.queueTap = new GFx.Tap(this::invalidate); }
        return oneBar;
    }
    private static final long SEARCH_IN_MS = 350, SEARCH_OUT_MS = 250;

    private void layoutOne(float W) {
        float left = contentLeft(), rise = Ui.dpf(OneBar.SEARCH_HIGH);
        float bottom = getHeight() - Math.max(Ui.navInset + Ui.dpf(OneBar.GAP) + Math.max(0f, raise() - Ui.dpf(RAISE_DEFAULT)), imeOffset + Ui.dpf(OneBar.GAP));
        if (search > 0.001f) {
            OneBar.place(pill, left, W, bottom, rise);
            pill.offset(0, rise * (1f - search));
        } else pill.setEmpty();
        circle.setEmpty();
        OneBar.place(mini, left, W, bottom - (rise + Ui.dpf(OneBar.GAP)) * search, Ui.dpf(OneBar.HIGH));
        float s = Ui.dpf(56);
        cdRect.set(mini.right - s, mini.bottom - s, mini.right, mini.bottom);
    }

    private void drawOne(Canvas c) {
        drawMini(c);
        drawRemoteCd(c);
        if (pill.isEmpty()) return;
        barGlass.shapes(pill, pill.height() / 2f, null, 0, null, 0);
        barGlass.smoothK = 0f;
        drawBarGlass(Ui.clamp(search * 2f, 0f, 1f), c);
        bar().drawSearch(c, pill, Ui.clamp((search - 0.4f) / 0.6f, 0f, 1f), field.length() > 0, searchKey, searchPress.value);
    }
    /** The search field's key under the finger. */
    private int searchKey = -1;

    // ---- E style: Material 3 Expressive chrome on this dock's geometry and gestures ----
    private AiBar aiBar;
    private AiBar ai() { if (aiBar == null) aiBar = new AiBar(this); return aiBar; }

    /** Lays out the expressive toolbar: the selected (or dragged-over) destination is the wide one. */
    private void layoutAi() {
        if (!Ui.eStyle || pill.isEmpty()) return;
        int under = -1;
        if (touch == T_TAB) under = dragging ? evenSlotAt(axisOf(touchX, touchY)) : ai().slotAt(axisOf(downX, downY));
        ai().sync(touch == T_TAB && dragging ? under : selected, under, getWidth() > 0 && isAttachedToWindow());
        ai().layout(axisStart(), axisLen(), Ui.dpf(5), slotCount(), rail);
    }
    private int slotCount() { return 4; }

    void setCollapsed(boolean c) {
        // the remote-device CD is not playback on this device: scrolling must not fold the bar for it
        float target = (c && remoteCdPeer == null && miniVisible && !one && !rail && !tablet && !Settings.pref(getContext(), "keep_expanded", false)) ? 1f : 0f;
        // slow scrolls call this on every scroll event: never restart an animation already heading there
        if (target == collapseTarget && (collapseAnim != null && collapseAnim.isRunning() || Math.abs(collapse - target) < 0.001f)) return;
        collapseTarget = target;
        if (collapseAnim != null) collapseAnim.cancel();
        long ms = (long) (460 * Math.abs(collapse - target));
        collapseAnim = Ui.animate(collapse, target, Math.max(120, ms), new android.view.animation.LinearInterpolator(), a -> { collapse = (float) a.getAnimatedValue(); invalidate(); });
    }

    void setSearchMode(boolean on) {
        if (searchAnim != null) searchAnim.cancel();
        if (on) {
            field.setVisibility(VISIBLE);
            field.requestFocus();
            InputMethodManager imm = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
            postDelayed(() -> imm.showSoftInput(field, 0), 120);
        } else {
            hideIme();
            field.setText("");
        }
        searchAnim = Ui.animate(search, on ? 1f : 0f, one ? (on ? SEARCH_IN_MS : SEARCH_OUT_MS) : 480, one ? One.QUICK : Ui.EMPHASIZED, a -> {
            search = (float) a.getAnimatedValue();
            if (one) layoutGeometry();   // a tap between two frames finds the pills where they are
            // only hide the field once the closing morph has finished (not on the opening's first frame)
            if (!on && search <= 0.001f) field.setVisibility(GONE);
            invalidate();
        });
    }

    boolean inSearch() { return search > 0.5f; }

    void hideIme() {
        InputMethodManager imm = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        imm.hideSoftInputFromWindow(field.getWindowToken(), 0);
        field.clearFocus();
    }

    void onOverridePeersChanged() {
        refreshRemoteCdState();
        invalidate();
    }

    void refreshRemoteCdState() {
        OverrideService.Peer peer = (!Player.playingLocally() && OverrideService.enabled(getContext()))
                ? OverrideService.activePlayingPeer() : null;
        boolean wantCd = peer != null;
        boolean wasCd = remoteCdPeer != null;
        String prevArt = remoteCdArtUrl;
        remoteCdPeer = peer;
        if (wantCd != wasCd) {
            if (remoteCdAnim != null) remoteCdAnim.cancel();
            remoteCdAnim = Ui.animate(remoteCdShow, wantCd ? 1f : 0f, 360, Ui.EMPHASIZED, a -> {
                remoteCdShow = (float) a.getAnimatedValue();
                syncCdDiscView();
                invalidate();
            });
            if (wantCd) {
                setCollapsed(false);
            }
        }
        String nextArt = peer == null ? null : peer.trackArt;
        if (peer != null && nextArt != null && !nextArt.isEmpty() && !nextArt.equals(prevArt)) {
            remoteCdArtUrl = nextArt;
            Img.load(nextArt, b -> {
                if (!nextArt.equals(remoteCdArtUrl)) return;
                remoteCdBmp = b;
                if (b != null) cdArtPaint.setShader(new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
                cdDiscView.invalidate();
                invalidate();
            });
        } else if (peer == null) {
            remoteCdArtUrl = null;
            remoteCdBmp = null;
            cdArtPaint.setShader(null);
            cdDiscView.invalidate();
        }
        syncCdDiscView();
    }

    private void onPlayer() {
        if (Ui.eStyle && isAttachedToWindow()) Energy.Driver.I.add(this);
        syncTransport();
        refreshRemoteCdState();
        boolean vis = Player.track != null;
        if (vis != miniVisible) {
            miniVisible = vis;
            if (miniShowAnim != null) miniShowAnim.cancel();
            miniShowAnim = Ui.animate(miniShow, vis ? 1f : 0f, 420, Ui.EMPHASIZED, a -> { miniShow = (float) a.getAnimatedValue(); invalidate(); });
            if (!vis) setCollapsed(false);
        }
        if (Ui.one() && artBmp != null) bar().cover(artBmp, false);
        String u = Player.track == null ? null : Player.track.artSmall;
        if (u != null && !u.equals(artUrl)) {
            artUrl = u;
            Img.load(u, b -> {
                if (!u.equals(artUrl)) return;
                if (artBmp != null && b != null) {
                    // brief scale-through so the mini cover visibly changes with the song
                    Ui.animate(0f, 1f, 360, Ui.EMPHASIZED, an -> { artPop = (float) an.getAnimatedValue(); invalidate(); });
                }
                if (Ui.one()) bar().cover(b, artBmp != null && isShown());
                setArtWide(!Ui.eStyle && Img.isWide(u), artBmp != null && isShown());
                artBmp = b;
                if (b != null) art.setShader(new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
                invalidate();
            });
        }
        invalidate();
    }

    private void setArtWide(boolean wide, boolean animate) {
        float to = wide ? 1f : 0f;
        if (artWideTo == to) return;
        artWideTo = to;
        if (artWideAnim != null) artWideAnim.cancel();
        if (!animate) { artWide = to; return; }
        artWideAnim = Ui.animate(artWide, to, 360, Ui.FLUID, a -> { artWide = (float) a.getAnimatedValue(); invalidate(); });
    }

    /** Width of the music bar's cover, {@code h} tall. */
    private float miniArtW(float h) { return Ui.eStyle || one ? h : h * Ui.lerp(1f, Img.VIDEO_ASPECT, artWide); }

    /** Height of the chrome above the bottom edge, for page bottom padding. */
    int chromeHeight() {
        if (Ui.oneChrome()) return Ui.navInset + Ui.dp(OneBar.GAP + OneBar.HIGH) + (int) Math.max(0f, raise() - Ui.dpf(RAISE_DEFAULT));
        return Ui.navInset + (int) raise() + Ui.dp(64 + 7 + 50 + 16);
    }

    // ---- geometry (proportions tuned by hand) ----
    /** Foldable inner screens: tabs + search stand vertically on the right; the music bar stays at the bottom. */
    boolean rail;
    /** Tablet text tab pill at the top centre, wide player bar at the bottom centre. */
    boolean tablet;

    static boolean tabletFor(int wPx, int hPx) {
        if (Ui.desktopUi) return true;
        return !railFor(wPx, hPx) && wPx / Ui.density >= 600 && hPx / Ui.density >= 480;
    }

    /**
     * 9.5.31: wide foldables unfolded (landscape 4:3 inner screen), laid out like Apple Music on a wide foldable:
     * a vertical pill at the bottom right holding the four tabs AND search (icon + label), a wide floating music
     * bar with the transport controls to its left, small page titles at the top.
     */
    /** Wide cover screen right-rail mode when user enables right-edge button grouping. */
    static boolean coverRailFor(int wPx, int hPx) {
        if (!Ui.coverRightRail) return false;
        float wd = wPx / Ui.density, hd = hPx / Ui.density;
        return wd < 600f && hd > wd;
    }

    static boolean wideRailFor(int wPx, int hPx) { return railFor(wPx, hPx); }   // every right-rail screen
    boolean wideRail;
    /** Wide music bar with shuffle / previous / play / next / repeat … more / lyrics / queue. */
    private boolean wideBar() { return tablet || (wideRail && getWidth() / Ui.density >= 560f); }

    static boolean railFor(int wPx, int hPx) {
        if (Ui.desktopUi) return false;
        if (coverRailFor(wPx, hPx)) return true;
        if (Ui.one()) return false;     // the G style keeps its tabs at the top on every screen
        float wd = wPx / Ui.density, hd = hPx / Ui.density;
        float aspect = Math.max(wd, hd) / Math.max(1f, Math.min(wd, hd));
        return !Ui.unfoldTablet && wd >= 600 && aspect < 1.35f;
    }

    private static float ease(float t) { return Ui.EMPHASIZED.getInterpolation(Ui.clamp(t, 0f, 1f)); }
    /** Collapse is staggered: the tab pill folds first, the music bar follows. */
    private float pillK() { return ease(collapse / 0.7f); }
    private float miniK() { return ease((collapse - 0.25f) / 0.75f); }

    private float barH() { return Ui.lerp(Ui.dpf(64), Ui.dpf(48), Math.max(pillK(), search)); }
    /** "Raise bottom floating controls" setting (default 8dp above the navigation area). */
    static final int RAISE_DEFAULT = 18;
    private float raise() { return Ui.dpf(MainActivity.prefs(getContext()).getInt("raise_dp", RAISE_DEFAULT)); }
    private float bottomY() { return getHeight() - Math.max(Ui.navInset + raise(), imeOffset + Ui.dpf(10)); }

    // ---- fold / unfold: the new screen's chrome grows out of where it was on the previous screen ----
    private float[] morphFrom;
    private float morph = 1f;
    private ValueAnimator morphAnim;

    /** Geometry in screen fractions, saved across the activity re-creation that a fold/unfold causes. */
    float[] snapshot() {
        float W = Math.max(1, getWidth()), H = Math.max(1, getHeight());
        return new float[]{W, H, pill.left / W, pill.top / H, pill.right / W, pill.bottom / H,
                circle.left / W, circle.top / H, circle.right / W, circle.bottom / H,
                mini.left / W, mini.top / H, mini.right / W, mini.bottom / H};
    }

    /** Starts the bar → rail (or rail → bar, cover ↔ tablet…) morph from a {@link #snapshot()} of the other screen. */
    void morphFrom(float[] g) {
        if (g == null || g.length < 14) return;
        morphFrom = g;
        if (morphAnim != null) morphAnim.cancel();
        morph = 0f;
        morphAnim = Ui.animate(0f, 1f, 620, Ui.EMPHASIZED, a -> { morph = (float) a.getAnimatedValue(); invalidate(); });
        morphAnim.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator a) { morph = 1f; morphFrom = null; layoutGeometry(); lensX.snap(slotCenter(selected)); invalidate(); }
        });
        invalidate();
    }

    private void morphRect(RectF r, int i) {
        float W = getWidth(), H = getHeight();
        float l = morphFrom[i] * W, t = morphFrom[i + 1] * H, rr = morphFrom[i + 2] * W, b = morphFrom[i + 3] * H;
        if (rr - l < 1 || b - t < 1) return;   // wasn't on screen before (e.g. no music bar)
        r.set(Ui.lerp(l, r.left, morph), Ui.lerp(t, r.top, morph), Ui.lerp(rr, r.right, morph), Ui.lerp(b, r.bottom, morph));
    }

    private void layoutGeometry() {
        layoutGeometry0();
        if (morphFrom != null && morph < 1f) {
            morphRect(pill, 2);
            morphRect(circle, 6);
            morphRect(mini, 10);
        }
        layoutAi();
    }

    private void layoutGeometry0() {
        float W = getWidth(), H = getHeight();
        if (W <= 0) return;
        one = Ui.oneChrome();
        if (one) { rail = tablet = wideRail = false; layoutOne(W); return; }
        rail = railFor((int) W, (int) H);
        tablet = tabletFor((int) W, (int) H);
        wideRail = wideRailFor((int) W, (int) H);
        float gap = Ui.dpf(8);
        if (layoutDesktop(W)) return;
        if (layoutTablet(W, gap)) return;
        // tablets: keep the bar a comfortable width, centred
        boolean coverRail = coverRailFor((int) W, (int) H);
        float m = rail ? Ui.dpf(coverRail ? 12 : 20) : Math.max(Ui.dpf(20), (W - Ui.dpf(560)) / 2f);
        float cp = pillK(), cm = miniK();
        float bottom = bottomY();
        float mh = Ui.dpf(50);
        if (layoutRail(coverRail, W, m, bottom, gap, H)) return;
        float h = barH();
        bottom += Ui.dpf(4) * cp; // the minimised row sits a little lower
        float top = bottom - h;
        float expandedRight = W - m - Ui.dpf(64) - gap;
        float pillRight = Ui.lerp(expandedRight, m + h, Math.max(cp, search));
        pill.set(m, top, pillRight, bottom);
        float searchLeftNormal = W - m - h;
        float searchLeft = Ui.lerp(searchLeftNormal, m + h + gap, search);
        circle.set(searchLeft, top, W - m, bottom);
        // music bar: stays cleanly above the search bar during search mode; collapses between circles only when scrolled
        float expBottom = top - Ui.dpf(8);
        RectF e = tmp;
        e.set(m, expBottom - mh, W - m, expBottom);
        float cl = m + h + gap, cr = W - m - h - gap;
        float effCm = cm * (1f - search);
        mini.set(Ui.lerp(e.left, cl, effCm), Ui.lerp(e.top, top, effCm), Ui.lerp(e.right, cr, effCm), Ui.lerp(e.bottom, bottom, effCm));
        float cds = Ui.dpf(56);
        float searchCx = searchLeftNormal + h * 0.5f;
        float cdBot = top - gap;
        cdRect.set(searchCx - cds * 0.5f, cdBot - cds, searchCx + cds * 0.5f, cdBot);
    }

    private boolean layoutDesktop(float W) {
        if (Ui.desktopUi) {
            // GoogleBook OS / Desktop: Sidebar + DesktopToolbar handle navigation & search; Dock holds wide bottom mini bar + remote CD pill
            float cl = contentLeft(), cw = W - cl;
            pill.setEmpty();
            circle.setEmpty();
            float mw = Math.min(cw - Ui.dpf(36), Ui.dpf(920)), bottom = bottomY() - Ui.dpf(4);
            mini.set(cl + (cw - mw) / 2f, bottom - Ui.dpf(58), cl + (cw + mw) / 2f, bottom);
            float cds = Ui.dpf(56);
            float cdR = W - Ui.dpf(20);
            cdRect.set(cdR - cds, bottom - cds, cdR, bottom);
            return true;
        }
        return false;
    }

    private boolean layoutTablet(float W, float gap) {
        if (tablet) {
            // everything centres on the content area, which starts right of the sidebar while it is open
            float cl = contentLeft(), cw = W - cl;
            float h = Ui.dpf(46);
            // keep safe clearance from the top-right header pill on narrower unfolded foldables (e.g. 690dp)
            float maxPw = Math.max(Ui.dpf(220), cw - Ui.dpf(260));
            float pw = Math.min(Math.min(W * 0.42f, Ui.dpf(440)) + lead(), maxPw);
            float left = cl + (cw - pw - gap - h) / 2f, top = Ui.statusInset + Ui.dpf(14);
            float maxRight = W - Ui.dpf(130);
            if (left + pw + gap + h > maxRight) left = Math.max(cl + Ui.dpf(16), maxRight - (pw + gap + h));
            // search: the tab pill and the search bubble melt into one field spanning both
            float fr = left + pw + gap + h;
            pill.set(left, top, Ui.lerp(left + pw, fr, search), top + h);
            circle.set(Ui.lerp(left + pw + gap, left, search), top, fr, top + h);
            float mw = Math.min(cw - Ui.dpf(40), Ui.dpf(860)), bottom = bottomY();
            mini.set(cl + (cw - mw) / 2f, bottom - Ui.dpf(56), cl + (cw + mw) / 2f, bottom);
            float cds = Ui.dpf(56);
            float cdR = W - Ui.dpf(20);
            cdRect.set(cdR - cds, bottom - cds, cdR, bottom);
            return true;
        }
        return false;
    }

    private boolean layoutRail(boolean coverRail, float W, float m, float bottom, float gap, float H) {
        if (rail) {
            // vertical tab pill on the right safe edge above the round search button
            float rw = Ui.dpf(coverRail ? 54 : 60), len = Ui.dpf(SLOT_PAD * 2 + 4 * (coverRail ? 48 : 54));
            float cs = Ui.dpf(coverRail ? 54 : 60);
            float right = W - m;
            float top = wideRail ? Math.max(Ui.statusInset + Ui.dpf(90), bottom - cs - gap - len) : (H - len) / 2f;
            pill.set(right - rw, top, right, top + len);
            RectF railCircle = tmp;
            railCircle.set(W - m - cs, bottom - cs, W - m, bottom);
            float beside = wideRail ? Ui.clamp((pill.bottom + gap - railCircle.top) / cs, 0f, 1f) : 0f;
            float fieldR = Ui.lerp(railCircle.right, pill.left - gap, search * beside);
            circle.set(Ui.lerp(railCircle.left, coverRail ? Ui.dpf(16) : m, search), railCircle.top, fieldR, railCircle.bottom);
            float miniL = coverRail ? Ui.dpf(16) : m;
            float miniR = wideRail ? W - m - cs - gap : Ui.lerp(W - m - cs - gap, W - m, search);
            float liftY = (cs + gap) * search;
            mini.set(miniL, bottom - Ui.dpf(56) - liftY, miniR, bottom - Ui.dpf(2) - liftY);
            float cds = Ui.dpf(coverRail ? 52 : 56);
            float cdCx = pill.centerX();
            float cdBot = pill.top - gap;
            cdRect.set(cdCx - cds * 0.5f, cdBot - cds, cdCx + cds * 0.5f, cdBot);
            return true;
        }
        return false;
    }

    private static final float SLOT_PAD = 14f;
    private float slotPadPx() { return Ui.dpf(SLOT_PAD); }
    private float axisStart() { return rail ? pill.top : pill.left + lead(); }
    private float axisLen() { return rail ? pill.height() : pill.width() - lead(); }
    private float slotW() { return (axisLen() - slotPadPx() * 2f) / (float) slotCount(); }
    private float slotCenter(int i) {
        if (Ui.eStyle && aiBar != null) return aiBar.center(i);
        return axisStart() + slotPadPx() + slotW() * (i + 0.5f);
    }
    private float axisOf(float x, float y) { return rail ? y : x; }

    private int slotAt(float a) {
        // a tap lands on what is visible (uneven widths); a drag uses even slots so the target cannot flicker
        if (Ui.eStyle && aiBar != null && !dragging) return aiBar.slotAt(a);
        return evenSlotAt(a);
    }

    private int evenSlotAt(float a) {
        int i = (int) ((a - axisStart() - slotPadPx()) / slotW());
        return Math.max(0, Math.min(slotCount() - 1, i));
    }

    private void computeLens() {
        if (Ui.eStyle) { ai().indicator(lens, pill, selected); return; }
        float k = rail ? search : Math.max(pillK(), search);
        float sw = slotW();
        float l = lift.value;
        float thick = rail ? pill.width() : pill.height();
        float stretch = Math.min(Math.abs(lensVel) / 5000f, 0.22f) * l;
        float restLen = Math.min(sw * 1.32f, sw + Ui.dpf(22));
        float restThick = thick - Ui.dpf(10);
        float len = Ui.lerp(restLen, Math.min(sw * 1.62f, sw + Ui.dpf(46)), l) * (1f + stretch);
        float th = Ui.lerp(restThick, thick + Ui.dpf(16), l) * (1f - stretch * 0.35f);
        // the selection rides along with the morphing bar
        float a = morph < 1f && lift.value < 0.01f ? slotCenter(selected) : lensX.value;
        if (rail) {
            float cx = pill.centerX();
            lens.set(cx - th / 2f, a - len / 2f, cx + th / 2f, a + len / 2f);
            if (l < 0.5f) clampInside(lens, pill, Ui.dpf(5));
            return;
        }
        float cy = pill.centerY();
        if (k > 0) { a = Ui.lerp(a, pill.centerX(), k); len = Ui.lerp(len, pill.height() - Ui.dpf(8), k); }
        lens.set(a - len / 2f, cy - th / 2f, a + len / 2f, cy + th / 2f);
        if (l < 0.5f) clampInside(lens, pill, Ui.dpf(5));
    }

    private static void clampInside(RectF r, RectF bounds, float inset) {
        float dx = 0, dy = 0;
        if (r.left < bounds.left + inset) dx = bounds.left + inset - r.left;
        else if (r.right > bounds.right - inset) dx = bounds.right - inset - r.right;
        if (r.top < bounds.top + inset) dy = bounds.top + inset - r.top;
        else if (r.bottom > bounds.bottom - inset) dy = bounds.bottom - inset - r.bottom;
        r.offset(dx, dy);
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        layoutGeometry();
        lensX.snap(slotCenter(selected));
    }

    /** Search field geometry for the fully-morphed search bubble. */
    private int sideMargin(int W, int H) { return railFor(W, H) ? Ui.dp(20) : Math.max(Ui.dp(20), (W - Ui.dp(560)) / 2); }
    private static int tabletFieldSpan(int W) { return (int) (Math.min(W * 0.42f, Ui.dpf(440)) + Ui.dpf(8 + 46)); }
    private final RectF fieldAt = new RectF();
    private int fieldLeft(int W, int H) {
        if (Ui.oneChrome()) { OneBar.place(fieldAt, 0, W, H, 0); return Math.round(OneBar.fieldLeft(fieldAt)); }
        if (tabletFor(W, H)) return (W - tabletFieldSpan(W)) / 2 + Ui.dp(46);
        return sideMargin(W, H) + Ui.dp(railFor(W, H) ? 44 : 48 + 8 + 44);
    }
    private int fieldWidth(int W, int H) {
        if (Ui.oneChrome()) { OneBar.place(fieldAt, 0, W, H, 0); return Math.max(1, Math.round(OneBar.fieldRoom(fieldAt.width()))); }
        if (tabletFor(W, H)) return Math.max(1, tabletFieldSpan(W) - Ui.dp(46 + 18));
        int w = W - sideMargin(W, H) - fieldLeft(W, H) - Ui.dp(18);
        if (wideRailFor(W, H)) w -= Ui.dp(60 + 8);   // room for the tab pill column at the right
        return Math.max(1, w);
    }

    @Override protected void onMeasure(int ws, int hs) {
        int W = MeasureSpec.getSize(ws), H = MeasureSpec.getSize(hs);
        setMeasuredDimension(W, H);
        field.measure(MeasureSpec.makeMeasureSpec(fieldWidth(W, H), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(Ui.dp(48), MeasureSpec.EXACTLY));
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int W = r - l, H = b - t;
        int top = H - Ui.navInset - Ui.dp(8) - Ui.dp(48);
        int left = fieldLeft(W, H);
        field.layout(left, top, left + field.getMeasuredWidth(), top + field.getMeasuredHeight());
        layoutGeometry();
        syncCdDiscView();
        if (!lensX.running && lift.value < 0.01f) lensX.snap(slotCenter(selected));
    }

    // ---- drawing ----
    @Override protected void dispatchDraw(Canvas canvas) {
        layoutGeometry();
        computeLens();
        float k = rail ? search : Math.max(pillK(), search);
        // field follows the morphing bubble (or the unified pill in G style)
        if (field.getVisibility() == VISIBLE) {
            RectF host = one ? pill : circle;
            field.setTranslationY(host.centerY() - (field.getTop() + field.getHeight() / 2f));
            if (one) field.setTranslationX(OneBar.fieldLeft(host) - field.getLeft());
            else if (tablet) field.setTranslationX(host.left + Ui.dpf(46) - field.getLeft());
            else field.setTranslationX(0f);
            field.setAlpha(Ui.clamp((search - 0.4f) / 0.6f, 0f, 1f));
        }

        if (one) { drawOne(canvas); super.dispatchDraw(canvas); return; }
        if (Ui.eStyle) {
            // energy stays out of the way: it rises while a query is being asked, and glimmers while music plays
            float ambTop = Math.max(0f, Math.min(mini.isEmpty() ? pill.top : mini.top, pill.top) - Ui.dpf(86));
            float ambAmt = Math.max(0.9f * search, 0.22f * playK) * energyPulse.value(Energy.clock());
            Energy.drawAmbient(canvas, getWidth(), ambTop, getHeight(), ambAmt, Energy.clock(), Ui.ACCENT);
        }

        drawMini(canvas);
        drawRemoteCd(canvas);

        // tablet sidebar open: its own tab list replaces the top pill, which fades out in place
        if (Ui.desktopUi || pill.isEmpty()) { super.dispatchDraw(canvas); return; }
        float barA = tablet ? 1f - Ui.clamp(sideP * 1.6f, 0f, 1f) : 1f;
        if (barA <= 0.01f) { super.dispatchDraw(canvas); return; }
        int barSave = barA < 0.99f ? canvas.saveLayerAlpha(0, 0, getWidth(), pill.bottom + Ui.dpf(40), (int) (255 * barA)) : -1;
        drawBarAndLens(canvas, k);
        if (barSave >= 0) canvas.restoreToCount(barSave);
        super.dispatchDraw(canvas);
    }

    private void drawBarAndLens(Canvas canvas, float k) {
        if (Ui.eStyle) { drawAiBar(canvas, k); return; }
        boolean hw = canvas.isHardwareAccelerated();
        float l = lift.value * (1f - k);
        // G style has no lens: the selection capsule just grows and springs with the same lift (drawBar)
        if (hw && l > 0.01f && !Ui.gStyle) {
            // Item 10: record contentNode scoped to dock bounds rather than full screen
            // the search button beside or below the tabs is drawn here too, so the recording has to reach around it
            RectF all = new RectF(pill);
            if (!circle.isEmpty()) all.union(circle);
            float room = Ui.dpf(48);
            int cx0 = (int) Math.max(0, Math.floor(all.left - room));
            int cy0 = (int) Math.max(0, Math.floor(all.top - room));
            int cx1 = (int) Math.min(getWidth(), Math.ceil(all.right + room));
            int cy1 = (int) Math.min(getHeight(), Math.ceil(all.bottom + room));
            int cw = Math.max(1, cx1 - cx0), ch = Math.max(1, cy1 - cy0);
            contentNode.setPosition(cx0, cy0, cx0 + cw, cy0 + ch);
            RecordingCanvas rc = contentNode.beginRecording(cw, ch);
            try {
                rc.translate(-cx0, -cy0);
                drawBar(rc, k, l);
            } finally { contentNode.endRecording(); }
            canvas.drawRenderNode(contentNode);
            // lifted lens samples page + bar + icons and magnifies them
            lensGlass.shapes(lens, lens.height() / 2f, null, 0, null, 0);
            lensGlass.alpha = l;
            lensGlass.mag = 1f + 0.14f * l;
            lensGlass.magX = lens.centerX();
            lensGlass.magY = lens.centerY();
            lensGlass.tint = Ui.dark ? Ui.alpha(0xFFFFFFFF, 0.06f) : Ui.alpha(0xFFFFFFFF, 0.05f);
            drawLens(canvas);
        } else {
            drawBar(canvas, k, l);
        }
    }

    private void drawAiBar(Canvas c, float k) {
        AiBar a = ai();
        a.drawToolbar(c, pill, 1f);
        String[] names = labels;
        float itemsA = tablet ? Ui.clamp(1f - search * 2.2f, 0f, 1f) : 1f;
        if (morph < 1f) itemsA *= Ui.clamp(Math.abs(morph * 2f - 1f) * 1.3f - 0.15f, 0f, 1f);
        c.save();
        c.clipRect(pill);
        a.drawItems(c, pill, TAB_ICONS, names, itemsA, rail ? 0f : k, tablet);
        c.restore();
        float ld = lead();
        if (ld > Ui.dpf(4)) {
            Icons.draw(c, Icons.SIDEBAR, pill.left + Ui.dpf(8) + ld / 2f, pill.centerY(), Ui.dpf(21),
                    Ui.alpha(Ui.text(), Ui.clamp(1f - search * 2.2f, 0f, 1f)));
        }
        a.drawFab(c, circle, search, searchPress.value, rail ? 0f : pillK(), 1f);
    }

    private void drawLens(Canvas canvas) {
        // the lens refracts the page beneath plus this dock's freshly recorded glass and glyphs
        lensGlass.extra = contentNode;
        lensGlass.draw(canvas, this, backdrop);
    }

    private void drawBar(Canvas c, float k, float l) {
        // glass: pill + search bubble (+ lens bulge while lifted), smooth-unioned only while lifted
        float gAlpha = 1f;
        RectF second = circle.isEmpty() ? null : circle;
        barGlass.shapes(pill, pill.height() / 2f, second, second == null ? 0 : circle.height() / 2f, l > 0.02f && !Ui.gStyle ? lens : null, lens.height() / 2f);
        barGlass.smoothK = Ui.dpf(16) * l;
        drawBarGlass(gAlpha, c);

        // resting selection capsule
        float restA = (Ui.gStyle ? (1f - k) : (1f - l) * (1f - k)) * gAlpha;
        if (restA > 0.01f) {
            // G style: One UI 8.5/9.0 soft neutral capsule with crisp contrast; A style: light-grey capsule
            int capCol = Ui.eStyle ? Ui.alpha(GFx.base(GFx.BLUE), Ui.dark ? 0.24f : 0.14f)
                    : (Ui.gStyle ? (Ui.dark ? 0x26FFFFFF : 0x15000000) : (Ui.dark ? 0x2EFFFFFF : 0x17000000));
            fill.setColor(Ui.alpha(capCol, restA));
            c.drawRoundRect(lens, lens.height() / 2f, lens.height() / 2f, fill);
        }

        int baseTabCol = Ui.gStyle ? Ui.alpha(Ui.text(), 0.70f * gAlpha) : Ui.alpha(Ui.text(), gAlpha);
        drawTabs(c, k, baseTabCol, false);
        // selected copy of the tab glyphs, visible only under the lens / selection capsule
        drawSelectedTabs(k, c, gAlpha);

        // tablet: sidebar button at the start of the tab pill
        float ld = lead();
        drawSearchLead(ld, c);

        // search bubble glyph (A style / rail / tablet); the wide-foldable pill holds search itself, no bubble at rest
        drawSearchGlyph(c);
    }

    private void drawSearchLead(float ld, Canvas c) {
        if (ld > Ui.dpf(4)) {
            float a = Ui.clamp(1f - search * 2.2f, 0f, 1f);
            Icons.draw(c, Icons.SIDEBAR, pill.left + Ui.dpf(8) + ld / 2f, pill.centerY(), Ui.dpf(21), Ui.alpha(Ui.text(), a));
        }
    }

    private void drawBarGlass(float gAlpha, Canvas c) {
        barGlass.alpha = gAlpha;
        barGlass.tint = Ui.barTint();
        barGlass.blurDp = Ui.gStyle ? 22f : Ui.barBlur();
        barGlass.shadowAlpha = Ui.gStyle ? 0.18f : 0.16f;
        barGlass.energy = Ui.eStyle ? (0.65f + 0.55f * Math.max(search, barPress.value)) * energyPulse.value(Energy.clock()) : 0f;
        // touch glow blooms under the finger inside the glass
        barGlass.pressX = touchX; barGlass.pressY = touchY;
        barGlass.pressR = Ui.dpf(44);
        barGlass.pressAmt = barPress.value * 0.85f;
        barGlass.draw(c, this, backdrop);
    }

    private void drawSelectedTabs(float k, Canvas c, float gAlpha) {
        if (1f - k > 0.01f) {
            c.save();
            c.clipRect(lens);
            int selCol = Ui.eStyle ? (GFx.oneColour() ? Ui.primary() : (Ui.dark ? Energy.BLUE_HI : Energy.BLUE)) : (Ui.gStyle ? Ui.text() : Ui.ACCENT);
            drawTabs(c, k, Ui.alpha(selCol, gAlpha), true);
            c.restore();
        }
    }

    private void drawSearchGlyph(Canvas c) {
        if (circle.isEmpty()) return;
        float sp = searchPress.value;
        float iconCx = Ui.lerp(circle.centerX(), circle.left + Ui.dpf(26), search);
        Icons.draw(c, Icons.SEARCH, iconCx, circle.centerY(), Ui.dpf(25) * (1f - 0.08f * sp) * Ui.lerp(1f, 0.82f, search),
                search > 0.5f ? Ui.text2() : Ui.text());
        if (sp > 0.01f && !Glass.shadersOk) {
            fill.setColor(Ui.alpha(Ui.pressed(), sp));
            c.drawRoundRect(circle, circle.height() / 2f, circle.height() / 2f, fill);
        }
    }

    private void drawTabs(Canvas c, float k, int color, boolean accentPass) {
        int count = slotCount();
        float iconSize = Ui.dpf(27);
        float labelA = Ui.clamp(1f - k * 2.2f, 0f, 1f);
        for (int i = 0; i < count; i++) {
            drawTab(i, k, color, accentPass, c, iconSize, labelA);
        }
    }

    private void drawTab(int i, float k, int color, boolean accentPass, Canvas c, float iconSize, float labelA) {
        float s = slotCenter(i);
        float cx = rail ? pill.centerX() : s;
        float cy = rail ? s : pill.centerY();
        float a;
        if (rail) {
            a = 1f;
        } else if (i == selected) {
            cx = Ui.lerp(cx, pill.centerX(), k);
            a = 1f;
        } else {
            // the other tabs slide toward the selected one as the pill folds, fading out
            cx = Ui.lerp(cx, pill.centerX(), k * 0.85f);
            a = Ui.clamp(1f - k * 1.6f, 0f, 1f);
        }
        // while the bar re-shapes itself for the other screen, its glyphs dip out and come back in place
        if (morph < 1f) a *= Ui.clamp(Math.abs(morph * 2f - 1f) * 1.3f - 0.15f, 0f, 1f);
        if (a <= 0.01f) return;
        if (tablet) {
            a *= Ui.clamp(1f - search * 2.2f, 0f, 1f);
            if (a <= 0.01f) return;
            tabLabel.setColor(Ui.alpha(color, a));
            tabLabel.setTypeface(accentPass ? Ui.bold : Ui.medium);
            c.drawText(labels[i], cx, cy + tabLabel.getTextSize() * 0.36f, tabLabel);
            return;
        }
        int iconId = TAB_ICONS[i];
        String text = labels[i];
        float lab = wideRail ? Ui.clamp(lift.value, 0f, 1f) : 0f;   // labels show while pressed / dragged
        float iy = wideRail ? cy - Ui.dpf(7f) * lab : rail ? cy : cy - Ui.dpf(7f) * (1f - k);
        int col = Ui.alpha(color, a);
        Icons.draw(c, iconId, cx, iy, (wideRail ? Ui.lerp(iconSize, Ui.dpf(23), lab) : iconSize) * Ui.lerp(1f, 0.92f, k), col);
        drawRailLabel(lab, color, a, accentPass, c, text, cx, cy, labelA);
    }

    private void drawRailLabel(float lab, int color, float a, boolean accentPass, Canvas c, String text, float cx, float cy, float labelA) {
        if (wideRail) {
            if (lab > 0.01f) {
            label.setColor(Ui.alpha(color, a * lab));
            label.setTypeface(accentPass ? Ui.bold : Ui.medium);
            c.drawText(text, cx, cy + Ui.dpf(16.5f), label);
            }
        } else if (labelA > 0.01f && !rail) {
            label.setColor(Ui.alpha(color, a * labelA));
            label.setTypeface(accentPass ? Ui.bold : Ui.medium);
            c.drawText(text, cx, cy + Ui.dpf(19.5f), label);
        }
    }

    private final android.text.TextPaint tabLabel = new android.text.TextPaint(Paint.ANTI_ALIAS_FLAG);
    { tabLabel.setTextSize(Ui.sp(15)); tabLabel.setTextAlign(Paint.Align.CENTER); }

    /** Tablet bar: shuffle, previous, play, next, repeat on the left. Centres in px. */
    private float tabletBtn(int i) { return mini.left + Ui.dpf(30) + Ui.dpf(44) * i; }
    /** Tablet bar, right end: more · lyrics · queue, centres in px; i = 0 is the queue at the far right. */
    private float tabletRBtn(int i) { return mini.right - Ui.dpf(32) - Ui.dpf(46) * i; }
    /** Right-hand buttons that fit: 5 on wide desktop bar (More, Volume, Device, Queue, Lyrics), 3 on tablet, 1 on narrow. */
    private int rCount() {
        if (Ui.desktopUi) return mini.width() >= Ui.dpf(660) ? 5 : (mini.width() >= Ui.dpf(560) ? 3 : 1);
        return mini.width() >= Ui.dpf(600) ? 3 : 1;
    }
    /** Left edge of the cover in the music bar — the player opens out of / closes into exactly this square. */
    private float miniArtX() { return wideBar() ? tabletBtn(4) + Ui.dpf(34) : mini.left + Ui.dpf(one ? OneBar.START : 15); }

    private void drawRemoteCd(Canvas c) {
        float k = remoteCdShow;
        if (k <= 0.01f || miniHidden || cdRect.width() <= 1f) return;
        float sc = Ui.lerp(0.74f, 1f, k);
        float cx = cdRect.centerX(), cy = cdRect.centerY();
        float hr = (cdRect.width() * 0.5f) * sc;
        RectF r = tmp;
        r.set(cx - hr, cy - hr, cx + hr, cy + hr);

        cdGlass.shapes(r, hr, null, 0, null, 0);
        cdGlass.alpha = k;
        cdGlass.tint = Ui.barTint();
        cdGlass.blurDp = Ui.barBlur();
        cdGlass.draw(c, this, backdrop);
    }

    private void syncCdDiscView() {
        if (cdDiscView == null) return;
        float k = remoteCdShow;
        boolean show = k > 0.01f && !miniHidden && remoteCdPeer != null && cdRect.width() > Ui.dpf(12);
        if (!show) {
            spinCd(false);
            if (cdDiscView.getVisibility() != GONE) cdDiscView.setVisibility(GONE);
            return;
        }
        layoutCdDisc();
        float sc = Ui.lerp(0.74f, 1f, k);
        cdDiscView.setScaleX(sc);
        cdDiscView.setScaleY(sc);
        cdDiscView.setAlpha(k);
        if (cdDiscView.getVisibility() != VISIBLE) cdDiscView.setVisibility(VISIBLE);
        boolean activeVis = isAttachedToWindow() && getWindowVisibility() == VISIBLE;
        spinCd(activeVis);
    }

    private void layoutCdDisc() {
        float pad = Ui.dpf(4.5f);
        int size = Math.max(2, Math.round(cdRect.width() - pad * 2f));
        int left = Math.round(cdRect.centerX() - size * 0.5f);
        int top = Math.round(cdRect.centerY() - size * 0.5f);
        int wSpec = MeasureSpec.makeMeasureSpec(size, MeasureSpec.EXACTLY);
        if (cdDiscView.getMeasuredWidth() != size || cdDiscView.getMeasuredHeight() != size) {
            cdDiscView.measure(wSpec, wSpec);
        }
        if (cdDiscView.getLeft() != left || cdDiscView.getTop() != top
                || cdDiscView.getRight() != left + size || cdDiscView.getBottom() != top + size) {
            cdDiscView.layout(left, top, left + size, top + size);
            cdDiscView.invalidateOutline();
        }
    }

    /** Lightweight child view spun smoothly by RenderThread via ObjectAnimator(View.ROTATION), avoiding Dock/backdrop redraws. */
    private final class CdDiscView extends View {
        CdDiscView(Context c) {
            super(c);
            setClickable(false);
            setFocusable(false);
            setClipToOutline(true);
            setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View view, android.graphics.Outline outline) {
                    outline.setOval(0, 0, view.getWidth(), view.getHeight());
                }
            });
        }

        @Override protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            if (w <= 1 || h <= 1) return;
            float cx = w * 0.5f, cy = h * 0.5f, ar = Math.min(cx, cy);
            if (remoteCdBmp != null && cdArtPaint.getShader() != null) {
                float bs = Math.max(w / (float) remoteCdBmp.getWidth(), h / (float) remoteCdBmp.getHeight());
                cdArtM.setScale(bs, bs);
                cdArtM.postTranslate((w - remoteCdBmp.getWidth() * bs) * 0.5f, (h - remoteCdBmp.getHeight() * bs) * 0.5f);
                cdArtPaint.getShader().setLocalMatrix(cdArtM);
                cdArtPaint.setAlpha(255);
                c.drawCircle(cx, cy, ar, cdArtPaint);
            } else {
                fill.setColor(Ui.alpha(Ui.ACCENT, 0.28f));
                c.drawCircle(cx, cy, ar, fill);
                Icons.draw(c, Icons.NOTE, cx, cy, ar * 0.9f, Ui.text());
            }
        }
    }

    private void drawMini(Canvas c) {
        float show = miniShow * (1f - remoteCdShow);
        if (show <= 0.01f || miniHidden) return;
        if (miniCarried) { drawCarriedShadow(c, show); return; }
        drawMiniSurface(c, show);
        int save = c.save();
        c.clipRect(mini);
        drawMiniArt(c, show);
        drawMiniRow(c, show);
        if (!Ui.eStyle && !wideBar() && miniPress.value > 0.01f && !Glass.shadersOk) {
            fill.setColor(Ui.alpha(Ui.pressed(), miniPress.value));
            c.drawRoundRect(mini, mini.height() / 2f, mini.height() / 2f, fill);
        }
        c.restoreToCount(save);
    }

    /** The bar's title and buttons without its glass and cover, {@code dy} px from their place: the rising player takes them along. */
    void drawCarriedRow(Canvas c, float dy, float alpha) {
        float show = miniShow * (1f - remoteCdShow) * alpha;
        if (show <= 0.01f) return;
        int save = c.save();
        c.translate(0f, dy);
        c.clipRect(mini);
        drawMiniRow(c, show);
        c.restoreToCount(save);
    }

    /** Everything that makes the music bar's glass look the way it does; the player's card starts from and returns to exactly this. */
    void miniMaterial(Glass.Surface s) {
        s.tint = Ui.barTint();
        s.blurDp = Ui.barBlur();
        s.refractDp = 17f;
        s.edgeDp = 24f;
        s.outerDp = 7f;
        s.outerRefractDp = 12f;
        s.chroma = 0f;
        s.vibrance = 1.7f;
        s.rim = 0.32f;
        s.shadowAlpha = 0.16f;
        s.pressX = touchX;
        s.pressY = touchY;
        s.pressR = Ui.dpf(60);
        s.pressAmt = miniPress.value * 0.85f;
    }

    /** A style: the player's card right now. Its shadow belongs down here, under the tab bar, where the music bar's own one lies. */
    private final RectF carriedCard = new RectF();
    private float carriedRadius;
    void setCarriedCard(RectF card, float radius) {
        carriedCard.set(card);
        carriedRadius = radius;
    }

    private void drawCarriedShadow(Canvas c, float show) {
        if (carriedCard.isEmpty()) return;
        miniMaterial(miniGlass);
        miniGlass.shapes(carriedCard, carriedRadius, null, 0, null, 0);
        miniGlass.alpha = show;
        miniGlass.drawShadowOnly(c);
    }

    private void drawMiniSurface(Canvas c, float show) {
        boolean e = Ui.eStyle;
        if (e) {
            ai().drawCard(c, mini, rail || tablet ? 0f : miniK(), miniPress.value, show, playK);
        } else {
            miniGlass.shapes(mini, mini.height() / 2f, null, 0, null, 0);
            miniGlass.alpha = show;
            miniMaterial(miniGlass);
            miniGlass.draw(c, this, backdrop);
            if (one) bar().drawFill(c, mini, show);
        }
    }

    private void drawMiniArt(Canvas c, float show) {
        boolean e = Ui.eStyle;
        float artS = mini.height() - Ui.dpf(20), artW = miniArtW(artS);
        float ax = miniArtX(), ay = mini.centerY() - artS / 2f;
        if (artBmp != null) {
            float pop = 0.82f + 0.18f * artPop;
            float pw = artW * pop, ps = artS * pop, pax = ax + (artW - pw) / 2f, pay = ay + (artS - ps) / 2f;
            tmp.set(pax, pay, pax + pw, pay + ps);
            Img.centreCrop(artM, artBmp, tmp);
            art.getShader().setLocalMatrix(artM);
            art.setAlpha((int) (255 * show * Math.min(1f, 0.3f + artPop)));
            if (e) c.drawPath(ai().coverShape(tmp, playK), art);
            else c.drawRoundRect(tmp, miniArtRadius(), miniArtRadius(), art);
        } else {
            fill.setColor(Ui.alpha(e ? Ui.primaryContainer() : Ui.placeholder(), show));
            tmp.set(ax, ay, ax + artW, ay + artS);
            if (e) c.drawPath(ai().coverShape(tmp, playK), fill);
            else c.drawRoundRect(tmp, miniArtRadius(), miniArtRadius(), fill);
            Icons.draw(c, Icons.NOTE, tmp.centerX(), tmp.centerY(), artS * 0.5f, Ui.alpha(Ui.text3(), show));
        }
        drawMiniSpinner(c, tmp, e, show);
    }

    float miniArtRadius() { return Ui.dpf(one ? OneBar.COVER / 2f : 7f); }

    private void drawMiniRow(Canvas c, float show) {
        if (one) { bar().drawRow(c, mini, show, playK, taps); return; }
        float textLeft = miniArtX() + miniArtW(mini.height() - Ui.dpf(20)) + Ui.dpf(10);
        if (wideBar()) {
            drawWideHover(c, show);
            drawWideButtons(c, show);
            drawWideText(c, textLeft, show);
            drawWideProgress(c, textLeft, show);
        } else drawCompactRow(c, textLeft, show);
    }

    /** PC: a soft disc behind the button under the mouse. */
    private void drawWideHover(Canvas c, float show) {
        if (!Ui.desktopUi || hoverTouch == T_NONE) return;
        float hcx = -1f;
        if (hoverTouch == T_MINI_SHUF) hcx = tabletBtn(0);
        else if (hoverTouch == T_MINI_PREV) hcx = tabletBtn(1);
        else if (hoverTouch == T_MINI_PLAY) hcx = tabletBtn(2);
        else if (hoverTouch == T_MINI_NEXT) hcx = tabletBtn(3);
        else if (hoverTouch == T_MINI_REP) hcx = tabletBtn(4);
        else if (hoverTouch == T_MINI_QUEUE) hcx = tabletRBtn(Ui.desktopUi && rCount() >= 5 ? 3 : 0);
        else if (hoverTouch == T_MINI_LYR) hcx = tabletRBtn(Ui.desktopUi && rCount() >= 5 ? 4 : 1);
        else if (hoverTouch == T_MINI_DEVICE) hcx = tabletRBtn(2);
        else if (hoverTouch == T_MINI_VOLUME) hcx = tabletRBtn(1);
        else if (hoverTouch == T_MINI_MORE) hcx = tabletRBtn(Ui.desktopUi && rCount() >= 5 ? 0 : 2);
        if (hcx > 0f) {
            fill.setColor(Ui.alpha(Ui.dark ? 0xFFFFFFFF : 0xFF000000, show * 0.08f));
            c.drawCircle(hcx, mini.centerY(), Ui.dpf(17), fill);
        }
    }

    private void drawWideButtons(Canvas c, float show) {
        boolean e = Ui.eStyle;
        int textColor = Ui.alpha(Ui.text(), show), dim = Ui.alpha(Ui.text(), show * 0.55f);
        int on = Ui.alpha(e ? 0xFFFFFFFF : Ui.ACCENT, show);
        if (e) {
            if (Player.shuffle) ai().drawToggleChip(c, tabletBtn(0), mini.centerY(), Ui.dpf(34) * taps[B_SHUF].scale(), show);
            if (!"off".equals(Player.repeat)) ai().drawToggleChip(c, tabletBtn(4), mini.centerY(), Ui.dpf(34) * taps[B_REP].scale(), show);
            ai().drawPlayChip(c, tabletBtn(2), mini.centerY(), Ui.dpf(40) * taps[B_PLAY].scale(), playK, show);
        }
        transport(c, B_SHUF, tabletBtn(0), mini.centerY(), Ui.dpf(20), Player.shuffle ? on : dim, show);
        transport(c, B_PREV, tabletBtn(1), mini.centerY(), Ui.dpf(22), textColor, show);
        transport(c, B_PLAY, tabletBtn(2), mini.centerY(), Ui.dpf(22), e ? Ui.alpha(0xFFFFFFFF, show) : textColor, show);
        transport(c, B_NEXT, tabletBtn(3), mini.centerY(), Ui.dpf(22), textColor, show);
        transport(c, B_REP, tabletBtn(4), mini.centerY(), Ui.dpf(20), "off".equals(Player.repeat) ? dim : on, show);
        int rc = rCount();
        if (Ui.desktopUi && rc >= 5) {
            // PC-parity order from right: More (0), Volume (1), Device (2), Queue (3), Lyrics (4)
            Icons.draw(c, Icons.LYRICS, tabletRBtn(4), mini.centerY(), Ui.dpf(21), textColor);
            Icons.draw(c, Icons.LIST, tabletRBtn(3), mini.centerY(), Ui.dpf(21), textColor);
            Icons.draw(c, Icons.OUTPUT, tabletRBtn(2), mini.centerY(), Ui.dpf(21), textColor);
            Icons.draw(c, Icons.VOLUME, tabletRBtn(1), mini.centerY(), Ui.dpf(21), textColor);
            Icons.draw(c, Icons.MORE, tabletRBtn(0), mini.centerY(), Ui.dpf(21), textColor);
        } else {
            if (rc > 2) Icons.draw(c, Icons.MORE, tabletRBtn(2), mini.centerY(), Ui.dpf(22), textColor);
            if (rc > 1) Icons.draw(c, Icons.LYRICS, tabletRBtn(1), mini.centerY(), Ui.dpf(22), textColor);
            Icons.draw(c, Icons.LIST, tabletRBtn(0), mini.centerY(), Ui.dpf(22), textColor);
        }
    }

    private void drawWideText(Canvas c, float tx, float show) {
        // PC-like wide bottom bar: title + artist + compact elapsed/total time readout + hairline progress indicator
        float rightLimit = tabletRBtn(rCount() - 1) - Ui.dpf(26);
        float avail = rightLimit - tx;
        if (Player.track != null && avail >= Ui.dpf(24)) {
            int slide = c.save();
            c.clipRect(tx - Ui.dpf(2), mini.top, rightLimit, mini.bottom);
            c.translate(trackDir * Ui.dpf(26) * (1f - trackIn), 0);
            title.setColor(Ui.alpha(Ui.text(), show * Ui.clamp(trackIn, 0f, 1f)));
            String adLbl = Player.adStatusText(getContext());
            boolean showAd = !adLbl.isEmpty();
            sub.setColor(Ui.alpha(showAd ? 0xFFE69A00 : Ui.text2(), show));
            String timeStr = Player.track.duration > 0 ? (Ui.time(Player.position()) + " / " + Ui.time(Player.track.duration)) : "";
            float timeW = (!timeStr.isEmpty() && avail > Ui.dpf(180)) ? (sub.measureText(timeStr) + Ui.dpf(12)) : 0f;
            float textAvail = Math.max(Ui.dpf(24), avail - timeW);
            CharSequence t = TextUtils.ellipsize(Player.track.name, title, textAvail, TextUtils.TruncateAt.END);
            float srcW = showAd ? 0f : Ui.dpf(15);
            if (!showAd) {
                String pSrc = UnifiedPlaylist.sourceOf(Player.track);
                Icons.draw(c, UnifiedPlaylist.sourceIcon(pSrc), tx + Ui.dpf(5.5f), mini.centerY() + Ui.dpf(9.2f),
                        Ui.dpf(11.5f), Ui.alpha(UnifiedPlaylist.sourceColor(pSrc), show));
            }
            CharSequence s = TextUtils.ellipsize(showAd ? adLbl : Player.track.artist, sub, Math.max(Ui.dpf(16), textAvail - srcW), TextUtils.TruncateAt.END);
            c.drawText(t, 0, t.length(), tx, mini.centerY() - Ui.dpf(2.5f), title);
            c.drawText(s, 0, s.length(), tx + srcW, mini.centerY() + Ui.dpf(13.5f), sub);
            c.restoreToCount(slide);
            if (timeW > 0f) {
                sub.setColor(Ui.alpha(Ui.text2(), show * 0.82f));
                c.drawText(timeStr, rightLimit - sub.measureText(timeStr), mini.centerY() + Ui.dpf(4.5f), sub);
            }
        }
    }

    private void drawWideProgress(Canvas c, float tx, float show) {
        boolean e = Ui.eStyle;
        if (e && Player.track != null && Player.track.duration > 0) {
            AiBar.wavy(c, tx, mini.right - Ui.dpf(24), mini.bottom - Ui.dpf(5.5f),
                    Player.position() / (float) Player.track.duration, playK, Ui.dpf(2.6f),
                    GFx.colors(GFx.BLUE), Ui.alpha(Ui.text(), 0.16f), Energy.clock(), show);
        } else if (Player.track != null && Player.track.duration > 0) {
            // Desktop-style hairline playback progress bar nested cleanly along the bottom edge of the wide pill
            float frac = Ui.clamp(Player.position() / (float) Player.track.duration, 0f, 1f);
            float px0 = mini.left + mini.height() * 0.45f, px1 = mini.right - mini.height() * 0.45f;
            float py = mini.bottom - Ui.dpf(3.2f);
            fill.setColor(Ui.alpha(Ui.dark ? 0xFFFFFFFF : 0xFF000000, show * 0.12f));
            tmp.set(px0, py, px1, py + Ui.dpf(2.2f));
            c.drawRoundRect(tmp, Ui.dpf(1.1f), Ui.dpf(1.1f), fill);
            if (frac > 0.002f) {
                fill.setColor(Ui.alpha(Ui.ACCENT, show * 0.85f));
                tmp.set(px0, py, px0 + (px1 - px0) * frac, py + Ui.dpf(2.2f));
                c.drawRoundRect(tmp, Ui.dpf(1.1f), Ui.dpf(1.1f), fill);
            }
        }
    }

    private void drawCompactRow(Canvas c, float tx, float show) {
        boolean e = Ui.eStyle;
        float nextA = rail || tablet ? 1f : 1f - miniK();
        float btnW = Ui.dpf(40);
        float playCx = mini.right - Ui.dpf(14) - btnW * (0.5f + nextA);
        float nextCx = mini.right - Ui.dpf(14) - btnW * 0.5f;
        if (e) ai().drawPlayChip(c, playCx, mini.centerY(), Ui.dpf(36) * taps[B_PLAY].scale(), playK, show);
        transport(c, B_PLAY, playCx, mini.centerY(), Ui.dpf(e ? 20 : 22), Ui.alpha(e ? 0xFFFFFFFF : Ui.text(), show), show);
        if (nextA > 0.01f) transport(c, B_NEXT, nextCx, mini.centerY(), Ui.dpf(25), Ui.alpha(Ui.text(), show * nextA), show * nextA);
        float avail = playCx - btnW / 2f - tx - Ui.dpf(4);
        if (avail > Ui.dpf(20) && Player.track != null) drawCompactText(c, tx, avail, show);
        if (e && Player.track != null && Player.track.duration > 0 && avail > Ui.dpf(40)) {
            AiBar.wavy(c, tx, playCx - btnW / 2f - Ui.dpf(4), mini.bottom - Ui.dpf(5),
                    Player.position() / (float) Player.track.duration, playK, Ui.dpf(2.4f),
                    GFx.colors(GFx.BLUE), Ui.alpha(Ui.text(), 0.16f), Energy.clock(), show * (1f - miniK()));
        }
    }

    private void drawCompactText(Canvas c, float tx, float avail, float show) {
        int slide = c.save();
        c.clipRect(tx - Ui.dpf(2), mini.top, tx + avail, mini.bottom);
        c.translate(trackDir * Ui.dpf(26) * (1f - trackIn), 0);
        title.setColor(Ui.alpha(Ui.text(), show * Ui.clamp(trackIn, 0f, 1f)));
        String adLbl = Player.adStatusText(getContext());
        boolean showAd = !adLbl.isEmpty();
        sub.setColor(Ui.alpha(showAd ? 0xFFE69A00 : Ui.text2(), show));
        CharSequence t = TextUtils.ellipsize(Player.track.name, title, avail, TextUtils.TruncateAt.END);
        float srcW = showAd ? 0f : Ui.dpf(15);
        if (!showAd) {
            String pSrc = UnifiedPlaylist.sourceOf(Player.track);
            Icons.draw(c, UnifiedPlaylist.sourceIcon(pSrc), tx + Ui.dpf(5.5f), mini.centerY() + Ui.dpf(9.2f),
                    Ui.dpf(11.5f), Ui.alpha(UnifiedPlaylist.sourceColor(pSrc), show));
        }
        CharSequence s = TextUtils.ellipsize(showAd ? adLbl : Player.track.artist, sub, Math.max(Ui.dpf(16), avail - srcW), TextUtils.TruncateAt.END);
        c.drawText(t, 0, t.length(), tx, mini.centerY() - Ui.dpf(2.5f), title);
        c.drawText(s, 0, s.length(), tx + srcW, mini.centerY() + Ui.dpf(13.5f), sub);
        c.restoreToCount(slide);
    }

    // ---- touch ----
    /** Pulling the player up out of the music bar; the value is the distance (MOVE) or speed (END) upwards in px. */
    static final int PULL_START = 0, PULL_MOVE = 1, PULL_END = 2;
    private boolean pulling;

    @Override public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                return onTouchDown(x, y, e);
            }
            case MotionEvent.ACTION_MOVE: {
                return onTouchMove(e, x, y);
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                return onTouchUp(e, x, y);
            }
        }
        return touch != T_NONE;
    }

    private boolean onTouchDown(float x, float y, MotionEvent e) {
        touch = hit(x, y);
        if (touch == T_NONE) return false;
        downX = x; downY = y;
        touchX = x; touchY = y;
        dragging = false;
        if (touch == T_TAB || touch == T_SEARCH || touch == T_HOME_CIRCLE) barPress.to(1f);
        if (Ui.eStyle) energyPulse.gather();
        if (tapOf(touch) >= 0) taps[tapOf(touch)].down();
        if (one && touch == T_MINI_QUEUE) bar().queueTap.down();
        if (touch == T_SEARCH_KEY) { searchKey = bar().keyAt(pill, x, field.length() > 0); searchPress.to(1f); }
        if (vt != null) vt.recycle();
        vt = VelocityTracker.obtain();
        vt.addMovement(e);
        if (touch == T_TAB) {
            lift.to(1f);
            lensX.to(clampLens(axisOf(x, y)));
        } else if (touch == T_MINI) {
            miniPress.to(1f);
        } else if (touch == T_SEARCH) {
            searchPress.to(1f);
        }
        getParent().requestDisallowInterceptTouchEvent(true);
        return true;
    }

    private boolean onTouchMove(MotionEvent e, float x, float y) {
        if (vt != null) vt.addMovement(e);
        touchX = x; touchY = y;
        if (touch == T_TAB) {
            dragging |= Math.abs(axisOf(x, y) - axisOf(downX, downY)) > Ui.dpf(6);
            lensX.to(clampLens(axisOf(x, y)));
            if (vt != null) { vt.computeCurrentVelocity(1000); lensVel = rail ? vt.getYVelocity() : vt.getXVelocity(); }
            invalidate();
        } else if (touch == T_MINI_SEEK && Ui.desktopUi && Player.track != null && Player.track.duration > 0) {
            seekMiniAt(x);
        } else if (touch == T_MINI && !pulling && one && (bar().sideways() || Math.abs(x - downX) > Ui.dpf(8)
                && Math.abs(x - downX) > Math.abs(y - downY) && bar().onWords(downX))) {
            miniPress.to(0f);
            bar().pull(x - downX);
        } else if (touch == T_MINI && pulling) {
            listener.onMiniPull(PULL_MOVE, downY - y);
        } else if (touch == T_MINI && listener != null && downY - y > Ui.dpf(8) && downY - y > Math.abs(x - downX)
                && listener.onMiniPull(PULL_START, 0f)) {
            // A style: the player comes up under the finger instead of playing an opening animation
            miniPress.to(0f);
            pulling = true;
            downY = y;
        } else if (touch == T_MINI && downY - y > Ui.dpf(24)) {
            miniPress.to(0f);
            touch = T_NONE;
            if (listener != null) listener.onMini();
        } else if (touch == T_MINI && Math.hypot(x - downX, y - downY) > Ui.dpf(12)) {
            miniPress.to(0f);
        }
        return true;
    }

    private boolean onTouchUp(MotionEvent e, float x, float y) {
        boolean up = e.getActionMasked() == MotionEvent.ACTION_UP;
        int t = touch;
        touch = T_NONE;
        lensVel = 0;
        barPress.to(0f);
        if (Ui.eStyle) energyPulse.settle();
        int button = tapOf(t);
        if (button >= 0) {
            taps[button].release();
            if (up) {
                taps[button].fire();
                if (button == B_PREV || button == B_NEXT) trackDir = button == B_PREV ? -1 : 1;
                Ui.tick(this);
            }
        }
        finishTabTouch(t, up, x, y);
        if (vt != null) { vt.recycle(); vt = null; }
        invalidate();
        return true;
    }

    private void finishSearchKey(boolean up, float x) {
        searchPress.to(0f);
        boolean same = up && searchKey >= 0 && bar().keyAt(pill, x, field.length() > 0) == searchKey;
        if (!same || listener == null) return;
        if (searchKey == OneBar.BACK) listener.onExitSearch();
        else if (searchKey == OneBar.CLEAR) field.setText("");
        else listener.onVoiceSearch();
    }

    /** What was said, as if it had been typed. */
    void searchFor(String words) {
        field.setText(words);
        field.setSelection(field.length());
        if (listener != null) listener.onQuery(words, true);
    }

    private void finishTabTouch(int t, boolean up, float x, float y) {
        if (t == T_SEARCH_KEY) { finishSearchKey(up, x); return; }
        if (one && t == T_MINI && bar().sideways()) { trackDir = x < downX ? 1 : -1; bar().letGo(x - downX, up); return; }
        if (one && t == T_MINI_QUEUE) {
            bar().queueTap.release();
            if (up && listener != null) listener.onMiniAction(MINI_QUEUE, bar().buttonRect(mini, OneBar.QUEUE));
            return;
        }
        if (t == T_TAB) {
            finishTabSelection(up, x, y);
        } else if (t == T_MINI && pulling) {
            pulling = false;
            float vy = 0f;
            if (vt != null) { vt.computeCurrentVelocity(1000); vy = vt.getYVelocity(); }
            listener.onMiniPull(PULL_END, up ? -vy : 0f);
        } else if (t == T_MINI) {
            miniPress.to(0f);
            if (up && Math.hypot(x - downX, y - downY) < Ui.dpf(12) && listener != null) listener.onMini();
        } else if (t == T_MINI_PLAY && up) {
            Player.toggle();
        } else if (t == T_MINI_NEXT && up) {
            Player.next();
        } else if (t == T_MINI_PREV && up) {
            Player.prev();
        } else if (t == T_MINI_SHUF && up) {
            Player.toggleShuffle();
        } else if (t == T_MINI_REP && up) {
            Player.cycleRepeat();
        } else if ((t == T_MINI_MORE || t == T_MINI_LYR || t == T_MINI_QUEUE || t == T_MINI_DEVICE || t == T_MINI_VOLUME) && up && listener != null) {
            int rc = rCount();
            sendMiniAction(rc, t);
        } else if (t == T_MINI_SEEK && up && Ui.desktopUi) {
            seekMiniAt(x);
        } else if (t == T_SIDE && up && listener != null) {
            listener.onSidebar();
        } else if (t == T_REMOTE_CD && up && listener != null && remoteCdPeer != null) {
            try { performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP); } catch (Throwable ignored) {}
            listener.onPullRemoteOverride(remoteCdPeer);
        } else if (t == T_SEARCH) {
            searchPress.to(0f);
            if (up && !inSearch() && listener != null) listener.onSearch();
        } else if (t == T_HOME_CIRCLE && up) {
            if (inSearch()) { if (listener != null) listener.onExitSearch(); }
            else { setCollapsed(false); if (listener != null) listener.onTab(selected, false); }
        }
    }

    private void sendMiniAction(int rc, int t) {
        int i;
        int action;
        if (Ui.desktopUi && rc >= 5) {
            i = t == T_MINI_MORE ? 0 : (t == T_MINI_VOLUME ? 1 : (t == T_MINI_DEVICE ? 2 : (t == T_MINI_QUEUE ? 3 : 4)));
        } else {
            i = t == T_MINI_QUEUE ? 0 : t == T_MINI_LYR ? 1 : 2;
        }
        action = t == T_MINI_MORE ? MINI_MORE
                : (t == T_MINI_LYR ? MINI_LYRICS
                : (t == T_MINI_DEVICE ? MINI_DEVICE
                : (t == T_MINI_VOLUME ? MINI_VOLUME : MINI_QUEUE)));
        float cx = tabletRBtn(i);
        listener.onMiniAction(action,
                new RectF(cx - Ui.dpf(22), mini.top, cx + Ui.dpf(22), mini.bottom));
    }

    private void finishTabSelection(boolean up, float x, float y) {
        int target = up ? slotAt(dragging ? lensX.value : axisOf(x, y)) : selected;
        boolean re = target == selected;
        selected = target;
        lensX.to(slotCenter(target));
        postDelayed(() -> lift.to(0f), dragging ? 60 : 200);
        if (up && listener != null) listener.onTab(target, re);
    }

    private float clampLens(float x) {
        float half = slotW() * 0.5f;
        return Ui.clamp(x, axisStart() + half - Ui.dpf(6), axisStart() + axisLen() - half + Ui.dpf(6));
    }

    private int hit(float x, float y) {
        float slop = Ui.dpf(4);
        if (remoteCdShow > 0.5f && !miniHidden && remoteCdPeer != null
                && x >= cdRect.left - slop && x <= cdRect.right + slop && y >= cdRect.top - slop && y <= cdRect.bottom + slop) {
            return T_REMOTE_CD;
        }
        if (miniShow > 0.5f && remoteCdShow <= 0.5f && !miniHidden && x >= mini.left - slop && x <= mini.right + slop && y >= mini.top - slop && y <= mini.bottom + slop) {
            if (one) {
                int b = bar().buttonAt(mini, x);
                return b == OneBar.PREV ? T_MINI_PREV : b == OneBar.PLAY ? T_MINI_PLAY : b == OneBar.NEXT ? T_MINI_NEXT : b == OneBar.QUEUE ? T_MINI_QUEUE : T_MINI;
            }
            if (wideBar()) {
                return hitWideBar(y, x);
            }
            float btnW = Ui.dpf(40);
            float nextA = rail ? 1f : 1f - miniK();
            float nextL = mini.right - Ui.dpf(14) - btnW;
            float playL = mini.right - Ui.dpf(14) - btnW * (1f + nextA);
            if (nextA > 0.5f && x >= nextL) return T_MINI_NEXT;
            if (x >= playL && x < playL + btnW) return T_MINI_PLAY;
            return T_MINI;
        }
        // tablet with the sidebar open: the top pill is hidden, so it takes no touches
        if (Ui.desktopUi || pill.isEmpty()) return T_NONE;
        if (one) return inSearch() && pill.contains(x, y) && bar().keyAt(pill, x, field.length() > 0) >= 0 ? T_SEARCH_KEY : T_NONE;
        if (tablet && sideP > 0.5f) return T_NONE;
        if (tablet && !inSearch() && y >= pill.top - slop && y <= pill.bottom + slop && x >= pill.left && x < pill.left + lead() + Ui.dpf(6))
            return T_SIDE;
        if (!circle.isEmpty() && circle.contains(x, y) && !inSearch()) return T_SEARCH;
        if (!circle.isEmpty() && inSearch() && circle.contains(x, y)) return T_NONE;
        if (pill.contains(x, y) || (y >= pill.top - slop && y <= pill.bottom + slop && x >= pill.left && x <= pill.right)) {
            return (rail ? search : Math.max(pillK(), search)) > 0.5f ? T_HOME_CIRCLE : T_TAB;
        }
        return T_NONE;
    }

    private int hitWideBar(float y, float x) {
        if (Ui.desktopUi && y >= mini.bottom - Ui.dpf(10) && Player.track != null && Player.track.duration > 0) {
            float px0 = mini.left + mini.height() * 0.45f, px1 = mini.right - mini.height() * 0.45f;
            if (x >= px0 && x <= px1) return T_MINI_SEEK;
        }
        int[] kinds = {T_MINI_SHUF, T_MINI_PREV, T_MINI_PLAY, T_MINI_NEXT, T_MINI_REP};
        for (int i = 0; i < 5; i++) if (Math.abs(x - tabletBtn(i)) < Ui.dpf(22)) return kinds[i];
        int rc = rCount();
        if (Ui.desktopUi && rc >= 5) {
            int[] right5 = {T_MINI_MORE, T_MINI_VOLUME, T_MINI_DEVICE, T_MINI_QUEUE, T_MINI_LYR};
            for (int i = 0; i < 5; i++) if (Math.abs(x - tabletRBtn(i)) < Ui.dpf(22)) return right5[i];
        } else {
            int[] right = {T_MINI_QUEUE, T_MINI_LYR, T_MINI_MORE};
            for (int i = 0; i < rc; i++) if (Math.abs(x - tabletRBtn(i)) < Ui.dpf(22)) return right[i];
        }
        return T_MINI;
    }

    private void seekMiniAt(float x) {
        if (Player.track == null || Player.track.duration <= 0) return;
        float px0 = mini.left + mini.height() * 0.45f;
        float px1 = mini.right - mini.height() * 0.45f;
        if (px1 <= px0) return;
        float frac = Ui.clamp((x - px0) / (px1 - px0), 0f, 1f);
        long target = (long) (Player.track.duration * frac);
        Player.seek(target);
        if (listener != null) listener.onMiniSeek(target);
        invalidate();
    }

    @Override public boolean onHoverEvent(MotionEvent e) {
        if (!Ui.desktopUi) return super.onHoverEvent(e);
        int act = e.getActionMasked();
        if (act == MotionEvent.ACTION_HOVER_EXIT) {
            if (hoverTouch != T_NONE) { hoverTouch = T_NONE; invalidate(); }
            return false;
        }
        hoverX = e.getX(); hoverY = e.getY();
        int next = hit(hoverX, hoverY);
        if (next != hoverTouch) { hoverTouch = next; invalidate(); }
        return next != T_NONE;
    }

    @Override public boolean onGenericMotionEvent(MotionEvent e) {
        if (Ui.desktopUi && e.getActionMasked() == MotionEvent.ACTION_SCROLL) {
            float vscroll = e.getAxisValue(MotionEvent.AXIS_VSCROLL);
            if (vscroll != 0f && hit(e.getX(), e.getY()) == T_MINI_VOLUME) {
                android.media.AudioManager am = (android.media.AudioManager) getContext().getSystemService(Context.AUDIO_SERVICE);
                if (am != null) {
                    am.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC,
                            vscroll > 0 ? android.media.AudioManager.ADJUST_RAISE : android.media.AudioManager.ADJUST_LOWER,
                            0);
                }
                return true;
            }
        }
        return super.onGenericMotionEvent(e);
    }

    @Override protected void onDetachedFromWindow() {
        Energy.Driver.I.remove(this);
        super.onDetachedFromWindow();
        spinCd(false);
        Player.listeners.remove(playerListener);
    }

    RectF miniRect() { layoutGeometry(); return new RectF(mini); }
    // B1A2: the collapsed bar's cover shows the same loading ring as the player while a song is being fetched
    private final Paint spinP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF spinR = new RectF();
    private float spinK;
    private void drawMiniSpinner(Canvas c, RectF r, boolean e, float show) {
        boolean on = Player.track != null && Player.loading();
        spinK = Ui.clamp(spinK + (on ? 0.14f : -0.14f), 0f, 1f);
        if (spinK <= 0.001f || show <= 0.01f) return;
        float a = spinK * show;
        spinP.setStyle(Paint.Style.FILL);
        spinP.setColor(Ui.alpha(0xFF000000, 0.38f * a));
        if (e) c.drawPath(ai().coverShape(r, playK), spinP);
        else c.drawRoundRect(r, miniArtRadius(), miniArtRadius(), spinP);
        float sz = Math.min(r.width(), r.height()) * 0.5f;
        spinR.set(r.centerX() - sz / 2f, r.centerY() - sz / 2f, r.centerX() + sz / 2f, r.centerY() + sz / 2f);
        spinP.setStyle(Paint.Style.STROKE);
        spinP.setStrokeCap(Paint.Cap.ROUND);
        spinP.setStrokeWidth(Math.max(Ui.dpf(2.2f), sz * 0.11f));
        spinP.setColor(Ui.alpha(0xFFFFFFFF, 0.25f * a));
        c.drawOval(spinR, spinP);
        long t = SystemClock.uptimeMillis();
        float start = (t % 900) / 900f * 360f;
        float sweep = 40 + 200 * (float) Math.abs(Math.sin(t / 600.0));
        spinP.setColor(Ui.alpha(0xFFFFFFFF, 0.95f * a));
        c.drawArc(spinR, start, sweep, false, spinP);
        postInvalidateOnAnimation();
    }

    RectF miniArtRect() {
        RectF m = miniRect();
        float s = m.height() - Ui.dpf(20);
        float ax = miniArtX(), ay = m.centerY() - s / 2f;
        return new RectF(ax, ay, ax + miniArtW(s), ay + s);
    }

    /** A style: the player has picked the bar up (it grows out of it and lands on it again); its place still takes touches. */
    boolean miniCarried;
    void setMiniCarried(boolean carried) {
        if (miniCarried == carried) return;
        miniCarried = carried;
        carriedCard.setEmpty();
        if (!carried) invalidateGlassCaches();
        invalidate();
    }

    void setMiniHidden(boolean hidden) {
        if (miniHidden == hidden) return;
        miniHidden = hidden;
        if (!hidden) invalidateGlassCaches();
        if (!hidden && Ui.eStyle && isAttachedToWindow()) Energy.Driver.I.add(this);
        syncCdDiscView();
        invalidate();
    }

    void invalidateGlassCaches() {
        miniGlass.invalidateCache();
        barGlass.invalidateCache();
        lensGlass.invalidateCache();
        cdGlass.invalidateCache();
        if (backdrop != null && (!backdrop.recorded || !backdrop.node.hasDisplayList())) {
            backdrop.invalidate();
        }
    }

    @Override protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (changedView == this) {
            if (visibility == VISIBLE) {
                invalidateGlassCaches();
                invalidate();
            }
            syncCdDiscView();
        }
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        syncCdDiscView();
        if (visibility == VISIBLE && Ui.eStyle && isAttachedToWindow()) Energy.Driver.I.add(this);
    }

    /** Under the open player the folded pill is hidden and nothing on the bar moves. */
    @Override public boolean quiet() { return miniHidden && touch == T_NONE; }

    boolean miniHidden;
}
