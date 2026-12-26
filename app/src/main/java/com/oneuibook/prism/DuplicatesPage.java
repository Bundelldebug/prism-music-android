package com.oneuibook.prism;

import android.text.format.Formatter;

import java.util.ArrayList;
import java.util.List;

/** B1D8: songs that have more than one file: what each file is and where it is. A tap plays that very file. */
final class DuplicatesPage extends Page {
    private static final int MAX = 200;

    DuplicatesPage(MainActivity m) {
        super(m, m.getString(R.string.dup_files), true);
        back = true;
        headerIcons = new int[0];
    }

    @Override void build() {
        List<List<Player.Track>> all = LocalMusic.duplicates;
        content.addView(Widgets.caption(main, main.getString(all.isEmpty() ? R.string.dup_none : R.string.dup_note)));
        for (List<Player.Track> files : all.subList(0, Math.min(MAX, all.size()))) {
            Widgets.Group g = new Widgets.Group(main, files.get(0).name + " · " + files.get(0).artist);
            for (int i = 0; i < files.size(); i++) {
                Player.Track t = files.get(i);
                g.row(Icons.NOTE, i == 0 ? Ui.ACCENT : Ui.text3(), t.folder, about(t) + (i == 0 ? "\n" + main.getString(R.string.dup_best) : ""), false, v -> {
                    List<Player.Track> one = new ArrayList<>();
                    one.add(t);
                    LocalMusic.play(one, 0, null, null);
                });
            }
            content.addView(g, Widgets.MW);
        }
    }

    private String about(Player.Track t) {
        String quality = main.getString(t.lossless ? R.string.dup_lossless : R.string.dup_lossy);
        String size = t.size > 0 ? " · " + Formatter.formatShortFileSize(main, t.size) : "";
        return quality + size + " · " + Ui.time(t.duration);
    }
}
