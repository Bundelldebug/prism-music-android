package com.oneuibook.prism;

import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** B1C8: everything played in Prism, newest first and day by day. A tap plays that day from the tapped song. */
final class HistoryPage extends Page {
    private static final String[][] SERVICES = {{UnifiedPlaylist.SRC_LOCAL, null}, {UnifiedPlaylist.SRC_SPOTIFY, "Spotify"},
            {UnifiedPlaylist.SRC_YTM, "YouTube Music"}, {UnifiedPlaylist.SRC_TIDAL, "TIDAL"}};

    /** One day's plays, newest first. */
    static final class Day {
        long start;
        final List<Recap.Play> plays = new ArrayList<>();
    }

    /** What one row of the list shows: a day's title ({@code play} null) or a song. */
    private static final class Line {
        final Day day;
        final Recap.Play play;
        Line(Day day, Recap.Play play) { this.day = day; this.play = play; }
    }

    private List<Recap.Play> all = new ArrayList<>();
    private String service = "all";
    private LinearLayout list;

    HistoryPage(MainActivity m) {
        super(m, m.getString(R.string.history_title), true);
        back = true;
        headerIcons = new int[0];
    }

    @Override void build() {
        LinearLayout body = slot();
        body.addView(Widgets.spinner(main, 140));
        Spotify.IO.execute(() -> {
            List<Recap.Play> plays = Recap.history(main);
            Spotify.MAIN.post(() -> {
                if (main.isDestroyed()) return;
                body.removeAllViews();
                all = plays;
                show(body);
            });
        });
    }

    private void show(LinearLayout body) {
        if (all.isEmpty()) {
            body.addView(Widgets.messageCard(main, Icons.CLOCK, main.getString(R.string.history_empty), null, null));
            return;
        }
        addServices(body);
        list = new LinearLayout(main);
        list.setOrientation(LinearLayout.VERTICAL);
        body.addView(list, Widgets.MW);
        fill();
    }

    /** One chip per service that is in the history; none when there is only one. */
    private void addServices(LinearLayout body) {
        Set<String> heard = new HashSet<>();
        for (Recap.Play p : all) heard.add(p.song.source);
        if (!heard.contains(service)) service = "all";
        if (heard.size() < 2) return;
        List<String> keys = new ArrayList<>(), names = new ArrayList<>();
        keys.add("all");
        names.add(main.getString(R.string.history_all));
        for (String[] s : SERVICES) {
            if (!heard.contains(s[0])) continue;
            keys.add(s[0]);
            names.add(s[1] == null ? main.getString(R.string.source_local) : s[1]);
        }
        Widgets.Chips chips = new Widgets.Chips(main, names.toArray(new String[0]), i -> { service = keys.get(i); fill(); });
        chips.set(Math.max(0, keys.indexOf(service)), false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Widgets.MW);
        lp.bottomMargin = Ui.dp(6);
        body.addView(chips, lp);
    }

    private void fill() {
        List<Line> lines = new ArrayList<>();
        for (Day d : days(all, service)) {
            lines.add(new Line(d, null));
            for (Recap.Play p : d.plays) lines.add(new Line(d, p));
        }
        list.removeAllViews();
        window = new RowWindow(main, this, DetailPanel.SongRow.height());
        list.addView(window, Widgets.MW);
        window.show(lines.size(), i -> lines.get(i).play == null ? dayRow(lines.get(i).day) : songRow(lines.get(i)));
    }

    static List<Day> days(List<Recap.Play> plays, String service) {
        List<Day> out = new ArrayList<>();
        Day day = null;
        Calendar at = Calendar.getInstance();
        for (Recap.Play p : plays) {
            if (!"all".equals(service) && !service.equals(p.song.source)) continue;
            if (day == null || p.ts < day.start) {
                day = new Day();
                day.start = startOfDay(at, p.ts);
                out.add(day);
            }
            day.plays.add(p);
        }
        return out;
    }

