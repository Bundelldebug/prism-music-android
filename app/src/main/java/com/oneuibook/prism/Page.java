package com.oneuibook.prism;

import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** A scrolling screen with an optional large title that collapses into the fixed header. */
abstract class Page extends FrameLayout {
    final MainActivity main;
    final Scroll scroll;
    final LinearLayout content;
    TextView bigTitle;
    String title;
    int[] headerIcons = {Icons.QUEUE, Icons.PROFILE};
    boolean back;
    boolean grouped;
    boolean dirty;
    /** Background of this page when it has its own colour (an album's), else 0 = the app's. */
    int stage;
    /** Album / playlist screens: the shared header and song list. */
    DetailPanel detail;
    /** The long song list on this page, told about scrolling. */
    RowWindow window;
    private boolean started;
    Runnable onPullRefresh;
    private PullSpinner pullSpinner;
    /** B1A1: iOS-style rubber band at both ends (BitChord's IosOverscroll), also carries pull-to-refresh. */
    private final Ui.Spring band = new Ui.Spring(247f, 1f, 0.5f);
    private boolean refreshing;

    private static final float RUBBER = 0.55f;
    private static final float MAX_FLING_V = 10000f;

    /** Apple's rubber band: follows the finger at 0.55× and stiffens towards the viewport size. */
    private static float rubber(float d, float dim) {
        if (dim <= 0) return 0f;
        float s = Math.signum(d), x = Math.abs(d);
        return s * (1f - 1f / (x * RUBBER / dim + 1f)) * dim;
    }

    private void applyBand(float y) {
        content.setTranslationY(y);
        if (onPullRefresh != null) {
            ensurePullSpinner();
            float frac = Ui.clamp(y / Ui.dpf(64), 0f, 1f);
            pullSpinner.setPull(refreshing ? 1f : frac, refreshing);
            pullSpinner.setTranslationY(Math.max(0f, y) * 0.5f - Ui.dpf(18) * (1f - frac));
        }
    }

    final class Scroll extends ScrollView {
        private float downY, lastY;
        private float over;          // finger distance past the edge (+ top, - bottom)
        private float shift;         // part of the finger's travel the scroll view never sees (spent on the band)
        private boolean dragging;
        private long lastScrollNs;
        private float flingV;
        private final int slop;

        Scroll() {
            super(Page.this.getContext());
            setVerticalScrollBarEnabled(false);
            setOverScrollMode(OVER_SCROLL_NEVER);
            setClipToPadding(false);
            slop = android.view.ViewConfiguration.get(getContext()).getScaledTouchSlop();
            band.onUpdate = () -> applyBand(band.value);
        }

        private int maxScroll() {
            View c = getChildCount() == 0 ? null : getChildAt(0);
            return c == null ? 0 : Math.max(0, c.getHeight() + getPaddingTop() + getPaddingBottom() - getHeight());
        }

        @Override protected void onScrollChanged(int l, int t, int ol, int ot) {
            super.onScrollChanged(l, t, ol, ot);
            if (Ui.eStyle) Page.this.invalidate();
            main.onPageScroll(Page.this, t, t - ot);
            if (window != null) window.sync();
            Page.this.onScrolled(t);
            // a fling that runs into an end keeps its speed in the band (spring with that start velocity)
            long now = System.nanoTime();
            if (lastScrollNs != 0) {
                float dt = (now - lastScrollNs) / 1e9f;
                if (dt > 0 && dt < 0.1f) flingV = (t - ot) / dt;
            }
            lastScrollNs = now;
            if (!dragging && ot != t && (t <= 0 || t >= maxScroll()) && Math.abs(flingV) > 600f && !refreshing) {
                float v = Ui.clamp(-flingV, -MAX_FLING_V, MAX_FLING_V);   // scrolling up (t falls) pushes content down
                band.stiffness = Math.abs(v) > 5000f ? 130f : 247f;
                band.value = content.getTranslationY();
                band.velocity = v * 0.5f;
                band.to(0f);
                flingV = 0f;
            }
        }

        @Override public boolean dispatchTouchEvent(android.view.MotionEvent ev) {
            int act = ev.getActionMasked();
            float y = ev.getRawY();
            if (act == android.view.MotionEvent.ACTION_DOWN) {
                trackPullStart(y);
            } else if (act == android.view.MotionEvent.ACTION_MOVE) {
                trackPull(y);
            } else if (act == android.view.MotionEvent.ACTION_UP || act == android.view.MotionEvent.ACTION_CANCEL) {
                endPull(act);
            }
            if (shift != 0f) {
                return springBack(ev, act);
            }
            return super.dispatchTouchEvent(ev);
        }

