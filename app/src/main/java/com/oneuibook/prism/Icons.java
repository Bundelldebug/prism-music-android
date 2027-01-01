package com.oneuibook.prism;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.CornerPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/** Hand-written 24x24 vector icons (no third-party assets). */
final class Icons {
    private Icons() {}

    static final int HOME = 1, EXPLORE = 2, LIBRARY = 3, SETTINGS = 4, SEARCH = 5, QUEUE = 6, PROFILE = 7,
            PLAY = 8, PAUSE = 9, NEXT = 10, PREV = 11, STAR = 12, STAR_FILL = 13, MORE = 14, LYRICS = 15,
            SHUFFLE = 16, LIST = 17, CHEVRON = 18, BACK = 19, CHECK = 20, REPEAT = 21, DEVICE = 22, NOTE = 23,
            CLOCK = 24, HEART = 25, HEART_FILL = 26, GLOBE = 27, APPEARANCE = 28, CONTENT = 29, WAVE = 30,
            DOWNLOAD = 31, STORAGE = 32, INFO = 33, LOGOUT = 34, ALBUM = 35, ARTIST = 36, CLOSE = 37,
            REPEAT_ONE = 38, PLAY_SMALL = 39, HEADPHONES = 40, KEY = 41, LINK = 42, CHEVRON_UP = 43, INFINITY = 44, DRAG = 45, SIDEBAR = 46, VOLUME = 47, VOLUME_LOW = 48, OUTPUT = 49, AOD = 50,
            BUDS = 51, EARBUDS = 52, DAC = 53, BUDS4 = 54, BUDS_ON = 55, BUDS2 = 56, BUDS_LIVE = 57,
            VIDEO = 58, RECAP = 59, YTM = 60, SLIDERS = 61, PLAYLIST_GO = 62, SPOTIFY = 63, PRISM = 64,
            AIRPODS_CLASSIC = 65, AIRPODS_GEN3 = 66, AIRPODS_PRO = 67, AIRPODS_MAX = 68,
            BEATS_OVER = 69, BEATS_FIT = 70, BEATS_STUDIO_BUDS = 71, BEATS_POWERBEATS = 72,
            SONY_WH_XM5 = 73, SONY_WH_XM4 = 74, SONY_WF = 75, SONY_LINKBUDS = 76,
            JBL_TOUR_PRO = 77, JBL_TOUR_ONE = 78,
            AKG_N_BUDS = 79, AKG_N_OVER = 80,
            BO_OVER = 81, BO_EX = 82, BO_EQ = 83,
            BW_PX = 84, BW_PI = 85,
            ONEPLUS_BUDS_PRO = 86, ONEPLUS_NORD_BUDS = 87,
            OPPO_ENCO_X = 88, OPPO_ENCO_AIR = 89,
            VIVO_TWS = 90,
            HUAWEI_FREEBUDS_PRO = 91, HUAWEI_FREEBUDS_DROP = 92, HUAWEI_FREECLIP = 93, HUAWEI_STUDIO = 94,
            SONY_WH_XM6 = 95, SONY_WF_XM6 = 96, SONY_LINKBUDS_FIT = 97,
            HUAWEI_FREEBUDS_I = 98, HUAWEI_FREEARC = 99,
            NOTHING_EAR = 100, NOTHING_EAR_OPEN = 101, NOTHING_HEADPHONE = 102,
            BOSE_QC_OVER = 103, BOSE_QC_EARBUDS = 104,
            SENNHEISER_MOMENTUM = 105, SENNHEISER_MTW4 = 106,
            PIXEL_BUDS = 107, MARSHALL_OVER = 108,
            EARPHONES = 109, SPEAKERS = 110, DISPLAY_AUDIO = 111,
            CREATIVE_PEBBLE = 112, CREATIVE_PEBBLE_RGB = 113, CREATIVE_PEBBLE_NOVA = 114,
            EDIFIER_CLASSIC = 115, EDIFIER_ANGLED = 116, EDIFIER_MONITOR = 117, EDIFIER_G2000 = 118,
            FIIO_K11 = 119, FIIO_K7 = 120, IFI_ZEN_DAC = 121, TOPPING_DX3 = 122,
            OVERRIDE = 123,
            DEVICE_PHONE = 124, DEVICE_FOLDABLE = 125, DEVICE_TABLET = 126, DEVICE_PC = 127, DEVICE_WATCH = 128,
            TIDAL = 129,
            // B1A1
            TRANSLATE = 130, ROMANIZE = 131, SHARE = 132, DISLIKE = 133, SPARKLE = 134, RADIO = 135,
            PLAY_NEXT = 136, ADD_QUEUE = 137, TRASH = 138, MIC = 139, SLEEP = 140, AUTOMIX = 141, PLAYLIST_ADD = 142,
            ALBUM_STACK = 143, VIDEO_CAM = 144,
            // B1A2
            CAST = 145,
            // B1A9
            PLUS = 146, SORT = 147, MORE_VERT = 148,
            // B1B3
            DEVICE_TV = 149,
            // B1C2
            LYRIC_SOURCE = 150, LABS = 151;

    private static final Paint P = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final CornerPathEffect ROUND2 = new CornerPathEffect(2.2f);
    private static final CornerPathEffect ROUND1 = new CornerPathEffect(1.2f);
    private static final Path T = new Path(), T2 = new Path();
    private static final RectF R = new RectF();

    static void draw(Canvas c, int id, float cx, float cy, float size, int color) {
        if (Ui.one() && drawOne(c, id, cx, cy, size, color)) return;
        c.save();
        c.translate(cx - size / 2f, cy - size / 2f);
        c.scale(size / 24f, size / 24f);
        P.reset();
        P.setAntiAlias(true);
        P.setColor(color);
        P.setStrokeCap(Paint.Cap.ROUND);
        P.setStrokeJoin(Paint.Join.ROUND);
        render(c, id);
        c.restore();
    }

    /** The G style has its own shapes for what its player and lists show. */
    private static boolean drawOne(Canvas c, int id, float cx, float cy, float size, int color) {
        switch (id) {
            case NEXT: case PREV: OneGlyph.skip(c, cx, cy, size, 0f, id == PREV, color); return true;
            case LIST: OneGlyph.queue(c, cx, cy, size, color); return true;
            case LYRICS: OneGlyph.lyrics(c, cx, cy, size, color); return true;
            case OUTPUT: OneGlyph.output(c, cx, cy, size, color); return true;
            case SHUFFLE: OneGlyph.shuffle(c, cx, cy, size, 1f, color); return true;
            case REPEAT: OneGlyph.repeat(c, cx, cy, size, OneGlyph.ALL, OneGlyph.ALL, 1f, color); return true;
            case REPEAT_ONE: OneGlyph.repeat(c, cx, cy, size, OneGlyph.THIS, OneGlyph.THIS, 1f, color); return true;
            case SORT: OneGlyph.sort(c, cx, cy, size, color); return true;
            default: return false;
        }
    }

    private static void stroke(float w) { P.setStyle(Paint.Style.STROKE); P.setStrokeWidth(w); P.setPathEffect(null); }
    private static void fill() { P.setStyle(Paint.Style.FILL); P.setPathEffect(null); }

    private static void render(Canvas c, int id) {
        T.reset();
        if (renderGroup1(c, id)
                || renderGroup2(c, id)
                || renderGroup3(c, id)
                || renderGroup4(c, id)
                || renderGroup5(c, id)) return;
    }

    /** Icons VOLUME to INFO; false when the id is not one of them. */
    private static boolean renderGroup1(Canvas c, int id) {
        switch (id) {
            case VOLUME: case VOLUME_LOW: drawVolume(c, id); return true;
            case OUTPUT: drawOutput(c); return true;
            case AOD: drawAod(c); return true;
            case SIDEBAR: drawSidebar(c); return true;
            case HOME: drawHome(c); return true;
            case EXPLORE: drawExplore(c); return true;
            case LIBRARY: drawLibrary(c); return true;
            case SETTINGS: drawSettings(c); return true;
            case SEARCH: drawSearch(c); return true;
            case QUEUE: drawQueue(c); return true;
            case PROFILE: drawProfile(c); return true;
            case PLAY: case PLAY_SMALL: drawPlay(c); return true;
            case PAUSE: drawPause(c); return true;
            case NEXT: case PREV: drawNext(c, id); return true;
            case STAR: case STAR_FILL: drawStar(c, id); return true;
            case MORE: drawMore(c); return true;
            case LYRICS: drawLyrics(c); return true;
            case SHUFFLE: drawShuffle(c); return true;
            case LIST: drawList(c); return true;
            case CHEVRON: drawChevron(c); return true;
            case BACK: drawBack(c); return true;
            case CHECK: drawCheck(c); return true;
            case REPEAT: case REPEAT_ONE: drawRepeat(c, id); return true;
            case DEVICE: drawDevice(c); return true;
            case NOTE: drawNote(c); return true;
            case CLOCK: drawClock(c); return true;
            case HEART: case HEART_FILL: drawHeart(c, id); return true;
            case GLOBE: drawGlobe(c); return true;
            case APPEARANCE: drawAppearance(c); return true;
            case CONTENT: drawContent(c); return true;
            case WAVE: drawWave(c); return true;
            case DOWNLOAD: drawDownload(c); return true;
            case STORAGE: drawStorage(c); return true;
            case INFO: drawInfo(c); return true;
            default: return false;
        }
    }

    /** Icons LOGOUT to RECAP; false when the id is not one of them. */
    private static boolean renderGroup2(Canvas c, int id) {
        switch (id) {
            case LOGOUT: drawLogout(c); return true;
            case ALBUM: drawAlbum(c); return true;
            case ARTIST: drawArtist(c); return true;
            case CLOSE: drawClose(c); return true;
            case HEADPHONES: drawHeadphones(c); return true;
            case KEY: drawKey(c); return true;
            case LINK: drawLink(c); return true;
            case CHEVRON_UP: drawChevronUp(c); return true;
            case INFINITY: drawInfinity(c); return true;
            case DRAG: drawDrag(c); return true;
            case BUDS: drawBuds(c); return true;
            case BUDS4: drawBuds4(c); return true;
            case BUDS_ON: drawBudsOn(c); return true;
            case BUDS2: drawBuds2(c); return true;
            case BUDS_LIVE: drawBudsLive(c); return true;
            case EARBUDS: drawEarbuds(c); return true;
            case DAC: drawDac(c); return true;
            case EARPHONES: drawEarphones(c); return true;
            case SPEAKERS: drawSpeakers(c); return true;
            case DISPLAY_AUDIO: drawDisplayAudio(c); return true;
            case CREATIVE_PEBBLE: drawCreativePebble(c); return true;
            case CREATIVE_PEBBLE_RGB: drawCreativePebbleRgb(c); return true;
            case CREATIVE_PEBBLE_NOVA: drawCreativePebbleNova(c); return true;
            case EDIFIER_CLASSIC: drawEdifierClassic(c); return true;
            case EDIFIER_ANGLED: drawEdifierAngled(c); return true;
            case EDIFIER_MONITOR: drawEdifierMonitor(c); return true;
            case EDIFIER_G2000: drawEdifierG2000(c); return true;
            case FIIO_K11: drawFiioK11(c); return true;
            case FIIO_K7: drawFiioK7(c); return true;
            case IFI_ZEN_DAC: drawIfiZenDac(c); return true;
            case TOPPING_DX3: drawToppingDx3(c); return true;
            case OVERRIDE: drawOverride(c); return true;
            case VIDEO: drawVideo(c); return true;
            case RECAP: drawRecap(c); return true;
            default: return false;
        }
    }

    /** Icons YTM to HUAWEI_FREEBUDS_I; false when the id is not one of them. */
    private static boolean renderGroup3(Canvas c, int id) {
        switch (id) {
            case YTM: drawYtm(c); return true;
            case SLIDERS: drawSliders(c); return true;
            case PLAYLIST_GO: drawPlaylistGo(c); return true;
            case SPOTIFY: drawSpotify(c); return true;
            case TIDAL: drawTidal(c); return true;
            case PRISM: drawPrism(c); return true;
            case AIRPODS_MAX: drawAirpodsMax(c); return true;
            case BEATS_OVER: drawBeatsOver(c); return true;
            case BEATS_FIT: drawBeatsFit(c); return true;
            case BEATS_STUDIO_BUDS: drawBeatsStudioBuds(c); return true;
            case BEATS_POWERBEATS: drawBeatsPowerbeats(c); return true;
            case SONY_WH_XM5: drawSonyWhXm5(c); return true;
            case SONY_WH_XM6: drawSonyWhXm6(c); return true;
            case SONY_WH_XM4: drawSonyWhXm4(c); return true;
            case SONY_WF: drawSonyWf(c); return true;
            case SONY_WF_XM6: drawSonyWfXm6(c); return true;
            case SONY_LINKBUDS: drawSonyLinkbuds(c); return true;
            case SONY_LINKBUDS_FIT: drawSonyLinkbudsFit(c); return true;
            case JBL_TOUR_PRO: drawJblTourPro(c); return true;
            case JBL_TOUR_ONE: drawJblTourOne(c); return true;
            case AKG_N_BUDS: drawAkgNBuds(c); return true;
            case AKG_N_OVER: drawAkgNOver(c); return true;
            case BO_OVER: drawBoOver(c); return true;
            case BO_EX: drawBoEx(c); return true;
            case BO_EQ: drawBoEq(c); return true;
            case BW_PX: drawBwPx(c); return true;
            case BW_PI: drawBwPi(c); return true;
            case ONEPLUS_BUDS_PRO: drawOneplusBudsPro(c); return true;
            case ONEPLUS_NORD_BUDS: drawOneplusNordBuds(c); return true;
            case OPPO_ENCO_X: drawOppoEncoX(c); return true;
            case OPPO_ENCO_AIR: drawOppoEncoAir(c); return true;
            case VIVO_TWS: drawVivoTws(c); return true;
            case HUAWEI_FREEBUDS_PRO: drawHuaweiFreebudsPro(c); return true;
            case HUAWEI_FREEBUDS_I: drawHuaweiFreebudsI(c); return true;
            default: return false;
        }
    }

    /** Icons HUAWEI_FREEBUDS_DROP to MORE_VERT; false when the id is not one of them. */
    private static boolean renderGroup4(Canvas c, int id) {
        switch (id) {
            case HUAWEI_FREEBUDS_DROP: drawHuaweiFreebudsDrop(c); return true;
            case HUAWEI_FREECLIP: drawHuaweiFreeclip(c); return true;
            case HUAWEI_FREEARC: drawHuaweiFreearc(c); return true;
            case HUAWEI_STUDIO: drawHuaweiStudio(c); return true;
            case NOTHING_EAR: drawNothingEar(c); return true;
            case NOTHING_EAR_OPEN: drawNothingEarOpen(c); return true;
            case NOTHING_HEADPHONE: drawNothingHeadphone(c); return true;
            case BOSE_QC_OVER: drawBoseQcOver(c); return true;
            case BOSE_QC_EARBUDS: drawBoseQcEarbuds(c); return true;
            case SENNHEISER_MOMENTUM: drawSennheiserMomentum(c); return true;
            case SENNHEISER_MTW4: drawSennheiserMtw4(c); return true;
            case PIXEL_BUDS: drawPixelBuds(c); return true;
            case MARSHALL_OVER: drawMarshallOver(c); return true;
            case DEVICE_PHONE: drawDevicePhone(c); return true;
            case DEVICE_FOLDABLE: drawDeviceFoldable(c); return true;
            case DEVICE_TABLET: drawDeviceTablet(c); return true;
            case DEVICE_PC: drawDevicePc(c); return true;
            case DEVICE_TV: drawDeviceTv(c); return true;
            case CAST: drawCast(c); return true;
            case DEVICE_WATCH: drawDeviceWatch(c); return true;
            case AIRPODS_CLASSIC: case AIRPODS_GEN3: case AIRPODS_PRO: drawAirpodsClassic(c); return true;
            case TRANSLATE: drawTranslate(c); return true;
            case ROMANIZE: drawRomanize(c); return true;
            case SHARE: drawShare(c); return true;
            case DISLIKE: drawDislike(c); return true;
            case SPARKLE: drawSparkle(c); return true;
            case RADIO: drawRadio(c); return true;
            case PLAY_NEXT: case ADD_QUEUE: drawPlayNext(c, id); return true;
            case TRASH: drawTrash(c); return true;
            case MIC: drawMic(c); return true;
            case SLEEP: drawSleep(c); return true;
            case AUTOMIX: drawAutomix(c); return true;
            case PLUS: drawPlus(c); return true;
            case SORT: drawSort(c); return true;
            case MORE_VERT: drawMoreVert(c); return true;
            case LYRIC_SOURCE: drawLyricSource(c); return true;
            case LABS: drawLabs(c); return true;
            default: return false;
        }
    }

