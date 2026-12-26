package com.oneuibook.prism;

import android.content.Context;
import android.graphics.RectF;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.regex.Matcher;

/**
 * B1B4: copies a playlist to another service. Each song is looked up on the target by title, artist and length;
 * what is found becomes a new playlist there (Spotify, YouTube Music, TIDAL), a shared Prism playlist, or a
 * playlist of the matching songs on this device. Songs that are not found can be picked by hand first (B1D1).
 */
final class PlaylistTransfer {
    private PlaylistTransfer() {}

    static final String T_SPOTIFY = "spotify", T_YTM = "ytm", T_TIDAL = "tidal", T_SHARED = "shared", T_LOCAL = "local";
    /** Good enough: the same title and one artist in common, or nearly the same title with the right length. */
    static final double ACCEPT = 1.2;

    /** One song of the playlist being moved. */
    static final class Song {
        String title = "", artist = "", album = "", source = "";
        long ms;
        Widgets.Item item;

        static Song of(Widgets.Item it) {
            Song s = new Song();
            s.item = it;
            Player.Track t = it.track;
            if (t == null && it.raw != null) {
                JSONObject raw = it.raw.optJSONObject("track") != null ? it.raw.optJSONObject("track") : it.raw;
                t = Player.Track.from(raw);
            }
            if (t != null) {
                s.title = nz(t.name);
                s.artist = LocalMusic.knownArtist(t.artist);
                s.album = nz(t.album);
                s.ms = t.duration;
                s.source = UnifiedPlaylist.sourceOf(t);
            } else {
                s.title = nz(it.title);
                s.artist = nz(it.subtitle);
                s.source = UnifiedPlaylist.sourceOfUri(it.uri);
            }
            // YouTube Music items without a known length carry a 3:30 placeholder
            if (UnifiedPlaylist.SRC_YTM.equals(s.source) && s.ms == 210_000L) s.ms = 0;
            return s;
        }

        String query() { return (title + " " + firstArtist(artist)).trim(); }
    }

    /** A song found on the target service. */
    static final class Hit {
        final String id, uri, title, artist;
        final long ms;
        final Widgets.Item item;

        Hit(String id, String uri, String title, String artist, long ms, Widgets.Item item) {
            this.id = id; this.uri = uri; this.title = nz(title); this.artist = nz(artist); this.ms = ms; this.item = item;
        }

        static Hit of(Widgets.Item it) {
            Player.Track t = it.track;
            if (t == null) return new Hit(it.id, it.uri, it.title, it.subtitle, 0, it);
            long ms = t.id != null && t.id.startsWith("ytm:") && t.duration == 210_000L ? 0 : t.duration;
            return new Hit(t.id, t.uri, t.name, t.artist, ms, it);
        }
    }

    /** What one lookup brought: the song, or the closest ones. {@code failed}: the service did not answer. */
    static final class Look {
        Hit pick;
        List<Hit> near = new ArrayList<>();
        boolean failed;
    }

    static final class Result {
        final String target;
        final List<Song> songs;
        final Look[] looks;
        String error;

        Result(String target, List<Song> songs) {
            this.target = target;
            this.songs = songs;
            looks = new Look[songs.size()];
        }

        /** In the order of the playlist, songs picked by hand included. */
        List<Hit> found() {
            List<Hit> l = new ArrayList<>();
            for (Look k : looks) if (k != null && k.pick != null) l.add(k.pick);
            return l;
        }

        List<Integer> missing() {
            List<Integer> l = new ArrayList<>();
            for (int i = 0; i < looks.length; i++) if (looks[i] == null || looks[i].pick == null) l.add(i);
            return l;
        }

        /** Not looked up, or the service did not answer: worth asking again. */
        List<Integer> open() {
            List<Integer> l = new ArrayList<>();
            for (int i = 0; i < looks.length; i++) if (looks[i] == null || looks[i].failed) l.add(i);
            return l;
        }
    }

    // ================================================================== matching (pure)
    private static String nz(String s) { return s == null ? "" : s; }

    static String firstArtist(String artists) {
        String a = nz(artists);
        for (String sep : new String[]{",", " & ", " feat", " ft.", " x ", " X ", "、", " · ", ";"}) {
            int i = a.indexOf(sep);
            if (i > 0) a = a.substring(0, i);
        }
        return a.trim();
    }

