package com.oneuibook.prism;

import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.TaskCompletionSource;
import com.google.android.gms.tasks.Tasks;
import com.google.android.gms.wearable.MessageEvent;
import com.google.android.gms.wearable.WearableListenerService;

import org.json.JSONObject;

/** Receives what the paired phone or watch sends. Play services starts it on demand. */
public final class WatchLinkService extends WearableListenerService {
    @Override public Task<byte[]> onRequest(String node, String path, byte[] data) {
        JSONObject q = WatchBridge.json(data);
        if (q == null || !WatchBridge.REQUEST.equals(path)) return Tasks.forException(new IllegalArgumentException("unknown request"));
        TaskCompletionSource<byte[]> reply = new TaskCompletionSource<>();
        Spotify.MAIN.post(() -> {
            if (FormFactor.isWatch(this)) WatchRemote.answer(getApplicationContext(), q, r -> reply.trySetResult(WatchBridge.bytes(r)));
            else WatchHost.answer(getApplicationContext(), node, q, r -> reply.trySetResult(WatchBridge.bytes(r)));
        });
        return reply.getTask();
    }

    @Override public void onMessageReceived(MessageEvent e) {
        JSONObject state = WatchBridge.json(e.getData());
        if (state != null && WatchBridge.STATE.equals(e.getPath()) && FormFactor.isWatch(this))
            Spotify.MAIN.post(() -> { WatchTile.watchState(getApplicationContext()); WatchRemote.take(e.getSourceNodeId(), state); });
    }
}
