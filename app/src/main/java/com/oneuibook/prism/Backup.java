package com.oneuibook.prism;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * B1B8: everything the user made in Prism in one zip file: settings, listening history, smart and shared playlists,
 * lyrics and covers. Only settings named here go in, so sign-ins, API keys and the override passkey never do.
 * Ids of on-device songs differ between phones: the file lists the songs, and restoring looks them up by name.
 */
final class Backup {
    private Backup() {}

    static final int FORMAT = 1;
    private static final String MAIN = "prism-backup.json", RECAP = "recap.json", SMART = "smart.json", SHARED = "shared.json";
    private static final int MAX_FILE = 24 * 1024 * 1024, MAX_ENTRIES = 40_000;
    private static final long MAX_TOTAL = 400L * 1024 * 1024;

    // the value types matter: a setting read back with another type would crash the app at every start
    private static final String BOOLS = " home_recap home_artists merge_discs hide_duplicates show_total shrink_paused keep_expanded autoplay"
            + " cover_right_rail glass aod_auto_bright aod_dim aod_on_screen_off lyrics lyrics_keep lyrics_ko_trans lyrics_namuwiki"
            + " lyr_show_ro lyr_show_tr eq_on gapless crossfade_keep_album skip_silence resume_long resume_headphones player_screen_on haptics lib_grid_album lib_grid_artist hires_glow media_notif_source_icon ytm_adblock ytm_automix"
            + " npu_audio_on npu_bt_deess npu_limiter npu_per_device bp_crossfeed bp_mono bp_replaygain update_auto ";
    private static final String INTS = " raise_dp lyrics_size eq_preset crossfade_s local_min_dur_s npu_air npu_dyn npu_vocal npu_bass npu_space npu_strength"
            + " bp_balance bp_buffer_ms bp_sample_rate ";
    private static final String STRINGS = " lang theme player_style accent_color accent_color_local accent_color_spotify accent_color_ytm"
            + " accent_color_tidal e_color e_color_local e_color_spotify e_color_ytm e_color_tidal home_order local_home local_home_rows lib_sort_album lib_sort_artist local_excluded_folders desktop_ui_mode"
            + " unfold_ui battery_saver lyrics_priority lyr_mt_engine npu_profile npu_harmonics bp_dither bp_filter bp_output_mode"
            + " tidal_audio_quality tidal_web_quality repeat ";

    /** B, I, F, L or S for a setting that belongs in a backup, 0 for every other one. */
    static char typeOf(String key) {
        String k = " " + key + " ";
        if (key.startsWith("npu_dev_")) return 'S';
        if (key.indexOf(' ') >= 0) return 0;
        if (BOOLS.contains(k) || key.startsWith("lyr_src_")) return 'B';
        if (INTS.contains(k)) return 'I';
        if (key.equals("glass_t") || key.matches("eq_g\\d")) return 'F';
        if (key.startsWith("lyr_off_")) return 'L';
        if (STRINGS.contains(k) || key.startsWith("lyr_pick_")) return 'S';
        return 0;
    }

    // ---------------------------------------------------------------- writing
    /** Background thread; {@code songs}: this phone's library, taken on the main thread. */
    static void write(Context c, List<Player.Track> songs, OutputStream to) throws IOException, JSONException {
        try (ZipOutputStream zip = new ZipOutputStream(to)) {
            JSONObject main = new JSONObject().put("format", FORMAT).put("app", MainActivity.version()).put("made", System.currentTimeMillis())
                    .put("prefs", settings(MainActivity.prefs(c).getAll())).put("songs", index(songs));
            put(zip, MAIN, main.toString());
            put(zip, RECAP, Recap.export(c).toString());
            put(zip, SMART, SmartPlaylist.export(c).toString());
            Map<String, String> listCovers = new HashMap<>();   // name here → name in the backup
            JSONArray shared = new JSONArray(UnifiedPlaylist.exportJson(c));
            for (int i = 0; i < shared.length(); i++) {
                JSONObject p = shared.getJSONObject(i);
                File cover = new File(new File(c.getFilesDir(), "covers"), UnifiedPlaylist.coverName(p.getString("id")));
                if (!cover.isFile()) continue;
                p.put("coverAt", cover.lastModified());
                listCovers.put(cover.getName(), UnifiedPlaylist.sharedCoverName(p.getString("id")));
            }
            put(zip, SHARED, shared.toString());
            folder(zip, new File(c.getFilesDir(), Lyrics.LOCAL_DIR), "lyrics-own/", ".json", null);
            folder(zip, new File(c.getFilesDir(), Lyrics.KEEP_DIR), "lyrics-saved/", ".json", null);
            folder(zip, new File(c.getFilesDir(), "covers"), "covers/", ".jpg", listCovers);
        }
    }

