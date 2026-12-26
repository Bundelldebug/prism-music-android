package com.oneuibook.prism;

import android.app.Application;

/**
 * Application entry point so closed/background launches (e.g. OS hardware BLE wake or media control)
 * initialize encrypted Override discovery and Spotify/Audio config immediately without any idle notification.
 */
public final class PrismApp extends Application {
    @Override public void onCreate() {
        super.onCreate();
        LocalMusic.app = this;
        YouTubeMusic.app = this;
        Power.init(this);
        try { Spotify.init(MainActivity.prefs(this)); } catch (Throwable ignored) {}
        try { AudioInfo.init(this); } catch (Throwable ignored) {}
        OverrideKeepAliveService.clearLegacyNotifications(this);
        if (FormFactor.isWatch(this)) return;   // the watch connects while Prism is open on it, to spare its battery
        OverrideService.attachBackgroundListener(this);
        OverrideService.syncConfigSoon(this);
        BleOverride.registerPassiveWake(this);
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        Img.trimMemory(level);
    }
}