    /** Icons PLAYLIST_ADD to VIDEO_CAM; false when the id is not one of them. */
    private static boolean renderGroup5(Canvas c, int id) {
        switch (id) {
            case PLAYLIST_ADD: drawPlaylistAdd(c); return true;
            case ALBUM_STACK: drawAlbumStack(c); return true;
            case VIDEO_CAM: drawVideoCam(c); return true;
            default: return false;
        }
    }

    private static void drawVolume(Canvas c, int id) {
        Path p = T;
        // speaker cone, plus sound waves for the loud end
        fill();
        P.setPathEffect(ROUND1);
        p.moveTo(3f, 9f); p.lineTo(7f, 9f); p.lineTo(12f, 4.5f); p.lineTo(12f, 19.5f); p.lineTo(7f, 15f); p.lineTo(3f, 15f); p.close();
        c.drawPath(p, P);
        stroke(1.9f);
        R.set(10.5f, 8.5f, 17.5f, 15.5f);
        c.drawArc(R, -50, 100, false, P);
        if (id == VOLUME) { R.set(10f, 5f, 21.5f, 19f); c.drawArc(R, -52, 104, false, P); }
    }

    private static void drawOutput(Canvas c) {
        Path p = T;
        // output device: speaker box with a play triangle cut into a ring (media output)
        stroke(1.9f);
        c.drawCircle(12f, 12f, 8.6f, P);
        fill();
        p.moveTo(10f, 8.2f); p.lineTo(16f, 12f); p.lineTo(10f, 15.8f); p.close();
        c.drawPath(p, P);
    }

    private static void drawAod(Canvas c) {
        Path p = T;
        // crescent moon + small sparkle (Always-On Display mode)
        stroke(1.8f);
        p.moveTo(18.6f, 14.8f);
        p.cubicTo(16.9f, 18.2f, 12.8f, 20.1f, 8.8f, 18.8f);
        p.cubicTo(4.7f, 17.5f, 2.7f, 13.0f, 4.1f, 8.8f);
        p.cubicTo(5.1f, 5.7f, 7.8f, 3.8f, 10.9f, 3.6f);
        p.cubicTo(9.2f, 6.2f, 9.3f, 9.8f, 11.5f, 12.2f);
        p.cubicTo(13.5f, 14.3f, 16.3f, 15.1f, 18.6f, 14.8f);
        p.close();
        c.drawPath(p, P);
        fill();
        c.drawCircle(18.2f, 6.4f, 1.3f, P);
    }

    private static void drawSidebar(Canvas c) {
        // window with a left pane (sidebar toggle)
        stroke(1.9f);
        R.set(2.8f, 4.6f, 21.2f, 19.4f);
        c.drawRoundRect(R, 3.6f, 3.6f, P);
        c.drawLine(9.2f, 5f, 9.2f, 19f, P);
    }

    private static void drawHome(Canvas c) {
        Path p = T;
        fill();
        P.setPathEffect(ROUND1);
        p.moveTo(12f, 2.6f); p.lineTo(22.4f, 11.6f); p.lineTo(19.6f, 11.6f); p.lineTo(19.6f, 21f);
        p.lineTo(14.4f, 21f); p.lineTo(14.4f, 15.2f); p.lineTo(9.6f, 15.2f); p.lineTo(9.6f, 21f);
        p.lineTo(4.4f, 21f); p.lineTo(4.4f, 11.6f); p.lineTo(1.6f, 11.6f); p.close();
        c.drawPath(p, P);
    }

    private static void drawExplore(Canvas c) {
        Path p = T;
        fill();
        p.setFillType(Path.FillType.EVEN_ODD);
        p.addCircle(12, 12, 10f, Path.Direction.CW);
        p.moveTo(16.6f, 7.4f); p.lineTo(13.9f, 13.9f); p.lineTo(7.4f, 16.6f); p.lineTo(10.1f, 10.1f); p.close();
        c.drawPath(p, P);
        p.setFillType(Path.FillType.WINDING);
    }

    private static void drawLibrary(Canvas c) {
        Path p = T;
        fill();
        R.set(4.5f, 8f, 19.5f, 21.5f);
        p.addRoundRect(R, 2.6f, 2.6f, Path.Direction.CW);
        T2.reset();
        T2.addCircle(10.4f, 17.2f, 2.1f, Path.Direction.CW);
        R.set(11.3f, 10.6f, 12.9f, 17.2f); T2.addRect(R, Path.Direction.CW);
        R.set(11.3f, 10.6f, 15.6f, 12.4f); T2.addRect(R, Path.Direction.CW);
        Path note = new Path(T2);
        note.op(new Path(), Path.Op.UNION);
        p.op(note, Path.Op.DIFFERENCE);
        c.drawPath(p, P);
        R.set(6.5f, 5f, 17.5f, 6.5f); c.drawRoundRect(R, .75f, .75f, P);
        R.set(8.5f, 2.2f, 15.5f, 3.7f); c.drawRoundRect(R, .75f, .75f, P);
    }

    private static void drawSettings(Canvas c) {
        Path p = T;
        stroke(1.8f);
        int teeth = 12;
        for (int i = 0; i < teeth * 2; i++) {
            double a = Math.PI * 2 * i / (teeth * 2) - Math.PI / 2;
            float r = (i % 2 == 0) ? 10.2f : 8.6f;
            double a1 = a - Math.PI / (teeth * 2) * 0.55, a2 = a + Math.PI / (teeth * 2) * 0.55;
            float x1 = 12 + (float) Math.cos(a1) * r, y1 = 12 + (float) Math.sin(a1) * r;
            float x2 = 12 + (float) Math.cos(a2) * r, y2 = 12 + (float) Math.sin(a2) * r;
            if (i == 0) p.moveTo(x1, y1); else p.lineTo(x1, y1);
            p.lineTo(x2, y2);
        }
        p.close();
        c.drawPath(p, P);
        for (int i = 0; i < 3; i++) {
            double a = -Math.PI / 2 + i * Math.PI * 2 / 3 + Math.PI / 3;
            c.drawLine(12, 12, 12 + (float) Math.cos(a) * 8.2f, 12 + (float) Math.sin(a) * 8.2f, P);
        }
    }

    private static void drawSearch(Canvas c) {
        stroke(2.5f);
        c.drawCircle(10.4f, 10.4f, 6.6f, P);
        P.setStrokeWidth(3f);
        c.drawLine(15.4f, 15.4f, 20.6f, 20.6f, P);
    }

    private static void drawQueue(Canvas c) {
        stroke(2.1f);
        c.drawLine(3f, 6f, 11.5f, 6f, P);
        c.drawLine(3f, 10.6f, 11.5f, 10.6f, P);
        c.drawLine(3f, 15.2f, 8.5f, 15.2f, P);
        P.setStrokeWidth(2.3f);
        c.drawLine(16.4f, 3.8f, 16.4f, 17.2f, P);
        c.drawLine(16.4f, 3.8f, 20.6f, 5.4f, P);
        fill();
        c.drawCircle(13.9f, 17.6f, 2.8f, P);
    }

    private static void drawProfile(Canvas c) {
        Path p = T;
        stroke(2f);
        c.drawCircle(12, 12, 9.8f, P);
        fill();
        c.drawCircle(12, 9.6f, 3.6f, P);
        R.set(5.2f, 14.6f, 18.8f, 25f);
        p.addOval(R, Path.Direction.CW);
        T2.reset();
        T2.addCircle(12, 12, 8.6f, Path.Direction.CW);
        p.op(T2, Path.Op.INTERSECT);
        c.drawPath(p, P);
    }

    private static void drawPlay(Canvas c) {
        Path p = T;
        fill();
        P.setPathEffect(ROUND2);
        p.moveTo(6.5f, 3.8f); p.lineTo(20.4f, 12f); p.lineTo(6.5f, 20.2f); p.close();
        c.drawPath(p, P);
    }

    private static void drawPause(Canvas c) {
        fill();
        R.set(5.6f, 4f, 9.9f, 20f); c.drawRoundRect(R, 1.3f, 1.3f, P);
        R.set(14.1f, 4f, 18.4f, 20f); c.drawRoundRect(R, 1.3f, 1.3f, P);
    }

    private static void drawNext(Canvas c, int id) {
        Path p = T;
        fill();
        if (id == PREV) { c.scale(-1, 1, 12, 12); }
        P.setPathEffect(ROUND1);
        p.moveTo(2.2f, 5.6f); p.lineTo(12f, 12f); p.lineTo(2.2f, 18.4f); p.close();
        p.moveTo(11.8f, 5.6f); p.lineTo(21.6f, 12f); p.lineTo(11.8f, 18.4f); p.close();
        c.drawPath(p, P);
    }

    private static void drawStar(Canvas c, int id) {
        Path p = T;
        if (id == STAR) stroke(1.7f); else fill();
        if (id == STAR_FILL) P.setPathEffect(ROUND1);
        for (int i = 0; i < 10; i++) {
            double a = -Math.PI / 2 + i * Math.PI / 5;
            float r = i % 2 == 0 ? 9.6f : 4.1f;
            float x = 12 + (float) Math.cos(a) * r, y = 12.6f + (float) Math.sin(a) * r;
            if (i == 0) p.moveTo(x, y); else p.lineTo(x, y);
        }
        p.close();
        c.drawPath(p, P);
    }

    private static void drawMore(Canvas c) {
        fill();
        c.drawCircle(4.6f, 12, 1.9f, P);
        c.drawCircle(12, 12, 1.9f, P);
        c.drawCircle(19.4f, 12, 1.9f, P);
    }

    private static void drawLyrics(Canvas c) {
        Path p = T;
        stroke(1.7f);
        R.set(3f, 3.6f, 21f, 17f);
        p.addRoundRect(R, 4.5f, 4.5f, Path.Direction.CW);
        c.drawPath(p, P);
        fill();
        p.reset();
        p.moveTo(7.6f, 16.2f); p.lineTo(7.2f, 21f); p.lineTo(12.4f, 16.2f); p.close();
        c.drawPath(p, P);
        c.drawCircle(9.2f, 10.1f, 1.6f, P);
        c.drawCircle(14.8f, 10.1f, 1.6f, P);
        stroke(1.3f);
        c.drawLine(10.6f, 10.1f, 9.6f, 13f, P);
        c.drawLine(16.2f, 10.1f, 15.2f, 13f, P);
    }

    private static void drawShuffle(Canvas c) {
        Path p = T;
        stroke(1.8f);
        p.moveTo(3f, 17f); p.lineTo(6.5f, 17f); p.cubicTo(11f, 17f, 12.5f, 7f, 17f, 7f); p.lineTo(20.5f, 7f);
        p.moveTo(3f, 7f); p.lineTo(6.5f, 7f); p.cubicTo(8.6f, 7f, 9.9f, 9.2f, 10.9f, 11.2f);
        p.moveTo(13.1f, 12.8f); p.cubicTo(14.1f, 14.8f, 15.4f, 17f, 17f, 17f); p.lineTo(20.5f, 17f);
        c.drawPath(p, P);
        p.reset();
        p.moveTo(18f, 4.4f); p.lineTo(20.8f, 7f); p.lineTo(18f, 9.6f);
        p.moveTo(18f, 14.4f); p.lineTo(20.8f, 17f); p.lineTo(18f, 19.6f);
        c.drawPath(p, P);
    }

    private static void drawList(Canvas c) {
        fill();
        c.drawCircle(4.4f, 6f, 1.4f, P); c.drawCircle(4.4f, 12f, 1.4f, P); c.drawCircle(4.4f, 18f, 1.4f, P);
        stroke(1.8f);
        c.drawLine(8.6f, 6f, 20.6f, 6f, P); c.drawLine(8.6f, 12f, 20.6f, 12f, P); c.drawLine(8.6f, 18f, 20.6f, 18f, P);
    }

    private static void drawChevron(Canvas c) {
        Path p = T;
        stroke(2f);
        p.moveTo(9.2f, 5f); p.lineTo(16f, 12f); p.lineTo(9.2f, 19f);
        c.drawPath(p, P);
    }

    private static void drawBack(Canvas c) {
        Path p = T;
        stroke(2.4f);
        p.moveTo(15.2f, 4.6f); p.lineTo(7.8f, 12f); p.lineTo(15.2f, 19.4f);
        c.drawPath(p, P);
    }

    private static void drawCheck(Canvas c) {
        Path p = T;
        stroke(2.2f);
        p.moveTo(4.4f, 12.6f); p.lineTo(9.4f, 17.6f); p.lineTo(19.6f, 6.6f);
        c.drawPath(p, P);
    }

    private static void drawRepeat(Canvas c, int id) {
        Path p = T;
        stroke(1.8f);
        p.moveTo(4f, 12.5f); p.lineTo(4f, 10f); p.cubicTo(4f, 8.3f, 5.3f, 7f, 7f, 7f); p.lineTo(19.5f, 7f);
        p.moveTo(17f, 4.5f); p.lineTo(19.5f, 7f); p.lineTo(17f, 9.5f);
        p.moveTo(20f, 11.5f); p.lineTo(20f, 14f); p.cubicTo(20f, 15.7f, 18.7f, 17f, 17f, 17f); p.lineTo(4.5f, 17f);
        p.moveTo(7f, 14.5f); p.lineTo(4.5f, 17f); p.lineTo(7f, 19.5f);
        c.drawPath(p, P);
        if (id == REPEAT_ONE) {
            fill();
            P.setTextSize(7.5f);
            P.setTextAlign(Paint.Align.CENTER);
            P.setFakeBoldText(true);
            c.drawText("1", 12f, 14.6f, P);
        }
    }

    private static void drawDevice(Canvas c) {
        stroke(1.8f);
        R.set(5.5f, 2.5f, 18.5f, 21.5f);
        c.drawRoundRect(R, 2.8f, 2.8f, P);
        c.drawCircle(12f, 14.6f, 3.4f, P);
        fill();
        c.drawCircle(12f, 6.8f, 1.3f, P);
    }

    private static void drawNote(Canvas c) {
        stroke(2.6f);
        c.drawLine(14.6f, 3.6f, 14.6f, 16.4f, P);
        c.drawLine(14.6f, 3.6f, 19.4f, 5.6f, P);
        fill();
        c.drawCircle(11.4f, 16.8f, 3.4f, P);
    }

    private static void drawClock(Canvas c) {
        Path p = T;
        stroke(1.8f);
        c.drawCircle(12, 12, 9.2f, P);
        p.moveTo(12f, 6.8f); p.lineTo(12f, 12f); p.lineTo(15.6f, 14.2f);
        c.drawPath(p, P);
    }

    private static void drawHeart(Canvas c, int id) {
        Path p = T;
        if (id == HEART) stroke(1.8f); else fill();
        p.moveTo(12f, 20.4f);
        p.cubicTo(5f, 15.6f, 2.4f, 12.2f, 2.4f, 8.6f);
        p.cubicTo(2.4f, 5.6f, 4.8f, 3.6f, 7.4f, 3.6f);
        p.cubicTo(9.4f, 3.6f, 11f, 4.8f, 12f, 6.6f);
        p.cubicTo(13f, 4.8f, 14.6f, 3.6f, 16.6f, 3.6f);
        p.cubicTo(19.2f, 3.6f, 21.6f, 5.6f, 21.6f, 8.6f);
        p.cubicTo(21.6f, 12.2f, 19f, 15.6f, 12f, 20.4f);
        p.close();
        c.drawPath(p, P);
    }

