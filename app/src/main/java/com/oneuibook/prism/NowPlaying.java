package com.oneuibook.prism;

import android.animation.ValueAnimator;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Build;
import android.os.SystemClock;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Full-screen player. Opens with a container transform out of the glass mini player (the frosted card
 * grows, the artwork flies to its slot, the artwork-coloured mesh gradient fades in) and closes the same
 * way, including from an interactive swipe-down.
 */
final class NowPlaying extends FrameLayout {
    private final MainActivity main;
    private final Dock dock;

    // live geometry (root coordinates)
    private final RectF rect = new RectF(), art = new RectF(), miniR = new RectF(), miniArt = new RectF();
    private final RectF full = new RectF(), tmp = new RectF();
    float openP;          // 0 = collapsed into mini, 1 = fully open
    private float dragY;
    private float mode;   // 0 = artwork layout, 1 = panel (lyrics/queue) layout
    private int panel;    // 0 none, 1 lyrics, 2 queue
    private ValueAnimator openAnim, modeAnim, dragAnim;
    private final Ui.Spring artScale = new Ui.Spring(260f, 0.62f, 0.001f);
    /**
     * A style: the player is a sheet sliding over the app, and this one spring moves it however it was started (tap,
     * pull, flick, back). It takes over at the speed the finger or the previous move left it with, so there is no
     * moment where one animation ends and another begins.
     */
    private final Ui.Spring sheet = new Ui.Spring(195f, 1f, 0.0003f);
    /** Speed (screens / s, up = +) the finger let go with; used by the next {@link #animateOpen}. */
    private float flingV;
    private float grabP;
    /** 0 = square cover, 1 = a video's 16:9 picture. */
    private float wideK, wideTo;
    private ValueAnimator wideAnim;

    /** A and G: the player is a sheet that grows out of the music bar; the Android style keeps its own motion. */
    boolean fluid() { return !Ui.eStyle; }

    // layout slots (full-screen coordinates)
    private final RectF artBig = new RectF(), artSmall = new RectF(), panelRect = new RectF();
    private float titleBigY, titleSmallY, ctrlY, seekY, timesY, bottomY;

    private final Glass.Surface glass = new Glass.Surface();
    private final Paint artPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clip = new Path();
    private final Matrix artM = new Matrix();
    private Bitmap artBmp;
    private String artUrl;
    private int[] pal = Img.palette(null), palFrom = Img.palette(null);
    private float palMix = 1f;
    private boolean lightArt;

    // children
    private final Content content;
    private final View handle;
    private TextView title, artist, elapsed, remain, chipText;
    private final GlassChip chip;
    private GlassChip actionPill;
    private AudioBadge audioBadge;
    /** The song's own format under the middle of the seek bar; the output chip (or the badge) sits below it. */
    private TextView formatLine;
    private float underY;
    private int hiResTier;
    private float masterBgP;
    private ValueAnimator masterBgAnim;
    private boolean aodFrozen;
    private long aodFrozenMs;
    private float aodHideControls;
    private Icons.IconView chipIcon, sourceBadge;
    private Icons.IconView star, more, aodBtn, prev, play, next, lyricsBtn, shuffleBtn, repeatBtn, queueBtn;
    private Icons.IconView desktopCloseBtn;
    private Seek seek;
    private Icons.IconView outBtn;
    /** B1B7: like · output · more stacked in a second pill at the top of the safe column. */
    private GlassChip topPill;
    private boolean railLocal;
    private final VolumeBar vol;
    /** Player style setting: false = A style (glass, default), true = G style (flat card look). */
    private boolean oneui;
    private final FrameLayout panelHost;
    private LinearLayout lyricsPage;
    private TextView lyricsEditChip, lyricsTplChip, lyricsOffChip, lyricsMinusChip, lyricsPlusChip;
    private LyricsView lyrics;
    /** B1A1: the one-line current lyric under the title (source label + picker while the lyrics pane is open). */
    private LyricStrip strip;
    private float stripY;
    /** B1A1: lyrics pane immersion — 0 = controls shown, 1 = controls slid away and the lyrics take the screen. */
    private float immK;
    private boolean immOn;
    private ValueAnimator immAnim;
    private long lyricActiveMs;
    /** Pane that was open when the player was folded away; it comes back open (B1A1). */
    private int rememberedPanel = -1;
    private DiscButton romanBtn, transBtn, srcBtn;
    private boolean fullscreenCover;
    private final Paint fsMaskPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private LinearGradient fsMaskGrad, fsSideGrad, fsTopGrad;
    private float fsSideStart, fsSideEnd, fsTopStart, fsTopEnd;
    private int fsTopColor;
    private float fsMaskH = -1f, fsMaskTop = -1f, fsMaskMode = -1f;
    private final int[] fsMaskColors = new int[13];
    private final float[] fsMaskStops = new float[13];
    private final TextPaint fsHintPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private LyricsTranslate.OnDemand odRoman, odTrans;
    private String odKey;
    private ScrollView queueScroll;
    private View queuePlayingRow;
    private View undoPill;
    /** B1E4: songs being chosen in the queue; null while none are. */
    private QueuePicks queuePicks;
    private PickBar queuePickBar;
    private boolean showPlayingRow;   // the next layout of the queue brings the playing song into view
    private LinearLayout queueList;

    // ---- G style: its own places, background colours and moving glyphs (see OnePlaces, OneStage, OneMotion) ----
    private final OnePlaces onePlaces = new OnePlaces(), oneClosed = new OnePlaces(), oneOpen = new OnePlaces();
    private final OnePlaces.Window oneWindow = new OnePlaces.Window();
    private final OneStage stage = new OneStage();
    private int oText = OneStage.TEXT_LIGHT, oSecond = oText, oIcon = oText, oSeek = oText, oBar = oText, oTime = oText;
    private boolean oPale;
    private Icons.IconView closeBtn, soundBtn, addBtn;
    private OneMotion.Hearts hearts;
    private OneMotion.Play playFace;
    private OneMotion.Skip prevFace, nextFace;
    private OneMotion.Shuffle shuffleFace;
    private OneMotion.Repeat repeatFace;
    /** 0 = playing, 1 = paused: the cover is small and the title stands right under it. */
    private float pauseK;
    private boolean pausedLook;
    private ValueAnimator pauseAnim, stageAnim;

    private long lastElapsedSec = -1L, lastRemainSec = -1L;
    private String lastBadgeLabel = null;
    private int lastBadgeTier = -1;
    private boolean tickerRunning;
    private long volSyncAt, badgeAt;

    /** With the app in the background (or the screen off while music plays) nobody sees the counters: stop them. */
    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (ticker == null) return;
        if (visibility == VISIBLE) {
            volSyncAt = 0L;
            ensureTicker();
        } else {
            stopTicker();
        }
    }

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (canTick()) tick();
            if (canTick()) {
                tickerRunning = true;
                postDelayed(this, tickDelay());
            } else {
                tickerRunning = false;
            }
        }
    };

    /** Power saver switched: every moving part draws once more and keeps still, or finds its beat again. */
    void powerChanged() {
        invalidate();
        seek.invalidate();
        lyrics.invalidate();
        lastBadgeLabel = null;   // the badge restarts its shimmer
        if (isOpen()) refreshAudioBadge();
    }

    /** Synced lyrics change lines to the tenth of a second; without them only the seconds and the bar move. */
    private long tickDelay() {
        boolean lines = Player.playing && (panel == 1 ? lyrics.res != null && lyrics.res.synced : strip.synced());
        return Power.next(lines ? Power.SLOW : 250L);
    }

    // Player events also arrive after the window disappears. Only the visible player owns this timer.
    private boolean canTick() {
        return isAttachedToWindow() && getWindowVisibility() == VISIBLE && aodHideControls < 1f
                && (isOpen() || openP > 0f);
    }

    private void stopTicker() {
        removeCallbacks(ticker);
        tickerRunning = false;
    }

    private void ensureTicker() {
        if (!tickerRunning && canTick()) {
            tickerRunning = true;
            removeCallbacks(ticker);
            post(ticker);
        }
    }

    NowPlaying(MainActivity m, Dock dock) {
        super(m);
        main = m;
        this.dock = dock;
        setWillNotDraw(false);
        setVisibility(GONE);

        shadow.setColor(0x01000000);

        content = new Content(m);
        addView(content, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        handle = new View(m);
        handle.setBackground(Ui.round(0x66FFFFFF, 3));
        content.addView(handle);

        addTitleViews(m);
        elapsed = Ui.text(m, "0:00", 12, Ui.medium, 0x99FFFFFF);
        remain = Ui.text(m, "-0:00", 12, Ui.medium, 0x99FFFFFF);
        remain.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        content.addView(elapsed);
        content.addView(remain);
        formatLine = Ui.text(m, "", 10.5f, Ui.medium, 0x99FFFFFF);
        formatLine.setGravity(Gravity.CENTER);
        formatLine.setSingleLine(true);
        formatLine.setEllipsize(TextUtils.TruncateAt.END);
        content.addView(formatLine);
        chip = new GlassChip(m);
        chip.setGravity(Gravity.CENTER);
        addDeviceChip(m);
        addTransportButtons(m);
        addActionButtons();
        vol = new VolumeBar(m);
        content.addView(vol);

        panelHost = new FrameLayout(m);
        addPanels(m);

        wireAnimations();
        Player.trackListeners.add(trackL);
    }

    private void addTitleViews(MainActivity m) {
        title = Ui.text(m, "", 21, Ui.bold, 0xFFFFFFFF);
        artist = Ui.text(m, "", 19, Ui.regular, 0xB3FFFFFF);
        content.addView(title);
        content.addView(artist);
        artist.setOnClickListener(v -> goArtist());
        strip = new LyricStrip(m);
        content.addView(strip);
        sourceBadge = new Icons.IconView(m, Icons.SPOTIFY, 13.5f, 0xFF1DB954);
        sourceBadge.setBackground(Ui.round(0x2EFFFFFF, 100));
        content.addView(sourceBadge);

        addTopButtons(m);
        addOneButtons(m);
    }

    private void addTopButtons(MainActivity m) {
        star = icon(Icons.HEART, 25, 0xFFFFFFFF, v -> {
            Ui.tick(v);
            if (oneui && !railed) popButton(v);
            if (oneui && !Player.liked) hearts.rise();
            Player.toggleLike();
        });
        more = icon(Icons.MORE, 24, 0xFFFFFFFF, v -> moreMenu(v));
        aodBtn = icon(Icons.AOD, 22, 0xE6FFFFFF, v -> main.openAod());
        aodBtn.setVisibility(GONE);
        desktopCloseBtn = icon(Icons.CHEVRON_UP, 18, 0xE6FFFFFF, v -> close());
        desktopCloseBtn.setRotation(180f);
        desktopCloseBtn.setBackground(Ui.round(0x28FFFFFF, 100));
        desktopCloseBtn.setVisibility(GONE);
        Ui.press(desktopCloseBtn, 0.90f);

        seek = new Seek(m);
        content.addView(seek);
    }

    /** The buttons only the G style has; the other styles never show them. */
    private void addOneButtons(MainActivity m) {
        closeBtn = icon(0, 24, oIcon, v -> close());
        closeBtn.face = OneGlyph::down;
        closeBtn.setContentDescription(m.getString(R.string.player_close));
        soundBtn = icon(0, 24, oIcon, v -> { close(); main.push(new Settings.EqPage(main)); });
        soundBtn.face = OneGlyph::sound;
        soundBtn.setContentDescription(m.getString(R.string.eq_title));
        addBtn = icon(Icons.PLUS, 25, oIcon, v -> {
            popButton(v);
            if (Player.track != null) main.addToUnifiedPlaylistDialog(UnifiedPlaylist.Entry.fromTrack(Player.track));
        });
        addBtn.setContentDescription(m.getString(R.string.add_to_playlist_short));
        hearts = new OneMotion.Hearts(m);
        hearts.setVisibility(GONE);
        content.addView(hearts);
        for (Icons.IconView v : new Icons.IconView[]{closeBtn, soundBtn, addBtn}) { v.setVisibility(GONE); Ui.press(v, 0.96f); }
    }

    private void addDeviceChip(MainActivity m) {
        chip.setPadding(Ui.dp(12), Ui.dp(5), Ui.dp(13), Ui.dp(5));
        chipIcon = new Icons.IconView(m, Icons.DEVICE, 13, chipFg());
        chip.addView(chipIcon, new LinearLayout.LayoutParams(Ui.dp(15), Ui.dp(15)));
        chipText = Ui.text(m, "Spotify", 12.5f, Ui.semibold, chipFg());
        LinearLayout.LayoutParams ctl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ctl.leftMargin = Ui.dp(5);
        chip.addView(chipText, ctl);
        chip.setOnClickListener(v -> deviceMenu(v));
        content.addView(chip);
        audioBadge = new AudioBadge(m);
        audioBadge.setOnClickListener(v -> {
            if (Player.adPlaying && Player.ytm()) {
                if (Player.adSkippable) YouTubeMusic.skipAd();
                else Player.toast(R.string.ytm_ad_playing);
                return;
            }
            audioInfoSheet(v);
        });
        audioBadge.setVisibility(GONE);
        content.addView(audioBadge);
    }

    private void addTransportButtons(MainActivity m) {

        prev = icon(Icons.PREV, 40, 0xFFFFFFFF, v -> { Ui.tick(v); if (oneui) prevFace.go(); Player.prev(); });
        play = icon(Icons.PAUSE, 46, 0xFFFFFFFF, v -> { Ui.tick(v); Player.toggle(); });
        next = icon(Icons.NEXT, 40, 0xFFFFFFFF, v -> { Ui.tick(v); if (oneui) nextFace.go(); Player.next(); });
        playFace = new OneMotion.Play(play);
        prevFace = new OneMotion.Skip(prev, true);
        nextFace = new OneMotion.Skip(next, false);
        prev.setOnLongClickListener(v -> wind(v, false));
        next.setOnLongClickListener(v -> wind(v, true));
        actionPill = new GlassChip(m);
        actionPill.isActionPill = true;
        actionPill.setClickable(false);
        actionPill.setFocusable(false);
        content.addView(actionPill);
        lyricsBtn = icon(Icons.LYRICS, 23, 0xCCFFFFFF, v -> {
            actionPill.pulseAt(v);
            popButton(v);
            setPanel(panel == 1 ? 0 : 1);
        });
    }

    private void addActionButtons() {
        shuffleBtn = icon(Icons.SHUFFLE, 23, 0xCCFFFFFF, v -> {
            if (railed || (!oneui && !wide)) actionPill.pulseAt(v);
            popButton(v);
            Ui.tick(v);
            Player.toggleShuffle();
        });
        repeatBtn = icon(Icons.REPEAT, 23, 0xCCFFFFFF, v -> {
            if (railed || (!oneui && !wide)) actionPill.pulseAt(v);
            popButton(v);
            Ui.tick(v);
            Player.cycleRepeat();
            Player.toast("track".equals(Player.repeat) ? R.string.repeat_one : ("context".equals(Player.repeat) ? R.string.repeat_all : R.string.repeat_off));
        });
        queueBtn = icon(Icons.LIST, 23, 0xCCFFFFFF, v -> {
            actionPill.pulseAt(v);
            popButton(v);
            setPanel(panel == 2 ? 0 : 2);
        });
        shuffleFace = new OneMotion.Shuffle(shuffleBtn);
        repeatFace = new OneMotion.Repeat(repeatBtn);
        // One UI style: output-device button at the end of the device row
        outBtn = icon(Icons.OUTPUT, 24, 0xE6FFFFFF, v -> { if (oneui && !railed) popButton(v); deviceMenu(railed ? v : chip); });
        outBtn.setVisibility(GONE);
        pressScales();
        topPill = new GlassChip(getContext());
        topPill.railTop = true;
        topPill.setClickable(false);
        topPill.setFocusable(false);
        topPill.setVisibility(GONE);
        content.addView(topPill, content.indexOfChild(star));   // under the buttons it holds
    }

    private void pressScales() {
        for (View v : new View[]{prev, play, next}) Ui.press(v, oneui ? 0.96f : 0.82f);
        for (View v : new View[]{lyricsBtn, shuffleBtn, repeatBtn, queueBtn, outBtn}) Ui.press(v, oneui ? 0.96f : 0.86f);
    }

    /** G style: holding next or previous runs through the song, faster the longer it is held. */
    private static final long WIND_EVERY_MS = 400L;
    private static final int[] WIND_S = {2, 3, 4, 8, 16};
    private boolean wind(View v, boolean ahead) {
        if (!oneui || Player.track == null || Player.track.duration <= 0 || Player.adPlaying) return false;
        v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        final int[] step = {0};
        new Runnable() {
            @Override public void run() {
                if (!v.isPressed() || Player.track == null) return;
                jump((ahead ? 1000L : -1000L) * WIND_S[Math.min(WIND_S.length - 1, step[0]++ / 2)]);
                v.postDelayed(this, WIND_EVERY_MS);
            }
        }.run();
        return true;
    }

    private void jump(long ms) {
        Player.seek(Math.max(0L, Math.min(Player.track.duration - 1000L, Player.position() + ms)));
        tick();
    }

    private void addPanels(MainActivity m) {
        panelHost.setAlpha(0f);
        panelHost.setVisibility(INVISIBLE);
        content.addView(panelHost);
        lyricsPage = new LinearLayout(m);
        lyricsPage.setOrientation(LinearLayout.VERTICAL);
        lyricsPage.addView(buildLyricsToolbar(m), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        lyrics = new LyricsView(m);
        lyricsPage.addView(lyrics, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        panelHost.addView(lyricsPage, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        queueScroll = new ScrollView(m) {
            private float lastY, acc;
            // seen here, before the rows: same rule as the lyrics — scrolling on hands the screen to the list, back brings the player back
            @Override public boolean dispatchTouchEvent(MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    lastY = e.getY();
                    acc = 0f;
                } else if (e.getActionMasked() == MotionEvent.ACTION_MOVE) {
                    float d = lastY - e.getY();
                    lastY = e.getY();
                    acc = (acc > 0) == (d > 0) ? acc + d : d;
                    if (acc > Ui.dpf(26) && !immOn && canScrollVertically(1)) setImmersive(true);
                    else if (acc < -Ui.dpf(26) && immOn) setImmersive(false);
                }
                return super.dispatchTouchEvent(e);
            }

            @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
                super.onLayout(changed, l, t, r, b);
                View row = queuePlayingRow;
                if (!showPlayingRow || row == null || row.getHeight() == 0 || getHeight() == 0) return;
                showPlayingRow = false;
                boolean seen = row.getTop() >= getScrollY() && row.getBottom() + Ui.dp(24) <= getScrollY() + getHeight();
                if (!seen) scrollTo(0, row.getTop() - row.getHeight());   // with the song before it above
            }
        };
        queueScroll.setVerticalScrollBarEnabled(false);
        queueScroll.setVerticalFadingEdgeEnabled(true);
        queueScroll.setFadingEdgeLength(Ui.dp(24));
        queueList = new LinearLayout(m);
        queueList.setOrientation(LinearLayout.VERTICAL);
        queueScroll.addView(queueList);
        queueScroll.setVisibility(GONE);
        panelHost.addView(queueScroll, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void wireAnimations() {
        artScale.value = artScale.target = 1f;
        artScale.onUpdate = this::invalidate;
        sheet.onUpdate = () -> {
            setOpenP(Ui.clamp(sheet.value, 0f, 1f));
            if (openTarget < 0.5f && sheet.value <= 0.0003f) { sheet.halt(); finishClosed(); }
        };
        nudge.onUpdate = this::invalidate;
        ovHoverSpring.onUpdate = this::invalidate;

        Player.listeners.add(playerL);
    }

    private final Runnable playerL = this::onPlayer;
    private final Runnable trackL = this::onTrack;

    private Icons.IconView icon(int ic, float size, int color, OnClickListener click) {
        Icons.IconView v = new Icons.IconView(getContext(), ic, size, color);
        v.setOnClickListener(click);
        content.addView(v);
        return v;
    }

    /** Smooth critically-damped (non-bouncy) tactile Liquid Glass press feedback on bottom pill icons. */
    private void popButton(View v) {
        if (v == null || !isAttachedToWindow()) return;
        v.animate().cancel();
        if (oneui) {
            v.animate().scaleX(0.75f).scaleY(0.75f).setDuration(150).setInterpolator(One.SOFT)
                    .withEndAction(() -> v.animate().scaleX(1f).scaleY(1f).setDuration(250).setInterpolator(One.SOFT).start()).start();
            return;
        }
        if (!fluid()) { v.setScaleX(0.92f); v.setScaleY(0.92f); }
        v.animate().scaleX(1f).scaleY(1f).setDuration(240).setInterpolator(Ui.EMPHASIZED).start();
    }

    boolean isOpen() { return getVisibility() == VISIBLE && !closing(); }
    private boolean closing() { return openTarget < 0.5f && (sheet.running || (openAnim != null && openAnim.isRunning())); }
    private float openTarget;

    /** Freezes the moving background in place and fades live controls out while full-screen AOD is active. */
    void setAodFreeze(boolean freeze, float hideControls) {
        if (freeze && !aodFrozen) aodFrozenMs = Power.motionMs();
        aodFrozen = freeze;
        boolean wasHidden = aodHideControls == 1f;
        aodHideControls = Ui.clamp(hideControls, 0f, 1f);
        if (!wasHidden && aodHideControls == 1f) stopTicker();
        else if (wasHidden && aodHideControls < 1f) ensureTicker();
        content.setAlpha(1f - aodHideControls);
        invalidate();
    }

    private long bgClockMs() { return aodFrozen ? aodFrozenMs : Power.motionMs(); }

    // ---------------------------------------------------------------- open / close
    void openFromOverrideReceive(String senderName, int senderIcon) {
        if (Player.track == null) return;
        ovSucking = false;
        ovDestShown = 0f;
        ovEatActive = false;
        ovEatP = 0f;
        if (dragAnim != null) { dragAnim.cancel(); dragAnim = null; }
        boolean alreadyOpen = getVisibility() == VISIBLE && openP >= 0.85f;
        prepareForReceive();
        placeReceivedBar();
        barCarried = false;   // comes from below the screen, not out of the bar
        hideMini();
        Player.setFast(true);
        View host = (View) getParent();
        if (sideAnim != null) sideAnim.cancel();
        sideK = panel == 0 ? 0f : 1f;
        if (host != null && host.getWidth() / Ui.density >= 600 && host.getHeight() / Ui.density >= 480 && panel == 0 && !oneui
                && !Dock.wideRailFor(host.getWidth(), host.getHeight())) post(() -> setPanel(2));
        if (alreadyOpen) {
            // Item 8: crisp artwork arrival spring when Now Playing is already visible
            artScale.snap(0.86f);
            artScale.to(1f);
            nudge.snap(Ui.dpf(12));
            nudge.to(0f);
        } else {
            animateOpen(1f, 500, new PathInterpolator(0.20f, 0.94f, 0.28f, 1.0f));
        }
        ovRecvLabel = getContext().getString(R.string.override_received_from,
                senderName == null || senderName.isEmpty() ? "Prism" : senderName);
        ovRecvIcon = senderIcon;
        animateReceiveBadge();
        stopTicker();
        ensureTicker();
    }

    private void prepareForReceive() {
        if (getVisibility() != VISIBLE) {
            setVisibility(VISIBLE);
            dragY = 0;
            onTrack();
            onPlayer();
        }
    }

    private void placeReceivedBar() {
        int W = getWidth() > 0 ? getWidth() : Ui.screenW;
        int H = getHeight() > 0 ? getHeight() : Ui.screenH;
        float w = Math.min(W * 0.84f, Ui.dpf(540));
        float h = Ui.dpf(60);
        miniR.set((W - w) / 2f, H + Ui.dpf(24), (W + w) / 2f, H + Ui.dpf(24) + h);
        float s = Ui.dpf(44);
        miniArt.set(miniR.left + Ui.dpf(14), miniR.centerY() - s / 2f, miniR.left + Ui.dpf(14) + s, miniR.centerY() + s / 2f);
    }

    private void animateReceiveBadge() {
        if (ovRecvAnim != null) ovRecvAnim.cancel();
        ovRecvAnim = Ui.animate(0f, 1f, 1850, new android.view.animation.LinearInterpolator(), a -> {
            float t = (float) a.getAnimatedValue();
            float inK = Ui.clamp(t / 0.16f, 0f, 1f);
            float outK = Ui.clamp((1f - t) / 0.20f, 0f, 1f);
            ovRecvBadgeP = Math.min(inK, outK);
            invalidate();
        });
    }

    /** Re-created screen (dark / light switch): the player was up, so it is just there again, without the slide-up. */
    void openInstant() {
        open();
        if (openAnim != null && openAnim.isRunning()) openAnim.end();
        if (sheet.running) { sheet.halt(); setOpenP(1f); }
    }

    /**
     * The pane showing right now (0 = cover, 1 = lyrics, 2 = queue) becomes the one the player comes back with. Called
     * before the activity is re-created; otherwise only folding the player away recorded it, and a re-created player
     * reopened lyrics the user had already closed.
     */
    void rememberPanelNow() {
        rememberedPanel = panel;
        if (main != null) MainActivity.prefs(main).edit().putInt("np_panel", panel).apply();
    }

    void open() {
        if (Player.track == null) { Player.toast(R.string.nothing_playing); return; }
        ovSucking = false;
        ovDestShown = 0f;
        if (dragAnim != null) { dragAnim.cancel(); dragAnim = null; }
        if (getVisibility() != VISIBLE) {
            setVisibility(VISIBLE);
            dragY = 0;
            onTrack();
            onPlayer();
        }
        takeBar();
        hideMini();
        Player.setFast(true);
        // tablet / unfolded: the right pane is part of the layout and opens on the queue
        View host = (View) getParent();   // this view is still GONE (0×0) on the first open
        // (a wide foldable unfolded keeps the right pane closed until lyrics / queue is asked for, as in Apple Music,
        //  with the cover and controls centred until then)
        if (sideAnim != null) sideAnim.cancel();
        if (rememberedPanel < 0) rememberedPanel = MainActivity.prefs(getContext()).getInt("np_panel", 0);
        boolean hostWide = host != null && host.getWidth() / Ui.density >= 600 && host.getHeight() / Ui.density >= 480;
        if (panel == 0 && rememberedPanel > 0 && !hostWide) {
            // phone: the lyrics / queue that were open when the player was folded come back open, no morph
            panel = rememberedPanel;
            mode = 1f;
            if (panel == 1) loadLyrics();
            showPlayingRow = true;
            if (panel == 2) loadQueue();
            updatePanelVisibility();
            syncActionButtons(false);
            applyMode();
            lyricActivity();
        }
        sideK = panel == 0 ? 0f : 1f;
        if (hostWide && panel == 0 && rememberedPanel > 0) { final int rp = rememberedPanel; post(() -> setPanel(rp)); }
        else if (!oneui && hostWide && panel == 0 && !Dock.wideRailFor(host.getWidth(), host.getHeight())) post(() -> setPanel(2));
        animateOpen(1f, 560, Ui.DECEL);
        stopTicker();
        ensureTicker();
    }

    /** Tablet bar's lyrics / queue buttons: open the player straight onto that pane (1 = lyrics, 2 = queue). */
    void openPanel(int p) {
        boolean wasOpen = isOpen();
        open();
        if (Player.track == null) return;
        if (wasOpen) { setPanel(p); return; }
        // open() may post the default queue pane; this runs after it
        post(() -> post(() -> setPanel(p)));
    }

    /** Tablet bar's "more": the song's actions in a glass menu growing out of the button. */
    void trackMenuAt(RectF anchor) {
        Context c = getContext();
        Player.Track t = Player.track;
        if (t == null) { Player.toast(R.string.nothing_playing); return; }
        List<GlassMenu.Entry> entries = new ArrayList<>();
        if (t.albumUri != null) entries.add(new GlassMenu.Entry(c.getString(R.string.go_album), Icons.ALBUM, false, () -> main.openUri(t.albumUri, t.album)));
        if (t.artistUri != null) entries.add(new GlassMenu.Entry(c.getString(R.string.go_artist), Icons.ARTIST, false, () -> main.openUri(t.artistUri, t.artist)));
        if (!Player.local() && !Player.ytm()) {
            entries.add(new GlassMenu.Entry(c.getString(Player.liked ? R.string.unlike : R.string.like), Player.liked ? Icons.HEART_FILL : Icons.HEART, false, Player::toggleLike));
            if (Player.tidal()) {
                String tid = Tidal.trackIdOf(t.uri);
                if (!tid.isEmpty()) entries.add(new GlassMenu.Entry(c.getString(R.string.open_in_tidal), Icons.LINK, false, () -> {
                    try { c.startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://tidal.com/browse/track/" + tid))); } catch (Exception ignored) {}
                }));
            } else {
                entries.add(new GlassMenu.Entry(c.getString(R.string.open_in_spotify), Icons.LINK, false, () -> Player.openInSpotify(t.uri)));
            }
        }
        entries.add(new GlassMenu.Entry(c.getString(R.string.up_next), Icons.LIST, false, () -> openPanel(2)));
        entries.add(new GlassMenu.Entry(c.getString(R.string.set_lyrics), Icons.LYRICS, false, () -> openPanel(1)));
        entries.add(new GlassMenu.Entry(c.getString(R.string.lyrics_local_edit), Icons.APPEARANCE, false, () -> showLocalLyricsEditor(t, false)));
        GlassMenu.show(main, anchor, entries);
    }

    /** The card started as (or is about to become) the music bar, so the bar's title and buttons travel with it. */
    private boolean barCarried;

    private void takeBar() {
        miniR.set(dock.miniRect());
        miniArt.set(dock.miniArtRect());
        barCarried = true;
    }

    /** The whole music bar turns into the player; in A style its place can still be touched while the player closes. */
    private void hideMini() {
        if (!fluid()) { dock.setMiniHidden(true); return; }
        dock.setMiniCarried(true);
        if (openP <= 0f) dock.setCarriedCard(miniR, miniR.height() / 2f);
    }

    /** dp / s: faster than this and the direction of the flick decides, not how far the sheet has come. */
    private static final float FLICK = 125f;

    /** A style: the music bar is being pulled up; the player follows the finger and its speed decides the rest. */
    boolean pull(int phase, float v) {
        float H = getHeight() > 0 ? getHeight() : Ui.screenH;
        if (phase == Dock.PULL_START) {
            if (Player.track == null || !fluid()) return false;
            open();
            haltSheet();
            grabP = openP;
        } else if (phase == Dock.PULL_MOVE) {
            setOpenP(Ui.clamp(grabP + v / H, 0f, 1f));
        } else {
            boolean up = Math.abs(v) > Ui.dpf(FLICK) ? v > 0 : openP > 0.5f;
            flingV = v / H;
            if (up) animateOpen(1f, 0, null);
            else close();
        }
        return true;
    }

    void close() {
        if (getVisibility() != VISIBLE || closing()) return;
        if (dragAnim != null) { dragAnim.cancel(); dragAnim = null; }
        takeBar();
        Player.setFast(false);
        animateOpen(0f, 460, new PathInterpolator(0.3f, 0f, 0.1f, 1f));
    }

    /** A finger takes the sheet over where it is. */
    private void haltSheet() {
        sheet.halt();
        if (openAnim != null) openAnim.cancel();
    }

    private static final long ONE_SHEET_MS = 350L, ONE_SHEET_LEAST_MS = 150L;
    private static final android.animation.TimeInterpolator ONE_SHEET = t -> One.SOFT.getInterpolation(One.SOFT.getInterpolation(t));

    private void animateOpen(float to, long ms, android.animation.TimeInterpolator in) {
        if (openAnim != null) openAnim.cancel();
        openTarget = to;
        if (oneui) {
            // the rest of the way, and a flick takes it no slower than the finger went
            ms = Math.round(ONE_SHEET_MS * Math.sqrt(Math.abs(to - openP)));
            if (flingV != 0f) { ms = Math.min(ms, Math.round(Math.abs(to - openP) / Math.abs(flingV) * 1000f)); in = One.QUICK; }
            else in = ONE_SHEET;
            ms = Math.max(ONE_SHEET_LEAST_MS, ms);
            flingV = 0f;
        } else if (fluid()) {
            if (!sheet.running) { sheet.value = openP; sheet.velocity = flingV; }
            flingV = 0f;
            sheet.to(to);
            return;
        }
        sheet.halt();
        openAnim = Ui.animate(openP, to, ms, in, a -> setOpenP((float) a.getAnimatedValue()));
        openAnim.addListener(new android.animation.AnimatorListenerAdapter() {
            boolean canceled;
            @Override public void onAnimationCancel(android.animation.Animator a) { canceled = true; }
            @Override public void onAnimationEnd(android.animation.Animator a) {
                if (canceled) return;
                if (to == 0f) finishClosed();
            }
        });
    }

    private void finishClosed() {
        dragY = 0;
        dragging = false;
        setOpenP(0f);
        setVisibility(GONE);
        endSkip(false);
        dock.setMiniHidden(false);
        dock.setMiniCarried(false);
        dock.invalidateGlassCaches();
        if (main.backdrop != null) main.backdrop.invalidate();
        dock.invalidate();
        rememberedPanel = panel;
        if (main != null) MainActivity.prefs(main).edit().putInt("np_panel", panel).apply();
        immOn = false;
        immK = 0f;
        if (immAnim != null) immAnim.cancel();
        applyImmersion();
        if (panel != 0) { panel = 0; mode = 0; updatePanelVisibility(); }
    }

    private void setOpenP(float v) {
        openP = v;
        if (fluid() && getWidth() > 0) {
            float radius = layoutCard(getWidth(), getHeight(), v);
            dock.setCarriedCard(rect, radius);
        }
        main.onPlayerProgress(v);
        invalidate();
        content.invalidate();
    }

    // ---------------------------------------------------------------- layout
    /** Unfolded foldable / tablet: artwork + controls on the left, lyrics or queue always on the right. */
    boolean wide;
    private float colX, colW;
    /**
     * Wide foldable unfolded (Apple Music-like): 0 = cover + controls centred (no lyrics / queue open),
     * 1 = moved to the left with the lyrics / queue pane beside them. Animated when a pane opens or closes.
     */
    private float sideK = 1f;
    private ValueAnimator sideAnim;
    private boolean centreWhenClosed(int W, int H) { return oneui || Dock.wideRailFor(W, H); }

    /**
     * B1B6: foldables with the right-hand safe column (the one the home screen keeps for its pills): the player keeps
     * its cover and controls left of it and puts lyrics · shuffle · repeat · queue in a vertical pill inside it,
     * folded or unfolded, with or without the lyrics / queue pane open. 0 = no such column.
     */
    private int railW(int W, int H) {
        if (Ui.desktopUi || W <= 0 || H <= 0) return 0;
        if (Dock.coverRailFor(W, H)) return Ui.dp(12 + 54);   // the gap comes from the cover's own margin, as wide as on the left
        return Dock.railFor(W, H) ? Ui.dp(20 + 64 + 12) : 0;   // the same column as MainActivity.sideInset()
    }

    private boolean coverRail;
    /** Width of the safe column taken off the player's width; the two-pane choice still goes by the whole screen. */
    private int railNow;

    /** True while the 4 small buttons live in the right-hand safe column. */
    private boolean railed;
    private int baseTitleW;

    private void computeSlots(int W, int H) {
        float top = Math.max(Ui.statusInset, Ui.captionInset);
        boolean wasWide = wide;
        wide = (W + railNow) / Ui.density >= 600 && H / Ui.density >= 480;
        if (oneui && !wide && W > H) wide = true;   // a phone on its side: the cover beside the rest
        // shuffle / repeat leave the action pill in the two-pane layout: drop their pill highlights (else a stray ring stays)
        if (wasWide != wide) post(() -> { syncPanelForShape(); syncActionButtons(false); });
        if (oneui) { computeOneSlots(W, H, top); return; }
        if (wide) {
            computeWideSlots(H, W, top);
            return;
        }
        float side = Ui.dpf(28);
        // Keep >= 36dp center clearance above navInset on 16:10 cover screens so 44dp active circles & 54dp glass pill NEVER clip!
        bottomY = H - Ui.navInset - Ui.dpf(Ui.cover() ? 36 : 38);
        computeCardSlots(W, H, top, side);
    }

    private void computeWideSlots(int H, int W, float top) {
        bottomY = H - Ui.navInset - Ui.dpf(34);
        colW = Math.min(W * 0.42f, H * 0.45f);
        float extraH = Ui.dpf(314);
        // leave room for the grabber above the cover
        colW = Math.max(Ui.dpf(160), Math.min(colW, H - Ui.navInset - Ui.dpf(8) - (top + Ui.dpf(32)) - extraH));
        colX = Math.max(Ui.dpf(32), W * 0.045f);
        if (centreWhenClosed(W, H)) colX = Ui.lerp((W - colW) / 2f, colX, sideK);
        float block = colW + extraH;
        float y0 = Math.max(top + Ui.dpf(32), (H - block) / 2f);
        artBig.set(colX, y0, colX + colW, y0 + colW);
        artSmall.set(artBig);
        slotBottom = artBig.bottom;
        computeWideStack();
        float px = colX + colW + Math.max(Ui.dpf(28), W * 0.04f);
        panelRect.set(px, top + Ui.dpf(30), W - Ui.dpf(28), bottomY - Ui.dpf(34));
        if (!fullscreenCover) return;
        // B1E6: the cover fills its side of the screen from edge to edge; alone in the middle it takes the whole width
        float side = centreWhenClosed(W, H) ? sideK : 1f;
        artBig.set(0, 0, Ui.lerp(W + railNow, px, side), titleBigY - Ui.dpf(6));
    }

    /** Lower edge of the square cover slot of the two-pane layout; the full-screen cover reaches further. */
    private float slotBottom;

    /** The cover fills the top (or its side) of the screen right now; on a phone only while no lyrics / queue are open. */
    private boolean fsCover(float k, float until) { return fullscreenCover && (wide || k < until); }

    private void computeWideStack() {
        titleBigY = artBig.bottom + Ui.dpf(40);
        titleSmallY = titleBigY;
        stripY = titleBigY + Ui.dpf(60);
        seekY = titleBigY + Ui.dpf(108);
        timesY = seekY + Ui.dpf(18);
        underY = timesY + underGap();
        // Keep comfortable breathing room between the output device pill (timesY..timesY+30) and play controls
        ctrlY = underY + Ui.dpf(70);
    }

    /**
     * B1E9: the short, wide cover screen with its buttons in the safe column. The bottom row is free there, so the
     * cover takes all the height the title, the bar, the controls and the volume leave.
     */
    /** From the times down to what is under them: clear of the format line, unless the safe column took the device pill. */
    private float underGap() { return Ui.dpf(railNow > 0 ? 13 : 20); }

    private boolean railedCover() { return railNow > 0 && Ui.cover() && !wide; }

    /** G style: everything from {@link OnePlaces}; on a wide screen the pane's coming and going moves it all along. */
    private void computeOneSlots(int W, int H, float top) {
        OnePlaces.Window n = oneWindow;
        n.w = W; n.h = H; n.top = top; n.bottom = Ui.navInset;
        n.smallestDp = Math.min(W + railNow, H) / Ui.density;
        n.large = wide && n.smallestDp >= 480;
        n.land = W > H;
        n.railed = railNow > 0;
        n.fill = railedCover();
        n.stacked = fullscreenCover;
        n.paneOpen = false;
        if (!wide) onePlaces.place(n);
        else {
            oneClosed.place(n);
            n.paneOpen = true;
            oneOpen.place(n);
            onePlaces.between(oneClosed, oneOpen, sideK);
        }
        OnePlaces p = onePlaces;
        artBig.set(p.cover);
        colX = p.info.left;
        colW = p.info.width();
        float s = Ui.dpf(OnePlaces.HEAD_COVER), t = p.head.top + (p.head.height() - s) / 2f;
        artSmall.set(Ui.dpf(OnePlaces.HEAD_SIDE), t, Ui.dpf(OnePlaces.HEAD_SIDE) + s, t + s);
        titleBigY = p.info.top;
        titleSmallY = artSmall.centerY() - Ui.dpf(OnePlaces.INFO / 2f);
        stripY = (p.info.bottom + p.options.top - Ui.dpf(34)) / 2f;
        seekY = p.seek.centerY();
        timesY = p.timesTop;
        underY = p.timesTop + Ui.dpf(OnePlaces.TIMES);
        ctrlY = p.transport.centerY();
        bottomY = H - Ui.navInset - Ui.dpf(Ui.cover() ? 36 : 38);   // the safe column's pill goes by it
        slotBottom = artBig.bottom;
        panelRect.set(p.pane);
        if (fullscreenCover) artBig.set(wide ? Ui.lerp(0f, panelRect.right, sideK) : 0f, 0f, W + (wide ? railNow : 0), titleBigY - Ui.dpf(6));
    }

    private void computeCardSlots(int W, int H, float top, float side) {
        float volReserve = Ui.dpf(Ui.cover() ? 38 : 46);
        float bottomRowTop = railedCover() ? bottomY + Ui.dpf(16) : bottomY - Ui.dpf(27);
        float aSide = Ui.dpf(Ui.cover() ? 20 : 28);
        float maxH = H - top - Ui.navInset - Ui.dpf(Ui.cover() ? 298 : 332);
        float size = Math.max(Ui.dpf(160), Math.min(W - aSide * 2, Math.min(H * (Ui.cover() ? 0.365f : 0.355f), maxH)));
        if (railedCover()) size = Math.max(size, Math.min(W - Ui.dpf(20) * 2f, bottomRowTop - top - Ui.dpf(22 + 32 + 94 + 18 + 13 + 42 + 46 + 34)));
        float topPad = top + Ui.dpf(Ui.cover() ? 22 : 34);
        float cardBottom = topPad + size;
        float sm = Ui.dpf(64);
        if (fullscreenCover) {
            titleBigY = Math.max(top + Ui.dpf(186), cardBottom + Ui.dpf(Ui.cover() ? 18 : 28));
            float bannerBottom = Math.max(top + Ui.dpf(180), titleBigY - Ui.dpf(6));
            artBig.set(0, 0, W, bannerBottom);
            artSmall.set(side, top + Ui.dpf(40), side + sm, top + Ui.dpf(40) + sm);
            titleSmallY = artSmall.centerY() - Ui.dpf(23);
            stripY = titleBigY + Ui.dpf(Ui.cover() ? 56 : 60);
            seekY = stripY + Ui.dpf(Ui.cover() ? 38 : 44);
            timesY = seekY + Ui.dpf(Ui.cover() ? 18 : 20);
            underY = timesY + underGap();
            ctrlY = Math.max(underY + Ui.dpf(Ui.cover() ? 42 : 48), (underY + Ui.dpf(10) + bottomRowTop - volReserve) / 2f);
            panelRect.set(0, artSmall.bottom + Ui.dpf(18), W, stripY - Ui.dpf(2));
            return;
        }
        artBig.set((W - size) / 2f, topPad, (W + size) / 2f, cardBottom);
        artSmall.set(side, top + Ui.dpf(40), side + sm, top + Ui.dpf(40) + sm);
        titleBigY = artBig.bottom + Ui.dpf(Ui.cover() ? 32 : 44);
        titleSmallY = artSmall.centerY() - Ui.dpf(23);
        stripY = titleBigY + Ui.dpf(56);
        seekY = titleBigY + Ui.dpf(Ui.cover() ? 94 : 106);
        timesY = seekY + Ui.dpf(Ui.cover() ? 18 : 20);
        underY = timesY + underGap();
        float minCtrl = underY + Ui.dpf(Ui.cover() ? 42 : 48);
        ctrlY = Math.max(minCtrl, (underY + Ui.dpf(8) + bottomRowTop - volReserve) / 2f - Ui.dpf(10));
        panelRect.set(0, artSmall.bottom + Ui.dpf(18), W, stripY - Ui.dpf(2));
    }

    /** Where the cover is for the current layout: square, or (videos) 16:9 across the content width, centred in the same slot. */
    private void coverBox(RectF out) {
        if (wide && fullscreenCover) { out.set(artBig); return; }
        float bw = artBig.width(), bh = artBig.height(), by = artBig.centerY(), bx = artBig.centerX();
        if (oneui && !fullscreenCover && pauseK > 0f) {
            RectF q = onePlaces.paused;
            float k = pauseK * (1f - wideK);
            bw = Ui.lerp(bw, q.width(), k);
            bh = Ui.lerp(bh, q.height(), k);
            by = Ui.lerp(by, q.centerY(), k);
        }
        if (wideK > 0f) {
            float full = wide && oneui ? Math.max(bw, colW) : wide ? colW : getWidth() - railW(getWidth(), getHeight()) - Ui.dpf(28) * 2f;
            float ww = Math.min(full, bh * Img.VIDEO_ASPECT);
            bw = Ui.lerp(bw, ww, wideK);
            bh = Ui.lerp(bh, ww / Img.VIDEO_ASPECT, wideK);
        }
        float l = bx - bw / 2f, t = by - bh / 2f;
        if (wide) { out.set(l, t, l + bw, t + bh); return; }
        out.set(Ui.lerp(l, artSmall.left, mode), Ui.lerp(t, artSmall.top, mode),
                Ui.lerp(l + bw, artSmall.left + smallArtW(), mode), Ui.lerp(t + bh, artSmall.bottom, mode));
    }

    /** Width of the cover in the lyrics / queue header. */
    private float smallArtW() { return artSmall.height() * Ui.lerp(1f, Img.VIDEO_ASPECT, wideK); }

    private void setWideArt(boolean on) {
        float to = on ? 1f : 0f;
        if (wideTo == to) return;
        wideTo = to;
        if (wideAnim != null) wideAnim.cancel();
        if (getVisibility() != VISIBLE || openP < 0.5f) { wideK = to; applyMode(); return; }
        wideAnim = Ui.animate(wideK, to, 420, Ui.FLUID, a -> { wideK = (float) a.getAnimatedValue(); applyMode(); });
    }

    /** Lays out the controls; positions depend on {@link #mode} so the lyrics/queue morph is animated. */
    private final class Content extends FrameLayout {
        Content(Context c) { super(c); setClipChildren(false); }

        @Override protected void onMeasure(int ws, int hs) {
            int W = MeasureSpec.getSize(ws), H = MeasureSpec.getSize(hs);
            setMeasuredDimension(W, H);
            int rail = railW(W, H);
            coverRail = Dock.coverRailFor(W, H);
            railNow = rail;
            boolean wasRailed = railed;
            railed = rail > 0;
            if (wasRailed != railed) post(() -> syncActionButtons(false));
            W -= rail;
            computeSlots(W, H);
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                v.measure(MeasureSpec.makeMeasureSpec(W, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(H, MeasureSpec.AT_MOST));
            }
            int side = Ui.dp(28);
            if (oneui) { measureOne(W, H); return; }
            int colWi = wide ? (int) colW : W - side * 2;
            exact(handle, Ui.dp(36), Ui.dp(5));
            for (View v : new View[]{closeBtn, soundBtn, addBtn, hearts}) exact(v, 0, 0);
            int titleW = railed ? colWi : Math.max(Ui.dp(80), colWi - Ui.dp(88));
            baseTitleW = titleW;
            exact(title, titleW, Ui.dp(30));
            exact(sourceBadge, Ui.dp(19), Ui.dp(19));
            exact(strip, colWi, Ui.dp(34));
            exact(artist, Math.max(Ui.dp(60), titleW - Ui.dp(25)), Ui.dp(26));
            for (View v : new View[]{star, more, aodBtn}) exact(v, Ui.dp(38), Ui.dp(38));
            exact(seek, colWi + Ui.dp(16), Ui.dp(26));
            int timeW = Ui.dp(70);
            exact(elapsed, timeW, Ui.dp(16));
            exact(remain, timeW, Ui.dp(16));
            exact(formatLine, Math.max(0, colWi - Ui.dp(40) * 2), Ui.dp(16));
            measureChip(Math.min(Ui.dp(200), Math.max(Ui.dp(32), colWi - timeW * 2 - Ui.dp(12))));
            int badgeMaxW = Math.max(Ui.dp(140), colWi - Ui.dp(80));
            audioBadge.measure(MeasureSpec.makeMeasureSpec(badgeMaxW, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(Ui.dp(22), MeasureSpec.EXACTLY));
            measureTransport(colWi);
            measureActionButtons(colWi, W);
            if (railed) measureRail();
            else exact(topPill, 0, 0);
            float immExtra = wide ? 0f : immK * Math.max(0f, H - Ui.navInset - Ui.dpf(10) - panelRect.bottom);
            exact(panelHost, wide ? (int) panelRect.width() : W, (int) (panelRect.height() + immExtra));
        }

        private void measureOne(int W, int H) {
            OnePlaces p = onePlaces;
            int words = Math.round(p.info.width()), row = Math.round(p.seek.width()), btn = Ui.dp(56);
            baseTitleW = words;
            exact(handle, 0, 0);
            exact(title, words, Ui.dp(28));
            exact(artist, words, Ui.dp(20));
            exact(sourceBadge, Ui.dp(19), Ui.dp(19));
            exact(strip, words, Ui.dp(34));
            exact(seek, row, Ui.dp(OnePlaces.SEEK));
            int timeW = Ui.dp(64), ends = Ui.dp(OnePlaces.SEEK_SIDE);
            exact(elapsed, timeW, Ui.dp(16));
            exact(remain, timeW, Ui.dp(16));
            int between = Math.max(0, row - 2 * (timeW + ends));
            exact(formatLine, between, Ui.dp(16));
            exact(chip, 0, 0);
            exact(actionPill, 0, 0);
            audioBadge.measure(MeasureSpec.makeMeasureSpec(between, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(Ui.dp(20), MeasureSpec.EXACTLY));
            for (View v : new View[]{prev, play, next, shuffleBtn, repeatBtn, queueBtn, lyricsBtn, star, outBtn, addBtn}) exact(v, btn, btn);
            for (View v : new View[]{closeBtn, soundBtn, more, aodBtn}) exact(v, Ui.dp(48), Ui.dp(48));
            exact(desktopCloseBtn, 0, 0);
            exact(hearts, Ui.dp(260), Ui.dp(260));
            exact(vol, Math.round(p.volume.width()), Ui.dp(OnePlaces.VOLUME));
            if (railed) measureRail();
            else exact(topPill, 0, 0);
            float immExtra = wide ? 0f : immK * Math.max(0f, H - Ui.navInset - Ui.dpf(10) - panelRect.bottom);
            exact(panelHost, Math.round(panelRect.width()), Math.round(panelRect.height() + immExtra));
        }

        private void measureTransport(int colWi) {
            int btnS = wide ? Math.min(Ui.dp(64), Math.max(Ui.dp(44), (int) (colWi * 0.22f))) : Ui.dp(72);
            int playS = wide ? Math.min(Ui.dp(74), Math.max(Ui.dp(52), (int) (colWi * 0.26f))) : Ui.dp(84);
            exact(prev, btnS, btnS);
            exact(play, playS, playS);
            exact(next, btnS, btnS);
        }

        private void measureActionButtons(int colWi, int W) {
            exact(outBtn, Ui.dp(40), Ui.dp(40));
            exact(desktopCloseBtn, Ui.dp(34), Ui.dp(34));
            exact(vol, colWi, Ui.dp(36));
            int smallBtn = wide ? Math.min(Ui.dp(44), Math.max(Ui.dp(36), (int) (colWi * 0.16f))) : Ui.dp(42);
            for (View v : new View[]{lyricsBtn, shuffleBtn, repeatBtn, queueBtn}) exact(v, smallBtn, smallBtn);
            int pillH = Ui.dp(50);
            int pillW = wide ? (smallBtn * 2 + Ui.dp(28)) : Math.min(Ui.dp(324), W - Ui.dp(40));
            exact(actionPill, pillW, pillH);
        }

        /** The vertical pill in the safe column: as thick as the home screen's pills there. */
        private void measureRail() {
            boolean cover = coverRail;
            int thick = Ui.dp(cover ? 54 : 60);
            int btn = Ui.dp(cover ? 42 : 46);
            for (View v : new View[]{lyricsBtn, shuffleBtn, repeatBtn, queueBtn}) exact(v, btn, btn);
            exact(actionPill, thick, railPillLength(btn));
            int n = topButtons().length;
            for (View v : new View[]{star, more, outBtn}) exact(v, btn, btn);
            exact(topPill, thick, btn * n + Ui.dp(8) * (n - 1) + Ui.dp(10) * 2);
        }

        /** Top of the safe column, top to bottom: like (not for device music), output device, more. */
        private View[] topButtons() {
            return Player.local() ? new View[]{outBtn, more} : new View[]{star, outBtn, more};
        }

        private int railPillLength(int btn) { return btn * 4 + Ui.dp(8) * 3 + Ui.dp(10) * 2; }

        private void exact(View v, int w, int h) {
            v.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
        }

        @Override protected void onLayout(boolean ch, int l, int t, int r, int b) {
            int fullW = r - l, H = b - t;
            int rail = railW(fullW, H);
            coverRail = Dock.coverRailFor(fullW, H);
            railNow = rail;
            railed = rail > 0;
            int W = fullW - rail;
            computeSlots(W, H);
            outBtn.setVisibility(GONE);
            topPill.setVisibility(GONE);
            aodBtn.setVisibility(oneui ? VISIBLE : GONE);
            desktopCloseBtn.setVisibility(Ui.desktopUi && !oneui ? VISIBLE : GONE);
            if (oneui) layoutOne(W);
            else if (wide) layoutWide(W);
            else layoutCardStyle(W);
            if (railed) placeRail(fullW, H);
            if (oneui) place(hearts, (star.getLeft() + star.getRight() - hearts.getMeasuredWidth()) / 2, (star.getTop() + star.getBottom()) / 2 - hearts.getMeasuredHeight());
            applyMode();
        }

        /** B1B6: lyrics · shuffle · repeat · queue stacked in the right-hand safe column, low enough for the thumb. */
        private void placeRail(int fullW, int H) {
            boolean cover = coverRail;
            int pw = actionPill.getMeasuredWidth(), ph = actionPill.getMeasuredHeight();
            int px = fullW - Ui.dp(cover ? 12 : 20) - pw;
            int bottom = Math.min(H - Ui.navInset - Ui.dp(16), (int) bottomY + pw / 2);
            int py = Math.max(Math.max(Ui.statusInset, Ui.captionInset) + Ui.dp(60), bottom - ph);
            actionPill.setVisibility(VISIBLE);
            place(actionPill, px, py);
            View[] btns = {lyricsBtn, shuffleBtn, repeatBtn, queueBtn};
            int btn = lyricsBtn.getMeasuredWidth();
            int y = py + Ui.dp(10);
            for (View v : btns) {
                place(v, px + (pw - btn) / 2, y);
                y += btn + Ui.dp(8);
            }
            placeRailTop(fullW, px, pw, py);
        }

        /** Like · output · more at the top of the column, level with the cover; the output chip under the cover goes. */
        private void placeRailTop(int fullW, int px, int pw, int bottomPillTop) {
            View[] btns = topButtons();
            int th = topPill.getMeasuredHeight();
            int ty = Math.max(Math.max(Ui.statusInset, Ui.captionInset) + Ui.dp(16), (int) artBig.top);
            ty = Math.min(ty, bottomPillTop - Ui.dp(12) - th);
            topPill.setVisibility(VISIBLE);
            place(topPill, px, ty);
            int btn = outBtn.getMeasuredWidth();
            int y = ty + Ui.dp(10);
            for (View v : btns) {
                if (v != star || !Player.local()) v.setVisibility(VISIBLE);
                place(v, px + (pw - btn) / 2, y);
                y += btn + Ui.dp(8);
            }
            if (Player.local()) place(star, px + (pw - btn) / 2, ty);   // invisible; kept out of the title's way
            chip.setVisibility(INVISIBLE);
            syncOutIcon(false);
        }

        /** Prism (A) look on a phone-shaped screen. */
        private void layoutCardStyle(int W) {
            int side = Ui.dp(28);
            place(handle, (W - handle.getMeasuredWidth()) / 2, Ui.statusInset + Ui.dp(Ui.cover() ? 7 : 14));
            place(title, side, (int) titleBigY);
            place(sourceBadge, side, (int) titleBigY + Ui.dp(34));
            place(artist, side + Ui.dp(25), (int) titleBigY + Ui.dp(30));
            place(strip, side, (int) stripY);
            place(star, W - side - Ui.dp(76), (int) titleBigY + Ui.dp(6));
            place(more, W - side - Ui.dp(36), (int) titleBigY + Ui.dp(6));
            place(seek, side - Ui.dp(8), (int) seekY - Ui.dp(13));
            place(elapsed, side, (int) timesY);
            place(formatLine, (W - formatLine.getMeasuredWidth()) / 2, (int) timesY);
            place(remain, W - side - Ui.dp(70), (int) timesY);
            if (fullscreenCover && mode < 0.5f) {
                place(chip, (W - chip.getMeasuredWidth()) / 2, (int) underY - Ui.dp(2));
                chip.setVisibility(INVISIBLE);
                audioBadge.setVisibility(INVISIBLE);
            } else {
                place(chip, (W - chip.getMeasuredWidth()) / 2, (int) underY - Ui.dp(2));
                chip.setVisibility(VISIBLE);
                audioBadge.setVisibility(VISIBLE);
            }
            // A style: place codec / Bit-Perfect Assist badge cleanly centred right below the album cover (original 9.5.16 position)
            int pillT = placeControls(W);
            placeVolume(side, (int) (ctrlY + Ui.dpf(46)), railed ? (int) bottomY + Ui.dp(16) : pillT - Ui.dp(4));
            place(panelHost, 0, (int) panelRect.top);
        }

        private int placeControls(int W) {
            place(audioBadge, (W - audioBadge.getMeasuredWidth()) / 2, (int) (artBig.bottom + Ui.dpf(9)));
            int cy = (int) ctrlY;
            int gap = Math.min(Ui.dp(108), W / 4);
            place(prev, W / 2 - gap - Ui.dp(36), cy - Ui.dp(36));
            place(play, W / 2 - Ui.dp(42), cy - Ui.dp(42));
            place(next, W / 2 + gap - Ui.dp(36), cy - Ui.dp(36));
            actionPill.setVisibility(VISIBLE);
            int pillW = actionPill.getMeasuredWidth(), pillH = actionPill.getMeasuredHeight();
            int pillL = (W - pillW) / 2, pillT = (int) bottomY - pillH / 2;
            place(actionPill, pillL, pillT);
            int btnS = lyricsBtn.getMeasuredWidth();
            int by = (int) bottomY - btnS / 2;
            // A style: lyrics · shuffle · repeat · queue evenly grouped inside the floating Liquid Glass pill
            int innerPad = Ui.dp(14);
            int usable = Math.max(btnS * 4, pillW - innerPad * 2);
            int step = (usable - btnS) / 3;
            int x0 = pillL + (pillW - usable) / 2;
            place(lyricsBtn, x0, by);
            place(shuffleBtn, x0 + step, by);
            place(repeatBtn, x0 + step * 2, by);
            place(queueBtn, x0 + usable - btnS, by);
            return pillT;
        }

        /** Volume bar between the controls and the bottom row — strictly clamped so it never overlaps bottomRowTop. */
        private void placeVolume(int x, int minTop, int bottomRowTop) {
            int h = vol.getMeasuredHeight();
            int maxTop = bottomRowTop - h - Ui.dp(4);
            int avail = bottomRowTop - minTop;
            int y = avail >= h + Ui.dp(4) ? (minTop + (avail - h) / 2) : Math.max(minTop - Ui.dp(4), maxTop);
            y = Math.min(y, maxTop);
            boolean fits = (bottomRowTop - minTop) >= Ui.dp(26);
            vol.setVisibility(fits ? VISIBLE : INVISIBLE);
            place(vol, x, y);
        }

        private void centre(View v, float x, float y) { place(v, Math.round(x - v.getMeasuredWidth() / 2f), Math.round(y - v.getMeasuredHeight() / 2f)); }

        /** G style, on every screen: bar, cover, words, small buttons, seek bar and times, big buttons, volume. */
        private void layoutOne(int W) {
            OnePlaces p = onePlaces;
            place(handle, 0, 0);
            float barY = p.bar.centerY(), half = Ui.dpf(24), x = W - Ui.dpf(4) - half;
            centre(closeBtn, Ui.dpf(4) + half, barY);
            View[] right = railed ? new View[]{addBtn, soundBtn, aodBtn} : new View[]{more, soundBtn, aodBtn};
            for (View v : right) { centre(v, x, barY); x -= half * 2; }
            centre(sourceBadge, (p.info.left + p.info.right) / 2f, barY);
            place(title, Math.round(p.info.left), Math.round(p.info.top) - Ui.dp(2));
            place(artist, Math.round(p.info.left), Math.round(p.info.top) + Ui.dp(27));
            strip.setVisibility(p.options.top - p.info.bottom >= Ui.dpf(38) ? VISIBLE : INVISIBLE);
            place(strip, Math.round(p.info.left), Math.round(stripY));
            centre(seek, p.seek.centerX(), p.seek.centerY());
            int ends = Ui.dp(OnePlaces.SEEK_SIDE), ty = Math.round(p.timesTop);
            place(elapsed, Math.round(p.seek.left) + ends, ty);
            place(remain, Math.round(p.seek.right) - ends - remain.getMeasuredWidth(), ty);
            place(formatLine, Math.round(p.seek.centerX() - formatLine.getMeasuredWidth() / 2f), ty);
            // without a row of its own the output's format takes the song's place between the times
            boolean shares = !p.statusAlone && audioBadge.hasText() && audioBadge.getVisibility() == VISIBLE;
            formatLine.setVisibility(shares ? INVISIBLE : VISIBLE);
            place(audioBadge, Math.round(p.seek.centerX() - audioBadge.getMeasuredWidth() / 2f), shares ? ty - Ui.dp(2) : ty + Ui.dp(18));
            place(chip, Math.round(p.seek.centerX()), ty);
            chip.setVisibility(GONE);
            actionPill.setVisibility(GONE);
            outBtn.setVisibility(VISIBLE);
            addBtn.setVisibility(VISIBLE);
            float ty2 = p.transport.centerY(), oy = p.options.centerY();
            if (railed) {
                // three buttons around the middle; the others are in the safe column
                centre(prev, OnePlaces.fifth(p.transport, 1), ty2);
                centre(play, OnePlaces.fifth(p.transport, 2), ty2);
                centre(next, OnePlaces.fifth(p.transport, 3), ty2);
            } else {
                View[] big = {shuffleBtn, prev, play, next, repeatBtn}, small = {queueBtn, lyricsBtn, star, outBtn, addBtn};
                for (int i = 0; i < 5; i++) centre(big[i], OnePlaces.fifth(p.transport, i), ty2);
                // a song on this device has no like: the others share the row
                boolean likes = star.getVisibility() == VISIBLE;
                int n = likes ? 5 : 4, at = 0;
                for (View v : small) {
                    if (v == star && !likes) { place(star, Math.round(p.options.left), Math.round(oy) - star.getMeasuredHeight() / 2); continue; }
                    centre(v, likes ? OnePlaces.fifth(p.options, at) : p.options.left + p.options.width() * (at + 0.5f) / n, oy);
                    at++;
                }
            }
            vol.setVisibility(VISIBLE);
            place(vol, Math.round(p.volume.left), Math.round(p.volume.top));
            place(panelHost, Math.round(panelRect.left), Math.round(panelRect.top));
            place(hearts, 0, 0);
        }

        private void place(View v, int x, int y) { v.layout(x, y, x + v.getMeasuredWidth(), y + v.getMeasuredHeight()); }

        /** Unfolded foldable / tablet two-pane layout: cover + controls on left, lyrics/queue on right. */
        private void layoutWide(int W) {
            int x = (int) colX, cw = (int) colW;
            int topSafe = Math.max(Ui.statusInset, Ui.captionInset);
            // the grabber always sits centred above the cover (it follows the cover as it slides)
            place(handle, (int) (colX + colW / 2f - handle.getMeasuredWidth() / 2f), topSafe + Ui.dp(14));
            if (Ui.desktopUi) {
                place(desktopCloseBtn, Ui.dp(20), topSafe + Ui.dp(10));
            }
            placeWideTitle(x, cw);
            place(strip, x, (int) stripY);
            place(elapsed, x, (int) timesY);
            place(formatLine, x + (cw - formatLine.getMeasuredWidth()) / 2, (int) timesY);
            place(remain, x + cw - remain.getMeasuredWidth(), (int) timesY);
            place(audioBadge, x + (cw - audioBadge.getMeasuredWidth()) / 2, (int) (slotBottom + Ui.dpf(7)));
            int cy = (int) ctrlY, mid = x + cw / 2;
            int step = Math.min(Ui.dp(88), Math.max(Ui.dp(46), (cw - Ui.dp(16)) / 4));
            place(shuffleBtn, Math.max(x - Ui.dp(4), mid - step * 2 - shuffleBtn.getMeasuredWidth() / 2), cy - shuffleBtn.getMeasuredHeight() / 2);
            place(prev, mid - step - prev.getMeasuredWidth() / 2, cy - prev.getMeasuredHeight() / 2);
            place(play, mid - play.getMeasuredWidth() / 2, cy - play.getMeasuredHeight() / 2);
            place(next, mid + step - next.getMeasuredWidth() / 2, cy - next.getMeasuredHeight() / 2);
            place(repeatBtn, Math.min(x + cw - repeatBtn.getMeasuredWidth() + Ui.dp(4), mid + step * 2 - repeatBtn.getMeasuredWidth() / 2), cy - repeatBtn.getMeasuredHeight() / 2);
            int btnS = lyricsBtn.getMeasuredHeight();
            int by = (int) bottomY - btnS / 2;
            placeWideActionPill(W, btnS, by);
            placeVolume(x, cy + play.getMeasuredHeight() / 2 + Ui.dp(12), by);
            place(panelHost, (int) panelRect.left, (int) panelRect.top);
        }

        private void placeWideTitle(int x, int cw) {
            place(title, x, (int) titleBigY);
            place(sourceBadge, x, (int) titleBigY + Ui.dp(34));
            place(artist, x + Ui.dp(25), (int) titleBigY + Ui.dp(30));
            place(star, x + cw - Ui.dp(80), (int) titleBigY + Ui.dp(6));
            place(more, x + cw - Ui.dp(38), (int) titleBigY + Ui.dp(6));
            place(seek, x - Ui.dp(8), (int) seekY - seek.getMeasuredHeight() / 2);
            place(chip, x + (cw - chip.getMeasuredWidth()) / 2, (int) underY - Ui.dp(2));
        }

        private void placeWideActionPill(int W, int btnS, int by) {
            actionPill.setVisibility(VISIBLE);
            int pillW = actionPill.getMeasuredWidth(), pillH = actionPill.getMeasuredHeight();
            int pillL = W - Ui.dp(30) - pillW;
            place(actionPill, pillL, (int) bottomY - pillH / 2);
            int gap = Math.max(Ui.dp(6), pillW - btnS * 2 - Ui.dp(18));
            int lx = pillL + (pillW - btnS * 2 - gap) / 2;
            place(lyricsBtn, lx, by);
            place(queueBtn, lx + btnS + gap, by);
        }

        @Override protected void dispatchDraw(Canvas c) {
            // follow the container: uniform scale + translation (only visible when content alpha > 0)
            float W = getWidth();
            float s = W > 0 ? rect.width() / W : 1f;
            if (fluid()) {
                // the card carries its controls up with it, unscaled, and they fade in once the bar's own are gone
                float fa = sheetAlpha(openP);
                if (fa <= 0.004f) return;
                int fs = fa >= 0.999f ? c.save() : c.saveLayerAlpha(0, 0, getWidth(), getHeight(), (int) (255 * fa));
                if (openP < 0.999f) c.clipPath(clip);
                c.translate(0, rect.top);
                super.dispatchDraw(c);
                c.restoreToCount(fs);
                return;
            }
            float a = Ui.clamp((openP - 0.55f) / 0.45f, 0f, 1f);
            if (a <= 0.01f) return;
            int sc = c.saveLayerAlpha(0, 0, getWidth(), getHeight(), (int) (255 * a));
            c.translate(rect.left, rect.top + (1f - a) * Ui.dpf(26));
            c.scale(s, s);
            super.dispatchDraw(c);
            c.restoreToCount(sc);
        }
    }

    /** Dynamically adjusts title/artist measured bounds so marquee text never overlaps the Like / More buttons. */
    private void applyTitleBoundsWidth(int targetW) {
        if (targetW <= 0) return;
        if (title.getWidth() != targetW) {
            int l = title.getLeft(), t = title.getTop(), h = Math.max(Ui.dp(30), title.getHeight());
            title.measure(MeasureSpec.makeMeasureSpec(targetW, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
            title.layout(l, t, l + targetW, t + h);
            title.setSelected(true);
        }
        // wide layout (unfolded foldable / tablet) keeps sourceBadge aligned with artist
        int artistW = oneui ? targetW : Math.max(Ui.dp(50), targetW - Ui.dp(25));
        if (artist.getWidth() != artistW) {
            int l = artist.getLeft(), t = artist.getTop(), h = Math.max(Ui.dp(24), artist.getHeight());
            artist.measure(MeasureSpec.makeMeasureSpec(artistW, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
            artist.layout(l, t, l + artistW, t + h);
            artist.setSelected(true);
        }
    }

    /** Translation applyMode() gives the title / artist, the Android style's blur-in rise, and directional track-switch slide. */
    private float titleTy, artistTy, titleRise, artistRise;
    private float titleSlideX, artistSlideX;
    private ValueAnimator titleSlideAnim, artistSlideAnim;
    private int pendingTrackDir = 1, swapDir = 1;

    private void applyMode() {
        layoutMode();
        applySlide();
    }

    /** Positions that interpolate between the artwork layout and the panel layout. */
    private void layoutMode() {
        if (oneui) { layoutOneMode(); return; }
        if (applyWideMode(Gravity.START | Gravity.CENTER_VERTICAL)) return;
        float k = mode;
        fadeDeviceRow(k);
        float tx = Ui.lerp(0, artSmall.left + smallArtW() + Ui.dpf(14) - Ui.dpf(28), k);
        float ty = Ui.lerp(0, titleSmallY - titleBigY, k);
        float s = Ui.lerp(1f, 0.82f, k);
        int W = getWidth();
        fitTitleWidth(W, tx, s, k);
        title.setPivotX(0); title.setPivotY(0);
        artist.setPivotX(0); artist.setPivotY(0);
        title.setScaleX(s); title.setScaleY(s);
        artist.setScaleX(s); artist.setScaleY(s);
        titleTy = ty;
        artistTy = ty - Ui.dpf(6) * k;
        title.setTranslationX(tx + titleSlideX); title.setTranslationY(titleTy + titleRise);
        artist.setTranslationX(tx - Ui.dpf(25) * (1f - s) + artistSlideX);
        artist.setTranslationY(artistTy + artistRise);
        applyPanelToControls(s, tx, ty, k);
        strip.setSourceMode(panel == 1 && k > 0.5f);
        applyImmersion();
        invalidate();
    }

    /** How much of the title is there on its way between the page's middle and the row over the lyrics. */
    private float headFade = 1f;
    private static final float INFO_GONE = 0.4f, HEAD_FROM = 0.7f;

    /** G style: the words leave the middle of the page and come back beside the small cover; the buttons stay. */
    private void layoutOneMode() {
        float k = wide ? 0f : mode;
        boolean head = k >= (INFO_GONE + HEAD_FROM) / 2f;
        RectF info = onePlaces.info;
        float tx = head ? artSmall.left + smallArtW() + Ui.dpf(14) - info.left : 0f;
        float ty = head ? titleSmallY - info.top : fullscreenCover ? 0f : (onePlaces.infoPaused - info.top) * pauseK * (1f - wideK);
        applyTitleBoundsWidth(head ? Math.max(Ui.dp(80), Math.round(getWidth() - railNow - Ui.dpf(20) - info.left - tx)) : baseTitleW);
        int grav = head ? Gravity.START | Gravity.CENTER_VERTICAL : Gravity.CENTER;
        for (TextView v : new TextView[]{title, artist}) {
            if (v.getGravity() != grav) v.setGravity(grav);
            v.setScaleX(1f); v.setScaleY(1f);
        }
        float seen = k < INFO_GONE ? 1f - k / INFO_GONE : Ui.clamp((k - HEAD_FROM) / (1f - HEAD_FROM), 0f, 1f);
        if (seen != headFade) {
            headFade = seen;
            title.setAlpha(seen);
            artist.setAlpha(seen);
        }
        titleTy = artistTy = ty;
        title.setTranslationX(tx + titleSlideX); title.setTranslationY(ty + titleRise);
        artist.setTranslationX(tx + artistSlideX); artist.setTranslationY(ty + artistRise);
        for (View v : new View[]{sourceBadge, star, more, aodBtn, outBtn}) {
            v.setTranslationX(0f); v.setTranslationY(0f);
            if (!GlassMenu.isSourceHidden(v)) { v.setScaleX(1f); v.setScaleY(1f); v.setAlpha(1f); }
        }
        sourceBadge.setVisibility(VISIBLE);
        if (!GlassMenu.isSourceHidden(audioBadge) && audioBadge.hasText()) { audioBadge.setAlpha(1f); audioBadge.setVisibility(VISIBLE); }
        if (wide) panelHost.setAlpha(sideK);
        else panelHost.setAlpha(Ui.clamp((k - HEAD_FROM) / (1f - HEAD_FROM), 0f, 1f));
        panelHost.setTranslationY(0f);
        strip.setSourceMode(false);
        applyImmersion();
        if (immK <= 0f || wide) strip.setAlpha(1f - Ui.clamp(k / INFO_GONE, 0f, 1f));
        invalidate();
    }

    private boolean applyWideMode(int wantGrav) {
        if (wide) {
            applyTitleBoundsWidth(baseTitleW);
            title.setGravity(wantGrav);
            artist.setGravity(wantGrav);
            for (View v : new View[]{title, artist, sourceBadge, star, more, aodBtn}) {
                v.setTranslationX(0); v.setTranslationY(0);
                if (!GlassMenu.isSourceHidden(v)) { v.setScaleX(1f); v.setScaleY(1f); }
            }
            titleTy = 0f; artistTy = 0f;
            title.setTranslationX(titleSlideX);
            artist.setTranslationX(artistSlideX);
            title.setTranslationY(titleRise);
            artist.setTranslationY(artistRise);
            sourceBadge.setAlpha(1f); sourceBadge.setVisibility(VISIBLE);
            if (!railed && !GlassMenu.isSourceHidden(chip)) { chip.setAlpha(1f); chip.setVisibility(VISIBLE); }
            if (!GlassMenu.isSourceHidden(aodBtn)) aodBtn.setAlpha(1f);
            panelHost.setTranslationY(0);
            panelHost.setAlpha(panel == 0 ? 0f : 1f);
            strip.setSourceMode(panel == 1);
            applyImmersion();
            invalidate();
            return true;
        }
        return false;
    }

    private void fadeDeviceRow(float k) {
        boolean fsHidden = fullscreenCover && !wide && k < 0.5f;
        if (!railed && !GlassMenu.isSourceHidden(chip)) {
            chip.setAlpha(fsHidden ? 0f : 1f);
            chip.setVisibility(fsHidden ? INVISIBLE : VISIBLE);
        }
        if (!GlassMenu.isSourceHidden(audioBadge) && audioBadge.hasText()) {
            float badgeA = fsHidden ? 0f : 1f - Ui.clamp(k * 1.6f, 0f, 1f);
            audioBadge.setAlpha(badgeA);
            audioBadge.setVisibility(badgeA < 0.02f ? INVISIBLE : VISIBLE);
        }
        outBtn.setAlpha(1f);
        if (!GlassMenu.isSourceHidden(aodBtn)) aodBtn.setAlpha(1f);
        int curGrav = Gravity.START | Gravity.CENTER_VERTICAL;
        if (title.getGravity() != curGrav) {
            title.setGravity(curGrav);
            artist.setGravity(curGrav);
        }
    }

    private void fitTitleWidth(int W, float tx, float s, float k) {
        if (baseTitleW > 0 && W > 0) {
            float rightBtnLeft = railed ? W - railNow
                    : (!Player.local() && star.getLeft() > 0) ? star.getLeft()
                    : (more.getLeft() > 0 ? more.getLeft() : (W - Ui.dpf(64)));
            float rightLimit = rightBtnLeft - Ui.dpf(10);
            float visLeft = title.getLeft() + tx;
            float availVisW = Math.max(Ui.dpf(60), rightLimit - visLeft);
            applyTitleBoundsWidth(Math.min(baseTitleW, Math.max(Ui.dp(60), (int) Math.floor(availVisW / Math.max(0.5f, s)))));
        }
    }

    private void applyPanelToControls(float s, float tx, float ty, float k) {
        sourceBadge.setVisibility(VISIBLE);
        sourceBadge.setAlpha(1f);
        sourceBadge.setPivotX(0); sourceBadge.setPivotY(0);
        sourceBadge.setScaleX(s); sourceBadge.setScaleY(s);
        sourceBadge.setTranslationX(tx);
        sourceBadge.setTranslationY(ty - Ui.dpf(6) * k);
        star.setTranslationY(railed ? 0f : ty + Ui.dpf(2) * k);
        more.setTranslationY(railed ? 0f : ty + Ui.dpf(2) * k);
        if (fluid()) {
            // the list arrives once the cover has reached the header, and is gone before it leaves
            panelHost.setAlpha(Ui.clamp(panel == 0 ? (k - 0.88f) / 0.12f : (k - 0.8f) / 0.2f, 0f, 1f));
            panelHost.setTranslationY(0f);
        } else {
            panelHost.setAlpha(Ui.clamp((k - 0.35f) / 0.65f, 0f, 1f));
            panelHost.setTranslationY((1f - k) * Ui.dpf(30));
        }
    }

    // ---------------------------------------------------------------- B1A1: lyrics immersion
    /** Controls under the lyrics: slid down and faded together while the lyrics pane takes the whole screen. */
    private View[] immersiveViews() {
        if (railed) return new View[]{strip, seek, elapsed, remain, formatLine, prev, play, next, vol};   // the safe column stays put
        if (oneui) return new View[]{strip, seek, elapsed, remain, formatLine, prev, play, next, vol, lyricsBtn, shuffleBtn, repeatBtn, queueBtn, star, outBtn, addBtn};
        return new View[]{strip, seek, elapsed, remain, formatLine, prev, play, next, vol, actionPill, lyricsBtn, shuffleBtn, repeatBtn, queueBtn};
    }

    private void applyImmersion() {
        float k = wide ? 0f : immK;
        float dist = Math.max(Ui.dpf(120), getHeight() - stripY + Ui.dpf(30));
        for (View v : immersiveViews()) {
            if (v == null) continue;
            v.setTranslationY(dist * k * k * (3f - 2f * k));
            if (!GlassMenu.isSourceHidden(v)) v.setAlpha(1f - Ui.clamp(k * 1.4f, 0f, 1f));
        }
        if (!oneui && chip != null && !GlassMenu.isSourceHidden(chip)) chip.setTranslationY(dist * k);
        if (oneui && audioBadge != null) audioBadge.setTranslationY(dist * k);
    }

    /** Lyrics / queue pane, phone layout: slide the controls away (true) or bring them back (false). */
    void setImmersive(boolean on) {
        if (wide || panel == 0) on = false;
        if (on == immOn && (immAnim == null || !immAnim.isRunning())) {
            if ((on ? 1f : 0f) == immK) return;
        }
        immOn = on;
        if (immAnim != null) immAnim.cancel();
        immAnim = Ui.animate(immK, on ? 1f : 0f, oneui ? 300 : on ? 620 : 460, oneui ? One.SOFT : Ui.EMPHASIZED, a -> {
            immK = (float) a.getAnimatedValue();
            applyImmersion();
            content.requestLayout();
            invalidate();
        });
    }

    private void lyricActivity() { lyricActiveMs = SystemClock.uptimeMillis(); }

    // ---------------------------------------------------------------- drawing
    /** Mirror of this screen, so glass menus opened over the player can refract it (like Backdrop). */
    final android.graphics.RenderNode node = new android.graphics.RenderNode("now-playing");
    boolean recorded;
    /** Counts the frames of this screen, so a menu above it knows when to draw again. */
    long drawSeq;
    /** Background + artwork mirror (without controls) so floating glass chips inside the player refract it. */
    private final android.graphics.RenderNode bgNode = new android.graphics.RenderNode("np-bg");
    private boolean bgRecorded;

    @Override public void draw(Canvas canvas) {
        if (!canvas.isHardwareAccelerated()) { super.draw(canvas); recorded = false; return; }
        node.setPosition(0, 0, getWidth(), getHeight());
        android.graphics.RecordingCanvas rc = node.beginRecording(getWidth(), getHeight());
        try { super.draw(rc); } finally { node.endRecording(); }
        recorded = true;
        drawSeq++;
        canvas.drawRenderNode(node);
    }

    /** A style: how solid the controls are; the bar's own title and buttons have left before they show. */
    private float sheetAlpha(float p) { return oneui ? Ui.clamp((p - 0.6f) / 0.4f, 0f, 1f) : Ui.clamp((p - 0.22f) / 0.6f, 0f, 1f); }

    @Override protected void dispatchDraw(Canvas c) {
        int W = getWidth(), H = getHeight();
        if (W == 0) return;
        float p = openP;
        boolean fl = fluid();
        float radius = layoutCard(W, H, p);
        float artRadius = layoutArt(W, p, fl);

        if (fl && p < 0.999f) c.drawColor(Ui.alpha(0xFF000000, 0.32f * p));
        boolean whole = coversAll() && radius <= 0f;   // B1F1: nothing to cut off
        if (!whole) {
            clip.reset();
            clip.addRoundRect(rect, radius, radius, Path.Direction.CW);
        }
        float bgMix = oneui ? One.EVEN.getInterpolation(Ui.clamp(p, 0f, 1f)) : fl ? Ui.clamp((p - 0.06f) / 0.42f, 0f, 1f) : Ui.clamp((p - 0.12f) / 0.5f, 0f, 1f);
        // not clipped: the glass has the card's shape itself, and its edge must look like the music bar's
        drawBarSurface(bgMix, radius, fl, c);
        int save = c.save();
        if (!whole) c.clipPath(clip);
        drawStageSurface(bgMix, fl, c, W, H, artRadius, whole);
        if (fl && barCarried) dock.drawCarriedRow(c, rect.top - miniR.top, oneui ? 1f - One.SOFT.getInterpolation(Ui.clamp(p, 0f, 1f)) : 1f - Ui.clamp(p / 0.1f, 0f, 1f));
        c.restoreToCount(save);
        super.dispatchDraw(c);
        if (ovDockP > 0.01f || ovDragActive || ovSucking || ovEatActive) drawOverrideDragDock(c);
        if (ovRecvBadgeP > 0.01f) drawOverrideReceiveBadge(c);
        keepDrawing(p, bgMix);
    }

    /** B1F1: fully open and not being dragged: no pixel of the page behind can be seen. */
    boolean coversAll() { return getVisibility() == VISIBLE && openP >= 0.999f && dragY <= 0f && getAlpha() >= 1f; }

    /** Places the card between the bar and the (possibly dragged) full screen; returns its corner radius. */
    private float layoutCard(int W, int H, float p) {
        // dragged full-screen rect
        float dragK = Ui.clamp(dragY / H, 0f, 1f);
        float s = 1f - 0.12f * dragK;
        full.set(W * (1 - s) / 2f, dragY, W - W * (1 - s) / 2f, dragY + H * s);
        rect.set(Ui.lerp(miniR.left, full.left, p), Ui.lerp(miniR.top, full.top, p),
                Ui.lerp(miniR.right, full.right, p), Ui.lerp(miniR.bottom, full.bottom, p));
        float endRadius = Ui.clamp(dragY / Ui.dpf(40), 0f, 1f) * Ui.dpf(38);
        float radius = Ui.lerp(miniR.height() / 2f, Math.max(endRadius, Ui.dpf(38) * (1f - p) * 1.4f), Ui.clamp(p * 1.2f, 0f, 1f));
        if (oneui) radius = miniR.height() / 2f * (1f - Ui.clamp((p - 0.8f) / 0.2f, 0f, 1f));   // a pill all the way up, square only at the end
        if (p >= 0.999f) radius = endRadius;
        return radius;
    }

    /** Places the cover: its target in full-screen coordinates, mapped into the card; returns its corner radius. */
    private final RectF mapped = new RectF();

    private float layoutArt(int W, float p, boolean fl) {
        // artwork target in full-screen coordinates, then mapped into the (possibly dragged) container
        float sc = W > 0 ? rect.width() / W : 1f;
        coverBox(tmp);
        // Exempt fullscreen cover from paused artScale shrink so top/side edges stay flush edge-to-edge
        float ps = fullscreenCover || oneui ? 1f : Ui.lerp(artScale.value, 1f, Math.max(mode, wideK));   // a paused video's picture keeps its size
        float cx = tmp.centerX(), cy = tmp.centerY(), hw = tmp.width() / 2f * ps, hh = tmp.height() / 2f * ps;
        tmp.set(cx - hw, cy - hh, cx + hw, cy + hh);
        if (!oneTravel()) tmp.offset(nudge.value, 0f);
        mapped.set(rect.left + tmp.left * sc, rect.top + tmp.top * sc, rect.left + tmp.right * sc, rect.top + tmp.bottom * sc);
        float ap = Ui.clamp(p * 1.08f, 0f, 1f);
        if (fl) {
            // one straight line from the bar to its place, always inside the card that grows around it
            mapped.set(tmp);
            ap = p;
        }
        art.set(Ui.lerp(miniArt.left, mapped.left, ap), Ui.lerp(miniArt.top, mapped.top, ap),
                Ui.lerp(miniArt.right, mapped.right, ap), Ui.lerp(miniArt.bottom, mapped.bottom, ap));
        float openRad = fullscreenCover ? (wide ? 0f : Ui.lerp(0f, Ui.dpf(8), mode))
                : (fl ? Ui.lerp(Ui.dpf(12), Ui.dpf(8), mode) : Ui.dpf(mode > 0.5f ? 8 : 12));
        return Ui.lerp(oneui ? dock.miniArtRadius() : Ui.dpf(7), openRad, ap);
    }

    private long bgFrameSeq;

    /** The pills are glass over the background, so they are drawn in the same frame as it, never in one of their own. */
    @Override public void invalidate() {
        super.invalidate();
        if (openP <= 0f) return;
        if (actionPill != null && actionPill.getVisibility() == VISIBLE) actionPill.invalidate();
        if (topPill != null && topPill.getVisibility() == VISIBLE) topPill.invalidate();
    }

    private void keepDrawing(float p, float bgMix) {
        // morphing: every frame; fully open: freeze when AOD is open, paused, or hidden to save GPU/battery
        // never invalidate anything directly while drawing: that asks for the next frame right away, without end
        if (p > 0 && p < 1 || dragY > 0 || ovDragActive || ovSucking || ovEatActive || ovHoverSpring.running
                || (ovWaveP > 0.01f && ovWaveP < 0.99f) || ovRecvBadgeP > 0.01f) postInvalidateOnAnimation();
        else if (bgMix > 0 && !aodFrozen && isShown() && ((Player.playing && !Power.saving()) || palMix < 0.999f))
            drawLightAgain();
    }

    private long lightDue;

    /** The drifting light at ~30 frames a second (ten were seen as steps); drawing for another reason starts no second beat. */
    private void drawLightAgain() {
        long now = SystemClock.uptimeMillis();
        if (now < lightDue) return;
        long wait = Power.saving() ? Power.next(Power.SLOW) : Power.smooth(this, 2);
        lightDue = now + wait;
        postInvalidateDelayed(wait);
    }

    private void drawBarSurface(float bgMix, float radius, boolean fl, Canvas c) {
        if (bgMix >= 1f) return;
        if (oneui) {
            // the pill's own glass and colour first; within the first steps its colour closes over the page behind
            float k = Ui.clamp(openP / 0.04f, 0f, 1f), ground = k * k * (3f - 2f * k);
            if (ground < 1f) {
                glass.shapes(rect, radius, null, 0, null, 0);
                dock.miniMaterial(glass);
                glass.shadowAlpha = 0f;   // the dock draws it
                glass.alpha = 1f;
                glass.draw(c, this, main.backdrop);
                dock.bar().drawFill(c, rect, radius, 1f);
            }
            int fill = dock.bar().fillColor();
            bgPaint.setShader(null);
            bgPaint.setColor(Ui.alpha(Ui.mix(One.page(), fill | 0xFF000000, (fill >>> 24) / 255f), ground));
            c.drawRoundRect(rect, radius, radius, bgPaint);
            return;
        }
        glass.shapes(rect, radius, null, 0, null, 0);
        // the music bar's own glass, thickening only as far as the player's background already covers it: what can
        // be seen of it changes evenly all the way and is the bar itself, to the last pixel, when the card lands
        dock.miniMaterial(glass);
        float gk = bgMix * bgMix * (3f - 2f * bgMix);
        glass.tint = Ui.mix(glass.tint, Ui.dark ? 0xA61C1C1E : 0xB8FFFFFF, gk);
        glass.blurDp = Ui.lerp(glass.blurDp, 16f, gk);
        glass.refractDp = Ui.lerp(glass.refractDp, 10f, gk);
        glass.edgeDp = Ui.lerp(glass.edgeDp, 20f, gk);
        glass.rim = Ui.lerp(glass.rim, 0.25f, gk);
        glass.pressAmt *= 1f - gk;
        glass.shadowAlpha = fl ? 0f : glass.shadowAlpha * (1f - gk);   // A style: the dock draws it, under the tab bar
        glass.alpha = 1f;
        glass.draw(c, this, main.backdrop);
    }

    private void drawStageSurface(float bgMix, boolean fl, Canvas c, int W, int H, float artRadius, boolean whole) {
        if ((bgMix > 0f || fl) && c.isHardwareAccelerated()) {
            bgNode.setPosition(0, 0, W, H);
            android.graphics.RecordingCanvas brc = bgNode.beginRecording(W, H);
            try {
                int bsave = brc.save();
                if (!whole) brc.clipPath(clip);
                if (bgMix > 0f) drawBackground(brc, bgMix);
                if (aodHideControls < 0.99f && !ovDragActive) drawArt(brc, artRadius);
                if (ovWaveP > 0.01f && ovWaveP < 0.99f) drawOverrideBorderWave(brc, artRadius);
                brc.restoreToCount(bsave);
            } finally {
                bgNode.endRecording();
            }
            bgRecorded = true;
            bgFrameSeq++;
            c.drawRenderNode(bgNode);
        } else {
            bgRecorded = false;
            if (bgMix > 0f) drawBackground(c, bgMix);
            // artwork
            if (aodHideControls < 0.99f && !ovDragActive) drawArt(c, artRadius);
            if (ovWaveP > 0.01f && ovWaveP < 0.99f) drawOverrideBorderWave(c, artRadius);
        }
    }

    private final Paint artBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Matrix artBgM = new Matrix();
    private Bitmap softArt;
    private Bitmap softFor;
    private RadialGradient vignette;
    private float vignetteW, vignetteH;
    private int vignetteDim;

    /** Pre-blurred cover, built once per song: shrink hard, grow back with filtering (cheap, smooth). */
    private Bitmap soft() {
        if (artBmp == null) return null;
        if (softFor == artBmp && softArt != null) return softArt;
        Bitmap tiny = Bitmap.createScaledBitmap(artBmp, 24, 24, true);
        Bitmap mid = Bitmap.createScaledBitmap(tiny, 96, 96, true);
        Bitmap tiny2 = Bitmap.createScaledBitmap(mid, 32, 32, true);
        Bitmap plain = Bitmap.createScaledBitmap(tiny2, 160, 160, true);
        if (tiny != artBmp && tiny != plain) tiny.recycle();
        if (mid != artBmp && mid != plain) mid.recycle();
        if (tiny2 != artBmp && tiny2 != plain) tiny2.recycle();
        softFor = artBmp;
        android.graphics.ColorMatrix cm = new android.graphics.ColorMatrix();
        cm.setSaturation(1.45f);
        float k = 1.12f, b = -0.06f * 255f;
        cm.postConcat(new android.graphics.ColorMatrix(new float[]{k, 0, 0, 0, b, 0, k, 0, 0, b, 0, 0, k, 0, b, 0, 0, 0, 1, 0}));
        // B1F1: made vivid once here, not for every pixel of the screen in every frame
        softArt = Bitmap.createBitmap(plain.getWidth(), plain.getHeight(), Bitmap.Config.ARGB_8888);
        softArt.setHasAlpha(plain.hasAlpha());
        Paint vivid = new Paint();
        vivid.setColorFilter(new android.graphics.ColorMatrixColorFilter(cm));
        new Canvas(softArt).drawBitmap(plain, 0f, 0f, vivid);
        if (plain != artBmp) plain.recycle();
        return softArt;
    }

    /**
     * Living artwork background: the cover, heavily zoomed and slowly rotating about an off-centre
     * pivot, made more vivid and vignetted. Only a matrix changes per frame.
     */
    private boolean drawArtBackground(Canvas c, float alpha) {
        Bitmap src = soft();
        if (src == null) return false;
        float w = rect.width(), h = rect.height();
        if (w <= 0 || h <= 0) return false;
        double time = bgClockMs() / 1000.0;
        int sc = alpha >= 0.999f ? c.save() : c.saveLayerAlpha(rect.left, rect.top, rect.right, rect.bottom, (int) (255 * alpha));
        c.clipRect(rect);
        float cover = Math.max(w, h) / src.getWidth() * 1.9f;
        artBgM.reset();
        artBgM.postTranslate(-src.getWidth() / 2f, -src.getHeight() / 2f);
        artBgM.postScale(cover, cover);
        artBgM.postRotate((float) Math.toDegrees(time * 0.11));
        // off-centre pivot so the colours sweep across the screen rather than spin in place
        artBgM.postTranslate(rect.left + w * 0.42f + (float) Math.cos(time * 0.07) * w * 0.08f,
                rect.top + h * 0.4f + (float) Math.sin(time * 0.05) * h * 0.06f);
        // the turned picture reaches past every corner, so a colour under it would only be painted over
        if (src.hasAlpha() || Math.max(w, h) * 0.95f < Math.hypot(w * 0.66f, h * 0.66f)) c.drawColor(pal[0]);
        if (bgSwap < 1f && prevSoft != null) {
            // A style: one song's colours melt into the next one's
            c.drawBitmap(prevSoft, artBgM, artBgPaint);
            artBgPaint.setAlpha((int) (255 * bgSwap));
            c.drawBitmap(src, artBgM, artBgPaint);
            artBgPaint.setAlpha(255);
        } else c.drawBitmap(src, artBgM, artBgPaint);
        drawPrismLight(c, time);
        drawVignette(w, h, c);
        c.restoreToCount(sc);
        return true;
    }

    /** Darker towards the corners, with an even dim over everything: both in one pass over the screen. */
    private void drawVignette(float w, float h, Canvas c) {
        int dim = Ui.mix(0x1F000000, 0x40000000, lightK) >>> 24;
        if (vignette == null || vignetteW != w || vignetteH != h || vignetteDim != dim) {
            vignetteW = w; vignetteH = h; vignetteDim = dim;
            int edge = Math.round(255f - (255f - 0x66) * (255f - dim) / 255f);
            vignette = new RadialGradient(w / 2f, h / 2f, (float) Math.hypot(w, h) * 0.55f, new int[]{dim << 24, dim << 24, edge << 24},
                    new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP);
        }
        c.save();
        c.translate(rect.left, rect.top);
        bgPaint.setColor(0xFF000000);
        bgPaint.setShader(vignette);
        c.drawRect(0, 0, w, h, bgPaint);
        c.restore();
        bgPaint.setShader(null);
    }
    private final int[] bgMixPal = new int[4];
    private static final float[][] BG_BLOBS = {{0.15f, 0.12f, 0.31f, 0f}, {0.85f, 0.3f, 0.23f, 1.7f}, {0.2f, 0.75f, 0.19f, 3.1f}, {0.8f, 0.88f, 0.27f, 4.4f}};
    private LinearGradient bgFallbackGrad;
    private int bgFallbackC0, bgFallbackC3;
    private float bgFallbackL, bgFallbackT, bgFallbackR, bgFallbackB;
    private final RadialGradient[] bgBlobGrads = new RadialGradient[4];
    private final int[] bgBlobCols = new int[4];
    private final Matrix bgBlobM = new Matrix();

    private void drawBackground(Canvas c, float alpha) {
        if (oneui) { stage.draw(c, rect, bgClockMs() / 1000f, alpha); return; }
        if (c.isHardwareAccelerated()) {
            if (Ui.eStyle) {
                AiStyle.playerStage(c, rect, Ui.mix(palFrom[1], pal[1], palMix) | 0xFF000000, Player.playing, bgClockMs() / 1000f, alpha);
                if (palMix < 1f) palMix = Math.min(1f, palMix + 0.03f);
            } else softBg.draw(c, rect, alpha, null, small -> drawLight(small, 1f));
            return;
        }
        drawLight(c, alpha);
    }

    private final SoftLayer softBg = new SoftLayer("np-light");

    private void drawLight(Canvas c, float alpha) {
        if (Ui.eStyle) {
            int es = alpha >= 0.999f ? c.save() : c.saveLayerAlpha(rect.left, rect.top, rect.right, rect.bottom, (int) (255 * alpha));
            c.clipRect(rect);
            AiStyle.playerStage(c, rect, Ui.mix(palFrom[1], pal[1], palMix) | 0xFF000000, Player.playing, bgClockMs() / 1000f, 1f);
            c.restoreToCount(es);
            if (palMix < 1f) palMix = Math.min(1f, palMix + 0.03f);
            return;
        }
        if (drawArtBackground(c, alpha)) return;
        long t = bgClockMs();
        int[] p = bgMixPal;
        for (int i = 0; i < 4; i++) p[i] = Ui.mix(palFrom[i], pal[i], palMix);
        float W = rect.width(), H = rect.height();
        int sc = alpha >= 0.999f ? c.save() : c.saveLayerAlpha(rect.left, rect.top, rect.right, rect.bottom, (int) (255 * alpha));
        if (alpha >= 0.999f) c.clipRect(rect);
        bgPaint.setColor(0xFF000000); // paint alpha multiplies into shaders: reset after last frame's overlay
        if (bgFallbackGrad == null || bgFallbackC0 != p[0] || bgFallbackC3 != p[3]
                || bgFallbackL != rect.left || bgFallbackT != rect.top || bgFallbackR != rect.right || bgFallbackB != rect.bottom) {
            bgFallbackC0 = p[0]; bgFallbackC3 = p[3];
            bgFallbackL = rect.left; bgFallbackT = rect.top; bgFallbackR = rect.right; bgFallbackB = rect.bottom;
            bgFallbackGrad = new LinearGradient(rect.left, rect.top, rect.right, rect.bottom, p[0], p[3], Shader.TileMode.CLAMP);
        }
        bgPaint.setShader(bgFallbackGrad);
        c.drawRect(rect, bgPaint);
        double time = t / 1000.0;
        float r = Math.max(W, H) * 0.62f;
        for (int i = 0; i < 4; i++) {
            float[] b = BG_BLOBS[i];
            float bx = rect.left + W * (b[0] + 0.18f * (float) Math.cos(time * b[2] + b[3]));
            float by = rect.top + H * (b[1] + 0.12f * (float) Math.sin(time * b[2] * 0.8 + b[3]));
            int col = p[(i + 1) % 4];
            if (bgBlobGrads[i] == null || bgBlobCols[i] != col) {
                bgBlobCols[i] = col;
                bgBlobGrads[i] = new RadialGradient(0f, 0f, 1f,
                        new int[]{Ui.alpha(col, 0.95f), Ui.alpha(col, 0.45f), Ui.alpha(col, 0f)},
                        new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP);
            }
            bgBlobM.setScale(r, r);
            bgBlobM.postTranslate(bx, by);
            bgBlobGrads[i].setLocalMatrix(bgBlobM);
            bgPaint.setShader(bgBlobGrads[i]);
            c.drawRect(rect, bgPaint);
        }
        bgPaint.setShader(null);
        drawPrismLight(c, time);
        bgPaint.setColor(lightArt ? 0x4D000000 : 0x29000000);
        c.drawRect(rect, bgPaint);
        c.restoreToCount(sc);
        if (palMix < 1f) palMix = Math.min(1f, palMix + 0.03f);
    }

    private static final int[] SIDE_FADE = {0xFF000000, 0xD8000000, 0x73000000, 0x1C000000, 0x00000000};

    private void drawArt(Canvas c, float radius) {
        if (art.width() <= 1 || isRadialOverrideOpen()) return;
        if (ovDestShown > 0.01f && !ovSucking) {
            // Album-art slot displays destination device card when Override handoff is shown
            drawOverrideDestInArtSlot(c, radius);
            return;
        }
        if (ovSucking) return;
        float bgMix = Ui.clamp((openP - 0.3f) / 0.5f, 0f, 1f);
        boolean fsActive = fsCover(mode, 0.85f);
        if (oneui && bgMix > 0.01f && mode < 0.99f && !fsActive && hiResTier > AudioInfo.TIER_NONE && NpuAudio.glowEnabled(getContext())) {
            drawHiResAura(c, radius, bgMix * (1f - mode));
        } else if (!oneui && bgMix > 0.01f && mode < 0.99f && !fsActive) {
            if (hiResTier > AudioInfo.TIER_NONE && NpuAudio.glowEnabled(getContext())) {
                drawHiResAura(c, radius, bgMix * (1f - mode));
            }
            shadow.setShadowLayer(Ui.dpf(26), 0, Ui.dpf(12), Ui.alpha(0xFF000000, 0.35f * bgMix * (1f - mode)));
            c.drawRoundRect(art, radius, radius, shadow);
            shadow.clearShadowLayer();
        }
        if (fsActive) {
            // BitChord artworkBottomFade: HERO_FADE_FRACTION = 0.42f with 12-stop smootherStep DST_IN dissolve
            int sc = c.saveLayer(art.left, art.top, art.right, art.bottom, null);
            drawCoverBitmap(c, radius);
            float h = art.height();
            float shown = wide ? 1f : 1f - mode;
            if (Math.abs(fsMaskH - h) > 0.5f || Math.abs(fsMaskTop - art.top) > 0.5f || Math.abs(fsMaskMode - shown) > 0.01f || fsMaskGrad == null) {
                fsMaskH = h;
                fsMaskTop = art.top;
                fsMaskMode = shown;
                final float fadeFrac = 0.42f;
                for (int i = 0; i <= 12; i++) {
                    float t = i / 12f;
                    float ss = t * t * t * (t * (t * 6f - 15f) + 10f);
                    float a = 1f - shown * ss;
                    fsMaskColors[i] = (Math.round(Ui.clamp(a, 0f, 1f) * 255f) << 24) | 0x000000;
                    fsMaskStops[i] = t;
                }
                fsMaskGrad = new LinearGradient(0f, art.top + h * (1f - fadeFrac), 0f, art.bottom,
                        fsMaskColors, fsMaskStops, Shader.TileMode.CLAMP);
                fsMaskPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
            }
            fsMaskPaint.setShader(fsMaskGrad);
            c.drawRect(art.left, art.top, art.right, oneui ? art.bottom + 1f : art.bottom, fsMaskPaint);
            if (wide && getWidth() - art.right > 1f) {   // towards the lyrics as well
                float start = art.left + art.width() * 0.62f;
                if (fsSideGrad == null || start != fsSideStart || art.right != fsSideEnd) {
                    fsSideStart = start;
                    fsSideEnd = art.right;
                    fsSideGrad = new LinearGradient(start, 0f, art.right, 0f, SIDE_FADE, null, Shader.TileMode.CLAMP);
                }
                fsMaskPaint.setShader(fsSideGrad);
                c.drawRect(art, fsMaskPaint);
            }
            fsMaskPaint.setShader(null);
            c.restoreToCount(sc);
            // Subtle top scrim so status bar & playback hint remain legible on bright covers
            float scrimH = Math.max(Ui.statusInset, Ui.captionInset) + Ui.dpf(56);
            int color = Ui.alpha(0xFF000000, 0.28f * shown);
            if (fsTopGrad == null || art.top != fsTopStart || art.top + scrimH != fsTopEnd || fsTopColor != color) {
                fsTopStart = art.top;
                fsTopEnd = art.top + scrimH;
                fsTopColor = color;
                fsTopGrad = new LinearGradient(0f, fsTopStart, 0f, fsTopEnd, color, 0x00000000, Shader.TileMode.CLAMP);
            }
            bgPaint.setShader(fsTopGrad);
            c.drawRect(art.left, art.top, art.right, Math.min(art.bottom, art.top + scrimH), bgPaint);
            bgPaint.setShader(null);
            if (!oneui && openP > 0.85f && (wide || mode < 0.15f) && Player.track != null) {
                String srcLabel = Player.local() ? getContext().getString(R.string.source_local)
                        : Player.ytm() ? "YouTube Music" : Player.tidal() ? "TIDAL" : "Spotify";
                String hint = getContext().getString(R.string.playing_from, srcLabel);
                fsHintPaint.setTypeface(Ui.medium);
                fsHintPaint.setTextSize(Ui.sp(12.5f));
                fsHintPaint.setTextAlign(Paint.Align.CENTER);
                fsHintPaint.setColor(Ui.alpha(0xFFFFFFFF, 0.84f * shown));
                fsHintPaint.setShadowLayer(Ui.dpf(6), 0f, Ui.dpf(1), 0x88000000);
                float hy = Math.max(Ui.statusInset, Ui.captionInset) + Ui.dpf(34);
                c.drawText(hint, wide ? colX + colW / 2f : (getWidth() - railNow) * 0.5f, hy, fsHintPaint);
                fsHintPaint.clearShadowLayer();
            }
        } else {
            drawCoverBitmap(c, radius);
        }
        drawCoverSpinner(c, radius);
        drawWindLabel(c);
    }

    private final Paint edgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** G style: a hairline that keeps a pale cover apart from a pale page. */
    private void drawCoverEdge(Canvas c, RectF r, float radius) {
        float w = Ui.dpf(1);
        edgePaint.setStyle(Paint.Style.STROKE);
        edgePaint.setStrokeWidth(w);
        edgePaint.setColor(Ui.dark ? 0x2BFFFFFF : 0x1A000000);
        c.drawRoundRect(r.left + w / 2f, r.top + w / 2f, r.right - w / 2f, r.bottom - w / 2f, radius - w / 2f, radius - w / 2f, edgePaint);
    }

    /** G style, upright: the cover itself is pulled aside with the finger, and the next song's follows it in. */
    private boolean oneTravel() { return oneui && !wide && !fullscreenCover && mode < 0.5f; }
    private float travel() { return getWidth() - railNow; }

    /** True when it has drawn the covers: one leaves the page while the other comes in beside it. */
    private boolean drawCoverTravel(Canvas c, float radius) {
        if (!oneTravel()) return false;
        float way = travel();
        if (skipX != 0f) {
            float x = skipX / skipSpan() * way;
            oneCover(c, artBmp, artPaint, x, radius);
            if (skipTo != null) {
                Bitmap b = Img.cached(skipTo.art);
                if (b == null) b = Img.cached(skipTo.artSmall);
                if (b != skipBmp) { skipBmp = b; skipPaint.setShader(b == null ? null : new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)); }
                oneCover(c, b, skipPaint, x + (skipX < 0 ? way : -way), radius);
            }
            return true;
        }
        if (swap < 1f && prevBmp != null && prevPaint.getShader() != null) {
            float dir = swapDir == 0 ? 1f : swapDir;
            oneCover(c, prevBmp, prevPaint, -dir * way * swap, radius);
            oneCover(c, artBmp, artPaint, dir * way * (1f - swap), radius);
            return true;
        }
        return false;
    }
    private Bitmap skipBmp;
    private final Paint skipPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

    private void oneCover(Canvas c, Bitmap b, Paint p, float dx, float radius) {
        if (Math.abs(dx) >= travel()) return;
        if (b != null && p.getShader() != null) drawCover(c, b, p, 1f, dx, 1f, radius);
        else {
            tmp.set(art);
            tmp.offset(dx, 0f);
            One.emptyCover(c, tmp, radius, 1f, bgPaint);
        }
        drawCoverEdge(c, tmp, radius);
    }

    private void drawCoverBitmap(Canvas c, float radius) {
        if (oneui) {
            bgPaint.setShader(null);
            if (drawCoverTravel(c, radius)) return;
            if (artBmp == null) One.emptyCover(c, art, radius, 1f, bgPaint);
            else if (swap < 1f && prevBmp != null && prevPaint.getShader() != null) {
                drawCover(c, prevBmp, prevPaint, 1f, 0f, 1f, radius);
                drawCover(c, artBmp, artPaint, 1f, 0f, swap, radius);
            } else drawCover(c, artBmp, artPaint, 1f, 0f, 1f, radius);
            if (!fsCover(mode, 0.85f)) drawCoverEdge(c, art, radius);
            return;
        }
        if (artBmp != null) {
            if (swap < 1f && prevBmp != null && prevPaint.getShader() != null) {
                float pad = Ui.dpf(44);
                int sc = c.save();
                c.clipRect(art.left - pad, art.top - Ui.dpf(18), art.right + pad, art.bottom + Ui.dpf(18));
                float dir = swapDir == 0 ? 1f : swapDir;
                if (fluid()) {
                    float dist = Ui.dpf(26);
                    drawCover(c, prevBmp, prevPaint, Ui.lerp(1f, 0.96f, swap), -dir * dist * swap, 1f - swap, radius);
                    drawCover(c, artBmp, artPaint, Ui.lerp(0.97f, 1f, swap), dir * dist * (1f - swap), swap, radius);
                } else {
                    float dist = Ui.dpf(38);
                    drawCover(c, prevBmp, prevPaint, Ui.lerp(1f, 0.90f, swap), -dir * dist * swap, 1f - swap, radius);
                    drawCover(c, artBmp, artPaint, Ui.lerp(1.04f, 1f, swap), dir * dist * (1f - swap), swap, radius);
                }
                c.restoreToCount(sc);
            } else {
                drawCover(c, artBmp, artPaint, 1f, 0f, 1f, radius);
            }
        } else {
            bgPaint.setShader(null);
            // no cover: the empty tile and its note turn into the music bar's as the card lands
            float k = fluid() ? Ui.clamp((openP - 0.06f) / 0.42f, 0f, 1f) : 1f;
            bgPaint.setColor(Ui.mix(Ui.placeholder(), 0x33FFFFFF, k));
            c.drawRoundRect(art, radius, radius, bgPaint);
            Icons.draw(c, Icons.NOTE, art.centerX(), art.centerY(), art.height() * Ui.lerp(0.5f, 0.4f, k), Ui.mix(Ui.text3(), 0x99FFFFFF, k));
        }
    }

    private final Paint spinPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF spinR = new RectF();
    private float spinA;

    /** B1A1: a song was tapped and hasn't started yet — dimmed cover with the usual round loading indicator. */
    private void drawCoverSpinner(Canvas c, float radius) {
        boolean on = Player.loading();
        spinA = Ui.clamp(spinA + (on ? 0.12f : -0.12f), 0f, 1f);
        if (spinA <= 0.001f) return;
        float a = spinA * Ui.clamp((openP - 0.4f) / 0.5f, 0f, 1f);
        spinPaint.setShader(null);
        spinPaint.setStyle(Paint.Style.FILL);
        spinPaint.setColor(Ui.alpha(0xFF000000, 0.32f * a));
        c.drawRoundRect(art, radius, radius, spinPaint);
        float s = Math.min(Ui.dpf(44), Math.min(art.width(), art.height()) * 0.22f);
        spinR.set(art.centerX() - s / 2f, art.centerY() - s / 2f, art.centerX() + s / 2f, art.centerY() + s / 2f);
        spinPaint.setStyle(Paint.Style.STROKE);
        spinPaint.setStrokeCap(Paint.Cap.ROUND);
        spinPaint.setStrokeWidth(Math.max(Ui.dpf(3f), s * 0.085f));
        spinPaint.setColor(Ui.alpha(0xFFFFFFFF, 0.22f * a));
        c.drawOval(spinR, spinPaint);
        long t = SystemClock.uptimeMillis();
        float start = (t % 900) / 900f * 360f;
        float sweep = 40 + 200 * (float) Math.abs(Math.sin(t / 600.0));
        spinPaint.setColor(Ui.alpha(0xFFFFFFFF, 0.95f * a));
        c.drawArc(spinR, start, sweep, false, spinPaint);
        spinPaint.setStyle(Paint.Style.FILL);
        postInvalidateOnAnimation();
    }

    private final Paint hiResPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF auraR = new RectF();
    private android.graphics.SweepGradient ultraSweep;
    private final Matrix ultraM = new Matrix();
    private static final int[] ULTRA_RING = {0xFFFFD56B, 0xFFFF6B9D, 0xFF7B61FF, 0xFF22D3EE, 0xFF34E89E, 0xFFFFD56B};

    /**
     * Hi-Res visual aura around the album cover:
     * - TIER_GOLD   (1 condition):  breathing metallic gold halo ring.
     * - TIER_BLUE   (2 conditions): luminous sapphire / cyan-blue glow halo ring.
     * - TIER_MASTER (all 3 or USB Bit-Perfect): rotating holographic rainbow halo + prism sparkles.
     */
    private void drawHiResAura(Canvas c, float radius, float alpha) {
        if (alpha <= 0.01f) return;
        double time = bgClockMs() / 1000.0;
        float pulse = 0.78f + 0.22f * (float) Math.sin(time * 1.9);
        hiResPaint.setStyle(Paint.Style.STROKE);

        drawAuraRings(time, alpha, pulse, c, radius);
        hiResPaint.setShader(null);
        hiResPaint.setAlpha(255);
    }

    private static final int[] AURA_BLUES = {0xFF2563EB, 0xFF38BDF8, 0xFF7DD3FC, 0xFFBAE6FD};
    private static final float[] AURA_BLUE_SPREADS_DP = {11f, 6.5f, 3.2f, 1.1f};
    private static final float[] AURA_BLUE_WIDTHS_DP = {11f, 6.5f, 3.2f, 1.5f};
    private static final float[] AURA_BLUE_ALPHAS = {0.16f, 0.28f, 0.46f, 0.88f};
    private static final float[] AURA_GOLD_SPREADS_DP = {8f, 4f, 1.2f};
    private static final float[] AURA_GOLD_WIDTHS_DP = {8f, 4f, 1.4f};
    private static final float[] AURA_GOLD_ALPHAS = {0.14f, 0.26f, 0.72f};
    private static final float[] AURA_MASTER_SPREADS_DP = {12f, 7.5f, 3.8f, 1.2f};
    private static final float[] AURA_MASTER_WIDTHS_DP = {12f, 7f, 3.5f, 1.6f};
    private static final float[] AURA_MASTER_ALPHAS = {0.15f, 0.26f, 0.44f, 0.90f};

    private void drawAuraRings(double time, float alpha, float pulse, Canvas c, float radius) {
        float dp = Ui.dpf(1f);
        if (hiResTier == AudioInfo.TIER_MASTER) {
            drawMasterAura(time, alpha, pulse, c, radius);
        } else if (hiResTier == AudioInfo.TIER_BLUE) {
            // 2 conditions: luminous electric sapphire-blue glow
            hiResPaint.setShader(null);
            for (int i = 0; i < AURA_BLUE_SPREADS_DP.length; i++) {
                float sp = AURA_BLUE_SPREADS_DP[i] * dp;
                auraR.set(art.left - sp, art.top - sp, art.right + sp, art.bottom + sp);
                hiResPaint.setColor(AURA_BLUES[i]);
                hiResPaint.setStrokeWidth(AURA_BLUE_WIDTHS_DP[i] * dp);
                hiResPaint.setAlpha((int) (255 * alpha * AURA_BLUE_ALPHAS[i] * (i == 3 ? 1f : pulse)));
                c.drawRoundRect(auraR, radius + sp, radius + sp, hiResPaint);
            }
        } else {
            // 1 condition: refined breathing gold halo
            hiResPaint.setShader(null);
            int gold = 0xFFFFD56B;
            for (int i = 0; i < AURA_GOLD_SPREADS_DP.length; i++) {
                float sp = AURA_GOLD_SPREADS_DP[i] * dp;
                auraR.set(art.left - sp, art.top - sp, art.right + sp, art.bottom + sp);
                hiResPaint.setColor(gold);
                hiResPaint.setStrokeWidth(AURA_GOLD_WIDTHS_DP[i] * dp);
                hiResPaint.setAlpha((int) (255 * alpha * AURA_GOLD_ALPHAS[i] * (i == 2 ? 1f : pulse)));
                c.drawRoundRect(auraR, radius + sp, radius + sp, hiResPaint);
            }
        }
    }

    private void drawMasterAura(double time, float alpha, float pulse, Canvas c, float radius) {
        if (ultraSweep == null) ultraSweep = new android.graphics.SweepGradient(0, 0, ULTRA_RING, null);
        ultraM.setRotate((float) ((time * 36.0) % 360.0));
        ultraM.postTranslate(art.centerX(), art.centerY());
        ultraSweep.setLocalMatrix(ultraM);
        hiResPaint.setShader(ultraSweep);
        float dp = Ui.dpf(1f);
        for (int i = 0; i < AURA_MASTER_SPREADS_DP.length; i++) {
            float sp = AURA_MASTER_SPREADS_DP[i] * dp;
            auraR.set(art.left - sp, art.top - sp, art.right + sp, art.bottom + sp);
            hiResPaint.setStrokeWidth(AURA_MASTER_WIDTHS_DP[i] * dp);
            hiResPaint.setAlpha((int) (255 * alpha * AURA_MASTER_ALPHAS[i] * (i == 3 ? 1f : pulse)));
            c.drawRoundRect(auraR, radius + sp, radius + sp, hiResPaint);
        }
        hiResPaint.setShader(null);
        hiResPaint.setStyle(Paint.Style.FILL);
        float hw = art.width() * 0.5f + Ui.dpf(12);
        float hh = art.height() * 0.5f + Ui.dpf(12);
        for (int i = 0; i < 12; i++) {
            double ang = (i * Math.PI * 2.0 / 12.0) + time * 0.16;
            float twinkle = 0.25f + 0.75f * (0.5f + 0.5f * (float) Math.sin(time * 2.6 + i * 1.7));
            float px = art.centerX() + (float) Math.cos(ang) * hw * (0.94f + 0.08f * (float) Math.sin(time + i));
            float py = art.centerY() + (float) Math.sin(ang) * hh * (0.94f + 0.08f * (float) Math.cos(time * 1.1 + i));
            hiResPaint.setColor(ULTRA_RING[i % (ULTRA_RING.length - 1)]);
            hiResPaint.setAlpha((int) (215 * alpha * twinkle));
            c.drawCircle(px, py, Ui.dpf(1.3f + 1.1f * twinkle), hiResPaint);
        }
    }

    // ---------------------------------------------------------------- prism light
    private final Paint prismPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix prismM = new Matrix();
    private final Path beamPath = new Path();
    private android.graphics.SweepGradient prismSweep;
    private static final int[] SPECTRUM = {0xFFFF3B6B, 0xFFFF9F0A, 0xFFFFE14D, 0xFF34E89E, 0xFF22C3FF, 0xFF5E5CE6, 0xFFC86BFF, 0xFFFF3B6B};

    /**
     * What makes the moving background look like light through a prism: a slowly turning spectrum wash, plus three
     * rainbow light shafts fanning out from one point and swinging gently, all added on top of the blurred cover.
     */
    private void drawPrismLight(Canvas c, double time) {
        float w = rect.width(), h = rect.height();
        if (w <= 0 || h <= 0) return;
        if (prismSweep == null) prismSweep = new android.graphics.SweepGradient(0, 0, SPECTRUM, null);
        prismPaint.setBlendMode(android.graphics.BlendMode.SCREEN);
        // 1) spectrum wash, rotating about a point above the screen
        float cx = rect.left + w * (0.5f + 0.18f * (float) Math.cos(time * 0.09)), cy = rect.top - h * 0.15f;
        prismM.setRotate((float) Math.toDegrees(time * 0.12));
        prismM.postTranslate(cx, cy);
        prismSweep.setLocalMatrix(prismM);
        prismPaint.setShader(prismSweep);
        boolean glowOn = NpuAudio.glowEnabled(getContext());
        float boost = !glowOn ? 1f : (hiResTier == AudioInfo.TIER_MASTER ? 1.55f : (hiResTier == AudioInfo.TIER_BLUE ? 1.25f : (hiResTier == AudioInfo.TIER_GOLD ? 1.12f : 1f)));
        prismPaint.setAlpha(Math.min(255, (int) (Ui.lerp(56f, 40f, lightK) * boost)));
        c.drawRect(rect, prismPaint);
        // 3-condition / Bit-Perfect Master exclusive: smooth animated luxury royal velvet + champagne-gold aurora wash
        drawMasterGlow(time, w, h, c);
        // 2) three dispersed beams leaving the "prism" at the upper left
        float ox = rect.left - w * 0.1f, oy = rect.top + h * 0.22f;
        float len = (float) Math.hypot(w, h) * 1.3f;
        drawBeams(time, ox, len, oy, c);
        prismPaint.setShader(null);
        prismPaint.setBlendMode(null);
    }

    private LinearGradient masterVelvetGrad;
    private RadialGradient masterGoldGrad;
    private RadialGradient masterBlueGrad;
    private LinearGradient beamGrad;
    private final Matrix masterM = new Matrix();
    private final Matrix beamM = new Matrix();
    private final float[] beamVals = new float[9];

    private void drawMasterGlow(double time, float w, float h, Canvas c) {
        if (masterBgP > 0.01f) {
            float mp = Ui.clamp(masterBgP, 0f, 1f);
            float driftX = (float) Math.cos(time * 0.22) * w * 0.14f;
            float driftY = (float) Math.sin(time * 0.18) * h * 0.10f;
            if (masterVelvetGrad == null) {
                masterVelvetGrad = new LinearGradient(0f, 0f, 1f, 0f,
                        new int[]{0xB80A1238, 0xAD2E1254, 0xA33E260C},
                        new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP);
                masterGoldGrad = new RadialGradient(0f, 0f, 1f,
                        new int[]{0x70FFD56B, 0x3DA855F7, 0x00000000},
                        new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP);
                masterBlueGrad = new RadialGradient(0f, 0f, 1f,
                        new int[]{0x5C38BDF8, 0x387B61FF, 0x00000000},
                        new float[]{0f, 0.50f, 1f}, Shader.TileMode.CLAMP);
            }
            int mpAlpha = Math.round(255 * mp);
            // 1) Deep luxury sapphire -> royal amethyst -> warm obsidian-gold velvet wash (clearly visible!)
            prismPaint.setBlendMode(null);
            float vx0 = rect.left + driftX, vx1 = rect.right - driftX;
            float vdx = vx1 - vx0, vdy = rect.bottom - rect.top;
            if (Math.abs(vdx) > 0.5f || Math.abs(vdy) > 0.5f) {
                beamVals[0] = vdx; beamVals[1] = -vdy; beamVals[2] = vx0;
                beamVals[3] = vdy; beamVals[4] = vdx;  beamVals[5] = rect.top;
                beamVals[6] = 0f;  beamVals[7] = 0f;   beamVals[8] = 1f;
                masterM.setValues(beamVals);
                masterVelvetGrad.setLocalMatrix(masterM);
            }
            prismPaint.setShader(masterVelvetGrad);
            prismPaint.setAlpha(mpAlpha);
            c.drawRect(rect, prismPaint);
            // 2) Flowing champagne-gold & sapphire aurora radial blooms (Screen blend)
            prismPaint.setBlendMode(android.graphics.BlendMode.SCREEN);
            float gr = Math.max(w, h) * 0.65f;
            masterM.setScale(gr, gr);
            masterM.postTranslate(rect.left + w * 0.78f + driftX * 0.6f, rect.top + h * 0.20f + driftY);
            masterGoldGrad.setLocalMatrix(masterM);
            prismPaint.setShader(masterGoldGrad);
            c.drawRect(rect, prismPaint);
            float br = Math.max(w, h) * 0.62f;
            masterM.setScale(br, br);
            masterM.postTranslate(rect.left + w * 0.18f - driftX * 0.5f, rect.top + h * 0.78f - driftY);
            masterBlueGrad.setLocalMatrix(masterM);
            prismPaint.setShader(masterBlueGrad);
            c.drawRect(rect, prismPaint);
            prismPaint.setAlpha(255);
        }
    }

    private void drawBeams(double time, float ox, float len, float oy, Canvas c) {
        if (beamGrad == null) beamGrad = new LinearGradient(0f, 0f, 1f, 0f, SPECTRUM, null, Shader.TileMode.CLAMP);
        for (int i = 0; i < 3; i++) {
            double ang = Math.toRadians(14 + i * 13 + 6 * Math.sin(time * 0.21 + i * 1.7));
            float spread = (float) Math.toRadians(5.5 + 1.5 * Math.sin(time * 0.33 + i));
            float ex1 = ox + (float) Math.cos(ang - spread) * len, ey1 = oy + (float) Math.sin(ang - spread) * len;
            float ex2 = ox + (float) Math.cos(ang + spread) * len, ey2 = oy + (float) Math.sin(ang + spread) * len;
            float dx = ex2 - ex1, dy = ey2 - ey1;
            if (Math.abs(dx) < 0.01f && Math.abs(dy) < 0.01f) continue;
            beamPath.reset();
            beamPath.moveTo(ox, oy);
            beamPath.lineTo(ex1, ey1);
            beamPath.lineTo(ex2, ey2);
            beamPath.close();
            // colour runs across the beam (red edge → violet edge), fading out along its length
            beamVals[0] = dx; beamVals[1] = -dy; beamVals[2] = ex1;
            beamVals[3] = dy; beamVals[4] = dx;  beamVals[5] = ey1;
            beamVals[6] = 0f; beamVals[7] = 0f;  beamVals[8] = 1f;
            beamM.setValues(beamVals);
            beamGrad.setLocalMatrix(beamM);
            prismPaint.setShader(beamGrad);
            prismPaint.setAlpha((int) (Ui.lerp(54f, 36f, lightK) * (0.75f + 0.25f * (float) Math.sin(time * 0.5 + i * 2.1))));
            c.save();
            c.clipPath(beamPath);
            c.drawRect(rect, prismPaint);
            c.restore();
        }
    }

    // ---------------------------------------------------------------- state
    private void refreshSourceBadge() {
        if (Player.track == null || sourceBadge == null) return;
        String src = UnifiedPlaylist.sourceOf(Player.track);
        sourceBadge.set(UnifiedPlaylist.sourceIcon(src), false);
        sourceBadge.setColor(UnifiedPlaylist.sourceColor(src));
    }

    private Bitmap stageFor;
    private boolean stageAsked, stageDark;

    /** G style: works the background and its colours out of the cover, once per cover and theme. */
    private void askStage() {
        if (!oneui || stageAsked && stageFor == artBmp && stageDark == Ui.dark) return;
        final Bitmap b = artBmp;
        final boolean dark = Ui.dark;
        stageAsked = true;
        stageFor = b;
        stageDark = dark;
        if (b == null || stage.now == null) takeStage(OneStage.neutral(dark));
        if (b != null) OneStage.make(b, dark, f -> { if (oneui && stageFor == b && stageDark == dark) takeStage(f); });
    }

    private void takeStage(OneStage.Frost f) {
        boolean fade = stage.now != null && getVisibility() == VISIBLE && openP > 0.05f && !Power.saving();
        final int[] from = {oText, oSecond, oIcon, oSeek, oBar, oTime}, to = {f.text, f.second, f.icon, f.seek, f.bar, f.time};
        if (stageAnim != null) stageAnim.cancel();
        stage.show(f, fade);
        if (!fade) { stageColors(from, to, 1f, !f.dark); return; }
        stageAnim = Ui.animate(0f, 1f, OneStage.CROSS_MS, One.TINT, a -> {
            float k = (float) a.getAnimatedValue();
            stage.cross(k);
            stageColors(from, to, k, k < 0.5f ? oPale : !f.dark);
        });
    }

    private void stageColors(int[] from, int[] to, float k, boolean pale) {
        boolean turned = pale != oPale;
        oText = Ui.mix(from[0], to[0], k); oSecond = Ui.mix(from[1], to[1], k); oIcon = Ui.mix(from[2], to[2], k);
        oSeek = Ui.mix(from[3], to[3], k); oBar = Ui.mix(from[4], to[4], k); oTime = Ui.mix(from[5], to[5], k);
        oPale = pale;
        paintOne();
        invalidate();
        if (!turned) return;
        tintLyricsTools();
        if (panel == 2) loadQueue();
        if (openP > 0.9f && main != null) main.onPlayerProgress(openP);
    }

    /** G style with a pale background: the phone's own status icons must be dark on it. */
    boolean paleTop() { return oneui && oPale && !fullscreenCover; }

    /** Everything on the page in the colours that go with its background. */
    private void paintOne() {
        int bar = fullscreenCover ? 0xFFFFFFFF : oBar;   // over the cover itself, under its own shade
        title.setTextColor(oText);
        boolean ad = Player.track != null && !Player.adStatusText(getContext()).isEmpty();
        artist.setTextColor(ad ? (oPale ? 0xFFB06000 : 0xFFFFD56B) : oText);
        for (TextView v : new TextView[]{elapsed, remain, formatLine}) v.setTextColor(oTime);
        for (Icons.IconView v : new Icons.IconView[]{closeBtn, soundBtn, aodBtn}) v.setColor(bar);
        for (Icons.IconView v : new Icons.IconView[]{prev, play, next, shuffleBtn, repeatBtn, queueBtn, lyricsBtn}) v.setColor(oIcon);
        for (Icons.IconView v : new Icons.IconView[]{star, outBtn}) v.setColor(railed ? chipFg() : oIcon);
        if (wide && panel != 0) closeBtn.setColor(oBar);   // over the lyrics or the queue, not the cover
        more.setColor(railed ? chipFg() : bar);
        addBtn.setColor(railed ? bar : oIcon);
        if (panel == 1) lyricsBtn.setColor(oSeek);
        if (panel == 2) queueBtn.setColor(oSeek);
        if (hearts != null) hearts.color = oIcon;
        seek.wave.colors(oSeek, oText);
        if (vol != null) vol.invalidate();
        strip.invalidate();
        if (lyrics != null) lyrics.invalidate();
        if (title2 != null) { title2.setTextColor(oText); artist2.setTextColor(oText); }
    }

    /** What the G style shows while the song plays, and while it does not. */
    private void setPausedLook(boolean paused) {
        if (paused == pausedLook) return;
        pausedLook = paused;
        if (pauseAnim != null) pauseAnim.cancel();
        float to = paused ? 1f : 0f;
        if (!oneui || getVisibility() != VISIBLE || openP < 0.5f) { pauseK = to; if (oneui) applyMode(); return; }
        pauseAnim = Ui.animate(pauseK, to, 300, One.SOFT, a -> { pauseK = (float) a.getAnimatedValue(); applyMode(); });
    }

    private void clearArt() {
        artTrackId = Player.track == null ? null : Player.track.id;
        artBmp = null;
        prevBmp = null;
        softArt = null;
        softFor = null;
        artPaint.setShader(null);
        prevPaint.setShader(null);
        palFrom = currentPalette();
        pal = Img.palette(null);
        setLight(false);
        prevSoft = null;
        setWideArt(Img.isWide(artUrl));
        palMix = 0f;
        askStage();
        invalidate();
    }

    /** A style: the blurred background of the previous song under the new one, and how far the change has come. */
    private Bitmap prevSoft;
    private float bgSwap = 1f;
    private ValueAnimator bgSwapAnim;
    /** {@link #lightArt} as 0..1, so the veil over a bright cover's background doesn't snap on and off. */
    private float lightK;
    private ValueAnimator lightAnim;

    private void setLight(boolean light) {
        if (light == lightArt) return;
        lightArt = light;
        float to = light ? 1f : 0f;
        if (lightAnim != null) lightAnim.cancel();
        if (!fluid() || getVisibility() != VISIBLE || openP < 0.5f) { lightK = to; return; }
        lightAnim = Ui.animate(lightK, to, 900, Ui.FLUID, a -> { lightK = (float) a.getAnimatedValue(); invalidate(); });
    }

    private int consumeTrackDir() {
        if (Power.saving()) { Player.lastTrackDir = 0; return 0; }
        long age = android.os.SystemClock.elapsedRealtime() - Player.lastTrackDirMs;
        int d = (Player.lastTrackDir != 0 && age >= 0 && age <= 1500L) ? Player.lastTrackDir : 1;
        Player.lastTrackDir = 0;
        return d;
    }

    private void onTrack() {
        Player.Track t = Player.track;
        if (t == null) return;
        refreshSourceBadge();
        if (Settings.pref(getContext(), "lyrics", true)) Lyrics.prefetch(t);
        if (Player.track != null && !ovSucking) ovDestShown = 0f;
        boolean slidByHand = skipArrived(t);
        pendingTrackDir = slidByHand ? 0 : consumeTrackDir();
        animateTitleChange(t, pendingTrackDir, slidByHand);
        final String u = t.art;
        String prevUrl = artUrl;
        artUrl = u;
        swapCover(u, t, prevUrl);
        if (panel == 1) loadLyrics();
        if (!immOn) showPlayingRow = true;   // not while the list is being read
        if (panel == 2) loadQueue();
        loadStrip();
    }

    private void cancelTextSlides() {
        if (titleSlideAnim != null) { titleSlideAnim.cancel(); titleSlideAnim = null; }
        if (artistSlideAnim != null) { artistSlideAnim.cancel(); artistSlideAnim = null; }
        titleSlideX = 0f;
        artistSlideX = 0f;
    }

    private void animateTitleChange(Player.Track track, int dir, boolean slidByHand) {
        if (slidByHand) { cancelTextSlides(); return; }
        boolean visible = !oneui && getVisibility() == VISIBLE && openP >= 0.5f && !Power.saving();   // G style: the words are there at once
        if (!visible) {
            cancelTextSlides();
            float seen = oneui ? headFade : 1f;
            title.setText(track.name); title.setAlpha(seen); title.setSelected(true);
            artist.setText(track.artist); artist.setAlpha(seen); artist.setSelected(true);
            return;
        }
        if (Ui.eStyle && !track.name.contentEquals(title.getText())) {
            cancelTextSlides();
            title.setText(track.name);
            artist.setText(track.artist);
            float d = dir == 0 ? 1f : dir;
            titleSlideAnim = Ui.animate(d * Ui.dpf(14), 0f, 320, Ui.FLUID_OUT, a -> { titleSlideX = (float) a.getAnimatedValue(); applyMode(); });
            artistSlideAnim = Ui.animate(d * Ui.dpf(14), 0f, 340, Ui.FLUID_OUT, a -> { artistSlideX = (float) a.getAnimatedValue(); applyMode(); });
            // the new title sharpens out of a blur, the way text arrives in the film
            AiStyle.blurIn(title, 0, r -> { titleRise = r; title.setTranslationY(titleTy + r); });
            AiStyle.blurIn(artist, 70, r -> { artistRise = r; artist.setTranslationY(artistTy + r); });
        } else {
            slideText(title, track.name, dir, true);
            slideText(artist, track.artist, dir, false);
        }
    }

    private void slideText(TextView v, String s, int dir, boolean isTitle) {
        if (s == null || s.contentEquals(v.getText())) return;
        if (Power.saving() || getVisibility() != VISIBLE || openP < 0.5f) {
            v.setText(s); v.setAlpha(1f); v.setSelected(true);
            if (isTitle) titleSlideX = 0f; else artistSlideX = 0f;
            return;
        }
        ValueAnimator prevAnim = isTitle ? titleSlideAnim : artistSlideAnim;
        if (prevAnim != null) prevAnim.cancel();
        v.animate().cancel();
        final float d = dir == 0 ? 1f : dir;
        ValueAnimator out = Ui.animate(0f, -d * Ui.dpf(18), 110, Ui.FLUID_OUT, a -> {
            float x = (float) a.getAnimatedValue();
            if (isTitle) titleSlideX = x; else artistSlideX = x;
            v.setAlpha(1f - a.getAnimatedFraction());
            applyMode();
        });
        out.addListener(new android.animation.AnimatorListenerAdapter() {
            boolean canceled;
            @Override public void onAnimationCancel(android.animation.Animator a) { canceled = true; }
            @Override public void onAnimationEnd(android.animation.Animator a) {
                if (canceled) return;
                v.setText(s);
                v.setSelected(true);
                ValueAnimator in = Ui.animate(d * Ui.dpf(22), 0f, 240, Ui.FLUID_OUT, av -> {
                    float x = (float) av.getAnimatedValue();
                    if (isTitle) titleSlideX = x; else artistSlideX = x;
                    v.setAlpha(av.getAnimatedFraction());
                    applyMode();
                });
                if (isTitle) titleSlideAnim = in; else artistSlideAnim = in;
            }
        });
        if (isTitle) titleSlideAnim = out; else artistSlideAnim = out;
    }

    private void swapCover(String u, Player.Track track, String prevUrl) {
        if (u == null || u.isEmpty()) {
            clearArt();
        } else {
            Bitmap small = Img.cached(track.artSmall);
            Bitmap cachedFull = Img.cached(u);
            if (small != null && (artBmp == null || !u.equals(prevUrl))) setArt(small);
            // A style keeps the old cover until the new one is here, then cross-fades: no empty square in between
            else if (cachedFull == null && !u.equals(prevUrl) && !(fluid() && artBmp != null)) clearArt();
            Img.load(u, b -> {
                if (!u.equals(artUrl)) return;
                if (b == null) {
                    if (cachedFull == null && small == null) clearArt();
                    return;
                }
                setArt(b);
                palFrom = currentPalette();
                pal = Img.palette(b);
                setLight(!Img.isDark(b));
                palMix = 0f;
                invalidate();
                if (Img.isWide(u)) Img.load(Img.videoHiRes(u), hi -> {
                    // across the whole width the list-sized picture is soft; not every video has this one
                    if (hi != null && hi.getWidth() > b.getWidth() && u.equals(artUrl)) setArt(hi);
                });
            });
        }
    }

    /** The one-line strip follows the playing song's lyrics whether or not the pane is open. */
    private void loadStrip() {
        final Player.Track t = Player.track;
        if (t == null) { strip.set(null, false); return; }
        boolean on = Settings.pref(getContext(), "lyrics", true) || Lyrics.hasLocalLyrics(getContext(), t);
        if (!on) { strip.set(null, false); return; }
        strip.setLoading(t.id);
        Lyrics.fetch(t, r -> {
            Player.Track now = Player.track;
            if (now == null || !java.util.Objects.equals(t.id, now.id)) return;
            strip.set(r, true);
        });
    }

    private int[] currentPalette() {
        int[] p = new int[4];
        for (int i = 0; i < 4; i++) p[i] = Ui.mix(palFrom[i], pal[i], palMix);
        return p;
    }

    // ---- artwork swap when the song changes: old cover sinks back and fades, new one settles in ----
    private Bitmap prevBmp;
    private final Paint prevPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private float swap = 1f;
    private ValueAnimator swapAnim;
    private String artTrackId;

    private void setArt(Bitmap b) {
        String id = Player.track == null ? null : Player.track.id;
        boolean newSong = artBmp != null && id != null && !id.equals(artTrackId);
        if (newSong && oneui && pendingTrackDir == 0 && !fullscreenCover && !wide && mode < 0.5f) {
            // pulled over by hand: this cover is already where it belongs
            if (swapAnim != null) swapAnim.cancel();
            swap = 1f;
            prevBmp = null;
        } else if (newSong && getVisibility() == VISIBLE && openP > 0.5f && !Power.saving()) {
            prevBmp = artBmp;
            prevPaint.setShader(artPaint.getShader());
            if (swapAnim != null) swapAnim.cancel();
            boolean fl = fluid();
            swapDir = pendingTrackDir != 0 ? pendingTrackDir : 1;
            swap = 0f;
            swapAnim = Ui.animate(0f, 1f, oneui ? 350 : fl ? 420 : 440, oneui ? One.QUICK : fl ? Ui.FLUID : Ui.EMPHASIZED, a -> { swap = (float) a.getAnimatedValue(); invalidate(); });
            if (bgSwapAnim != null) bgSwapAnim.cancel();
            prevSoft = fl && !oneui ? soft() : null;
            bgSwap = fl && !oneui ? 0f : 1f;
            if (fl && !oneui) bgSwapAnim = Ui.animate(0f, 1f, 900, Ui.FLUID, a -> {
                bgSwap = (float) a.getAnimatedValue();
                if (bgSwap >= 1f) prevSoft = null;
                invalidate();
            });
        } else if (newSong) {
            swap = 1f;
            prevBmp = null;
        }
        artTrackId = id;
        artBmp = b;
        setWideArt(Img.isWide(artUrl));
        askStage();
        artPaint.setShader(new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        invalidate();
    }

    private void drawCover(Canvas c, Bitmap bmp, Paint paint, float scale, float dx, float alpha, float radius) {
        if (alpha <= 0.005f) return;
        float cx = art.centerX() + dx, cy = art.centerY();
        tmp.set(cx - art.width() / 2f * scale, cy - art.height() / 2f * scale, cx + art.width() / 2f * scale, cy + art.height() / 2f * scale);
        Img.centreCrop(artM, bmp, tmp);
        paint.getShader().setLocalMatrix(artM);
        paint.setAlpha((int) (255 * Ui.clamp(alpha, 0f, 1f)));
        c.drawRoundRect(tmp, radius * scale, radius * scale, paint);
        paint.setAlpha(255);
    }

    private void crossfade(TextView v, String s) {
        if (s == null || s.contentEquals(v.getText())) return;
        if (getVisibility() != VISIBLE || openP < 0.5f) { v.setText(s); v.setSelected(true); return; }
        v.animate().alpha(0f).setDuration(120).withEndAction(() -> { v.setText(s); v.setSelected(true); v.animate().alpha(1f).setDuration(220).start(); }).start();
    }

    private static boolean eLight() { return Ui.eStyle && !Ui.dark; }

    /** Lyrics text colour: the given white tint, or the same opacity in dark ink on the Android-style light stage. */
    private int lyricInk(int whiteArgb) {
        if (oneui) return (whiteArgb & 0xFF000000) | (oText & 0xFFFFFF);
        return eLight() ? (whiteArgb & 0xFF000000) | 0x1F1F1F : whiteArgb;
    }

    /** What lies under the controls is light: the Android style's white stage, or the G style's background from a pale cover. */
    private boolean pale() { return oneui ? oPale : eLight(); }
    private int deep() { return oneui ? oText : GFx.deep(); }
    private int blue() { return oneui ? oSeek : GFx.base(GFx.BLUE); }

    /** Foreground colour on the liquid-glass device chip, keeping contrast across light/dark and glassT. */
    private int chipFg() {
        if (pale()) return 0xFF1F1F1F;
        if (Ui.dark || Ui.eStyle) return 0xF2FFFFFF;
        if (Ui.gStyle) return 0xF2FFFFFF;            // frosted styles use a smoked chip on the player
        return Ui.glassT < 0.72f ? 0xFF1C1C1E : 0xF2FFFFFF;
    }

    /** Switches between the Prism (A) and One UI 9.5 (G) player looks. */
    void applyStyle() {
        boolean o = "oneui".equals(MainActivity.prefs(getContext()).getString("player_style", "prism"));
        fullscreenCover = MainActivity.prefs(getContext()).getBoolean("fullscreen_cover", false);
        boolean changed = o != oneui || outBtn.getTag() == null;
        outBtn.setTag(Boolean.TRUE);
        oneui = o;
        seek.oneui = o;
        outBtn.setVisibility(o || railed ? VISIBLE : GONE);
        for (View v : new View[]{closeBtn, soundBtn, addBtn, hearts}) v.setVisibility(o ? VISIBLE : GONE);
        aodBtn.setVisibility(o ? VISIBLE : GONE);
        actionPill.setVisibility(o && !railed ? GONE : VISIBLE);
        applyButtonLook(changed, o);
        // E style: the play button sits on a morphing blob; the other styles get their own look back
        applyExpressiveColors(o);
        int cfg = chipFg();
        chipIcon.setColor(cfg);
        chipText.setTextColor(cfg);
        chip.invalidate();
        star.setColor(Player.liked ? Ui.ACCENT : (pale() ? 0xFF1F1F1F : 0xFFFFFFFF));
        tintLyricsTools();
        if (lyrics != null) lyrics.invalidate();
        syncActionButtons(getVisibility() == VISIBLE && openP > 0.5f);
        if (o) {
            askStage();
            paintOne();
            if (railed) syncActionButtons(false);
        }
        seek.invalidate();
        if (vol != null) vol.invalidate();
        invalidate();
    }

    private void applyButtonLook(boolean changed, boolean o) {
        if (changed) {
            // G style: bare glyphs that move, and a press that only dips; the others have their icons
            Icons.IconView[] moving = {prev, play, next, shuffleBtn, repeatBtn, queueBtn, lyricsBtn, outBtn};
            OneMotion.Face[] faces = {prevFace, playFace, nextFace, shuffleFace, repeatFace, OneGlyph::queue, OneGlyph::lyrics, OneGlyph::output};
            for (int i = 0; i < moving.length; i++) { moving[i].face = o ? faces[i] : null; moving[i].invalidate(); }
            for (Icons.IconView v : new Icons.IconView[]{prev, next, play}) v.setBackground(null);
            prev.sizeDp = next.sizeDp = o ? 25.5f : 40;
            play.sizeDp = o ? 34 : 46;
            for (Icons.IconView v : new Icons.IconView[]{shuffleBtn, repeatBtn, queueBtn, lyricsBtn}) v.sizeDp = o ? 24 : 23;
            star.sizeDp = o ? 24 : 25;
            more.icon = o ? Icons.MORE_VERT : Icons.MORE;
            pressScales();
            if (lyrics != null) { lyrics.laidW = -1; lyrics.current = -1; }
            pauseK = o && pausedLook ? 1f : 0f;
            headFade = 1f;
            title.setAlpha(1f);
            artist.setAlpha(1f);
            strip.setAlpha(1f);
            for (TextView v : new TextView[]{elapsed, remain}) {
                v.setTextSize(o ? android.util.TypedValue.COMPLEX_UNIT_DIP : android.util.TypedValue.COMPLEX_UNIT_SP, o ? 11 : 12);
                v.setTypeface(o ? Ui.regular : Ui.medium);
                v.setFontFeatureSettings(o ? "tnum" : null);
            }
            if (!o) plainColors();
            chip.setBackground(null);
            chip.setPadding(Ui.dp(13), Ui.dp(5), Ui.dp(14), Ui.dp(5)); chipPadL = Ui.dp(13); chipPadR = Ui.dp(14);
            chip.getChildAt(0).setVisibility(VISIBLE);
            chipText.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12f);
            chipText.setTypeface(Ui.medium);
            title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, o ? 20 : 21);
            title.setTypeface(o ? Ui.regular : Ui.bold);
            artist.setTextSize(o ? android.util.TypedValue.COMPLEX_UNIT_DIP : android.util.TypedValue.COMPLEX_UNIT_SP, o ? 13 : 19);
            artist.setTextColor(0xB3FFFFFF);
            for (TextView tv : new TextView[]{title, artist}) {
                tv.setSingleLine(true);
                tv.setGravity(o ? Gravity.CENTER : (Gravity.START | Gravity.CENTER_VERTICAL));
                tv.setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE);
                tv.setMarqueeRepeatLimit(-1);
                tv.setHorizontalFadingEdgeEnabled(true);
                tv.setFadingEdgeLength(Ui.dp(18));
                tv.setSelected(true);
            }
            Player.Track t = Player.track;
            if (t != null) { title.setText(t.name); artist.setText(t.artist); }
            content.requestLayout();
        }
    }

    private void applyExpressiveColors(boolean o) {
        if (Ui.eStyle) {
            if (!(play.getBackground() instanceof AiStyle.BlobDrawable)) {
                AiStyle.BlobDrawable blob = new AiStyle.BlobDrawable();
                blob.setPlaying(Player.playing);
                play.setBackground(blob);
                play.sizeDp = 32;
                play.invalidate();
            }
            boolean el = pale();
            // prev / next: expressive tonal containers that widen and square off when pressed
            paintExpressiveControls(el);
            outBtn.setColor(el ? 0xE61F1F1F : 0xE6FFFFFF);
            seek.invalidate();
        } else if (play.getBackground() instanceof AiStyle.BlobDrawable) {
            play.setBackground(null);
            play.sizeDp = o ? 34 : 46;
            play.invalidate();
            for (Icons.IconView v : new Icons.IconView[]{prev, next}) {
                v.setBackground(null);
                v.sizeDp = o ? 25.5f : 40;
                v.invalidate();
            }
            plainColors();
        }
    }

    /** The glass look's own colours, after another style had its own. */
    private void plainColors() {
        for (Icons.IconView v : new Icons.IconView[]{prev, next, play, more}) v.setColor(0xFFFFFFFF);
        title.setTextColor(0xFFFFFFFF);
        artist.setTextColor(0xB3FFFFFF);
        elapsed.setTextColor(0x99FFFFFF);
        remain.setTextColor(0x99FFFFFF);
        formatLine.setTextColor(0x99FFFFFF);
        handle.setBackground(Ui.round(0x66FFFFFF, 3));
        aodBtn.setColor(0xE6FFFFFF);
        outBtn.setColor(0xE6FFFFFF);
        if (title2 != null) { title2.setTextColor(0xFFFFFFFF); artist2.setTextColor(0xB3FFFFFF); }
        seek.invalidate();
    }

    private void paintExpressiveControls(boolean el) {
        for (Icons.IconView v : new Icons.IconView[]{prev, next}) {
            v.setBackground(new AiBar.MorphDrawable(el ? 0x1A0B57D0 : 0x2EA8C7FA, 1.18f));
            v.sizeDp = 28;
            v.setColor(el ? 0xFF1F1F1F : 0xFFFFFFFF);
            v.invalidate();
        }
        play.setColor(0xFFFFFFFF);
        title.setTextColor(el ? 0xFF1F1F1F : 0xFFFFFFFF);
        artist.setTextColor(el ? 0xFF5E6166 : 0xB3FFFFFF);
        elapsed.setTextColor(el ? 0xFF5E6166 : 0x99FFFFFF);
        remain.setTextColor(el ? 0xFF5E6166 : 0x99FFFFFF);
        formatLine.setTextColor(el ? 0xFF5E6166 : 0x99FFFFFF);
        handle.setBackground(Ui.round(el ? 0x331F1F1F : 0x66FFFFFF, 3));
        more.setColor(el ? 0xFF1F1F1F : 0xFFFFFFFF);
        aodBtn.setColor(el ? 0xE61F1F1F : 0xE6FFFFFF);
    }

    /**
     * Synchronizes colors & active backgrounds of the 4 action buttons (lyrics, shuffle, repeat, queue):
     * - In A-style (!oneui), buttons inside {@link #actionPill} share the exact {@link #chipFg()} palette of the output
     *   device pill, while {@link #actionPill} renders spring-animated morphing active capsules behind them.
     * - In G-style outside the safe column {@link #paintOne} has the say; in wide mode the outer shuffle/repeat sit directly over the dark backdrop.
     */
    private void syncActionButtons(boolean animate) {
        if (oneui && !railed) { paintOne(); return; }
        boolean el = pale();
        // actionPill is crystal-clear glass over dark blurred album art — except E light mode which sits on a white stage
        int pillActiveFg = el ? deep() : 0xFFFFFFFF;
        int pillInactiveFg = el ? 0x991F1F1F : 0xA6FFFFFF;
        int bgActiveTint = el ? Ui.alpha(blue(), 0.16f) : 0x38FFFFFF;
        int bgActiveFg = el ? deep() : 0xFFFFFFFF;
        int bgInactiveFg = el ? 0xB81F1F1F : 0xB8FFFFFF;

        boolean rep = !"off".equals(Player.repeat);
        boolean shufInPill = railed || !wide;
        boolean lyrInPill = true;

        tintShuffleAndRepeat(shufInPill, pillActiveFg, pillInactiveFg, rep, bgActiveFg, bgInactiveFg, bgActiveTint);

        tintLyricsAndQueue(lyrInPill, pillActiveFg, pillInactiveFg, bgActiveFg, bgInactiveFg, bgActiveTint);

        if (actionPill != null) {
            actionPill.updateTargets(panel == 1, Player.shuffle && shufInPill, rep && shufInPill, panel == 2, animate);
        }
    }

    private void tintShuffleAndRepeat(boolean shufInPill, int pillActiveFg, int pillInactiveFg, boolean rep, int bgActiveFg,
            int bgInactiveFg, int bgActiveTint) {
        if (shufInPill) {
            shuffleBtn.setColor(Player.shuffle ? pillActiveFg : pillInactiveFg);
            shuffleBtn.setBackground(null);
            repeatBtn.setColor(rep ? pillActiveFg : pillInactiveFg);
            repeatBtn.setBackground(null);
        } else {
            shuffleBtn.setColor(Player.shuffle ? bgActiveFg : bgInactiveFg);
            shuffleBtn.setBackground(Player.shuffle ? Ui.round(bgActiveTint, 100) : null);
            repeatBtn.setColor(rep ? bgActiveFg : bgInactiveFg);
            repeatBtn.setBackground(rep ? Ui.round(bgActiveTint, 100) : null);
        }
    }

    private void tintLyricsAndQueue(boolean lyrInPill, int pillActiveFg, int pillInactiveFg, int bgActiveFg, int bgInactiveFg, int bgActiveTint) {
        if (lyrInPill) {
            lyricsBtn.setColor(panel == 1 ? pillActiveFg : pillInactiveFg);
            lyricsBtn.setBackground(null);
            queueBtn.setColor(panel == 2 ? pillActiveFg : pillInactiveFg);
            queueBtn.setBackground(null);
        } else {
            lyricsBtn.setColor(panel == 1 ? bgActiveFg : bgInactiveFg);
            lyricsBtn.setBackground(panel == 1 ? Ui.round(bgActiveTint, 100) : null);
            queueBtn.setColor(panel == 2 ? bgActiveFg : bgInactiveFg);
            queueBtn.setBackground(panel == 2 ? Ui.round(bgActiveTint, 100) : null);
        }
    }

    /** Immediately refreshes the volume bar from AudioManager / Spotify without waiting for the 250ms ticker. */
    void syncVolumeNow() {
        if (vol != null) vol.sync();
    }

    private void onPlayer() {
        setKeepScreenOn(Player.playing && Settings.pref(getContext(), "player_screen_on", false));   // counts only while the player is on screen
        applyStyle();
        play.set(Player.playing ? Icons.PAUSE : Icons.PLAY, getVisibility() == VISIBLE);
        if (play.getBackground() instanceof AiStyle.BlobDrawable) ((AiStyle.BlobDrawable) play.getBackground()).setPlaying(Player.playing);
        star.set(Player.liked ? Icons.HEART_FILL : Icons.HEART, getVisibility() == VISIBLE);
        repeatBtn.set("track".equals(Player.repeat) ? Icons.REPEAT_ONE : Icons.REPEAT, getVisibility() == VISIBLE);
        // sent to another device: nothing plays here any more, and the folding player must not turn into a Spotify one
        boolean gone = Player.track == null;
        if (!gone) star.setVisibility(Player.local() ? INVISIBLE : VISIBLE);
        if (!gone && oneui && !railed && railLocal != Player.local()) { railLocal = Player.local(); content.requestLayout(); }
        if (!gone && railed && railLocal != Player.local()) { railLocal = Player.local(); content.requestLayout(); }   // 2 or 3 buttons up top
        if (!wide && mode > 0.01f) applyMode();
        if (Player.track != null) {
            String adLbl = Player.adStatusText(getContext());
            artist.setText(!adLbl.isEmpty() ? adLbl : Player.track.artist);
            if (!oneui) artist.setTextColor(!adLbl.isEmpty() ? (pale() ? 0xFFB06000 : 0xFFFFD56B) : (pale() ? 0xFF5E6166 : 0xB3FFFFFF));
            title.setSelected(true);
            artist.setSelected(true);
        }
        if (!gone) chipText.setText(Player.outputName(getContext()));
        refreshSourceBadge();
        refreshAudioBadge();
        showTotal = Settings.pref(getContext(), "show_total", false);
        boolean shrink = Settings.pref(getContext(), "shrink_paused", true);
        artScale.stiffness = fluid() ? 200f : 260f;
        artScale.damping = fluid() ? 0.75f : 0.62f;
        artScale.to(Player.playing || !shrink ? 1f : 0.86f);
        setPausedLook(!Player.playing && shrink);
        boolean moves = getVisibility() == VISIBLE;
        playFace.set(Player.playing, moves);
        shuffleFace.set(Player.shuffle, moves);
        repeatFace.set(Player.repeat, moves);
        lastElapsedSec = -1L;
        lastRemainSec = -1L;
        if (activeQueueWave != null) activeQueueWave.syncPlaying();
        if (queueDots != null) queueDots.sync();
        tick();
        ensureTicker();
    }

    /** Player-screen setting: show the full length on the right instead of the time left. */
    private boolean showTotal;

    private void tick() {
        Player.Track t = Player.track;
        if (t == null) return;
        // hardware volume keys change the level too: follow it while the player is open
        // volume changes arrive by broadcast; this is only a safety net, so it need not ask the system 10 times a second
        long nowMs = SystemClock.uptimeMillis();
        if (vol != null && nowMs - volSyncAt >= 1000L) { volSyncAt = nowMs; vol.sync(); }
        long pos = Player.position();
        if (!seek.scrubbing) {
            seek.progress(t.duration > 0 ? pos / (float) t.duration : 0f);
            long elSec = pos / 1000L;
            long remVal = showTotal ? t.duration : Math.max(0L, t.duration - pos);
            long remSec = t.duration > 0 ? remVal / 1000L : -2L;   // no length yet
            if (elSec != lastElapsedSec) {
                lastElapsedSec = elSec;
                elapsed.setText(Ui.time(pos));
            }
            if (remSec != lastRemainSec) {
                lastRemainSec = remSec;
                remain.setText(showTotal || t.duration <= 0 ? Ui.length(t.duration) : "-" + Ui.time(remVal));
            }
        }
        if (panel == 1) {
            lyrics.setPosition(pos);
            if (!immOn && !wide && openP > 0.98f && Player.playing && lyrics.res != null && lyrics.res.synced
                    && SystemClock.uptimeMillis() - lyricActiveMs > 4500L) setImmersive(true);
        }
        strip.follow(pos);
        if (nowMs - badgeAt >= 2000L) refreshAudioBadge();
    }

    /** Icon of the device the sound goes to (phone, earbuds, BT, USB, PC…), as on the output chip. */
    private int devIcon = -1;

    /** B1B7: in the safe column the output button stands in for the chip, so it shows that device; elsewhere the generic output icon. */
    private void syncOutIcon(boolean animate) {
        int want = railed && devIcon >= 0 ? devIcon : Icons.OUTPUT;
        outBtn.face = oneui && !railed ? OneGlyph::output : null;
        outBtn.set(want, animate && getVisibility() == VISIBLE);
    }

    private void refreshAudioBadge() {
        badgeAt = SystemClock.uptimeMillis();
        AudioInfo.OutputSpec spec = AudioInfo.current(getContext());
        int tier = AudioInfo.hiResTier(getContext(), spec);
        hiResTier = tier;
        float wantMasterBg = (tier == AudioInfo.TIER_MASTER && NpuAudio.glowEnabled(getContext())) ? 1f : 0f;
        fadeMasterBackground(wantMasterBg);
        int devIco = Player.overrideRemote != null
                ? AudioInfo.connectDeviceIcon(Player.overrideRemote.peerName, Player.overrideRemote.platform,
                        ("windows".equals(Player.overrideRemote.platform) || "googlebook".equals(Player.overrideRemote.platform)) ? "pc" : "")
                : (Player.onThisPhone()
                        ? AudioInfo.deviceIcon(spec)
                        : AudioInfo.connectDeviceIcon(Player.deviceName, Player.deviceType, ""));
        chipIcon.set(devIco, false);
        devIcon = devIco;
        syncOutIcon(true);
        String adLbl = Player.adStatusText(getContext());
        String own = adLbl.isEmpty() ? SongFormat.of(getContext(), Player.track) : "";
        if (!own.contentEquals(formatLine.getText())) formatLine.setText(own);
        if (showAdBadge(adLbl)) return;
        String fmt = spec.formatLine();
        String shortFmt = fmt.replace(" · ", " ").replace(" / ", "/").replace("USB Bit-Perfect", "USB BP");
        String label = AudioInfo.badge(tier, shortFmt, spec.external);
        boolean show = !label.isEmpty();
        boolean changed = !label.equals(lastBadgeLabel) || tier != lastBadgeTier;
        lastBadgeLabel = label;
        lastBadgeTier = tier;
        applyBadge(changed, label, tier, show);
    }

    private void fadeMasterBackground(float wantMasterBg) {
        if (Math.abs(wantMasterBg - masterBgP) > 0.01f && (masterBgAnim == null || !masterBgAnim.isRunning())) {
            if (getVisibility() == VISIBLE && openP > 0.5f) {
                masterBgAnim = Ui.animate(masterBgP, wantMasterBg, 750, Ui.ONEUI_SINE_80, a -> {
                    masterBgP = (float) a.getAnimatedValue();
                    invalidate();
                });
            } else {
                masterBgP = wantMasterBg;
            }
        }
    }

    private boolean showAdBadge(String adLbl) {
        if (!adLbl.isEmpty()) {
            boolean changed = !adLbl.equals(lastBadgeLabel) || lastBadgeTier != AudioInfo.TIER_GOLD;
            lastBadgeLabel = adLbl;
            lastBadgeTier = AudioInfo.TIER_GOLD;
            if (changed) {
                audioBadge.update(adLbl, AudioInfo.TIER_GOLD);
                if (!GlassMenu.isSourceHidden(audioBadge)) audioBadge.setVisibility(VISIBLE);
                content.requestLayout();
            }
            return true;
        }
        return false;
    }

    private void applyBadge(boolean changed, String label, int tier, boolean show) {
        if (changed) {
            audioBadge.update(label, tier);
            if (!GlassMenu.isSourceHidden(audioBadge)) {
                audioBadge.setVisibility(show ? VISIBLE : GONE);
            }
            if (show) content.requestLayout();
        }
    }

    /** Inline glass sheet on tapping the codec/Hi-Res badge: quick info, Bit-Perfect Assist toggle & profiles. */
    private void audioInfoSheet(View v) {
        Context c = getContext();
        AudioInfo.OutputSpec spec = AudioInfo.current(c);
        int tier = AudioInfo.hiResTier(c, spec);
        String dev = spec.deviceName.isEmpty() ? c.getString(R.string.this_device) : spec.deviceName;
        String fmt = spec.formatLine().isEmpty() ? (spec.bits + "bit / " + spec.khzText()) : spec.formatLine();
        String sheetTitle = dev + "  ·  " + fmt;

        List<GlassMenu.Entry> entries = new ArrayList<>();
        int tierRes = tier == AudioInfo.TIER_MASTER ? R.string.hires_master
                : (tier == AudioInfo.TIER_BLUE ? R.string.hires_blue
                : (tier == AudioInfo.TIER_GOLD ? R.string.hires_active : R.string.hires_none));
        entries.add(new GlassMenu.Entry(c.getString(tierRes), Icons.WAVE, tier > AudioInfo.TIER_NONE, () -> {}));

        GlassMenu.Entry glowE = addAssistEntries(c, entries);
        entries.add(glowE);
        entries.add(new GlassMenu.Entry(c.getString(R.string.bpa_open_detail), Icons.SETTINGS, false, () -> {
            close();
            main.push(new Settings.BitPerfectAssistPage(main));
        }));
        GlassMenu.sheet(main, anchorOf(v), sheetTitle, entries, v);
    }

    private GlassMenu.Entry addAssistEntries(Context c, List<GlassMenu.Entry> entries) {
        if (NpuAudio.isSupported()) {
            boolean on = NpuAudio.enabled(c);
            GlassMenu.Entry toggle = new GlassMenu.Entry(
                    c.getString(on ? R.string.bpa_disable : R.string.bpa_enable) + " (" + NpuAudio.strength(c) + "%)",
                    Icons.HEADPHONES, on, () -> {
                        NpuAudio.setEnabled(c, !on);
                        refreshAudioBadge();
                    });
            toggle.checkable = true;
            entries.add(toggle);
            String curProf = NpuAudio.profile(c);
            for (int i = 0; i < NpuAudio.PROFILES.length; i++) {
                final int idx = i;
                GlassMenu.Entry pe = new GlassMenu.Entry(c.getString(NpuAudio.PROFILE_NAMES[i]), 0,
                        on && NpuAudio.PROFILES[i].equals(curProf), () -> {
                            NpuAudio.setProfile(c, idx);
                            if (!NpuAudio.enabled(c)) NpuAudio.setEnabled(c, true);
                            refreshAudioBadge();
                        });
                pe.checkable = true;
                entries.add(pe);
            }
        } else {
            entries.add(new GlassMenu.Entry(NpuAudio.status(c), Icons.INFO, false, () -> {}));
        }
        boolean glowOn = NpuAudio.glowEnabled(c);
        GlassMenu.Entry glowE = new GlassMenu.Entry(c.getString(R.string.bpa_hires_glow), Icons.APPEARANCE, glowOn, () -> {
            MainActivity.prefs(c).edit().putBoolean(NpuAudio.PREF_HIRES_GLOW, !glowOn).apply();
            refreshAudioBadge();
            invalidate();
        });
        glowE.checkable = true;
        return glowE;
    }

    // ---------------------------------------------------------------- panels
    void setPanel(int p) {
        int old = panel;
        panel = p;
        if (p != 2) dropQueuePicks();
        lyricActivity();
        if (p == 0 || p != old) setImmersive(false);
        syncActionButtons(getVisibility() == VISIBLE && openP > 0.5f);
        if (p == 1) loadLyrics();
        if (p == 2) {
            showPlayingRow = true;
            loadQueue();
        }
        if (p != 0) updatePanelVisibility();
        if (slideWidePanel(old, p)) return;
        float to = p == 0 ? 0f : 1f;
        if (modeAnim != null) modeAnim.cancel();
        if (old != 0 && p != 0) {
            panelHost.setAlpha(0f);
            panelHost.animate().alpha(1f).setDuration(220).start();
            return;
        }
        modeAnim = Ui.animate(mode, to, fluid() ? 420 : 520, fluid() ? Ui.FLUID : Ui.EMPHASIZED, a -> { mode = (float) a.getAnimatedValue(); applyMode(); });
        modeAnim.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator a) { if (panel == 0) updatePanelVisibility(); }
        });
    }

    private boolean slideWidePanel(int old, int p) {
        if (wide) {
            // two-pane: the right pane just cross-fades between lyrics and the queue
            mode = 0f;
            updatePanelVisibility();
            boolean slide = centreWhenClosed(getWidth(), getHeight()) && ((old == 0) != (p == 0));
            if (slide) {
                // wide foldable: the centred cover + controls glide to the left as the pane comes in (and back)
                if (p == 0) panelHost.setVisibility(VISIBLE);   // keep it on screen while it slides away
                float from = sideK, to = p == 0 ? 0f : 1f;
                if (sideAnim != null) sideAnim.cancel();
                sideAnim = Ui.animate(from, to, fluid() ? 420 : 520, fluid() ? Ui.FLUID : Ui.EMPHASIZED, a -> {
                    sideK = (float) a.getAnimatedValue();
                    panelHost.setAlpha(Ui.clamp((sideK - 0.35f) / 0.65f, 0f, 1f));
                    panelHost.setTranslationX(Ui.dpf(56) * (1f - sideK));
                    content.requestLayout();
                    invalidate();
                });
                sideAnim.addListener(new android.animation.AnimatorListenerAdapter() {
                    @Override public void onAnimationEnd(android.animation.Animator a) { if (panel == 0) updatePanelVisibility(); }
                });
                applyMode();
                return true;
            }
            sideK = 1f;
            panelHost.setTranslationX(0f);
            panelHost.setAlpha(0f);
            panelHost.animate().alpha(p == 0 ? 0f : 1f).setDuration(260).start();
            applyMode();
            return true;
        }
        return false;
    }

    /**
     * Fold / unfold with lyrics or the queue open: the two-pane layout keeps mode at 0 (pane beside the cover),
     * the phone layout shows the pane full-screen at mode 1. Without this, folding left the pane "open" while the
     * phone layout still showed the cover.
     */
    private void syncPanelForShape() {
        if (modeAnim != null) { modeAnim.cancel(); modeAnim = null; }
        if (sideAnim != null) { sideAnim.cancel(); sideAnim = null; }
        panelHost.animate().cancel();
        panelHost.setTranslationX(0f);
        if (wide) {
            mode = 0f;
            sideK = panel == 0 ? 0f : 1f;
            panelHost.setAlpha(panel == 0 ? 0f : 1f);
        } else {
            mode = panel == 0 ? 0f : 1f;
            sideK = 1f;
            panelHost.setAlpha(1f);
            if (panel == 0) setImmersive(false);
        }
        updatePanelVisibility();
        applyMode();
        if (panel == 1) lyricActivity();
        content.requestLayout();
        invalidate();
    }

    private void updatePanelVisibility() {
        panelHost.setVisibility(panel == 0 ? INVISIBLE : VISIBLE);
        lyricsPage.setVisibility(panel == 1 ? VISIBLE : GONE);
        queueScroll.setVisibility(panel == 2 ? VISIBLE : GONE);
        if (panel != 2) dropUndo();
        if (panel == 1) syncLyricsToolbar();
    }

    private View buildLyricsToolbar(Context c) {
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(c);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout bar = new LinearLayout(c);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        addTranslationButtons(bar, c);
        transBtn.setActive(showTrans());

        lyricsEditChip = toolPill(c, c.getString(R.string.lyrics_local_edit), true, v -> showLocalLyricsEditor(Player.track, false));
        bar.addView(lyricsEditChip, toolLp(Ui.dp(12)));

        lyricsTplChip = toolPill(c, c.getString(R.string.lyrics_template_fetch), false, v -> showLocalLyricsEditor(Player.track, true));
        bar.addView(lyricsTplChip, toolLp(Ui.dp(8)));

        TextView minus = lyricsMinusChip = toolPill(c, "-0.1s", false, v -> nudgeSync(-100L));
        bar.addView(minus, toolLp(Ui.dp(10)));

        lyricsOffChip = Ui.text(c, "0.0s", 11.5f, Ui.semibold, 0xCCFFFFFF);
        lyricsOffChip.setPadding(Ui.dp(6), 0, Ui.dp(6), 0);
        bar.addView(lyricsOffChip, toolLp(Ui.dp(2)));

        TextView plus = lyricsPlusChip = toolPill(c, "+0.1s", false, v -> nudgeSync(100L));
        bar.addView(plus, toolLp(Ui.dp(2)));
        tintLyricsTools();

        hs.addView(bar);
        return hs;
    }

    private void addTranslationButtons(LinearLayout bar, Context c) {
        bar.setPadding(Ui.dp(24), Ui.dp(2), Ui.dp(24), Ui.dp(8));

        romanBtn = new DiscButton(c, Icons.ROMANIZE);
        romanBtn.setOnClickListener(v -> { popButton(v); toggleRoman(); });
        romanBtn.setContentDescription(c.getString(R.string.lyrics_romanize));
        bar.addView(romanBtn, new LinearLayout.LayoutParams(Ui.dp(34), Ui.dp(34)));
        transBtn = new DiscButton(c, Icons.TRANSLATE);
        transBtn.setOnClickListener(v -> { popButton(v); toggleTrans(); });
        transBtn.setContentDescription(c.getString(R.string.lyrics_translate));
        LinearLayout.LayoutParams tbl = new LinearLayout.LayoutParams(Ui.dp(34), Ui.dp(34));
        tbl.leftMargin = Ui.dp(8);
        bar.addView(transBtn, tbl);
        srcBtn = new DiscButton(c, Icons.LYRIC_SOURCE);
        srcBtn.setOnClickListener(v -> { popButton(v); showSourcePicker(srcBtn); });
        srcBtn.setContentDescription(c.getString(R.string.lyrics_source_pick));
        LinearLayout.LayoutParams sbl = new LinearLayout.LayoutParams(Ui.dp(34), Ui.dp(34));
        sbl.leftMargin = Ui.dp(8);
        bar.addView(srcBtn, sbl);
        romanBtn.setActive(showRoman());
    }

    private TextView toolPill(Context c, String label, boolean accent, OnClickListener click) {
        TextView tv = Ui.text(c, label, 12f, Ui.semibold, 0xFFFFFFFF);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(Ui.dp(12), Ui.dp(6), Ui.dp(12), Ui.dp(6));
        tv.setBackground(toolPillGround(accent, false));
        tv.setOnClickListener(click);
        Ui.press(tv, 0.92f);
        return tv;
    }

    private android.graphics.drawable.Drawable toolPillGround(boolean accent, boolean light) {
        if (Ui.eStyle && accent) return Expressive.filled(100);
        android.graphics.drawable.GradientDrawable bg = Ui.round(accent ? Ui.alpha(Ui.ACCENT, 0.34f) : light ? 0x141F1F1F : 0x26FFFFFF, 100);
        if (!oneui) bg.setStroke(Math.max(1, Ui.dp(0.8f)), accent ? Ui.alpha(Ui.ACCENT, 0.72f) : light ? 0x261F1F1F : 0x33FFFFFF);
        return bg;
    }

    /** Android style on a light theme puts the lyrics toolbar on a white stage: switch the plain pills to dark ink. */
    private void tintLyricsTools() {
        boolean el = pale();
        for (TextView tv : new TextView[]{lyricsTplChip, lyricsMinusChip, lyricsPlusChip, lyricsEditChip}) {
            if (tv == null) continue;
            boolean edit = tv == lyricsEditChip && !oneui;   // the other styles mark it with their accent
            tv.setTextColor(edit ? 0xFFFFFFFF : oneui ? oText : el ? 0xFF1F1F1F : 0xFFFFFFFF);
            tv.setBackground(toolPillGround(edit, el));
        }
        if (lyricsOffChip != null) lyricsOffChip.setTextColor(el ? 0xCC1F1F1F : 0xCCFFFFFF);
    }

    private static LinearLayout.LayoutParams toolLp(int leftMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = leftMargin;
        return lp;
    }

    private void nudgeSync(long deltaMs) {
        Player.Track t = Player.track;
        if (t == null || t.id == null) return;
        long next = Lyrics.syncOffsetMs(getContext(), t.id) + deltaMs;
        Lyrics.setSyncOffsetMs(getContext(), t.id, next);
        syncLyricsToolbar();
        lyrics.invalidate();
    }

    private void syncLyricsToolbar() {
        if (lyricsOffChip == null || lyricsEditChip == null) return;
        Player.Track t = Player.track;
        Context c = getContext();
        long off = (t == null || t.id == null) ? 0L : Lyrics.syncOffsetMs(c, t.id);
        lyricsOffChip.setText(String.format(java.util.Locale.US, "%+.1fs", off / 1000f));
        boolean hasLoc = Lyrics.hasLocalLyrics(c, t);
        lyricsEditChip.setText(hasLoc ? (c.getString(R.string.lyrics_local_saved_badge) + " ✓") : c.getString(R.string.lyrics_local_edit));
    }

    private void loadLyrics() {
        syncLyricsToolbar();
        lyrics.set(null, getContext().getString(R.string.lyrics_loading_title));   // cached lyrics replace this synchronously
        final Player.Track t = Player.track;
        boolean hasLoc = Lyrics.hasLocalLyrics(getContext(), t);
        if (!hasLoc && !Settings.pref(getContext(), "lyrics", true)) { lyrics.set(null, getContext().getString(R.string.lyrics_off)); return; }
        // settings changes clear the lyrics cache: reload this pane right away instead of keeping stale lines
        Lyrics.onCleared = () -> { if (panel == 1 && isAttachedToWindow()) loadLyrics(); };
        if (strip != null) strip.setLoading(t == null ? null : t.id);
        Lyrics.fetch(t, r -> {
            // compare by id: the player replaces the Track object for the same song (state pushes), which
            // dropped the result and left the pane on "loading" for good
            Player.Track now = Player.track;
            if (now == null || t == null || !java.util.Objects.equals(t.id, now.id)) return;
            boolean empty = r == null || (r.lines.isEmpty() && !r.instrumental);
            lyrics.set(empty ? null : r, getContext().getString(R.string.lyrics_none_msg));
            strip.set(r, true);
            refreshOnDemand(true);
            syncLyricsToolbar();
            tick();
        });
    }

    // ---------------------------------------------------------------- B1A1: romanize / translate buttons
    private boolean showRoman() { return MainActivity.prefs(getContext()).getBoolean("lyr_show_ro", false); }
    private boolean showTrans() { return MainActivity.prefs(getContext()).getBoolean("lyr_show_tr", Lyrics.showKoreanSubtitles(getContext())); }

    private void toggleRoman() {
        boolean on = !showRoman();
        MainActivity.prefs(getContext()).edit().putBoolean("lyr_show_ro", on).apply();
        refreshOnDemand(false);
    }

    private void toggleTrans() {
        boolean on = !showTrans();
        MainActivity.prefs(getContext()).edit().putBoolean("lyr_show_tr", on).apply();
        refreshOnDemand(false);
    }

    /** Fetches what the two buttons need for the lyrics on screen and hands the lines to the lyrics view. */
    private void refreshOnDemand(boolean newLyrics) {
        final Lyrics.Result result = lyrics.res;
        final Player.Track t = Player.track;
        String key = result == null || t == null ? null : t.id + "|" + result.source + "|" + result.lines.size();
        if (newLyrics || !java.util.Objects.equals(key, odKey)) { odRoman = null; odTrans = null; odKey = key; }
        final boolean wantRo = showRoman(), wantTr = showTrans();
        if (romanBtn != null) { romanBtn.setActive(wantRo); romanBtn.setLoading(false); }
        if (transBtn != null) { transBtn.setActive(wantTr); transBtn.setLoading(false); }
        lyrics.setExtras(wantRo ? odRoman : null, wantTr ? odTrans : null, wantTr);
        if (result == null || t == null) return;
        final String k = key;
        for (int pass = 0; pass < 2; pass++) {
            final boolean ro = pass == 0;
            if (ro ? (!wantRo || odRoman != null) : (!wantTr || odTrans != null)) continue;
            if (!ro && hasNativeTrans(result)) continue;   // the source's own translation lines are shown as they are
            final DiscButton b = ro ? romanBtn : transBtn;
            if (b != null) b.setLoading(true);
            final Context ctx = getContext();
            Spotify.IO.execute(() -> {
                LyricsTranslate.OnDemand od = null;
                try { od = LyricsTranslate.onDemand(ctx, t.id, result, ro); } catch (Throwable ignored) {}
                final LyricsTranslate.OnDemand res = od;
                post(() -> {
                    if (!java.util.Objects.equals(k, odKey)) return;
                    if (b != null) b.setLoading(false);
                    if (res == null) { Player.toast(R.string.lyrics_mt_failed); return; }
                    if (res.sameLanguage) { Player.toast(ro ? R.string.lyrics_roman_same : R.string.lyrics_trans_same); }
                    if (ro) odRoman = res; else odTrans = res;
                    lyrics.setExtras(showRoman() ? odRoman : null, showTrans() ? odTrans : null, showTrans());
                });
            });
        }
    }

    private static boolean hasNativeTrans(Lyrics.Result r) {
        for (Lyrics.Line l : r.lines) if (l.trans != null && !l.trans.isEmpty()) return true;
        return false;
    }

    /** Page grab: title, visible text and HTML of what the user is looking at. */
    private static final String NAMU_GRAB_JS = "(function(){var d=document;"
            + "var h=d.documentElement?d.documentElement.outerHTML:'';if(h.length>4000000)h=h.substring(0,4000000);"
            + "return JSON.stringify([d.title||'',d.body?d.body.innerText:'',h]);})()";

    /**
     * Namuwiki in an in-app browser, limited to namu.wiki (and Cloudflare's own check page). The user opens the
     * song's article; "import" hands back {title, visible text, html} of the page as rendered.
     */
    private void showNamuPicker(Context c, String startUrl, java.util.function.Consumer<String[]> onPage) {
        final android.webkit.WebView webView = new android.webkit.WebView(c);
        android.webkit.WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);          // Namuwiki and its Cloudflare check need scripts
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        watchNamuPages(webView);
        int hgt = Math.round(getResources().getDisplayMetrics().heightPixels * 0.7f);
        FrameLayout frame = new FrameLayout(c);
        frame.addView(webView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, hgt));
        final android.app.AlertDialog d = new android.app.AlertDialog.Builder(c)
                .setTitle(R.string.lyrics_namu_picker_title)
                .setView(frame)
                .setPositiveButton(R.string.lyrics_namu_import, null)
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        wireNamuImport(d, webView, onPage);
        d.setOnDismissListener(x -> { webView.stopLoading(); webView.destroy(); });
        webView.loadUrl(startUrl);
        d.show();
    }

    private void watchNamuPages(android.webkit.WebView webView) {
        webView.setWebViewClient(new android.webkit.WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(android.webkit.WebView v, android.webkit.WebResourceRequest req) {
                android.net.Uri u = req.getUrl();
                String h = u.getHost() == null ? "" : u.getHost().toLowerCase(java.util.Locale.ROOT);
                boolean ok = "https".equalsIgnoreCase(u.getScheme())
                        && (h.equals("namu.wiki") || h.endsWith(".namu.wiki") || h.equals("challenges.cloudflare.com"));
                return !ok;
            }
        });
    }

    private void wireNamuImport(android.app.AlertDialog d, android.webkit.WebView webView, java.util.function.Consumer<String[]> onPage) {
        d.setOnShowListener(x -> {
            // AlertDialog blocks the keyboard when its view has no EditText; the page's search box needs it
            if (d.getWindow() != null) d.getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | android.view.WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
            d.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(b ->
                    webView.evaluateJavascript(NAMU_GRAB_JS, val -> {
                        String[] page = null;
                        try {
                            String json = new org.json.JSONArray("[" + val + "]").getString(0);
                            org.json.JSONArray arr = new org.json.JSONArray(json);
                            page = new String[]{arr.optString(0), arr.optString(1), arr.optString(2)};
                        } catch (Exception ignored) {}
                        d.dismiss();
                        if (page != null) onPage.accept(page);
                    }));
        });
    }

    void showLocalLyricsEditor(Player.Track targetTrack, boolean focusTemplate) {
        final Player.Track t = targetTrack != null ? targetTrack : Player.track;
        if (t == null) { Player.toast(R.string.nothing_playing); return; }
        new LocalLyricsEditor(main != null ? main : getContext(), t).show(focusTemplate);
    }

    /** The dialog for a song's own lyrics: fetch a template, open Namuwiki, import a file, edit and save. */
    private final class LocalLyricsEditor {
        private final String[][] PROVIDERS = {
                {Lyrics.SRC_NAMU, getContext().getString(R.string.lyr_namu)},
                {Lyrics.SRC_LRCLIB, "LRCLIB"},
                {Lyrics.SRC_NETEASE, "NetEase"},
                {Lyrics.SRC_QQ, "QQ Music"},
                {Lyrics.SRC_KUGOU, "Kugou"},
                {"current", getContext().getString(R.string.lyr_now)}
        };

        private final Context c;
        private final Player.Track t;
        private final LinearLayout box;
        private final List<TextView> pills = new ArrayList<>();
        private String provider = Lyrics.SRC_NAMU;
        private String sourceLabel = getContext().getString(R.string.lyr_local);
        private TextView fetchBtn, checkTv;
        private android.widget.EditText titleOrUrlEd, artistEd, bodyEd;

        LocalLyricsEditor(Context c, Player.Track t) {
            this.c = c;
            this.t = t;
            box = new LinearLayout(c);
        }

        void show(boolean focusTemplate) {
            android.widget.ScrollView scroll = new android.widget.ScrollView(c);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(Ui.dp(20), Ui.dp(10), Ui.dp(20), Ui.dp(8));
            scroll.addView(box);

            TextView headSub = Ui.text(c, (t.name == null ? "" : t.name) + " · " + (t.artist == null ? "" : t.artist), 13f, Ui.semibold, Ui.text2());
            box.addView(headSub, Widgets.MW);
            addProviderPills();
            addQueryFields();
            addButtons();
            addBody();
            showDialog(scroll);
            if (focusTemplate && bodyEd.getText().toString().trim().isEmpty()) {
                checkTv.post(this::fetchTemplate);
            }
        }

        private void addProviderPills() {
            TextView srcLbl = Ui.text(c, c.getString(R.string.lyrics_template_source), 12f, Ui.semibold, Ui.text2());
            LinearLayout.LayoutParams sllp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sllp.topMargin = Ui.dp(10);
            box.addView(srcLbl, sllp);

            android.widget.HorizontalScrollView provScroll = new android.widget.HorizontalScrollView(c);
            provScroll.setHorizontalScrollBarEnabled(false);
            LinearLayout provRow = new LinearLayout(c);
            provRow.setOrientation(LinearLayout.HORIZONTAL);
            provRow.setPadding(0, Ui.dp(6), 0, Ui.dp(6));
            provScroll.addView(provRow);
            box.addView(provScroll, Widgets.MW);

            for (String[] pv : PROVIDERS) {
                TextView p = Ui.text(c, pv[1], 12.5f, Ui.semibold, Ui.text());
                p.setPadding(Ui.dp(12), Ui.dp(7), Ui.dp(12), Ui.dp(7));
                p.setOnClickListener(v -> { provider = pv[0]; refreshPills(); });
                LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                plp.rightMargin = Ui.dp(6);
                pills.add(p);
                provRow.addView(p, plp);
            }
            refreshPills();
        }

        private void refreshPills() {
            for (int i = 0; i < PROVIDERS.length; i++) {
                boolean active = PROVIDERS[i][0].equals(provider);
                TextView p = pills.get(i);
                p.setTextColor(active ? 0xFFFFFFFF : Ui.text());
                p.setBackground(Expressive.chip(active));
            }
        }

        private void addQueryFields() {
            titleOrUrlEd = new android.widget.EditText(c);
            titleOrUrlEd.setSingleLine(true);
            titleOrUrlEd.setHint(R.string.lyrics_template_query_hint);
            titleOrUrlEd.setText(t.name == null ? "" : t.name);
            box.addView(titleOrUrlEd, Widgets.MW);

            artistEd = new android.widget.EditText(c);
            artistEd.setSingleLine(true);
            artistEd.setHint(R.string.lyrics_template_artist_hint);
            artistEd.setText(t.artist == null ? "" : t.artist);
            box.addView(artistEd, Widgets.MW);
        }

        private void addButtons() {
            LinearLayout btnRow = new LinearLayout(c);
            btnRow.setOrientation(LinearLayout.HORIZONTAL);
            btnRow.setPadding(0, Ui.dp(6), 0, Ui.dp(6));
            fetchBtn = Ui.text(c, c.getString(R.string.lyrics_template_fetch), 12.5f, Ui.bold, 0xFFFFFFFF);
            fetchBtn.setPadding(Ui.dp(14), Ui.dp(8), Ui.dp(14), Ui.dp(8));
            fetchBtn.setBackground(Expressive.chip(true));
            LinearLayout.LayoutParams fblp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            fetchBtn.setGravity(Gravity.CENTER);
            btnRow.addView(fetchBtn, fblp);

            TextView fileBtn = Ui.text(c, c.getString(R.string.lyrics_import_file), 12.5f, Ui.semibold, Ui.text());
            fileBtn.setPadding(Ui.dp(14), Ui.dp(8), Ui.dp(14), Ui.dp(8));
            fileBtn.setBackground(Expressive.chip(false));
            LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            flp.leftMargin = Ui.dp(8);
            fileBtn.setGravity(Gravity.CENTER);
            btnRow.addView(fileBtn, flp);
            box.addView(btnRow, Widgets.MW);
            fetchBtn.setOnClickListener(v -> fetchTemplate());
            fileBtn.setOnClickListener(v -> importFile());
            addNamuButton();
        }

        private void addNamuButton() {
            // Namuwiki answers the app's own requests with a Cloudflare check: let the user open the article in an
            // in-app browser (they pass any check themselves, and can find articles whose title differs from Spotify's)
            TextView namuBtn = Ui.text(c, c.getString(R.string.lyrics_namu_open), 12.5f, Ui.semibold, Ui.text());
            namuBtn.setPadding(Ui.dp(14), Ui.dp(8), Ui.dp(14), Ui.dp(8));
            namuBtn.setBackground(Expressive.chip(false));
            namuBtn.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams nblp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            nblp.bottomMargin = Ui.dp(6);
            box.addView(namuBtn, nblp);
            namuBtn.setOnClickListener(v -> openNamuwiki());
        }

        private void addBody() {
            checkTv = Ui.text(c, "", 12f, Ui.semibold, Ui.ACCENT);
            checkTv.setSingleLine(false);
            checkTv.setPadding(Ui.dp(4), Ui.dp(4), Ui.dp(4), Ui.dp(6));
            box.addView(checkTv, Widgets.MW);

            bodyEd = new android.widget.EditText(c);
            bodyEd.setHint(R.string.lyrics_editor_hint);
            bodyEd.setMinLines(8);
            bodyEd.setMaxLines(14);
            bodyEd.setGravity(Gravity.TOP | Gravity.START);
            bodyEd.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13.5f);
            String initialRaw = Lyrics.readLocalRaw(c, t);
            if (initialRaw.isEmpty() && lyrics.res != null) initialRaw = Lyrics.serializeEditable(lyrics.res);
            bodyEd.setText(initialRaw);
            box.addView(bodyEd, Widgets.MW);
            updateCheck();
            bodyEd.addTextChangedListener(new android.text.TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int a, int b, int d) {}
                @Override public void onTextChanged(CharSequence s, int a, int b, int d) {}
                @Override public void afterTextChanged(android.text.Editable e) { updateCheck(); }
            });
        }

        /** Says under the fields how many lines the text has and whether they are synced. */
        private void updateCheck() {
            String raw = bodyEd.getText().toString();
            Lyrics.Result parsed = Lyrics.parseCustomText(raw, sourceLabel);
            if (parsed == null || parsed.lines.isEmpty()) {
                checkTv.setText(R.string.lyrics_check_empty);
                checkTv.setTextColor(Ui.text2());
                return;
            }
            int transCnt = 0;
            for (Lyrics.Line ln : parsed.lines) if (ln.trans != null && !ln.trans.isEmpty()) transCnt++;
            String extra = transCnt > 0 ? c.getString(R.string.lyr_trans_count, transCnt) : "";
            checkTv.setText(c.getString(parsed.synced ? R.string.lyrics_check_synced : R.string.lyrics_check_plain,
                    parsed.lines.size(), extra));
            checkTv.setTextColor(Ui.ACCENT);
        }

        private void fetchTemplate() {
            String q = titleOrUrlEd.getText().toString().trim();
            String a = artistEd.getText().toString().trim();
            String customUrl = q.startsWith("http://") || q.startsWith("https://") ? q : "";
            String qTitle = customUrl.isEmpty() ? q : (t.name == null ? "" : t.name);
            String provLbl = "current".equals(provider) ? c.getString(R.string.lyr_now) : Lyrics.SRC_NAMU.equals(provider) ? c.getString(R.string.lyr_namu) : Lyrics.providerName(provider);
            checkTv.setText(c.getString(R.string.lyrics_template_loading, provLbl));
            checkTv.setTextColor(Ui.text2());
            fetchBtn.setEnabled(false);
            Lyrics.fetchTemplate(c, provider, qTitle, a, customUrl, t, tr -> showTemplate(tr, provLbl));
        }

        private void showTemplate(Lyrics.TemplateResult tr, String provLbl) {
            fetchBtn.setEnabled(true);
            if (tr != null && tr.ok) {
                sourceLabel = c.getString(R.string.lyr_local) + " (" + tr.providerLabel + ")";
                bodyEd.setText(tr.rawText);
                String extra = tr.synced ? c.getString(R.string.lyr_synced_mark) : "";
                if (tr.hasTrans) extra += c.getString(R.string.lyr_trans_mark);
                checkTv.setText(c.getString(R.string.lyrics_template_ok, tr.providerLabel, tr.lineCount, extra));
                checkTv.setTextColor(Ui.ACCENT);
            } else {
                checkTv.setText(c.getString(R.string.lyrics_template_empty, provLbl));
                checkTv.setTextColor(0xFFFF453A);
            }
        }

        private void openNamuwiki() {
            String q = titleOrUrlEd.getText().toString().trim();
            String start;
            if (Lyrics.isAllowedCustomNamuUrl(q)) start = q;
            else {
                String a = Lyrics.primaryArtist(artistEd.getText().toString().trim());
                String query = (q + " " + a).trim();
                start = "https://namu.wiki/Search?q=" + Spotify.enc(query).replace("+", "%20");
            }
            showNamuPicker(c, start, page -> {
                checkTv.setText(c.getString(R.string.lyrics_template_loading, c.getString(R.string.lyr_namu)));
                checkTv.setTextColor(Ui.text2());
                importPage(page);
            });
        }

        private void importPage(String[] page) {
            Lyrics.importNamuPage(page[0], page[1], page[2], bodyEd.getText().toString(), this::showNamuResult);
        }

        private void showNamuResult(Lyrics.TemplateResult tr) {
            if (tr != null && tr.ok) {
                sourceLabel = c.getString(R.string.lyr_local) + " (" + c.getString(R.string.lyr_namu) + ")";
                bodyEd.setText(tr.rawText);
                if (tr.error.startsWith("merged:")) {
                    int matched = Integer.parseInt(tr.error.substring(7));
                    checkTv.setText(c.getString(R.string.lyrics_namu_merged, matched, tr.lineCount));
                } else {
                    String extra = tr.hasTrans ? c.getString(R.string.lyr_trans_mark) : "";
                    checkTv.setText(c.getString(R.string.lyrics_template_ok, tr.providerLabel, tr.lineCount, extra));
                }
                checkTv.setTextColor(Ui.ACCENT);
            } else {
                checkTv.setText(R.string.lyrics_namu_page_empty);
                checkTv.setTextColor(0xFFFF453A);
            }
        }

        private void importFile() {
            if (main == null) return;
            main.pickLyricsFile(txt -> {
                if (txt != null && !txt.trim().isEmpty()) {
                    sourceLabel = c.getString(R.string.lyr_local) + " (" + c.getString(R.string.lyr_file) + ")";
                    bodyEd.setText(txt);
                }
            });
        }

        private void showDialog(View content) {
            android.app.AlertDialog.Builder b = new android.app.AlertDialog.Builder(c)
                    .setTitle(R.string.lyrics_local_edit)
                    .setView(content)
                    .setPositiveButton(R.string.lyrics_save_local, (d, w) -> save())
                    .setNegativeButton(android.R.string.cancel, null);
            if (Lyrics.hasLocalLyrics(c, t)) {
                b.setNeutralButton(R.string.lyrics_delete_local, (d, w) -> {
                    Lyrics.deleteLocalLyrics(c, t);
                    Toast.makeText(c, R.string.lyrics_deleted_toast, Toast.LENGTH_SHORT).show();
                    loadLyrics();
                });
            }
            b.show();
        }

        private void save() {
            String txt = bodyEd.getText().toString();
            if (Lyrics.saveLocalLyrics(c, t, txt, sourceLabel)) {
                Toast.makeText(c, R.string.lyrics_saved_toast, Toast.LENGTH_SHORT).show();
                if (panel != 1) openPanel(1);
                else loadLyrics();
            } else {
                Toast.makeText(c, R.string.lyrics_check_empty, Toast.LENGTH_SHORT).show();
            }
        }
    }

    private QueueWaveView activeQueueWave;
    private OneMotion.Dots queueDots;

    /** Live animated 4-bar white equalizer shown at the right edge of the currently playing queue row. */
    private static final class QueueWaveView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private boolean running;
        private final Runnable frame = new Runnable() {
            @Override public void run() {
                if (!running || !isAttachedToWindow()) { running = false; return; }
                boolean move = !Power.saving() && Power.onScreen(QueueWaveView.this);
                if (move) invalidate();
                if (Player.playing) Power.again(QueueWaveView.this, this, move, 264L);
                else running = false;
            }
        };

        QueueWaveView(Context c) {
            super(c);
            p.setColor(0xFFFFFFFF);
        }

        void syncPlaying() {
            if (Player.playing && isAttachedToWindow() && isShown() && getWindowVisibility() == VISIBLE) {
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
            syncPlaying();
        }

        @Override protected void onDetachedFromWindow() {
            running = false;
            removeCallbacks(frame);
            super.onDetachedFromWindow();
        }

        /** Hidden panel or app in the background: no timer. */
        @Override public void onVisibilityAggregated(boolean visible) {
            super.onVisibilityAggregated(visible);
            if (visible) syncPlaying();
            else {
                running = false;
                removeCallbacks(frame);
            }
        }

        private static final float[] Q_FREQS = {5.4f, 7.1f, 6.2f, 4.9f};
        private static final float[] Q_PHASES = {0.0f, 1.4f, 2.7f, 0.8f};
        private static final float[] Q_IDLE = {0.32f, 0.55f, 0.42f, 0.28f};
        private LinearGradient eGrad;
        private float eGradTop, eGradBot;
        private int eGradCol0, eGradCol2;

        @Override protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            int bars = 4;
            float bw = Ui.dpf(2.4f);
            float gap = Ui.dpf(2.2f);
            float totalW = bars * bw + (bars - 1) * gap;
            float x0 = (w - totalW) * 0.5f;
            float maxH = Math.min(h * 0.72f, Ui.dpf(15f));
            float minH = Ui.dpf(3.2f);
            float cy = h * 0.5f;
            double t = Power.motionMs() / 1000.0;
            p.setColor(Player.playing ? 0xFFFFFFFF : 0xB8FFFFFF);
            // Android style: the voice-input waveform of the film, blue turning lavender
            if (Ui.eStyle) {
                float top = cy - maxH / 2f, bot = cy + maxH / 2f;
                int c0 = GFx.base(GFx.BLUE), c2 = GFx.tail(GFx.BLUE);
                if (eGrad == null || eGradTop != top || eGradBot != bot || eGradCol0 != c0 || eGradCol2 != c2) {
                    eGradTop = top; eGradBot = bot; eGradCol0 = c0; eGradCol2 = c2;
                    eGrad = new LinearGradient(0, top, 0, bot, GFx.colors(GFx.BLUE), GFx.stops(0.45f), Shader.TileMode.CLAMP);
                }
                p.setShader(eGrad);
            } else {
                p.setShader(null);
            }
            for (int i = 0; i < bars; i++) {
                float k = Player.playing
                        ? (0.5f + 0.5f * (float) Math.sin(t * Q_FREQS[i] + Q_PHASES[i]) * (0.78f + 0.22f * (float) Math.cos(t * 2.3 + i)))
                        : Q_IDLE[i];
                float bh = minH + (maxH - minH) * Ui.clamp(k, 0f, 1f);
                float bx = x0 + i * (bw + gap);
                r.set(bx, cy - bh * 0.5f, bx + bw, cy + bh * 0.5f);
                c.drawRoundRect(r, bw * 0.5f, bw * 0.5f, p);
            }
        }
    }

    private View queueRow(Context c, String name, String artist, String art, boolean isCurrent) {
        return queueRow(c, name, artist, art, isCurrent, -1, null, null, null);
    }

    private View queueRow(Context c, String name, String artist, String art, boolean isCurrent, int absIdx,
                          java.util.function.BiConsumer<Integer, Integer> onMove, java.util.function.IntConsumer onRemove) {
        return queueRow(c, name, artist, art, isCurrent, absIdx, onMove, onRemove, null);
    }

    private View queueRow(Context c, String name, String artist, String art, boolean isCurrent, int absIdx,
                          java.util.function.BiConsumer<Integer, Integer> onMove, java.util.function.IntConsumer onRemove,
                          Player.Track track) {
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(oneui ? 24 : 14), Ui.dp(oneui ? 11 : 8), Ui.dp(oneui ? 16 : 10), Ui.dp(oneui ? 11 : 8));
        row.setTag(absIdx);
        if (isCurrent) queuePlayingRow = row;
        Img.ArtView a = new Img.ArtView(c, oneui ? One.ROW_COVER_RADIUS : 7);
        a.setUrl(art);
        if (oneui) {
            FrameLayout box = new FrameLayout(c);
            box.addView(a);
            if (isCurrent) {
                OneMotion.Dots dots = new OneMotion.Dots(c, 0xFFFFFFFF);
                FrameLayout dim = new FrameLayout(c);
                dim.setBackground(Ui.round(0x66000000, One.ROW_COVER_RADIUS));
                dim.addView(dots, new FrameLayout.LayoutParams(Ui.dp(24), Ui.dp(24), Gravity.CENTER));
                box.addView(dim);
                queueDots = dots;
            }
            row.addView(box, new LinearLayout.LayoutParams(Img.thumbW(art, Ui.dp(48)), Ui.dp(48)));
        } else row.addView(a, new LinearLayout.LayoutParams(Img.thumbW(art, Ui.dp(44)), Ui.dp(44)));
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.dp(oneui ? 16 : 12), 0, Ui.dp(6), 0);
        boolean el = pale();
        if (oneui) {
            col.addView(Ui.text(c, name, 17, Ui.regular, oText), Widgets.MW);
            col.addView(Ui.text(c, artist, 13, Ui.regular, oSecond), Widgets.MW);
        } else {
        col.addView(Ui.text(c, name, 15, isCurrent ? Ui.bold : Ui.medium, isCurrent && el ? GFx.deep() : (el ? 0xFF1F1F1F : 0xFFFFFFFF)), Widgets.MW);
        col.addView(Ui.text(c, artist, 13, isCurrent ? Ui.medium : Ui.regular, el ? (isCurrent ? 0xCC1F1F1F : 0xFF5E6166) : (isCurrent ? 0xDDFFFFFF : 0x99FFFFFF)), Widgets.MW);
        }
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        boolean choosing = queuePicks != null;
        if (choosing && !isCurrent && absIdx >= 0) {
            PickBar.Mark mark = new PickBar.Mark(c, el ? 0x991F1F1F : 0xAAFFFFFF);
            mark.setId(R.id.queue_mark);
            LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(Ui.dp(24), Ui.dp(24));
            ml.setMargins(Ui.dp(8), 0, Ui.dp(4), 0);
            row.addView(mark, ml);
        }
        // Item 2: quick add-to-playlist button on every queue row
        if (!choosing && track != null && main != null) {
            Icons.IconView addPl = new Icons.IconView(c, Icons.PLAYLIST_ADD, 18, el ? 0x991F1F1F : 0xAAFFFFFF);
            addPl.setPadding(Ui.dp(4), Ui.dp(4), Ui.dp(4), Ui.dp(4));
            addPl.setContentDescription(c.getString(R.string.add_to_playlist_short));
            addPl.setOnClickListener(v -> {
                popButton(v);
                main.addToUnifiedPlaylistDialog(UnifiedPlaylist.Entry.fromTrack(track));
            });
            row.addView(addPl, new LinearLayout.LayoutParams(Ui.dp(28), Ui.dp(28)));
        }
        if (isCurrent && oneui) {
            activeQueueWave = null;
        } else if (isCurrent) {
            QueueWaveView wave = new QueueWaveView(c);
            activeQueueWave = wave;
            row.addView(wave, new LinearLayout.LayoutParams(Ui.dp(26), Ui.dp(26)));
        } else if (!choosing) {
            if (onRemove != null && absIdx >= 0) {
                Icons.IconView rm = new Icons.IconView(c, Icons.CLOSE, 16, el ? 0x881F1F1F : 0x88FFFFFF);
                rm.setPadding(Ui.dp(4), Ui.dp(4), Ui.dp(4), Ui.dp(4));
                rm.setOnClickListener(v -> animateQueueRemove(row, absIdx, rm, onRemove));
                row.addView(rm, new LinearLayout.LayoutParams(Ui.dp(26), Ui.dp(26)));
                wireQueueSwipe(row, absIdx, rm, onRemove);
            }
            Icons.IconView handle = new Icons.IconView(c, Icons.DRAG, 20, el ? 0x661F1F1F : 0x66FFFFFF);
            if (onMove != null && absIdx >= 0) wireQueueDrag(handle, row, absIdx, onMove);
            row.addView(handle, new LinearLayout.LayoutParams(Ui.dp(28), Ui.dp(28)));
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (!oneui) lp.setMargins(Ui.dp(16), Ui.dp(2), Ui.dp(16), Ui.dp(2));
        row.setLayoutParams(lp);
        if (isCurrent && !oneui) {
            android.graphics.drawable.GradientDrawable border = Ui.round(el ? Ui.alpha(GFx.base(GFx.BLUE), 0.10f) : 0x1FFFFFFF, 14);
            border.setStroke(Math.max(2, Ui.dp(1.5f)), el ? GFx.base(GFx.BLUE) : 0xEEFFFFFF);
            row.setBackground(border);
        }
        return row;
    }

    /** Item 2: horizontal swipe-to-remove on upcoming queue rows. */
    private void wireQueueSwipe(View row, int absIdx, View rmBtn, java.util.function.IntConsumer onRemove) {
        final float[] startX = {0f}, startY = {0f};
        final boolean[] swiping = {false};
        final float swipeSlop = Ui.dpf(12);
        row.setOnTouchListener((v, ev) -> {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    startX[0] = ev.getRawX();
                    startY[0] = ev.getRawY();
                    swiping[0] = false;
                    return false;
                case MotionEvent.ACTION_MOVE: {
                    float dx = ev.getRawX() - startX[0];
                    float dy = ev.getRawY() - startY[0];
                    if (!swiping[0]) {
                        if (Math.abs(dx) > swipeSlop && Math.abs(dx) > Math.abs(dy) * 1.4f) {
                            swiping[0] = true;
                            row.cancelLongPress();
                            if (queueScroll != null) queueScroll.requestDisallowInterceptTouchEvent(true);
                        } else {
                            return false;
                        }
                    }
                    row.setTranslationX(dx);
                    float w = Math.max(1f, row.getWidth());
                    float frac = Ui.clamp(Math.abs(dx) / (w * 0.45f), 0f, 1f);
                    row.setAlpha(1f - frac * 0.55f);
                    row.setBackgroundColor(Ui.alpha(0xFFE92D44, frac * 0.28f));
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    if (!swiping[0]) return false;
                    swiping[0] = false;
                    if (queueScroll != null) queueScroll.requestDisallowInterceptTouchEvent(false);
                    float dx = ev.getRawX() - startX[0];
                    float thresh = Math.max(Ui.dpf(92), row.getWidth() * 0.32f);
                    if (ev.getActionMasked() == MotionEvent.ACTION_UP && Math.abs(dx) >= thresh) {
                        rmBtn.setEnabled(false);
                        float outX = dx > 0 ? row.getWidth() : -row.getWidth();
                        row.animate().translationX(outX).alpha(0f).setDuration(170).setInterpolator(Ui.FLUID_OUT)
                                .withEndAction(() -> removeFromQueue(absIdx, onRemove)).start();
                    } else {
                        row.setBackgroundColor(0);
                        row.animate().translationX(0f).alpha(1f).setDuration(200).setInterpolator(Ui.FLUID_OUT).start();
                    }
                    return true;
                }
                default:
                    return false;
            }
        });
    }

    private void removeFromQueue(int absIdx, java.util.function.IntConsumer onRemove) {
        QueueUndo.remember();
        onRemove.accept(absIdx);
        loadQueue();
        offerUndo(R.string.queue_removed);
    }

    /** B1C7: a pill over the end of the queue that takes the last removal back; it leaves by itself. */
    private void offerUndo(int what) {
        dropUndo();
        if (!QueueUndo.available()) return;
        View pill = undoPill = UndoPill.add(panelHost, -1, Ui.dp(10), what, () -> {
            dropUndo();
            if (QueueUndo.undo()) loadQueue();
        });
        pill.postDelayed(() -> { if (undoPill == pill) dropUndo(); }, UndoPill.SHOWN_MS);
    }

    private void dropUndo() {
        if (undoPill != null) panelHost.removeView(undoPill);
        undoPill = null;
    }

    private void animateQueueRemove(View row, int absIdx, View btn, java.util.function.IntConsumer onRemove) {
        btn.setEnabled(false);
        if (Power.saving() || queueList == null) {
            removeFromQueue(absIdx, onRemove);
            return;
        }
        int myIdx = queueList.indexOfChild(row);
        int step = row.getHeight() + Ui.dp(4);
        row.animate().translationX(Ui.dpf(48)).alpha(0f).setDuration(170).setInterpolator(Ui.FLUID_OUT)
                .withEndAction(() -> removeFromQueue(absIdx, onRemove)).start();
        if (myIdx >= 0 && step > 0) {
            for (int i = myIdx + 1; i < queueList.getChildCount(); i++) {
                View below = queueList.getChildAt(i);
                below.animate().translationY(-step).setDuration(200).setInterpolator(Ui.FLUID_OUT).start();
            }
        }
    }

    private void wireQueueDrag(View handle, View row, int startAbsIdx, java.util.function.BiConsumer<Integer, Integer> onMove) {
        final float[] downRawY = {0f};
        final float[] slotDeltaY = {0f};
        final float[] originMidY = {0f};
        final int[] curTarget = {startAbsIdx};
        final boolean[] dragging = {false};
        handle.setOnTouchListener((v, ev) -> {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downRawY[0] = ev.getRawY();
                    slotDeltaY[0] = 0f;
                    originMidY[0] = row.getTop() + row.getHeight() * 0.5f;
                    curTarget[0] = startAbsIdx;
                    dragging[0] = true;
                    if (queueScroll != null) queueScroll.requestDisallowInterceptTouchEvent(true);
                    row.animate().cancel();
                    if (Power.saving()) {
                        row.setScaleX(1.03f); row.setScaleY(1.03f);
                        row.setTranslationZ(Ui.dpf(8)); row.setAlpha(0.95f);
                    } else {
                        row.animate().scaleX(1.03f).scaleY(1.03f).translationZ(Ui.dpf(8)).alpha(0.95f)
                                .setDuration(150).setInterpolator(Ui.FLUID_OUT).start();
                    }
                    try { handle.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK); } catch (Throwable ignored) {}
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    if (!dragging[0]) return false;
                    float totalDy = ev.getRawY() - downRawY[0];
                    row.setTranslationY(totalDy - slotDeltaY[0]);
                    int myIdx = queueList.indexOfChild(row);
                    if (myIdx >= 0) {
                        float visualMid = originMidY[0] + totalDy;
                        // Moving up across sibling(s)
                        while (myIdx > 0) {
                            View prev = queueList.getChildAt(myIdx - 1);
                            if (!(prev.getTag() instanceof Integer) || (Integer) prev.getTag() < 0) break;
                            int step = prev.getHeight() + Ui.dp(4);
                            float boundary = originMidY[0] + slotDeltaY[0] - step * 0.5f;
                            if (visualMid >= boundary) break;
                            int prevAbs = (Integer) prev.getTag();
                            int oldAbs = curTarget[0];
                            queueList.removeViewAt(myIdx);
                            queueList.addView(row, myIdx - 1);
                            curTarget[0] = prevAbs;
                            row.setTag(prevAbs);
                            prev.setTag(oldAbs);
                            slotDeltaY[0] -= step;
                            myIdx--;
                            if (!Power.saving()) {
                                prev.animate().cancel();
                                prev.setTranslationY(-step);
                                prev.animate().translationY(0f).setDuration(210).setInterpolator(Ui.FLUID_OUT).start();
                            }
                            try { handle.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK); } catch (Throwable ignored) {}
                        }
                        // Moving down across sibling(s)
                        while (myIdx + 1 < queueList.getChildCount()) {
                            View next = queueList.getChildAt(myIdx + 1);
                            if (!(next.getTag() instanceof Integer) || (Integer) next.getTag() < 0) break;
                            int step = next.getHeight() + Ui.dp(4);
                            float boundary = originMidY[0] + slotDeltaY[0] + step * 0.5f;
                            if (visualMid <= boundary) break;
                            int nextAbs = (Integer) next.getTag();
                            int oldAbs = curTarget[0];
                            queueList.removeViewAt(myIdx);
                            queueList.addView(row, myIdx + 1);
                            curTarget[0] = nextAbs;
                            row.setTag(nextAbs);
                            next.setTag(oldAbs);
                            slotDeltaY[0] += step;
                            myIdx++;
                            if (!Power.saving()) {
                                next.animate().cancel();
                                next.setTranslationY(step);
                                next.animate().translationY(0f).setDuration(210).setInterpolator(Ui.FLUID_OUT).start();
                            }
                            try { handle.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK); } catch (Throwable ignored) {}
                        }
                        row.setTranslationY(totalDy - slotDeltaY[0]);
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    if (!dragging[0]) return false;
                    dragging[0] = false;
                    if (queueScroll != null) queueScroll.requestDisallowInterceptTouchEvent(false);
                    final int finalTarget = curTarget[0];
                    Runnable commit = () -> {
                        if (finalTarget != startAbsIdx) onMove.accept(startAbsIdx, finalTarget);
                        loadQueue();
                    };
                    if (Power.saving()) {
                        row.setTranslationY(0f); row.setScaleX(1f); row.setScaleY(1f);
                        row.setTranslationZ(0f); row.setAlpha(1f);
                        commit.run();
                    } else {
                        row.animate().translationY(0f).scaleX(1f).scaleY(1f).translationZ(0f).alpha(1f)
                                .setDuration(180).setInterpolator(Ui.FLUID_OUT).withEndAction(commit).start();
                    }
                    return true;
                }
                default:
                    return false;
            }
        });
    }

    /** Queue rows are tappable: a soft highlight while pressed, then that song plays (preserving active selection border). */
    private void tapToPlay(View row, boolean isCurrent, Runnable play) {
        if (!isCurrent) {
            row.setBackground(new android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(0x33FFFFFF), null, Ui.round(0xFFFFFFFF, 14)));
        }
        row.setClickable(true);
        int at = row.getTag() instanceof Integer ? (Integer) row.getTag() : -1;
        boolean own = !isCurrent && at >= 0;   // Spotify's queue has no places Prism could change
        if (queuePicks != null) {
            if (own) markPicked(row, at);
            row.setOnClickListener(v -> { if (own) { queuePicks.toggle(at); markPicked(row, at); queuePickBar.show(queuePicks.size()); } });
            return;
        }
        row.setOnClickListener(v -> play.run());
        if (own) row.setOnLongClickListener(v -> { startQueuePicks(at); return true; });
    }

    // ---------------------------------------------------------------- B1E4: several songs of the queue at once
    private void markPicked(View row, int at) {
        boolean on = queuePicks.has(at);
        row.setSelected(on);
        PickBar.Mark mark = row.findViewById(R.id.queue_mark);
        if (mark != null) mark.set(on);
    }

    /** Holding a song starts it, with that song chosen. */
    void startQueuePicks(int at) {
        if (queuePicks != null || !TrackActions.ownQueue()) return;
        dropUndo();
        queuePicks = new QueuePicks();
        queuePicks.toggle(at);
        setImmersive(true);   // room for the list: the bar lies over its end
        queuePickBar = new PickBar(getContext(), this::endQueuePicks, () -> { queuePicks.toggleUpcoming(); loadQueue(); }, this::queuePickMenu, c -> {
            float[] off = Glass.offsetIn(panelHost, NowPlaying.this);
            c.save();
            c.translate(-off[0], -off[1]);
            if (bgRecorded) c.drawRenderNode(bgNode);
            c.restore();
        }, () -> bgFrameSeq);
        queuePickBar.enter(panelHost, Ui.dp(10));
        queueList.setPadding(0, 0, 0, Ui.dp(PickBar.HEIGHT_DP + 20));
        loadQueue();
    }

    boolean isPickingQueue() { return queuePicks != null; }

    void endQueuePicks() {
        if (dropQueuePicks() && panel == 2) loadQueue();
    }

    private boolean dropQueuePicks() {
        if (queuePicks == null) return false;
        queuePicks = null;
        panelHost.removeView(queuePickBar);
        queuePickBar = null;
        queueList.setPadding(0, 0, 0, 0);
        return true;
    }

    private void queuePickMenu(View anchor) {
        QueuePicks picks = queuePicks;
        if (picks == null) return;
        picks.refresh();
        if (picks.size() == 0) { Player.toast(R.string.pick_none); return; }
        List<GlassMenu.Entry> e = new ArrayList<>();
        e.add(new GlassMenu.Entry(main.getString(R.string.menu_play_next), Icons.PLAY_NEXT, false, () -> { picks.playNext(); endQueuePicks(); }));
        e.add(new GlassMenu.Entry(main.getString(R.string.upl_add_track), Icons.PLUS, false, () -> {
            List<UnifiedPlaylist.Entry> songs = sharedEntries(picks.songs());
            endQueuePicks();
            if (songs.isEmpty()) Player.toast(R.string.action_failed);
            else main.addToUnifiedPlaylistDialog(songs);
        }));
        e.add(new GlassMenu.Entry(main.getString(R.string.queue_remove), Icons.CLOSE, false, () -> {
            picks.remove();
            endQueuePicks();
            offerUndo(R.string.queue_removed);
        }));
        GlassMenu.fromPill(main, queuePickBar, e);
    }

    private static List<UnifiedPlaylist.Entry> sharedEntries(List<Player.Track> songs) {
        List<UnifiedPlaylist.Entry> all = new ArrayList<>();
        for (Player.Track t : songs) {
            UnifiedPlaylist.Entry e = UnifiedPlaylist.Entry.fromTrack(t);
            if (e != null && !e.uri.isEmpty()) all.add(e);
        }
        return all;
    }

    private static boolean sameTrack(Player.Track a, Player.Track b) {
        if (a == null || b == null) return false;
        if (a.uri != null && !a.uri.isEmpty() && a.uri.equals(b.uri)) return true;
        if (a.id != null && !a.id.isEmpty() && a.id.equals(b.id)) return true;
        return a.name != null && a.name.equals(b.name) && a.artist != null && a.artist.equals(b.artist);
    }

    private void loadQueue() {
        Context c = getContext();
        if (queuePicks != null && !queuePicks.refresh()) dropQueuePicks();
        if (queuePickBar != null) queuePickBar.show(queuePicks.size());
        queuePlayingRow = null;
        queueList.removeAllViews();
        // row of wide translucent toggle capsules (shuffle / repeat / autoplay) queue view
        if (oneui) addQueueTop(c);
        else addQueueToggles(c);

        // Unified header: "계속 재생" + source subtitle on left, "현재 재생목록으로 이동" pill on right (no separate Now Playing card!)
        Player.Track current = addQueueHeader(c);

        if (addUnifiedQueue(c)) return;
        if (addLocalQueue(c)) return;
        if (addYtmQueue(c)) return;
        if (addTidalQueue(c)) return;
        // Spotify: render immediately from preserved Player.activeQueue if populated so upcoming tracks NEVER disappear on tap!
        if (addKnownQueue(current, c)) return;
        View sp = Widgets.spinner(c, 80);
        queueList.addView(sp);
        Player.queue(new QueueAnswer(c, sp));
    }

    /** Fills the list with Spotify's queue once it arrives. */
    private final class QueueAnswer implements Spotify.Cb {
        final Context c;
        final View sp;
        QueueAnswer(Context c, View sp) { this.c = c; this.sp = sp; }

        @Override public void ok(JSONObject json) {
            queueList.removeView(sp);
            List<Player.Track> merged = new ArrayList<>();
            java.util.HashSet<String> seen = new java.util.HashSet<>();
            Player.Track playing = Player.track;
            JSONObject curObj = json == null ? null : json.optJSONObject("currently_playing");
            Player.Track curItem = curObj != null ? Player.Track.from(curObj) : playing;
            if (curItem != null) {
                merged.add(curItem);
                if (curItem.uri != null && !curItem.uri.isEmpty()) seen.add(curItem.uri);
                if (curItem.id != null && !curItem.id.isEmpty()) seen.add(curItem.id);
            }
            JSONArray q = json == null ? null : json.optJSONArray("queue");
            appendQueueItems(q, seen, merged);
            if (merged.size() > 1) {
                Player.setActiveQueue(merged);
            } else if (!Player.activeQueue.isEmpty()) {
                // Server queue momentarily returned empty right after track switch: keep preserved list!
                merged = new ArrayList<>(Player.activeQueue);
            }
            if (merged.isEmpty()) {
                queueList.addView(Ui.text(c, c.getString(R.string.queue_empty), 14, Ui.regular, lyricInk(0x99FFFFFF)));
                return;
            }
            renderSpotifyQueueList(c, merged);
        }

        private void appendQueueItems(JSONArray q, java.util.HashSet<String> seen, List<Player.Track> merged) {
            if (q != null) {
                for (int i = 0; i < Math.min(35, q.length()); i++) {
                    JSONObject tr = q.optJSONObject(i);
                    if (tr == null) continue;
                    String uri = tr.optString("uri");
                    String id = tr.optString("id");
                    String key = !uri.isEmpty() ? uri : (!id.isEmpty() ? id : (tr.optString("name") + "\0" + Spotify.artists(tr)));
                    if (seen.contains(key) || (!id.isEmpty() && seen.contains(id))) break;
                    seen.add(key);
                    if (!id.isEmpty()) seen.add(id);
                    Player.Track pt = Player.Track.from(tr);
                    if (pt != null) merged.add(pt);
                }
            }
        }
        @Override public void err(int code, String m) {
            queueList.removeView(sp);
            if (!Player.activeQueue.isEmpty()) {
                renderSpotifyQueueList(c, new ArrayList<>(Player.activeQueue));
                return;
            }
            TextView et = Ui.text(c, c.getString(R.string.load_failed), 14, Ui.regular, lyricInk(0x99FFFFFF));
            et.setSingleLine(false);
            et.setPadding(Ui.dp(28), Ui.dp(8), Ui.dp(28), Ui.dp(8));
            queueList.addView(et, Widgets.MW);
        }
    }

    /** G style: the order the songs come in, which a tap changes, and which of how many plays now. */
    private void addQueueTop(Context c) {
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(24), 0, Ui.dp(24), 0);
        LinearLayout order = new LinearLayout(c);
        order.setGravity(Gravity.CENTER_VERTICAL);
        Icons.IconView sort = new Icons.IconView(c, 0, 20, oSecond);
        sort.face = OneGlyph::sort;
        order.addView(sort, new LinearLayout.LayoutParams(Ui.dp(20), Ui.dp(48)));
        TextView word = Ui.text(c, c.getString(Player.shuffle ? R.string.queue_order_shuffled : R.string.queue_order_own), 13, Ui.semibold, oSecond);
        word.setPadding(Ui.dp(6), 0, Ui.dp(6), 0);
        order.addView(word);
        order.setOnClickListener(v -> { Ui.tick(v); Player.toggleShuffle(); loadQueue(); onPlayer(); });
        Ui.press(order, 0.96f);
        row.addView(order);
        row.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1f));
        List<Player.Track> all = Player.wholeQueue();
        for (int i = 0; i < all.size(); i++) {
            if (!sameTrack(all.get(i), Player.track)) continue;
            row.addView(Ui.text(c, (i + 1) + " / " + all.size(), 13, Ui.regular, oText));
            break;
        }
        queueList.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(48)));
    }

    private void addQueueToggles(Context c) {
        LinearLayout toggles = new LinearLayout(c);
        toggles.setPadding(Ui.dp(24), 0, Ui.dp(24), Ui.dp(14));
        boolean rep = !"off".equals(Player.repeat);
        boolean auto = Settings.pref(c, "autoplay", true);
        int[][] spec = {{Icons.SHUFFLE, Player.shuffle ? 1 : 0}, {"track".equals(Player.repeat) ? Icons.REPEAT_ONE : Icons.REPEAT, rep ? 1 : 0}, {Icons.INFINITY, auto ? 1 : 0}};
        for (int i = 0; i < spec.length; i++) {
            final int which = i;
            Icons.IconView b = new Icons.IconView(c, spec[i][0], 20, spec[i][1] == 1 ? (pale() ? 0xFFFFFFFF : 0xFF1C1C1E) : lyricInk(0xFFFFFFFF));
            b.setBackground(Ui.round(spec[i][1] == 1 ? (pale() ? deep() : 0xE6FFFFFF) : (pale() ? 0x141F1F1F : 0x29FFFFFF), 100));
            b.setOnClickListener(v -> {
                Ui.tick(v);
                if (which == 0) Player.toggleShuffle();
                else if (which == 1) Player.cycleRepeat();
                else MainActivity.prefs(c).edit().putBoolean("autoplay", !Settings.pref(c, "autoplay", true)).apply();
                loadQueue();
                onPlayer();
            });
            Ui.press(b, 0.92f);
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(0, Ui.dp(36), 1f);
            if (i > 0) bl.leftMargin = Ui.dp(10);
            toggles.addView(b, bl);
        }
        queueList.addView(toggles, Widgets.MW);
    }

    private Player.Track addQueueHeader(Context c) {
        Player.Track current = Player.track;
        LinearLayout headRow = new LinearLayout(c);
        headRow.setOrientation(LinearLayout.HORIZONTAL);
        headRow.setGravity(Gravity.CENTER_VERTICAL);
        headRow.setPadding(Ui.dp(24), Ui.dp(2), Ui.dp(20), Ui.dp(10));
        LinearLayout head = new LinearLayout(c);
        head.setOrientation(LinearLayout.VERTICAL);
        head.addView(Ui.text(c, c.getString(R.string.continue_playing), 16.5f, Ui.bold, lyricInk(0xFFFFFFFF)), Widgets.MW);
        String subLabel = (Player.playingSourceTitle != null && !Player.playingSourceTitle.isEmpty())
                ? Player.playingSourceTitle
                : (current != null && current.album != null ? current.album : "");
        if (!subLabel.isEmpty())
            head.addView(Ui.text(c, subLabel, 13, Ui.regular, lyricInk(0x99FFFFFF)), Widgets.MW);
        String left = queueLeft(c);
        if (!left.isEmpty()) {
            TextView leftView = Ui.text(c, left, 13, Ui.regular, lyricInk(0x99FFFFFF));
            head.addView(leftView, Widgets.MW);
            YouTubeMusic.askLengths(new ArrayList<>(TrackActions.upcoming()), () -> leftView.setText(queueLeft(c)));
        }
        headRow.addView(head, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (queuePicks == null) {
            if (oneui) {   // shuffle and repeat are among the big buttons; this one is only here
                boolean auto = Settings.pref(c, "autoplay", true);
                View b = addQueueHeadButton(c, headRow, Icons.INFINITY, R.string.autoplay, () -> {
                    MainActivity.prefs(c).edit().putBoolean("autoplay", !auto).apply();
                    loadQueue();
                });
                if (auto) { b.setBackground(Ui.round(oText, 100)); ((Icons.IconView) b).setColor(oPale ? 0xFFFFFFFF : 0xFF1C1C1E); }
            }
            addSaveQueueButton(c, headRow);
            addClearQueueButton(c, headRow);
            addOpenSourceButton(current, c, headRow);
        }
        queueList.addView(headRow, Widgets.MW);
        return current;
    }

    /** B1C4: everything lined up goes into a new or existing shared playlist. */
    private void addSaveQueueButton(Context c, LinearLayout headRow) {
        if (Player.wholeQueue().size() < 2) return;
        addQueueHeadButton(c, headRow, Icons.PLUS, R.string.queue_save, () -> {
            List<UnifiedPlaylist.Entry> all = sharedEntries(Player.wholeQueue());
            if (all.isEmpty()) Player.toast(R.string.action_failed);
            else main.addToUnifiedPlaylistDialog(all);
        });
    }

    /** B1C6: drops the songs still to come; the playing one goes on. */
    private void addClearQueueButton(Context c, LinearLayout headRow) {
        if (!TrackActions.ownQueue() || TrackActions.upcoming().isEmpty()) return;
        addQueueHeadButton(c, headRow, Icons.TRASH, R.string.queue_clear, () -> {
            TrackActions.clearUpcoming();
            loadQueue();
            offerUndo(R.string.queue_cleared);
        });
    }

    /** "12 songs left · 43 min", or nothing for Spotify's own queue, whose end is not known. */
    static String queueLeft(Context c) {
        List<Player.Track> next = TrackActions.ownQueue() ? TrackActions.upcoming() : java.util.Collections.emptyList();
        if (next.isEmpty()) return "";
        long ms = 0;
        for (Player.Track t : next) ms += Math.max(0, t.duration);
        int minutes = Math.round(ms / 60_000f);
        String songs = c.getString(R.string.queue_left, next.size());
        if (minutes < 1) return songs;
        return songs + " · " + (minutes < 60 ? c.getString(R.string.n_minutes, minutes) : c.getString(R.string.n_hours_minutes, minutes / 60, minutes % 60));
    }

    private View addQueueHeadButton(Context c, LinearLayout headRow, int icon, int label, Runnable onClick) {
        View b = new Icons.IconView(c, icon, 15, lyricInk(0xFFFFFFFF));
        b.setContentDescription(c.getString(label));
        android.graphics.drawable.GradientDrawable bg = Ui.round((pale() ? 0x141F1F1F : 0x2EFFFFFF), 100);
        bg.setStroke(Math.max(1, Ui.dp(0.75f)), (pale() ? 0x141F1F1F : 0x44FFFFFF));
        b.setBackground(bg);
        b.setOnClickListener(v -> onClick.run());
        Ui.press(b, 0.9f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(32), Ui.dp(32));
        lp.rightMargin = Ui.dp(8);
        headRow.addView(b, lp);
        return b;
    }

    private void addOpenSourceButton(Player.Track current, Context c, LinearLayout headRow) {
        if (current != null) {
            boolean isPl = (Player.playingSourceUri != null && Player.playingSourceUri.contains(":playlist:"))
                    || (Player.contextUri != null && Player.contextUri.contains(":playlist:"));
            LinearLayout goBtn = new LinearLayout(c);
            goBtn.setOrientation(LinearLayout.HORIZONTAL);
            goBtn.setGravity(Gravity.CENTER_VERTICAL);
            goBtn.setPadding(Ui.dp(11), Ui.dp(6), Ui.dp(12), Ui.dp(6));
            android.graphics.drawable.GradientDrawable gbg = Ui.round((pale() ? 0x141F1F1F : 0x2EFFFFFF), 100);
            gbg.setStroke(Math.max(1, Ui.dp(0.75f)), (pale() ? 0x141F1F1F : 0x44FFFFFF));
            goBtn.setBackground(gbg);
            goBtn.addView(new Icons.IconView(c, Icons.PLAYLIST_GO, 14, lyricInk(0xFFFFFFFF)), new LinearLayout.LayoutParams(Ui.dp(16), Ui.dp(16)));
            TextView goTxt = Ui.text(c, c.getString(isPl ? R.string.go_current_playlist : R.string.go_current_album), 12f, Ui.semibold, lyricInk(0xFFFFFFFF));
            LinearLayout.LayoutParams gtl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            gtl.leftMargin = Ui.dp(5);
            goBtn.addView(goTxt, gtl);
            goBtn.setOnClickListener(v -> main.openCurrentPlayingContext());
            Ui.press(goBtn, 0.94f);
            headRow.addView(goBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
    }

    private boolean addUnifiedQueue(Context c) {
        if (UnifiedPlaylist.isActive()) {
            List<Player.Track> all = UnifiedPlaylist.fullQueue();
            int curIdx = UnifiedPlaylist.currentIndex();
            if (all.isEmpty()) {
                queueList.addView(Ui.text(c, c.getString(R.string.queue_empty), 14, Ui.regular, lyricInk(0x99FFFFFF)));
                return true;
            }
            int from = Math.max(0, curIdx - 15);
            int to = Math.min(all.size(), from + 60);
            for (int i = from; i < to; i++) {
                Player.Track track = all.get(i);
                final int absIdx = i;
                boolean isCur = (i == curIdx);
                LinearLayout row = (LinearLayout) queueRow(c, track.name, track.artist, track.artSmall != null ? track.artSmall : track.art, isCur,
                        absIdx, UnifiedPlaylist::moveQueue, UnifiedPlaylist::removeFromQueue, track);
                String src = UnifiedPlaylist.sourceOf(track);
                View badge = Pages.sourceBadgeView(c, src, true);
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(Ui.dp(22), Ui.dp(22));
                blp.rightMargin = Ui.dp(6);
                row.addView(badge, Math.max(0, row.getChildCount() - 1), blp);
                tapToPlay(row, isCur, () -> { Player.markTrackDir(absIdx > curIdx ? 1 : -1); UnifiedPlaylist.jumpTo(absIdx); Spotify.MAIN.postDelayed(this::loadQueue, 80); });
                queueList.addView(row);
            }
            return true;
        }
        return false;
    }

    private boolean addLocalQueue(Context c) {
        if (Player.local()) {
            List<Player.Track> all = LocalMusic.fullQueue();
            int curIdx = LocalMusic.currentIndex();
            if (all.isEmpty()) {
                queueList.addView(Ui.text(c, c.getString(R.string.queue_empty), 14, Ui.regular, lyricInk(0x99FFFFFF)));
                return true;
            }
            int from = Math.max(0, curIdx - 15);
            int to = Math.min(all.size(), from + 60);
            for (int i = from; i < to; i++) {
                Player.Track tr = all.get(i);
                final int absIdx = i;
                boolean isCur = (i == curIdx);
                View row = queueRow(c, tr.name, tr.artist, tr.artSmall != null ? tr.artSmall : tr.art, isCur,
                        absIdx, LocalMusic::moveQueue, LocalMusic::removeFromQueue, tr);
                tapToPlay(row, isCur, () -> { Player.markTrackDir(absIdx > curIdx ? 1 : -1); LocalMusic.jumpTo(absIdx); Spotify.MAIN.postDelayed(this::loadQueue, 80); });
                queueList.addView(row);
            }
            return true;
        }
        return false;
    }

    private boolean addYtmQueue(Context c) {
        if (Player.ytm()) {
            List<Player.Track> all = YouTubeMusic.fullQueue();
            int curIdx = YouTubeMusic.currentIndex();
            if (all.isEmpty()) {
                queueList.addView(Ui.text(c, c.getString(R.string.queue_empty), 14, Ui.regular, lyricInk(0x99FFFFFF)));
                return true;
            }
            int from = Math.max(0, curIdx - 15);
            int to = Math.min(all.size(), from + 60);
            for (int i = from; i < to; i++) {
                Player.Track tr = all.get(i);
                final int absIdx = i;
                boolean isCur = (i == curIdx);
                View row = queueRow(c, tr.name, tr.artist, tr.artSmall != null ? tr.artSmall : tr.art, isCur,
                        absIdx, YouTubeMusic::moveQueue, YouTubeMusic::removeFromQueue, tr);
                tapToPlay(row, isCur, () -> { Player.markTrackDir(absIdx > curIdx ? 1 : -1); YouTubeMusic.jumpTo(absIdx); Spotify.MAIN.postDelayed(this::loadQueue, 80); });
                queueList.addView(row);
            }
            return true;
        }
        return false;
    }

    private boolean addTidalQueue(Context c) {
        if (Player.tidal()) {
            List<Player.Track> all = Tidal.fullQueue();
            int curIdx = Tidal.currentIndex();
            if (all.isEmpty()) {
                queueList.addView(Ui.text(c, c.getString(R.string.queue_empty), 14, Ui.regular, lyricInk(0x99FFFFFF)));
                return true;
            }
            int from = Math.max(0, curIdx - 15);
            int to = Math.min(all.size(), from + 60);
            for (int i = from; i < to; i++) {
                Player.Track tr = all.get(i);
                final int absIdx = i;
                boolean isCur = (i == curIdx);
                View row = queueRow(c, tr.name, tr.artist, tr.artSmall != null ? tr.artSmall : tr.art, isCur,
                        absIdx, Tidal::moveQueue, Tidal::removeFromQueue, tr);
                tapToPlay(row, isCur, () -> { Player.markTrackDir(absIdx > curIdx ? 1 : -1); Tidal.jumpTo(absIdx); Spotify.MAIN.postDelayed(this::loadQueue, 80); });
                queueList.addView(row);
            }
            return true;
        }
        return false;
    }

    private boolean addKnownQueue(Player.Track current, Context c) {
        if (!Player.activeQueue.isEmpty()) {
            boolean curInActive = false;
            for (Player.Track t : Player.activeQueue) {
                if (sameTrack(t, current)) { curInActive = true; break; }
            }
            if (curInActive) {
                renderSpotifyQueueList(c, new ArrayList<>(Player.activeQueue));
                return true;
            }
        }
        return false;
    }

    private void renderSpotifyQueueList(Context c, List<Player.Track> list) {
        Player.Track current = Player.track;
        int curAt = -1;
        for (int i = 0; i < list.size(); i++) if (sameTrack(list.get(i), current)) { curAt = i; break; }
        final int fromIdx = curAt;
        for (int i = 0; i < list.size(); i++) {
            Player.Track tr = list.get(i);
            final int at = i;
            boolean isCur = sameTrack(tr, current);
            View r = queueRow(c, tr.name, tr.artist, tr.artSmall != null ? tr.artSmall : tr.art, isCur, -1, null, null, tr);
            tapToPlay(r, isCur, () -> {
                if (fromIdx >= 0) Player.markTrackDir(at > fromIdx ? 1 : -1);
                Player.playFromActiveQueue(list, at);
                loadQueue();
            });
            queueList.addView(r);
        }
    }

    // ---------------------------------------------------------------- menus
    private RectF anchorOf(View v) {
        float[] o = Glass.abs(v);
        return new RectF(o[0], o[1], o[0] + v.getWidth(), o[1] + v.getHeight());
    }

    private void moreMenu(View v) {
        Context c = getContext();
        Player.Track t = Player.track;
        if (t == null) return;
        boolean ytm = Player.ytm(), local = Player.local(), sp = !ytm && !local && !Player.tidal();

        // top tiles: like / dislike / share
        List<GlassMenu.Entry> tiles = likeTiles(local, c, ytm, t);
        if (TrackActions.linkOf(t) != null || local) tiles.add(new GlassMenu.Entry(c.getString(R.string.share), Icons.SHARE, false, () -> TrackActions.share(c, t)));

        List<GlassMenu.Entry> e = addPlayEntries(c, ytm, t, sp);

        String sleep = addInfoEntries(t, e, c, ytm);
        e.add(new GlassMenu.Entry(c.getString(R.string.menu_sleep), Icons.SLEEP, sleep != null, () -> sleepMenu(v)).sub(sleep).group());
        addExtraEntries(ytm, c, e, t, sp);
        e.add(new GlassMenu.Entry(c.getString(R.string.eq_title), Icons.WAVE, false, () -> { close(); main.push(new Settings.EqPage(main)); }));
        // Item 3: On foldable right safe-area rail, morph the ENTIRE topPill as one solid surface (no hole, no header hijack!)
        if (railed && topPill != null && topPill.getVisibility() == VISIBLE) {
            final View[] btns = {topPill, star, outBtn, more};
            for (View b : btns) { b.animate().cancel(); b.setAlpha(0f); }
            GlassMenu gm = GlassMenu.rich(main, anchorOf(topPill), tiles, e, null);
            gm.morphGlyphDrawer = (cv, a) -> {
                float[] me = Glass.abs(gm);
                for (View b : new View[]{star, outBtn, more}) {
                    if (b == null || b.getVisibility() != VISIBLE) continue;
                    float[] bo = Glass.abs(b);
                    int sc = cv.saveLayerAlpha(null, Math.round(255f * a));
                    cv.translate(bo[0] - me[0], bo[1] - me[1]);
                    b.draw(cv);
                    cv.restoreToCount(sc);
                }
            };
            gm.onDismissSync = () -> {
                for (View b : btns) { if (b != null) { b.animate().cancel(); b.setAlpha(1f); } }
            };
            return;
        }
        GlassMenu.rich(main, anchorOf(v), tiles, e, v);
    }

    /** The pill's buttons go with it while the menu is open, and come back when it has shrunk into the pill again. */
    private void hideRailTopWhile(GlassMenu gm) {
        View[] btns = {star, outBtn, more};
        for (View b : btns) { b.animate().cancel(); b.animate().alpha(0f).setDuration(90).start(); }
        gm.addOnAttachStateChangeListener(new OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View x) {}
            @Override public void onViewDetachedFromWindow(View x) {
                for (View b : btns) { b.animate().cancel(); b.animate().alpha(1f).setDuration(160).start(); }
            }
        });
    }

    private List<GlassMenu.Entry> likeTiles(boolean local, Context c, boolean ytm, Player.Track track) {
        List<GlassMenu.Entry> tiles = new ArrayList<>();
        if (!local) tiles.add(new GlassMenu.Entry(c.getString(R.string.like), Player.liked ? Icons.HEART_FILL : Icons.HEART, Player.liked, Player::toggleLike));
        if (ytm) tiles.add(new GlassMenu.Entry(c.getString(R.string.dislike), Icons.DISLIKE, false, () -> {
            final String vid = YouTubeMusic.videoIdOf(track.uri);
            YouTubeMusic.IO.execute(() -> YouTubeMusic.rate(vid, "dislike"));
            Player.toast(R.string.disliked_skip);
            Player.next();
        }));
        return tiles;
    }

    private List<GlassMenu.Entry> addPlayEntries(Context c, boolean ytm, Player.Track t, boolean sp) {
        List<GlassMenu.Entry> entries = new ArrayList<>();
        entries.add(new GlassMenu.Entry(c.getString(R.string.menu_enhance), Icons.SPARKLE, false, () -> { close(); main.push(new Settings.BitPerfectAssistPage(main)); }));
        if (ytm) entries.add(new GlassMenu.Entry(c.getString(R.string.menu_to_video), Icons.VIDEO_CAM, false, () -> TrackActions.openVideo(c, t)));

        if (sp && t.uri != null && t.uri.startsWith("spotify:track:"))
            entries.add(new GlassMenu.Entry(c.getString(R.string.pl_add_track), Icons.PLAYLIST_ADD, false, () -> main.addToPlaylistDialog(t.uri)).group());
        entries.add(withGroup(new GlassMenu.Entry(c.getString(R.string.upl_add_track), Icons.PLAYLIST_ADD, false,
                () -> main.addToUnifiedPlaylistDialog(UnifiedPlaylist.Entry.fromTrack(t))), !(sp && t.uri != null && t.uri.startsWith("spotify:track:"))));

        if (ytm) entries.add(new GlassMenu.Entry(c.getString(R.string.menu_radio), Icons.RADIO, false, () -> YouTubeMusic.startRadio(t, null)).group());
        if (LocalMusic.isLocal(t)) entries.add(new GlassMenu.Entry(c.getString(R.string.similar_play), Icons.RADIO, false, () -> SimilarSongs.play(t)).group());
        GlassMenu.Entry pn = new GlassMenu.Entry(c.getString(R.string.menu_play_next), Icons.PLAY_NEXT, false, () -> TrackActions.enqueue(t, true));
        entries.add(ytm || LocalMusic.isLocal(t) ? pn : pn.group());
        entries.add(new GlassMenu.Entry(c.getString(R.string.add_to_queue), Icons.ADD_QUEUE, false, () -> TrackActions.enqueue(t, false)));
        if (ytm) {
            boolean dl = TrackActions.downloaded(t);
            entries.add(new GlassMenu.Entry(c.getString(dl ? R.string.menu_downloaded : R.string.menu_download), Icons.DOWNLOAD, dl, () -> TrackActions.download(t)));
        }
        entries.add(new GlassMenu.Entry(c.getString(R.string.menu_remove_cache), Icons.TRASH, false, () -> {
            TrackActions.clearCache(t);
            if (panel == 1) loadLyrics();
            loadStrip();
        }));
        return entries;
    }

    private String addInfoEntries(Player.Track track, List<GlassMenu.Entry> entries, Context c, boolean ytm) {
        boolean hasAlbum = (track.albumUri != null && !track.albumUri.isEmpty());
        if (hasAlbum) entries.add(new GlassMenu.Entry(c.getString(R.string.menu_open_album), Icons.ALBUM_STACK, false,
                () -> { close(); main.openUri(track.albumUri, track.album); }).sub(track.album).group());
        boolean hasArtist = (track.artistUri != null && !track.artistUri.isEmpty())
                || (ytm && track.artist != null && !track.artist.isEmpty() && !"YouTube Music".equals(track.artist));
        if (hasArtist) {
            GlassMenu.Entry ar = new GlassMenu.Entry(c.getString(R.string.menu_open_artist), Icons.ARTIST, false, this::goArtist).sub(track.artist);
            entries.add(hasAlbum ? ar : ar.group());
        }
        GlassMenu.Entry info = new GlassMenu.Entry(c.getString(R.string.menu_song_info), Icons.INFO, false, () -> showSongInfo(track));
        entries.add(hasAlbum || hasArtist ? info : info.group());

        String sleep = TrackActions.sleepLabel(c);
        return sleep;
    }

    private void addExtraEntries(boolean ytm, Context c, List<GlassMenu.Entry> entries, Player.Track t, boolean sp) {
        if (ytm || YouTubeMusic.signedIn(c)) {
            boolean am = YouTubeMusic.automix(c);
            entries.add(new GlassMenu.Entry(c.getString(R.string.menu_automix), Icons.AUTOMIX, am, () -> {
                MainActivity.prefs(c).edit().putBoolean("ytm_automix", !am).apply();
                Player.toast(!am ? R.string.automix_on : R.string.automix_off);
            }).sub(c.getString(R.string.automix_sub)));
        }

        // Prism's own extras
        entries.add(new GlassMenu.Entry(c.getString(R.string.lyrics_local_edit), Icons.LYRICS, false, () -> showLocalLyricsEditor(t, false)).group());
        entries.add(new GlassMenu.Entry(c.getString(R.string.lyrics_card), Icons.SHARE, false, () -> LyricsCard.open(c, t, lyrics.current)));
        if (Player.tidal()) {
            String tid = Tidal.trackIdOf(t.uri);
            if (!tid.isEmpty()) entries.add(new GlassMenu.Entry(c.getString(R.string.open_in_tidal), Icons.LINK, false, () -> {
                try { c.startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://tidal.com/browse/track/" + tid))); } catch (Exception ignored) {}
            }));
        } else if (sp) {
            entries.add(new GlassMenu.Entry(c.getString(R.string.open_in_spotify), Icons.LINK, false, () -> Player.openInSpotify(t.uri)));
        }
        if (LocalMusic.speedAvailable()) entries.add(new GlassMenu.Entry(c.getString(R.string.play_speed), Icons.CLOCK, LocalMusic.speed != 1f, this::speedMenu)
                .sub(speedLabel(LocalMusic.speed)));
        if (Player.local() && Player.overrideRemote == null) {
            int state = AbRepeat.active() ? R.string.ab_sub_on : AbRepeat.started() ? R.string.ab_sub_b : R.string.ab_sub_a;
            entries.add(new GlassMenu.Entry(c.getString(R.string.ab_repeat), Icons.REPEAT, AbRepeat.started(), () -> {
                if (!AbRepeat.press()) Player.toast(R.string.ab_too_short);
                seek.invalidate();
            }).sub(c.getString(state, Ui.time(AbRepeat.a), Ui.time(AbRepeat.b))));
        }
        entries.add(new GlassMenu.Entry(c.getString(R.string.radial_override_open), Icons.OVERRIDE, false, this::openRadialOverride));
        entries.add(new GlassMenu.Entry(c.getString(R.string.fullscreen_cover), Icons.ALBUM_STACK, fullscreenCover, () -> {
            fullscreenCover = !fullscreenCover;
            MainActivity.prefs(c).edit().putBoolean("fullscreen_cover", fullscreenCover).apply();
            applyStyle();
            content.requestLayout();
            invalidate();
        }));
        entries.add(new GlassMenu.Entry(c.getString(R.string.aod_title), Icons.AOD, false, main::openAod));
    }

    private static GlassMenu.Entry withGroup(GlassMenu.Entry e, boolean group) { return group ? e.group() : e; }

    static String speedLabel(float s) {
        return new java.text.DecimalFormat("0.##", java.text.DecimalFormatSymbols.getInstance(java.util.Locale.US)).format(s) + "×";
    }

    private void speedMenu() {
        Context c = getContext();
        List<GlassMenu.Entry> entries = new ArrayList<>();
        for (float s : LocalMusic.SPEEDS) {
            String label = s == 1f ? c.getString(R.string.play_speed_normal) : speedLabel(s);
            entries.add(new GlassMenu.Entry(label, Icons.CLOCK, LocalMusic.speed == s, () -> LocalMusic.setSpeed(s)));
        }
        GlassMenu.sheet(main, anchorOf(more), c.getString(R.string.play_speed), entries, null);
    }

    private void sleepMenu(View v) {
        Context c = getContext();
        List<GlassMenu.Entry> entries = new ArrayList<>();
        if (TrackActions.sleepTimed()) entries.add(new GlassMenu.Entry(c.getString(R.string.sleep_extend, 10), Icons.PLUS, false, () -> TrackActions.extendSleep(10)));
        for (int m : new int[]{5, 10, 15, 30, 45, 60, 90}) {
            entries.add(new GlassMenu.Entry(c.getString(R.string.sleep_minutes, m), Icons.SLEEP, false, () -> TrackActions.setSleep(m)));
        }
        entries.add(new GlassMenu.Entry(c.getString(R.string.sleep_custom), Icons.CLOCK, false, () -> TrackActions.askSleepTime(c)));
        entries.add(new GlassMenu.Entry(c.getString(R.string.sleep_end_of_song), Icons.NOTE, false, TrackActions::setSleepEndOfSong));
        if (TrackActions.sleepOn()) entries.add(new GlassMenu.Entry(c.getString(R.string.sleep_off), Icons.CLOSE, false, () -> {
            TrackActions.cancelSleep();
            Player.toast(R.string.sleep_cancelled);
        }));
        GlassMenu.sheet(main, anchorOf(v), c.getString(R.string.menu_sleep), entries, null);
    }

    private void showSongInfo(Player.Track track) { TrackActions.showInfo(getContext(), track, lyrics.res); }

    private void goArtist() {
        Player.Track t = Player.track;
        if (t == null) return;
        if (t.artistUri != null && !t.artistUri.isEmpty()) {
            close();
            main.openUri(t.artistUri, t.artist);
            return;
        }
        if (YouTubeMusic.isYtm(t) && t.artist != null && !t.artist.isEmpty() && !"YouTube Music".equals(t.artist)) {
            close();
            main.openYtmArtistByName(t.artist);
        }
    }

    /** Output-device chip opens Override peers + Spotify Connect sheet, growing out of the chip itself. */
    void deviceMenu(View v) {
        // B1A2: one "audio output" sheet for every source (YouTube Music / TIDAL / on-device songs included)
        if (main != null) { OutputSheet.show(main, this); return; }
        deviceMenuLegacy(v);
    }

    void overrideTo(OverrideService.Peer pr, String useName, int pIcon) {
        RectF fromR = new RectF(art);
        Player.sendOverride(pr, main, () -> startOverrideSuckAnim(useName, pIcon, fromR, getWidth() * 0.5f, Ui.statusInset + Ui.dpf(56)));
    }

    void spotifyTo(String devId, String showName, int dIcon) {
        Player.clearOverrideRemote();
        Player.transfer(devId);
        if (!devId.equals(SpotifyWeb.deviceId)) startOverrideSuckAnim(showName, dIcon, new RectF(art), getWidth() * 0.5f, Ui.statusInset + Ui.dpf(56));
    }

    private void deviceMenuLegacy(View v) {
        Context c = getContext();
        boolean ovOn = OverrideService.enabled(c);
        if (!ovOn && (Player.local() || Player.ytm() || Player.tidal())) { Player.toast(R.string.this_device); return; }
        RectF a = anchorOf(v);
        if (ovOn) OverrideService.probe();

        java.util.function.Consumer<JSONObject> openSheetWithDevices = (spotifyDevicesObj) -> {
            showDevices(c, ovOn, spotifyDevicesObj, a, v);
        };

        if (Player.local() || Player.ytm() || Player.tidal() || !Spotify.loggedIn()) {
            // Brief wait if probing just fired so newly discovered peers can appear immediately
            Spotify.MAIN.postDelayed(() -> openSheetWithDevices.accept(null), 220);
            return;
        }
        Player.devices(new Spotify.Cb() {
            @Override public void ok(JSONObject o) { openSheetWithDevices.accept(o); }
            @Override public void err(int c, String m) {
                if (ovOn && !OverrideService.getPeers().isEmpty()) openSheetWithDevices.accept(null);
                else Player.toast(R.string.load_failed);
            }
        });
    }

    private void showDevices(Context c, boolean ovOn, JSONObject spotifyDevicesObj, RectF a, View v) {
        List<GlassMenu.Entry> entries = new ArrayList<>();
        if (Player.overrideRemote != null) {
            entries.add(new GlassMenu.Entry(c.getString(R.string.override_reclaim), Icons.OVERRIDE, true,
                    () -> Player.reclaimOverride(main)));
        }
        addOverridePeers(ovOn, c, entries);
        addSpotifyDevices(spotifyDevicesObj, c, entries);
        if (Player.overrideRemote == null && !Player.ytm() && !Player.tidal() && !Player.local() && Spotify.loggedIn()) {
            entries.add(new GlassMenu.Entry(c.getString(R.string.open_spotify_app), Icons.LINK, false, () -> Player.openInSpotify("spotify:")));
        }
        if (entries.isEmpty()) {
            entries.add(new GlassMenu.Entry(Player.outputName(c), Icons.DEVICE, true, () -> {}));
        }
        GlassMenu.sheet(main, a, c.getString(R.string.choose_device), entries, v);
    }

    private void addOverridePeers(boolean ovOn, Context c, List<GlassMenu.Entry> entries) {
        if (ovOn) {
            List<OverrideService.Peer> peers = OverrideService.getPeers();
            for (OverrideService.Peer pr : peers) {
                boolean active = Player.overrideRemote != null && pr.id.equals(Player.overrideRemote.peerId);
                final String dispName = DeviceNames.resolve(c, pr.name, "");
                final String useName = dispName.isEmpty() ? pr.name : dispName;
                final int pIcon = AudioInfo.connectDeviceIcon(useName, pr.platform, pr.formFactor);
                final String stateTag = !pr.online ? c.getString(R.string.override_offline_sub) : c.getString(R.string.override_title);
                GlassMenu.Entry pe = new GlassMenu.Entry(useName + "  ·  " + stateTag,
                        pIcon, active, () -> {
                            RectF fromR = new RectF(art);
                            Player.sendOverride(pr, main, () -> startOverrideSuckAnim(useName, pIcon, fromR, getWidth() * 0.5f, Ui.statusInset + Ui.dpf(56)));
                        });
                pe.checkable = true;
                entries.add(pe);
            }
        }
    }

    private void addSpotifyDevices(JSONObject spotifyDevicesObj, Context c, List<GlassMenu.Entry> entries) {
        if (spotifyDevicesObj != null) {
            JSONArray ds = spotifyDevicesObj.optJSONArray("devices");
            if (ds != null) for (int i = 0; i < ds.length(); i++) {
                JSONObject d = ds.optJSONObject(i);
                final String devId = d.optString("id");
                final String rawDevName = d.optString("name");
                if (DeviceNames.isPrismConnectName(rawDevName)) continue;
                final String devName = DeviceNames.resolve(c, rawDevName, "");
                final String showName = devName.isEmpty() ? rawDevName : devName;
                final String devType = d.optString("type");
                final int dIcon = AudioInfo.connectDeviceIcon(showName, devType, "");
                GlassMenu.Entry en = new GlassMenu.Entry(showName + "  ·  " + devType,
                        dIcon,
                        Player.overrideRemote == null && d.optBoolean("is_active"),
                        () -> {
                            Player.clearOverrideRemote();
                            Player.transfer(devId);
                            if (!devId.equals(SpotifyWeb.deviceId)) {
                                startOverrideSuckAnim(showName, dIcon, new RectF(art), getWidth() * 0.5f, Ui.statusInset + Ui.dpf(56));
                            }
                        });
                en.checkable = true;
                entries.add(en);
            }
        }
    }

    void deviceMenuAt(RectF a) { deviceMenuAt(a, false); }

    void deviceMenuAt(RectF a, boolean darkStyle) {
        if (main != null) { OutputSheet.show(main, this); return; }
        final boolean ovOn = OverrideService.enabled(getContext());
        if (ovOn) OverrideService.probe();
        final java.util.function.Consumer<JSONObject> showMenu = (o) -> {
            showDeviceMenu(ovOn, o, a, darkStyle);
        };
        if (Player.ytm() || !Spotify.loggedIn()) {
            Spotify.MAIN.postDelayed(() -> showMenu.accept(null), 220);
            return;
        }
        Player.devices(new Spotify.Cb() {
            @Override public void ok(JSONObject o) { showMenu.accept(o); }
            @Override public void err(int c, String m) {
                if (ovOn && !OverrideService.getPeers().isEmpty()) showMenu.accept(null);
                else Player.toast(R.string.load_failed);
            }
        });
    }

    private void showDeviceMenu(boolean ovOn, JSONObject json, RectF a, boolean darkStyle) {
        android.content.Context c = getContext();
        List<GlassMenu.Entry> entries = new ArrayList<>();
        if (Player.overrideRemote != null) {
            entries.add(new GlassMenu.Entry(c.getString(R.string.override_reclaim), Icons.OVERRIDE, true,
                    () -> Player.reclaimOverride(main)));
        }
        addPeerEntries(ovOn, c, entries);
        JSONArray ds = json != null ? json.optJSONArray("devices") : null;
        addConnectEntries(ds, c, entries);
        if (Player.overrideRemote == null && !Player.ytm() && Spotify.loggedIn()) {
            entries.add(new GlassMenu.Entry(c.getString(R.string.open_spotify_app), Icons.LINK, false, () -> Player.openInSpotify("spotify:")));
        }
        if (entries.isEmpty()) entries.add(new GlassMenu.Entry(Player.outputName(c), Icons.DEVICE, true, () -> {}));
        GlassMenu.show(main, a, entries, darkStyle);
    }

    private void addPeerEntries(boolean ovOn, Context c, List<GlassMenu.Entry> entries) {
        if (ovOn) {
            for (OverrideService.Peer pr : OverrideService.getPeers()) {
                boolean active = Player.overrideRemote != null && pr.id.equals(Player.overrideRemote.peerId);
                final String dispName = DeviceNames.resolve(c, pr.name, "");
                final String useName = dispName.isEmpty() ? pr.name : dispName;
                final int pIcon = AudioInfo.connectDeviceIcon(useName, pr.platform, pr.formFactor);
                final String stateTag = !pr.online ? c.getString(R.string.override_offline_sub) : c.getString(R.string.override_title);
                GlassMenu.Entry pe = new GlassMenu.Entry(useName + "  ·  " + stateTag,
                        pIcon, active, () -> {
                            RectF fromR = new RectF(art);
                            Player.sendOverride(pr, main, () -> startOverrideSuckAnim(useName, pIcon, fromR, getWidth() * 0.5f, Ui.statusInset + Ui.dpf(56)));
                        });
                pe.checkable = true;
                entries.add(pe);
            }
        }
    }

    private void addConnectEntries(JSONArray devices, Context c, List<GlassMenu.Entry> entries) {
        if (devices != null) for (int i = 0; i < devices.length(); i++) {
            JSONObject d = devices.optJSONObject(i);
            final String devId = d.optString("id");
            final String rawDevName = d.optString("name");
            if (DeviceNames.isPrismConnectName(rawDevName)) continue;
            final String devName = DeviceNames.resolve(c, rawDevName, "");
            final String showName = devName.isEmpty() ? rawDevName : devName;
            final String devType = d.optString("type");
            final int dIcon = AudioInfo.connectDeviceIcon(showName, devType, "");
            GlassMenu.Entry en = new GlassMenu.Entry(showName, dIcon,
                    Player.overrideRemote == null && d.optBoolean("is_active"),
                    () -> {
                        Player.clearOverrideRemote();
                        Player.transfer(devId);
                        if (!devId.equals(SpotifyWeb.deviceId)) {
                            startOverrideSuckAnim(showName, dIcon, new RectF(art), getWidth() * 0.5f, Ui.statusInset + Ui.dpf(56));
                        }
                    });
            en.checkable = true;
            entries.add(en);
        }
    }

    // ---------------------------------------------------------------- long-press cover -> drag up to Override
    private static final class OvTarget {
        OverrideService.Peer peer;
        String devId, label, sub;
        int icon;
        final RectF hit = new RectF();
    }

    private final List<OvTarget> ovTargets = new ArrayList<>();
    private final Paint ovPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ovTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ovSubPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final android.text.TextPaint ovTextMeasure = new android.text.TextPaint();
    private final android.text.TextPaint ovSubMeasure = new android.text.TextPaint();
    private boolean ovDragActive;
    private float ovDockP;
    private ValueAnimator ovDockAnim;
    private float ovFingerX, ovFingerY;
    private int ovHoverIdx = -1;
    private final Runnable ovLongPressRun = this::beginCoverOverrideDrag;

    // Cover suck-in animation & destination display in album-art slot
    private boolean ovSucking;
    private float ovSuckP;
    private float ovDestShown;
    private final RectF ovSuckStartRect = new RectF();
    private float ovSuckTargetX, ovSuckTargetY;
    private String ovSuckLabel = "";
    private int ovSuckIcon = Icons.DEVICE_PHONE;
    private ValueAnimator ovSuckAnim;

    private final Glass.Surface ovDockGlass = new Glass.Surface();
    private final Glass.Surface ovRecvGlass = new Glass.Surface();
    private final Ui.Spring ovHoverSpring = new Ui.Spring(420f, 0.78f, 0.002f);
    private final RectF ovOuterPill = new RectF();
    private final RectF ovSuckTmp = new RectF();
    private float ovWaveP;
    private ValueAnimator ovWaveAnim;
    private boolean ovEatActive;
    private float ovEatP;
    private float ovRecvBadgeP;
    private String ovRecvLabel = "";
    private int ovRecvIcon = Icons.DEVICE_PHONE;
    private ValueAnimator ovRecvAnim;

    {
        ovDockGlass.blurDp = 3.5f;
        ovDockGlass.refractDp = 20f;
        ovDockGlass.edgeDp = 26f;
        ovDockGlass.outerDp = 7f;
        ovDockGlass.outerRefractDp = 12f;
        ovDockGlass.chroma = 0.25f;
        ovDockGlass.vibrance = 1.65f;
        ovDockGlass.rim = 0.50f;
        ovDockGlass.shadowAlpha = 0.14f;
        ovRecvGlass.blurDp = 3.5f;
        ovRecvGlass.refractDp = 18f;
        ovRecvGlass.edgeDp = 22f;
        ovRecvGlass.vibrance = 1.55f;
        ovRecvGlass.rim = 0.45f;
        ovRecvGlass.tint = Ui.alpha(0xFFFFFFFF, 0.16f);
        ovRecvGlass.strokeColor = Ui.alpha(0xFFFFFFFF, 0.48f);
    }

    private void drawOverrideBorderWave(Canvas c, float radius) {
        if (art.width() <= 1f) return;
        float k = Ui.clamp(ovWaveP, 0f, 1f);
        int waveCol = pal != null && pal.length > 1 ? pal[1] : Ui.ACCENT;
        for (int i = 0; i < 2; i++) {
            float wk = Ui.clamp((k - i * 0.16f) / 0.84f, 0f, 1f);
            if (wk <= 0.01f || wk >= 0.99f) continue;
            float spread = Ui.dpf(34) * wk;
            float a = (1f - wk) * (i == 0 ? 0.92f : 0.60f);
            ovPaint.setStyle(Paint.Style.STROKE);
            ovPaint.setShader(null);
            ovPaint.setStrokeWidth(Ui.dpf(i == 0 ? 3.2f : 2f) * (1f - wk * 0.4f));
            ovPaint.setColor(Ui.alpha(i == 0 ? waveCol : Ui.ACCENT, a));
            tmp.set(art.left - spread, art.top - spread, art.right + spread, art.bottom + spread);
            c.drawRoundRect(tmp, radius + spread, radius + spread, ovPaint);
        }
        ovPaint.setStyle(Paint.Style.FILL);
    }

    private void drawOverrideReceiveBadge(Canvas c) {
        int W = getWidth();
        if (W <= 0 || ovRecvLabel.isEmpty()) return;
        float k = Ui.clamp(ovRecvBadgeP, 0f, 1f);
        ovTextPaint.setTypeface(Ui.bold);
        ovTextPaint.setTextSize(Ui.dpf(13.5f));
        float tw = ovTextPaint.measureText(ovRecvLabel);
        float pw = Math.min(W - Ui.dpf(40), tw + Ui.dpf(54));
        float ph = Ui.dpf(40);
        float cy = Ui.statusInset + Ui.dpf(28) - (1f - k) * Ui.dpf(20);
        RectF r = tmp;
        r.set((W - pw) / 2f, cy - ph / 2f, (W + pw) / 2f, cy + ph / 2f);
        ovRecvGlass.shapes(r, ph / 2f, null, 0, null, 0);
        ovRecvGlass.alpha = k;
        ovRecvGlass.tint = Ui.alpha(0xFF141824, 0.72f);
        // Item 10: sample NowPlaying's own blurred backdrop node rather than the hidden home page
        ovRecvGlass.extra = (bgRecorded && c.isHardwareAccelerated()) ? bgNode : null;
        ovRecvGlass.draw(c, this, (bgRecorded && c.isHardwareAccelerated()) ? null : main.backdrop);
        Icons.draw(c, ovRecvIcon, r.left + Ui.dpf(22), r.centerY(), Ui.dpf(18), Ui.alpha(Ui.ACCENT, k));
        ovTextPaint.setColor(0xFFFFFFFF);
        ovTextPaint.setAlpha((int) (255 * k));
        c.drawText(ovRecvLabel, r.left + Ui.dpf(38), r.centerY() + Ui.dpf(4.8f), ovTextPaint);
    }

    private void loadOvTargets() {
        ovTargets.clear();
        Context c = getContext();
        for (OverrideService.Peer pr : OverrideService.getPeers()) {
            OvTarget t = new OvTarget();
            t.peer = pr;
            String disp = DeviceNames.resolve(c, pr.name, "");
            t.label = disp.isEmpty() ? (pr.name == null || pr.name.isEmpty() ? "Prism" : pr.name) : disp;
            String platLbl = "windows".equals(pr.platform) ? "Windows PC"
                    : "linux".equals(pr.platform) ? "Linux PC" : "tv".equals(pr.formFactor) ? "TV"
                    : ("googlebook".equals(pr.platform) ? "Googlebook OS"
                    : ("wearos".equals(pr.platform) || "watch".equals(pr.formFactor) ? "Wear OS" : "Android"));
            String modeLbl = Player.local() ? "Music Share" : c.getString(R.string.override_title);
            t.sub = !pr.online ? (platLbl + " · " + c.getString(R.string.override_offline_sub)) : (platLbl + " · " + modeLbl);
            t.icon = AudioInfo.connectDeviceIcon(t.label, pr.platform, pr.formFactor);
            ovTargets.add(t);
        }
        addConnectTargets();
    }

    private void addConnectTargets() {
        if (!Player.local() && !Player.ytm() && !Player.tidal() && Spotify.loggedIn()) {
            Player.devices(new Spotify.Cb() {
                @Override public void ok(JSONObject json) {
                    if (!ovDragActive) return;
                    JSONArray ds = json != null ? json.optJSONArray("devices") : null;
                    if (ds != null) {
                        for (int i = 0; i < ds.length() && ovTargets.size() < 4; i++) {
                            JSONObject d = ds.optJSONObject(i);
                            if (d == null) continue;
                            String id = d.optString("id");
                            String rawNm = d.optString("name", "");
                            if (id.isEmpty() || id.equals(SpotifyWeb.deviceId) || DeviceNames.isPrismConnectName(rawNm)) continue;
                            String disp = DeviceNames.resolve(getContext(), rawNm, "");
                            OvTarget t = new OvTarget();
                            t.devId = id;
                            t.label = disp.isEmpty() ? (rawNm.isEmpty() ? "Spotify" : rawNm) : disp;
                            t.sub = d.optString("type", "Connect");
                            t.icon = AudioInfo.connectDeviceIcon(t.label, t.sub, "");
                            ovTargets.add(t);
                        }
                        invalidate();
                    }
                }
                @Override public void err(int code, String m) {}
            });
        }
    }

    private RectF currentDragArtRect(int H) {
        float upFrac = Ui.clamp((downY - ovFingerY) / Math.max(1f, H * 0.42f), 0f, 1f);
        float hoverShrink = Ui.lerp(Ui.lerp(0.84f, 0.50f, upFrac), 0.38f, Ui.clamp(ovHoverSpring.value, 0f, 1f));
        float dw = art.width() * hoverShrink;
        float dh = art.height() * hoverShrink;
        float dx = Ui.lerp(art.centerX(), ovFingerX, 0.85f);
        float dy = Ui.lerp(art.centerY(), ovFingerY, 0.92f);
        return new RectF(dx - dw / 2f, dy - dh / 2f, dx + dw / 2f, dy + dh / 2f);
    }

    private void startOverrideSuckAnim(String targetLabel, int targetIcon, RectF startRect, float targetCx, float targetCy) {
        ovSuckLabel = targetLabel == null ? "Prism" : targetLabel;
        ovSuckIcon = targetIcon;
        ovSuckStartRect.set(startRect.width() > 4f ? startRect : art);
        ovSuckTargetX = targetCx;
        ovSuckTargetY = targetCy;
        ovSucking = true;
        ovEatActive = true;
        ovSuckP = 0f;
        ovEatP = 0f;
        ovDestShown = 0f;
        if (ovDockAnim != null) ovDockAnim.cancel();
        if (ovSuckAnim != null) ovSuckAnim.cancel();
        runSuckAnimation();
        ovSuckAnim.addListener(new android.animation.AnimatorListenerAdapter() {
            boolean canceled;
            @Override public void onAnimationCancel(android.animation.Animator a) { canceled = true; ovSucking = false; ovEatActive = false; }
            @Override public void onAnimationEnd(android.animation.Animator a) {
                ovSucking = false;
                ovEatActive = false;
                ovDockP = 0f;
                if (!canceled) {
                    ovDestShown = 0f;
                    Player.finishOverrideSenderIdle(main);
                }
                invalidate();
            }
        });
    }

    private void runSuckAnimation() {
        ovSuckAnim = Ui.animate(0f, 1f, 960, new PathInterpolator(0.20f, 0f, 0.14f, 1f), a -> {
            float t = (float) a.getAnimatedValue();
            ovSuckP = Ui.clamp(t / 0.34f, 0f, 1f);
            ovEatP = Ui.clamp((t - 0.24f) / 0.58f, 0f, 1f);
            ovDestShown = Ui.clamp((t - 0.16f) / 0.24f, 0f, 1f);
            if (t >= 0.34f) ovSucking = false;
            if (t >= 0.84f) {
                ovEatActive = false;
                ovDockP = 0f;
            } else {
                ovDockP = Math.max(0f, 1f - ovEatP);
            }
            invalidate();
        });
    }

    private void drawOverrideDestInArtSlot(Canvas c, float radius) {
        float k = Ui.clamp(ovDestShown, 0f, 1f);
        if (k <= 0.01f || art.width() <= 1f) return;
        float sc = Ui.lerp(0.82f, 1f, k);
        float cx = art.centerX(), cy = art.centerY();
        float hw = art.width() * 0.5f * sc, hh = art.height() * 0.5f * sc;
        RectF box = new RectF(cx - hw, cy - hh, cx + hw, cy + hh);
        ovPaint.setStyle(Paint.Style.FILL);
        ovPaint.setShader(null);
        ovPaint.setColor(Ui.alpha(0xFF171A23, 0.88f * k));
        c.drawRoundRect(box, radius, radius, ovPaint);
        ovPaint.setStyle(Paint.Style.STROKE);
        ovPaint.setStrokeWidth(Ui.dpf(1.4f));
        ovPaint.setColor(Ui.alpha(Ui.ACCENT, 0.65f * k));
        c.drawRoundRect(box, radius, radius, ovPaint);
        ovPaint.setStyle(Paint.Style.FILL);

        float badgeR = Ui.dpf(32) * sc;
        ovPaint.setColor(Ui.alpha(Ui.ACCENT, 0.92f * k));
        c.drawCircle(cx, cy - Ui.dpf(14) * sc, badgeR, ovPaint);
        Icons.draw(c, ovSuckIcon, cx, cy - Ui.dpf(14) * sc, Ui.dpf(30) * sc, Ui.alpha(0xFFFFFFFF, k));

        ovTextPaint.setColor(0xFFFFFFFF);
        ovTextPaint.setTextSize(Ui.dpf(16f) * sc);
        ovTextPaint.setTypeface(Ui.bold);
        ovTextPaint.setAlpha((int) (255 * k));
        String msg = getContext().getString(R.string.override_sent_to, ovSuckLabel);
        ovTextMeasure.set(ovTextPaint);
        String el = android.text.TextUtils.ellipsize(msg, ovTextMeasure, box.width() - Ui.dpf(28), android.text.TextUtils.TruncateAt.END).toString();
        float tw = ovTextPaint.measureText(el);
        c.drawText(el, cx - tw / 2f, cy + Ui.dpf(42) * sc, ovTextPaint);
    }

    private void beginCoverOverrideDrag() {
        if (dragging || (!wide && panel != 0) || openP < 0.95f || !OverrideService.enabled(getContext())) return;
        ovDragActive = true;
        ovEatActive = false;
        ovEatP = 0f;
        ovHoverIdx = -1;
        ovHoverSpring.snap(0f);
        ovFingerX = downX;
        ovFingerY = downY;
        try { performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); } catch (Throwable ignored) {}
        OverrideService.probe();
        loadOvTargets();
        if (ovWaveAnim != null) ovWaveAnim.cancel();
        ovWaveP = 0f;
        ovWaveAnim = Ui.animate(0f, 1f, 480, Ui.DECEL, a -> {
            ovWaveP = (float) a.getAnimatedValue();
            invalidate();
        });
        if (ovDockAnim != null) ovDockAnim.cancel();
        ovDockAnim = Ui.animate(ovDockP, 1f, 400, new PathInterpolator(0.22f, 1f, 0.36f, 1f), a -> {
            ovDockP = (float) a.getAnimatedValue();
            invalidate();
        });
    }

    private void endCoverOverrideDrag(boolean commit) {
        removeCallbacks(ovLongPressRun);
        if (!ovDragActive) return;
        OvTarget chosen = (commit && ovHoverIdx >= 0 && ovHoverIdx < ovTargets.size()) ? ovTargets.get(ovHoverIdx) : null;
        RectF releaseRect = currentDragArtRect(getHeight());
        ovDragActive = false;
        ovHoverIdx = -1;
        ovHoverSpring.to(0f);
        if (chosen != null) {
            try { performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP); } catch (Throwable ignored) {}
            final float tx = chosen.hit.centerX(), ty = chosen.hit.centerY();
            if (chosen.peer != null) {
                startOverrideSuckAnim(chosen.label, chosen.icon, releaseRect, tx, ty);
                Player.sendOverride(chosen.peer, main, null);
            } else if (chosen.devId != null && !chosen.devId.isEmpty()) {
                Player.clearOverrideRemote();
                Player.transfer(chosen.devId);
                startOverrideSuckAnim(chosen.label, chosen.icon, releaseRect, tx, ty);
            }
        } else {
            if (ovDockAnim != null) ovDockAnim.cancel();
            ovDockAnim = Ui.animate(ovDockP, 0f, 260, Ui.EMPHASIZED, a -> {
                ovDockP = (float) a.getAnimatedValue();
                invalidate();
            });
        }
        invalidate();
    }

    private void drawOverrideDragDock(Canvas c) {
        int W = getWidth(), H = getHeight();
        if (W <= 0 || H <= 0) return;
        float k = ovEatActive
                ? Ui.clamp(1f - Math.max(0f, (ovEatP - 0.35f) / 0.65f), 0f, 1f)
                : Ui.clamp(ovDockP, 0f, 1f);
        if (k > 0.01f) {
            drawDropDock(k, c, W, H);
        }

        if (ovSucking && ovSuckStartRect.width() > 1) {
            drawSuckedCover(c);
        } else if (ovDragActive && art.width() > 1) {
            RectF dragRect = currentDragArtRect(H);
            float rad = Ui.dpf(12);
            shadow.setShadowLayer(Ui.dpf(28), 0, Ui.dpf(12), Ui.alpha(0xFF000000, 0.45f));
            c.drawRoundRect(dragRect, rad, rad, shadow);
            shadow.clearShadowLayer();
            if (artBmp != null) {
                Img.centreCrop(artM, artBmp, dragRect);
                artPaint.getShader().setLocalMatrix(artM);
                c.drawRoundRect(dragRect, rad, rad, artPaint);
            } else {
                ovPaint.setColor(0xE0252730);
                c.drawRoundRect(dragRect, rad, rad, ovPaint);
                Icons.draw(c, Icons.NOTE, dragRect.centerX(), dragRect.centerY(), dragRect.height() * 0.4f, 0xCCFFFFFF);
            }
        }
    }

    private void drawDropDock(float k, Canvas c, int W, int H) {
        // Very soft luminance dim (keep crystal-clear frosted Liquid Glass aesthetic)
        ovPaint.setStyle(Paint.Style.FILL);
        ovPaint.setShader(null);
        ovPaint.setColor(Ui.alpha(0xFF0A0B10, 0.06f * k));
        c.drawRect(0, 0, W, H, ovPaint);

        int count = Math.min(4, Math.max(1, ovTargets.size()));
        float padSide = Ui.dpf(18);
        float gap = Ui.dpf(8);
        float availW = Math.min(Ui.dpf(660), W - padSide * 2f);
        float fullPillW = ovTargets.isEmpty()
                ? Math.min(Ui.dpf(300), availW)
                : Math.min(availW, Math.max(Ui.dpf(200), count * Ui.dpf(154) + gap * (count - 1) + Ui.dpf(20)));
        float dropP = Ui.clamp(k * 1.35f, 0f, 1f);
        float expandP = Ui.clamp((k - 0.18f) / 0.82f, 0f, 1f);
        float pillW = Ui.lerp(Ui.dpf(52), fullPillW, expandP);
        float pillH = Ui.lerp(Ui.dpf(52), Ui.dpf(78), expandP);
        float restTop = Ui.statusInset + Ui.dpf(16);
        float startTop = Ui.statusInset - Ui.dpf(56);
        float topY = ovEatActive
                ? Ui.lerp(restTop, startTop, Ui.clamp((ovEatP - 0.42f) / 0.58f, 0f, 1f))
                : Ui.lerp(startTop, restTop, dropP);

        ovOuterPill.set((W - pillW) / 2f, topY, (W + pillW) / 2f, topY + pillH);
        float pillRad = pillH / 2f;
        float glowMix = ovEatActive ? 1f : Ui.clamp(ovHoverSpring.value, 0f, 1f);
        ovDockGlass.shapes(ovOuterPill, pillRad, null, 0, null, 0);
        ovDockGlass.extra = bgRecorded ? bgNode : null;
        ovDockGlass.alpha = k;
        ovDockGlass.onStage = ovRecvGlass.onStage = true;
        ovDockGlass.tint = Ui.mix(Ui.alpha(0xFFFFFFFF, 0.14f), Ui.alpha(Ui.ACCENT, 0.34f), glowMix);
        ovDockGlass.strokeColor = Ui.mix(Ui.alpha(0xFFFFFFFF, 0.46f), Ui.alpha(Ui.ACCENT, 0.92f), glowMix);
        ovDockGlass.draw(c, this, bgRecorded ? null : main.backdrop);

        // Outer specular active halo around Liquid Glass pill when hovered or eating cover
        drawDockContent(glowMix, k, c, pillRad, expandP, gap, count);
    }

    private void drawDockContent(float glowMix, float k, Canvas c, float pillRad, float expandP, float gap, int count) {
        if (glowMix > 0.04f) {
            ovPaint.setStyle(Paint.Style.STROKE);
            ovPaint.setStrokeWidth(Ui.dpf(1.8f));
            ovPaint.setColor(Ui.alpha(Ui.ACCENT, 0.78f * k * glowMix));
            c.drawRoundRect(ovOuterPill, pillRad, pillRad, ovPaint);
            ovPaint.setStyle(Paint.Style.FILL);
        }

        float innerAlpha = Ui.clamp((expandP - 0.25f) / 0.75f, 0f, 1f) * k;
        if (innerAlpha > 0.02f) {
            drawDropTargets(c, innerAlpha, gap, count);
        }
    }

    private void drawDropTargets(Canvas c, float innerAlpha, float gap, int count) {
        ovTextPaint.setColor(0xFFFFFFFF);
        ovTextPaint.setTextSize(Ui.dpf(13f));
        ovTextPaint.setTypeface(Ui.semibold);
        ovSubPaint.setColor(0xCCFFFFFF);
        ovSubPaint.setTextSize(Ui.dpf(10.8f));
        ovSubPaint.setTypeface(Ui.regular);
        ovTextMeasure.set(ovTextPaint);
        ovSubMeasure.set(ovSubPaint);

        if (ovTargets.isEmpty()) {
            Icons.draw(c, Icons.OVERRIDE, ovOuterPill.left + Ui.dpf(28), ovOuterPill.centerY(), Ui.dpf(20), Ui.alpha(Ui.ACCENT, innerAlpha));
            ovTextPaint.setAlpha((int) (240 * innerAlpha));
            c.drawText(getContext().getString(R.string.override_drag_searching), ovOuterPill.left + Ui.dpf(48), ovOuterPill.centerY() + Ui.dpf(4.8f), ovTextPaint);
        } else {
            drawTargetCards(gap, count, innerAlpha, c);
        }
    }

    private void drawTargetCards(float gap, int count, float innerAlpha, Canvas c) {
        float innerLeft = ovOuterPill.left + Ui.dpf(10);
        float innerW = Math.max(Ui.dpf(80), ovOuterPill.width() - Ui.dpf(20));
        float cardW = (innerW - gap * (count - 1)) / count;
        float cardH = ovOuterPill.height() - Ui.dpf(14);
        for (int i = 0; i < count; i++) {
            OvTarget t = ovTargets.get(i);
            boolean hot = (ovDragActive && i == ovHoverIdx) || (ovEatActive && Math.abs(t.hit.centerX() - ovSuckTargetX) < Ui.dpf(8));
            float cg = hot ? (ovEatActive ? 1f : Ui.clamp(ovHoverSpring.value, 0.25f, 1f)) : 0f;
            float sc = Ui.lerp(1f, 1.04f, cg);
            float cx = innerLeft + i * (cardW + gap) + cardW / 2f;
            float cy = ovOuterPill.centerY();
            float hw = (cardW * sc) / 2f;
            float hh = (cardH * sc) / 2f;
            t.hit.set(cx - hw, cy - hh, cx + hw, cy + hh);

            ovPaint.setColor(Ui.mix(Ui.alpha(0xFFFFFFFF, 0.16f), Ui.alpha(Ui.ACCENT, 0.42f), cg));
            ovPaint.setAlpha(Math.round(android.graphics.Color.alpha(ovPaint.getColor()) * innerAlpha));
            c.drawRoundRect(t.hit, cardH / 2f, cardH / 2f, ovPaint);
            ovPaint.setStyle(Paint.Style.STROKE);
            ovPaint.setStrokeWidth(Ui.dpf(hot ? 1.5f : 0.8f));
            ovPaint.setColor(Ui.mix(Ui.alpha(0xFFFFFFFF, 0.28f), Ui.alpha(Ui.ACCENT, 0.94f), cg));
            ovPaint.setAlpha(Math.round(android.graphics.Color.alpha(ovPaint.getColor()) * innerAlpha));
            c.drawRoundRect(t.hit, cardH / 2f, cardH / 2f, ovPaint);
            ovPaint.setStyle(Paint.Style.FILL);

            Icons.draw(c, t.icon, t.hit.left + Ui.dpf(22), t.hit.centerY(), Ui.dpf(19), Ui.alpha(hot ? 0xFFFFFFFF : Ui.ACCENT, innerAlpha));
            float maxTw = Math.max(Ui.dpf(20), t.hit.width() - Ui.dpf(46));
            String l1 = android.text.TextUtils.ellipsize(t.label, ovTextMeasure, maxTw, android.text.TextUtils.TruncateAt.END).toString();
            String l2 = android.text.TextUtils.ellipsize(t.sub, ovSubMeasure, maxTw, android.text.TextUtils.TruncateAt.END).toString();
            ovTextPaint.setAlpha((int) (255 * innerAlpha));
            ovSubPaint.setAlpha((int) (210 * innerAlpha));
            c.drawText(l1, t.hit.left + Ui.dpf(38), t.hit.centerY() - Ui.dpf(2), ovTextPaint);
            c.drawText(l2, t.hit.left + Ui.dpf(38), t.hit.centerY() + Ui.dpf(14), ovSubPaint);
        }
    }

    private void drawSuckedCover(Canvas c) {
        float sp = Ui.clamp(ovSuckP, 0f, 1f);
        float ease = sp * sp * (3f - 2f * sp);
        float dw = ovSuckStartRect.width() * Ui.lerp(1f, 0.08f, ease);
        float dh = ovSuckStartRect.height() * Ui.lerp(1f, 0.08f, ease);
        float cx = Ui.lerp(ovSuckStartRect.centerX(), ovSuckTargetX, ease);
        float cy = Ui.lerp(ovSuckStartRect.centerY(), ovSuckTargetY, ease);
        ovSuckTmp.set(cx - dw / 2f, cy - dh / 2f, cx + dw / 2f, cy + dh / 2f);
        float rad = Ui.dpf(16) * Ui.lerp(0.8f, 0.2f, ease);
        int sc = c.saveLayerAlpha(ovSuckTmp.left - 8, ovSuckTmp.top - 8, ovSuckTmp.right + 8, ovSuckTmp.bottom + 8, Math.round(255 * (1f - ease * 0.88f)));
        if (artBmp != null && artPaint.getShader() != null) {
            Img.centreCrop(artM, artBmp, ovSuckTmp);
            artPaint.getShader().setLocalMatrix(artM);
            c.drawRoundRect(ovSuckTmp, rad, rad, artPaint);
        } else {
            ovPaint.setColor(0xE0252730);
            c.drawRoundRect(ovSuckTmp, rad, rad, ovPaint);
        }
        c.restoreToCount(sc);
        if (sp > 0.35f) {
            float ringK = (sp - 0.35f) / 0.65f;
            ovPaint.setStyle(Paint.Style.STROKE);
            ovPaint.setStrokeWidth(Ui.dpf(2.4f));
            ovPaint.setColor(Ui.alpha(Ui.ACCENT, 0.85f * (1f - ringK)));
            c.drawCircle(ovSuckTargetX, ovSuckTargetY, Ui.dpf(14 + 34 * ringK), ovPaint);
            ovPaint.setStyle(Paint.Style.FILL);
        }
    }

    // ---------------------------------------------------------------- swipe down to dismiss
    private float downX, downY;
    private boolean dragging;
    private VelocityTracker vt;
    private final int slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();

    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        // a sheet on its way out no longer catches touches: the app underneath can be used (or the bar grabbed) at once
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN && fluid() && closing()) return false;
        return super.dispatchTouchEvent(e);
    }

    // Item 11: Two-finger fast swipe up on album cover -> Radial Override Overlay
    private boolean twoTracking;
    private float twoStartY;
    private long twoStartMs;
    private FrameLayout radialOv;
    /** The device menu is open and still says it is searching. */
    private boolean radialSearching;

    void openRadialOverride() {
        if (radialOv != null && radialOv.getVisibility() == VISIBLE) return;
        final Context c = getContext();
        int W = getWidth(), H = getHeight();
        if (W <= 0 || H <= 0) return;

        if (radialOv == null) {
            radialOv = new FrameLayout(c);
            radialOv.setClickable(true);
            radialOv.setFocusable(true);
            radialOv.setClipChildren(false);
            radialOv.setClipToPadding(false);
            // Dismiss immediately on ACTION_DOWN anywhere outside peer nodes / retry button
            radialOv.setOnTouchListener((v, ev) -> {
                if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    closeRadialOverride();
                    return true;
                }
                return true;
            });
            addView(radialOv, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        radialOv.setClipChildren(false);
        radialOv.setClipToPadding(false);
        radialOv.removeAllViews();
        radialOv.setAlpha(0f);
        radialOv.setVisibility(VISIBLE);
        radialOv.bringToFront();

        // Preserve NowPlaying's exact blurred backdrop while softly dimming controls
        radialOv.setBackgroundColor(0x55000000);
        content.animate().alpha(0f).setDuration(220).start();

        int centerSize = (int) Math.min(Ui.dpf(188), Math.min(W, H) * 0.36f);
        float cx = W * 0.5f, cy = H * 0.5f;

        TextView head = Ui.text(c, c.getString(R.string.radial_override_title), 15.5f, Ui.bold, 0xEEFFFFFF);
        head.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP);
        hlp.topMargin = Math.max(Ui.statusInset, Ui.captionInset) + Ui.dp(24);
        radialOv.addView(head, hlp);

        // Centered album cover (non-clickable so tapping it also dismisses the overlay)
        Img.ArtView centerArt = new Img.ArtView(c, 26);
        centerArt.setClickable(false);
        centerArt.setElevation(Ui.dpf(16));
        if (Player.track != null && Player.track.art != null) centerArt.setUrl(Player.track.art);
        FrameLayout.LayoutParams alp = new FrameLayout.LayoutParams(centerSize, centerSize);
        alp.leftMargin = (int) (cx - centerSize * 0.5f);
        alp.topMargin = (int) (cy - centerSize * 0.5f);
        radialOv.addView(centerArt, alp);
        centerArt.setScaleX(0.72f);
        centerArt.setScaleY(0.72f);
        centerArt.animate().scaleX(1f).scaleY(1f).setDuration(320).setInterpolator(Ui.M3_SPATIAL).start();

        List<OverrideService.Peer> peers = new ArrayList<>();
        for (OverrideService.Peer p : OverrideService.getPeers()) {
            if (p != null && p.online) peers.add(p);
        }

        radialSearching = peers.isEmpty();
        if (peers.isEmpty()) {
            OverrideService.probe();
            LinearLayout empty = new LinearLayout(c);
            empty.setGravity(Gravity.CENTER_VERTICAL);
            empty.setPadding(Ui.dp(16), Ui.dp(10), Ui.dp(12), Ui.dp(10));
            empty.setBackground(Ui.round(0x33FFFFFF, 100));
            empty.addView(Ui.text(c, c.getString(R.string.radial_override_searching), 13.5f, Ui.medium, 0xFFFFFFFF));
            TextView retry = Ui.text(c, c.getString(R.string.radial_override_retry), 13f, Ui.bold, 0xFFFFFFFF);
            retry.setPadding(Ui.dp(12), Ui.dp(6), Ui.dp(12), Ui.dp(6));
            retry.setBackground(Ui.round(Ui.ACCENT, 100));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.leftMargin = Ui.dp(10);
            empty.addView(retry, rlp);
            retry.setOnClickListener(v -> { OverrideService.probe(); closeRadialOverride(); postDelayed(this::openRadialOverride, 700); });
            FrameLayout.LayoutParams elp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM);
            elp.bottomMargin = Ui.navInset + Ui.dp(56);
            radialOv.addView(empty, elp);
        } else {
            int count = Math.min(8, peers.size());
            int nodeW = Ui.dp(116);
            float rx = Math.min(W * 0.5f - nodeW * 0.5f - Ui.dpf(8), centerSize * 0.5f + Ui.dpf(84));
            float ry = Math.min(H * 0.31f, centerSize * 0.5f + Ui.dpf(104));
            for (int i = 0; i < count; i++) {
                final OverrideService.Peer pr = peers.get(i);
                double ang = -Math.PI / 2.0 + (i * Math.PI * 2.0) / count;
                final float tx = cx + (float) (Math.cos(ang) * rx);
                final float ty = cy + (float) (Math.sin(ang) * ry);

                LinearLayout node = new LinearLayout(c);
                node.setOrientation(LinearLayout.VERTICAL);
                node.setGravity(Gravity.CENTER_HORIZONTAL);
                node.setClipChildren(false);
                node.setClipToPadding(false);
                FrameLayout disc = new FrameLayout(c);
                android.graphics.drawable.GradientDrawable dbg = new android.graphics.drawable.GradientDrawable();
                dbg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
                dbg.setColor(0x38FFFFFF);
                dbg.setStroke(Math.max(1, Ui.dp(1.2f)), 0x66FFFFFF);
                disc.setBackground(dbg);
                int devIcon = "phone".equals(pr.formFactor) ? Icons.DEVICE_PHONE
                        : "tablet".equals(pr.formFactor) ? Icons.DEVICE_TABLET
                        : "foldable".equals(pr.formFactor) ? Icons.DEVICE_FOLDABLE
                        : "watch".equals(pr.formFactor) ? Icons.DEVICE_WATCH
                        : "tv".equals(pr.formFactor) ? Icons.DEVICE_TV : Icons.DEVICE_PC;
                disc.addView(new Icons.IconView(c, devIcon, 24, 0xFFFFFFFF), new FrameLayout.LayoutParams(Ui.dp(60), Ui.dp(60), Gravity.CENTER));
                node.addView(disc, new LinearLayout.LayoutParams(Ui.dp(60), Ui.dp(60)));

                String dName = DeviceNames.resolve(c, pr.name, "");
                if (dName.isEmpty()) dName = pr.name == null ? "Prism" : pr.name;
                // Item 4: full multi-line device name below each radial icon — never truncated or ellipsized
                TextView nl = Ui.text(c, dName, 12f, Ui.bold, 0xFFFFFFFF);
                nl.setSingleLine(false);
                nl.setMaxLines(3);
                nl.setEllipsize(null);
                nl.setGravity(Gravity.CENTER_HORIZONTAL);
                nl.setLineSpacing(0f, 1.12f);
                nl.setPadding(Ui.dp(8), Ui.dp(3), Ui.dp(8), Ui.dp(3));
                nl.setBackground(Ui.round(0x80000000, 10));
                nl.setMaxWidth(Ui.dp(112));
                LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                nlp.topMargin = Ui.dp(7);
                node.addView(nl, nlp);

                FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(nodeW, ViewGroup.LayoutParams.WRAP_CONTENT);
                int lm = (int) (tx - nodeW * 0.5f);
                int tm = (int) (ty - Ui.dp(30));
                flp.leftMargin = Math.max(Ui.dp(8), Math.min(W - nodeW - Ui.dp(8), lm));
                flp.topMargin = Math.max(Ui.statusInset + Ui.dp(54), Math.min(H - Ui.navInset - Ui.dp(116), tm));
                radialOv.addView(node, flp);

                final float finalTx = flp.leftMargin + nodeW * 0.5f;
                final float finalTy = flp.topMargin + Ui.dp(30);
                node.setTranslationX(cx - finalTx);
                node.setTranslationY(cy - finalTy);
                node.setScaleX(0.35f);
                node.setScaleY(0.35f);
                node.setAlpha(0f);
                node.animate().translationX(0f).translationY(0f).scaleX(1f).scaleY(1f).alpha(1f)
                        .setStartDelay(i * 45L).setDuration(380).setInterpolator(Ui.M3_SPATIAL).start();

                node.setOnClickListener(v -> {
                    // Suck-in animation: album cover flies straight into the chosen device button! (Suppress redundant showSend)
                    centerArt.animate().cancel();
                    disc.animate().scaleX(1.22f).scaleY(1.22f).setDuration(180).withEndAction(() ->
                            disc.animate().scaleX(1f).scaleY(1f).setDuration(260).start()).start();
                    centerArt.animate()
                            .translationX(finalTx - cx)
                            .translationY(finalTy - cy)
                            .scaleX(0.12f)
                            .scaleY(0.12f)
                            .alpha(0.08f)
                            .setDuration(420)
                            .setInterpolator(new android.view.animation.AccelerateInterpolator(1.6f))
                            .withEndAction(() -> {
                                closeRadialOverride();
                                // B1C3: the song has left this device, so the player folds away as after the other ways to send
                                Player.sendOverride(pr, main, () -> Player.finishOverrideSenderIdle(main));
                            }).start();
                });
            }
        }
        radialOv.animate().alpha(1f).setDuration(220).start();
    }

    /** B1C3: a device that turns up while the menu is searching appears in it by itself. */
    void onOverridePeersChanged(List<OverrideService.Peer> peers) {
        if (!radialSearching || !isRadialOverrideOpen()) return;
        boolean any = false;
        for (OverrideService.Peer p : peers) any |= p != null && p.online;
        if (!any) return;
        radialOv.setVisibility(GONE);
        openRadialOverride();
        radialOv.animate().cancel();
        radialOv.setAlpha(1f);
    }

    void closeRadialOverride() {
        radialSearching = false;
        if (radialOv == null || radialOv.getVisibility() != VISIBLE) return;
        content.animate().alpha(1f).setDuration(220).start();
        radialOv.animate().alpha(0f).setDuration(200).withEndAction(() -> {
            if (radialOv != null) { radialOv.setVisibility(GONE); radialOv.removeAllViews(); }
        }).start();
    }

    boolean isRadialOverrideOpen() {
        return radialOv != null && radialOv.getVisibility() == VISIBLE;
    }

    /** Shared two-finger upward drag detector invoked by both onInterceptTouchEvent and onTouchEvent. */
    private boolean handleTwoFingerTouch(MotionEvent e, boolean fromIntercept) {
        if (isRadialOverrideOpen() || openP <= 0.85f || mode >= 0.2f || !OverrideService.enabled(getContext())) {
            if (e.getActionMasked() == MotionEvent.ACTION_UP || e.getActionMasked() == MotionEvent.ACTION_CANCEL) twoTracking = false;
            return false;
        }
        int act = e.getActionMasked();
        if (act == MotionEvent.ACTION_POINTER_DOWN && e.getPointerCount() >= 2) {
            float yAvg = (e.getY(0) + e.getY(1)) * 0.5f;
            if (yAvg < getHeight() * 0.78f && (panel == 0 || wide)) {
                removeCallbacks(ovLongPressRun);
                dragging = false;
                skipping = false;
                twoStartY = yAvg;
                twoStartMs = SystemClock.uptimeMillis();
                twoTracking = true;
                return fromIntercept;
            }
        } else if (act == MotionEvent.ACTION_MOVE && twoTracking && e.getPointerCount() >= 2) {
            float yAvg = (e.getY(0) + e.getY(1)) * 0.5f;
            float dy = yAvg - twoStartY;
            long dt = Math.max(16L, SystemClock.uptimeMillis() - twoStartMs);
            float vel = (-dy * 1000f) / dt;
            if (dy < -Ui.dpf(54) || (dy < -Ui.dpf(26) && vel > Ui.dpf(300))) {
                twoTracking = false;
                openRadialOverride();
            }
            return true;
        } else if (act == MotionEvent.ACTION_POINTER_UP && twoTracking) {
            if (e.getPointerCount() >= 2) {
                float yAvg = (e.getY(0) + e.getY(1)) * 0.5f;
                float dy = yAvg - twoStartY;
                long dt = Math.max(16L, SystemClock.uptimeMillis() - twoStartMs);
                float vel = (-dy * 1000f) / dt;
                if (dy < -Ui.dpf(42) || (dy < -Ui.dpf(20) && vel > Ui.dpf(260))) {
                    twoTracking = false;
                    openRadialOverride();
                    return true;
                }
            }
            twoTracking = false;
            return false;
        } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
            twoTracking = false;
        }
        return false;
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent e) {
        if (isRadialOverrideOpen()) return false;
        if (handleTwoFingerTouch(e, true)) return true;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX(); downY = e.getY(); dragging = false; twoTracking = false;
                removeCallbacks(ovLongPressRun);
                if (vt != null) vt.recycle();
                vt = VelocityTracker.obtain();
                vt.addMovement(e);
                if (openP > 0.95f && (panel == 0 || wide) && art.contains(downX, downY) && OverrideService.enabled(getContext())) {
                    postDelayed(ovLongPressRun, 320L);
                }
                return tapsOn(downX, downY);
            case MotionEvent.ACTION_POINTER_DOWN:
                removeCallbacks(ovLongPressRun);
                return false;
            case MotionEvent.ACTION_MOVE: {
                if (ovDragActive) return true;
                if (vt != null) vt.addMovement(e);
                float dy = e.getY() - downY, dx = e.getX() - downX;
                if (Math.hypot(dx, dy) > slop) removeCallbacks(ovLongPressRun);
                boolean inPanel = panel != 0 && panelRect.contains(downX, downY);
                if (tryStartSkip(e)) return true;
                if (!dragging && !seek.scrubbing && !inPanel && dy > slop * 1.5f && dy > Math.abs(dx) * 1.3f && openP > (fluid() ? 0.5f : 0.95f)) {
                    startDismiss(e);
                    return true;
                }
                return false;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(ovLongPressRun);
                twoTracking = false;
                if (ovDragActive) return true;
                return false;
        }
        return false;
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (vt != null) vt.addMovement(e);
        if (handleTwoFingerTouch(e, false)) return true;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX(); downY = e.getY();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (onFingerMove(e)) return true;
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                if (onFingerUp(e)) return true;
                return true;
            }
        }
        return true;
    }

    private boolean onFingerMove(MotionEvent e) {
        if (ovDragActive) {
            ovFingerX = e.getX();
            ovFingerY = e.getY();
            int nextHover = -1;
            for (int i = 0; i < Math.min(4, ovTargets.size()); i++) {
                RectF r = ovTargets.get(i).hit;
                if (r.contains(ovFingerX, ovFingerY) || (ovFingerY <= r.bottom + Ui.dpf(28) && ovFingerX >= r.left - Ui.dpf(8) && ovFingerX <= r.right + Ui.dpf(8))) {
                    nextHover = i;
                    break;
                }
            }
            if (nextHover != ovHoverIdx) {
                ovHoverIdx = nextHover;
                ovHoverSpring.to(ovHoverIdx >= 0 ? 1f : 0f);
                if (ovHoverIdx >= 0) try { performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK); } catch (Throwable ignored) {}
            }
            invalidate();
            return true;
        }
        if (Math.hypot(e.getX() - downX, e.getY() - downY) > slop) removeCallbacks(ovLongPressRun);
        tryStartSkip(e);
        if (skipping) { dragSkip(e.getX() - downX); return true; }
        if (!dragging && e.getY() - downY > slop) startDismiss(e);
        if (dragging && fluid()) {
            setOpenP(Ui.clamp(grabP - (e.getY() - downY) / getHeight(), 0f, 1f));
        } else if (dragging) {
            if (dragAnim != null) dragAnim.cancel();
            dragY = Math.max(0, e.getY() - downY);
            main.onPlayerProgress(openP * (1f - Ui.clamp(dragY / getHeight(), 0f, 1f) * 0.6f));
            invalidate();
            content.invalidate();
        }
        return false;
    }

    // G style: a tap opens the lyrics; a second one right after it takes that back and goes ten seconds on (or back)
    private static final long SECOND_TAP_MS = 300, MORE_TAPS_MS = 1200, LABEL_MS = 350, LABEL_GOES_MS = 250;
    private static final int TAP_JUMP_S = 10;
    private final RectF tapBox = new RectF();
    private long tapAt, jumpAt;
    private int tapPanel, jumped;

    private boolean tapsOn(float x, float y) {
        long now = SystemClock.uptimeMillis();
        return oneui && tapBox.contains(x, y) && (now - tapAt < SECOND_TAP_MS || now - jumpAt < MORE_TAPS_MS) && !Player.adPlaying
                && Player.track != null && Player.track.duration > 0;
    }

    private void coverTap(float x, float y) {
        if (tapsOn(x, y)) {
            if (jumped == 0) setPanel(tapPanel);
            int way = x < tapBox.centerX() ? -1 : 1;
            jumped = jumped * way > 0 ? jumped + way * TAP_JUMP_S : way * TAP_JUMP_S;
            jumpAt = SystemClock.uptimeMillis();
            tapAt = 0;
            jump(way * TAP_JUMP_S * 1000L);
            invalidate();
            return;
        }
        tapBox.set(art);
        tapPanel = panel;
        tapAt = SystemClock.uptimeMillis();
        jumped = 0;
        int lyricsOrQueue = Settings.pref(getContext(), "lyrics", true) ? 1 : 2;
        setPanel(wide ? (panel == lyricsOrQueue ? 0 : lyricsOrQueue) : panel == 0 ? lyricsOrQueue : 0);
    }

    private final TextPaint windText = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    /** "+10s" on the side of the cover that was tapped. */
    private void drawWindLabel(Canvas c) {
        long gone = SystemClock.uptimeMillis() - jumpAt;
        if (jumped == 0 || gone > LABEL_MS + LABEL_GOES_MS) return;
        float a = 1f - Ui.clamp((gone - LABEL_MS) / (float) LABEL_GOES_MS, 0f, 1f);
        String s = (jumped > 0 ? "+" : "\u2212") + getContext().getString(R.string.filter_seconds, Math.abs(jumped));
        windText.setTypeface(Ui.medium);
        windText.setTextSize(Ui.sp(16));
        windText.setTextAlign(Paint.Align.CENTER);
        windText.setColor(Ui.alpha(0xFFFFFFFF, a));
        Paint.FontMetrics m = windText.getFontMetrics();
        float x = tapBox.centerX() + Math.signum(jumped) * tapBox.width() / 4f, y = tapBox.centerY(), w = windText.measureText(s) / 2f + Ui.dpf(16), h = (m.descent - m.ascent) / 2f + Ui.dpf(8);
        bgPaint.setShader(null);
        bgPaint.setColor(Ui.alpha(0xFF000000, 0.35f * a));
        c.drawRoundRect(x - w, y - h, x + w, y + h, h, h, bgPaint);
        c.drawText(s, x, y - (m.ascent + m.descent) / 2f, windText);
        postInvalidateOnAnimation();
    }

    private boolean onFingerUp(MotionEvent e) {
        removeCallbacks(ovLongPressRun);
        if (ovDragActive) {
            endCoverOverrideDrag(e.getActionMasked() == MotionEvent.ACTION_UP);
            if (vt != null) { vt.recycle(); vt = null; }
            return true;
        }
        if (skipping) {
            releaseSkip(e.getActionMasked() == MotionEvent.ACTION_UP);
        } else if (dragging) {
            float vy = 0;
            if (vt != null) { vt.computeCurrentVelocity(1000); vy = vt.getYVelocity(); }
            dragging = false;
            if (fluid()) {
                boolean down = Math.abs(vy) > Ui.dpf(FLICK) ? vy > 0 : oneui ? openP < 0.75f : (1f - openP) * getHeight() > Ui.dpf(56);
                flingV = -vy / getHeight();
                if (down) close();
                else animateOpen(1f, 0, null);
            } else if (dragY > getHeight() * 0.16f || vy > 1400) {
                close();
            } else {
                dragAnim = Ui.animate(dragY, 0f, 380, Ui.EMPHASIZED, a -> { dragY = (float) a.getAnimatedValue(); main.onPlayerProgress(openP); invalidate(); content.invalidate(); });
            }
        } else if (e.getActionMasked() == MotionEvent.ACTION_UP && openP > 0.9f
                && Math.hypot(e.getX() - downX, e.getY() - downY) < slop && (oneui && art.contains(downX, downY) || tapsOn(downX, downY))) {
            coverTap(downX, downY);
        } else if (e.getActionMasked() == MotionEvent.ACTION_UP && !oneui && openP > 0.9f
                && Math.hypot(e.getX() - downX, e.getY() - downY) < slop
                && art.contains(downX, downY) && art.contains(e.getX(), e.getY())) {
            // Tap album cover: open lyrics (or queue if lyrics are disabled); tap again to return, or toggle on wide screens
            if (wide) {
                setPanel(panel == 1 ? 2 : 1);
            } else if (panel == 0) {
                setPanel(Settings.pref(getContext(), "lyrics", true) ? 1 : 2);
            } else {
                setPanel(0);
            }
        }
        if (vt != null) { vt.recycle(); vt = null; }
        return false;
    }

    private void startDismiss(MotionEvent e) {
        dragging = true;
        downY = e.getY();
        if (fluid()) { haltSheet(); grabP = openP; }
    }

    // ---------------------------------------------------------------- swipe the title sideways: next / previous song
    private static final int SKIP_NONE = 0, SKIP_DRAG = 1, SKIP_SETTLE = 2, SKIP_WAIT = 3, SKIP_BACK = 4;
    private int skipState;
    private boolean skipping;
    /** Title offset in px (negative = towards the next song), where the current drag started from, and how far it has gone. */
    private float skipX, skipBase, skipPull;
    private Player.Track skipNext, skipPrev, skipTo;
    private String skipFromId;
    private ValueAnimator skipAnim;
    /** Neighbour's title row, created on the first swipe. */
    private TextView title2, artist2;
    private Icons.IconView badge2;
    /** The cover leans a little after the finger and swings back. */
    private final Ui.Spring nudge = new Ui.Spring(400f, 1f, 0.2f);
    private final Runnable skipTimeout = this::skipTimedOut;

    private boolean tryStartSkip(MotionEvent e) {
        if (skipping || dragging || ovDragActive || seek.scrubbing || openP < 0.95f || closing()) return false;
        if (Player.track == null || Player.adPlaying || skipState == SKIP_SETTLE || skipState == SKIP_WAIT) return false;
        float dx = e.getX() - downX, dy = e.getY() - downY;
        if (Math.abs(dx) < slop || Math.abs(dx) < Math.abs(dy) * 1.2f) return false;
        boolean in = wide ? downX < colX + colW + Ui.dpf(20) && downX > colX - Ui.dpf(20) && downY < seekY - Ui.dpf(14)
                : panel == 0 || downY < panelRect.top;
        if (!in) return false;
        removeCallbacks(ovLongPressRun);
        if (skipAnim != null) skipAnim.cancel();
        ensureSkipViews();
        skipping = true;
        skipState = SKIP_DRAG;
        skipBase = skipX;
        skipPull = 0f;
        downX += Math.signum(dx) * slop;   // no jump at the start, and a quick flick's first big step still counts
        skipFromId = Player.track.id;
        skipNext = Player.neighbour(true);
        // past the first seconds "previous" starts this song over, so there is no other title to show
        skipPrev = Player.position() > 3000 ? null : Player.neighbour(false);
        return true;
    }

    private void ensureSkipViews() {
        if (title2 != null) return;
        title2 = Ui.text(getContext(), "", 21, Ui.bold, 0xFFFFFFFF);
        artist2 = Ui.text(getContext(), "", 19, Ui.regular, 0xB3FFFFFF);
        badge2 = new Icons.IconView(getContext(), Icons.SPOTIFY, 13.5f, 0xFF1DB954);
        badge2.setBackground(Ui.round(0x2EFFFFFF, 100));
        for (TextView tv : new TextView[]{title2, artist2}) {
            // cut off long names the way the title itself does, so nothing changes when it takes over
            tv.setSingleLine(true);
            tv.setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE);
            tv.setHorizontalFadingEdgeEnabled(true);
            tv.setFadingEdgeLength(Ui.dp(18));
        }
        int at = content.indexOfChild(title);
        for (View v : new View[]{badge2, artist2, title2}) {
            v.setVisibility(INVISIBLE);
            v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            content.addView(v, at);
        }
    }

    /** Width of the title column on screen: how far the titles travel. */
    private float skipSpan() { return Math.max(1f, title.getWidth() * title.getScaleX()); }

    private void dragSkip(float dx) {
        cancelTextSlides();
        float span = skipSpan(), x = Ui.clamp(skipBase + dx, -span, span);
        setSkipTo(x < 0 ? skipNext : skipPrev);
        // with nobody to show on that side the title only gives a little
        skipX = skipTo != null ? x : x * 0.35f;
        skipPull = x;
        nudge.to(x * 0.35f);
        applyMode();
    }

    private void setSkipTo(Player.Track t) {
        if (t == skipTo) return;
        skipTo = t;
        if (t == null) return;
        if (oneui && t.art != null) Img.load(t.art, b -> invalidate());
        title2.setText(t.name);
        artist2.setText(t.artist);
        String src = UnifiedPlaylist.sourceOf(t);
        badge2.set(UnifiedPlaylist.sourceIcon(src), false);
        badge2.setColor(UnifiedPlaylist.sourceColor(src));
    }

    private void releaseSkip(boolean up) {
        skipping = false;
        nudge.to(0f);
        if (!up || Math.abs(skipPull) < Ui.dpf(72) || Player.track == null) { skipBack(); return; }
        final boolean next = skipPull < 0;
        Ui.tick(this);
        if (skipTo == null) {
            skipBack();
            if (next) Player.next(); else Player.prev();
            return;
        }
        skipState = SKIP_SETTLE;
        skipAnim = Ui.animate(skipX, next ? -skipSpan() : skipSpan(), oneui ? 350 : 280, oneui ? One.QUICK : Ui.FLUID_OUT, a -> { skipX = (float) a.getAnimatedValue(); applyMode(); });
        skipAnim.addListener(new android.animation.AnimatorListenerAdapter() {
            boolean canceled;
            @Override public void onAnimationCancel(android.animation.Animator a) { canceled = true; }
            @Override public void onAnimationEnd(android.animation.Animator a) {
                if (canceled || skipState != SKIP_SETTLE) return;
                skipState = SKIP_WAIT;   // the neighbour's title stays until the song is really there
                boolean remote = !UnifiedPlaylist.isActive() && !Player.local() && !Player.ytm() && !Player.tidal();
                postDelayed(skipTimeout, remote ? 2500 : 1000);
                if (next) Player.next(); else Player.prev();
            }
        });
    }

    private void skipTimedOut() { if (skipState == SKIP_WAIT) skipBack(); }

    private void skipBack() {
        removeCallbacks(skipTimeout);
        skipState = SKIP_BACK;
        skipAnim = Ui.animate(skipX, 0f, oneui ? 350 : 280, oneui ? One.QUICK : Ui.FLUID_OUT, a -> { skipX = (float) a.getAnimatedValue(); applyMode(); });
        skipAnim.addListener(new android.animation.AnimatorListenerAdapter() {
            boolean canceled;
            @Override public void onAnimationCancel(android.animation.Animator a) { canceled = true; }
            @Override public void onAnimationEnd(android.animation.Animator a) {
                if (canceled || skipState != SKIP_BACK) return;
                skipState = SKIP_NONE;
                skipTo = null;
                skipX = 0f;
                applyMode();
            }
        });
    }

    /** The song changed: the title that slid in becomes the title, without fading once more. */
    private boolean skipArrived(Player.Track t) {
        if (skipState == SKIP_NONE || java.util.Objects.equals(t.id, skipFromId)) return false;
        if (skipState == SKIP_BACK && skipTo == null) return false;   // only the small give swinging back: let it finish
        boolean kept = skipState == SKIP_WAIT || skipState == SKIP_SETTLE;
        endSkip(kept);
        return kept;
    }

    private void endSkip(boolean keepNew) {
        removeCallbacks(skipTimeout);
        if (skipState == SKIP_NONE) return;
        skipState = SKIP_NONE;
        skipping = false;
        if (skipAnim != null) skipAnim.cancel();
        if (keepNew && skipTo != null) {
            for (TextView v : new TextView[]{title, artist}) { v.animate().cancel(); v.setAlpha(1f); }
            title.setText(skipTo.name);
            artist.setText(skipTo.artist);
            title.setSelected(true);
            artist.setSelected(true);
        }
        nudge.to(0f);
        skipX = 0f;
        skipTo = null;
        applyMode();
    }

    /** Puts the title row and the neighbour's at the swipe's offset, both cut off at the edges of the title column. */
    private void applySlide() {
        if (title2 == null) return;
        boolean on = skipX != 0f, two = on && skipTo != null;
        View[] mine = {title, artist, sourceBadge}, theirs = {title2, artist2, badge2};
        int n = oneui ? 2 : 3;   // G style: the source badge sits in the row above, not with the artist
        for (int i = 0; i < 3; i++) theirs[i].setVisibility(two && i < n ? VISIBLE : INVISIBLE);
        if (!on) {
            for (View v : mine) v.setClipBounds(null);
            return;
        }
        float span = skipSpan(), x0 = visualLeft(title), x1 = x0 + span;
        for (int i = 0; i < n; i++) {
            View a = mine[i], b = theirs[i];
            if (two) {
                if (i < 2) {
                    TextView ta = (TextView) a, tb = (TextView) b;
                    if (tb.getTextSize() != ta.getTextSize()) tb.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, ta.getTextSize());
                    if (tb.getCurrentTextColor() != ta.getCurrentTextColor()) tb.setTextColor(ta.getCurrentTextColor());
                    if (tb.getGravity() != ta.getGravity()) tb.setGravity(ta.getGravity());
                }
                b.measure(MeasureSpec.makeMeasureSpec(a.getWidth(), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(a.getHeight(), MeasureSpec.EXACTLY));
                b.layout(a.getLeft(), a.getTop(), a.getRight(), a.getBottom());
                b.setPivotX(a.getPivotX()); b.setPivotY(a.getPivotY());
                b.setScaleX(a.getScaleX()); b.setScaleY(a.getScaleY());
                b.setTranslationY(a.getTranslationY());
                b.setTranslationX(a.getTranslationX() + skipX + (skipX < 0 ? span : -span));
                clipTo(b, x0, x1);
            }
            a.setTranslationX(a.getTranslationX() + skipX);
            clipTo(a, x0, x1);
        }
    }

    private static float visualLeft(View v) { return v.getLeft() + v.getTranslationX() + v.getPivotX() * (1f - v.getScaleX()); }

    private final android.graphics.Rect clipR = new android.graphics.Rect();
    private void clipTo(View v, float x0, float x1) {
        float l = visualLeft(v), s = Math.max(0.01f, v.getScaleX());
        int a = Math.max(0, Math.round((x0 - l) / s)), b = Math.min(v.getWidth(), Math.round((x1 - l) / s));
        clipR.set(a, 0, Math.max(a, b), v.getHeight());
        v.setClipBounds(clipR);
    }

    private final BroadcastReceiver volumeRx = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent intent) {
            if (vol != null) vol.sync();
        }
    };
    private boolean volumeRxRegistered;

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (!volumeRxRegistered) {
            try {
                IntentFilter f = new IntentFilter("android.media.VOLUME_CHANGED_ACTION");
                if (Build.VERSION.SDK_INT >= 33) getContext().registerReceiver(volumeRx, f, Context.RECEIVER_EXPORTED);
                else getContext().registerReceiver(volumeRx, f);
                volumeRxRegistered = true;
            } catch (Throwable ignored) {}
        }
    }

    @Override protected void onDetachedFromWindow() {
        stopTicker();
        super.onDetachedFromWindow();
        if (volumeRxRegistered) {
            try { getContext().unregisterReceiver(volumeRx); } catch (Throwable ignored) {}
            volumeRxRegistered = false;
        }
        Player.listeners.remove(playerL);
        Player.trackListeners.remove(trackL);
    }

    /** Compact pill showing active BT/USB DAC codec + bit/kHz and Hi-Res / Master shimmer styling. */
    private static final class AudioBadge extends View {
        private String text = "";
        private int tier;
        private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final Matrix m = new Matrix();

        AudioBadge(Context c) {
            super(c);
            stroke.setStyle(Paint.Style.STROKE);
            tp.setTypeface(Ui.semibold);
            tp.setTextSize(Ui.sp(9.8f));
            tp.setTextAlign(Paint.Align.CENTER);
        }

        boolean hasText() { return text != null && !text.isEmpty(); }

        void update(String t, int newTier) {
            if (t == null) t = "";
            if (t.equals(text) && newTier == tier) return;
            text = t;
            tier = newTier;
            requestLayout();
            invalidate();
        }

        @Override protected void onMeasure(int ws, int hs) {
            int maxW = MeasureSpec.getSize(ws);
            int h = MeasureSpec.getSize(hs);
            int tw = text.isEmpty() ? 0 : (int) Math.ceil(tp.measureText(text)) + Ui.dp(18);
            setMeasuredDimension(Math.min(maxW, Math.max(Ui.dp(40), tw)), h);
        }

        @Override protected void onDraw(Canvas c) {
            if (text.isEmpty() || getWidth() <= 0) return;
            float w = getWidth(), h = getHeight(), rad = h / 2f;
            float pad = Ui.dpf(1);
            r.set(pad, pad, w - pad, h - pad);
            double t = Power.motionMs() / 1000.0;
            drawMasterBadge(c, rad, w, t);
            String drawText = TextUtils.ellipsize(text, tp, Math.max(0, w - Ui.dpf(14)), TextUtils.TruncateAt.END).toString();
            Paint.FontMetrics fm = tp.getFontMetrics();
            float ty = h / 2f - (fm.ascent + fm.descent) / 2f;
            c.drawText(drawText, w / 2f, ty, tp);
            if (tier > AudioInfo.TIER_NONE && isShown() && !Power.saving()) postInvalidateDelayed(Power.next(Power.SMOOTH * 2));
        }

        private void drawMasterBadge(Canvas c, float rad, float w, double t) {
            if (tier == AudioInfo.TIER_MASTER) {
                bg.setColor(0x48100E1C);
                c.drawRoundRect(r, rad, rad, bg);
                LinearGradient lg = new LinearGradient(0, 0, w, 0,
                        new int[]{0xFFFFD56B, 0xFFFF6B9D, 0xFF7B61FF, 0xFF22D3EE, 0xFFFFD56B}, null, Shader.TileMode.REPEAT);
                m.setTranslate((float) ((t * w * 0.45) % w), 0);
                lg.setLocalMatrix(m);
                stroke.setShader(lg);
                stroke.setStrokeWidth(Ui.dpf(1.3f));
                c.drawRoundRect(r, rad, rad, stroke);
                stroke.setShader(null);
                tp.setColor(0xFFFFF3CC);
            } else if (tier == AudioInfo.TIER_BLUE) {
                bg.setColor(0x400B1D36);
                c.drawRoundRect(r, rad, rad, bg);
                stroke.setShader(null);
                stroke.setColor(0xE638BDF8);
                stroke.setStrokeWidth(Ui.dpf(1.2f));
                c.drawRoundRect(r, rad, rad, stroke);
                tp.setColor(0xFFBAE6FD);
            } else if (tier == AudioInfo.TIER_GOLD) {
                bg.setColor(0x38282008);
                c.drawRoundRect(r, rad, rad, bg);
                stroke.setShader(null);
                stroke.setColor(0xD9FFD56B);
                stroke.setStrokeWidth(Ui.dpf(1.1f));
                c.drawRoundRect(r, rad, rad, stroke);
                tp.setColor(0xFFFFE082);
            } else {
                bg.setColor(0x28FFFFFF);
                c.drawRoundRect(r, rad, rad, bg);
                stroke.setShader(null);
                stroke.setColor(0x33FFFFFF);
                stroke.setStrokeWidth(Ui.dpf(0.75f));
                c.drawRoundRect(r, rad, rad, stroke);
                tp.setColor(0xE6FFFFFF);
            }
        }
    }

    // ================================================================ liquid-glass device & 4-button action pill
    /**
     * Output-device pill ({@link #chip}) and A-style 4-button action pill ({@link #actionPill}) rendered with the
     * EXACT same Liquid Glass material, background color ({@link Ui#barTint()}) and transparency ({@link Ui#glassT}).
     * When used as {@link #actionPill}, also renders spring-animated active button capsules, sliding panel highlight,
     * and AGSL touch-bloom + refraction swell on button press.
     */
    private int chipPadL = -1, chipPadR = -1;

    /**
     * B1A3: the output chip keeps its name only when the whole name fits; otherwise (several devices, a long
     * custom name) it turns into a round icon-only button instead of a cut-off label.
     */
    private void measureChip(int maxW) {
        int h = Ui.dp(32);
        if (chipText.getVisibility() == VISIBLE) { chipPadL = chip.getPaddingLeft(); chipPadR = chip.getPaddingRight(); }
        int pl = chipPadL < 0 ? Ui.dp(12) : chipPadL, pr = chipPadR < 0 ? Ui.dp(13) : chipPadR;
        float tw = chipText.getPaint().measureText(String.valueOf(chipText.getText()));
        int full = pl + pr + Ui.dp(15 + 5) + (int) Math.ceil(tw);
        boolean iconOnly = full > maxW;
        if (iconOnly) {
            chipText.setVisibility(GONE);
            chip.setPadding(0, chip.getPaddingTop(), 0, chip.getPaddingBottom());
            chip.setContentDescription(chipText.getText());
            chip.measure(MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
        } else {
            chipText.setVisibility(VISIBLE);
            chip.setPadding(pl, chip.getPaddingTop(), pr, chip.getPaddingBottom());
            chip.measure(MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
        }
    }

    private final class GlassChip extends LinearLayout {
        private final Glass.Surface pill = new Glass.Surface();
        private final Glass.Surface lens = new Glass.Surface();
        private long lastBgSeq = -1L;
        private int lastBgW, lastBgH;
        private float lastBgOffX, lastBgOffY;
        private final RectF bounds = new RectF();
        private final RectF capRect = new RectF();
        private final RectF lensRect = new RectF();
        private final Paint capFill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint capStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RenderNode localBg = new android.graphics.RenderNode("chip-bg");
        boolean isActionPill;
        /** The like · output · more pill in the safe column: looks like the action pill, has no option highlights. */
        boolean railTop;

        // Critically-damped (dampingRatio = 1.0f -> ZERO bounce!) fluid Liquid Glass springs
        private final Ui.Spring[] actSprings = {
                new Ui.Spring(420f, 1.0f, 0.002f),
                new Ui.Spring(420f, 1.0f, 0.002f),
                new Ui.Spring(420f, 1.0f, 0.002f),
                new Ui.Spring(420f, 1.0f, 0.002f)
        };
        private final Ui.Spring pulse = new Ui.Spring(360f, 1.0f, 0.002f);
        private final Ui.Spring glideX = new Ui.Spring(340f, 1.0f, 0.35f);
        private final Ui.Spring glideVis = new Ui.Spring(380f, 1.0f, 0.002f);
        private boolean glideInit;
        private float pulseX, pulseY;

        GlassChip(Context c) {
            super(c);
            setWillNotDraw(false);
            pill.refractDp = 12f;
            pill.edgeDp = 14f;
            pill.rim = 0.28f;
            pill.shadowAlpha = 0.14f;
            lens.blur = false;
            lens.refractDp = 14f;
            lens.edgeDp = 16f;
            lens.outerDp = 5f;
            lens.outerRefractDp = 8f;
            lens.chroma = 0.45f;
            lens.rim = 0.56f;
            lens.shadowAlpha = 0.08f;
            capStroke.setStyle(Paint.Style.STROKE);
            capStroke.setStrokeWidth(Math.max(1f, Ui.dpf(0.85f)));
            for (Ui.Spring s : actSprings) s.onUpdate = this::invalidate;
            pulse.onUpdate = this::invalidate;
            glideX.onUpdate = this::invalidate;
            glideVis.onUpdate = this::invalidate;
        }

        /** B1B6: standing upright in the foldable's safe column; the highlights then move up and down. */
        private boolean vertical() { return isActionPill && getHeight() > getWidth() * 1.3f; }

        void pulseAt(View btn) {
            if (btn == null) return;
            boolean v = vertical();
            float cx = v ? (btn.getTop() + btn.getBottom()) * 0.5f - getTop() : (btn.getLeft() + btn.getRight()) * 0.5f - getLeft();
            pulseX = v ? getWidth() * 0.5f : cx;
            pulseY = v ? cx : getHeight() * 0.5f;
            if (!glideInit) { glideInit = true; glideX.snap(cx); }
            else glideX.to(cx);
            glideVis.to(1f);
            pulse.snap(1f);
            pulse.to(0f);
            invalidate();
        }

        void updateTargets(boolean b0, boolean b1, boolean b2, boolean b3, boolean animate) {
            boolean[] targets = {b0, b1, b2, b3};
            for (int i = 0; i < 4; i++) {
                float t = targets[i] ? 1f : 0f;
                if (animate && isAttachedToWindow()) actSprings[i].to(t);
                else actSprings[i].snap(t);
            }
            if (!b0 && !b1 && !b2 && !b3) {
                if (animate && isAttachedToWindow()) glideVis.to(0f);
                else glideVis.snap(0f);
            }
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            bounds.set(0, 0, w, h);
            float r = Math.min(w, h) / 2f;
            float p = isActionPill ? Ui.clamp(pulse.value, 0f, 1f) : 0f;
            pill.shapes(bounds, r, null, 0, null, 0);
            tintActionPill(p);
            pill.onStage = lens.onStage = !pale();
            pill.pressX = pulseX;
            pill.pressY = pulseY;
            pill.pressR = Ui.dpf(48);
            pill.pressAmt = 0.65f * p;
            pill.alpha = 1f;
            recordPillBackdrop(c, w, h);
            pill.draw(c, this, null);

            // Proportional horizontal Liquid Glass active capsules (never squished into vertical ovals on 2-button tablet pill!)
            if (isActionPill) {
                drawActiveCapsules(h, w, c, p);
            }
        }

        private void tintActionPill(float p) {
            if (isActionPill || railTop) {
                // Crystal-clear transparent Liquid Glass over the vivid blurred player backdrop
                pill.tint = Ui.alpha(0xFFFFFFFF, Ui.dark ? 0.06f : 0.12f);
                pill.blurDp = 5.5f;
                pill.strokeColor = pale() ? 0x1A1F1F1F : 0x58FFFFFF;
                pill.refractDp = 16f + 4.5f * p;
                pill.edgeDp = 18f + 2.5f * p;
                pill.rim = 0.46f + 0.22f * p;
                pill.shadowAlpha = 0.10f + 0.03f * p;
            } else {
                pill.tint = Ui.barTint();
                pill.blurDp = Ui.barBlur();
                pill.strokeColor = pale() ? 0x1A1F1F1F : Ui.glassStroke();
                pill.refractDp = 12f + 4.5f * p;
                pill.edgeDp = 14f + 2.5f * p;
                pill.rim = 0.28f + 0.20f * p;
                pill.shadowAlpha = 0.14f + 0.03f * p;
            }
        }

        private void recordPillBackdrop(Canvas c, int w, int h) {
            if (bgRecorded && c.isHardwareAccelerated()) {
                float effBlur = Ui.gStyle ? Math.max(pill.blurDp, 16f) : pill.blurDp;
                float pad = Math.min(Ui.dpf(effBlur) * 1.15f, Ui.dpf(20f)) + Ui.dpf(Math.min(pill.refractDp, 14f));
                int padI = (int) Math.ceil(pad);
                int rw = w + padI * 2, rh = h + padI * 2;
                float[] off = Glass.offsetIn(this, NowPlaying.this);
                boolean same = localBg.hasDisplayList() && lastBgSeq == bgFrameSeq && lastBgW == w && lastBgH == h
                        && Math.abs(lastBgOffX - off[0]) < 0.5f && Math.abs(lastBgOffY - off[1]) < 0.5f;
                if (!same) {
                    localBg.setPosition(-padI, -padI, -padI + rw, -padI + rh);
                    android.graphics.RecordingCanvas brc = localBg.beginRecording(rw, rh);
                    try {
                        brc.translate(-off[0] + padI, -off[1] + padI);
                        brc.drawRenderNode(bgNode);
                    } finally {
                        localBg.endRecording();
                    }
                    lastBgSeq = bgFrameSeq;
                    lastBgW = w; lastBgH = h;
                    lastBgOffX = off[0]; lastBgOffY = off[1];
                }
                pill.extra = localBg;
            } else {
                pill.extra = null;
            }
        }

        private void drawActiveCapsules(int h, int w, Canvas c, float p) {
            View[] btns = {lyricsBtn, shuffleBtn, repeatBtn, queueBtn};
            int visCount = 0;
            for (View b : btns) if (b != null && b.getVisibility() == VISIBLE) visCount++;
            int baseFill = pale() ? Ui.alpha(blue(), 0.16f) : 0x34FFFFFF;
            int baseRim = pale() ? Ui.alpha(deep(), 0.25f) : 0x72FFFFFF;
            float insetY = Ui.dpf(5.5f);
            boolean v = vertical();
            float capH = Math.max(Ui.dpf(32), (v ? w : h) - insetY * 2f);
            float segW = (v ? h : w) / (float) Math.max(1, visCount);
            float capBaseW = Math.max(capH, Math.min(Ui.dpf(60), segW - Ui.dpf(8)));

            // 1) Active per-option snug horizontal capsules (critically damped, zero bounce)
            drawOptionCapsules(btns, w, h, capH, capBaseW, baseFill, c, baseRim);

            // 2) Fluid refracting Liquid Glass droplet lens that smoothly glides & stretches along velocity (no bounce!)
            float gVis = Ui.clamp(Math.max(p, Math.min(1f, Math.abs(glideX.velocity) / 480f)) * glideVis.value, 0f, 1f);
            drawGlideLens(gVis, capBaseW, p, capH, h, c);
        }

        private void drawOptionCapsules(View[] btns, int w, int h, float capH, float capBaseW, int baseFill, Canvas c, int baseRim) {
            for (int i = 0; i < 4; i++) {
                float k = Ui.clamp(actSprings[i].value, 0f, 1f);
                if (k <= 0.01f) continue;
                View b = btns[i];
                if (b == null || b.getVisibility() != VISIBLE) continue;
                boolean v = vertical();
                float cx = v ? w * 0.5f : (b.getLeft() + b.getRight()) * 0.5f - getLeft();
                float cy = v ? (b.getTop() + b.getBottom()) * 0.5f - getTop() : h * 0.5f;
                if (cx < 0 || cx > w || cy < 0 || cy > h) continue;   // button lives outside the pill (two-pane layout)
                float along = Math.max(capH * 0.92f, capBaseW * Ui.lerp(0.86f, 1.0f, k));
                float across = capH * Ui.lerp(0.88f, 1.0f, k);
                float cw = v ? across : along, ch = v ? Math.min(along, across * 1.1f) : across;
                float cr = Math.min(cw, ch) * 0.5f;
                capRect.set(cx - cw * 0.5f, cy - ch * 0.5f, cx + cw * 0.5f, cy + ch * 0.5f);
                capFill.setColor(Ui.alpha(baseFill, ((baseFill >>> 24) / 255f) * k));
                c.drawRoundRect(capRect, cr, cr, capFill);
                capStroke.setColor(Ui.alpha(baseRim, ((baseRim >>> 24) / 255f) * k));
                c.drawRoundRect(capRect, cr, cr, capStroke);
            }
        }

        private void drawGlideLens(float gVis, float capBaseW, float p, float capH, int h, Canvas c) {
            if (glideInit && gVis > 0.01f) {
                float stretch = Ui.clamp(Math.abs(glideX.velocity) * 0.014f, 0f, Ui.dpf(14));
                float along = capBaseW + stretch + Ui.dpf(6) * p;
                float across = capH - stretch * 0.16f + Ui.dpf(2) * p;
                boolean v = vertical();
                float lw = v ? across : along, lh = v ? along : across;
                float cx = v ? getWidth() * 0.5f : glideX.value, cy = v ? glideX.value : h * 0.5f;
                lensRect.set(cx - lw * 0.5f, cy - lh * 0.5f, cx + lw * 0.5f, cy + lh * 0.5f);
                float lr = Math.min(lw, lh) * 0.5f;
                if (bgRecorded && c.isHardwareAccelerated() && Glass.shadersOk && Ui.glass) {
                    lens.shapes(lensRect, lr, null, 0, null, 0);
                    lens.alpha = gVis;
                    lens.tint = Ui.dark ? 0x26FFFFFF : 0x20FFFFFF;
                    lens.mag = 1f + 0.08f * gVis;
                    lens.magX = cx;
                    lens.magY = cy;
                    lens.strokeColor = Ui.alpha(0x66FFFFFF, gVis);
                    lens.extra = localBg;
                    lens.draw(c, this, null);
                } else {
                    capFill.setColor(Ui.alpha(0x38FFFFFF, 0.35f * gVis));
                    c.drawRoundRect(lensRect, lr, lr, capFill);
                    capStroke.setColor(Ui.alpha(0x78FFFFFF, 0.6f * gVis));
                    c.drawRoundRect(lensRect, lr, lr, capStroke);
                }
            }
        }
    }

    // ================================================================ seek bar
    private static final class Seek extends View {
        float frac;
        boolean scrubbing;
        private final Ui.Spring thick = new Ui.Spring(600f, 0.8f, 0.002f);
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        NowPlaying np;
        private float drawnFrac = -1f;

        /** Follows the song; redraws only once the head moved by a visible step. */
        void progress(float f) {
            frac = f;
            if (Math.abs(f - drawnFrac) * getWidth() >= 0.5f) invalidate();
        }

        Seek(Context c) {
            super(c);
            thick.onUpdate = this::invalidate;
        }

        boolean oneui;
        final OneWave wave = new OneWave(this);
        private float pad() { return Ui.dpf(oneui ? OnePlaces.SEEK_SIDE : 8); }

        /** The repeated part, over whichever bar the style draws. */
        @Override protected void dispatchDraw(Canvas c) {
            super.dispatchDraw(c);
            if (!AbRepeat.started() || Player.track.duration <= 0) return;
            float pad = pad(), w = getWidth() - pad * 2, cy = getHeight() / 2f, hh = Ui.dpf(9), hw = Ui.dpf(1.5f);
            p.setShader(null);
            p.setColor(oneui ? wave.text() : eLight() ? GFx.deep() : 0xFFFFFFFF);
            for (long at : new long[]{AbRepeat.a, AbRepeat.b}) {
                if (at < 0) continue;
                float x = pad + w * Ui.clamp(at / (float) Player.track.duration, 0f, 1f);
                c.drawRoundRect(x - hw, cy - hh, x + hw, cy + hh, hw, hw, p);
            }
        }

        @Override protected void onDraw(Canvas c) {
            drawnFrac = frac;
            if (Ui.eStyle) {
                float pad0 = Ui.dpf(8), f = Ui.clamp(frac, 0f, 1f), cy = getHeight() / 2f;
                float right = getWidth() - pad0;
                AiBar.wavy(c, pad0, right, cy, f, Player.playing && !scrubbing ? 1f : 0f, Ui.dpf(5.5f + 2.5f * thick.value),
                        GFx.colors(GFx.BLUE), eLight() ? 0x261F1F1F : 0x52FFFFFF, (Power.motionMs() % 100000) / 1000f, 1f);
                // Material 3 Expressive slider handle: an upright bar that stretches while held
                float hx = pad0 + (right - pad0) * f, hh = Ui.dpf(11 + 4 * thick.value), hw = Ui.dpf(2.4f);
                p.setShader(null);
                p.setColor(eLight() ? GFx.deep() : 0xFFFFFFFF);
                c.drawRoundRect(hx - hw, cy - hh, hx + hw, cy + hh, hw, hw, p);
                if (Player.playing && !scrubbing && isShown() && !Power.saving() && android.animation.ValueAnimator.areAnimatorsEnabled())
                    postInvalidateDelayed(Power.smooth(this));
                return;
            }
            if (oneui) { wave.draw(c, pad(), frac, Player.playing && !scrubbing, thick.value); return; }
            float k = thick.value;
            float pad = Ui.dpf(8) - Ui.dpf(6) * k;
            float h = Ui.lerp(Ui.dpf(6), Ui.dpf(11), k);
            float cy = getHeight() / 2f;
            r.set(pad, cy - h / 2, getWidth() - pad, cy + h / 2);
            p.setColor(0x3DFFFFFF);
            c.drawRoundRect(r, h / 2, h / 2, p);
            c.save();
            c.clipRect(r.left, r.top, r.left + r.width() * Ui.clamp(frac, 0f, 1f), r.bottom);
            p.setColor(scrubbing ? 0xFFFFFFFF : 0xD9FFFFFF);
            c.drawRoundRect(r, h / 2, h / 2, p);
            c.restore();
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            float pad = pad();
            float f = Ui.clamp((e.getX() - pad) / (getWidth() - pad * 2), 0f, 1f);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    getParent().requestDisallowInterceptTouchEvent(true);
                    scrubbing = true;
                    thick.to(1f);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    frac = f;
                    if (Player.track != null && Player.track.duration > 0) updateTimes();
                    invalidate();
                    return true;
                case MotionEvent.ACTION_UP:
                    frac = f;
                    if (Player.track != null && Player.track.duration > 0) Player.seek((long) (f * Player.track.duration));
                    // fall through
                case MotionEvent.ACTION_CANCEL:
                    scrubbing = false;
                    thick.to(0f);
                    return true;
            }
            return true;
        }

        private void updateTimes() {
            ViewGroup parent = (ViewGroup) getParent();
            if (parent == null) return;
            NowPlaying owner = (NowPlaying) parent.getParent();
            long pos = (long) (frac * Player.track.duration);
            owner.elapsed.setText(Ui.time(pos));
            owner.remain.setText(owner.showTotal ? Ui.time(Player.track.duration) : "-" + Ui.time(Player.track.duration - pos));
        }
    }

    // ================================================================ volume bar
    /**
     * Media volume: this phone's media stream (device music, in-app Spotify) or the Spotify Connect device's volume.
     * Quiet speaker · bar · loud speaker, drag or tap anywhere on it.
     */
    private final class VolumeBar extends View {
        private float value = -1f;
        private boolean dragging;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        VolumeBar(Context c) { super(c); }

        void sync() {
            if (dragging) return;
            float v = Player.volume01(getContext());
            if (v != value) { value = v; glideTo(v, !oneui); }
        }

        private float left() { return Ui.dpf(34); }
        private float right() { return getWidth() - Ui.dpf(34); }

        // G style: the level glides to where it was set, and a speaker at either end takes it one step
        private float shown = -1f;
        private ValueAnimator glide;
        private float downAt;
        private boolean moved;

        private void glideTo(float v, boolean at) {
            if (glide != null) glide.cancel();
            if (at || shown < 0f || !isShown()) { shown = v; invalidate(); return; }
            glide = Ui.animate(shown, v, 200, One.QUICK, a -> { shown = (float) a.getAnimatedValue(); invalidate(); });
        }

        private void drawOne(Canvas c) {
            float cy = getHeight() / 2f, h = Ui.dpf(6);
            int ink = value >= 0 ? oSecond : Ui.alpha(oSecond, 0.3f);
            Icons.draw(c, Icons.VOLUME_LOW, Ui.dpf(10), cy, Ui.dpf(20), ink);
            if (value == 0f) {   // silent: crossed out
                p.setColor(ink);
                p.setStrokeWidth(Ui.dpf(1.6f));
                p.setStrokeCap(Paint.Cap.ROUND);
                c.drawLine(Ui.dpf(2.5f), cy - Ui.dpf(7.5f), Ui.dpf(17.5f), cy + Ui.dpf(7.5f), p);
            }
            Icons.draw(c, Icons.VOLUME, getWidth() - Ui.dpf(10), cy, Ui.dpf(20), ink);
            r.set(left(), cy - h / 2, right(), cy + h / 2);
            p.setColor(ink & 0xFFFFFF | 46 << 24);
            c.drawRoundRect(r, h / 2, h / 2, p);
            if (value < 0) return;
            if (shown < 0f) shown = value;
            r.right = left() + Math.max(shown <= 0.001f ? 0f : h, (right() - left()) * shown);
            p.setColor(ink);
            c.drawRoundRect(r, h / 2, h / 2, p);
        }

        private boolean touchOne(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downAt = e.getX();
                    moved = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (!moved && Math.abs(e.getX() - downAt) < slop) return true;
                    getParent().requestDisallowInterceptTouchEvent(true);
                    moved = dragging = true;
                    set(e.getX(), false);
                    return true;
                case MotionEvent.ACTION_UP:
                    if (moved) set(e.getX(), true);
                    else if (downAt < left() || downAt > right()) {
                        value = Ui.clamp(value + (downAt < left() ? -1f : 1f) * Player.volumeStep(getContext()), 0f, 1f);
                        Player.setVolume01(getContext(), value, true);
                        glideTo(value, false);
                    } else {
                        value = Ui.clamp((downAt - left()) / (right() - left()), 0f, 1f);
                        Player.setVolume01(getContext(), value, true);
                        glideTo(value, false);
                    }
                    // fall through
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    return true;
            }
            return true;
        }

        private void set(float x, boolean last) {
            value = Ui.clamp((x - left()) / (right() - left()), 0f, 1f);
            Player.setVolume01(getContext(), value, last);
            glideTo(value, true);
        }

        @Override protected void onDraw(Canvas c) {
            if (oneui) { drawOne(c); return; }
            float cy = getHeight() / 2f;
            boolean known = value >= 0;
            int dim = pale() ? (known ? 0xB31F1F1F : 0x4D1F1F1F) : (known ? 0xB3FFFFFF : 0x4DFFFFFF);
            Icons.draw(c, Icons.VOLUME_LOW, Ui.dpf(12), cy, Ui.dpf(18), dim);
            Icons.draw(c, Icons.VOLUME, getWidth() - Ui.dpf(12), cy, Ui.dpf(20), dim);
            if (Ui.eStyle && known) {
                Expressive.drawSlider(c, left(), right(), cy, value, dragging ? 1f : 0f, Ui.dpf(12),
                        Math.min(getHeight() - Ui.dpf(2), Ui.dpf(28)), pale() ? 0x241F1F1F : 0x3DFFFFFF, pale() ? deep() : 0xFFFFFFFF);
                return;
            }
            float h = Ui.dpf(dragging ? 7 : 5);
            r.set(left(), cy - h / 2, right(), cy + h / 2);
            p.setColor(pale() ? 0x241F1F1F : 0x3DFFFFFF);
            c.drawRoundRect(r, h / 2, h / 2, p);
            if (!known) return;
            r.right = left() + (right() - left()) * value;
            p.setColor(0xD9FFFFFF);
            c.drawRoundRect(r, h / 2, h / 2, p);
            if (dragging) {
                p.setColor(0xFFFFFFFF);
                c.drawCircle(r.right, cy, Ui.dpf(10), p);
            }
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (value < 0) return false;
            if (oneui) return touchOne(e);
            float v = Ui.clamp((e.getX() - left()) / (right() - left()), 0f, 1f);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    getParent().requestDisallowInterceptTouchEvent(true);
                    dragging = true;
                    // fall through
                case MotionEvent.ACTION_MOVE:
                    value = v;
                    Player.setVolume01(getContext(), v, false);
                    invalidate();
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    value = v;
                    Player.setVolume01(getContext(), v, true);
                    dragging = false;
                    invalidate();
                    return true;
            }
            return true;
        }
    }

    // ================================================================ B1A1: one-line lyric strip
    /**
     * Under the title: the line being sung right now (it rolls up when the next one starts) with a chevron that opens
     * the lyrics. While the lyrics pane is open the same spot names where the lyrics came from; tapping it lists the
     * other sources for this song.
     */
    private final class LyricStrip extends View {
        private Lyrics.Result res;
        private boolean enabled = true;
        private String loadingId;
        private String cur = "", prev = "";
        private int curIdx = -2;
        private long changedAt;
        private float srcK;
        private boolean srcMode;
        private final TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pp = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fadeP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float curDx, prevDx;

        LyricStrip(Context c) {
            super(c);
            tp.setTypeface(Ui.medium);
            tp.setTextSize(Ui.sp(15.5f));
            pp.setStyle(Paint.Style.STROKE);
            pp.setStrokeCap(Paint.Cap.ROUND);
            pp.setStrokeJoin(Paint.Join.ROUND);
            setOnClickListener(v -> onTap());
        }

        void setLoading(String trackId) {
            loadingId = trackId;
            res = null;
            enabled = true;
            reset();
        }

        void set(Lyrics.Result r, boolean on) {
            res = r;
            enabled = on;
            loadingId = null;
            reset();
        }

        private void reset() {
            curIdx = -2;
            cur = "";
            prev = "";
            curDx = 0f;
            prevDx = 0f;
            changedAt = 0;
            setContentDescription(getContext().getString(R.string.lyrics));
            invalidate();
        }

        private boolean probing;
        void setProbing(boolean on) { probing = on; invalidate(); }

        void setSourceMode(boolean on) {
            if (on == srcMode) return;
            srcMode = on;
            invalidate();
        }

        private void onTap() {
            popButton(this);
            // Item 6: tapping the strip while lyrics are expanded smoothly collapses back to cover view
            if (srcMode) { setPanel(0); return; }
            if (res == null && loadingId == null) { if (Player.track != null) showLocalLyricsEditor(Player.track, true); return; }
            setPanel(1);
        }

        private long lyricPos(long pos) {
            Player.Track t = Player.track;
            return pos + (t == null ? 0L : Lyrics.syncOffsetMs(getContext(), t.id)) + 80;
        }

        /**
         * B1A2: a line wider than the strip slides along as the song moves through it — still for the
         * first part of the line, then glides to its end and rests there until the next line comes in.
         */
        private float scrollFor(float overflow) {
            if (overflow <= 0f || res == null || !res.synced || curIdx < 0 || curIdx >= res.lines.size()) return 0f;
            long t0 = res.lines.get(curIdx).time;
            long t1 = curIdx + 1 < res.lines.size() ? res.lines.get(curIdx + 1).time : t0 + 6000L;
            if (t1 - t0 < 600L) t1 = t0 + 600L;
            float f = Ui.clamp((lyricPos(Player.position()) - t0) / (float) (t1 - t0), 0f, 1f);
            float k = Ui.clamp((f - 0.14f) / 0.72f, 0f, 1f);
            k = k * k * (3f - 2f * k);
            return -overflow * k;
        }

        /** Draws one line, clipped to {@code avail}; a line that does not fit gets soft fading edges. */
        private void drawLine(Canvas c, String s, float dx, float base, float avail, float h) {
            float tw = tp.measureText(s);
            if (tw <= avail + 0.5f) { c.drawText(s, 0, base, tp); return; }
            float fade = Ui.dpf(18);
            int sc = c.saveLayer(0, 0, avail, h, null);
            c.clipRect(0, 0, avail, h);
            c.drawText(s, dx, base, tp);
            fadeP.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_OUT));
            if (dx < -0.5f) {
                fadeP.setShader(new android.graphics.LinearGradient(0, 0, fade, 0, 0xFF000000, 0x00000000, android.graphics.Shader.TileMode.CLAMP));
                c.drawRect(0, 0, fade, h, fadeP);
            }
            if (tw + dx > avail + 0.5f) {
                fadeP.setShader(new android.graphics.LinearGradient(avail - fade, 0, avail, 0, 0x00000000, 0xFF000000, android.graphics.Shader.TileMode.CLAMP));
                c.drawRect(avail - fade, 0, avail, h, fadeP);
            }
            fadeP.setShader(null);
            c.restoreToCount(sc);
        }

        /** Index of the line at the playing position (synced lyrics), -1 before the first line. */
        private int lineAt(long pos) {
            if (res == null || !res.synced) return -1;
            long p = lyricPos(pos);
            int idx = -1;
            for (int i = 0; i < res.lines.size(); i++) { if (res.lines.get(i).time <= p) idx = i; else break; }
            return idx;
        }

        boolean synced() { return res != null && res.synced; }

        /** The song went on: only another line is worth a frame (a long line glides on its own). */
        void follow(long pos) {
            if (!synced() || !enabled || srcMode || !isShown()) return;
            if (lineAt(pos) != curIdx || gliding && Player.playing && SystemClock.uptimeMillis() > glideDue + 60L) invalidate();
        }

        private boolean gliding;
        private long glideDue;

        private String textFor(int idx) {
            if (res == null) return "";
            if (res.instrumental) return getContext().getString(R.string.lyrics_strip_interlude);
            if (!res.synced) return res.lines.isEmpty() ? getContext().getString(R.string.lyrics_none_msg) : getContext().getString(R.string.lyrics_view);
            if (idx < 0) return res.lines.isEmpty() ? getContext().getString(R.string.lyrics_none_msg) : getContext().getString(R.string.lyrics_strip_interlude);
            Lyrics.Line line = res.lines.get(idx);
            String s = line.text;
            if (s == null || s.trim().isEmpty()) return getContext().getString(R.string.lyrics_strip_interlude);
            long p = lyricPos(Player.position());
            if (line.explicitEnd && p > line.endTime + 600L) {
                long nextT = idx + 1 < res.lines.size() ? res.lines.get(idx + 1).time : Long.MAX_VALUE;
                if (nextT - line.endTime >= 1800L && p < nextT) return getContext().getString(R.string.lyrics_strip_interlude);
            }
            // B1A2: with translation on, the strip under the artist shows the translated line too
            if (showTrans()) {
                String tr = line.trans;
                if ((tr == null || tr.trim().isEmpty()) && lyrics != null && lyrics.res == res && lyrics.exTrans != null
                        && idx < lyrics.exTrans.length) tr = lyrics.exTrans[idx];
                if (tr != null && !tr.trim().isEmpty()) return tr.trim();
            }
            return s.trim();
        }

        @Override protected void onDraw(Canvas c) {
            float target = srcMode ? 1f : 0f;
            if (Math.abs(srcK - target) > 0.001f) {
                srcK += (target - srcK) * 0.22f;
                if (Math.abs(srcK - target) < 0.01f) srcK = target;
                postInvalidateOnAnimation();
            }
            float w = getWidth(), h = getHeight(), cy = h / 2f;
            int ink = lyricInk(0xFFFFFFFF);
            boolean hasAny = res != null && !res.lines.isEmpty();
            float chev = Ui.dpf(16);

            // ---- lyric line (fades out as the source label comes in)
            float a1 = 1f - srcK;
            if (a1 > 0.01f && enabled) {
                drawLyricLine(w, chev, cy, c, h, hasAny, ink, a1);
            }

            // ---- source label (lyrics pane open)
            drawSourceLabel(ink, cy, w, chev, c);
        }

        private void drawLyricLine(float w, float chev, float cy, Canvas c, float h, boolean hasAny, int ink, float a1) {
            int idx = lineAt(Player.position());
            if (idx != curIdx) {
                String next = textFor(idx);
                if (!next.equals(cur)) { prev = curIdx == -2 ? "" : cur; prevDx = curDx; cur = next; curDx = 0f; changedAt = SystemClock.uptimeMillis(); }
                curIdx = idx;
            }
            if (res == null && loadingId == null) {
                cur = getContext().getString(R.string.lyrics_none_msg);
            }
            float k = changedAt == 0 ? 1f : Ui.clamp((SystemClock.uptimeMillis() - changedAt) / 420f, 0f, 1f);
            float e = 1f - (1f - k) * (1f - k) * (1f - k);
            if (k < 1f) postInvalidateOnAnimation();
            float avail = w - chev - Ui.dpf(10);
            Paint.FontMetrics fm = tp.getFontMetrics();
            float base = cy - (fm.ascent + fm.descent) / 2f;
            float rise = Ui.dpf(14);
            c.save();
            c.clipRect(0, 0, w, h);
            drawLineText(hasAny, k, ink, e, a1, c, base, rise, avail, h, cy);
            c.restore();
            // ">" chevron
            pp.setColor(Ui.alpha(ink, 0.5f * a1));
            pp.setStrokeWidth(Ui.dpf(2f));
            float x = w - Ui.dpf(6), s = Ui.dpf(5);
            android.graphics.Path p = new android.graphics.Path();
            p.moveTo(x - s, cy - s * 1.2f); p.lineTo(x, cy); p.lineTo(x - s, cy + s * 1.2f);
            c.drawPath(p, pp);
        }

        private void drawLineText(boolean hasAny, float k, int ink, float e, float a1, Canvas c, float base, float rise, float avail,
                float h, float cy) {
            if (hasAny || loadingId == null) {
                if (!prev.isEmpty() && k < 1f) {
                    tp.setColor(Ui.alpha(ink, 0.55f * (1f - e) * a1));
                    drawLine(c, prev, prevDx, base - rise * e, avail, h);
                }
                gliding = false;
                String shown = cur;
                if (shown.isEmpty() && loadingId == null) {
                    shown = getContext().getString(R.string.lyrics_none_msg);
                }
                if (!shown.isEmpty()) {
                    float over = tp.measureText(shown) - avail;
                    if (over > 0f && res != null && res.synced) {
                        curDx = scrollFor(over);
                        gliding = true;
                        if (Player.playing) {
                            long wait = Power.saving() ? Power.next(Power.SMOOTH) : Power.smooth(this);
                            glideDue = SystemClock.uptimeMillis() + wait;
                            postInvalidateDelayed(wait);
                        }
                    } else if (over > 0f) {
                        curDx = 0f;
                    }
                    tp.setColor(Ui.alpha(ink, 0.55f * e * a1));
                    if (over > 0f && !(res != null && res.synced)) c.drawText(ellipsize(shown, tp, avail), 0, base + rise * (1f - e), tp);
                    else drawLine(c, shown, curDx, base + rise * (1f - e), avail, h);
                }
            } else {
                // Item 10: explicit loading text on the single-line strip
                float ph = (float) Math.sin(SystemClock.uptimeMillis() / 320.0) * 0.5f + 0.5f;
                tp.setColor(Ui.alpha(ink, (0.45f + 0.35f * ph) * a1));
                Paint.FontMetrics fm = tp.getFontMetrics();
                float baseY = cy - (fm.ascent + fm.descent) / 2f;
                c.drawText(getContext().getString(R.string.lyrics_strip_loading), 0, baseY, tp);
                postInvalidateDelayed(Power.next(Power.SLOW));   // a slow pulse, in the background's own frames
            }
        }

        private void drawSourceLabel(int ink, float cy, float w, float chev, Canvas c) {
            if (srcK > 0.01f) {
                String label = getContext().getString(R.string.lyrics_collapse);
                if (res != null && res.source != null && !res.source.isEmpty()) {
                    label = label + " · " + Lyrics.shownSource(getContext(), res.source);
                }
                tp.setColor(Ui.alpha(ink, 0.78f * srcK));
                Paint.FontMetrics fm = tp.getFontMetrics();
                float base = cy - (fm.ascent + fm.descent) / 2f + Ui.dpf(8) * (1f - srcK);
                String shown = ellipsize(label, tp, w - chev - Ui.dpf(12));
                c.drawText(shown, 0, base, tp);
                float tw = tp.measureText(shown);
                // Upward collapse chevron "⌃"
                pp.setColor(Ui.alpha(ink, 0.65f * srcK));
                pp.setStrokeWidth(Ui.dpf(2f));
                float x = tw + Ui.dpf(12), s = Ui.dpf(4.5f), yy = cy + Ui.dpf(8) * (1f - srcK);
                android.graphics.Path p = new android.graphics.Path();
                p.moveTo(x - s, yy + s * 0.55f); p.lineTo(x, yy - s * 0.55f); p.lineTo(x + s, yy + s * 0.55f);
                c.drawPath(p, pp);
            }
        }
    }

    /** Lyrics source picker: opens out of the circular source button next to Translate (Item 6). */
    private void showSourcePicker() {
        showSourcePicker(srcBtn != null ? srcBtn : strip);
    }

    private void showSourcePicker(View anchorView) {
        final Player.Track t = Player.track;
        if (t == null || main == null) return;
        final Context c = getContext();
        final View src = anchorView != null ? anchorView : strip;
        if (Lyrics.probed(t.id) == null) {
            Player.toast(R.string.lyrics_source_searching);
            if (srcBtn != null) srcBtn.setLoading(true);
            else strip.setProbing(true);
        }
        Lyrics.probe(c, t, found -> {
            if (srcBtn != null) srcBtn.setLoading(false);
            strip.setProbing(false);
            Player.Track now = Player.track;
            if (now == null || !java.util.Objects.equals(now.id, t.id) || main == null || !isOpen()) return;
            String picked = Lyrics.pickedProvider(c, t.id);
            String cur = lyrics.res == null ? null : lyrics.res.source;
            List<GlassMenu.Entry> es = new ArrayList<>();
            es.add(new GlassMenu.Entry(c.getString(R.string.lyrics_source_auto), Icons.SPARKLE, picked == null, () -> pickSource(t, "auto")));
            for (int i = 0; i < Lyrics.PROVIDER_IDS.length; i++) {
                final String id = Lyrics.PROVIDER_IDS[i];
                Lyrics.Result r = found.get(id);
                if (r == null) continue;
                String name = Lyrics.PROVIDER_NAMES[i];
                String kind = r.instrumental ? c.getString(R.string.lyrics_strip_interlude)
                        : (Lyrics.isWordSynced(r) ? c.getString(R.string.lyrics_kind_word)
                        : (r.synced ? c.getString(R.string.lyrics_kind_line) : c.getString(R.string.lyrics_kind_plain)));
                boolean on = id.equals(picked) || (picked == null && cur != null && cur.startsWith(name));
                es.add(new GlassMenu.Entry(Lyrics.shownSource(c, name) + "  ·  " + kind, Icons.LYRICS, on, () -> pickSource(t, id)));
            }
            if (es.size() == 1) Player.toast(R.string.lyrics_source_none_found);
            GlassMenu.sheet(main, anchorOf(src), c.getString(R.string.lyrics_source_pick), es, src);
        });
    }

    private void pickSource(Player.Track t, String id) {
        Player.toast(R.string.lyrics_source_loading);
        strip.setLoading(t.id);
        Lyrics.fetchFrom(t, id, result -> {
            Player.Track now = Player.track;
            if (now == null || !java.util.Objects.equals(now.id, t.id)) return;
            if (result == null) {
                Player.toast(R.string.lyrics_source_none);
                Lyrics.fetch(t, old -> strip.set(old, true));
                return;
            }
            if (panel == 1) {
                lyrics.set(result, getContext().getString(R.string.no_lyrics));
                refreshOnDemand(true);
                syncLyricsToolbar();
            }
            strip.set(result, true);
            strip.setSourceMode(panel == 1);
            tick();
        });
    }

    /** Round toolbar button of the lyrics pane (romanize / translate): filled while on, spinner while fetching. */
    private final class DiscButton extends View {
        private final int icon;
        private boolean active, loading;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        DiscButton(Context c, int icon) {
            super(c);
            this.icon = icon;
            setClickable(true);
        }

        void setActive(boolean on) { active = on; invalidate(); }
        void setLoading(boolean on) { loading = on; invalidate(); }

        @Override protected void onDraw(Canvas c) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f, rad = Math.min(cx, cy);
            int ink = lyricInk(0xFFFFFFFF);
            p.setStyle(Paint.Style.FILL);
            p.setColor(active ? Ui.alpha(ink, 0.92f) : Ui.alpha(ink, 0.14f));
            c.drawCircle(cx, cy, rad, p);
            int textColor = active ? (pale() ? 0xFFFFFFFF : 0xFF111111) : Ui.alpha(ink, 0.9f);
            if (loading) {
                float s = rad * 1.1f;
                r.set(cx - s / 2f, cy - s / 2f, cx + s / 2f, cy + s / 2f);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeCap(Paint.Cap.ROUND);
                p.setStrokeWidth(Ui.dpf(2.2f));
                p.setColor(textColor);
                long t = SystemClock.uptimeMillis();
                c.drawArc(r, (t % 900) / 900f * 360f, 40 + 200 * (float) Math.abs(Math.sin(t / 600.0)), false, p);
                postInvalidateOnAnimation();
            } else {
                Icons.draw(c, icon, cx, cy, rad * 1.15f, textColor);
            }
        }
    }

    // ================================================================ lyrics
    static final String PREF_LYRICS_SIZE = "lyrics_size";
    static final int[] LYRICS_SIZES = {80, 100, 120, 145};

    static float lyricsScale(Context c) {
        return Math.max(60, Math.min(200, MainActivity.prefs(c).getInt(PREF_LYRICS_SIZE, 100))) / 100f;
    }

    void lyricsSizeChanged() {
        if (lyrics == null) return;
        lyrics.laidW = -1;
        lyrics.current = -1;   // the line that plays is looked up and scrolled to again
        lyrics.invalidate();
    }

    private final class LyricsView extends View {
        private Lyrics.Result res;
        private String message = "";
        private final TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint transTp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final List<StaticLayout> layouts = new ArrayList<>();
        private final List<StaticLayout> transLayouts = new ArrayList<>();
        private final List<StaticLayout> romanLayouts = new ArrayList<>();
        private final TextPaint romanTp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private String[] exRoman, exTrans;
        private boolean exShowTrans = true;
        private int laidW = -1;
        private int current = -1;
        private final Ui.Spring offset = new Ui.Spring(160f, 0.9f, 0.5f);
        private float manual;
        private long manualUntil;
        private float lastY, startY, dragAcc;
        private final Paint fade = new Paint();
        private LinearGradient fadeGrad;
        private int fadeH = -1;
        private LinearGradient fillRowGrad;
        private boolean fillRowLight;
        private int fillRowC0, fillRowC2;
        private LinearGradient featherGrad;
        private boolean featherEStyle, featherLight;
        private int featherSolid, featherMid;
        private final Matrix fillM = new Matrix();
        private float[] blockHeights = new float[0];
        private float[] blockTops = new float[0];
        private float gap = Ui.dpf(22);

        // ---- G style: how far a line is from the one that is sung says how strong and how sharp it is ----
        private final float[] near = {1f, 0.86f, 0.76f, 0.66f, 0.58f, 0.52f}, blurDp = {0f, 1f, 1f, 1.7f, 2.4f};
        private static final float READING = 0.8f, PLAIN = 0.95f, SMALL = 0.98f, STEP_LATER = 0.06f;
        private static final int STEPS = 3;
        private static final long SETTLE_MS = 400L;
        private final android.animation.TimeInterpolator settle = new android.view.animation.PathInterpolator(0.41f, 0f, 0.12f, 0.99f);
        private ValueAnimator gliding;
        private float glideFrom, glideT = 1f, turn = 1f;
        private int before = -1;
        private final java.util.ArrayList<BlurLine> blurred = new java.util.ArrayList<>();

        /** One line that is out of focus: drawn and blurred once, then only moved. */
        private final class BlurLine {
            final android.graphics.RenderNode node = new android.graphics.RenderNode("np-line");
            float blur = -1f;
            int ink;
            StaticLayout of, roman, trans;
        }

        /** To the line that is sung now: each row starts a little after the one over it. */
        private void glide() {
            if (!oneui) { offset.to(targetOffset()); return; }
            if (gliding != null) gliding.cancel();
            offset.halt();
            glideFrom = offset.value;
            offset.target = targetOffset();
            if (!isShown() || !ValueAnimator.areAnimatorsEnabled()) { offset.value = offset.target; glideT = turn = 1f; invalidate(); return; }
            glideT = turn = 0f;
            gliding = Ui.animate(0f, 1f, SETTLE_MS, new android.view.animation.LinearInterpolator(), a -> {
                glideT = turn = (float) a.getAnimatedValue();
                offset.value = Ui.lerp(glideFrom, offset.target, settle.getInterpolation(glideT));
                invalidate();
            });
        }

        private float rowOffset(int i) {
            if (!oneui || glideT >= 1f) return offset.value;
            int step = Math.max(0, Math.min(STEPS, i - current));
            float t = Ui.clamp((glideT - STEP_LATER * step) / (1f - STEP_LATER * STEPS), 0f, 1f);
            return Ui.lerp(glideFrom, offset.target, settle.getInterpolation(t));
        }

        private float from(float[] table, int line, int i) { return table[Math.min(table.length - 1, line < 0 ? i + 1 : Math.abs(i - line))]; }

        private void drawOneBlock(int i, float y, Canvas c, long pos) {
            StaticLayout l = layouts.get(i), rl = romanLayouts.get(i), tl = transLayouts.get(i);
            boolean reading = SystemClock.uptimeMillis() < manualUntil, on = res.synced && i == current;
            float k = settle.getInterpolation(turn);
            float seen = !res.synced ? PLAIN : reading && !on ? READING : Ui.lerp(from(near, before, i), from(near, current, i), k);
            float blur = !res.synced || reading ? 0f : Ui.lerp(from(blurDp, before, i), from(blurDp, current, i), k);
            blur = Math.round(blur * 2f) / 2f;   // a few steps are enough, and a line at rest is not blurred again
            float size = !res.synced || on ? Ui.lerp(SMALL, 1f, on ? k : 1f) : i == before ? Ui.lerp(1f, SMALL, k) : SMALL;
            int quiet = Ui.alpha(oText, oPale ? 0.6f : 0.45f);
            c.save();
            c.translate(Ui.dpf(24), y);
            c.scale(size, size, 0f, blockHeight(i) / 2f);
            if (on && !interlude(i, pos)) {
                drawFillingLine(c, l, lineProgress(res.lines.get(i), i, pos));
                drawUnder(c, l, rl, tl, Ui.alpha(oText, 0.85f));
            } else {
                int ink = Ui.alpha(res.synced ? quiet : oText, seen);
                if (blur > 0f && c.isHardwareAccelerated() && !Power.saving()) c.drawRenderNode(blurred(i, blur, ink, l, rl, tl));
                else drawPlain(c, l, rl, tl, ink);
            }
            c.restore();
        }

        private void drawPlain(Canvas c, StaticLayout l, StaticLayout rl, StaticLayout tl, int ink) {
            tp.setShader(null);
            tp.setColor(ink);
            l.draw(c);
            drawUnder(c, l, rl, tl, Ui.alpha(ink, 0.85f));
        }

        private void drawUnder(Canvas c, StaticLayout l, StaticLayout rl, StaticLayout tl, int ink) {
            float below = l.getHeight() + transGap;
            for (StaticLayout u : new StaticLayout[]{rl, tl}) {
                if (u == null) continue;
                u.getPaint().setColor(ink);
                c.save();
                c.translate(0f, below);
                u.draw(c);
                c.restore();
                below += u.getHeight() + transGap;
            }
        }

        private android.graphics.RenderNode blurred(int i, float blur, int ink, StaticLayout l, StaticLayout rl, StaticLayout tl) {
            while (blurred.size() <= i) blurred.add(null);
            BlurLine b = blurred.get(i);
            if (b == null) { b = new BlurLine(); blurred.set(i, b); }
            if (b.blur != blur) {
                b.blur = blur;
                float r = Ui.dpf(blur);
                b.node.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(r, r, Shader.TileMode.DECAL));
            }
            if (!b.node.hasDisplayList() || b.ink != ink || b.of != l || b.roman != rl || b.trans != tl) {
                b.ink = ink; b.of = l; b.roman = rl; b.trans = tl;
                int pad = Ui.dp(8), w = laidW + pad * 2, h = (int) Math.ceil(blockHeight(i)) + pad * 2;
                b.node.setPosition(-pad, -pad, w - pad, h - pad);
                android.graphics.RecordingCanvas rc = b.node.beginRecording(w, h);
                try {
                    rc.translate(pad, pad);
                    drawPlain(rc, l, rl, tl, ink);
                } finally { b.node.endRecording(); }
            }
            return b.node;
        }

        private boolean interlude(int i, long pos) {
            if (i + 1 >= res.lines.size()) return false;
            Lyrics.Line l = res.lines.get(i);
            return l.endTime > l.time && pos > l.endTime + 150L && res.lines.get(i + 1).time - l.endTime >= 1800L;
        }

        private float side() { return Ui.dpf(oneui ? 24 : 28); }
        private float lineSp() { return !oneui ? 26 : res.synced ? 34 : 30; }
        private float underSp(float others) { return oneui ? 20 : others; }
        private float top() { return Ui.dpf(oneui ? 30 : 16); }

        private final float transGap = Ui.dpf(4);

        LyricsView(Context c) {
            super(c);
            tp.setTypeface(Ui.heavy);
            tp.setTextSize(Ui.sp(26));
            tp.setColor(0xFFFFFFFF);
            transTp.setTypeface(Ui.medium);
            transTp.setTextSize(Ui.sp(14.5f));
            transTp.setColor(0xB3FFFFFF);
            romanTp.setTypeface(Ui.medium);
            romanTp.setTextSize(Ui.sp(15.5f));
            romanTp.setLetterSpacing(0.01f);
            fade.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
            offset.onUpdate = this::invalidate;
        }

        /** Romanization / translation lines from the two toolbar buttons (null = hidden). */
        void setExtras(LyricsTranslate.OnDemand ro, LyricsTranslate.OnDemand tr, boolean showTrans) {
            exRoman = ro == null ? null : ro.lines;
            exTrans = tr == null ? null : tr.lines;
            exShowTrans = showTrans;
            laidW = -1;
            if (strip != null) strip.reset();
            if (current >= 0 && SystemClock.uptimeMillis() > manualUntil) { ensureLayouts(); glide(); }
            invalidate();
        }

        void set(Lyrics.Result r, String msg) {
            res = r;
            message = msg;
            laidW = -1;
            current = -1;
            manual = 0;
            before = -1;
            if (gliding != null) gliding.cancel();
            glideT = turn = 1f;
            blurred.clear();
            offset.snap(0);
            invalidate();
        }

        private long effectivePos(long rawPos) {
            Player.Track t = Player.track;
            long off = t == null ? 0L : Lyrics.syncOffsetMs(getContext(), t.id);
            return Math.max(0L, rawPos + off);
        }

        private int findLineIndex(long pos) {
            List<Lyrics.Line> lines = res.lines;
            int n = lines.size();
            if (n == 0) return -1;
            long target = pos + 80;
            // Fast path: playback advances sequentially one line at a time
            if (current >= 0 && current < n && lines.get(current).time <= target) {
                if (current + 1 >= n || lines.get(current + 1).time > target) return current;
                if (current + 1 < n && (current + 2 >= n || lines.get(current + 2).time > target)) return current + 1;
            }
            int lo = 0, hi = n - 1, ans = -1;
            while (lo <= hi) {
                int mid = (lo + hi) >>> 1;
                if (lines.get(mid).time <= target) { ans = mid; lo = mid + 1; }
                else hi = mid - 1;
            }
            return ans;
        }

        void setPosition(long rawPos) {
            if (res == null || !res.synced) return;
            long pos = effectivePos(rawPos);
            int idx = findLineIndex(pos);
            if (idx != current) {
                before = current;
                current = idx;
                ensureLayouts();
                if (SystemClock.uptimeMillis() > manualUntil) { takeUpManual(); glide(); }
                invalidate();
            }
            // the filling line and the interlude dots ask for their own frames while they move (see frameDelay)
            else if (SystemClock.uptimeMillis() > frameDue + 60L
                    && (frameDelay(pos) > 0L || current >= 0 && lineProgress(res.lines.get(current), current, pos) != drawnProgress)) invalidate();
        }

        private long frameDue;
        private float drawnProgress;
        /** Looks a little further ahead than one beat, so a word that starts between two beats is seen coming. */
        private static final long AHEAD_MS = 140L;

        /**
         * How soon the next frame shows something new: as long as the fill takes to cross about a pixel, so a slow line
         * is not drawn 60 times a second. 0 = nothing moves until the next word or line.
         */
        private long frameDelay(long pos) {
            if (current < 0 || current >= res.lines.size() || current >= layouts.size()) return 0L;
            Lyrics.Line line = res.lines.get(current);
            if (current + 1 < res.lines.size() && line.endTime > line.time && pos >= line.endTime
                    && res.lines.get(current + 1).time - line.endTime >= 1800L) return Power.next(Power.saving() ? 264L : Power.GLOW);
            StaticLayout l = layouts.get(current);
            float width = 0f;
            for (int r = 0; r < l.getLineCount(); r++) width += l.getLineWidth(r);
            float px = width * (lineProgress(line, current, pos + AHEAD_MS) - lineProgress(line, current, pos));
            if (px <= 0f) return 0L;
            if (px < Ui.dpf(0.7f)) return Power.next(Power.SLOW);
            return Power.saving() ? Power.next(Power.GLOW) : Power.smooth(this);
        }

        /** Computes 0..1 progress along {@code line} at {@code pos}, using word timestamps when available. */
        private float lineProgress(Lyrics.Line line, int idx, long pos) {
            if (line.words != null && !line.words.isEmpty()) {
                int totalChars = 0;
                for (Lyrics.Word w : line.words) totalChars += Math.max(1, w.text.length());
                if (totalChars <= 0) return 1f;
                float filled = 0f;
                for (Lyrics.Word w : line.words) {
                    int len = Math.max(1, w.text.length());
                    if (pos >= w.start + w.duration) {
                        filled += len;
                    } else if (pos > w.start) {
                        filled += len * Ui.clamp((pos - w.start) / (float) Math.max(1L, w.duration), 0f, 1f);
                        break;
                    } else {
                        break;
                    }
                }
                return Ui.clamp(filled / totalChars, 0f, 1f);
            }
            long start = line.time;
            long end = line.endTime > start ? line.endTime
                    : (idx + 1 < res.lines.size() ? res.lines.get(idx + 1).time : start + 4000L);
            return Ui.clamp((pos - start) / (float) Math.max(250L, end - start), 0f, 1f);
        }

        /** Draws the active lyric line filling smoothly left-to-right across all wrapped rows with a soft gradient edge. */
        private void drawFillingLine(Canvas c, StaticLayout l, float progress) {
            // Base unfilled layer
            tp.setShader(null);
            boolean light = pale();
            tp.setColor(oneui ? Ui.alpha(oText, oPale ? 0.6f : 0.45f) : light ? 0x481F1F1F : 0x54FFFFFF);
            l.draw(c);
            if (progress <= 0.001f) return;

            int rows = l.getLineCount();
            float totalW = 0f;
            for (int r = 0; r < rows; r++) totalW += Math.max(1f, l.getLineWidth(r));
            float filledW = totalW * Ui.clamp(progress, 0f, 1f);
            float feather = Ui.dpf(oneui ? 30 : 20);
            int actSolid = oneui ? oText : light ? 0xFF1F1F1F : 0xFFFFFFFF;
            fillRow(rows, l, filledW, 0f, c, actSolid, light, feather);
        }

        private void fillRow(int rows, StaticLayout l, float filledW, float acc, Canvas c, int actSolid, boolean light, float feather) {
            boolean es = Ui.eStyle;
            for (int r = 0; r < rows; r++) {
                float rw = Math.max(1f, l.getLineWidth(r));
                float rTop = l.getLineTop(r);
                float rBot = l.getLineBottom(r);
                float rLeft = l.getLineLeft(r);
                if (filledW >= acc + rw) {
                    c.save();
                    c.clipRect(rLeft - Ui.dpf(4), rTop, rLeft + rw + Ui.dpf(4), rBot);
                    tp.setColor(actSolid);
                    if (es) {
                        int c0 = light ? GFx.deep() : 0xFF9CC2FF;
                        int c1 = light ? GFx.base(GFx.BLUE) : 0xFFFFFFFF;
                        int c2 = light ? 0xFF1F1F1F : 0xFFFFC2DC;
                        if (fillRowGrad == null || fillRowLight != light || fillRowC0 != c0 || fillRowC2 != c2) {
                            fillRowLight = light; fillRowC0 = c0; fillRowC2 = c2;
                            fillRowGrad = new LinearGradient(0f, 0f, 1f, 0f, new int[]{c0, c1, c2}, null, Shader.TileMode.CLAMP);
                        }
                        fillM.setScale(rw + 1f, 1f);
                        fillM.postTranslate(rLeft, 0f);
                        fillRowGrad.setLocalMatrix(fillM);
                        tp.setShader(fillRowGrad);
                    } else {
                        tp.setShader(null);
                    }
                    l.draw(c);
                    tp.setShader(null);
                    c.restore();
                } else if (filledW > acc) {
                    float edge = rLeft + (filledW - acc);
                    c.save();
                    c.clipRect(rLeft - Ui.dpf(4), rTop, rLeft + rw + Ui.dpf(4), rBot);
                    tp.setColor(actSolid);
                    int mid = es ? (light ? GFx.base(GFx.BLUE) : 0xFF8FD8FF) : actSolid;
                    if (featherGrad == null || featherEStyle != es || featherLight != light || featherSolid != actSolid || featherMid != mid) {
                        featherEStyle = es; featherLight = light; featherSolid = actSolid; featherMid = mid;
                        featherGrad = new LinearGradient(0f, 0f, 1f, 0f,
                                new int[]{actSolid, mid, actSolid & 0x00FFFFFF},
                                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
                    }
                    fillM.setScale(Math.max(1f, feather * 1.45f), 1f);
                    fillM.postTranslate(edge - feather, 0f);
                    featherGrad.setLocalMatrix(fillM);
                    tp.setShader(featherGrad);
                    l.draw(c);
                    tp.setShader(null);
                    c.restore();
                    break;
                } else {
                    break;
                }
                acc += rw;
            }
        }

        private void ensureLayouts() {
            int w = getWidth() - Math.round(side() * 2);
            if (w <= 0 || w == laidW || res == null) return;
            laidW = w;
            float k = lyricsScale(getContext());
            tp.setTextSize(Ui.sp(lineSp()) * k);
            tp.setLetterSpacing(oneui ? -0.7f / 34f : 0f);
            transTp.setTextSize(Ui.sp(underSp(14.5f)) * k);
            romanTp.setTextSize(Ui.sp(underSp(15.5f)) * k);
            gap = Ui.dpf(oneui ? 24 : 22);
            blurred.clear();
            int n = res.lines.size();
            layouts.clear();
            transLayouts.clear();
            romanLayouts.clear();
            blockHeights = new float[n];
            blockTops = new float[n];
            float topAcc = 0f;
            for (int i = 0; i < n; i++) {
                Lyrics.Line l = res.lines.get(i);
                String s = l.text.isEmpty() ? "♪" : l.text;
                StaticLayout ml = StaticLayout.Builder.obtain(s, 0, s.length(), tp, w).setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(0, 1.05f).build();
                layouts.add(ml);
                String ro = exRoman != null && i < exRoman.length ? exRoman[i] : null;
                if (ro != null && (ro.trim().isEmpty() || ro.trim().equalsIgnoreCase(l.text.trim()))) ro = null;
                StaticLayout rl = ro == null ? null : StaticLayout.Builder.obtain(ro, 0, ro.length(), romanTp, w).setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(0, 1.05f).build();
                romanLayouts.add(rl);
                String tr = null;
                if (exShowTrans) {
                    if (l.trans != null && !l.trans.isEmpty()) tr = l.trans;
                    else if (exTrans != null && i < exTrans.length) tr = exTrans[i];
                }
                if (tr != null && (tr.trim().isEmpty() || tr.trim().equalsIgnoreCase(l.text.trim()))) tr = null;
                StaticLayout tl = tr == null ? null : StaticLayout.Builder.obtain(tr, 0, tr.length(), transTp, w).setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(0, 1.05f).build();
                transLayouts.add(tl);
                float bh = ml.getHeight();
                if (rl != null) bh += transGap + rl.getHeight();
                if (tl != null) bh += transGap + tl.getHeight();
                blockHeights[i] = bh;
                blockTops[i] = topAcc;
                topAcc += bh + gap;
            }
        }

        private float blockHeight(int i) {
            return i >= 0 && i < blockHeights.length ? blockHeights[i] : 0f;
        }

        /** Scrolled by hand before: G goes on from there, the other styles start from the line before as they did. */
        private void takeUpManual() {
            if (oneui) offset.value += manual;
            manual = 0;
        }

        private float targetOffset() {
            float y = (current > 0 && current < blockTops.length) ? blockTops[current] : 0f;
            return oneui ? y : y - getHeight() * 0.22f;
        }

        @Override protected void onDraw(Canvas c) {
            if (res == null || res.instrumental) {
                tp.setShader(null);
                boolean loading = res == null && message != null && message.equals(getContext().getString(R.string.lyrics_loading_title));
                String head = (res != null && res.instrumental) ? getContext().getString(R.string.lyrics_strip_interlude) : message;
                tp.setTextSize(Ui.sp(20));
                tp.setColor(lyricInk(loading ? 0xDDFFFFFF : 0xAAFFFFFF));
                c.drawText(head, side(), Ui.dpf(54), tp);
                if (loading) {
                    transTp.setTextSize(Ui.sp(14));
                    transTp.setColor(lyricInk(0x77FFFFFF));
                    c.drawText(getContext().getString(R.string.lyrics_loading_sub), side(), Ui.dpf(82), transTp);
                    postInvalidateDelayed(220);
                }
                return;   // ensureLayouts sets the size of the lines again
            }
            ensureLayouts();
            long pos = effectivePos(Player.position());
            if (res.synced) {
                int idx = findLineIndex(pos);
                if (idx != current) {
                    before = current;
                    current = idx;
                    if (SystemClock.uptimeMillis() > manualUntil) { takeUpManual(); glide(); }
                }
            }
            int h = getHeight();
            int sc = c.saveLayer(0, 0, getWidth(), h, null);
            float y = top();
            drawBlocks(y, c, pos);
            if (fadeGrad == null || fadeH != h) {
                fadeH = h;
                fadeGrad = new LinearGradient(0, 0, 0, Math.max(1, h), new int[]{0, 0xFF000000, 0xFF000000, 0},
                        new float[]{0f, 0.08f, 0.85f, 1f}, Shader.TileMode.CLAMP);
            }
            fade.setShader(fadeGrad);
            c.drawRect(0, 0, getWidth(), h, fade);
            c.restoreToCount(sc);
            long again = res.synced && Player.playing && isShown() ? frameDelay(pos) : 0L;
            drawnProgress = current >= 0 ? lineProgress(res.lines.get(current), current, pos) : 0f;
            if (again > 0L) { frameDue = SystemClock.uptimeMillis() + again; postInvalidateDelayed(again); }
        }

        private void drawBlocks(float y, Canvas c, long pos) {
            float limit = getHeight() + gap;
            for (int i = 0; i < layouts.size(); i++) {
                float up = rowOffset(i) + manual;
                y = drawBlock(i, y - up, c, pos) + up;
                if (y - up > limit) break;
            }
        }

        private float drawBlock(int i, float y, Canvas c, long pos) {
            StaticLayout l = layouts.get(i);
            StaticLayout tl = i < transLayouts.size() ? transLayouts.get(i) : null;
            float bh = blockHeight(i);
            if (oneui && y + bh > 0 && y < getHeight()) drawOneBlock(i, y, c, pos);
            else if (y + bh > 0 && y < getHeight()) {
                c.save();
                c.translate(side(), y);
                drawMainText(l, c, i, pos);
                StaticLayout rl = i < romanLayouts.size() ? romanLayouts.get(i) : null;
                float below = l.getHeight();
                if (rl != null) {
                    c.save();
                    c.translate(0, below + transGap);
                    romanTp.setColor(lyricInk(!res.synced ? 0xB3FFFFFF : (i == current ? 0xE0FFFFFF : (i < current ? 0x3DFFFFFF : 0x52FFFFFF))));
                    rl.draw(c);
                    c.restore();
                    below += transGap + rl.getHeight();
                }
                if (tl != null) {
                    c.translate(0, below + transGap);
                    transTp.setColor(lyricInk(!res.synced ? 0x99FFFFFF : (i == current ? 0xCCFFFFFF : (i < current ? 0x36FFFFFF : 0x4AFFFFFF))));
                    tl.draw(c);
                }
                c.restore();
            }
            y += bh + gap;
            // Animated 3-dot instrumental interlude indicator (• • •) between sung line and next line
            drawInterludeDots(i, pos, y, c);
            return y;
        }

        private void drawMainText(StaticLayout l, Canvas c, int i, long pos) {
            if (!res.synced) {
                tp.setShader(null);
                tp.setColor(lyricInk(0xE6FFFFFF));
                l.draw(c);
            } else if (i == current) {
                Lyrics.Line curLine = res.lines.get(i);
                boolean inInterlude = (i + 1 < res.lines.size())
                        && curLine.endTime > curLine.time
                        && pos > curLine.endTime + 150L
                        && (res.lines.get(i + 1).time - curLine.endTime) >= 1800L;
                if (inInterlude) {
                    // Vocal line already finished on tempo; settle to soft past tint while showing interlude dots below!
                    tp.setShader(null);
                    tp.setColor(lyricInk(0x78FFFFFF));
                    l.draw(c);
                } else {
                    c.scale(1.03f, 1.03f, 0f, l.getHeight() * 0.5f);
                    drawFillingLine(c, l, lineProgress(curLine, i, pos));
                }
            } else {
                tp.setShader(null);
                tp.setColor(lyricInk(i < current ? 0x45FFFFFF : 0x5CFFFFFF));
                l.draw(c);
            }
        }

        private void drawInterludeDots(int i, long pos, float y, Canvas c) {
            if (res.synced && i == current && i + 1 < res.lines.size()) {
                Lyrics.Line curLine = res.lines.get(i);
                long nextTime = res.lines.get(i + 1).time;
                long gapLen = nextTime - curLine.endTime;
                if (curLine.endTime > curLine.time && pos >= curLine.endTime && pos < nextTime && gapLen >= 1800L) {
                    float interP = Ui.clamp((pos - curLine.endTime) / (float) gapLen, 0f, 1f);
                    float dotY = y - gap * 0.45f;
                    double tSec = Power.motionMs() / 1000.0;
                    tp.setShader(null);
                    for (int d = 0; d < 3; d++) {
                        float seg = Ui.clamp((interP * 3f) - d, 0f, 1f);
                        float breathe = 0.85f + 0.15f * (float) Math.sin(tSec * 3.2 - d * 0.9);
                        float rad = Ui.dpf(3.6f + 1.6f * seg) * breathe;
                        int alpha = Math.round(Ui.lerp(72f, 240f, seg));
                        tp.setColor(lyricInk((alpha << 24) | 0xFFFFFF));
                        c.drawCircle(side() + Ui.dpf(6 + d * 15), dotY, rad, tp);
                    }
                }
            }
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    lastY = startY = e.getY();
                    dragAcc = 0f;
                    held = false;
                    if (res != null) postDelayed(hold, android.view.ViewConfiguration.getLongPressTimeout());
                    lyricActivity();
                    getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    if (held) return true;
                    if (Math.abs(e.getY() - startY) >= Ui.dpf(8)) removeCallbacks(hold);
                    float d = lastY - e.getY();
                    manual += d;
                    lastY = e.getY();
                    if (oneui && glideT < 1f) { if (gliding != null) gliding.cancel(); glideT = turn = 1f; }
                    manualUntil = SystemClock.uptimeMillis() + (oneui ? 5000 : 3000);
                    lyricActivity();
                    // reading on (finger up) hands the screen to the lyrics; scrolling back (finger down) brings the player back
                    dragAcc = (dragAcc > 0) == (d > 0) ? dragAcc + d : d;
                    if (dragAcc > Ui.dpf(26)) setImmersive(true);
                    else if (dragAcc < -Ui.dpf(26)) setImmersive(false);
                    invalidate();
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    removeCallbacks(hold);
                    if (!held && Math.abs(e.getY() - startY) < Ui.dpf(8)) onTap(e.getY());
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    removeCallbacks(hold);
                    return true;
            }
            return true;
        }

        /** Holding a line opens the picture to share, with that line chosen. */
        private boolean held;
        private final Runnable hold = () -> {
            int i = lineAt(startY);
            if (i < 0) return;
            held = true;
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            LyricsCard.open(getContext(), Player.track, i);
        };

        private int lineAt(float touchY) {
            float y = -offset.value - manual + top();
            for (int i = 0; i < layouts.size(); i++) {
                float h = blockHeight(i);
                if (touchY >= y && touchY <= y + h) return i;
                y += h + gap;
            }
            return -1;
        }

        /** A tap jumps to the tapped line; without lyrics it opens the editor. */
        private void onTap(float tapY) {
            if (res == null) {
                showLocalLyricsEditor(Player.track, true);
            } else if (res.synced) {
                int i = lineAt(tapY);
                if (i < 0) return;
                manualUntil = 0;
                Player.seek(res.lines.get(i).time);
            }
        }
    }

    static String ellipsize(String s, TextPaint p, float w) { return TextUtils.ellipsize(s, p, w, TextUtils.TruncateAt.END).toString(); }
}
