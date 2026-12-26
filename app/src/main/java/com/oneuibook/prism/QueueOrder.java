package com.oneuibook.prism;

import java.util.List;

/**
 * B1C5: every engine keeps the order from before shuffle next to its queue. Songs moved or removed by hand have to
 * change both, or switching shuffle off brings removed songs back and forgets the new order.
 */
final class QueueOrder {
    private QueueOrder() {}

    static void removed(List<Player.Track> plain, List<Player.Track> queue, Player.Track gone) {
        plain.remove(gone);
        arranged(plain, queue);   // of a song that is in the list twice, the right one goes
    }

    /** Drops everything after the playing song. */
    static void clearAfter(List<Player.Track> plain, List<Player.Track> queue, int playing) {
        while (queue.size() > playing + 1) plain.remove(queue.remove(queue.size() - 1));
        arranged(plain, queue);
    }

    /** Puts songs right after the playing one, or at the end. */
    static void insert(List<Player.Track> plain, List<Player.Track> queue, int playing, List<Player.Track> songs, boolean next) {
        queue.addAll(next ? Math.max(0, Math.min(queue.size(), playing + 1)) : queue.size(), songs);
        plain.addAll(songs);
        arranged(plain, queue);
    }

    /** A song moved or was put in between; while shuffled only the shuffled order changes. */
    static void arranged(List<Player.Track> plain, List<Player.Track> queue) {
        if (Player.shuffle) return;
        plain.clear();
        plain.addAll(queue);
    }
}