    private static void drawGlobe(Canvas c) {
        stroke(1.7f);
        c.drawCircle(12, 12, 9.2f, P);
        R.set(8f, 2.8f, 16f, 21.2f);
        c.drawOval(R, P);
        c.drawLine(3f, 12f, 21f, 12f, P);
    }

    private static void drawAppearance(Canvas c) {
        Path p = T;
        stroke(1.7f);
        p.moveTo(14.5f, 3.4f); p.lineTo(20.6f, 9.5f); p.lineTo(11.5f, 18.6f); p.lineTo(5.4f, 12.5f); p.close();
        c.drawPath(p, P);
        fill();
        p.reset();
        p.moveTo(5.6f, 15.2f); p.lineTo(8.8f, 18.4f); p.cubicTo(7.6f, 20.4f, 5f, 21.2f, 3f, 21f);
        p.cubicTo(3.6f, 19.4f, 3.4f, 16.8f, 5.6f, 15.2f); p.close();
        c.drawPath(p, P);
    }

    private static void drawContent(Canvas c) {
        stroke(1.8f);
        R.set(3.4f, 4f, 20.6f, 10.4f); c.drawRoundRect(R, 1.8f, 1.8f, P);
        R.set(3.4f, 13.6f, 20.6f, 20f); c.drawRoundRect(R, 1.8f, 1.8f, P);
    }

    private static void drawWave(Canvas c) {
        stroke(1.9f);
        float[] h = {3f, 7f, 11f, 6f, 9f, 4f};
        for (int i = 0; i < h.length; i++) {
            float x = 3f + i * 3.6f;
            c.drawLine(x, 12 - h[i] / 2, x, 12 + h[i] / 2, P);
        }
    }

    private static void drawDownload(Canvas c) {
        Path p = T;
        stroke(1.8f);
        c.drawCircle(12, 12, 9.2f, P);
        c.drawLine(12f, 6.8f, 12f, 16f, P);
        p.moveTo(8.4f, 12.6f); p.lineTo(12f, 16.2f); p.lineTo(15.6f, 12.6f);
        c.drawPath(p, P);
    }

    private static void drawStorage(Canvas c) {
        Path p = T;
        fill();
        R.set(2.6f, 11f, 21.4f, 20.4f); c.drawRoundRect(R, 2.6f, 2.6f, P);
        P.setPathEffect(ROUND1);
        p.moveTo(5.4f, 4f); p.lineTo(18.6f, 4f); p.lineTo(21.2f, 10f); p.lineTo(2.8f, 10f); p.close();
        c.drawPath(p, P);
    }

    private static void drawInfo(Canvas c) {
        stroke(1.8f);
        c.drawCircle(12, 12, 9.2f, P);
        P.setStrokeWidth(2.1f);
        c.drawLine(12f, 11f, 12f, 16.6f, P);
        fill();
        c.drawCircle(12f, 7.6f, 1.3f, P);
    }

    private static void drawLogout(Canvas c) {
        Path p = T;
        stroke(1.8f);
        p.moveTo(10f, 3.6f); p.lineTo(5.6f, 3.6f); p.cubicTo(4.4f, 3.6f, 3.6f, 4.4f, 3.6f, 5.6f);
        p.lineTo(3.6f, 18.4f); p.cubicTo(3.6f, 19.6f, 4.4f, 20.4f, 5.6f, 20.4f); p.lineTo(10f, 20.4f);
        p.moveTo(9.6f, 12f); p.lineTo(20.4f, 12f);
        p.moveTo(16.4f, 8f); p.lineTo(20.4f, 12f); p.lineTo(16.4f, 16f);
        c.drawPath(p, P);
    }

    private static void drawAlbum(Canvas c) {
        stroke(1.8f);
        c.drawCircle(12, 12, 9.2f, P);
        c.drawCircle(12, 12, 3f, P);
        fill();
        c.drawCircle(12, 12, 0.9f, P);
    }

    private static void drawArtist(Canvas c) {
        Path p = T;
        stroke(1.8f);
        c.drawCircle(12f, 8f, 4.2f, P);
        p.moveTo(4f, 20.6f); p.cubicTo(4.6f, 16.4f, 8f, 14.2f, 12f, 14.2f); p.cubicTo(16f, 14.2f, 19.4f, 16.4f, 20f, 20.6f);
        c.drawPath(p, P);
    }

    private static void drawClose(Canvas c) {
        stroke(2.2f);
        c.drawLine(6f, 6f, 18f, 18f, P);
        c.drawLine(18f, 6f, 6f, 18f, P);
    }

    private static void drawHeadphones(Canvas c) {
        Path p = T;
        stroke(1.8f);
        p.moveTo(4f, 15f); p.lineTo(4f, 12f); p.cubicTo(4f, 7.4f, 7.6f, 3.8f, 12f, 3.8f);
        p.cubicTo(16.4f, 3.8f, 20f, 7.4f, 20f, 12f); p.lineTo(20f, 15f);
        c.drawPath(p, P);
        fill();
        R.set(3f, 13f, 8f, 20.6f); c.drawRoundRect(R, 2f, 2f, P);
        R.set(16f, 13f, 21f, 20.6f); c.drawRoundRect(R, 2f, 2f, P);
    }

    private static void drawKey(Canvas c) {
        Path p = T;
        stroke(1.8f);
        c.drawCircle(8f, 15.6f, 4.4f, P);
        p.moveTo(11.2f, 12.4f); p.lineTo(20.4f, 3.4f);
        p.moveTo(16.8f, 7f); p.lineTo(19.4f, 9.6f);
        p.moveTo(14.6f, 9.2f); p.lineTo(16.6f, 11.2f);
        c.drawPath(p, P);
    }

    private static void drawLink(Canvas c) {
        Path p = T;
        stroke(1.9f);
        p.moveTo(10.4f, 13.6f); p.cubicTo(11.6f, 15f, 13.8f, 15.2f, 15.2f, 13.8f); p.lineTo(18.6f, 10.4f);
        p.cubicTo(20f, 9f, 20f, 6.8f, 18.6f, 5.4f); p.cubicTo(17.2f, 4f, 15f, 4f, 13.6f, 5.4f); p.lineTo(12.4f, 6.6f);
        p.moveTo(13.6f, 10.4f); p.cubicTo(12.4f, 9f, 10.2f, 8.8f, 8.8f, 10.2f); p.lineTo(5.4f, 13.6f);
        p.cubicTo(4f, 15f, 4f, 17.2f, 5.4f, 18.6f); p.cubicTo(6.8f, 20f, 9f, 20f, 10.4f, 18.6f); p.lineTo(11.6f, 17.4f);
        c.drawPath(p, P);
    }

    private static void drawChevronUp(Canvas c) {
        Path p = T;
        stroke(2f);
        c.drawLine(12f, 20f, 12f, 5f, P);
        p.moveTo(5.5f, 11f); p.lineTo(12f, 4.5f); p.lineTo(18.5f, 11f);
        c.drawPath(p, P);
    }

    private static void drawInfinity(Canvas c) {
        Path p = T;
        stroke(2f);
        p.moveTo(12f, 12f);
        p.cubicTo(9.5f, 8.5f, 4f, 8.2f, 4f, 12f); p.cubicTo(4f, 15.8f, 9.5f, 15.5f, 12f, 12f);
        p.cubicTo(14.5f, 8.5f, 20f, 8.2f, 20f, 12f); p.cubicTo(20f, 15.8f, 14.5f, 15.5f, 12f, 12f);
        c.drawPath(p, P);
    }

    private static void drawDrag(Canvas c) {
        stroke(1.8f);
        c.drawLine(5f, 8.5f, 19f, 8.5f, P); c.drawLine(5f, 12f, 19f, 12f, P); c.drawLine(5f, 15.5f, 19f, 15.5f, P);
    }

    private static void drawBuds(Canvas c) {
        Path p = T;
        // Official Samsung One UI Galaxy Buds 3 icon:
        // outlined mirrored pair, outer ear-tip dome, vertical blade stem with V-point bottom & inner vent dash
        stroke(1.55f);
        // Left earbud head arc (from right stem junction counterclockwise around top to left stem junction)
        R.set(3.95f, 5.15f, 10.85f, 12.05f);
        c.drawArc(R, 64f, -320f, false, P);
        // Left earbud vertical blade stem (left crease extends slightly into head, V-point bottom)
        p.moveTo(6.5f, 9.7f);
        p.lineTo(6.5f, 19.25f);
        p.lineTo(7.65f, 20.2f);
        p.lineTo(8.8f, 19.25f);
        p.lineTo(8.8f, 11.75f);
        c.drawPath(p, P);
        // Left earbud outer ear-tip dome
        p.reset();
        p.moveTo(4.05f, 8.2f);
        p.cubicTo(1.75f, 8.7f, 1.75f, 11.85f, 3.65f, 12.75f);
        p.cubicTo(4.65f, 13.2f, 5.65f, 12.65f, 6.15f, 11.9f);
        c.drawPath(p, P);
        // Left earbud tiny diagonal vent dash
        c.drawLine(7.85f, 8.05f, 8.75f, 7.25f, P);
        drawRightBud(c, p);
    }

    private static void drawRightBud(Canvas c, Path p) {
        // Right earbud (exact horizontal mirror across x = 12)
        R.set(13.15f, 5.15f, 20.05f, 12.05f);
        c.drawArc(R, 116f, 320f, false, P);
        p.reset();
        p.moveTo(17.5f, 9.7f);
        p.lineTo(17.5f, 19.25f);
        p.lineTo(16.35f, 20.2f);
        p.lineTo(15.2f, 19.25f);
        p.lineTo(15.2f, 11.75f);
        c.drawPath(p, P);
        p.reset();
        p.moveTo(19.95f, 8.2f);
        p.cubicTo(22.25f, 8.7f, 22.25f, 11.85f, 20.35f, 12.75f);
        p.cubicTo(19.35f, 13.2f, 18.35f, 12.65f, 17.85f, 11.9f);
        c.drawPath(p, P);
        c.drawLine(16.15f, 8.05f, 15.25f, 7.25f, P);
    }

    private static void drawBuds4(Canvas c) {
        Path p = T;
        // Official Samsung One UI Galaxy Buds 4 icon:
        // outlined single tilted earbud with rounded capsule blade stem, top pill slot & left ear-tip dome
        stroke(1.6f);
        // Main rounded head contour (open where foreground tilted stem crosses)
        p.moveTo(9.7f, 12.75f);
        p.cubicTo(7.45f, 11.35f, 7.35f, 7.35f, 9.45f, 5.45f);
        p.cubicTo(11.65f, 3.55f, 16.45f, 3.65f, 18.35f, 6.55f);
        p.cubicTo(19.85f, 8.85f, 18.95f, 12.25f, 16.05f, 13.45f);
        p.cubicTo(15.25f, 13.8f, 14.35f, 13.95f, 13.65f, 13.9f);
        c.drawPath(p, P);
        // Left ear-tip dome hugging the upper-left cheek
        p.reset();
        p.moveTo(9.45f, 5.45f);
        p.cubicTo(6.35f, 5.15f, 4.65f, 7.45f, 4.95f, 10.05f);
        p.cubicTo(5.2f, 12.0f, 7.15f, 13.15f, 9.55f, 12.75f);
        c.drawPath(p, P);
        // Tilted foreground flat capsule stem + upper pill slot
        c.save();
        c.rotate(24.5f, 11.4f, 14.0f);
        R.set(9.4f, 6.25f, 13.4f, 21.15f);
        c.drawRoundRect(R, 2.0f, 2.0f, P);
        stroke(1.65f);
        c.drawLine(11.4f, 8.55f, 11.4f, 9.55f, P);
        c.restore();
    }

    private static void drawBudsOn(Canvas c) {
        Path p = T;
        // Official Samsung Galaxy Buds On / Able open-ear icon:
        // curved arch bridge + twin open-ear pods (bottom-left vertical notch & right crescent cutout)
        fill();
        // 1) Curved top C-arch bridge
        p.moveTo(4.7f, 10.35f);
        p.cubicTo(7.9f, 5.9f, 13.4f, 2.95f, 17.4f, 3.95f);
        p.cubicTo(20.3f, 4.7f, 21.1f, 8.1f, 20.5f, 11.55f);
        p.lineTo(17.55f, 10.65f);
        p.cubicTo(17.9f, 7.85f, 16.85f, 6.7f, 14.8f, 6.6f);
        p.cubicTo(11.6f, 6.45f, 8.4f, 8.35f, 6.85f, 10.65f);
        p.close();
        c.drawPath(p, P);
        // 2) Left open-ear pod with bottom-left vertical notch
        p.reset();
        p.moveTo(7.25f, 20.35f);
        p.cubicTo(10.05f, 20.25f, 11.55f, 18.25f, 11.45f, 15.6f);
        p.cubicTo(11.35f, 13.0f, 9.65f, 11.35f, 7.25f, 11.55f);
        p.cubicTo(4.75f, 11.75f, 3.35f, 13.45f, 3.85f, 16.05f);
        p.cubicTo(4.15f, 17.85f, 4.8f, 19.35f, 5.95f, 19.95f);
        p.lineTo(5.65f, 17.85f);
        p.cubicTo(5.55f, 17.1f, 6.55f, 17.0f, 6.75f, 17.75f);
        p.lineTo(7.25f, 20.35f);
        p.close();
        c.drawPath(p, P);
        drawRightPod(c, p);
    }

    private static void drawRightPod(Canvas c, Path p) {
        // 3) Right open-ear pod (main rounded body left of crescent cutout)
        p.reset();
        p.moveTo(16.75f, 11.6f);
        p.cubicTo(14.1f, 11.7f, 12.35f, 13.8f, 12.55f, 16.5f);
        p.cubicTo(12.75f, 19.0f, 14.45f, 20.7f, 16.85f, 20.8f);
        p.cubicTo(16.75f, 18.0f, 17.65f, 14.3f, 18.95f, 12.1f);
        p.cubicTo(18.25f, 11.7f, 17.55f, 11.55f, 16.75f, 11.6f);
        p.close();
        c.drawPath(p, P);
        // 4) Right outer curved crescent rim
        p.reset();
        p.moveTo(19.9f, 12.8f);
        p.cubicTo(18.9f, 14.8f, 18.2f, 17.8f, 18.2f, 20.4f);
        p.cubicTo(18.2f, 20.9f, 18.75f, 21.0f, 19.05f, 20.5f);
        p.cubicTo(20.4f, 18.6f, 21.0f, 15.6f, 20.5f, 13.0f);
        p.cubicTo(20.4f, 12.5f, 20.1f, 12.45f, 19.9f, 12.8f);
        p.close();
        c.drawPath(p, P);
    }

    private static void drawBuds2(Canvas c) {
        Path p = T;
        // Samsung One UI Galaxy Buds2 / Buds2 Pro / Buds Pro / Buds FE / Buds+ / Buds silhouette:
        // mirrored stemless rounded pebble housings tilted slightly inward + outer silicone ear-tip domes + subtle vent slot
        stroke(1.55f);
        // Left pebble housing
        c.save();
        c.rotate(-14f, 7.6f, 12.1f);
        R.set(4.15f, 7.25f, 10.65f, 16.75f);
        c.drawRoundRect(R, 3.25f, 3.85f, P);
        // Subtle outer acoustic vent dash on upper pebble body
        c.drawLine(7.65f, 10.15f, 7.65f, 11.35f, P);
        c.restore();
        // Left outward silicone ear-tip dome
        p.reset();
        p.moveTo(4.35f, 11.05f);
        p.cubicTo(1.75f, 11.55f, 1.75f, 15.15f, 4.15f, 15.85f);
        p.cubicTo(4.95f, 16.08f, 5.75f, 15.75f, 6.2f, 15.25f);
        c.drawPath(p, P);

        // Right pebble housing (horizontal mirror across x = 12)
        c.save();
        c.rotate(14f, 16.4f, 12.1f);
        R.set(13.35f, 7.25f, 19.85f, 16.75f);
        c.drawRoundRect(R, 3.25f, 3.85f, P);
        c.drawLine(16.35f, 10.15f, 16.35f, 11.35f, P);
        c.restore();
        // Right outward silicone ear-tip dome
        p.reset();
        p.moveTo(19.65f, 11.05f);
        p.cubicTo(22.25f, 11.55f, 22.25f, 15.15f, 19.85f, 15.85f);
        p.cubicTo(19.05f, 16.08f, 18.25f, 15.75f, 17.8f, 15.25f);
        c.drawPath(p, P);
    }

