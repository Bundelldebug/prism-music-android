package com.oneuibook.prism;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

/**
 * B1A2 hotfix: keeps Prism reachable for Override while it is in the background.
 *
 * Since Android 15 a cached app is frozen and its network is cut ({@code blocked=APP_BACKGROUND}), so the
 * Override listener could not answer: other phones never saw it (no CD pill) and a PC "pull" got a reset
 * connection. 9.5 A1A8 had removed the earlier keep-alive service, which is when Override stopped working.
 * A foreground service keeps the process unfrozen and its network open; it runs only while Override is on,
 * with a silent, minimized notification (the channel can be hidden by the user; the service keeps running).
 */
public final class OverrideKeepAliveService extends Service {
    static final String CH = "override_listen";
    private static final String CH_OLD = "override_bg";
    private static final String CH_LAUNCH = "override_launch";
    private static final int NOTIF_ID = 19;
    private static final int LAUNCH_NOTIF_ID = 91;
    private static volatile boolean running;

    static boolean wanted(Context c) {
        return OverrideService.enabled(c) && OverrideService.passkey(c).length() >= OverrideService.MIN_PASSKEY_LEN;
    }

    /** Starts or stops the listener service to match the Override setting (start only works while visible). */
    static void sync(Context c) {
        // a watch listens only while Prism is open on it
        if (c == null || "robolectric".equals(Build.FINGERPRINT) || FormFactor.isWatch(c)) return;
        Context app = c.getApplicationContext();
        Intent i = new Intent(app, OverrideKeepAliveService.class);
        if (wanted(app)) {
            if (running) return;
            try { app.startForegroundService(i); } catch (Throwable ignored) {}
        } else if (running) {
            try { app.stopService(i); } catch (Throwable ignored) {}
        }
    }

    /** Old channels from 9.5 A1A7 and earlier. */
    static void clearLegacyNotifications(Context c) {
        if (c == null || "robolectric".equals(Build.FINGERPRINT)) return;
        try {
            NotificationManager nm = c.getSystemService(NotificationManager.class);
            if (nm == null) return;
            nm.cancel(LAUNCH_NOTIF_ID);
            try { nm.deleteNotificationChannel(CH_OLD); } catch (Throwable ignored) {}
            try { nm.deleteNotificationChannel(CH_LAUNCH); } catch (Throwable ignored) {}
        } catch (Throwable ignored) {}
    }

    @Override public void onCreate() {
        super.onCreate();
        running = true;
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) {
            NotificationChannel ch = new NotificationChannel(CH, getString(R.string.override_listen_channel), NotificationManager.IMPORTANCE_MIN);
            ch.setShowBadge(false);
            ch.setSound(null, null);
            ch.enableVibration(false);
            nm.createNotificationChannel(ch);
        }
        PendingIntent pi = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, CH)
                .setSmallIcon(R.drawable.ic_stat_prism)
                .setContentTitle(getString(R.string.override_title))
                .setContentText(getString(R.string.override_listen_text))
                .setContentIntent(pi)
                .setOngoing(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_SERVICE)
                .build();
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            else startForeground(NOTIF_ID, n);
        } catch (Throwable t) {
            running = false;
            stopSelf();
            return;
        }
        try { OverrideService.syncConfigSoon(getApplicationContext()); } catch (Throwable ignored) {}
        try { RemoteNowBar.sync(getApplicationContext()); } catch (Throwable ignored) {}
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (!wanted(this)) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }
        return START_STICKY;
    }

    @Override public void onDestroy() {
        running = false;
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    /** Brings the listener back after a reboot (specialUse services may start from BOOT_COMPLETED). */
    public static final class Boot extends android.content.BroadcastReceiver {
        @Override public void onReceive(Context c, Intent i) {
            if (i == null || !Intent.ACTION_BOOT_COMPLETED.equals(i.getAction())) return;
            if (FormFactor.isWatch(c) || !wanted(c)) return;
            try { c.getApplicationContext().startForegroundService(new Intent(c, OverrideKeepAliveService.class)); } catch (Throwable ignored) {}
        }
    }
}
