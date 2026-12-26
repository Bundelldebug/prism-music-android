package com.oneuibook.prism;

import android.content.Context;
import android.graphics.RectF;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * B1B4 smart playlists: playlists of the songs on this device that fill themselves from rules (artist, album,
 * when it was added, how often and how lately it was played, length). Play counts come from the recap history.
 * Four come built in; the user's own are kept in {@code smart_playlists_v1.json}.
 */
final class SmartPlaylist {
    static final String F_TITLE = "title", F_ARTIST = "artist", F_ALBUM = "album", F_ADDED = "added",
            F_PLAYS = "plays", F_PLAYED = "played", F_LENGTH = "length",
            F_YEAR = "year", F_GENRE = "genre", F_FOLDER = "folder", F_QUALITY = "quality";
    static final String O_CONTAINS = "contains", O_NOT_CONTAINS = "not_contains", O_IS = "is",
            O_WITHIN = "within", O_BEFORE = "before", O_GTE = "gte", O_LTE = "lte", O_NEVER = "never",
            O_LOSSLESS = "lossless", O_LOSSY = "lossy";
    static final String S_PLAYS = "plays", S_RECENT = "recent", S_ADDED = "added", S_TITLE = "title",
            S_ARTIST = "artist", S_RANDOM = "random",
            S_ALBUM = "album", S_OLDEST = "oldest", S_LONGEST = "longest", S_SHORTEST = "shortest";
    static final String URI_PREFIX = "smart:";
    static final int[] LIMITS = {0, 25, 50, 100, 250};
    private static final long DAY = 24L * 3600 * 1000;

    static final class Rule {
        String field = F_ARTIST, op = O_CONTAINS, value = "";

        Rule() {}
        Rule(String field, String op, String value) { this.field = field; this.op = op; this.value = value; }

        JSONObject json() throws org.json.JSONException { return new JSONObject().put("f", field).put("o", op).put("v", value); }

        static Rule of(JSONObject o) {
            return new Rule(o.optString("f", F_ARTIST), o.optString("o", O_CONTAINS), o.optString("v", ""));
        }

        int number() {
            try { return Math.max(0, Integer.parseInt(value.trim())); } catch (Exception e) { return 0; }
        }

        boolean isText() {
            switch (field) {
                case F_TITLE: case F_ARTIST: case F_ALBUM: case F_GENRE: case F_FOLDER: return true;
                default: return false;
            }
        }

        /** "Never played" and the sound quality say everything by themselves. */
        boolean hasValue() { return !O_NEVER.equals(op) && !F_QUALITY.equals(field); }
    }

    String id, name;
    boolean matchAll = true, builtin;
    String sort = S_PLAYS;
    int limit;
    int nameRes;
    final List<Rule> rules = new ArrayList<>();

    String uri() { return URI_PREFIX + id; }

    String title(Context c) { return nameRes != 0 ? c.getString(nameRes) : name; }

    JSONObject json() throws org.json.JSONException {
        JSONArray r = new JSONArray();
        for (Rule x : rules) r.put(x.json());
        return new JSONObject().put("id", id).put("name", name).put("all", matchAll).put("sort", sort)
                .put("limit", limit).put("rules", r);
    }

    static SmartPlaylist of(JSONObject o) {
        SmartPlaylist p = new SmartPlaylist();
        p.id = o.optString("id");
        p.name = o.optString("name");
        p.matchAll = o.optBoolean("all", true);
        p.sort = o.optString("sort", S_PLAYS);
        p.limit = Math.max(0, o.optInt("limit", 0));
        JSONArray r = o.optJSONArray("rules");
        if (r != null) for (int i = 0; i < r.length(); i++) if (r.optJSONObject(i) != null) p.rules.add(Rule.of(r.optJSONObject(i)));
        return p;
    }

    SmartPlaylist copy() {
        try {
            SmartPlaylist p = of(json());
            p.builtin = builtin;
            p.nameRes = nameRes;
            return p;
        } catch (Exception e) { return this; }
    }

