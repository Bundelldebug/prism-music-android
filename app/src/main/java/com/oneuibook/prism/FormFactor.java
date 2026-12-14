package com.oneuibook.prism;

import android.app.UiModeManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Configuration;

/** One APK serves phones, Android TV and Wear OS: this says which of them the app is running on. */
final class FormFactor {
    private FormFactor() {}

    /** Test seam: "tv", "watch" or "phone" replaces the detection. */
    static String forced;

    static boolean isTv(Context c) {
        if (forced != null) return "tv".equals(forced);
        return c != null && (uiMode(c) == Configuration.UI_MODE_TYPE_TELEVISION || has(c, PackageManager.FEATURE_LEANBACK));
    }

    static boolean isWatch(Context c) {
        if (forced != null) return "watch".equals(forced);
        return c != null && (uiMode(c) == Configuration.UI_MODE_TYPE_WATCH || has(c, PackageManager.FEATURE_WATCH));
    }

    /** The activity that shows the app on this device. */
    static Class<?> home(Context c) {
        return isWatch(c) ? WatchActivity.class : isTv(c) ? TvActivity.class : MainActivity.class;
    }

    private static int uiMode(Context c) {
        UiModeManager m = c.getSystemService(UiModeManager.class);
        return m == null ? 0 : m.getCurrentModeType();
    }

    private static boolean has(Context c, String feature) {
        PackageManager pm = c.getPackageManager();
        return pm != null && pm.hasSystemFeature(feature);
    }
}
