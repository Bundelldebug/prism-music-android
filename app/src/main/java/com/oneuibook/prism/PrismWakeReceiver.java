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
        if (context == null || FormFactor.isWatch(context)) return;
        Context app = context.getApplicationContext();
        OverrideKeepAliveService.clearLegacyNotifications(app);
        if (!OverrideService.enabled(app)) {
            BleOverride.unregisterPassiveWake(app);
            return;
        }
        if (BleOverride.ACTION_BLE_WAKE.equals(intent == null ? null : intent.getAction())) {
            // B1A5: a nearby device's wake burst. Light answer only (no probe: probe sends a wake burst back)
            OverrideService.attachBackgroundListener(app);
            OverrideService.onBleWake(app);
            return;
        }
        OverrideService.attachBackgroundListener(app);
        OverrideService.syncConfig(app);
        BleOverride.registerPassiveWake(app);
        OverrideService.probe();
    }
}
