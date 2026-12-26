package com.oneuibook.prism;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.View;
import android.widget.RemoteViews;

import java.util.ArrayList;
import java.util.List;

/**
 * Clear Liquid Glass home-screen widget for Prism Music:
 * - Current track artwork, title, inline platform badge + artist, luminous scrubber
 * - 5-button transport row (Like, Prev, Play/Pause, Next, Queue)
 * - Up to 3 "다음 재생" (Playing Next) rows with platform badges
 */
public final class PrismWidget extends AppWidgetProvider {
    static final String ACTION_TOGGLE = "com.oneuibook.prism.WIDGET_TOGGLE";
    static final String ACTION_NEXT = "com.oneuibook.prism.WIDGET_NEXT";
    static final String ACTION_PREV = "com.oneuibook.prism.WIDGET_PREV";
    static final String ACTION_LIKE = "com.oneuibook.prism.WIDGET_LIKE";

    private static long lastRefreshMs;
    private static boolean refreshQueued;

    @Override public void onUpdate(Context context, AppWidgetManager mgr, int[] appWidgetIds) {
        placed = null;
        RemoteViews rv = buildRemoteViews(context);
        for (int id : appWidgetIds) {
            mgr.updateAppWidget(id, rv);
        }
    }

    @Override public void onDeleted(Context context, int[] appWidgetIds) { placed = null; }