    private static void drawBudsLive(Canvas c) {
        Path p = T;
        // Samsung One UI Galaxy Buds Live ("Galaxy Beans") silhouette:
        // mirrored pair of ergonomic vertical kidney-bean bodies with inward concave waist & upper mic dot
        stroke(1.55f);
        // Left bean
        p.moveTo(7.15f, 5.2f);
        p.cubicTo(4.15f, 5.2f, 2.75f, 8.15f, 3.05f, 11.9f);
        p.cubicTo(3.35f, 15.8f, 5.25f, 18.85f, 7.95f, 18.75f);
        p.cubicTo(10.05f, 18.65f, 10.85f, 16.55f, 9.75f, 14.55f);
        p.cubicTo(8.95f, 13.15f, 8.95f, 10.95f, 9.85f, 9.55f);
        p.cubicTo(10.9f, 7.85f, 9.65f, 5.2f, 7.15f, 5.2f);
        p.close();
        c.drawPath(p, P);
        // Right bean (horizontal mirror across x = 12)
        p.reset();
        p.moveTo(16.85f, 5.2f);
        p.cubicTo(19.85f, 5.2f, 21.25f, 8.15f, 20.95f, 11.9f);
        p.cubicTo(20.65f, 15.8f, 18.75f, 18.85f, 16.05f, 18.75f);
        p.cubicTo(13.95f, 18.65f, 13.15f, 16.55f, 14.25f, 14.55f);
        p.cubicTo(15.05f, 13.15f, 15.05f, 10.95f, 14.15f, 9.55f);
        p.cubicTo(13.1f, 7.85f, 14.35f, 5.2f, 16.85f, 5.2f);
        p.close();
        c.drawPath(p, P);
        // Upper acoustic sensor / mic dot on each bean
        fill();
        c.drawCircle(6.55f, 8.35f, 0.9f, P);
        c.drawCircle(17.45f, 8.35f, 0.9f, P);
    }

    private static void drawEarbuds(Canvas c) {
        // Generic wireless earbuds silhouette: twin circular buds with slender stems
        stroke(1.75f);
        c.drawCircle(7.2f, 8.0f, 3.4f, P);
        c.drawLine(8.6f, 11.2f, 8.6f, 19.2f, P);
        c.drawCircle(16.8f, 8.0f, 3.4f, P);
        c.drawLine(15.4f, 11.2f, 15.4f, 19.2f, P);
    }

    private static void drawDac(Canvas c) {
        // Desktop DAC silhouette (screen + jack + rotary dial)
        stroke(1.75f);
        R.set(3.0f, 5.5f, 21.0f, 18.5f);
        c.drawRoundRect(R, 2.2f, 2.2f, P);
        stroke(1.35f);
        R.set(5.4f, 8.0f, 11.6f, 11.2f);
        c.drawRoundRect(R, 0.8f, 0.8f, P);
        c.drawCircle(7.4f, 14.6f, 1.2f, P);
        stroke(1.55f);
        c.drawCircle(15.8f, 12.6f, 2.3f, P);
    }

    private static void drawEarphones(Canvas c) {
        Path p = T;
        // Hanging dual earphones silhouette
        stroke(1.65f);
        c.drawCircle(7.4f, 6.4f, 2.7f, P);
        c.drawCircle(16.6f, 6.4f, 2.7f, P);
        stroke(1.6f);
        p.moveTo(9.1f, 8.8f);
        p.lineTo(9.1f, 16.8f);
        p.cubicTo(9.1f, 19.0f, 14.9f, 19.0f, 14.9f, 16.8f);
        p.lineTo(14.9f, 8.8f);
        c.drawPath(p, P);
        fill();
        c.drawCircle(7.4f, 6.4f, 0.8f, P);
        c.drawCircle(16.6f, 6.4f, 0.8f, P);
    }

    private static void drawSpeakers(Canvas c) {
        // Upright 2-driver bookshelf/desktop speaker
        stroke(1.75f);
        R.set(5.0f, 2.8f, 19.0f, 21.2f);
        c.drawRoundRect(R, 2.8f, 2.8f, P);
        stroke(1.65f);
        c.drawCircle(12.0f, 14.5f, 3.4f, P);
        fill();
        c.drawCircle(12.0f, 7.2f, 1.4f, P);
        c.drawCircle(12.0f, 14.5f, 1.1f, P);
    }

    private static void drawDisplayAudio(Canvas c) {
        // Desktop monitor with center stand
        stroke(1.75f);
        R.set(3.0f, 4.0f, 21.0f, 15.8f);
        c.drawRoundRect(R, 2.0f, 2.0f, P);
        c.drawLine(12.0f, 15.8f, 12.0f, 19.6f, P);
        stroke(1.85f);
        c.drawLine(7.5f, 19.8f, 16.5f, 19.8f, P);
    }

    private static void drawCreativePebble(Canvas c) {
        // Creative Pebble / V2 / V3 / Plus: round orb on flat base
        stroke(1.7f);
        c.drawCircle(12.0f, 11.2f, 7.4f, P);
        stroke(1.45f);
        c.drawCircle(12.0f, 11.2f, 4.0f, P);
        stroke(1.85f);
        c.drawLine(6.8f, 19.8f, 17.2f, 19.8f, P);
        fill();
        c.drawCircle(12.0f, 11.2f, 1.3f, P);
    }

    private static void drawCreativePebbleRgb(Canvas c) {
        // Creative Pebble SE / Pro / X / X Plus: double outer ring orb on flat base
        stroke(1.75f);
        c.drawCircle(12.0f, 11.2f, 7.6f, P);
        stroke(1.25f);
        c.drawCircle(12.0f, 11.2f, 5.5f, P);
        stroke(1.4f);
        c.drawCircle(12.0f, 11.2f, 2.9f, P);
        stroke(1.85f);
        c.drawLine(6.8f, 19.8f, 17.2f, 19.8f, P);
    }

    private static void drawCreativePebbleNova(Canvas c) {
        // Creative Pebble Nova: elevated orb on vertical pedestal stem
        stroke(1.7f);
        c.drawCircle(12.0f, 8.8f, 5.6f, P);
        stroke(1.35f);
        c.drawCircle(12.0f, 8.8f, 2.6f, P);
        stroke(1.7f);
        c.drawLine(12.0f, 14.4f, 12.0f, 20.2f, P);
        stroke(1.85f);
        c.drawLine(7.6f, 20.4f, 16.4f, 20.4f, P);
    }

    private static void drawEdifierClassic(Canvas c) {
        // Edifier R1280DB / R1280DBs / R1280T
        stroke(1.7f);
        R.set(5.8f, 2.6f, 18.2f, 21.4f);
        c.drawRoundRect(R, 1.6f, 1.6f, P);
        stroke(1.45f);
        c.drawCircle(12.0f, 7.5f, 1.8f, P);
        stroke(1.55f);
        c.drawCircle(12.0f, 15.0f, 3.5f, P);
        fill();
        c.drawCircle(12.0f, 15.0f, 1.1f, P);
    }

    private static void drawEdifierAngled(Canvas c) {
        Path p = T;
        // Edifier R1700BT / R1700BTs / R1850DB / R2000DB
        stroke(1.7f);
        p.moveTo(9.4f, 2.8f); p.lineTo(17.4f, 2.8f); p.lineTo(17.4f, 21.2f); p.lineTo(5.8f, 21.2f); p.close();
        c.drawPath(p, P);
        stroke(1.4f);
        c.drawCircle(12.7f, 8.2f, 1.7f, P);
        stroke(1.5f);
        c.drawCircle(11.9f, 15.4f, 3.1f, P);
        fill();
        c.drawCircle(11.9f, 15.4f, 1.0f, P);
    }

    private static void drawEdifierMonitor(Canvas c) {
        // Edifier MR3 / MR4 / MR5 / M60
        stroke(1.7f);
        R.set(5.4f, 2.6f, 18.6f, 21.4f);
        c.drawRoundRect(R, 1.2f, 1.2f, P);
        stroke(1.35f);
        c.drawCircle(12.0f, 7.5f, 2.2f, P);
        stroke(1.55f);
        c.drawCircle(12.0f, 15.2f, 3.6f, P);
        fill();
        c.drawCircle(12.0f, 7.5f, 0.8f, P);
        c.drawCircle(12.0f, 15.2f, 1.1f, P);
    }

    private static void drawEdifierG2000(Canvas c) {
        Path p = T;
        // Edifier G2000
        stroke(1.7f);
        p.moveTo(7.2f, 4.2f); p.lineTo(16.8f, 4.2f); p.lineTo(19.4f, 8.2f);
        p.lineTo(19.4f, 18.8f); p.lineTo(4.6f, 18.8f); p.lineTo(4.6f, 8.2f); p.close();
        c.drawPath(p, P);
        stroke(1.55f);
        c.drawCircle(12.0f, 12.4f, 3.6f, P);
        stroke(1.3f);
        c.drawCircle(12.0f, 12.4f, 1.4f, P);
        stroke(1.7f);
        c.drawLine(6.2f, 20.4f, 17.8f, 20.4f, P);
    }

    private static void drawFiioK11(Canvas c) {
        // FiiO K11 desktop DAC
        stroke(1.7f);
        R.set(2.8f, 7.5f, 21.2f, 17.3f);
        c.drawRoundRect(R, 1.8f, 1.8f, P);
        stroke(1.3f);
        R.set(5.0f, 10.6f, 11.2f, 14.2f);
        c.drawRoundRect(R, 0.8f, 0.8f, P);
        stroke(1.5f);
        c.drawCircle(16.9f, 12.4f, 2.0f, P);
        fill();
        c.drawCircle(13.1f, 12.4f, 0.8f, P);
    }

    private static void drawFiioK7(Canvas c) {
        // FiiO K7 desktop DAC/amp
        stroke(1.7f);
        R.set(2.8f, 6.2f, 21.2f, 18.2f);
        c.drawRoundRect(R, 2.0f, 2.0f, P);
        stroke(1.35f);
        c.drawCircle(9.8f, 12.3f, 1.1f, P);
        stroke(1.55f);
        c.drawCircle(16.2f, 12.3f, 2.4f, P);
        fill();
        c.drawCircle(6.2f, 10.2f, 1.0f, P);
        c.drawCircle(6.2f, 14.4f, 1.0f, P);
    }

    private static void drawIfiZenDac(Canvas c) {
        Path p = T;
        // iFi ZEN DAC
        stroke(1.7f);
        p.moveTo(6.4f, 7.0f); p.lineTo(17.6f, 7.0f);
        p.cubicTo(20.0f, 7.0f, 21.4f, 9.6f, 20.9f, 13.0f);
        p.lineTo(20.1f, 16.1f);
        p.cubicTo(19.7f, 17.3f, 18.4f, 17.8f, 17.0f, 17.8f);
        p.lineTo(7.0f, 17.8f);
        p.cubicTo(5.6f, 17.8f, 4.3f, 17.3f, 3.9f, 16.1f);
        p.lineTo(3.1f, 13.0f);
        p.cubicTo(2.6f, 9.6f, 4.0f, 7.0f, 6.4f, 7.0f);
        p.close();
        c.drawPath(p, P);
        stroke(1.35f);
        c.drawCircle(7.2f, 12.5f, 1.1f, P);
        c.drawCircle(10.4f, 12.5f, 1.1f, P);
        stroke(1.55f);
        c.drawCircle(15.8f, 12.5f, 2.5f, P);
    }

    private static void drawToppingDx3(Canvas c) {
        // Topping DX3 Pro+
        stroke(1.7f);
        R.set(2.8f, 6.2f, 21.2f, 18.2f);
        c.drawRoundRect(R, 2.0f, 2.0f, P);
        stroke(1.35f);
        R.set(5.2f, 9.0f, 10.2f, 13.4f);
        c.drawRoundRect(R, 0.8f, 0.8f, P);
        stroke(1.55f);
        c.drawCircle(16.2f, 12.2f, 2.4f, P);
        fill();
        c.drawCircle(7.7f, 15.6f, 1.0f, P);
    }

    private static void drawOverride(Canvas c) {
        Path p = T;
        // Cross-device handoff arrow out of rounded screen
        stroke(1.7f);
        R.set(3.2f, 6.0f, 13.4f, 18.0f);
        c.drawRoundRect(R, 2.2f, 2.2f, P);
        stroke(1.85f);
        c.drawLine(12.5f, 12.0f, 20.5f, 12.0f, P);
        p.reset();
        p.moveTo(17.2f, 8.6f); p.lineTo(20.6f, 12.0f); p.lineTo(17.2f, 15.4f);
        c.drawPath(p, P);
    }

    private static void drawVideo(Canvas c) {
        Path p = T;
        // Sleek rounded screen frame with inner play triangle (Switch to video pill)
        stroke(1.8f);
        R.set(2.8f, 4.8f, 21.2f, 19.2f);
        c.drawRoundRect(R, 3.2f, 3.2f, P);
        fill();
        P.setPathEffect(ROUND1);
        p.moveTo(10.0f, 8.8f); p.lineTo(15.6f, 12.0f); p.lineTo(10.0f, 15.2f); p.close();
        c.drawPath(p, P);
    }

    private static void drawRecap(Canvas c) {
        // Bar-chart + sparkle badge (Recap statistics)
        fill();
        R.set(4.0f, 12.6f, 7.2f, 19.6f); c.drawRoundRect(R, 1.4f, 1.4f, P);
        R.set(10.4f, 7.8f, 13.6f, 19.6f); c.drawRoundRect(R, 1.4f, 1.4f, P);
        R.set(16.8f, 4.4f, 20.0f, 19.6f); c.drawRoundRect(R, 1.4f, 1.4f, P);
    }

    private static void drawYtm(Canvas c) {
        Path p = T;
        // Concentric disc with play glyph (YouTube Music source icon)
        stroke(1.8f);
        c.drawCircle(12f, 12f, 9.2f, P);
        c.drawCircle(12f, 12f, 5.6f, P);
        fill();
        p.moveTo(10.4f, 9.4f); p.lineTo(15.2f, 12f); p.lineTo(10.4f, 14.6f); p.close();
        c.drawPath(p, P);
    }

    private static void drawSliders(Canvas c) {
        // Horizontal audio tuning faders
        stroke(1.8f);
        c.drawLine(3.5f, 7f, 20.5f, 7f, P);
        c.drawLine(3.5f, 12f, 20.5f, 12f, P);
        c.drawLine(3.5f, 17f, 20.5f, 17f, P);
        fill();
        c.drawCircle(8.5f, 7f, 2.2f, P);
        c.drawCircle(15.5f, 12f, 2.2f, P);
        c.drawCircle(10.5f, 17f, 2.2f, P);
    }

    private static void drawPlaylistGo(Canvas c) {
        Path p = T;
        // Playlist lines + arrow-right jump indicator
        stroke(1.85f);
        c.drawLine(3.5f, 6.5f, 14.5f, 6.5f, P);
        c.drawLine(3.5f, 11.5f, 12.0f, 11.5f, P);
        c.drawLine(3.5f, 16.5f, 10.5f, 16.5f, P);
        c.drawLine(14.0f, 14.5f, 20.4f, 14.5f, P);
        p.moveTo(17.4f, 11.4f); p.lineTo(20.6f, 14.5f); p.lineTo(17.4f, 17.6f);
        c.drawPath(p, P);
    }

    private static void drawSpotify(Canvas c) {
        Path p = T;
        // Spotify-style 3 curved sound arcs inside a circle ring
        stroke(1.8f);
        c.drawCircle(12f, 12f, 9.6f, P);
        stroke(1.85f);
        p.moveTo(6.8f, 9.5f); p.quadTo(12f, 7.6f, 17.5f, 10.1f); c.drawPath(p, P);
        p.reset();
        stroke(1.65f);
        p.moveTo(7.7f, 12.6f); p.quadTo(12f, 11.1f, 16.4f, 13.1f); c.drawPath(p, P);
        p.reset();
        stroke(1.5f);
        p.moveTo(8.7f, 15.5f); p.quadTo(12f, 14.4f, 15.3f, 16.0f); c.drawPath(p, P);
    }