    private static long startOfDay(Calendar at, long ts) {
        at.setTimeInMillis(ts);
        at.set(Calendar.HOUR_OF_DAY, 0);
        at.set(Calendar.MINUTE, 0);
        at.set(Calendar.SECOND, 0);
        at.set(Calendar.MILLISECOND, 0);
        return at.getTimeInMillis();
    }

    private String nameOf(Day d) {
        Calendar at = Calendar.getInstance();
        long today = startOfDay(at, System.currentTimeMillis());
        if (d.start >= today) return main.getString(R.string.history_today);
        if (d.start >= startOfDay(at, today - 1)) return main.getString(R.string.history_yesterday);
        at.setTimeInMillis(today);
        int year = at.get(Calendar.YEAR);
        at.setTimeInMillis(d.start);
        Locale locale = main.getResources().getConfiguration().getLocales().get(0);
        String parts = at.get(Calendar.YEAR) == year ? "MMMMdEEEE" : "yMMMMdEEEE";
        return new java.text.SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(locale, parts), locale).format(new Date(d.start));
    }

    private View dayRow(Day d) {
        LinearLayout row = new LinearLayout(main);
        row.setGravity(Gravity.BOTTOM);
        row.setPadding(Ui.dp(18), 0, Ui.dp(18), Ui.dp(9));
        row.addView(Ui.text(main, nameOf(d), 18.5f, Ui.bold, Ui.text()), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView count = Ui.text(main, Ui.songs(main, d.plays.size()), 13, Ui.regular, Ui.text2());
        row.addView(count);
        return row;
    }

    private View songRow(Line line) {
        Widgets.Item song = line.play.song.toItem(), shown = line.play.song.toItem();
        String time = android.text.format.DateFormat.getTimeFormat(main).format(new Date(line.play.ts));
        shown.subtitle = song.subtitle == null || song.subtitle.isEmpty() ? time : time + " · " + song.subtitle;
        return new DetailPanel.SongRow(main, shown, 0, Ui.text2(), null, song.track.duration,
                v -> playFrom(line), v -> main.trackMenu(song, v, forgetEntries(line.play)));
    }

    /** B1E7: what the song's menu offers here: forgetting this play, or all of the song's when there are more. */
    private List<GlassMenu.Entry> forgetEntries(Recap.Play play) {
        List<GlassMenu.Entry> entries = new ArrayList<>();
        entries.add(new GlassMenu.Entry(main.getString(R.string.history_forget), Icons.TRASH, false, () -> forget(play, false)).group());
        int times = 0;
        for (Recap.Play p : all) if (p.song.id.equals(play.song.id)) times++;
        if (times > 1) entries.add(new GlassMenu.Entry(main.getString(R.string.history_forget_song, times), Icons.TRASH, false, () -> forget(play, true)));
        return entries;
    }

    void forget(Recap.Play play, boolean wholeSong) {
        Runnable undo = Recap.forget(main, play.song.id, wholeSong ? 0 : play.ts);
        all.removeIf(p -> p == play || (wholeSong && p.song.id.equals(play.song.id)));
        if (all.isEmpty()) rebuild(); else fill();
        UndoPill.offer(main, R.string.history_forgotten, () -> { undo.run(); return true; });
    }

    private void playFrom(Line line) {
        Map<String, UnifiedPlaylist.Entry> once = songsOf(line.day);
        UnifiedPlaylist.Playlist day = new UnifiedPlaylist.Playlist();
        day.id = "";
        day.name = nameOf(line.day);
        day.tracks.addAll(once.values());
        UnifiedPlaylist.play(day, new ArrayList<>(once.keySet()).indexOf(line.play.song.id), false);
    }

    /** The day's songs in the order shown, a song played several times once. */
    static Map<String, UnifiedPlaylist.Entry> songsOf(Day day) {
        Map<String, UnifiedPlaylist.Entry> once = new LinkedHashMap<>();
        for (Recap.Play p : day.plays) once.putIfAbsent(p.song.id, p.song);
        return once;
    }
}