    /**
     * Transport actions live in a NON-exported receiver: the widget provider itself must stay exported for the launcher, so
     * an explicit intent from any other app would otherwise reach these handlers. PendingIntents below come from Prism's own UID.
     */
    public static final class ActionReceiver extends android.content.BroadcastReceiver {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent == null || intent.getAction() == null) return;
            if (Player.track == null && ACTION_TOGGLE.equals(intent.getAction())) {   // the library is read first: keep the process until then
                PendingResult busy = goAsync();
                if (busy != null) Spotify.MAIN.postDelayed(busy::finish, 6000);
            }
            handleAction(context, intent.getAction());
        }
    }

    static void handleAction(Context context, String act) {
        if (ACTION_TOGGLE.equals(act)) {
            SessionState.playPause(context, () -> openMain(context));
            refreshAll(context);
        } else if (ACTION_NEXT.equals(act)) {
            if (Player.track != null || Player.hasDevice) Player.next();
            refreshAll(context);
        } else if (ACTION_PREV.equals(act)) {
            if (Player.track != null || Player.hasDevice) Player.prev();
            refreshAll(context);
        } else if (ACTION_LIKE.equals(act)) {
            if (Player.track != null && !Player.local()) Player.toggleLike();
            refreshAll(context);
        }
    }

    private static void openMain(Context c) {
        try {
            Intent i = new Intent(c, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            c.startActivity(i);
        } catch (Throwable ignored) {}
    }

    /**
     * B1B5 battery: playback reports arrive every second or two, and each one rebuilt every widget with its covers
     * and sent it to the home screen, even with the screen off or with no Prism widget placed at all. Now nothing is
     * built while the screen is off (the widget is brought up to date the moment it comes on) or while no widget is
     * placed (placing one calls onUpdate, which forgets that answer).
     */
    static volatile Boolean placed;
    static boolean staleWhileOff;
    private static android.content.BroadcastReceiver screenOnRx;

    private static boolean screenOn(Context c) {
        try {
            android.os.PowerManager pm = (android.os.PowerManager) c.getSystemService(Context.POWER_SERVICE);
            return pm == null || pm.isInteractive();
        } catch (Throwable ignored) { return true; }
    }

    private static synchronized void refreshWhenScreenOn(Context c) {
        staleWhileOff = true;
        if (screenOnRx != null) return;
        final Context app = c.getApplicationContext();
        screenOnRx = new android.content.BroadcastReceiver() {
            @Override public void onReceive(Context ctx, Intent intent) {
                boolean stale;
                synchronized (PrismWidget.class) { stale = staleWhileOff; staleWhileOff = false; }
                if (stale) refreshAll(app);
            }
        };
        try {
            android.content.IntentFilter f = new android.content.IntentFilter(Intent.ACTION_SCREEN_ON);
            if (android.os.Build.VERSION.SDK_INT >= 33) app.registerReceiver(screenOnRx, f, Context.RECEIVER_NOT_EXPORTED);
            else app.registerReceiver(screenOnRx, f);
        } catch (Throwable ignored) { screenOnRx = null; }
    }

    static void refreshThrottled(Context c) {
        if (c == null) return;
        if (Boolean.FALSE.equals(placed)) return;
        if (!screenOn(c)) { refreshWhenScreenOn(c); return; }
        long now = SystemClock.elapsedRealtime();
        long wait = lastRefreshMs + 1500L - now;
        if (wait > 0) {
            // B1D2: the last change (a pause right after a skip) must not be the one that gets lost
            if (refreshQueued) return;
            refreshQueued = true;
            Context app = c.getApplicationContext();
            Spotify.MAIN.postDelayed(() -> { refreshQueued = false; refreshThrottled(app); }, wait);
            return;
        }
        lastRefreshMs = now;
        refreshAll(c);
    }

    public static final class Mini extends AppWidgetProvider {
        @Override public void onDeleted(Context context, int[] appWidgetIds) { placed = null; }
        @Override public void onUpdate(Context context, AppWidgetManager mgr, int[] appWidgetIds) {
            placed = null;
            RemoteViews rv = buildMiniRemoteViews(context);
            for (int id : appWidgetIds) mgr.updateAppWidget(id, rv);
        }
    }

    public static final class Card extends AppWidgetProvider {
        @Override public void onDeleted(Context context, int[] appWidgetIds) { placed = null; }
        @Override public void onUpdate(Context context, AppWidgetManager mgr, int[] appWidgetIds) {
            placed = null;
            RemoteViews rv = buildCardRemoteViews(context);
            for (int id : appWidgetIds) mgr.updateAppWidget(id, rv);
        }
    }

    static void refreshAll(Context c) {
        if (c == null) return;
        try {
            AppWidgetManager mgr = AppWidgetManager.getInstance(c);
            if (mgr == null) return;
            int[] ids = mgr.getAppWidgetIds(new ComponentName(c, PrismWidget.class));
            if (ids != null && ids.length > 0) mgr.updateAppWidget(ids, buildRemoteViews(c));
            int[] miniIds = mgr.getAppWidgetIds(new ComponentName(c, Mini.class));
            if (miniIds != null && miniIds.length > 0) mgr.updateAppWidget(miniIds, buildMiniRemoteViews(c));
            int[] cardIds = mgr.getAppWidgetIds(new ComponentName(c, Card.class));
            if (cardIds != null && cardIds.length > 0) mgr.updateAppWidget(cardIds, buildCardRemoteViews(c));
            placed = (ids != null && ids.length > 0) || (miniIds != null && miniIds.length > 0) || (cardIds != null && cardIds.length > 0);
        } catch (Throwable ignored) {}
    }

    private static void applyStyle(Context c, RemoteViews views) {
        android.content.SharedPreferences p = MainActivity.prefs(c);
        String style = p.getString("player_style", "prism");
        String theme = p.getString("theme", "system");
        boolean isE = "google".equals(style);
        boolean isG = "oneui".equals(style);
        boolean dark;
        if ("dark".equals(theme)) dark = true;
        else if ("light".equals(theme)) dark = false;
        else if (isE) dark = true;
        else dark = (c.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        int bg = R.drawable.widget_glass_bg;
        if (isE) bg = dark ? R.drawable.widget_bg_android_dark : R.drawable.widget_bg_android_light;
        else if (isG) bg = dark ? R.drawable.widget_bg_oneui_dark : R.drawable.widget_bg_oneui_light;
        views.setInt(R.id.pm_root, "setBackgroundResource", bg);
        if ((isE || isG) && !dark) {
            views.setTextColor(R.id.pm_title, 0xFF14161A);
            views.setTextColor(R.id.pm_artist, 0xFF5A6070);
        } else {
            views.setTextColor(R.id.pm_title, 0xFFFFFFFF);
            views.setTextColor(R.id.pm_artist, 0xCCF0F4FA);
        }
    }

    static RemoteViews buildMiniRemoteViews(Context c) {
        RemoteViews views = new RemoteViews(c.getPackageName(), R.layout.widget_prism_mini);
        applyStyle(c, views);
        Player.Track current = Player.track;
        views.setOnClickPendingIntent(R.id.pm_root, openPlayerIntent(c, 420, false, -1));
        views.setOnClickPendingIntent(R.id.pm_header, openPlayerIntent(c, 421, false, -1));
        views.setOnClickPendingIntent(R.id.pm_prev, actionIntent(c, 422, ACTION_PREV));
        views.setOnClickPendingIntent(R.id.pm_play, actionIntent(c, 423, ACTION_TOGGLE));
        views.setOnClickPendingIntent(R.id.pm_next, actionIntent(c, 424, ACTION_NEXT));
        if (current != null) {
            views.setTextViewText(R.id.pm_title, current.name == null || current.name.isEmpty() ? c.getString(R.string.app_name) : current.name);
            views.setTextViewText(R.id.pm_artist, current.artist == null ? "" : current.artist);
            Bitmap rawArt = Img.cached(current.art);
            if (rawArt == null) rawArt = Img.cached(current.artSmall);
            Bitmap rounded = roundBitmap(rawArt, 112, 20);
            if (rounded != null) views.setImageViewBitmap(R.id.pm_art, rounded);
            else views.setImageViewResource(R.id.pm_art, R.drawable.ic_stat_note);
        } else {
            views.setTextViewText(R.id.pm_title, c.getString(R.string.app_name));
            views.setTextViewText(R.id.pm_artist, c.getString(R.string.widget_prism_desc));
            views.setImageViewResource(R.id.pm_art, R.drawable.ic_stat_note);
        }
        views.setImageViewResource(R.id.pm_play, Player.playing ? R.drawable.ic_stat_pause : R.drawable.ic_stat_play);
        return views;
    }

    static RemoteViews buildCardRemoteViews(Context c) {
        RemoteViews views = new RemoteViews(c.getPackageName(), R.layout.widget_prism_card);
        applyStyle(c, views);
        Player.Track current = Player.track;
        views.setOnClickPendingIntent(R.id.pm_root, openPlayerIntent(c, 430, false, -1));
        views.setOnClickPendingIntent(R.id.pm_header, openPlayerIntent(c, 431, false, -1));
        views.setOnClickPendingIntent(R.id.pm_queue, openPlayerIntent(c, 432, true, -1));
        views.setOnClickPendingIntent(R.id.pm_like, actionIntent(c, 433, ACTION_LIKE));
        views.setOnClickPendingIntent(R.id.pm_prev, actionIntent(c, 434, ACTION_PREV));
        views.setOnClickPendingIntent(R.id.pm_play, actionIntent(c, 435, ACTION_TOGGLE));
        views.setOnClickPendingIntent(R.id.pm_next, actionIntent(c, 436, ACTION_NEXT));
        if (current != null) {
            views.setTextViewText(R.id.pm_title, current.name == null || current.name.isEmpty() ? c.getString(R.string.app_name) : current.name);
            views.setTextViewText(R.id.pm_artist, current.artist == null ? "" : current.artist);
            views.setImageViewResource(R.id.pm_src_ic, sourceDrawable(UnifiedPlaylist.sourceOf(current)));
            views.setViewVisibility(R.id.pm_src_ic, View.VISIBLE);
            Bitmap rawArt = Img.cached(current.art);
            if (rawArt == null) rawArt = Img.cached(current.artSmall);
            Bitmap rounded = roundBitmap(rawArt, 128, 22);
            if (rounded != null) views.setImageViewBitmap(R.id.pm_art, rounded);
            else views.setImageViewResource(R.id.pm_art, R.drawable.ic_stat_note);
            long pos = Player.position();
            long dur = current.duration;
            int prog = dur > 0 ? Math.min(1000, Math.max(0, (int) Math.round((pos * 1000.0) / dur))) : 0;
            views.setProgressBar(R.id.pm_progress, 1000, prog, false);
        } else {
            views.setTextViewText(R.id.pm_title, c.getString(R.string.app_name));
            views.setTextViewText(R.id.pm_artist, c.getString(R.string.widget_prism_desc));
            views.setViewVisibility(R.id.pm_src_ic, View.GONE);
            views.setImageViewResource(R.id.pm_art, R.drawable.ic_stat_note);
            views.setProgressBar(R.id.pm_progress, 1000, 0, false);
        }
        views.setImageViewResource(R.id.pm_play, Player.playing ? R.drawable.ic_stat_pause : R.drawable.ic_stat_play);
        views.setImageViewResource(R.id.pm_like, Player.liked ? R.drawable.ic_w_star_fill : R.drawable.ic_w_star);
        return views;
    }

    static List<Player.Track> upcomingQueue() {
        // Prism's own engines know their place, also when a song is in the queue twice
        if (Player.track != null && TrackActions.ownQueue()) return new ArrayList<>(TrackActions.upcoming());
        List<Player.Track> all = new ArrayList<>(Player.activeQueue);
        if (Player.track == null || Player.track.uri == null) return all;
        int curIdx = -1;
        for (int i = 0; i < all.size(); i++) {
            Player.Track t = all.get(i);
            if (t != null && Player.track.uri.equals(t.uri)) {
                curIdx = i;
                break;
            }
        }
        if (curIdx >= 0) {
            return new ArrayList<>(all.subList(curIdx + 1, all.size()));
        }
        List<Player.Track> out = new ArrayList<>();
        for (Player.Track t : all) {
            if (t != null && !Player.track.uri.equals(t.uri)) out.add(t);
        }
        return out;
    }

    static RemoteViews buildRemoteViews(Context c) {
        RemoteViews views = new RemoteViews(c.getPackageName(), R.layout.widget_prism);
        applyStyle(c, views);
        Player.Track current = Player.track;

        views.setOnClickPendingIntent(R.id.pm_root, openPlayerIntent(c, 400, false, -1));
        views.setOnClickPendingIntent(R.id.pm_header, openPlayerIntent(c, 401, false, -1));
        views.setOnClickPendingIntent(R.id.pm_queue, openPlayerIntent(c, 402, true, -1));

        views.setOnClickPendingIntent(R.id.pm_like, actionIntent(c, 410, ACTION_LIKE));
        views.setOnClickPendingIntent(R.id.pm_prev, actionIntent(c, 411, ACTION_PREV));
        views.setOnClickPendingIntent(R.id.pm_play, actionIntent(c, 412, ACTION_TOGGLE));
        views.setOnClickPendingIntent(R.id.pm_next, actionIntent(c, 413, ACTION_NEXT));

        if (current != null) {
            showCurrent(views, current, c);
        } else {
            views.setTextViewText(R.id.pm_title, c.getString(R.string.app_name));
            views.setTextViewText(R.id.pm_artist, c.getString(R.string.widget_empty));
            views.setViewVisibility(R.id.pm_src_ic, View.GONE);
            views.setImageViewResource(R.id.pm_art, R.drawable.ic_stat_note);
            views.setTextViewText(R.id.pm_time_cur, "0:00");
            views.setTextViewText(R.id.pm_time_dur, "0:00");
            views.setProgressBar(R.id.pm_progress, 1000, 0, false);
            views.setImageViewResource(R.id.pm_play, R.drawable.ic_stat_play);
            views.setImageViewResource(R.id.pm_like, R.drawable.ic_w_star);
        }

        showQueueRows(views, c);
        return views;
    }

    private static void showCurrent(RemoteViews views, Player.Track current, Context c) {
        views.setTextViewText(R.id.pm_title, current.name == null || current.name.isEmpty() ? c.getString(R.string.app_name) : current.name);
        views.setTextViewText(R.id.pm_artist, current.artist == null ? "" : current.artist);
        views.setImageViewResource(R.id.pm_src_ic, sourceDrawable(UnifiedPlaylist.sourceOf(current)));
        views.setViewVisibility(R.id.pm_src_ic, View.VISIBLE);

        Bitmap rawArt = Img.cached(current.art);
        if (rawArt == null) rawArt = Img.cached(current.artSmall);
        Bitmap rounded = roundBitmap(rawArt, 128, 22);
        if (rounded != null) {
            views.setImageViewBitmap(R.id.pm_art, rounded);
        } else {
            views.setImageViewResource(R.id.pm_art, R.drawable.ic_stat_note);
        }

        long pos = Player.position();
        long dur = current.duration;
        int prog = dur > 0 ? Math.min(1000, Math.max(0, (int) Math.round((pos * 1000.0) / dur))) : 0;
        views.setTextViewText(R.id.pm_time_cur, Ui.time(pos));
        views.setTextViewText(R.id.pm_time_dur, dur > 0 ? Ui.time(dur) : "--:--");
        views.setProgressBar(R.id.pm_progress, 1000, prog, false);
        views.setImageViewResource(R.id.pm_play, Player.playing ? R.drawable.ic_stat_pause : R.drawable.ic_stat_play);
        views.setImageViewResource(R.id.pm_like, Player.liked ? R.drawable.ic_w_star_fill : R.drawable.ic_w_star);
    }

    private static void showQueueRows(RemoteViews views, Context c) {
        List<Player.Track> queue = upcomingQueue();
        int[] rowIds = {R.id.pm_q0, R.id.pm_q1, R.id.pm_q2};
        int[] artIds = {R.id.pm_q0_art, R.id.pm_q1_art, R.id.pm_q2_art};
        int[] titleIds = {R.id.pm_q0_title, R.id.pm_q1_title, R.id.pm_q2_title};
        int[] artistIds = {R.id.pm_q0_artist, R.id.pm_q1_artist, R.id.pm_q2_artist};
        int[] srcIds = {R.id.pm_q0_src, R.id.pm_q1_src, R.id.pm_q2_src};
        int[] sepIds = {R.id.pm_q_sep1, R.id.pm_q_sep2};

        if (queue.isEmpty()) {
            views.setViewVisibility(R.id.pm_mid_sep, View.GONE);
            views.setViewVisibility(R.id.pm_up_next_hdr, View.GONE);
            for (int id : rowIds) views.setViewVisibility(id, View.GONE);
            for (int id : sepIds) views.setViewVisibility(id, View.GONE);
        } else {
            views.setViewVisibility(R.id.pm_mid_sep, View.VISIBLE);
            views.setViewVisibility(R.id.pm_up_next_hdr, View.VISIBLE);
            int shown = Math.min(3, queue.size());
            for (int i = 0; i < 3; i++) {
                if (i < shown) {
                    Player.Track qt = queue.get(i);
                    views.setViewVisibility(rowIds[i], View.VISIBLE);
                    views.setTextViewText(titleIds[i], qt.name == null ? "" : qt.name);
                    views.setTextViewText(artistIds[i], qt.artist == null ? "" : qt.artist);
                    views.setImageViewResource(srcIds[i], sourceDrawable(UnifiedPlaylist.sourceOf(qt)));
                    Bitmap qb = Img.cached(qt.artSmall);
                    if (qb == null) qb = Img.cached(qt.art);
                    Bitmap qr = roundBitmap(qb, 96, 16);
                    if (qr != null) views.setImageViewBitmap(artIds[i], qr);
                    else views.setImageViewResource(artIds[i], R.drawable.ic_stat_note);
                    views.setOnClickPendingIntent(rowIds[i], openPlayerIntent(c, 440 + i, false, i));
                } else {
                    views.setViewVisibility(rowIds[i], View.GONE);
                }
            }
            views.setViewVisibility(sepIds[0], shown >= 2 ? View.VISIBLE : View.GONE);
            views.setViewVisibility(sepIds[1], shown >= 3 ? View.VISIBLE : View.GONE);
        }
    }

    private static int sourceDrawable(String src) {
        if (UnifiedPlaylist.SRC_YTM.equals(src)) return R.drawable.ic_w_ytm;
        if (UnifiedPlaylist.SRC_LOCAL.equals(src) || UnifiedPlaylist.SRC_TIDAL.equals(src)) return R.drawable.ic_w_prism;
        return R.drawable.ic_w_spotify;
    }

    private static final java.util.LinkedHashMap<String, Bitmap> ROUNDED = new java.util.LinkedHashMap<String, Bitmap>(16, 0.75f, true) {
        @Override protected boolean removeEldestEntry(java.util.Map.Entry<String, Bitmap> e) { return size() > 8; }
    };

    private static Bitmap roundBitmap(Bitmap src, int sizePx, int radiusPx) {
        if (src == null || src.isRecycled() || src.getWidth() <= 0 || src.getHeight() <= 0) return null;
        String key = System.identityHashCode(src) + ":" + src.getGenerationId() + ":" + sizePx + ":" + radiusPx;
        synchronized (ROUNDED) {
            Bitmap hit = ROUNDED.get(key);
            if (hit != null && !hit.isRecycled()) return hit;
        }
        Bitmap made = roundBitmapNow(src, sizePx, radiusPx);
        if (made != null) synchronized (ROUNDED) { ROUNDED.put(key, made); }
        return made;
    }

    private static Bitmap roundBitmapNow(Bitmap src, int sizePx, int radiusPx) {
        try {
            Bitmap out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(out);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            RectF r = new RectF(0, 0, sizePx, sizePx);
            c.drawRoundRect(r, radiusPx, radiusPx, p);
            p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_IN));
            c.drawBitmap(src, null, r, p);
            return out;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static PendingIntent actionIntent(Context c, int req, String action) {
        Intent i = new Intent(c, ActionReceiver.class).setAction(action);
        return PendingIntent.getBroadcast(c, req, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static PendingIntent openPlayerIntent(Context c, int req, boolean openQueue, int queueIdx) {
        Intent i = new Intent(c, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        if (openQueue) i.putExtra("open_queue", true);
        else if (queueIdx >= 0) i.putExtra("open_queue_index", queueIdx);
        else i.putExtra("open_player", true);
        return PendingIntent.getActivity(c, req, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
}