    // ------------------------------------------------------------------ built in
    private static SmartPlaylist builtin(String id, int nameRes, String sort, int limit, Rule... rules) {
        SmartPlaylist p = new SmartPlaylist();
        p.id = id;
        p.nameRes = nameRes;
        p.builtin = true;
        p.sort = sort;
        p.limit = limit;
        Collections.addAll(p.rules, rules);
        return p;
    }

    static List<SmartPlaylist> builtins() {
        List<SmartPlaylist> l = new ArrayList<>();
        l.add(builtin("top", R.string.smart_b_top, S_PLAYS, 50, new Rule(F_PLAYS, O_GTE, "3"), new Rule(F_PLAYED, O_WITHIN, "60")));
        l.add(builtin("new", R.string.smart_b_new, S_ADDED, 100, new Rule(F_ADDED, O_WITHIN, "30")));
        l.add(builtin("forgotten", R.string.smart_b_forgotten, S_PLAYS, 50, new Rule(F_PLAYS, O_GTE, "3"), new Rule(F_PLAYED, O_BEFORE, "60")));
        l.add(builtin("unplayed", R.string.smart_b_unplayed, S_RANDOM, 100, new Rule(F_PLAYED, O_NEVER, "")));
        return l;
    }

    // ------------------------------------------------------------------ storage
    private static List<SmartPlaylist> own;

    private static File file(Context c) { return new File(c.getFilesDir(), "smart_playlists_v1.json"); }

