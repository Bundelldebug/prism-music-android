package com.oneuibook.prism;

import java.util.ArrayList;
import java.util.List;

/**
 * B1C7: takes back the last removal from the queue. It keeps the queue as it was, and only puts it back while the
 * queue is still that list with songs missing: after another list, a new order or an added song there is no undo.
 */
final class QueueUndo {
    private static List<Player.Track> queue, plain, livesIn;
    private static int index;

    private QueueUndo() {}

    /** Called right before songs are removed. */
    static void remember() {
        livesIn = TrackActions.ownQueue() ? liveQueue() : null;
        if (livesIn == null) return;
        queue = new ArrayList<>(livesIn);
        plain = new ArrayList<>(livePlain());
        index = liveIndex();
    }

    static boolean available() {
        return livesIn != null && TrackActions.ownQueue() && livesIn == liveQueue()
                && livesIn.size() < queue.size() && placeOfPlaying() >= 0;
    }

    static boolean undo() {
        if (!available()) return false;
        int at = placeOfPlaying();
        List<Player.Track> order = livePlain();
        livesIn.clear();
        livesIn.addAll(queue);
        order.clear();
        order.addAll(plain);
        setIndex(at);
        livesIn = null;
        if (LocalMusic.app != null) SessionState.saveSoon(LocalMusic.app);
        Player.notifyAll0();
        return true;
    }

    /** Where the playing song was in the kept queue; -1 when today's queue is not that queue with songs missing. */
    private static int placeOfPlaying() {
        int at = 0, playing = -1, now = liveIndex();
        for (int i = 0; i < livesIn.size(); i++) {
            Player.Track song = livesIn.get(i);
            if (i == now && index >= at && index < queue.size() && queue.get(index) == song) at = index;   // the same song twice
            while (at < queue.size() && queue.get(at) != song) at++;
            if (at == queue.size()) return -1;
            if (i == now) playing = at;
            at++;
        }
        return playing;
    }

    private static List<Player.Track> liveQueue() {
        return UnifiedPlaylist.isActive() ? UnifiedPlaylist.queue : Player.local() ? LocalMusic.queue
                : Player.ytm() ? YouTubeMusic.queue : Tidal.queue;
    }

    private static List<Player.Track> livePlain() {
        return UnifiedPlaylist.isActive() ? UnifiedPlaylist.original : Player.local() ? LocalMusic.original
                : Player.ytm() ? YouTubeMusic.original : Tidal.unshuffled;
    }

    private static int liveIndex() {
        return UnifiedPlaylist.isActive() ? UnifiedPlaylist.index : Player.local() ? LocalMusic.index
                : Player.ytm() ? YouTubeMusic.index : Tidal.index;
    }

    private static void setIndex(int at) {
        if (UnifiedPlaylist.isActive()) UnifiedPlaylist.index = at;
        else if (Player.local()) {
            LocalMusic.index = at;
            LocalMusic.loopChanged();   // the song prepared for a gapless change may no longer be the next one
        } else if (Player.ytm()) YouTubeMusic.index = at;
        else Tidal.index = at;
    }
}