    /** Lower case, without accents, brackets ("(feat. …)", "[Remastered]"), "- Remaster" tails or punctuation. */
    static String norm(String s) {
        String whole = Normalizer.normalize(nz(s), Normalizer.Form.NFKD).replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT);
        String t = whole.replaceAll("[(\\[（【][^)\\]）】]*[)\\]）】]", " ");
        t = t.replaceAll("\\s[-–—]\\s.*(remaster|version|edit|mix|live|mono|stereo|ver\\.?).*$", " ");
        t = t.replaceAll("\\b(feat|ft)\\.?\\s.*$", " ");
        t = lettersOf(t);
        return t.isEmpty() ? lettersOf(whole) : t;   // a title that is all in brackets
    }

    private static String lettersOf(String s) { return s.replaceAll("[^\\p{L}\\p{N}]+", " ").trim(); }

    // B1E3: another recording of the song, said in brackets or after a dash. The same words as in transfer.js.
    private static final Pattern NOTE = Pattern.compile("[(\\[（【]([^)\\]）】]*)[)\\]）】]|\\s[-–—]\\s(.*)$");
    private static final String[][] VERSIONS = {
            {"live", "\\blive\\b|라이브|ライブ"}, {"remix", "\\bremix|리믹스|リミックス"}, {"inst", "\\binst(rumental)?\\b|karaoke|노래방|カラオケ|\\bmr\\b"},
            {"acoustic", "acoustic|어쿠스틱|アコースティック"}, {"cover", "\\bcover\\b|커버|カバー"}, {"demo", "\\bdemo\\b|데모"}, {"speed", "sped up|slowed|nightcore"}};

    /** "live", "remix" … as one word; "" for the plain recording. */
    static String versionOf(String title) {
        StringBuilder notes = new StringBuilder();
        Matcher m = NOTE.matcher(Normalizer.normalize(nz(title), Normalizer.Form.NFKC).toLowerCase(Locale.ROOT));
        while (m.find()) notes.append(' ').append(m.group(1) != null ? m.group(1) : m.group(2));
        StringBuilder out = new StringBuilder();
        for (String[] v : VERSIONS) if (Pattern.compile(v[1]).matcher(notes).find()) out.append(v[0]).append(' ');
        return out.toString().trim();
    }

    private static Set<String> words(String normed) {
        return new HashSet<>(Arrays.asList(normed.isEmpty() ? new String[0] : normed.split(" ")));
    }

    static double score(Song want, String title, String artist, long ms) {
        String t1 = norm(want.title), t2 = norm(title);
        if (t1.isEmpty() || t2.isEmpty()) return 0;
        double s;
        if (t1.equals(t2)) s = 1.0;
        else if (t1.replace(" ", "").equals(t2.replace(" ", ""))) s = 0.95;
        else if (t1.contains(t2) || t2.contains(t1)) s = 0.75;
        else {
            Set<String> a = words(t1), b = words(t2), both = new HashSet<>(a);
            both.retainAll(b);
            Set<String> any = new HashSet<>(a);
            any.addAll(b);
            s = any.isEmpty() ? 0 : 0.7 * both.size() / any.size();
        }
        if (!versionOf(want.title).equals(versionOf(title))) s -= 0.35;
        Set<String> wa = words(norm(want.artist)), ha = words(norm(artist));
        if (wa.isEmpty() || ha.isEmpty()) s += 0.15;
        else {
            Set<String> common = new HashSet<>(wa);
            common.retainAll(ha);
            String fa = norm(firstArtist(want.artist)).replace(" ", ""), fh = norm(artist).replace(" ", "");
            s += !common.isEmpty() || (!fa.isEmpty() && fh.contains(fa)) ? 0.5 : -0.3;
        }
        if (want.ms > 0 && ms > 0) {
            long d = Math.abs(want.ms - ms);
            s += d <= 3000 ? 0.3 : d <= 10_000 ? 0.1 : d > 30_000 ? -0.4 : 0;
        }
        return s;
    }

    /** The best of {@code hits} for this song, or null when none is close enough. */
    static Hit best(Song want, List<Hit> hits) {
        Hit best = null;
        double top = ACCEPT;
        for (Hit h : hits) {
            double sc = score(want, h.title, h.artist, h.ms);
            if (best == null ? sc >= top : sc > top) { top = sc; best = h; }   // as good as another: the one the service names first
        }
        return best;
    }

    /**
     * Offered when no hit is close enough by itself, best first. The title counts most: the artist may be written
     * in another script (IU, 아이유) and a live version has another length.
     */
    static List<Hit> near(Song want, List<Hit> hits) {
        Song titleOnly = new Song();
        titleOnly.title = want.title;
        java.util.Map<Hit, Double> scores = new java.util.IdentityHashMap<>();
        List<Hit> l = new ArrayList<>();
        for (Hit h : hits) {
            double sameTitle = score(titleOnly, h.title, "", 0) - 0.15;
            if (sameTitle < 0.2) continue;
            scores.put(h, 2 * sameTitle + score(want, h.title, h.artist, h.ms));
            l.add(h);
        }
        l.sort((a, b) -> Double.compare(scores.get(b), scores.get(a)));
        return new ArrayList<>(l.subList(0, Math.min(8, l.size())));
    }

    // ================================================================== targets
    static String targetName(Context c, String target) {
        switch (target) {
            case T_SPOTIFY: return "Spotify";
            case T_YTM: return c.getString(R.string.source_ytm);
            case T_TIDAL: return c.getString(R.string.source_tidal);
            case T_LOCAL: return c.getString(R.string.xfer_local);
            default: return c.getString(R.string.xfer_shared);
        }
    }

    static int targetIcon(String target) {
        switch (target) {
            case T_SPOTIFY: return Icons.SPOTIFY;
            case T_YTM: return Icons.YTM;
            case T_TIDAL: return Icons.TIDAL;
            case T_LOCAL: return Icons.PRISM;
            default: return Icons.LIST;
        }
    }

    /** Where these songs can go: not back to the one service they all come from. */
    static List<String> targets(Context c, List<Song> songs) {
        Set<String> from = new HashSet<>();
        for (Song s : songs) from.add(s.source);
        String only = from.size() == 1 ? from.iterator().next() : "";
        List<String> l = new ArrayList<>();
        if (!UnifiedPlaylist.SRC_SPOTIFY.equals(only)) l.add(T_SPOTIFY);
        if (!UnifiedPlaylist.SRC_YTM.equals(only)) l.add(T_YTM);
        if (!UnifiedPlaylist.SRC_TIDAL.equals(only)) l.add(T_TIDAL);
        if (!UnifiedPlaylist.SRC_LOCAL.equals(only)) l.add(T_LOCAL);
        l.add(T_SHARED);
        return l;
    }

    static boolean signedIn(Context c, String target) {
        switch (target) {
            case T_SPOTIFY: return Spotify.loggedIn();
            case T_YTM: return YouTubeMusic.signedIn(c);
            case T_TIDAL: return Tidal.loggedIn();
            default: return true;
        }
    }

    // ================================================================== flow
    /** Asks where to, then moves the songs with a progress window. */
    static void start(MainActivity m, String name, List<Widgets.Item> items) {
        if (items == null || items.isEmpty()) return;
        List<Song> songs = new ArrayList<>();
        for (Widgets.Item it : items) if (it != null) songs.add(Song.of(it));
        List<GlassMenu.Entry> e = new ArrayList<>();
        for (String t : targets(m, songs)) e.add(new GlassMenu.Entry(targetName(m, t), targetIcon(t), false, () -> {
            if (!signedIn(m, t)) { Player.toast(m.getString(R.string.xfer_login, targetName(m, t))); return; }
            look(m, name, new Result(t, songs));
        }));
        RectF anchor = new RectF(Ui.screenW / 2f - 1, Ui.screenH / 2f - 1, Ui.screenW / 2f + 1, Ui.screenH / 2f + 1);
        GlassMenu.sheet(m, anchor, m.getString(R.string.xfer_pick, name), e, null);
    }

    /** Looks up what is still open, then makes the playlist, or first shows what was not found. */
    private static void look(MainActivity m, String name, Result r) {
        List<Integer> open = r.open();
        AtomicBoolean stop = new AtomicBoolean();
        LinearLayout box = new LinearLayout(m);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(22), Ui.dp(16), Ui.dp(22), Ui.dp(4));
        TextView label = Ui.text(m, m.getString(R.string.xfer_working, 0, open.size()), 15, Ui.medium, Ui.text());
        ProgressBar bar = new ProgressBar(m, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(Math.max(1, open.size()));
        box.addView(label, Widgets.MW);
        box.addView(bar, Widgets.MW);
        android.app.AlertDialog dlg = new android.app.AlertDialog.Builder(m)
                .setTitle(targetName(m, r.target))
                .setView(box)
                .setCancelable(false)
                .setNegativeButton(R.string.cancel, (d, w) -> stop.set(true))
                .show();
        List<Player.Track> library = new ArrayList<>(LocalMusic.songs);
        Context app = m.getApplicationContext();
        new Thread(() -> {
            lookUp(app, r, library, stop, (done, total) -> Spotify.MAIN.post(() -> {
                bar.setProgress(done);
                label.setText(m.getString(R.string.xfer_working, done, total));
            }));
            Spotify.MAIN.post(() -> {
                try { dlg.dismiss(); } catch (Exception ignored) {}
                if (stop.get()) Player.toast(R.string.xfer_cancelled);
                else if (!m.isDestroyed()) review(m, name, r);
            });
        }, "prism-transfer").start();
    }

    interface Progress { void step(int done, int total); }

    /** Off the main thread. Only songs that are still open are looked up. */
    static void lookUp(Context c, Result r, List<Player.Track> library, AtomicBoolean stop, Progress progress) {
        List<Integer> open = r.open();
        for (int n = 0; n < open.size() && !stop.get(); n++) {
            int i = open.get(n);
            r.looks[i] = look(c, r.songs.get(i), r.target, library);
            if (progress != null) progress.step(n + 1, open.size());
        }
    }

    /** Before anything is made: the songs not found, each of which can be picked by hand. */
    static void review(MainActivity m, String name, Result r) {
        List<Integer> missing = r.missing();
        if (missing.isEmpty()) { make(m, name, r); return; }
        CharSequence[] rows = new CharSequence[missing.size()];
        for (int k = 0; k < rows.length; k++) {
            int i = missing.get(k);
            boolean failed = r.looks[i] == null || r.looks[i].failed;
            rows[k] = r.songs.get(i).title + "\n" + (failed ? m.getString(R.string.xfer_offline) : r.songs.get(i).artist);
        }
        int found = r.found().size();
        android.app.AlertDialog.Builder b = new android.app.AlertDialog.Builder(m)
                .setTitle(m.getString(R.string.xfer_review, missing.size()))
                .setCancelable(false)
                .setItems(rows, (d, k) -> choose(m, name, r, missing.get(k)))
                .setNegativeButton(R.string.cancel, null);
        if (found > 0) b.setPositiveButton(m.getString(R.string.xfer_make, found), (d, w) -> make(m, name, r));
        if (!r.open().isEmpty()) b.setNeutralButton(R.string.xfer_again, (d, w) -> look(m, name, r));
        b.show();
    }

    /** The closest hits for one song, and a search of its own. */
    private static void choose(MainActivity m, String name, Result r, int at) {
        Song song = r.songs.get(at);
        LinearLayout box = new LinearLayout(m);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(20), Ui.dp(8), Ui.dp(20), 0);
        android.widget.EditText words = new android.widget.EditText(m);
        words.setSingleLine(true);
        words.setText(song.query());
        words.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        box.addView(words, Widgets.MW);
        TextView note = Ui.text(m, "", 13.5f, Ui.regular, Ui.text2());
        note.setPadding(0, Ui.dp(8), 0, Ui.dp(4));
        box.addView(note, Widgets.MW);
        android.widget.ListView list = new android.widget.ListView(m);
        box.addView(list, new LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(280)));
        List<Hit> hits = new ArrayList<>();
        android.widget.ArrayAdapter<String> rows = new android.widget.ArrayAdapter<>(m, android.R.layout.simple_list_item_1);
        list.setAdapter(rows);
        android.app.AlertDialog dlg = new android.app.AlertDialog.Builder(m)
                .setTitle(song.title)
                .setView(box)
                .setCancelable(false)
                .setPositiveButton(R.string.xfer_search, null)
                .setNegativeButton(R.string.xfer_back, (d, w) -> review(m, name, r))
                .show();
        Consumer<List<Hit>> show = l -> {
            hits.clear();
            hits.addAll(l);
            rows.clear();
            for (Hit h : l) rows.add(h.title + "\n" + h.artist + (h.ms > 0 ? " · " + Ui.time(h.ms) : ""));
            note.setText(l.isEmpty() ? m.getString(R.string.xfer_no_hits) : "");
        };
        show.accept(r.looks[at] == null ? new ArrayList<>() : r.looks[at].near);
        list.setOnItemClickListener((parent, v, k, id) -> {
            Look chosen = new Look();
            chosen.pick = hits.get(k);
            r.looks[at] = chosen;
            dlg.dismiss();
            review(m, name, r);
        });
        List<Player.Track> library = new ArrayList<>(LocalMusic.songs);
        Runnable search = () -> searchFor(m, words.getText().toString().trim(), r.target, library, note, show);
        // the button's own listener, so that a search does not close the window
        dlg.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> search.run());
        words.setOnEditorActionListener((v, action, e) -> { search.run(); return true; });
    }

    private static void searchFor(MainActivity m, String words, String target, List<Player.Track> library, TextView note, Consumer<List<Hit>> show) {
        if (words.isEmpty()) return;
        note.setText(R.string.xfer_searching);
        note.setTag(words);
        new Thread(() -> {
            List<Hit> hits = null;
            try { hits = search(m, words, target, library); } catch (Exception unanswered) {}
            List<Hit> got = hits;
            Spotify.MAIN.post(() -> {
                if (!words.equals(note.getTag())) return;   // a later search is on its way
                if (got == null) note.setText(R.string.xfer_offline);
                else show.accept(got);
            });
        }, "prism-transfer-search").start();
    }

    private static void make(MainActivity m, String name, Result r) {
        android.app.AlertDialog dlg = new android.app.AlertDialog.Builder(m)
                .setTitle(targetName(m, r.target))
                .setMessage(R.string.xfer_creating)
                .setCancelable(false)
                .show();
        Context app = m.getApplicationContext();
        new Thread(() -> {
            try { create(app, name, r.target, r.found()); }
            catch (Exception e) { r.error = String.valueOf(e.getMessage()); }
            Spotify.MAIN.post(() -> {
                try { dlg.dismiss(); } catch (Exception ignored) {}
                if (!m.isDestroyed()) report(m, r);
            });
        }, "prism-transfer").start();
    }

    // ------------------------------------------------------------------ looking up
    static Hit find(Context c, Song s, String target, List<Player.Track> library) { return look(c, s, target, library).pick; }

    static Look look(Context c, Song s, String target, List<Player.Track> library) {
        Look k = new Look();
        if (T_SHARED.equals(target)) {
            k.pick = new Hit(s.item.id, s.item.uri, s.title, s.artist, s.ms, s.item);
            return k;
        }
        try {
            List<Hit> hits;
            if (T_LOCAL.equals(target)) hits = localHits(library);
            else if (T_SPOTIFY.equals(target)) {
                String by = firstArtist(s.artist);
                hits = search(c, "track:" + s.title + (by.isEmpty() ? "" : " artist:" + by), target, library);
                if (best(s, hits) == null) hits.addAll(search(c, s.query(), target, library));
            } else hits = search(c, s.query(), target, library);
            k.pick = best(s, hits);
            if (k.pick == null) k.near = near(s, hits);
        } catch (Exception unanswered) {
            k.failed = true;
        }
        return k;
    }

    /** What the target has for these words; throws when it could not be asked. */
    private static List<Hit> search(Context c, String words, String target, List<Player.Track> library) throws Exception {
        List<Hit> hits;
        switch (target) {
            case T_SPOTIFY: hits = spotify(words); break;
            case T_YTM: hits = items(cb -> YouTubeMusic.searchAll(words, b -> cb.accept(b.tracks))); break;
            case T_TIDAL: hits = items(cb -> Tidal.search(words, b -> cb.accept(b.tracks))); break;
            default: {
                hits = new ArrayList<>();
                String[] want = norm(words).split(" ");
                for (Hit h : localHits(library)) {
                    String has = norm(h.title) + " " + norm(h.artist);
                    boolean all = true;
                    for (String w : want) all &= has.contains(w);
                    if (all && hits.size() < 50) hits.add(h);
                }
                return hits;
            }
        }
        if (hits.isEmpty() && c.getSystemService(android.net.ConnectivityManager.class).getActiveNetwork() == null)
            throw new java.io.IOException("offline");
        return hits;
    }

    private static List<Hit> localHits(List<Player.Track> library) {
        List<Hit> l = new ArrayList<>();
        for (Player.Track t : library) l.add(new Hit(t.id, t.uri, t.name, t.artist, t.duration, LocalMusic.item(t)));
        return l;
    }

    private static List<Hit> spotify(String words) throws Exception {
        JSONObject o = Spotify.call("GET", "/search?type=track&limit=8&q=" + Spotify.enc(words), null);
        JSONObject tracks = o == null ? null : o.optJSONObject("tracks");
        JSONArray arr = tracks == null ? null : tracks.optJSONArray("items");
        List<Hit> hits = new ArrayList<>();
        for (int i = 0; arr != null && i < arr.length(); i++) {
            JSONObject t = arr.optJSONObject(i);
            if (t == null) continue;
            hits.add(new Hit(t.optString("id"), t.optString("uri"), t.optString("name"), Spotify.artists(t), t.optLong("duration_ms"), null));
        }
        return hits;
    }

    /** Waits for a search that answers on the main thread. */
    private static List<Hit> items(Consumer<Consumer<List<Widgets.Item>>> search) throws Exception {
        List<Hit> out = new ArrayList<>();
        CountDownLatch done = new CountDownLatch(1);
        search.accept(list -> {
            if (list != null) for (Widgets.Item it : list) if (it != null) out.add(Hit.of(it));
            done.countDown();
        });
        if (!done.await(25, TimeUnit.SECONDS)) throw new java.io.IOException("timeout");
        return out;
    }

    // ------------------------------------------------------------------ making the playlist
    private static void create(Context c, String name, String target, List<Hit> found) throws Exception {
        String desc = c.getString(R.string.xfer_desc);
        switch (target) {
            case T_SPOTIFY: {
                JSONObject pl = await(cb -> Spotify.createPlaylist(name, desc, false, cb));
                String id = pl.optString("id");
                List<String> uris = new ArrayList<>();
                for (Hit h : found) uris.add(h.uri);
                for (int i = 0; i < uris.size(); i += 100) {
                    List<String> part = new ArrayList<>(uris.subList(i, Math.min(uris.size(), i + 100)));
                    await(cb -> Spotify.addTracksToPlaylist(id, part, cb));
                }
                break;
            }
            case T_YTM: {
                List<String> ids = new ArrayList<>();
                for (Hit h : found) ids.add(h.id.startsWith("ytm:") ? h.id.substring(4) : h.id);
                if (YouTubeMusic.createPlaylistSync(name, desc, ids) == null) throw new IllegalStateException("ytm");
                break;
            }
            case T_TIDAL: {
                List<String> ids = new ArrayList<>();
                for (Hit h : found) ids.add(h.id.startsWith("tidal:") ? h.id.substring(6) : h.id);
                Tidal.createPlaylistSync(name, desc, ids);
                break;
            }
            default: {
                UnifiedPlaylist.Playlist pl = UnifiedPlaylist.create(c, name, desc);
                List<UnifiedPlaylist.Entry> entries = new ArrayList<>();
                for (Hit h : found) {
                    UnifiedPlaylist.Entry e = h.item != null ? UnifiedPlaylist.Entry.fromItem(h.item) : null;
                    if (e != null) entries.add(e);
                }
                UnifiedPlaylist.addEntries(c, pl.id, entries);
            }
        }
    }

    private static JSONObject await(Consumer<Spotify.Cb> call) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        JSONObject[] ok = new JSONObject[1];
        String[] err = new String[1];
        call.accept(new Spotify.Cb() {
            @Override public void ok(JSONObject o) { ok[0] = o == null ? new JSONObject() : o; done.countDown(); }
            @Override public void err(int code, String m) { err[0] = code + " " + m; done.countDown(); }
        });
        if (!done.await(40, TimeUnit.SECONDS)) throw new IllegalStateException("timeout");
        if (err[0] != null) throw new IllegalStateException(err[0]);
        return ok[0];
    }

    // ------------------------------------------------------------------ result
    private static void report(MainActivity m, Result r) {
        String where = targetName(m, r.target);
        List<Integer> missing = r.missing();
        int found = r.songs.size() - missing.size();
        android.app.AlertDialog.Builder b = new android.app.AlertDialog.Builder(m)
                .setTitle(R.string.xfer_action)
                .setMessage(r.error != null ? m.getString(R.string.xfer_failed, where) : m.getString(R.string.xfer_done, found, r.songs.size(), where))
                .setPositiveButton(android.R.string.ok, null);
        if (!missing.isEmpty()) b.setNeutralButton(m.getString(R.string.xfer_missing, missing.size()), (d, w) -> {
            StringBuilder sb = new StringBuilder();
            for (int i : missing) sb.append(r.songs.get(i).title).append(" — ").append(r.songs.get(i).artist).append('\n');
            new android.app.AlertDialog.Builder(m)
                    .setTitle(m.getString(R.string.xfer_missing, missing.size()))
                    .setMessage(sb.toString().trim())
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
        });
        b.show();
        if (r.error == null && (T_SHARED.equals(r.target) || T_LOCAL.equals(r.target))) {
            Page p = m.currentPage();
            if (p != null) p.markDirty();
        }
    }
}
