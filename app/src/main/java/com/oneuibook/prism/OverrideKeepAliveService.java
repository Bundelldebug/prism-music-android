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
 * Low-priority background listener service kept active when the user opts into
 * "Auto-open on incoming Override" so Prism can receive Override handoffs even when closed.
 */
public final class OverrideKeepAliveService extends Service {
    static final String CH = "override_bg";
    private static final int NOTIF_ID = 19;

    static void sync(Context c) {
        if (c == null || "robolectric".equals(Build.FINGERPRINT)) return;
        Context app = c.getApplicationContext();
        boolean want = OverrideService.enabled(app) && OverrideService.bgOpenEnabled(app)
                && !OverrideService.collectAccountKeys(app).isEmpty();
        Intent i = new Intent(app, OverrideKeepAliveService.class);
        if (want) {
            try { app.startForegroundService(i); } catch (Throwable ignored) {}
        } else {
            try { app.stopService(i); } catch (Throwable ignored) {}
        }
    }

    @Override public void onCreate() {
        super.onCreate();
        Spotify.init(MainActivity.prefs(this));
        YouTubeMusic.app = getApplicationContext();
        LocalMusic.app = getApplicationContext();
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) {
            NotificationChannel ch = new NotificationChannel(CH, getString(R.string.override_title), NotificationManager.IMPORTANCE_MIN);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        PendingIntent pi = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, CH)
                .setSmallIcon(R.drawable.ic_stat_prism)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(getString(R.string.override_bg_open))
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIF_ID, n);
        }
        OverrideService.syncConfig(getApplicationContext());
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (!OverrideService.enabled(this) || !OverrideService.bgOpenEnabled(this)) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }
        OverrideService.syncConfig(getApplicationContext());
        return START_STICKY;
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
