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

        if (!artUrl.isEmpty() && !artUrl.equals(cachedArtUrl) && !"robolectric".equals(Build.FINGERPRINT)) {
            final String urlCopy = artUrl;
            ART_IO.execute(() -> {
                Bitmap bmp = fetchSmallBitmap(urlCopy);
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
            Notification.Builder b = new Notification.Builder(c, CH)
                    .setSmallIcon(R.drawable.ic_stat_prism)
                    .setContentTitle(title)
                    .setContentText(sub)
                    .setSubText(devName)
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .setShowWhen(false)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .setCategory(Notification.CATEGORY_STATUS)
                    .setColor(Ui.ACCENT)
                    .setContentIntent(pi)
                    .addAction(new Notification.Action.Builder(null, c.getString(R.string.labs_remote_nowbar_pull), pi).build());

            if (art != null) b.setLargeIcon(art);
            if (p.durMs > 0) {
                int durS = (int) Math.max(1L, p.durMs / 1000L);
                int posS = (int) Math.max(0L, Math.min(durS, p.posMs / 1000L));
                b.setProgress(durS, posS, false);
            }

            // API 36+ Live Updates / Samsung Now Bar reflection hooks
            Bundle extras = new Bundle();
            extras.putBoolean("android.requestPromotedOngoing", true);
            b.addExtras(extras);
            try {
                Method reqProm = b.getClass().getMethod("setRequestPromotedOngoing", boolean.class);
                reqProm.invoke(b, true);
            } catch (Throwable ignored) {}
            try {
                String chip = title.length() > 14 ? title.substring(0, 13) + "…" : title;
                Method crit = b.getClass().getMethod("setShortCriticalText", String.class);
                crit.invoke(b, chip);
            } catch (Throwable ignored) {}

            nm.notify(NOTIF_ID, b.build());
        } catch (Throwable ignored) {}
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

    private static Bitmap fetchSmallBitmap(String urlStr) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setConnectTimeout(3500);
            conn.setReadTimeout(3500);
            conn.setDoInput(true);
            try (InputStream is = conn.getInputStream()) {
                Bitmap raw = BitmapFactory.decodeStream(is);
                if (raw == null) return null;
                Bitmap scaled = Bitmap.createScaledBitmap(raw, 128, 128, true);
                if (scaled != raw) raw.recycle();
                return scaled;
            }
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}