    static synchronized List<SmartPlaylist> mine(Context c) {
        if (own != null) return own;
        own = new ArrayList<>();
        File f = file(c);
        if (!f.isFile()) return own;
        try {
            JSONArray a = new JSONArray(new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            for (int i = 0; i < a.length(); i++) if (a.optJSONObject(i) != null) own.add(of(a.optJSONObject(i)));
        } catch (Exception unreadable) {
            UnifiedPlaylist.keepUnreadable(f);
        }
        return own;
    }

    static synchronized List<SmartPlaylist> all(Context c) {
        List<SmartPlaylist> l = new ArrayList<>(builtins());
        l.addAll(mine(c));
        return l;
    }

    static synchronized SmartPlaylist get(Context c, String id) {
        if (id == null) return null;
        if (id.startsWith(URI_PREFIX)) id = id.substring(URI_PREFIX.length());
        for (SmartPlaylist p : all(c)) if (id.equals(p.id)) return p;
        return null;
    }

    static synchronized void save(Context c, SmartPlaylist p) {
        if (p.builtin) return;
        List<SmartPlaylist> l = mine(c);
        if (p.id == null || p.id.isEmpty()) p.id = "u" + Long.toString(System.currentTimeMillis(), 36);
        boolean replaced = false;
        for (int i = 0; i < l.size(); i++) if (l.get(i).id.equals(p.id)) { l.set(i, p); replaced = true; }
        if (!replaced) l.add(p);
        write(c);
    }

    static synchronized void delete(Context c, String id) {
        List<SmartPlaylist> l = mine(c);
        for (int i = l.size() - 1; i >= 0; i--) if (l.get(i).id.equals(id)) l.remove(i);
        write(c);
    }

    /** B1C8: takes back {@link #delete}. */
    static synchronized boolean putBack(Context c, SmartPlaylist p, int at) {
        if (get(c, p.id) != null) return false;
        List<SmartPlaylist> l = mine(c);
        l.add(Math.max(0, Math.min(at, l.size())), p);
        write(c);
        return true;
    }

    static synchronized JSONArray export(Context c) throws org.json.JSONException {
        JSONArray a = new JSONArray();
        for (SmartPlaylist p : mine(c)) a.put(p.json());
        return a;
    }

    /** Adds the playlists of a backup; one with the same id is replaced. */
    static synchronized void merge(Context c, JSONArray in) {
        List<SmartPlaylist> l = mine(c);
        for (int i = 0; i < Math.min(in.length(), 500); i++) {
            if (in.optJSONObject(i) == null) continue;
            SmartPlaylist p = of(in.optJSONObject(i));
            if (p.id.isEmpty() || p.name.isEmpty()) continue;
            l.removeIf(x -> x.id.equals(p.id));
            l.add(p);
        }
        write(c);
    }

    private static void write(Context c) {
        try {
            JSONArray a = export(c);
            File f = file(c), tmp = new File(f.getPath() + ".tmp");
            java.nio.file.Files.write(tmp.toPath(), a.toString().getBytes(StandardCharsets.UTF_8));
            java.nio.file.Files.move(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception ignored) {}
    }

    static synchronized void resetForTest() { own = null; }

    // ------------------------------------------------------------------ evaluation
    /** The songs of {@code library} this playlist holds now, in its order. */
    List<Player.Track> evaluate(List<Player.Track> library, Map<String, long[]> stats, long now) {
        List<Player.Track> out = new ArrayList<>();
        for (Player.Track t : library) if (matches(t, stats, now)) out.add(t);
        order(out, stats);
        if (limit > 0 && out.size() > limit) return new ArrayList<>(out.subList(0, limit));
        return out;
    }

    List<Player.Track> evaluate(Context c) {
        return evaluate(LocalMusic.songs, Recap.statsById(c), System.currentTimeMillis());
    }

    boolean matches(Player.Track t, Map<String, long[]> stats, long now) {
        if (rules.isEmpty()) return true;
        for (Rule r : rules) {
            boolean ok = test(r, t, stats.get(t.id), now);
            if (matchAll && !ok) return false;
            if (!matchAll && ok) return true;
        }
        return matchAll;
    }

    static boolean test(Rule r, Player.Track t, long[] stat, long now) {
        long plays = stat == null ? 0 : stat[0], last = stat == null ? 0 : stat[1];
        int n = r.number();
        switch (r.field) {
            case F_TITLE: return text(r, t.name);
            case F_ARTIST: return text(r, t.artist);
            case F_ALBUM: return text(r, t.albumGroup != null ? t.albumGroup : t.album);
            case F_ADDED:
                if (t.added <= 0) return false;
                return O_BEFORE.equals(r.op) ? now - t.added > n * DAY : now - t.added <= n * DAY;
            case F_GENRE: return text(r, t.genre);
            case F_FOLDER: return text(r, t.folder);
            case F_YEAR: return t.year > 0 && (O_LTE.equals(r.op) ? t.year <= n : t.year >= n);
            case F_QUALITY: return t.lossless == !O_LOSSY.equals(r.op);
            case F_PLAYS: return O_LTE.equals(r.op) ? plays <= n : plays >= n;
            case F_PLAYED:
                if (O_NEVER.equals(r.op)) return plays == 0;
                if (last <= 0) return O_BEFORE.equals(r.op) && plays > 0;
                return O_BEFORE.equals(r.op) ? now - last > n * DAY : now - last <= n * DAY;
            case F_LENGTH:
                long min = t.duration / 60000L;
                return O_LTE.equals(r.op) ? t.duration <= (n + 1) * 60000L - 1 && min <= n : min >= n;
            default: return false;
        }
    }

    private static boolean text(Rule r, String value) {
        String v = value == null ? "" : value.toLowerCase(Locale.ROOT).trim();
        String q = r.value == null ? "" : r.value.toLowerCase(Locale.ROOT).trim();
        if (q.isEmpty()) return true;
        switch (r.op) {
            case O_NOT_CONTAINS: return !v.contains(q);
            case O_IS: return v.equals(q);
            default: return v.contains(q);
        }
    }

    private void order(List<Player.Track> l, Map<String, long[]> stats) {
        final java.text.Collator col = java.text.Collator.getInstance();
        switch (sort) {
            case S_RECENT: Collections.sort(l, (a, b) -> Long.compare(stat(stats, b, 1), stat(stats, a, 1))); break;
            case S_ADDED: Collections.sort(l, (a, b) -> Long.compare(b.added, a.added)); break;
            case S_TITLE: Collections.sort(l, (a, b) -> col.compare(a.name, b.name)); break;
            case S_ARTIST: Collections.sort(l, (a, b) -> col.compare(a.artist, b.artist)); break;
            case S_ALBUM: {
                java.util.Comparator<Player.Track> inAlbum = LocalMusic.albumOrder();
                Collections.sort(l, (a, b) -> {
                    int c = col.compare(albumOf(a), albumOf(b));
                    if (c == 0) c = String.valueOf(a.albumUri).compareTo(String.valueOf(b.albumUri));   // two albums of one name
                    return c != 0 ? c : inAlbum.compare(a, b);
                });
                break;
            }
            case S_OLDEST: Collections.sort(l, (a, b) -> Long.compare(stat(stats, a, 1), stat(stats, b, 1))); break;
            case S_LONGEST: Collections.sort(l, (a, b) -> Long.compare(b.duration, a.duration)); break;
            case S_SHORTEST: Collections.sort(l, (a, b) -> Long.compare(a.duration, b.duration)); break;
            case S_RANDOM:
                // the same order all day, so the list does not jump each time the page opens
                Collections.shuffle(l, new Random(id.hashCode() * 31L + System.currentTimeMillis() / DAY));
                break;
            default:
                Collections.sort(l, (a, b) -> {
                    int c = Long.compare(stat(stats, b, 0), stat(stats, a, 0));
                    return c != 0 ? c : Long.compare(stat(stats, b, 1), stat(stats, a, 1));
                });
        }
    }

    private static String albumOf(Player.Track t) { return String.valueOf(t.albumGroup != null ? t.albumGroup : t.album); }

    private static long stat(Map<String, long[]> stats, Player.Track t, int i) {
        long[] v = stats.get(t.id);
        return v == null ? 0 : v[i];
    }

    // ------------------------------------------------------------------ words
    static String fieldName(Context c, String f) {
        switch (f) {
            case F_TITLE: return c.getString(R.string.smart_f_title);
            case F_ALBUM: return c.getString(R.string.smart_f_album);
            case F_ADDED: return c.getString(R.string.smart_f_added);
            case F_PLAYS: return c.getString(R.string.smart_f_plays);
            case F_PLAYED: return c.getString(R.string.smart_f_played);
            case F_LENGTH: return c.getString(R.string.smart_f_length);
            case F_YEAR: return c.getString(R.string.smart_f_year);
            case F_GENRE: return c.getString(R.string.smart_f_genre);
            case F_FOLDER: return c.getString(R.string.smart_f_folder);
            case F_QUALITY: return c.getString(R.string.smart_f_quality);
            default: return c.getString(R.string.smart_f_artist);
        }
    }

    /** The operators a field offers. */
    static String[] ops(String field) {
        switch (field) {
            case F_ADDED: return new String[]{O_WITHIN, O_BEFORE};
            case F_QUALITY: return new String[]{O_LOSSLESS, O_LOSSY};
            case F_PLAYS: case F_LENGTH: case F_YEAR: return new String[]{O_GTE, O_LTE};
            case F_PLAYED: return new String[]{O_WITHIN, O_BEFORE, O_NEVER};
            default: return new String[]{O_CONTAINS, O_NOT_CONTAINS, O_IS};
        }
    }

    static String defaultValue(String field) {
        switch (field) {
            case F_ADDED: case F_PLAYED: return "30";
            case F_PLAYS: return "3";
            case F_LENGTH: return "4";
            case F_YEAR: return "2020";
            default: return "";
        }
    }

    static String opName(Context c, Rule r) {
        int n = r.number();
        switch (r.field) {
            case F_ADDED: return c.getString(O_BEFORE.equals(r.op) ? R.string.smart_o_added_before : R.string.smart_o_added_within, n);
            case F_PLAYS: return c.getString(O_LTE.equals(r.op) ? R.string.smart_o_lte : R.string.smart_o_gte, n);
            case F_YEAR: return c.getString(O_LTE.equals(r.op) ? R.string.smart_o_year_lte : R.string.smart_o_year_gte, n);
            case F_QUALITY: return c.getString(O_LOSSY.equals(r.op) ? R.string.smart_o_lossy : R.string.smart_o_lossless);
            case F_LENGTH: return c.getString(O_LTE.equals(r.op) ? R.string.smart_o_len_lte : R.string.smart_o_len_gte, n);
            case F_PLAYED:
                if (O_NEVER.equals(r.op)) return c.getString(R.string.smart_o_never);
                return c.getString(O_BEFORE.equals(r.op) ? R.string.smart_o_not_played : R.string.smart_o_played_within, n);
            default:
                return c.getString(O_NOT_CONTAINS.equals(r.op) ? R.string.smart_o_not_contains : O_IS.equals(r.op) ? R.string.smart_o_is : R.string.smart_o_contains);
        }
    }

    static String describe(Context c, Rule r) {
        String s = fieldName(c, r.field) + " · " + opName(c, r);
        return r.isText() ? s + " · " + (r.value.isEmpty() ? "…" : r.value) : s;
    }

    static String[] sorts() { return new String[]{S_PLAYS, S_RECENT, S_OLDEST, S_ADDED, S_TITLE, S_ARTIST, S_ALBUM, S_LONGEST, S_SHORTEST, S_RANDOM}; }

    static String sortName(Context c, String s) {
        switch (s) {
            case S_RECENT: return c.getString(R.string.smart_s_recent);
            case S_ADDED: return c.getString(R.string.smart_s_added);
            case S_TITLE: return c.getString(R.string.smart_s_title);
            case S_ARTIST: return c.getString(R.string.smart_s_artist);
            case S_ALBUM: return c.getString(R.string.smart_s_album);
            case S_OLDEST: return c.getString(R.string.smart_s_oldest);
            case S_LONGEST: return c.getString(R.string.smart_s_longest);
            case S_SHORTEST: return c.getString(R.string.smart_s_shortest);
            case S_RANDOM: return c.getString(R.string.smart_s_random);
            default: return c.getString(R.string.smart_s_plays);
        }
    }

    static String limitName(Context c, int limit) {
        return limit <= 0 ? c.getString(R.string.smart_limit_none) : c.getString(R.string.smart_limit_n, limit);
    }

    static int icon(SmartPlaylist p) {
        switch (p.id) {
            case "top": return Icons.HEART;
            case "new": return Icons.CLOCK;
            case "forgotten": return Icons.RECAP;
            case "unplayed": return Icons.SPARKLE;
            default: return Icons.LIST;
        }
    }

    /** A home/library card for this playlist (its cover is the first song's). */
    static Widgets.Item item(Context c, SmartPlaylist p, List<Player.Track> songs) {
        Widgets.Item i = new Widgets.Item();
        i.type = "smart";
        i.id = p.id;
        i.uri = p.uri();
        i.title = p.title(c);
        i.count = songs.size();
        i.icon = icon(p);
        i.image = songs.isEmpty() ? null : songs.get(0).art;
        return i;
    }

    // ================================================================== pages
    /** Every smart playlist, and a button for a new one. */
    static final class ListPage extends Page {
        ListPage(MainActivity m) {
            super(m, m.getString(R.string.smart_title), true);
            back = true;
            headerIcons = new int[0];
        }

        @Override void build() {
            MainActivity m = main;
            LinearLayout row = new LinearLayout(m);
            row.setPadding(Ui.dp(16), Ui.dp(8), Ui.dp(16), Ui.dp(10));
            row.addView(Pages.DetailPage.pillButton(m, Icons.SPARKLE, m.getString(R.string.smart_new), true,
                    v -> m.push(new EditPage(m, (String) null))), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(46)));
            content.addView(row, Widgets.MW);
            Map<String, long[]> stats = Recap.statsById(m);
            long now = System.currentTimeMillis();
            for (SmartPlaylist p : all(m)) {
                List<Player.Track> songs = p.evaluate(LocalMusic.songs, stats, now);
                Widgets.Item it = item(m, p, songs);
                it.subtitle = m.getString(R.string.smart_limit_n, songs.size()) + " · "
                        + (p.builtin ? m.getString(R.string.smart_builtin_note) : m.getString(R.string.smart_user_note, p.rules.size()));
                View v = Pages.entityRow(m, it);
                v.setOnClickListener(x -> m.push(new DetailPage(m, p.id)));
                content.addView(v, Widgets.MW);
            }
        }
    }

    /** One smart playlist: its songs now, play / shuffle, and a menu (edit, move to another service, delete). */
    static final class DetailPage extends Page implements Pages.MenuPage {
        final String id;
        private List<Widgets.Item> items = new ArrayList<>();

        DetailPage(MainActivity m, String id) {
            super(m, titleOf(m, id), true);
            this.id = id;
            back = true;
            headerIcons = new int[]{Icons.MORE};
        }

        private static String titleOf(MainActivity m, String id) {
            SmartPlaylist p = get(m, id);
            return p == null ? m.getString(R.string.smart_title) : p.title(m);
        }

        @Override void build() {
            MainActivity m = main;
            SmartPlaylist p = get(m, id);
            if (p == null) return;
            if (Pages.localBlocked(this, content)) return;
            List<Player.Track> songs = p.evaluate(m);
            items = new ArrayList<>();
            for (Player.Track t : songs) items.add(LocalMusic.item(t));
            content.addView(Widgets.caption(m, describeAll(m, p)));
            if (items.isEmpty()) {
                content.addView(Widgets.messageCard(m, Icons.SPARKLE, m.getString(R.string.smart_empty),
                        p.builtin ? null : m.getString(R.string.smart_edit), p.builtin ? null : v -> m.push(new EditPage(m, id))));
                return;
            }
            LinearLayout row = new LinearLayout(m);
            row.setPadding(Ui.dp(16), Ui.dp(8), Ui.dp(16), Ui.dp(10));
            row.addView(Pages.DetailPage.pillButton(m, Icons.PLAY_SMALL, m.getString(R.string.play), true,
                    v -> m.playList(items, 0, p.uri())), new LinearLayout.LayoutParams(0, Ui.dp(48), 1f));
            row.addView(new View(m), new LinearLayout.LayoutParams(Ui.dp(12), 1));
            row.addView(Pages.DetailPage.pillButton(m, Icons.SHUFFLE, m.getString(R.string.shuffle), false, v -> {
                Player.shuffle = true;
                m.playList(items, (int) (Math.random() * items.size()), p.uri());
            }), new LinearLayout.LayoutParams(0, Ui.dp(48), 1f));
            content.addView(row, Widgets.MW);
            window = new RowWindow(m, this, DetailPanel.SongRow.height());
            content.addView(window, Widgets.MW);
            final List<Widgets.Item> list = items;
            window.show(list.size(), i -> new DetailPanel.SongRow(m, list.get(i), i + 1, Ui.text2(), null, list.get(i).track.duration,
                    v -> m.playList(list, i, p.uri()), v -> m.trackMenu(list.get(i), v)));
        }

        private static String describeAll(Context c, SmartPlaylist p) {
            List<String> parts = new ArrayList<>();
            for (Rule r : p.rules) parts.add(describe(c, r));
            String rules = android.text.TextUtils.join(p.matchAll ? " · " : " / ", parts);
            return rules + "\n" + sortName(c, p.sort) + " · " + limitName(c, p.limit);
        }

        @Override public void openMenu(RectF anchor) {
            MainActivity m = main;
            SmartPlaylist p = get(m, id);
            if (p == null) return;
            List<GlassMenu.Entry> e = new ArrayList<>();
            m.addQueueAllEntries(items, p.title(m), e);
            if (p.builtin) e.add(new GlassMenu.Entry(m.getString(R.string.smart_duplicate), Icons.QUEUE, false, () -> {
                SmartPlaylist c = p.copy();
                c.builtin = false;
                c.id = null;
                c.name = p.title(m);
                c.nameRes = 0;
                m.push(new EditPage(m, c));
            }));
            else e.add(new GlassMenu.Entry(m.getString(R.string.smart_edit), Icons.APPEARANCE, false, () -> m.push(new EditPage(m, id))));
            if (!items.isEmpty()) e.add(new GlassMenu.Entry(m.getString(R.string.xfer_action), Icons.SHARE, false,
                    () -> PlaylistTransfer.start(m, p.title(m), items)));
            if (!items.isEmpty()) e.add(new GlassMenu.Entry(m.getString(R.string.smart_to_shared), Icons.PLUS, false, () -> saveAsShared(p.title(m))));
            if (!p.builtin) e.add(new GlassMenu.Entry(m.getString(R.string.smart_delete), Icons.CLOSE, false, () -> deleteWithUndo(p)));
            GlassMenu.show(m, anchor, e);
        }

        /** B1D3: the songs of right now as a shared playlist, which no longer changes with the rules. */
        private void saveAsShared(String name) {
            UnifiedPlaylist.Playlist made = UnifiedPlaylist.create(main, name, "");
            if (made == null) return;
            List<UnifiedPlaylist.Entry> entries = new ArrayList<>();
            for (Widgets.Item it : items) entries.add(UnifiedPlaylist.Entry.fromTrack(it.track));
            UnifiedPlaylist.addEntries(main, made.id, entries);
            main.push(new Pages.UnifiedPlaylistDetailPage(main, made.id));
        }

        private void deleteWithUndo(SmartPlaylist p) {
            int at = mine(main).indexOf(p);
            delete(main, p.id);
            main.popDeleted();
            UndoPill.offer(main, R.string.upl_deleted, () -> putBack(main, p, at));
        }
    }

    /** Making or changing a smart playlist: name, rules, order and size, with the number of songs it holds now. */
    static final class EditPage extends Page {
        private final SmartPlaylist draft;

        EditPage(MainActivity m, String id) { this(m, draftOf(m, id)); }

        EditPage(MainActivity m, SmartPlaylist draft) {
            super(m, m.getString(draft.id == null ? R.string.smart_new : R.string.smart_edit), true);
            this.draft = draft;
            back = true;
            headerIcons = new int[0];
        }

        private static SmartPlaylist draftOf(MainActivity m, String id) {
            SmartPlaylist p = id == null ? null : get(m, id);
            if (p != null) return p.copy();
            SmartPlaylist d = new SmartPlaylist();
            d.name = m.getString(R.string.smart_name_default);
            d.rules.add(new Rule(F_PLAYS, O_GTE, "3"));
            return d;
        }

        @Override void build() {
            MainActivity m = main;
            Widgets.Group head = new Widgets.Group(m, null);
            head.row(Icons.APPEARANCE, Ui.ACCENT, m.getString(R.string.smart_name), draft.name, true,
                    v -> ask(m.getString(R.string.smart_name), draft.name, false, s -> { if (!s.isEmpty()) draft.name = s; rebuild(); }));
            head.row(Icons.CHECK, Ui.ACCENT, m.getString(R.string.smart_match),
                    m.getString(draft.matchAll ? R.string.smart_match_all : R.string.smart_match_any), true, v -> {
                        draft.matchAll = !draft.matchAll;
                        rebuild();
                    });
            content.addView(head, Widgets.MW);

            Widgets.Group rules = new Widgets.Group(m, m.getString(R.string.smart_rules));
            for (int i = 0; i < draft.rules.size(); i++) {
                final int at = i;
                View r = rules.row(Icons.SLIDERS, Ui.ACCENT, describe(m, draft.rules.get(i)), null, true, null);
                r.setOnClickListener(v -> ruleMenu(at, Widgets.rectOf(v)));
            }
            rules.row(Icons.PLUS, Ui.ACCENT, m.getString(R.string.smart_add_rule), null, true, v -> {
                draft.rules.add(new Rule(F_ARTIST, O_CONTAINS, ""));
                fieldMenu(draft.rules.size() - 1, Widgets.rectOf(v));
            });
            content.addView(rules, Widgets.MW);

            Widgets.Group order = new Widgets.Group(m, null);
            order.row(Icons.SORT, Ui.ACCENT, m.getString(R.string.smart_sort), sortName(m, draft.sort), true, v -> sortMenu(Widgets.rectOf(v)));
            order.row(Icons.LIST, Ui.ACCENT, m.getString(R.string.smart_limit), limitName(m, draft.limit), true, v -> limitMenu(Widgets.rectOf(v)));
            content.addView(order, Widgets.MW);

            int n = draft.evaluate(m).size();
            content.addView(Widgets.caption(m, m.getString(R.string.smart_preview, n)));
            LinearLayout row = new LinearLayout(m);
            row.setPadding(Ui.dp(16), Ui.dp(10), Ui.dp(16), Ui.dp(10));
            row.addView(Pages.DetailPage.pillButton(m, Icons.CHECK, m.getString(R.string.save), true, v -> {
                save(m, draft);
                m.pop();
                Page under = m.currentPage();
                if (under != null) under.rebuild();
            }), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(48)));
            content.addView(row, Widgets.MW);
        }

        private void ruleMenu(int at, RectF anchor) {
            Rule r = draft.rules.get(at);
            List<GlassMenu.Entry> e = new ArrayList<>();
            e.add(new GlassMenu.Entry(fieldName(main, r.field), Icons.SLIDERS, false, () -> fieldMenu(at, anchor)));
            e.add(new GlassMenu.Entry(opName(main, r), Icons.SORT, false, () -> opMenu(at, anchor)));
            if (r.hasValue()) e.add(new GlassMenu.Entry(main.getString(R.string.smart_value) + ": " + (r.value.isEmpty() ? "…" : r.value),
                    Icons.APPEARANCE, false, () -> askValue(at)));
            e.add(new GlassMenu.Entry(main.getString(R.string.smart_remove_rule), Icons.CLOSE, false, () -> { draft.rules.remove(at); rebuild(); }));
            GlassMenu.show(main, anchor, e);
        }

        private void fieldMenu(int at, RectF anchor) {
            List<GlassMenu.Entry> e = new ArrayList<>();
            Rule r = draft.rules.get(at);
            for (String f : new String[]{F_ARTIST, F_ALBUM, F_TITLE, F_GENRE, F_YEAR, F_ADDED, F_PLAYS, F_PLAYED, F_LENGTH, F_QUALITY, F_FOLDER}) {
                e.add(new GlassMenu.Entry(fieldName(main, f), f.equals(r.field) ? Icons.CHECK : 0, f.equals(r.field), () -> {
                    boolean changed = !f.equals(r.field);
                    r.field = f;
                    if (changed) { r.op = ops(f)[0]; r.value = defaultValue(f); }
                    rebuild();
                    if (r.isText() && r.value.isEmpty()) askValue(at);
                }));
            }
            GlassMenu.show(main, anchor, e);
        }

        private void opMenu(int at, RectF anchor) {
            Rule r = draft.rules.get(at);
            List<GlassMenu.Entry> e = new ArrayList<>();
            for (String o : ops(r.field)) {
                Rule probe = new Rule(r.field, o, r.value.isEmpty() ? defaultValue(r.field) : r.value);
                e.add(new GlassMenu.Entry(opName(main, probe), o.equals(r.op) ? Icons.CHECK : 0, o.equals(r.op), () -> {
                    r.op = o;
                    if (!r.isText() && r.value.isEmpty()) r.value = defaultValue(r.field);
                    rebuild();
                }));
            }
            GlassMenu.show(main, anchor, e);
        }

        private void askValue(int at) {
            Rule r = draft.rules.get(at);
            ask(fieldName(main, r.field), r.value, !r.isText(), s -> { r.value = s; rebuild(); });
        }

        private void sortMenu(RectF anchor) {
            List<GlassMenu.Entry> e = new ArrayList<>();
            for (String s : sorts())
                e.add(new GlassMenu.Entry(sortName(main, s), s.equals(draft.sort) ? Icons.CHECK : 0, s.equals(draft.sort), () -> { draft.sort = s; rebuild(); }));
            GlassMenu.show(main, anchor, e);
        }

        private void limitMenu(RectF anchor) {
            List<GlassMenu.Entry> e = new ArrayList<>();
            for (int l : LIMITS)
                e.add(new GlassMenu.Entry(limitName(main, l), l == draft.limit ? Icons.CHECK : 0, l == draft.limit, () -> { draft.limit = l; rebuild(); }));
            GlassMenu.show(main, anchor, e);
        }

        private void ask(String title, String value, boolean number, java.util.function.Consumer<String> done) {
            EditText in = new EditText(main);
            in.setSingleLine(true);
            in.setText(value);
            in.setSelection(in.getText().length());
            if (number) in.setInputType(InputType.TYPE_CLASS_NUMBER);
            LinearLayout box = new LinearLayout(main);
            box.setPadding(Ui.dp(22), Ui.dp(8), Ui.dp(22), 0);
            box.addView(in, Widgets.MW);
            new android.app.AlertDialog.Builder(main)
                    .setTitle(title)
                    .setView(box)
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.save, (d, w) -> done.accept(in.getText().toString().trim()))
                    .show();
        }
    }
}
