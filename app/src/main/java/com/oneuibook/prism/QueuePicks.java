package com.oneuibook.prism;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

/**
 * B1E4: songs chosen in Prism's own queue, to move or remove them together. Places are kept, not only songs: the same
 * song can be in the queue twice. A place whose song changed meanwhile, or that plays now, is no longer chosen.
 */
final class QueuePicks {
    private final TreeMap<Integer, Player.Track> picked = new TreeMap<>();

    /** Forgets what is not in the queue any more; false when there is no queue to choose from. */
    boolean refresh() {
        if (!TrackActions.ownQueue()) { picked.clear(); return false; }
        List<Player.Track> queue = QueueUndo.liveQueue();
        int playing = QueueUndo.liveIndex();
        picked.entrySet().removeIf(e -> e.getKey() == playing || e.getKey() >= queue.size() || queue.get(e.getKey()) != e.getValue());
        return queue.size() > 1;
    }

    int size() { return picked.size(); }
    boolean has(int at) { return picked.containsKey(at); }

    void toggle(int at) {
        List<Player.Track> queue = QueueUndo.liveQueue();
        if (at < 0 || at >= queue.size() || at == QueueUndo.liveIndex()) return;
        if (picked.remove(at) == null) picked.put(at, queue.get(at));
    }

    /** Every song still to come; once more lets go of all. */
    void toggleUpcoming() {
        List<Player.Track> queue = QueueUndo.liveQueue();
        boolean all = true;
        for (int i = QueueUndo.liveIndex() + 1; i < queue.size(); i++) all &= picked.containsKey(i);
        if (all) { picked.clear(); return; }
        for (int i = QueueUndo.liveIndex() + 1; i < queue.size(); i++) picked.put(i, queue.get(i));
    }

    List<Player.Track> songs() { return new ArrayList<>(picked.values()); }

    void remove() {
        if (!refresh() || picked.isEmpty()) return;
        QueueUndo.remember();
        List<Player.Track> plain = QueueUndo.livePlain();
        for (Player.Track song : picked.values()) plain.remove(song);
        apply(false);
    }

    /** Right after the playing song, in the order they have in the queue. */
    void playNext() {
        if (refresh() && !picked.isEmpty()) apply(true);
    }

    private void apply(boolean next) {
        List<Player.Track> queue = QueueUndo.liveQueue(), rest = new ArrayList<>();
        int playing = QueueUndo.liveIndex();
        for (int i = 0; i < queue.size(); i++) if (!picked.containsKey(i)) rest.add(queue.get(i));
        int at = playing - picked.headMap(playing).size();
        if (next) rest.addAll(at + 1, picked.values());
        queue.clear();
        queue.addAll(rest);
        QueueOrder.arranged(QueueUndo.livePlain(), queue);
        QueueUndo.setIndex(at);
        picked.clear();
        if (LocalMusic.app != null) SessionState.saveSoon(LocalMusic.app);
        Player.notifyAll0();
    }
}