    private static void drawTidal(Canvas c) {
        Path p = T;
        // Classic 4-diamond TIDAL geometric emblem (3 across top + 1 centered below)
        fill();
        float[][] pts = {{6.0f, 9.0f}, {12.0f, 9.0f}, {18.0f, 9.0f}, {12.0f, 15.0f}};
        float r = 2.75f;
        for (float[] pt : pts) {
            p.reset();
            p.moveTo(pt[0], pt[1] - r);
            p.lineTo(pt[0] + r, pt[1]);
            p.lineTo(pt[0], pt[1] + r);
            p.lineTo(pt[0] - r, pt[1]);
            p.close();
            c.drawPath(p, P);
        }
    }

    private static void drawPrism(Canvas c) {
        Path p = T;
        // Monochrome Prism logo (exact silhouette from ic_launcher_fg: rounded prism + inner facet + 3 light rays)
        int baseAlpha = P.getAlpha();
        stroke(1.75f);
        P.setAlpha(Math.round(baseAlpha * 0.95f));
        c.drawLine(14.0f, 10.2f, 21.0f, 7.8f, P);
        P.setAlpha(Math.round(baseAlpha * 0.68f));
        c.drawLine(14.5f, 12.1f, 21.6f, 11.8f, P);
        P.setAlpha(Math.round(baseAlpha * 0.44f));
        c.drawLine(14.6f, 14.1f, 21.1f, 16.2f, P);
        P.setAlpha(baseAlpha);
        fill();
        P.setPathEffect(ROUND2);
        p.setFillType(Path.FillType.EVEN_ODD);
        p.moveTo(9.0f, 4.6f);
        p.lineTo(15.6f, 17.4f);
        p.lineTo(2.4f, 17.4f);
        p.close();
        p.moveTo(9.0f, 8.8f);
        p.lineTo(12.5f, 15.5f);
        p.lineTo(8.9f, 15.5f);
        p.close();
        c.drawPath(p, P);
        p.setFillType(Path.FillType.WINDING);
    }