        private void trackPull(float y) {
            float d = y - lastY;   // + finger going down
            lastY = y;
            if (!dragging && Math.abs(y - downY) > slop) dragging = true;
            if (dragging && !refreshing) {
                int sy = getScrollY(), max = maxScroll();
                boolean atTop = sy <= 0, atBottom = sy >= max;
                float before = over;
                if (over > 0f || (atTop && d > 0f && over >= 0f)) over = Math.max(0f, over + d);
                else if (over < 0f || (atBottom && d < 0f && over <= 0f)) over = Math.min(0f, over + d);
                float spent = over - before;
                if (spent != 0f || over != 0f) {
                    shift += (over != 0f) ? d : spent;
                    applyBand(rubber(over, getHeight()));
                }
            }
        }

        private void endPull(int act) {
            boolean wasOver = over != 0f;
            float shown = content.getTranslationY();
            over = 0f;
            dragging = false;
            if (wasOver) {
                band.stiffness = 247f;
                band.value = shown;
                band.velocity = 0f;
                if (onPullRefresh != null && act == android.view.MotionEvent.ACTION_UP && shown >= Ui.dpf(64) && !refreshing) {
                    refreshing = true;
                    band.to(Ui.dpf(56));
                    onPullRefresh.run();
                    postDelayed(() -> { refreshing = false; band.stiffness = 247f; band.to(0f); }, 900);
                } else {
                    band.to(refreshing ? Ui.dpf(56) : 0f);
                }
            }
        }

        private void trackPullStart(float y) {
            downY = lastY = y;
            shift = 0f;
            dragging = false;
            flingV = 0f;
            // catching the band mid-spring keeps it where it is
            if (band.running || content.getTranslationY() != 0f) {
                band.snap(content.getTranslationY());
                over = inverse(content.getTranslationY());
            } else over = 0f;
        }

        private boolean springBack(android.view.MotionEvent ev, int act) {
            // the scroll view sees the finger without the part the band used
            android.view.MotionEvent e = android.view.MotionEvent.obtain(ev);
            e.offsetLocation(0f, -shift);
            boolean r = super.dispatchTouchEvent(e);
            e.recycle();
            if (act == android.view.MotionEvent.ACTION_UP || act == android.view.MotionEvent.ACTION_CANCEL) shift = 0f;
            return r;
        }

        private float inverse(float shown) {
            float dim = getHeight();
            float x = Math.min(Math.abs(shown), dim * 0.98f);
            if (dim <= 0 || x <= 0) return 0f;
            // shown = (1 - 1/(o*c/dim+1)) * dim  →  o = dim/c * (1/(1 - shown/dim) - 1)
            return Math.signum(shown) * dim / RUBBER * (1f / (1f - x / dim) - 1f);
        }
    }

    /** Plain round loading indicator for pull-to-refresh: arc grows with the pull, spins while refreshing. */
    private static final class PullSpinner extends View {
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF r = new android.graphics.RectF();
        private float pull;
        private boolean spin;

        PullSpinner(android.content.Context c) {
            super(c);
            p.setStyle(android.graphics.Paint.Style.STROKE);
            p.setStrokeCap(android.graphics.Paint.Cap.ROUND);
        }

        void setPull(float f, boolean spinning) {
            pull = f;
            spin = spinning;
            setAlpha(Ui.clamp(f * 1.4f, 0f, 1f));
            setScaleX(0.6f + 0.4f * f);
            setScaleY(0.6f + 0.4f * f);
            setRotation(spinning ? getRotation() : f * 270f);
            invalidate();
        }

        @Override protected void onDraw(android.graphics.Canvas c) {
            if (pull <= 0.01f) return;
            float s = Ui.dpf(22);
            r.set(getWidth() / 2f - s / 2, getHeight() / 2f - s / 2, getWidth() / 2f + s / 2, getHeight() / 2f + s / 2);
            p.setStrokeWidth(Ui.dpf(2.6f));
            p.setColor(Ui.ACCENT);
            if (spin) {
                long t = android.os.SystemClock.uptimeMillis();
                if (Ui.eStyle) {
                    AiStyle.loader(c, getWidth() / 2f, getHeight() / 2f, Ui.dpf(17), (t % 100000) / 1000f);
                } else {
                    c.drawArc(r, (t % 900) / 900f * 360f, 40 + 200 * (float) Math.abs(Math.sin(t / 600.0)), false, p);
                }
                postInvalidateOnAnimation();
            } else {
                c.drawArc(r, -90f, 300f * pull, false, p);
            }
        }
    }

