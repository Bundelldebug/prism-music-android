package com.oneuibook.prism;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Restarts OverrideKeepAliveService after reboot when the user opted into background Override auto-open. */
public final class OverrideBootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        if (!Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        Spotify.init(MainActivity.prefs(context));
        YouTubeMusic.app = context.getApplicationContext();
        OverrideKeepAliveService.sync(context);
    }
}
