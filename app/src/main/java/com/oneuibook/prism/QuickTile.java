package com.oneuibook.prism;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** B1E3: play and pause from the quick settings; on a fresh start it goes on with the last queue. */
public final class QuickTile extends TileService {
    private final Runnable sync = this::sync;

    @Override public void onStartListening() {
        if (!Player.listeners.contains(sync)) Player.listeners.add(sync);
        sync();
    }

    @Override public void onStopListening() { Player.listeners.remove(sync); }

    @Override public void onDestroy() {
        Player.listeners.remove(sync);
        super.onDestroy();
    }

    @Override public void onClick() { SessionState.playPause(this, this::open); }

    private void sync() {
        Tile tile = getQsTile();
        if (tile == null) return;
        Player.Track t = Player.track;
        tile.setState(t != null && Player.playing ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.setLabel(t == null ? getString(R.string.app_name) : t.name);
        tile.setIcon(Icon.createWithResource(this, t != null && Player.playing ? R.drawable.ic_stat_pause : R.drawable.ic_stat_play));
        if (Build.VERSION.SDK_INT >= 29) tile.setSubtitle(t == null ? getString(R.string.play) : LocalMusic.knownArtist(t.artist));
        tile.updateTile();
    }

    private void open() {
        Intent i = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 71, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        else startActivityAndCollapse(i);
    }

    /** Lets Android ask whether to add the tile (Android 13 and later). */
    static void offer(Context c) {
        if (Build.VERSION.SDK_INT < 33) return;
        c.getSystemService(android.app.StatusBarManager.class).requestAddTileService(new ComponentName(c, QuickTile.class), c.getString(R.string.app_name),
                Icon.createWithResource(c, R.drawable.ic_stat_play), c.getMainExecutor(), answer -> {
                    if (answer == android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) Player.toast(R.string.tile_there);
                });
    }
}
