package com.oneuibook.prism;

import android.view.ViewGroup;

/** An activity whose window can carry the hidden web players (phone and TV). */
interface PlayerHost {
    ViewGroup playerRoot();
    void startSpotifyPlayer();
    void syncOverride();
    void reloadAll();
}
