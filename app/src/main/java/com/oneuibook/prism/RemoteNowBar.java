package com.oneuibook.prism;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * B1C2 (Item 13, Experimental Labs):
 * Shows a Live Activity / Samsung Now Bar / Android 16 Promoted Ongoing notification whenever another Prism
 * device is actively playing music — even when this app isn't open — with one-tap Override pull.
 *
 * B1C3: the album cover takes the place of the app icon. The status bar chip and Now Bar draw the notification's small
 * icon, so the cover goes there as well as into the large icon and the progress marker.
 *
 * Uses reflection for API 36+ promoted ongoing APIs so compilation remains compatible with android-35 SDK.
 */
final class RemoteNowBar {
    private RemoteNowBar() {}

    static final String PREF_ENABLED = "labs_remote_nowbar";
    static final String CH = "prism_remote_nowbar";
    static final int NOTIF_ID = 23;
    static final String ACTION_PULL = "com.oneuibook.prism.ACTION_PULL_REMOTE_NOWBAR";
    static final String EXTRA_PEER_ID = "pull_peer_id";
    private static final String ACTION_PROMOTED_SETTINGS = "android.settings.MANAGE_APP_PROMOTED_NOTIFICATIONS";

    private static final ExecutorService ART_IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "prism-nowbar-art");
        t.setDaemon(true);
        return t;
    });

    private static String lastSig = "";
    private static String cachedArtUrl = "";
    private static Bitmap cachedArtBmp;
    private static String failedArtUrl = "";
    private static long failedArtMs;

    static boolean enabled(Context c) {
        return c != null && MainActivity.prefs(c).getBoolean(PREF_ENABLED, false);
    }

    static boolean setEnabled(Context c, boolean on) {
        if (c == null) return false;
        MainActivity.prefs(c).edit().putBoolean(PREF_ENABLED, on).apply();
        if (on) {
            OverrideKeepAliveService.sync(c);
            sync(c);
        } else {
            cancel(c);
        }
        return on;
    }

    static void cancel(Context c) {
        lastSig = "";
        if (c == null || "robolectric".equals(Build.FINGERPRINT)) return;
        try {
            NotificationManager nm = c.getSystemService(NotificationManager.class);
            if (nm != null) nm.cancel(NOTIF_ID);
        } catch (Throwable ignored) {}
    }

    static void sync(Context c) {
        if (c == null) return;
        Context app = c.getApplicationContext();
        if (!enabled(app) || !OverrideService.enabled(app) || Player.playingLocally()) {
            cancel(app);
            return;
        }
        OverrideService.Peer p = OverrideService.activePlayingPeer();
        if (p == null) {
            cancel(app);
            return;
        }
        String rawDevName = DeviceNames.resolve(app, p.name, "");
        if (rawDevName.isEmpty()) rawDevName = p.name == null ? "Prism" : p.name;
        final String devName = rawDevName;
        String title = p.trackTitle != null && !p.trackTitle.isEmpty() ? p.trackTitle : app.getString(R.string.labs_remote_nowbar_playing, devName);
        String artist = p.trackArtist != null ? p.trackArtist : "";
        String artUrl = p.trackArt != null ? p.trackArt : "";
        long posBucket = p.posMs / 10000L;
        String sig = p.id + "|" + p.trackId + "|" + title + "|" + artist + "|" + artUrl + "|" + posBucket;
        if (sig.equals(lastSig)) return;
        lastSig = sig;

        Bitmap art = (!artUrl.isEmpty() && artUrl.equals(cachedArtUrl)) ? cachedArtBmp : null;
        postNotification(app, p, devName, title, artist, art);

        boolean failedJustNow = artUrl.equals(failedArtUrl) && System.currentTimeMillis() - failedArtMs < 60_000L;
        if (!artUrl.isEmpty() && !failedJustNow && !artUrl.equals(cachedArtUrl) && !"robolectric".equals(Build.FINGERPRINT)) {
            final String urlCopy = artUrl;
            ART_IO.execute(() -> {
                Bitmap bmp = fetchCover(urlCopy);
                if (bmp == null) { failedArtUrl = urlCopy; failedArtMs = System.currentTimeMillis(); }
                if (bmp != null) {
                    cachedArtUrl = urlCopy;
                    cachedArtBmp = bmp;
                    if (sig.equals(lastSig)) {
                        postNotification(app, p, devName, title, artist, bmp);
                    }
                }
            });
        }
    }

    private static void ensureChannel(NotificationManager nm, Context c) {
        NotificationChannel ch = new NotificationChannel(CH, c.getString(R.string.labs_remote_nowbar_title), NotificationManager.IMPORTANCE_DEFAULT);
        ch.setShowBadge(false);
        ch.setSound(null, null);
        ch.enableVibration(false);
        ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        nm.createNotificationChannel(ch);
    }

    private static void postNotification(Context c, OverrideService.Peer p, String devName, String title, String artist, Bitmap art) {
        if ("robolectric".equals(Build.FINGERPRINT)) return;
        try {
            NotificationManager nm = c.getSystemService(NotificationManager.class);
            if (nm == null) return;
            ensureChannel(nm, c);

            Intent pullIntent = new Intent(c, MainActivity.class);
            pullIntent.setAction(ACTION_PULL);
            pullIntent.putExtra(EXTRA_PEER_ID, p.id);
            pullIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            int reqCode = (p.id == null ? 0 : p.id.hashCode()) & 0x7FFF;
            PendingIntent pi = PendingIntent.getActivity(c, reqCode, pullIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

            String sub = artist.isEmpty() ? devName : (artist + " · " + devName);
            android.graphics.drawable.Icon actionIcon = android.graphics.drawable.Icon.createWithResource(c, R.drawable.ic_stat_prism);
            Notification.Builder b = new Notification.Builder(c, CH)
                    .setContentTitle(title)
                    .setContentText(sub)
                    .setSubText(devName)
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .setShowWhen(true)
                    .setWhen(System.currentTimeMillis())
                    .setColorized(false)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .setCategory(Notification.CATEGORY_PROGRESS)
                    .setColor(Ui.ACCENT)
                    .setContentIntent(pi)
                    .addAction(new Notification.Action.Builder(actionIcon, c.getString(R.string.labs_remote_nowbar_pull), pi).build());

            boolean hasArt = art != null && !art.isRecycled();
            android.graphics.drawable.Icon mark = hasArt ? android.graphics.drawable.Icon.createWithBitmap(rounded(art, ICON_PX))
                    : android.graphics.drawable.Icon.createWithResource(c, R.drawable.ic_stat_prism);
            b.setSmallIcon(hasArt ? android.graphics.drawable.Icon.createWithBitmap(tintable(rounded(art, ICON_PX))) : mark);
            if (hasArt) b.setLargeIcon(art);

            int progress1000 = 0;
            if (p.durMs > 0) {
                progress1000 = (int) Math.max(0L, Math.min(1000L, (p.posMs * 1000L) / Math.max(1L, p.durMs)));
            }
            boolean usedProgressStyle = applyProgressStyle(b, mark, progress1000);
            if (!usedProgressStyle && p.durMs > 0) {
                int durS = (int) Math.max(1L, p.durMs / 1000L);
                int posS = (int) Math.max(0L, Math.min(durS, p.posMs / 1000L));
                b.setProgress(durS, posS, false);
            }

            // API 36+ Live Updates / Samsung One UI 8 Now Bar promotion hooks
            Bundle extras = new Bundle();
            extras.putBoolean("android.requestPromotedOngoing", true);
            b.addExtras(extras);
            try {
                Method reqProm = b.getClass().getMethod("setRequestPromotedOngoing", boolean.class);
                reqProm.invoke(b, true);
            } catch (Throwable ignored) {}
            try {
                String shortChip = title.length() > 8 ? title.substring(0, 7) + "…" : title;
                Method crit = b.getClass().getMethod("setShortCriticalText", String.class);
                crit.invoke(b, shortChip);
            } catch (Throwable ignored) {}

            nm.notify(NOTIF_ID, b.build());
        } catch (Throwable ignored) {}
    }

    /** Android 16 (API 36+) Notification.ProgressStyle via reflection for Samsung One UI 8 Now Bar promotion. */
    private static boolean applyProgressStyle(Notification.Builder b, android.graphics.drawable.Icon mark, int progress0to1000) {
        try {
            Class<?> psCls = Class.forName("android.app.Notification$ProgressStyle");
            Class<?> segCls = Class.forName("android.app.Notification$ProgressStyle$Segment");
            Object ps = psCls.getDeclaredConstructor().newInstance();
            Object seg = segCls.getDeclaredConstructor(int.class).newInstance(1000);
            segCls.getMethod("setColor", int.class).invoke(seg, Ui.ACCENT);
            psCls.getMethod("setProgressSegments", java.util.List.class).invoke(ps, java.util.Collections.singletonList(seg));
            psCls.getMethod("setStyledByProgress", boolean.class).invoke(ps, true);
            psCls.getMethod("setProgress", int.class).invoke(ps, Math.max(0, Math.min(1000, progress0to1000)));
            try {
                psCls.getMethod("setProgressTrackerIcon", android.graphics.drawable.Icon.class)
                        .invoke(ps, mark);
            } catch (Throwable ignored) {}
            b.setStyle((Notification.Style) ps);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static boolean hasPromotableCharacteristics(Notification n) {
        if (n == null) return false;
        try {
            Method m = n.getClass().getMethod("hasPromotableCharacteristics");
            Object v = m.invoke(n);
            return (v instanceof Boolean) && (Boolean) v;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static boolean canPostPromoted(Context c) {
        if (c == null) return false;
        try {
            NotificationManager nm = c.getSystemService(NotificationManager.class);
            if (nm == null) return false;
            Method m = nm.getClass().getMethod("canPostPromotedNotifications");
            Object v = m.invoke(nm);
            if (v instanceof Boolean) return (Boolean) v;
        } catch (Throwable ignored) {
            return true; // API <= 35 does not gate promoted ongoing behind a separate permission
        }
        return true;
    }

    static void openPromotedSettings(Context c) {
        if (c == null) return;
        try {
            Intent i = new Intent(ACTION_PROMOTED_SETTINGS);
            i.putExtra(Settings.EXTRA_APP_PACKAGE, c.getPackageName());
            i.setData(Uri.parse("package:" + c.getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
            return;
        } catch (Throwable ignored) {}
        try {
            Intent i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            i.putExtra(Settings.EXTRA_APP_PACKAGE, c.getPackageName());
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        } catch (Throwable ignored) {}
    }

    private static final int COVER_PX = 256, ICON_PX = 96;

    /** The cover as a small square: a web address, or a picture {@link PeerCover} saved here. */
    private static Bitmap fetchCover(String address) {
        try {
            Bitmap raw = address.startsWith("file://")
                    ? Img.isAllowedLocalArtFile(address) ? BitmapFactory.decodeFile(address.substring(7)) : null
                    : download(address);
            if (raw == null) return null;
            Bitmap sq = square(raw, COVER_PX);
            if (sq != raw) raw.recycle();
            return sq;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Bitmap download(String address) throws java.io.IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(address).openConnection();
        try {
            conn.setConnectTimeout(3500);
            conn.setReadTimeout(3500);
            try (InputStream is = conn.getInputStream()) { return BitmapFactory.decodeStream(is); }
        } finally { conn.disconnect(); }
    }

    /** The middle of the picture (video thumbnails are wide), {@code px} on each side. */
    static Bitmap square(Bitmap raw, int px) {
        int side = Math.min(raw.getWidth(), raw.getHeight());
        android.graphics.Matrix m = new android.graphics.Matrix();
        m.setScale(px / (float) side, px / (float) side);
        return Bitmap.createBitmap(raw, (raw.getWidth() - side) / 2, (raw.getHeight() - side) / 2, side, side, m, true);
    }

    static Bitmap rounded(Bitmap src, int px) {
        Bitmap out = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
        android.graphics.Canvas c = new android.graphics.Canvas(out);
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        android.graphics.BitmapShader sh = new android.graphics.BitmapShader(src, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP);
        android.graphics.Matrix m = new android.graphics.Matrix();
        m.setScale(px / (float) src.getWidth(), px / (float) src.getHeight());
        sh.setLocalMatrix(m);
        p.setShader(sh);
        c.drawRoundRect(0, 0, px, px, px * 0.24f, px * 0.24f, p);
        return out;
    }

    /**
     * Many status bars paint a small icon in one colour and keep only its opacity, which turns a cover into a plain
     * square. The cover's light and dark parts therefore also go into the opacity: painted over, its shapes stay
     * visible, and where colours are kept it still looks like the cover.
     */
    static Bitmap tintable(Bitmap src) {
        int w = src.getWidth(), h = src.getHeight();
        int[] px = new int[w * h];
        src.getPixels(px, 0, w, 0, 0, w, h);
        int lo = 255, hi = 0;
        for (int v : px) {
            if (v >>> 24 < 250) continue;
            int l = luma(v);
            lo = Math.min(lo, l);
            hi = Math.max(hi, l);
        }
        // a cover of nearly one colour has no shapes to show; stretching it would only bring out noise
        if (hi - lo >= 24) {
            for (int i = 0; i < px.length; i++) {
                float k = Math.max(0f, Math.min(1f, (luma(px[i]) - lo) / (float) (hi - lo)));
                int a = Math.round((px[i] >>> 24) * (0.35f + 0.65f * k));
                px[i] = (a << 24) | (px[i] & 0xFFFFFF);
            }
        }
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        out.setPixels(px, 0, w, 0, 0, w, h);
        return out;
    }

    private static int luma(int c) {
        return ((c >> 16 & 255) * 77 + (c >> 8 & 255) * 150 + (c & 255) * 29) >> 8;
    }
}