    private void ensurePullSpinner() {
        if (pullSpinner != null) return;
        pullSpinner = new PullSpinner(getContext());
        pullSpinner.setAlpha(0f);
        LayoutParams lp = new LayoutParams(Ui.dp(40), Ui.dp(40), android.view.Gravity.TOP | android.view.Gravity.CENTER_HORIZONTAL);
        lp.topMargin = Ui.statusInset + Ui.dp(52);
        addView(pullSpinner, lp);
    }

    Page(MainActivity m, String title, boolean largeTitle) {
        super(m);
        main = m;
        this.title = title;
        scroll = new Scroll();
        content = new LinearLayout(m);
        content.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(content, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        addView(scroll, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        applyInsets();
        if (largeTitle) addBigTitle();
    }

    void applyInsets() {
        int topSafe = Math.max(Ui.statusInset, Ui.captionInset);
        int top = Ui.oneChrome() ? topSafe + Ui.dp(!back && !(this instanceof Pages.SearchPage) ? One.rootRoom() : One.BAR_DOWN + One.BAR + 4)
                : Ui.desktopUi ? (topSafe + Ui.dp(62)) : (topSafe + Ui.dp(largeTop() ? 64 : 60));
        content.setPadding(0, top, main.sideInset(), main.bottomPadding());
    }

    boolean largeTop() { return true; }

    private final android.graphics.Paint scrim = new android.graphics.Paint();
    private int scrimKey;

    /** E style: content fades into the stage before it reaches the status bar and the small header title. */
    @Override protected void dispatchDraw(android.graphics.Canvas c) {
        super.dispatchDraw(c);
        if (!Ui.eStyle) return;
        float a = blurProgress();
        if (a <= 0.01f) return;
        float h = Ui.statusInset + Ui.dpf(84);
        int bg = grouped ? Ui.groupedBg() : Ui.bg();
        int key = 31 * (int) h + bg;
        if (key != scrimKey) {
            scrimKey = key;
            scrim.setShader(new android.graphics.LinearGradient(0, 0, 0, h,
                    new int[]{bg, Ui.alpha(bg, 0.98f), bg & 0x00FFFFFF}, new float[]{0f, 0.70f, 1f},
                    android.graphics.Shader.TileMode.CLAMP));
        }
        scrim.setAlpha(Math.round(255 * Math.min(1f, a)));
        c.drawRect(0, 0, getWidth(), h, scrim);
    }

    /** Root pages on a wide foldable's unfolded screen or GoogleBook desktop UI: small title in top bar instead of large one. */
    boolean compactRoot() { return Ui.desktopUi || (!back && Dock.wideRailFor(Ui.screenW, Ui.screenH)); }

    /** G style: an opened page's name stands small beside the way back (the other styles' long lists keep a large one). */
    private boolean smallTitle() { return Ui.gStyle && back && (Ui.one() || !(this instanceof Pages.LocalListPage)); }

    void addBigTitle() {
        // G style sub-pages (except long-title detail lists like LocalListPage) show their title cleanly in the top bar
        boolean gRoot = Ui.gStyle && !back;
        // wide foldable unfolded (Apple Music-like): root pages keep their title small at the top
        boolean gSubClean = Ui.one() || smallTitle() || compactRoot() || (Ui.oneChrome() && !back);
        bigTitle = Ui.text(getContext(), title, gRoot ? 34 : 36, Ui.bold, Ui.text());
        bigTitle.setLetterSpacing(Ui.gStyle ? -0.02f : -0.01f);
        if (gSubClean) {
            // keep bigTitle non-null for scroll helpers, collapsed invisibly so content starts right under "< Title"
            bigTitle.setVisibility(GONE);
            content.addView(bigTitle, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0));
            return;
        }
        // long names (album titles…) shrink and wrap instead of being cut off: up to 3 lines, 36sp down to 24sp
        int avail = Ui.screenW - main.sideInset() - main.contentInsetPx() - Ui.dp(Ui.gStyle ? 44 : 34);
        float size = Math.min(gRoot ? 34f : 36f, fitTitleSize(title, avail));
        bigTitle.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, size);
        bigTitle.setSingleLine(false);
        bigTitle.setMaxLines(3);
        bigTitle.setLineSpacing(0, 1.05f);
        if (gRoot) {
            boolean wideScreen = main.sideInset() > 0 || main.tabletUi();
            // One UI 8.5/9.x Expanding App Bar: comfortable breathing room in G style
            bigTitle.setGravity(wideScreen ? android.view.Gravity.START : android.view.Gravity.CENTER);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            int topM = Ui.dp(wideScreen ? 14 : (Ui.cover() ? 20 : 34));
            int botM = Ui.dp(wideScreen ? 10 : (Ui.cover() ? 14 : 20));
            lp.setMargins(Ui.dp(24), topM, Ui.dp(24), botM);
            content.addView(bigTitle, lp);
            return;
        }
        boolean oneLine = lines(title, avail, size) <= 1;
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                oneLine ? Ui.dp(50) : ViewGroup.LayoutParams.WRAP_CONTENT);
        // short 16:10 cover screens: tighter title spacing so more content fits
        lp.setMargins(Ui.dp(Ui.gStyle ? 24 : 18), Ui.dp(Ui.cover() ? 4 : 14), Ui.dp(Ui.gStyle ? 20 : 16), Ui.dp(Ui.cover() ? 0 : 6));
        content.addView(bigTitle, lp);
    }

    /** How many lines {@code s} takes at {@code sp} in {@code width} px with the big-title font. */
    private static int lines(String s, int width, float sp) {
        if (s == null || s.isEmpty() || width <= 0) return 1;
        android.text.TextPaint p = new android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        p.setTypeface(Ui.bold);
        p.setTextSize(Ui.sp(sp));
        p.setLetterSpacing(-0.01f);
        return android.text.StaticLayout.Builder.obtain(s, 0, s.length(), p, width).build().getLineCount();
    }

    /** Largest size (36 → 24sp) at which the title fits in one line, else in two, else three lines at 24sp. */
    static float fitTitleSize(String s, int width) {
        for (int maxLines = 1; maxLines <= 2; maxLines++)
            for (float sp = 36f; sp >= 26f; sp -= 2f) if (lines(s, width, sp) <= maxLines) return sp;
        return 24f;
    }

    void setGrouped(boolean g) {
        grouped = g;
        setBackgroundColor(g ? Ui.groupedBg() : Ui.bg());
    }

    void setStage(int color) {
        stage = color;
        setBackgroundColor(color);
        main.onPageStage(this);
    }

    boolean isStarted() { return started; }

    /** Called when the page becomes visible; builds content once or lazily rebuilds if marked dirty. */
    void show() {
        if (dirty && started) {
            dirty = false;
            rebuild();
            return;
        }
        if (!started) {
            dirty = false;
            started = true;
            if (back && Ui.oneChrome()) applyInsets();   // it was made before it was known to be an opened page
            if (smallTitle() && bigTitle != null && bigTitle.getVisibility() == VISIBLE) {
                bigTitle.setVisibility(GONE);
                bigTitle.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0));
            }
            if (getBackground() == null) setBackgroundColor(grouped ? Ui.groupedBg() : Ui.bg());
            build();
        }
    }

    void markDirty() { dirty = true; }

    /** Where {@link #slot()} puts new blocks (a side column in two-pane layouts); null = the page itself. */
    LinearLayout slotHost;

    void rebuild() {
        dirty = false;
        started = false;
        slotHost = null;
        window = null;
        content.removeAllViews();
        if (bigTitle != null) addBigTitle();
        show();
    }

    abstract void build();

    void onScrolled(int y) {}

    /** An artist page: its photo starts at the top edge of the screen, under the status bar and the header. */
    boolean heroTop() { return false; }

    /** 0 → large title fully visible, 1 → small header title shown. */
    float titleProgress() {
        int y = scroll.getScrollY();
        // G style: an opened page's name goes as its list does, and only the two floating buttons stay
        if (Ui.oneChrome() && !heroTop()) {
            boolean said = detail != null || (bigTitle != null && bigTitle.getVisibility() == VISIBLE);
            return said ? 0f : One.nameSeen(y / (float) Ui.dp(20));
        }
        if (detail != null) return detail.titleProgress(y);
        // the photo carries the artist's name itself: the small one comes when that has scrolled away
        if (heroTop()) return Ui.clamp((y - Ui.dp(140)) / (float) Ui.dp(24), 0f, 1f);
        if (smallTitle()) return 1f;
        if (compactRoot()) return 1f;
        if (bigTitle == null) return Ui.clamp((y - Ui.dp(140)) / (float) Ui.dp(24), 0f, 1f);
        float start = bigTitle.getTop() - Ui.statusInset - Ui.dp(Ui.gStyle ? 24 : 40);
        return Ui.clamp((y - start) / (float) Ui.dp(22), 0f, 1f);
    }

    float blurProgress() { return Ui.clamp(scroll.getScrollY() / (float) Ui.dp(20), 0f, 1f); }

    void scrollToTop() { scroll.smoothScrollTo(0, 0); }

    /** Adds a lazily-filled block so async sections keep their order. */
    LinearLayout slot() {
        LinearLayout s = new LinearLayout(getContext());
        s.setOrientation(LinearLayout.VERTICAL);
        (slotHost != null ? slotHost : content).addView(s,
                new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return s;
    }
}
