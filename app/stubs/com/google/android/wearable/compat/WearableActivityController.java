package com.google.android.wearable.compat;

/** Compile-time outline of a class that Wear OS itself provides (library com.google.android.wearable). Not packaged. */
public class WearableActivityController {
    public WearableActivityController(String tag, android.app.Activity activity, AmbientCallback callback) {}
    public void onCreate() {}
    public void onResume() {}
    public void onPause() {}
    public void onStop() {}
    public void onDestroy() {}
    public final void setAmbientEnabled() {}

    public abstract static class AmbientCallback {
        public void onEnterAmbient(android.os.Bundle ambientDetails) {}
        public void onUpdateAmbient() {}
        public void onExitAmbient() {}
    }
}
