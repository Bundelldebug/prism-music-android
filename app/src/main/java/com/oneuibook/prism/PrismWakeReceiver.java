package com.oneuibook.prism;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * OS-triggered wake receiver (BOOT_COMPLETED, MY_PACKAGE_REPLACED, and hardware BLE PendingIntent scan)
 * that revives headless Override discovery + GATT listening without posting any persistent notification.
 */
public final class PrismWakeReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (context == null) return;
        Context app = context.getApplicationContext();
        OverrideKeepAliveService.clearLegacyNotifications(app);
        if (!OverrideService.enabled(app)) {
            BleOverride.unregisterPassiveWake(app);
            return;
        }
        OverrideService.attachBackgroundListener(app);
        OverrideService.syncConfig(app);
        BleOverride.registerPassiveWake(app);
        OverrideService.probe();
    }
}
