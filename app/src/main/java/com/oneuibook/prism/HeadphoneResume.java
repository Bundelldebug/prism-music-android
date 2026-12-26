package com.oneuibook.prism;

import android.content.Context;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.SystemClock;

/**
 * B1E2: music that stopped because the earphones were unplugged or went out of reach goes on when they are back.
 * Only that song, only for half an hour, and only while nothing else was started: earphones never start music by themselves.
 */
final class HeadphoneResume {
    static final String PREF = "resume_headphones";
    static final long WITHIN_MS = 30 * 60_000L;
    private static final long SETTLE_MS = 900L;   // the sound still goes to the speaker for a moment
    private static String stoppedId;
    private static long stoppedAt;
    private static boolean watching;

    private HeadphoneResume() {}

    /** Prism paused this song because its output is gone. */
    static void stopped(Context c, Player.Track t) {
        stoppedId = null;
        if (c == null || t == null || !Settings.pref(c, PREF, false)) return;
        stoppedId = t.id;
        stoppedAt = SystemClock.elapsedRealtime();
        AudioManager audio = c.getSystemService(AudioManager.class);
        if (watching || audio == null) return;
        watching = true;
        audio.registerAudioDeviceCallback(new AudioDeviceCallback() {
            private boolean listed;

            @Override public void onAudioDevicesAdded(AudioDeviceInfo[] added) {
                if (!listed) { listed = true; return; }   // Android first names every device there is
                for (AudioDeviceInfo d : added) if (d.isSink() && isWorn(d.getType())) { Spotify.MAIN.postDelayed(HeadphoneResume::back, SETTLE_MS); return; }
            }
        }, Spotify.MAIN);
    }

    static boolean isWorn(int type) {
        switch (type) {
            case AudioDeviceInfo.TYPE_WIRED_HEADSET: case AudioDeviceInfo.TYPE_WIRED_HEADPHONES: case AudioDeviceInfo.TYPE_USB_HEADSET:
            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP: case AudioDeviceInfo.TYPE_BLE_HEADSET: return true;
            default: return false;
        }
    }

    static void back() {
        String id = stoppedId;
        stoppedId = null;
        if (id == null || SystemClock.elapsedRealtime() - stoppedAt > WITHIN_MS) return;
        if (Player.playing || Player.overrideRemote != null || Player.track == null || !id.equals(Player.track.id)) return;
        Player.toggle();
    }
}