    static JSONObject settings(Map<String, ?> all) throws JSONException {
        JSONObject out = new JSONObject();
        for (Map.Entry<String, ?> e : all.entrySet()) {
            Object v = e.getValue();
            char type = typeOf(e.getKey());
            boolean fits = type == 'B' && v instanceof Boolean || type == 'I' && v instanceof Integer || type == 'F' && v instanceof Float
                    || type == 'L' && v instanceof Long || type == 'S' && v instanceof String && !((String) v).startsWith("enc:");
            if (fits) out.put(e.getKey(), v instanceof Float ? (Object) (double) (Float) v : v);
        }
        return out;
    }

    private static JSONArray index(List<Player.Track> songs) throws JSONException {
        JSONArray out = new JSONArray();
        for (Player.Track t : songs) {
            JSONObject o = new JSONObject().put("id", t.id).put("uri", t.uri).put("title", t.name).put("artist", t.artist).put("dur", t.duration);
            if (LocalMusic.hasCover(t.albumUri)) o.put("cover", LocalMusic.coverFile(t.albumUri).getName());
            out.put(o);
        }
        return out;
    }

    private static void put(ZipOutputStream zip, String name, String text) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(text.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static void folder(ZipOutputStream zip, File dir, String under, String ending, Map<String, String> renamed) throws IOException {
        File[] files = dir.listFiles((d, n) -> n.endsWith(ending));
        if (files == null) return;
        for (File f : files) {
            if (!f.isFile() || f.length() > MAX_FILE) continue;
            zip.putNextEntry(new ZipEntry(under + (renamed == null ? f.getName() : renamed.getOrDefault(f.getName(), f.getName()))));
            Files.copy(f.toPath(), zip);
            zip.closeEntry();
        }
    }

    // ---------------------------------------------------------------- restoring
    /** The backup's on-device songs and what they are called on this phone. */
    static final class Songs {
        private final Map<String, Player.Track> byUri = new HashMap<>();
        private final Map<String, List<Player.Track>> byName = new HashMap<>();
        /** Song id in the backup → the song here. */
        final Map<String, Player.Track> here = new HashMap<>();
        /** File name of a song's own lyrics (a hash of its id) → song id in the backup. */
        private final Map<String, String> ownLyrics = new HashMap<>();
        int missing;

        Songs(List<Player.Track> songs) {
            for (Player.Track t : songs) {
                byUri.put(t.uri, t);
                byName.computeIfAbsent(key(t.name, t.artist), k -> new ArrayList<>()).add(t);
            }
        }

        private static String key(String title, String artist) {
            return (title == null ? "" : title.trim().toLowerCase(Locale.ROOT)) + "\n" + (artist == null ? "" : artist.trim().toLowerCase(Locale.ROOT));
        }

        /** Same rules as {@link LocalMusic#findSong}, with an index: a backup can name thousands of songs. */
        Player.Track find(String uri, String title, String artist, long duration) {
            Player.Track same = byUri.get(uri);
            if (same != null && title != null && title.trim().equalsIgnoreCase(same.name == null ? "" : same.name.trim())) return same;
            List<Player.Track> named = byName.get(key(title, artist));
            if (named != null) for (Player.Track t : named) {
                if (duration <= 0 || t.duration <= 0 || Math.abs(t.duration - duration) <= 3000L) return t;
            }
            return null;
        }

        /** Whose lyrics file this is; null when that is not an on-device song of this phone. */
        Player.Track owner(String lyricsFile) { return here.get(ownLyrics.get(lyricsFile)); }

        boolean knew(String lyricsFile) { return ownLyrics.containsKey(lyricsFile); }
    }

    static boolean isLocalId(String id) { return id != null && (id.startsWith("local:") || id.startsWith(Recap.GONE)); }

    /**
     * Background thread. Adds the backup to what is here: settings are replaced, lists and history merged, so restoring
     * twice changes nothing. Returns how many of the backup's on-device songs this phone does not have.
     */
    static int restore(Context c, List<Player.Track> library, InputStream from) throws IOException, JSONException {
        File work = new File(c.getCacheDir(), "restore");
        clear(work);
        try {
            // the whole file is read before anything changes: a broken one must not leave half a restore behind
            Files.createDirectories(work.toPath());
            Map<String, String> texts = new HashMap<>();
            List<String> files = unpack(from, work, texts);
            JSONObject main = texts.containsKey(MAIN) ? new JSONObject(texts.get(MAIN)) : new JSONObject();
            if (main.optInt("format") < 1) throw new IOException("not a Prism backup");
            if (main.optInt("format") > FORMAT) throw new IOException("made by a newer Prism");
            JSONObject history = texts.containsKey(RECAP) && texts.get(RECAP).trim().startsWith("{") ? new JSONObject(texts.get(RECAP)) : null;
            JSONArray smart = texts.containsKey(SMART) ? new JSONArray(texts.get(SMART)) : null;

            Songs songs = new Songs(library);
            Map<String, String> covers = match(main.optJSONArray("songs"), songs);
            if (history != null) Recap.merge(c, history, songs);
            if (smart != null) SmartPlaylist.merge(c, smart);
            if (texts.containsKey(SHARED)) UnifiedPlaylist.importJsonMerge(c, texts.get(SHARED));
            Map<String, File> listCovers = listCovers(c, texts.get(SHARED));
            for (String name : files) {
                File f = new File(work, name.replace('/', '!'));
                String own = name.substring(name.indexOf('/') + 1);
                if (name.startsWith("covers/")) {
                    String album = covers.get(own);
                    if (album != null) move(f, LocalMusic.coverFile(album));
                    else if (listCovers.containsKey(own)) move(f, listCovers.get(own));
                } else if (name.startsWith("lyrics-own/")) Lyrics.restoreOwn(c, own, f, songs);
                else Lyrics.restoreSaved(c, f, songs);
            }
            apply(c, main.optJSONObject("prefs"), songs, main.optString("platform", "android"));
            Lyrics.restored();
            return songs.missing;
        } finally {
            clear(work);
        }
    }

    /** Lists go to {@code texts}, lyrics and covers to {@code work}; anything else in the zip is skipped. Returns the files' names. */
    private static List<String> unpack(InputStream from, File work, Map<String, String> texts) throws IOException {
        List<String> files = new ArrayList<>();
        try (ZipInputStream zip = new ZipInputStream(from)) {
            long total = 0;
            ZipEntry e;
            for (int n = 0; (e = zip.getNextEntry()) != null; n++) {
                if (n >= MAX_ENTRIES) throw new IOException("too many entries");
                String name = e.getName();
                boolean text = name.equals(MAIN) || name.equals(RECAP) || name.equals(SMART) || name.equals(SHARED);
                if (!text && !name.matches("(lyrics-own|lyrics-saved)/[0-9a-f_]{1,80}\\.json|covers/[0-9a-z_]{1,40}\\.jpg")) continue;
                byte[] b = bytes(zip);
                total += b.length;
                if (total > MAX_TOTAL) throw new IOException("too large");
                if (text) texts.put(name, new String(b, StandardCharsets.UTF_8));
                else {
                    Files.write(new File(work, name.replace('/', '!')).toPath(), b);
                    files.add(name);
                }
            }
        }
        return files;
    }

    /** Cover file name in the backup → where the playlist it belongs to keeps its cover here (merged by id or by name). */
    private static Map<String, File> listCovers(Context c, String shared) throws JSONException {
        Map<String, File> out = new HashMap<>();
        if (shared == null || !shared.trim().startsWith("[")) return out;
        JSONArray list = new JSONArray(shared);
        for (int i = 0; i < list.length(); i++) {
            JSONObject o = list.optJSONObject(i);
            String id = o == null ? "" : o.optString("id");
            if (id.isEmpty()) continue;
            UnifiedPlaylist.Playlist here = UnifiedPlaylist.get(c, id);
            if (here == null) for (UnifiedPlaylist.Playlist p : UnifiedPlaylist.list(c)) if (p.name.equalsIgnoreCase(o.optString("name"))) { here = p; break; }
            if (here == null) continue;
            out.put(UnifiedPlaylist.sharedCoverName(id), here.coverFile());
            out.put(UnifiedPlaylist.coverName(id), here.coverFile());   // backups made by B1D3
        }
        return out;
    }

    /** Finds the backup's songs here; returns cover file name → album on this phone. */
    private static Map<String, String> match(JSONArray list, Songs songs) {
        Map<String, String> covers = new HashMap<>();
        for (int i = 0; list != null && i < list.length(); i++) {
            JSONObject o = list.optJSONObject(i);
            if (o == null) continue;
            String id = o.optString("id");
            songs.ownLyrics.put(Lyrics.ownName(id), id);
            Player.Track t = songs.find(o.optString("uri"), o.optString("title"), o.optString("artist"), o.optLong("dur"));
            if (t == null) { songs.missing++; continue; }
            songs.here.put(id, t);
            if (o.has("cover") && t.albumUri != null) covers.putIfAbsent(o.optString("cover"), t.albumUri);
        }
        return covers;
    }

    private static void apply(Context c, JSONObject prefs, Songs songs, String platform) {
        if (prefs == null) return;
        SharedPreferences.Editor e = MainActivity.prefs(c).edit();
        if ("windows".equals(platform) || "linux".equals(platform)) {
            applyFromPc(prefs, e);
            e.commit();
            return;
        }
        for (Iterator<String> it = prefs.keys(); it.hasNext(); ) {
            String k = it.next();
            Object v = prefs.opt(k);
            Number n = v instanceof Number ? (Number) v : null;
            char type = typeOf(k);
            if (type == 'B' && v instanceof Boolean) e.putBoolean(k, (Boolean) v);
            else if (type == 'I' && n != null) e.putInt(k, n.intValue());
            else if (type == 'F' && n != null) e.putFloat(k, n.floatValue());
            else if (type == 'L' && n != null && !isLocalId(k.substring("lyr_off_".length()))) e.putLong(k, n.longValue());
            else if (type == 'S' && v instanceof String && ((String) v).length() <= 400) e.putString(k, (String) v);
        }
        // per song settings of on-device songs move along with the song
        for (Map.Entry<String, Player.Track> s : songs.here.entrySet()) {
            String now = s.getValue().id;
            Object offset = prefs.opt("lyr_off_" + s.getKey()), pick = prefs.opt("lyr_pick_" + Integer.toHexString(s.getKey().hashCode()));
            if (offset instanceof Number) e.putLong("lyr_off_" + now, ((Number) offset).longValue());
            if (pick instanceof String) e.putString("lyr_pick_" + Integer.toHexString(now.hashCode()), (String) pick);
        }
        e.commit();
    }

    /** B1C1: maps Windows/Linux backup preference keys onto Android SharedPreferences keys. */
    private static void applyFromPc(JSONObject p, SharedPreferences.Editor e) {
        if (p.has("lang") && p.opt("lang") instanceof String) e.putString("lang", p.optString("lang"));
        if (p.has("theme") && p.opt("theme") instanceof String) e.putString("theme", p.optString("theme"));
        if (p.has("style") && p.opt("style") instanceof String) {
            String st = p.optString("style");
            e.putString("player_style", "e".equals(st) ? "google" : st);
        }
        if (p.has("localHome") && p.opt("localHome") instanceof String) e.putString("local_home", p.optString("localHome"));
        if (p.opt("localHomeRows") instanceof String) e.putString("local_home_rows", p.optString("localHomeRows"));
        if (p.has("homeRecap") && p.opt("homeRecap") instanceof Boolean) e.putBoolean("home_recap", p.optBoolean("homeRecap"));
        if (p.has("homeArtists") && p.opt("homeArtists") instanceof Boolean) e.putBoolean("home_artists", p.optBoolean("homeArtists"));
        if (p.has("mergeDiscs") && p.opt("mergeDiscs") instanceof Boolean) e.putBoolean("merge_discs", p.optBoolean("mergeDiscs"));
        if (p.opt("skipSilence") instanceof Boolean) e.putBoolean("skip_silence", p.optBoolean("skipSilence"));
        if (p.opt("resumeLong") instanceof Boolean) e.putBoolean("resume_long", p.optBoolean("resumeLong"));
        if (p.opt("hideDuplicates") instanceof Boolean) e.putBoolean("hide_duplicates", p.optBoolean("hideDuplicates"));
        if (p.has("gapless") && p.opt("gapless") instanceof Boolean) e.putBoolean("gapless", p.optBoolean("gapless"));
        if (p.has("crossfade") && p.opt("crossfade") instanceof Number) e.putInt("crossfade_s", p.optInt("crossfade"));
        if (p.has("crossfadeKeepAlbum") && p.opt("crossfadeKeepAlbum") instanceof Boolean) e.putBoolean("crossfade_keep_album", p.optBoolean("crossfadeKeepAlbum"));
        if (p.has("ytmAdBlock") && p.opt("ytmAdBlock") instanceof Boolean) e.putBoolean("ytm_adblock", p.optBoolean("ytmAdBlock"));
        if (p.has("lyricsKeep") && p.opt("lyricsKeep") instanceof Boolean) e.putBoolean("lyrics_keep", p.optBoolean("lyricsKeep"));
        if (p.has("lyricsSize") && p.opt("lyricsSize") instanceof Number) e.putInt("lyrics_size", Math.max(60, Math.min(200, p.optInt("lyricsSize"))));
        if (p.has("lyricsKoTrans") && p.opt("lyricsKoTrans") instanceof Boolean) e.putBoolean("lyrics_ko_trans", p.optBoolean("lyricsKoTrans"));
        if (p.has("lyricsPriority") && p.opt("lyricsPriority") instanceof String) e.putString("lyrics_priority", p.optString("lyricsPriority"));
        if (p.has("localMinDurSec") && p.opt("localMinDurSec") instanceof Number) e.putInt("local_min_dur_s", Math.max(0, p.optInt("localMinDurSec")));
        if (p.has("glassT") && p.opt("glassT") instanceof Number) e.putFloat("glass_t", (float) p.optDouble("glassT"));
        JSONObject dsp = p.optJSONObject("dsp");
        if (dsp != null) {
            if (dsp.has("replayGain") && dsp.opt("replayGain") instanceof Boolean) e.putBoolean("bp_replaygain", dsp.optBoolean("replayGain"));
            if (dsp.has("crossfeed") && dsp.opt("crossfeed") instanceof Boolean) e.putBoolean("bp_crossfeed", dsp.optBoolean("crossfeed"));
            if (dsp.has("mono") && dsp.opt("mono") instanceof Boolean) e.putBoolean("bp_mono", dsp.optBoolean("mono"));
            if (dsp.has("balance") && dsp.opt("balance") instanceof Number) e.putInt("bp_balance", dsp.optInt("balance"));
        }
    }

    static void move(File from, File to) throws IOException {
        Files.createDirectories(to.getParentFile().toPath());
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }

    private static byte[] bytes(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] b = new byte[16384];
        for (int n; (n = in.read(b)) > 0; ) {
            out.write(b, 0, n);
            if (out.size() > MAX_FILE) throw new IOException("entry too large");
        }
        return out.toByteArray();
    }

    private static void clear(File dir) {
        File[] files = dir.listFiles();
        if (files != null) for (File f : files) f.delete();
        dir.delete();
    }
}
