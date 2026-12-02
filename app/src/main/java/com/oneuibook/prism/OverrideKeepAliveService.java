package com.oneuibook.prism;

import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;

/**
 * Legacy background service replaced in 9.5 A1A8 so Prism never displays a persistent
 * foreground/background notification. Cleans up any channels or notifications left by 9.5 A1A7.
 */
final class OverrideKeepAliveService {
    static final String CH = "override_bg";
    private static final String CH_LAUNCH = "override_launch";
    private static final int NOTIF_ID = 19;
    private static final int LAUNCH_NOTIF_ID = 91;

    private OverrideKeepAliveService() {}

    static void clearLegacyNotifications(Context c) {
        if (c == null || "robolectric".equals(android.os.Build.FINGERPRINT)) return;
        try {
            NotificationManager nm = c.getSystemService(NotificationManager.class);
            if (nm == null) return;
            nm.cancel(NOTIF_ID);
            nm.cancel(LAUNCH_NOTIF_ID);
            try { nm.deleteNotificationChannel(CH); } catch (Throwable ignored) {}
            try { nm.deleteNotificationChannel(CH_LAUNCH); } catch (Throwable ignored) {}
        } catch (Throwable ignored) {}
        try {
            c.getApplicationContext().stopService(new Intent().setClassName(c.getPackageName(),
                    c.getPackageName() + ".OverrideKeepAliveService"));
        } catch (Throwable ignored) {}
    }
}