    private static void drawAirpodsMax(Canvas c) {
        Path p = T;
        // AirPods Max: breathable mesh canopy frame + thin steel telescoping rods + tall anodized cups + Digital Crown
        stroke(1.55f);
        p.reset();
        p.moveTo(5.3f, 8.8f);
        p.cubicTo(5.3f, 4.3f, 8.0f, 3.0f, 12.0f, 3.0f);
        p.cubicTo(16.0f, 3.0f, 18.7f, 4.3f, 18.7f, 8.8f);
        c.drawPath(p, P);
        stroke(1.1f);
        p.reset();
        p.moveTo(6.9f, 5.4f);
        p.quadTo(12.0f, 4.2f, 17.1f, 5.4f);
        c.drawPath(p, P);
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            stroke(1.25f);
            c.drawLine(5.4f, 8.8f, 5.4f, 12.1f, P);
            c.save();
            c.rotate(-4f, 5.4f, 16.3f);
            stroke(1.55f);
            R.set(3.1f, 12.0f, 7.7f, 20.6f);
            c.drawRoundRect(R, 2.0f, 2.0f, P);
            stroke(1.05f);
            R.set(4.1f, 13.3f, 6.7f, 19.3f);
            c.drawRoundRect(R, 1.2f, 1.2f, P);
            c.restore();
            c.restore();
        }
        // Digital Crown notch on upper shoulder of right cup
        fill();
        R.set(17.9f, 11.2f, 19.6f, 12.5f);
        c.drawRoundRect(R, 0.6f, 0.6f, P);
    }

    private static void drawBeatsOver(Canvas c) {
        Path p = T;
        // Beats Studio Pro / Solo 4: sculpted seamless wide headband + angled oval cups + embossed medallion
        stroke(1.9f);
        p.reset();
        p.moveTo(4.7f, 12.6f);
        p.cubicTo(4.3f, 5.6f, 7.6f, 3.2f, 12.0f, 3.2f);
        p.cubicTo(16.4f, 3.2f, 19.7f, 5.6f, 19.3f, 12.6f);
        c.drawPath(p, P);
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            c.rotate(-7f, 5.5f, 16.3f);
            stroke(1.55f);
            R.set(3.0f, 12.0f, 7.9f, 20.4f);
            c.drawRoundRect(R, 2.5f, 3.8f, P);
            stroke(1.1f);
            c.drawCircle(5.45f, 16.4f, 1.35f, P);
            c.drawLine(4.5f, 14.3f, 4.5f, 16.4f, P);
            c.restore();
        }
    }

    private static void drawBeatsFit(Canvas c) {
        Path p = T;
        // Beats Fit Pro: sweeping flexible secure wingtip fin curving above tilted diamond-oval acoustic chamber
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            stroke(1.55f);
            p.reset();
            p.moveTo(5.6f, 10.6f);
            p.cubicTo(4.7f, 6.2f, 7.6f, 4.0f, 10.3f, 6.2f);
            p.cubicTo(10.7f, 7.4f, 9.7f, 9.4f, 8.9f, 11.2f);
            c.drawPath(p, P);
            c.save();
            c.rotate(14f, 7.0f, 14.8f);
            R.set(4.1f, 11.0f, 10.0f, 18.2f);
            c.drawRoundRect(R, 2.6f, 2.6f, P);
            stroke(1.1f);
            R.set(5.4f, 12.7f, 8.6f, 16.4f);
            c.drawRoundRect(R, 1.4f, 1.4f, P);
            c.restore();
            p.reset();
            p.moveTo(4.3f, 15.0f);
            p.cubicTo(2.1f, 15.8f, 2.4f, 18.6f, 4.8f, 18.3f);
            stroke(1.45f);
            c.drawPath(p, P);
            c.restore();
        }
    }

    private static void drawBeatsStudioBuds(Canvas c) {
        Path p = T;
        // Beats Studio Buds / + / Solo Buds: compact stemless pod gripped by oblique raised pill bridge
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            stroke(1.55f);
            p.reset();
            p.moveTo(4.4f, 8.2f);
            p.cubicTo(7.4f, 7.4f, 10.4f, 9.8f, 9.7f, 13.9f);
            p.cubicTo(9.1f, 17.2f, 4.7f, 17.6f, 3.8f, 14.8f);
            p.cubicTo(3.2f, 12.6f, 3.3f, 8.6f, 4.4f, 8.2f);
            p.close();
            c.drawPath(p, P);
            // Flared outer ear tip
            p.reset();
            p.moveTo(3.5f, 10.4f);
            p.cubicTo(1.6f, 11.0f, 1.7f, 14.3f, 3.6f, 14.6f);
            c.drawPath(p, P);
            // Signature oblique outer pill cap
            c.save();
            c.rotate(-18f, 7.4f, 12.0f);
            R.set(5.9f, 8.8f, 8.9f, 15.4f);
            c.drawRoundRect(R, 1.5f, 1.5f, P);
            c.restore();
            c.restore();
        }
    }

    private static void drawBeatsPowerbeats(Canvas c) {
        Path p = T;
        // Powerbeats Pro / 2: sleek sweeping over-ear loop hook down into slender diamond-ovoid housing
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            stroke(1.55f);
            p.reset();
            p.moveTo(6.3f, 11.8f);
            p.cubicTo(2.9f, 9.4f, 3.3f, 4.0f, 7.2f, 4.2f);
            p.cubicTo(10.0f, 4.4f, 10.6f, 7.7f, 8.9f, 10.7f);
            c.drawPath(p, P);
            c.save();
            c.rotate(-14f, 7.6f, 15.0f);
            R.set(5.1f, 10.7f, 10.0f, 19.2f);
            c.drawRoundRect(R, 2.2f, 2.2f, P);
            stroke(1.1f);
            c.drawLine(7.55f, 13.0f, 7.55f, 16.5f, P);
            c.restore();
            c.restore();
        }
    }

    private static void drawSonyWhXm5(Canvas c) {
        Path p = T;
        // Sony WH-1000XM5 / ULT: thin tubular headband gliding on fine wire sliders into flush seamless oval cups
        stroke(1.55f);
        p.reset();
        p.moveTo(5.2f, 8.8f);
        p.cubicTo(5.2f, 4.2f, 8.0f, 3.1f, 12.0f, 3.1f);
        p.cubicTo(16.0f, 3.1f, 18.8f, 4.2f, 18.8f, 8.8f);
        c.drawPath(p, P);
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            stroke(1.15f);
            c.drawLine(5.2f, 8.8f, 5.2f, 12.4f, P);
            c.rotate(-5f, 5.2f, 16.4f);
            stroke(1.55f);
            R.set(2.8f, 12.1f, 7.6f, 20.7f);
            c.drawRoundRect(R, 2.4f, 4.0f, P);
            c.restore();
        }
    }

    private static void drawSonyWhXm6(Canvas c) {
        Path p = T;
        // Sony WH-1000XM6 (2025): broader flat-cushioned headband + distinct metallic folding hinge blocks + clean flush oval cups
        stroke(2.0f);
        p.reset();
        p.moveTo(5.1f, 9.8f);
        p.cubicTo(5.0f, 4.3f, 7.8f, 3.0f, 12.0f, 3.0f);
        p.cubicTo(16.2f, 3.0f, 19.0f, 4.3f, 18.9f, 9.8f);
        c.drawPath(p, P);
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            // Prominent folding metallic hinge knuckle above cup
            fill();
            R.set(4.1f, 9.7f, 6.4f, 12.2f);
            c.drawRoundRect(R, 0.8f, 0.8f, P);
            c.rotate(-4f, 5.2f, 16.6f);
            stroke(1.55f);
            R.set(2.7f, 12.2f, 7.7f, 20.8f);
            c.drawRoundRect(R, 2.5f, 3.9f, P);
            c.restore();
        }
    }

    private static void drawSonyWhXm4(Canvas c) {
        Path p = T;
        // Sony WH-1000XM4 / XM3: padded headband with stepped slider collar + classic C-yoke fork hugging cups
        stroke(1.8f);
        p.reset();
        p.moveTo(4.8f, 9.8f);
        p.cubicTo(4.8f, 4.6f, 7.8f, 3.1f, 12.0f, 3.1f);
        p.cubicTo(16.2f, 3.1f, 19.2f, 4.6f, 19.2f, 9.8f);
        c.drawPath(p, P);
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            stroke(1.4f);
            c.drawLine(3.8f, 10.4f, 5.8f, 10.4f, P);
            p.reset();
            p.moveTo(4.8f, 10.4f);
            p.cubicTo(2.7f, 11.4f, 2.4f, 14.8f, 3.2f, 17.8f);
            c.drawPath(p, P);
            c.rotate(-6f, 5.5f, 16.6f);
            stroke(1.55f);
            R.set(3.2f, 12.6f, 7.8f, 20.6f);
            c.drawRoundRect(R, 2.3f, 3.5f, P);
            c.restore();
        }
    }

    private static void drawSonyWf(Canvas c) {
        Path p = T;
        // Sony WF-1000XM5 / XM4: ergonomic triangular-curved bean housing + signature circular mesh mic ring
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            stroke(1.55f);
            p.reset();
            p.moveTo(6.9f, 6.4f);
            p.cubicTo(9.8f, 6.5f, 10.8f, 10.0f, 9.8f, 14.5f);
            p.cubicTo(9.0f, 17.7f, 5.2f, 17.9f, 4.0f, 15.1f);
            p.cubicTo(3.0f, 12.2f, 4.2f, 6.3f, 6.9f, 6.4f);
            p.close();
            c.drawPath(p, P);
            p.reset();
            p.moveTo(3.6f, 12.8f);
            p.cubicTo(1.7f, 13.6f, 2.0f, 16.5f, 4.1f, 16.4f);
            c.drawPath(p, P);
            stroke(1.2f);
            c.drawCircle(7.1f, 9.7f, 1.4f, P);
            fill();
            c.drawCircle(7.1f, 13.8f, 0.7f, P);
            c.restore();
        }
    }

    private static void drawSonyWfXm6(Canvas c) {
        Path p = T;
        // Sony WF-1000XM6 (2026): slimmer elongated capsule pill tilted 14 deg + dual vertical mic seam
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            c.save();
            c.rotate(14f, 6.8f, 12.2f);
            stroke(1.55f);
            R.set(4.3f, 6.2f, 9.3f, 18.2f);
            c.drawRoundRect(R, 2.5f, 4.2f, P);
            stroke(1.1f);
            c.drawLine(6.8f, 8.1f, 6.8f, 16.1f, P);
            c.restore();
            p.reset();
            p.moveTo(4.9f, 8.2f);
            p.cubicTo(2.4f, 8.4f, 2.3f, 11.4f, 4.5f, 11.6f);
            stroke(1.45f);
            c.drawPath(p, P);
            c.restore();
        }
    }

    private static void drawSonyLinkbuds(Canvas c) {
        Path p = T;
        // Sony LinkBuds / LinkBuds Open: iconic open-hole donut ring driver + hollow upper air-fitting wingtip
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            stroke(1.55f);
            c.drawCircle(6.7f, 15.0f, 3.6f, P);
            c.drawCircle(6.7f, 15.0f, 1.3f, P);
            // Upper compact sphere + hollow ergonomic supporter fin
            p.reset();
            p.moveTo(4.7f, 11.8f);
            p.cubicTo(4.4f, 8.6f, 6.0f, 4.8f, 8.8f, 5.2f);
            p.cubicTo(10.0f, 5.4f, 9.7f, 9.2f, 8.6f, 11.8f);
            c.drawPath(p, P);
            stroke(1.1f);
            c.drawCircle(6.9f, 9.1f, 0.9f, P);
            c.restore();
        }
    }

    private static void drawSonyLinkbudsFit(Canvas c) {
        Path p = T;
        // Sony LinkBuds Fit: closed rounded acoustic pebble topped with hollow triangular air-fitting supporter
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            stroke(1.55f);
            p.reset();
            p.moveTo(5.1f, 11.3f);
            p.cubicTo(5.5f, 6.3f, 8.0f, 4.3f, 9.7f, 5.8f);
            p.cubicTo(10.5f, 6.8f, 9.5f, 9.7f, 8.7f, 11.6f);
            c.drawPath(p, P);
            R.set(3.8f, 11.0f, 9.9f, 18.6f);
            c.drawRoundRect(R, 3.0f, 3.6f, P);
            p.reset();
            p.moveTo(3.8f, 13.4f);
            p.cubicTo(1.7f, 14.0f, 1.8f, 16.9f, 4.0f, 16.9f);
            c.drawPath(p, P);
            c.restore();
        }
    }

    private static void drawJblTourPro(Canvas c) {
        Path p = T;
        // JBL Tour Pro 2 / 3: sculpted acoustic head + chamfered chrome flat blade stem + inner spine detail
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            stroke(1.5f);
            p.reset();
            p.moveTo(4.7f, 6.2f);
            p.cubicTo(7.4f, 4.9f, 10.3f, 6.4f, 9.9f, 10.6f);
            p.lineTo(9.7f, 19.0f);
            p.lineTo(7.0f, 19.6f);
            p.lineTo(6.7f, 11.8f);
            p.cubicTo(5.1f, 11.8f, 4.0f, 10.5f, 4.1f, 8.5f);
            p.cubicTo(4.1f, 7.3f, 4.3f, 6.5f, 4.7f, 6.2f);
            p.close();
            c.drawPath(p, P);
            p.reset();
            p.moveTo(4.2f, 7.2f);
            p.cubicTo(1.8f, 7.7f, 1.8f, 11.0f, 4.3f, 11.1f);
            c.drawPath(p, P);
            stroke(1.1f);
            c.drawLine(8.2f, 12.0f, 8.2f, 17.8f, P);
            fill();
            c.drawCircle(7.0f, 8.3f, 0.75f, P);
            c.restore();
        }
    }

    private static void drawJblTourOne(Canvas c) {
        Path p = T;
        // JBL Tour One M2 / M3: broad padded band + cylindrical swivel collar block + beveled oval cups
        stroke(1.85f);
        p.reset();
        p.moveTo(5.0f, 10.1f);
        p.cubicTo(4.9f, 4.6f, 7.9f, 3.1f, 12.0f, 3.1f);
        p.cubicTo(16.1f, 3.1f, 19.1f, 4.6f, 19.0f, 10.1f);
        c.drawPath(p, P);
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            stroke(1.45f);
            R.set(3.9f, 10.3f, 6.4f, 12.2f);
            c.drawRoundRect(R, 0.7f, 0.7f, P);
            c.rotate(-4f, 5.2f, 16.5f);
            stroke(1.55f);
            R.set(2.8f, 12.2f, 7.6f, 20.6f);
            c.drawRoundRect(R, 2.0f, 2.6f, P);
            stroke(1.05f);
            R.set(4.1f, 14.0f, 6.3f, 18.8f);
            c.drawRoundRect(R, 1.0f, 1.3f, P);
            c.restore();
        }
    }

    private static void drawAkgNBuds(Canvas c) {
        Path p = T;
        // AKG N5 Hybrid / N400: compact ergonomic ovoid tapering into short stubby stem + raised oval acoustic grille
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            stroke(1.5f);
            p.reset();
            p.moveTo(5.5f, 6.2f);
            p.cubicTo(8.8f, 5.5f, 10.6f, 7.9f, 9.8f, 11.9f);
            p.lineTo(9.2f, 16.9f);
            p.cubicTo(8.9f, 18.2f, 6.6f, 18.0f, 6.6f, 16.6f);
            p.lineTo(6.6f, 13.2f);
            p.cubicTo(4.5f, 12.8f, 3.7f, 10.9f, 4.0f, 8.6f);
            p.cubicTo(4.2f, 7.2f, 4.8f, 6.4f, 5.5f, 6.2f);
            p.close();
            c.drawPath(p, P);
            p.reset();
            p.moveTo(4.0f, 8.0f);
            p.cubicTo(1.7f, 8.5f, 1.8f, 11.7f, 4.2f, 11.9f);
            c.drawPath(p, P);
            fill();
            R.set(7.2f, 8.7f, 8.6f, 13.2f);
            c.drawRoundRect(R, 0.7f, 0.7f, P);
            c.restore();
        }
    }

    private static void drawAkgNOver(Canvas c) {
        Path p = T;
        // AKG N9 Hybrid / N700: curved headband + angled wire L-arms holding true circular aluminum cups + ring dial
        stroke(1.65f);
        p.reset();
        p.moveTo(5.2f, 10.2f);
        p.cubicTo(5.2f, 4.6f, 8.0f, 3.1f, 12.0f, 3.1f);
        p.cubicTo(16.0f, 3.1f, 18.8f, 4.6f, 18.8f, 10.2f);
        c.drawPath(p, P);
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            stroke(1.25f);
            c.drawLine(5.2f, 10.2f, 5.5f, 12.6f, P);
            stroke(1.55f);
            c.drawCircle(5.5f, 16.3f, 3.7f, P);
            stroke(1.05f);
            c.drawCircle(5.5f, 16.3f, 1.9f, P);
            fill();
            c.drawCircle(5.5f, 16.3f, 0.65f, P);
            c.restore();
        }
    }

    private static void drawBoOver(Canvas c) {
        Path p = T;
        // Bang & Olufsen Beoplay H100 / H95 / HX: slim band + aluminum L-rods + circular brushed glass discs
        stroke(1.6f);
        p.reset();
        p.moveTo(5.7f, 10.0f);
        p.cubicTo(5.9f, 4.5f, 8.4f, 3.1f, 12.0f, 3.1f);
        p.cubicTo(15.6f, 3.1f, 18.1f, 4.5f, 18.3f, 10.0f);
        c.drawPath(p, P);
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            stroke(1.2f);
            c.drawLine(5.7f, 10.0f, 4.8f, 12.8f, P);
            stroke(1.55f);
            c.drawCircle(5.4f, 16.4f, 3.8f, P);
            stroke(1.05f);
            c.drawCircle(5.4f, 16.4f, 2.3f, P);
            fill();
            c.drawCircle(5.4f, 16.4f, 0.85f, P);
            c.restore();
        }
    }

    private static void drawBoEx(Canvas c) {
        Path p = T;
        // Bang & Olufsen Beoplay EX / Eleven: large signature circular aluminum disc + slim drop stalk + inner tip
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            stroke(1.55f);
            c.drawCircle(7.2f, 8.9f, 3.55f, P);
            stroke(1.05f);
            c.drawCircle(7.2f, 8.9f, 1.85f, P);
            // Slim stalk centered cleanly below disc rim (starts flush at tangent y=12.45)
            stroke(1.5f);
            R.set(6.35f, 12.45f, 8.05f, 19.7f);
            c.drawRoundRect(R, 0.85f, 0.85f, P);
            p.reset();
            p.moveTo(3.8f, 7.5f);
            p.cubicTo(1.7f, 8.1f, 1.7f, 11.1f, 3.9f, 11.2f);
            c.drawPath(p, P);
            c.restore();
        }
    }

    private static void drawBoEq(Canvas c) {
        Path p = T;
        // Bang & Olufsen Beoplay EQ / E8: stemless circular disc medallion + subtle acoustic tip peeking behind
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            stroke(1.55f);
            c.drawCircle(7.1f, 12.0f, 3.7f, P);
            stroke(1.05f);
            c.drawCircle(7.1f, 12.0f, 1.95f, P);
            stroke(1.45f);
            p.reset();
            p.moveTo(3.7f, 10.3f);
            p.cubicTo(1.8f, 11.0f, 1.8f, 13.8f, 3.8f, 14.0f);
            c.drawPath(p, P);
            c.restore();
        }
    }

    private static void drawBwPx(Canvas c) {
        Path p = T;
        // Bowers & Wilkins Px8 / Px7 S2e / S3 / S2: iconic sweeping aluminum spine arm across tall oval cups
        stroke(1.65f);
        p.reset();
        p.moveTo(5.3f, 9.8f);
        p.cubicTo(5.5f, 4.4f, 8.2f, 3.1f, 12.0f, 3.1f);
        p.cubicTo(15.8f, 3.1f, 18.5f, 4.4f, 18.7f, 9.8f);
        c.drawPath(p, P);
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            c.rotate(-5f, 5.4f, 16.4f);
            stroke(1.55f);
            R.set(3.0f, 12.1f, 7.7f, 20.6f);
            c.drawRoundRect(R, 2.3f, 3.9f, P);
            // Sweeping cast-aluminum yoke spine bridging down outer face
            stroke(1.35f);
            p.reset();
            p.moveTo(5.3f, 9.8f);
            p.cubicTo(6.3f, 12.6f, 6.3f, 16.2f, 5.3f, 19.6f);
            c.drawPath(p, P);
            c.restore();
        }
    }

    private static void drawBwPi(Canvas c) {
        Path p = T;
        // Bowers & Wilkins Pi8 / Pi7 / Pi6: sharp chamfered angular race-track D-pod tilted 16 deg + stepped bevel plate
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            c.save();
            c.rotate(16f, 6.8f, 12.2f);
            stroke(1.55f);
            R.set(3.4f, 7.6f, 10.2f, 16.6f);
            c.drawRoundRect(R, 2.2f, 3.0f, P);
            stroke(1.1f);
            R.set(4.9f, 9.3f, 8.9f, 14.9f);
            c.drawRoundRect(R, 1.3f, 1.7f, P);
            c.restore();
            stroke(1.45f);
            p.reset();
            p.moveTo(4.0f, 11.4f);
            p.cubicTo(1.8f, 12.0f, 1.9f, 15.1f, 4.1f, 15.1f);
            c.drawPath(p, P);
            c.restore();
        }
    }

    private static void drawOneplusBudsPro(Canvas c) {
        Path p = T;
        // OnePlus Buds Pro 2 / 3 & Buds 3 / 4: ergonomic shell tapering cleanly into dual-tone stem + metallic seam
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            stroke(1.5f);
            p.reset();
            p.moveTo(5.0f, 5.6f);
            p.cubicTo(8.1f, 5.0f, 10.2f, 7.0f, 9.6f, 10.8f);
            p.lineTo(9.1f, 18.8f);
            p.cubicTo(9.0f, 19.9f, 7.1f, 19.9f, 7.1f, 18.7f);
            p.lineTo(7.1f, 11.7f);
            p.cubicTo(5.3f, 11.8f, 4.2f, 10.7f, 4.1f, 8.8f);
            p.cubicTo(4.1f, 7.1f, 4.4f, 5.9f, 5.0f, 5.6f);
            p.close();
            c.drawPath(p, P);
            p.reset();
            p.moveTo(4.1f, 7.1f);
            p.cubicTo(1.7f, 7.6f, 1.7f, 10.9f, 4.2f, 11.0f);
            c.drawPath(p, P);
            // Crisp horizontal divider seam between glossy upper and matte lower stem
            stroke(1.25f);
            c.drawLine(7.1f, 15.1f, 9.3f, 15.1f, P);
            c.restore();
        }
    }

    private static void drawOneplusNordBuds(Canvas c) {
        Path p = T;
        // OnePlus Nord Buds 2 / 3 / 3 Pro: sculpted ovoid chamber + waterdrop-flared paddle stem + circular touch pad
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            stroke(1.5f);
            p.reset();
            p.moveTo(4.8f, 6.2f);
            p.cubicTo(7.8f, 5.2f, 10.1f, 7.2f, 9.4f, 10.8f);
            p.cubicTo(9.3f, 13.0f, 10.1f, 16.0f, 9.5f, 18.4f);
            p.cubicTo(9.1f, 20.1f, 6.6f, 20.1f, 6.4f, 18.3f);
            p.cubicTo(6.0f, 16.2f, 6.7f, 13.3f, 6.7f, 11.8f);
            p.cubicTo(4.8f, 11.7f, 3.8f, 10.3f, 4.0f, 8.2f);
            p.cubicTo(4.1f, 7.2f, 4.3f, 6.4f, 4.8f, 6.2f);
            p.close();
            c.drawPath(p, P);
            p.reset();
            p.moveTo(4.0f, 7.2f);
            p.cubicTo(1.7f, 7.8f, 1.7f, 10.9f, 4.1f, 11.1f);
            c.drawPath(p, P);
            stroke(1.1f);
            c.drawCircle(8.0f, 16.7f, 1.05f, P);
            c.restore();
        }
    }

    private static void drawOppoEncoX(Canvas c) {
        Path p = T;
        // Oppo Enco X2 / X3 / Enco Free4: sleek rounded housing curving smoothly inward into slender tapered leaf stem
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            stroke(1.5f);
            p.reset();
            p.moveTo(5.0f, 5.7f);
            p.cubicTo(8.3f, 5.0f, 10.4f, 7.2f, 9.8f, 11.0f);
            p.cubicTo(9.4f, 14.0f, 10.3f, 17.3f, 9.6f, 19.3f);
            p.cubicTo(9.2f, 20.3f, 8.1f, 20.1f, 7.9f, 18.8f);
            p.cubicTo(7.7f, 16.5f, 7.1f, 13.7f, 6.7f, 11.7f);
            p.cubicTo(4.9f, 11.6f, 3.9f, 10.2f, 4.0f, 8.2f);
            p.cubicTo(4.1f, 6.8f, 4.5f, 5.9f, 5.0f, 5.7f);
            p.close();
            c.drawPath(p, P);
            p.reset();
            p.moveTo(4.0f, 7.1f);
            p.cubicTo(1.7f, 7.6f, 1.7f, 10.8f, 4.1f, 10.9f);
            c.drawPath(p, P);
            fill();
            c.drawCircle(7.0f, 8.3f, 0.7f, P);
            c.restore();
        }
    }

    private static void drawOppoEncoAir(Canvas c) {
        Path p = T;
        // Oppo Enco Air 3 / 4: sculpted half-in-ear smooth open head + slender transparent-style droplet stem tilted outward
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            stroke(1.5f);
            p.reset();
            p.moveTo(6.3f, 5.1f);
            p.cubicTo(3.6f, 5.4f, 2.9f, 8.0f, 3.8f, 10.3f);
            p.cubicTo(4.5f, 11.7f, 6.0f, 11.5f, 6.8f, 11.3f);
            p.cubicTo(6.6f, 14.2f, 6.0f, 17.5f, 6.6f, 19.4f);
            p.cubicTo(7.0f, 20.4f, 8.2f, 20.1f, 8.3f, 18.7f);
            p.cubicTo(8.5f, 15.6f, 9.2f, 12.1f, 9.2f, 9.5f);
            p.cubicTo(9.1f, 6.7f, 8.0f, 4.9f, 6.3f, 5.1f);
            p.close();
            c.drawPath(p, P);
            stroke(1.05f);
            c.drawCircle(7.4f, 17.8f, 0.65f, P);
            c.restore();
        }
    }

    private static void drawVivoTws(Canvas c) {
        Path p = T;
        // Vivo TWS 3 / 4 / 5: fluid continuous S-wave teardrop body + slender relaxed stem + silicone nozzle
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            stroke(1.5f);
            p.reset();
            p.moveTo(5.0f, 5.9f);
            p.cubicTo(8.2f, 5.2f, 10.2f, 7.4f, 9.6f, 11.2f);
            p.cubicTo(9.3f, 13.6f, 9.4f, 16.8f, 8.9f, 19.1f);
            p.cubicTo(8.7f, 20.1f, 7.4f, 20.0f, 7.4f, 18.9f);
            p.cubicTo(7.4f, 16.4f, 7.2f, 13.5f, 6.5f, 11.8f);
            p.cubicTo(4.8f, 11.6f, 4.0f, 10.2f, 4.1f, 8.2f);
            p.cubicTo(4.2f, 6.9f, 4.5f, 6.1f, 5.0f, 5.9f);
            p.close();
            c.drawPath(p, P);
            p.reset();
            p.moveTo(4.1f, 7.3f);
            p.cubicTo(1.8f, 7.8f, 1.8f, 10.9f, 4.2f, 11.0f);
            c.drawPath(p, P);
            fill();
            c.drawCircle(7.0f, 8.4f, 0.7f, P);
            c.restore();
        }
    }

    private static void drawHuaweiFreebudsPro(Canvas c) {
        Path p = T;
        // Huawei FreeBuds Pro 2 / 3 / 4: geometric flat-sided piano-key rectangular prism stem + pinch notch
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            stroke(1.5f);
            p.reset();
            p.moveTo(4.9f, 5.6f);
            p.cubicTo(8.1f, 5.0f, 10.1f, 6.8f, 9.9f, 10.4f);
            p.lineTo(9.7f, 18.6f);
            p.cubicTo(9.7f, 19.4f, 9.2f, 19.6f, 8.4f, 19.6f);
            p.lineTo(7.5f, 19.6f);
            p.cubicTo(6.9f, 19.6f, 6.7f, 19.3f, 6.7f, 18.6f);
            p.lineTo(6.7f, 11.6f);
            p.cubicTo(5.0f, 11.6f, 4.1f, 10.4f, 4.1f, 8.6f);
            p.cubicTo(4.1f, 7.0f, 4.4f, 5.8f, 4.9f, 5.6f);
            p.close();
            c.drawPath(p, P);
            p.reset();
            p.moveTo(4.1f, 7.0f);
            p.cubicTo(1.7f, 7.5f, 1.7f, 10.7f, 4.2f, 10.9f);
            c.drawPath(p, P);
            stroke(1.1f);
            c.drawLine(8.3f, 11.8f, 8.3f, 18.0f, P);
            c.restore();
        }
    }

    private static void drawHuaweiFreebudsI(Canvas c) {
        Path p = T;
        // Huawei FreeBuds 6i / 5i / SE: smooth rounded in-ear oval dome + clean cylindrical tapering stem
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            stroke(1.5f);
            p.reset();
            p.moveTo(5.0f, 5.8f);
            p.cubicTo(8.2f, 5.0f, 10.2f, 7.0f, 9.7f, 11.1f);
            p.lineTo(9.3f, 18.6f);
            p.cubicTo(9.2f, 19.8f, 7.3f, 19.8f, 7.2f, 18.6f);
            p.lineTo(7.0f, 11.8f);
            p.cubicTo(5.1f, 11.8f, 4.1f, 10.5f, 4.1f, 8.7f);
            p.cubicTo(4.1f, 7.2f, 4.4f, 6.0f, 5.0f, 5.8f);
            p.close();
            c.drawPath(p, P);
            p.reset();
            p.moveTo(4.1f, 7.3f);
            p.cubicTo(1.7f, 7.7f, 1.7f, 10.9f, 4.2f, 11.1f);
            c.drawPath(p, P);
            c.restore();
        }
    }

    private static void drawHuaweiFreebudsDrop(Canvas c) {
        Path p = T;
        // Huawei FreeBuds 5 / 6: unmistakable pinched waist + bulbous liquid water-droplet tail
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            stroke(1.55f);
            p.reset();
            p.moveTo(4.2f, 8.4f);
            p.cubicTo(3.8f, 4.9f, 9.6f, 4.6f, 9.6f, 8.6f);
            p.cubicTo(9.6f, 11.1f, 7.6f, 12.0f, 8.4f, 14.4f);
            p.cubicTo(9.7f, 16.8f, 9.3f, 20.1f, 7.2f, 20.1f);
            p.cubicTo(5.1f, 20.1f, 4.7f, 16.7f, 6.1f, 14.2f);
            p.cubicTo(6.6f, 12.1f, 4.5f, 11.2f, 4.2f, 8.4f);
            p.close();
            c.drawPath(p, P);
            fill();
            c.drawCircle(6.7f, 8.0f, 0.75f, P);
            c.restore();
        }
    }

    private static void drawHuaweiFreeclip(Canvas c) {
        Path p = T;
        // Huawei FreeClip: C-Bridge open-ear earring cuff (Acoustic Ball + open C-Bridge + Comfort Bean)
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            stroke(1.55f);
            p.reset();
            p.moveTo(7.2f, 15.2f);
            p.cubicTo(2.9f, 15.2f, 2.5f, 5.8f, 7.6f, 5.8f);
            p.cubicTo(9.9f, 5.8f, 10.3f, 8.2f, 9.5f, 10.4f);
            c.drawPath(p, P);
            fill();
            c.drawCircle(7.4f, 15.2f, 2.45f, P);
            stroke(1.45f);
            R.set(7.4f, 8.1f, 10.3f, 12.0f);
            c.drawRoundRect(R, 1.45f, 1.45f, P);
            c.restore();
        }
    }

    private static void drawHuaweiFreearc(Canvas c) {
        Path p = T;
        // Huawei FreeArc (2025): 140 deg triangle C-curve open-ear hook sweeping into diagonal acoustic bean
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            stroke(1.5f);
            p.reset();
            p.moveTo(5.6f, 13.8f);
            p.cubicTo(3.4f, 11.0f, 3.6f, 5.4f, 7.4f, 4.8f);
            p.cubicTo(9.9f, 4.5f, 10.5f, 6.8f, 9.2f, 9.4f);
            c.drawPath(p, P);
            c.rotate(-24f, 6.7f, 15.8f);
            R.set(4.1f, 13.0f, 9.3f, 18.8f);
            c.drawRoundRect(R, 2.6f, 2.9f, P);
            stroke(1.05f);
            c.drawCircle(6.7f, 16.0f, 1.0f, P);
            c.restore();
        }
    }

    private static void drawHuaweiStudio(Canvas c) {
        Path p = T;
        // Huawei FreeBuds Studio: crisp cylindrical stainless wire rods entering centered flat rounded-rect cups
        stroke(1.45f);
        p.reset();
        p.moveTo(5.2f, 12.1f);
        p.cubicTo(5.2f, 5.0f, 8.0f, 3.1f, 12.0f, 3.1f);
        p.cubicTo(16.0f, 3.1f, 18.8f, 5.0f, 18.8f, 12.1f);
        c.drawPath(p, P);
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            stroke(1.55f);
            R.set(2.8f, 11.9f, 7.6f, 20.6f);
            c.drawRoundRect(R, 2.2f, 2.2f, P);
            stroke(1.05f);
            R.set(3.8f, 13.2f, 6.6f, 19.3f);
            c.drawRoundRect(R, 1.2f, 1.2f, P);
            c.restore();
        }
    }

    private static void drawNothingEar(Canvas c) {
        Path p = T;
        // Nothing Ear / Ear (a) / Ear (2) / CMF: compact pod + wider transparent square-pill stem with visible inner capsule
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            stroke(1.5f);
            p.reset();
            p.moveTo(4.9f, 5.8f);
            p.cubicTo(8.1f, 5.0f, 10.4f, 6.8f, 10.3f, 10.6f);
            p.lineTo(10.3f, 18.6f);
            p.cubicTo(10.3f, 19.8f, 6.7f, 19.8f, 6.7f, 18.6f);
            p.lineTo(6.7f, 11.6f);
            p.cubicTo(5.0f, 11.6f, 4.0f, 10.4f, 4.0f, 8.6f);
            p.cubicTo(4.0f, 7.1f, 4.4f, 6.0f, 4.9f, 5.8f);
            p.close();
            c.drawPath(p, P);
            p.reset();
            p.moveTo(4.0f, 7.1f);
            p.cubicTo(1.7f, 7.6f, 1.7f, 10.8f, 4.1f, 10.9f);
            c.drawPath(p, P);
            // Double-walled transparent inner capsule + circuit dot inside stem
            stroke(1.0f);
            R.set(7.65f, 11.9f, 9.35f, 16.4f);
            c.drawRoundRect(R, 0.7f, 0.7f, P);
            fill();
            c.drawCircle(8.5f, 17.8f, 0.7f, P);
            c.restore();
        }
    }

    private static void drawNothingEarOpen(Canvas c) {
        Path p = T;
        // Nothing Ear (open): swept silicone wire hook bridging rectangular transparent driver bar + rear balance tip
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            stroke(1.45f);
            p.reset();
            p.moveTo(6.0f, 12.8f);
            p.cubicTo(3.8f, 9.6f, 4.4f, 4.5f, 7.6f, 4.7f);
            p.cubicTo(9.8f, 4.9f, 10.2f, 7.6f, 9.2f, 10.4f);
            c.drawPath(p, P);
            fill();
            c.drawCircle(9.1f, 10.5f, 1.1f, P);
            c.rotate(-22f, 6.5f, 15.8f);
            stroke(1.5f);
            R.set(3.8f, 13.7f, 9.3f, 17.8f);
            c.drawRoundRect(R, 1.9f, 1.9f, P);
            fill();
            c.drawCircle(7.6f, 15.75f, 0.65f, P);
            c.restore();
        }
    }

    private static void drawNothingHeadphone(Canvas c) {
        Path p = T;
        // Nothing Headphone (1) 2025: brutalist rounded-square aluminum earcup baseplates + inner cassette pill dome
        stroke(1.6f);
        p.reset();
        p.moveTo(5.3f, 11.6f);
        p.cubicTo(5.3f, 4.9f, 8.1f, 3.1f, 12.0f, 3.1f);
        p.cubicTo(15.9f, 3.1f, 18.7f, 4.9f, 18.7f, 11.6f);
        c.drawPath(p, P);
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            stroke(1.55f);
            R.set(2.5f, 11.8f, 8.2f, 20.3f);
            c.drawRoundRect(R, 1.8f, 1.8f, P);
            stroke(1.1f);
            R.set(3.7f, 13.4f, 7.0f, 18.7f);
            c.drawRoundRect(R, 1.6f, 1.6f, P);
            c.restore();
        }
    }

    private static void drawBoseQcOver(Canvas c) {
        Path p = T;
        // Bose QuietComfort Ultra / QC / NC 700: broad cushioned arch + short stepped cylinder yokes + angled oval cups
        stroke(1.85f);
        p.reset();
        p.moveTo(4.9f, 9.6f);
        p.cubicTo(4.9f, 4.4f, 7.8f, 3.0f, 12.0f, 3.0f);
        p.cubicTo(16.2f, 3.0f, 19.1f, 4.4f, 19.1f, 9.6f);
        c.drawPath(p, P);
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            stroke(1.65f);
            c.drawLine(4.9f, 9.6f, 5.5f, 12.5f, P);
            c.rotate(-10f, 5.5f, 16.5f);
            stroke(1.55f);
            R.set(2.9f, 12.1f, 7.9f, 20.7f);
            c.drawRoundRect(R, 2.5f, 4.0f, P);
            stroke(1.1f);
            c.drawLine(4.6f, 14.3f, 4.6f, 18.6f, P);
            c.restore();
        }
    }

    private static void drawBoseQcEarbuds(Canvas c) {
        Path p = T;
        // Bose QuietComfort Ultra Earbuds / QC Earbuds: matte oval pod + distinctive curved top stability band
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            stroke(1.5f);
            p.reset();
            p.moveTo(4.0f, 11.0f);
            p.cubicTo(4.6f, 6.3f, 8.8f, 5.8f, 9.7f, 10.2f);
            c.drawPath(p, P);
            R.set(3.8f, 9.4f, 10.0f, 18.2f);
            c.drawRoundRect(R, 3.0f, 4.0f, P);
            p.reset();
            p.moveTo(3.8f, 12.2f);
            p.cubicTo(1.7f, 12.8f, 1.8f, 15.8f, 4.0f, 15.8f);
            c.drawPath(p, P);
            stroke(1.05f);
            c.drawLine(7.0f, 11.4f, 7.0f, 16.0f, P);
            c.restore();
        }
    }

    private static void drawSennheiserMomentum(Canvas c) {
        Path p = T;
        // Sennheiser Momentum 4 / Accentum: fabric headband + outer front rail gliding onto rounded oval cups + pivot disc
        stroke(1.8f);
        p.reset();
        p.moveTo(5.2f, 9.4f);
        p.cubicTo(5.2f, 4.3f, 8.1f, 3.0f, 12.0f, 3.0f);
        p.cubicTo(15.9f, 3.0f, 18.8f, 4.3f, 18.8f, 9.4f);
        c.drawPath(p, P);
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            stroke(1.25f);
            c.drawLine(5.2f, 9.4f, 5.3f, 12.2f, P);
            c.rotate(-5f, 5.3f, 16.4f);
            stroke(1.55f);
            R.set(2.9f, 12.1f, 7.7f, 20.6f);
            c.drawRoundRect(R, 2.4f, 3.9f, P);
            stroke(1.1f);
            c.drawCircle(5.3f, 14.3f, 1.15f, P);
            c.restore();
        }
    }

    private static void drawSennheiserMtw4(Canvas c) {
        Path p = T;
        // Sennheiser Momentum True Wireless 4 / CX: faceted squircle faceplate + concentric spun metallic disc + nozzle
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            stroke(1.55f);
            R.set(3.7f, 7.4f, 10.3f, 16.6f);
            c.drawRoundRect(R, 2.4f, 2.4f, P);
            stroke(1.05f);
            c.drawCircle(7.0f, 12.0f, 1.9f, P);
            stroke(1.45f);
            p.reset();
            p.moveTo(3.7f, 10.3f);
            p.cubicTo(1.7f, 10.9f, 1.7f, 14.0f, 3.8f, 14.1f);
            c.drawPath(p, P);
            c.restore();
        }
    }

    private static void drawPixelBuds(Canvas c) {
        Path p = T;
        // Google Pixel Buds Pro 2 / Pro / A: smooth circular Pixel pebble faceplate + compact top stabilizer wing bump
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            stroke(1.55f);
            c.drawCircle(6.9f, 12.6f, 3.55f, P);
            // Twist-to-adjust small wing bump along top-inner rim
            p.reset();
            p.moveTo(5.6f, 9.2f);
            p.cubicTo(6.4f, 7.1f, 9.1f, 7.2f, 9.7f, 9.8f);
            c.drawPath(p, P);
            p.reset();
            p.moveTo(3.5f, 11.4f);
            p.cubicTo(1.7f, 12.0f, 1.8f, 14.8f, 3.8f, 14.9f);
            c.drawPath(p, P);
            stroke(1.0f);
            c.drawCircle(6.9f, 12.6f, 1.6f, P);
            c.restore();
        }
    }

    private static void drawMarshallOver(Canvas c) {
        Path p = T;
        // Marshall Major V / Monitor III: padded arch + brass spring wire arms gripping iconic square earcups
        stroke(1.7f);
        p.reset();
        p.moveTo(5.2f, 9.8f);
        p.cubicTo(5.2f, 4.6f, 8.1f, 3.1f, 12.0f, 3.1f);
        p.cubicTo(15.9f, 3.1f, 18.8f, 4.6f, 18.8f, 9.8f);
        c.drawPath(p, P);
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            stroke(1.25f);
            c.drawLine(4.6f, 9.8f, 4.2f, 12.6f, P);
            c.drawLine(6.2f, 9.8f, 6.6f, 12.6f, P);
            stroke(1.55f);
            R.set(2.7f, 12.6f, 8.1f, 20.0f);
            c.drawRoundRect(R, 1.4f, 1.4f, P);
            fill();
            c.drawCircle(5.4f, 16.3f, 0.9f, P);
            c.restore();
        }
    }

    private static void drawDevicePhone(Canvas c) {
        // Tall bar smartphone with rounded frame, camera cutout & home gesture bar
        stroke(1.75f);
        R.set(6.8f, 2.6f, 17.2f, 21.4f);
        c.drawRoundRect(R, 2.5f, 2.5f, P);
        fill();
        R.set(10.3f, 4.4f, 13.7f, 5.4f);
        c.drawRoundRect(R, 0.5f, 0.5f, P);
        stroke(1.4f);
        c.drawLine(9.8f, 19.2f, 14.2f, 19.2f, P);
    }

    private static void drawDeviceFoldable(Canvas c) {
        // Book-style unfolded foldable with crisp center hinge line & dual screen creases
        stroke(1.75f);
        R.set(3.2f, 4.2f, 20.8f, 19.8f);
        c.drawRoundRect(R, 2.3f, 2.3f, P);
        stroke(1.25f);
        c.drawLine(12.0f, 4.4f, 12.0f, 19.6f, P);
        fill();
        R.set(11.1f, 3.3f, 12.9f, 5.0f);
        c.drawRoundRect(R, 0.6f, 0.6f, P);
        R.set(11.1f, 19.0f, 12.9f, 20.7f);
        c.drawRoundRect(R, 0.6f, 0.6f, P);
        c.drawCircle(17.8f, 6.2f, 0.7f, P);
    }

    private static void drawDeviceTablet(Canvas c) {
        // Wide tablet silhouette with camera dot & bottom bar
        stroke(1.75f);
        R.set(2.8f, 4.8f, 21.2f, 19.2f);
        c.drawRoundRect(R, 2.2f, 2.2f, P);
        fill();
        c.drawCircle(12.0f, 6.5f, 0.65f, P);
        stroke(1.3f);
        c.drawLine(9.5f, 17.3f, 14.5f, 17.3f, P);
    }

    private static void drawDevicePc(Canvas c) {
        // Desktop monitor display + neck & horizontal stand base
        stroke(1.75f);
        R.set(2.8f, 3.6f, 21.2f, 16.0f);
        c.drawRoundRect(R, 2.1f, 2.1f, P);
        c.drawLine(12.0f, 16.0f, 12.0f, 19.6f, P);
        c.drawLine(7.6f, 20.0f, 16.4f, 20.0f, P);
    }

    private static void drawDeviceTv(Canvas c) {
        // wide screen on two short feet
        stroke(1.75f);
        R.set(2.4f, 4.6f, 21.6f, 16.8f);
        c.drawRoundRect(R, 2.1f, 2.1f, P);
        c.drawLine(7.4f, 19.8f, 8.2f, 16.8f, P);
        c.drawLine(16.6f, 19.8f, 15.8f, 16.8f, P);
    }

    private static void drawCast(Canvas c) {
        // screen with the corner signal arcs (Google Cast)
        stroke(1.8f);
        android.graphics.Path cp = new android.graphics.Path();
        cp.moveTo(3.2f, 8.2f); cp.lineTo(3.2f, 5.8f);
        cp.quadTo(3.2f, 4.2f, 4.8f, 4.2f); cp.lineTo(19.2f, 4.2f);
        cp.quadTo(20.8f, 4.2f, 20.8f, 5.8f); cp.lineTo(20.8f, 18.2f);
        cp.quadTo(20.8f, 19.8f, 19.2f, 19.8f); cp.lineTo(13.6f, 19.8f);
        c.drawPath(cp, P);
        R.set(3.2f - 8.4f, 19.8f - 8.4f, 3.2f + 8.4f, 19.8f + 8.4f);
        c.drawArc(R, -90f, 90f, false, P);
        R.set(3.2f - 4.8f, 19.8f - 4.8f, 3.2f + 4.8f, 19.8f + 4.8f);
        c.drawArc(R, -90f, 90f, false, P);
        fill();
        c.drawCircle(3.6f, 19.4f, 1.3f, P);
    }

    private static void drawDeviceWatch(Canvas c) {
        // Round smartwatch with top/bottom lugs & side crown
        stroke(1.75f);
        c.drawCircle(12.0f, 12.0f, 5.8f, P);
        c.drawLine(9.0f, 6.6f, 9.5f, 3.0f, P);
        c.drawLine(15.0f, 6.6f, 14.5f, 3.0f, P);
        c.drawLine(9.0f, 17.4f, 9.5f, 21.0f, P);
        c.drawLine(15.0f, 17.4f, 14.5f, 21.0f, P);
        c.drawLine(17.9f, 10.6f, 19.3f, 10.6f, P);
        stroke(1.5f);
        c.drawLine(12.0f, 9.4f, 12.0f, 12.2f, P);
        c.drawLine(12.0f, 12.2f, 14.0f, 13.4f, P);
    }

    private static void drawAirpodsClassic(Canvas c) {
        // B1A1: one solid AirPods glyph for the whole earbud family — round heads tipped inward, stems down
        fill();
        for (int s = 0; s < 2; s++) {
            c.save();
            if (s == 1) c.scale(-1f, 1f, 12f, 12f);
            c.rotate(-8f, 7.6f, 12f);
            c.drawOval(4.0f, 4.2f, 10.9f, 10.4f, P);
            R.set(7.4f, 7.6f, 10.3f, 20.0f);
            c.drawRoundRect(R, 1.45f, 1.45f, P);
            // ear tip, a small bulb pointing to the middle
            c.drawCircle(10.6f, 6.6f, 1.55f, P);
            c.restore();
        }
    }

    private static void drawTranslate(Canvas c) {
        Path p = T;
        // 文 / A tile pair
        stroke(1.7f);
        p.moveTo(3.2f, 5.6f); p.lineTo(11.6f, 5.6f); c.drawPath(p, P);
        c.drawLine(7.4f, 3.4f, 7.4f, 5.6f, P);
        p.reset(); p.moveTo(10.2f, 5.6f); p.cubicTo(9.4f, 9.4f, 7.0f, 12.4f, 3.6f, 14.0f); c.drawPath(p, P);
        p.reset(); p.moveTo(5.6f, 8.6f); p.cubicTo(6.8f, 10.8f, 8.6f, 12.2f, 10.8f, 13.0f); c.drawPath(p, P);
        p.reset(); p.moveTo(12.2f, 20.6f); p.lineTo(16.4f, 10.2f); p.lineTo(20.6f, 20.6f); c.drawPath(p, P);
        c.drawLine(13.6f, 17.2f, 19.2f, 17.2f, P);
    }

    private static void drawRomanize(Canvas c) {
        Path p = T;
        // "Aa" with an underline (pronunciation in Latin script)
        stroke(1.8f);
        p.moveTo(2.8f, 17.6f); p.lineTo(7.4f, 5.4f); p.lineTo(12.0f, 17.6f); c.drawPath(p, P);
        c.drawLine(4.4f, 13.4f, 10.4f, 13.4f, P);
        c.drawCircle(17.0f, 14.4f, 3.3f, P);
        c.drawLine(20.3f, 10.8f, 20.3f, 17.7f, P);
        stroke(1.4f);
        c.drawLine(3.2f, 20.8f, 20.8f, 20.8f, P);
    }

    private static void drawShare(Canvas c) {
        Path p = T;
        stroke(1.8f);
        p.moveTo(8.4f, 9.4f); p.lineTo(6.2f, 9.4f); p.lineTo(6.2f, 20.4f); p.lineTo(17.8f, 20.4f); p.lineTo(17.8f, 9.4f); p.lineTo(15.6f, 9.4f);
        P.setPathEffect(ROUND2); c.drawPath(p, P); P.setPathEffect(null);
        c.drawLine(12f, 3.2f, 12f, 14.2f, P);
        p.reset(); p.moveTo(8.6f, 6.4f); p.lineTo(12f, 3.0f); p.lineTo(15.4f, 6.4f); c.drawPath(p, P);
    }

    private static void drawDislike(Canvas c) {
        Path p = T;
        // broken heart
        stroke(1.8f);
        p.moveTo(12f, 20.2f);
        p.cubicTo(5.6f, 15.6f, 2.8f, 12.4f, 2.8f, 8.6f);
        p.cubicTo(2.8f, 5.6f, 5.0f, 3.6f, 7.6f, 3.6f);
        p.cubicTo(9.4f, 3.6f, 10.9f, 4.6f, 12f, 6.0f);
        p.lineTo(10.4f, 9.6f); p.lineTo(13.2f, 12.2f); p.lineTo(11.4f, 15.6f);
        c.drawPath(p, P);
        p.reset();
        p.moveTo(13.4f, 5.0f);
        p.cubicTo(14.4f, 4.1f, 15.4f, 3.6f, 16.4f, 3.6f);
        p.cubicTo(19.0f, 3.6f, 21.2f, 5.6f, 21.2f, 8.6f);
        p.cubicTo(21.2f, 12.4f, 18.4f, 15.6f, 12.8f, 19.6f);
        c.drawPath(p, P);
    }

    private static void drawSparkle(Canvas c) {
        Path p = T;
        fill();
        p.moveTo(10f, 3f); p.quadTo(11f, 10f, 17.5f, 11.5f); p.quadTo(11f, 13f, 10f, 20.5f); p.quadTo(9f, 13f, 2.5f, 11.5f); p.quadTo(9f, 10f, 10f, 3f); p.close();
        c.drawPath(p, P);
        p.reset();
        p.moveTo(18f, 2.6f); p.quadTo(18.5f, 5.2f, 21f, 5.8f); p.quadTo(18.5f, 6.4f, 18f, 9f); p.quadTo(17.5f, 6.4f, 15f, 5.8f); p.quadTo(17.5f, 5.2f, 18f, 2.6f); p.close();
        c.drawPath(p, P);
    }

    private static void drawRadio(Canvas c) {
        fill();
        c.drawCircle(12f, 12f, 1.9f, P);
        stroke(1.8f);
        R.set(7.6f, 7.6f, 16.4f, 16.4f);
        c.drawArc(R, -50, 100, false, P); c.drawArc(R, 130, 100, false, P);
        R.set(3.6f, 3.6f, 20.4f, 20.4f);
        c.drawArc(R, -48, 96, false, P); c.drawArc(R, 132, 96, false, P);
    }

    private static void drawPlayNext(Canvas c, int id) {
        Path p = T;
        stroke(1.8f);
        float x0 = 8.4f;
        c.drawLine(x0, 6.4f, 21f, 6.4f, P);
        c.drawLine(x0, 11.6f, 21f, 11.6f, P);
        c.drawLine(x0, 16.8f, 21f, 16.8f, P);
        fill();
        p.reset();
        float ty = id == PLAY_NEXT ? 6.4f : 16.8f;
        p.moveTo(2.6f, ty - 2.6f); p.lineTo(6.6f, ty); p.lineTo(2.6f, ty + 2.6f); p.close();
        c.drawPath(p, P);
    }

    private static void drawTrash(Canvas c) {
        Path p = T;
        stroke(1.8f);
        c.drawLine(3.6f, 6.0f, 20.4f, 6.0f, P);
        R.set(9.0f, 2.8f, 15.0f, 6.0f);
        c.drawRoundRect(R, 1.2f, 1.2f, P);
        p.moveTo(5.6f, 6.0f); p.lineTo(6.8f, 19.6f); p.quadTo(7.0f, 21f, 8.4f, 21f); p.lineTo(15.6f, 21f); p.quadTo(17.0f, 21f, 17.2f, 19.6f); p.lineTo(18.4f, 6.0f);
        c.drawPath(p, P);
        c.drawLine(10.0f, 10.0f, 10.2f, 17.2f, P);
        c.drawLine(14.0f, 10.0f, 13.8f, 17.2f, P);
    }

    private static void drawMic(Canvas c) {
        Path p = T;
        stroke(1.8f);
        c.drawCircle(15.4f, 8.6f, 4.6f, P);
        p.moveTo(12.2f, 11.8f); p.lineTo(4.2f, 19.6f); p.lineTo(5.0f, 20.4f); p.lineTo(12.8f, 12.4f);
        c.drawPath(p, P);
        c.drawLine(12.4f, 5.6f, 18.4f, 11.6f, P);
    }

    private static void drawSleep(Canvas c) {
        Path p = T;
        stroke(1.8f);
        p.moveTo(17.6f, 15.4f);
        p.cubicTo(16.0f, 18.6f, 12.2f, 20.4f, 8.4f, 19.2f);
        p.cubicTo(4.6f, 18.0f, 2.8f, 13.8f, 4.0f, 9.9f);
        p.cubicTo(4.9f, 7.0f, 7.4f, 5.2f, 10.2f, 5.0f);
        p.cubicTo(8.6f, 7.4f, 8.7f, 10.8f, 10.8f, 13.0f);
        p.cubicTo(12.7f, 15.0f, 15.4f, 15.7f, 17.6f, 15.4f);
        c.drawPath(p, P);
        stroke(1.5f);
        p.reset(); p.moveTo(14.2f, 3.2f); p.lineTo(17.4f, 3.2f); p.lineTo(14.2f, 6.6f); p.lineTo(17.4f, 6.6f); c.drawPath(p, P);
        p.reset(); p.moveTo(18.6f, 8.0f); p.lineTo(21.0f, 8.0f); p.lineTo(18.6f, 10.6f); p.lineTo(21.0f, 10.6f); c.drawPath(p, P);
    }

    private static void drawAutomix(Canvas c) {
        stroke(1.9f);
        float[] hs = {4f, 9f, 14f, 7f, 16f, 10f, 5f};
        for (int i = 0; i < hs.length; i++) {
            float x = 3.0f + i * 3.0f;
            c.drawLine(x, 12f - hs[i] / 2f, x, 12f + hs[i] / 2f, P);
        }
    }

    private static void drawPlus(Canvas c) {
        stroke(2.1f);
        c.drawLine(12f, 4.6f, 12f, 19.4f, P);
        c.drawLine(4.6f, 12f, 19.4f, 12f, P);
    }

    private static void drawSort(Canvas c) {
        stroke(2.1f);
        c.drawLine(4f, 6.8f, 20f, 6.8f, P);
        c.drawLine(4f, 12f, 15.4f, 12f, P);
        c.drawLine(4f, 17.2f, 10.6f, 17.2f, P);
    }

    private static void drawMoreVert(Canvas c) {
        fill();
        c.drawCircle(12f, 5.2f, 1.9f, P);
        c.drawCircle(12f, 12f, 1.9f, P);
        c.drawCircle(12f, 18.8f, 1.9f, P);
    }

    private static void drawLyricSource(Canvas c) {
        stroke(1.9f);
        // Stacked layers representing lyrics providers
        Path p = T;
        p.reset();
        p.moveTo(12f, 4.2f); p.lineTo(20.2f, 8.6f); p.lineTo(12f, 13.0f); p.lineTo(3.8f, 8.6f); p.close();
        c.drawPath(p, P);
        p.reset();
        p.moveTo(4.0f, 12.8f); p.lineTo(12f, 17.0f); p.lineTo(20.0f, 12.8f);
        c.drawPath(p, P);
        p.reset();
        p.moveTo(4.0f, 16.6f); p.lineTo(12f, 20.8f); p.lineTo(20.0f, 16.6f);
        c.drawPath(p, P);
    }

    private static void drawLabs(Canvas c) {
        stroke(1.9f);
        // Erlenmeyer flask
        Path p = T;
        p.reset();
        p.moveTo(9.2f, 3.8f); p.lineTo(14.8f, 3.8f);
        c.drawPath(p, P);
        p.reset();
        p.moveTo(10.0f, 3.8f); p.lineTo(10.0f, 9.4f);
        p.lineTo(4.6f, 18.8f); p.quadTo(4.2f, 20.2f, 5.8f, 20.2f);
        p.lineTo(18.2f, 20.2f); p.quadTo(19.8f, 20.2f, 19.4f, 18.8f);
        p.lineTo(14.0f, 9.4f); p.lineTo(14.0f, 3.8f);
        c.drawPath(p, P);
        c.drawLine(7.6f, 15.0f, 16.4f, 15.0f, P);
    }

    private static void drawPlaylistAdd(Canvas c) {
        stroke(1.8f);
        c.drawLine(3.2f, 12.4f, 20.8f, 12.4f, P);
        c.drawLine(3.2f, 17.6f, 20.8f, 17.6f, P);
        c.drawLine(12.4f, 7.2f, 20.8f, 7.2f, P);
        c.drawLine(6.6f, 3.4f, 6.6f, 10.0f, P);
        c.drawLine(3.3f, 6.7f, 9.9f, 6.7f, P);
    }

    private static void drawAlbumStack(Canvas c) {
        stroke(1.8f);
        R.set(5.2f, 8.0f, 18.8f, 21.0f);
        c.drawRoundRect(R, 2.4f, 2.4f, P);
        c.drawLine(7.0f, 5.4f, 17.0f, 5.4f, P);
        c.drawLine(8.8f, 2.9f, 15.2f, 2.9f, P);
    }

    private static void drawVideoCam(Canvas c) {
        Path p = T;
        stroke(1.8f);
        R.set(2.8f, 6.4f, 15.6f, 17.6f);
        c.drawRoundRect(R, 2.6f, 2.6f, P);
        p.moveTo(15.6f, 10.4f); p.lineTo(21.2f, 7.2f); p.lineTo(21.2f, 16.8f); p.lineTo(15.6f, 13.6f);
        P.setPathEffect(ROUND1); c.drawPath(p, P); P.setPathEffect(null);
    }

    /** Small reusable icon view; supports an animated swap (scale-through) between two icons. */
    static final class IconView extends View {
        int icon, color;
        float sizeDp;
        /** Draws in place of the icon (the G style's moving glyphs). */
        OneMotion.Face face;
        private int pendingIcon = -1;
        private float swap = 1f;

        IconView(Context c, int icon, float sizeDp, int color) {
            super(c);
            this.icon = icon;
            this.sizeDp = sizeDp;
            this.color = color;
        }

        void set(int newIcon, boolean animate) {
            if (newIcon == icon && pendingIcon < 0) return;
            if (!animate || !isAttachedToWindow()) { icon = newIcon; pendingIcon = -1; invalidate(); return; }
            pendingIcon = newIcon;
            Ui.animate(0f, 1f, 260, Ui.STANDARD, a -> {
                float t = (float) a.getAnimatedValue();
                if (t >= 0.5f && pendingIcon >= 0) { icon = pendingIcon; pendingIcon = -1; }
                swap = t < 0.5f ? 1f - t * 2f * 0.6f : 0.4f + (t - 0.5f) * 2f * 0.6f;
                invalidate();
            });
        }

        void setColor(int c) { if (c == color) return; color = c; invalidate(); }

        @Override protected void onDraw(Canvas c) {
            float s = Ui.dpf(sizeDp) * swap;
            if (face != null) { face.draw(c, getWidth() / 2f, getHeight() / 2f, Ui.dpf(sizeDp), color); return; }
            Icons.draw(c, icon, getWidth() / 2f, getHeight() / 2f, s, color);
        }
    }
}
