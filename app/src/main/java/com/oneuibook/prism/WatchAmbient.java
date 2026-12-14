package com.oneuibook.prism;

import android.app.Activity;
import android.os.Bundle;

import com.google.android.wearable.compat.WearableActivityController;

import java.util.function.Consumer;

/** Always-on display. The classes belong to the watch's system, not to this app, and are missing everywhere else. */
final class WatchAmbient {
    private final WearableActivityController controller;

    private WatchAmbient(Activity a, Consumer<Boolean> on) {
        controller = new WearableActivityController("Prism", a, new WearableActivityController.AmbientCallback() {
            @Override public void onEnterAmbient(Bundle details) { on.accept(true); }
            @Override public void onUpdateAmbient() { on.accept(true); }
            @Override public void onExitAmbient() { on.accept(false); }
        });
        controller.onCreate();
        controller.setAmbientEnabled();
    }

    static WatchAmbient attach(Activity a, Consumer<Boolean> on) {
        try { return new WatchAmbient(a, on); } catch (Throwable notThere) {
            android.util.Log.w("Prism", "no always-on display: " + notThere);
            return null;
        }
    }

    void resume() { try { controller.onResume(); } catch (Throwable ignored) {} }
    void pause() { try { controller.onPause(); } catch (Throwable ignored) {} }
    void stop() { try { controller.onStop(); } catch (Throwable ignored) {} }
    void destroy() { try { controller.onDestroy(); } catch (Throwable ignored) {} }
}
