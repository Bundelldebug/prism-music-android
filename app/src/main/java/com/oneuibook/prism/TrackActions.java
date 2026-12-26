package com.oneuibook.prism;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import org.json.JSONObject;

import java.util.Locale;

/** B1A1: what the player's "more" menu does that isn't a page of its own (queue, share, sleep timer, song info…). */
final class TrackActions {
    private TrackActions() {}

    // ---------------------------------------------------------------- queue
    /** Puts {@code t} right after the playing song (next) or at the end of the queue, on whichever service plays. */
    static void enqueue(Player.Track track, boolean next) {
        if (track != null) enqueue(java.util.Collections.singletonList(track), track.album, next);
    }

    /** Whether several songs at once can join the queue: Spotify's own queue takes one song per request. */
    static boolean canEnqueueAll() { return Player.overrideRemote == null && (Player.track == null || ownQueue()); }

    /** Songs in their order, all after the playing one or all at the end; {@code title} names the list if nothing plays yet. */
    static void enqueue(java.util.List<Player.Track> songs, String title, boolean next) {
        if (songs.isEmpty()) return;
        Player.Track track = songs.get(0);
        if (Player.overrideRemote != null) { Player.toast(R.string.action_failed); return; }
        if (Player.track == null) {
            UnifiedPlaylist.restore(songs, 0, "", title == null ? "" : title);
            UnifiedPlaylist.playRestored(0L);
            return;
        }
        boolean spotifyPlays = !UnifiedPlaylist.isActive() && !Player.local() && !Player.ytm() && !Player.tidal();
        if (spotifyPlays) { enqueueOnSpotify(track); return; }
        boolean foreign = false;
        for (Player.Track t : songs) foreign |= !SessionState.sourceOf(t).equals(SessionState.sourceOf(Player.track));
        if (!UnifiedPlaylist.isActive() && foreign) {
            if (Player.local()) UnifiedPlaylist.takeOver(LocalMusic.fullQueue(), LocalMusic.original, LocalMusic.index);
            else if (Player.ytm()) UnifiedPlaylist.takeOver(YouTubeMusic.fullQueue(), YouTubeMusic.original, YouTubeMusic.index);
            else UnifiedPlaylist.takeOver(Tidal.fullQueue(), Tidal.unshuffled, Tidal.index);
        }
        if (UnifiedPlaylist.isActive()) UnifiedPlaylist.enqueue(songs, next);
        else if (Player.local()) LocalMusic.enqueue(songs, next);
        else if (Player.ytm()) YouTubeMusic.enqueue(songs, next);
        else Tidal.enqueue(songs, next);
        if (songs.size() == 1) Player.toast(next ? R.string.queued_next : R.string.added_to_queue);
        else if (Player.activity != null)
            Player.toast(Player.activity.getString(next ? R.string.queued_next_n : R.string.queued_last_n, songs.size()));
        Player.notifyAll0();
    }

    /** Spotify keeps its own queue, which only takes Spotify songs and only at its end. */
    private static void enqueueOnSpotify(Player.Track track) {
        if (track.uri == null || !track.uri.startsWith("spotify:")) { Player.toast(R.string.queue_spotify_only); return; }
        Spotify.send("POST", "/me/player/queue?uri=" + Spotify.enc(track.uri), null, new Spotify.Cb() {
            @Override public void ok(JSONObject o) { Player.toast(R.string.added_to_queue); }
            @Override public void err(int c, String m) { Player.toast(R.string.action_failed); }
        });
    }

    /** Whether the queue on screen is one of Prism's own, which it can edit (Spotify's is not). */
    static boolean ownQueue() {
        return Player.overrideRemote == null && (UnifiedPlaylist.isActive() || Player.local() || Player.ytm() || Player.tidal());
    }

    static void clearUpcoming() {
        if (!ownQueue()) return;
        QueueUndo.remember();
        if (UnifiedPlaylist.isActive()) UnifiedPlaylist.clearUpcoming();
        else if (Player.local()) LocalMusic.clearUpcoming();
        else if (Player.ytm()) YouTubeMusic.clearUpcoming();
        else Tidal.clearUpcoming();
        Player.notifyAll0();
    }

    /** The songs after the playing one. */
    static java.util.List<Player.Track> upcoming() {
        java.util.List<Player.Track> all = Player.wholeQueue();
        int at = UnifiedPlaylist.isActive() ? UnifiedPlaylist.currentIndex() : Player.local() ? LocalMusic.index
                : Player.ytm() ? YouTubeMusic.index : Player.tidal() ? Tidal.index : all.size();
        return at + 1 >= all.size() ? java.util.Collections.emptyList() : all.subList(Math.max(0, at + 1), all.size());
    }

    // ---------------------------------------------------------------- share / video
    static String linkOf(Player.Track t) {
        if (t == null || t.uri == null) return null;
        if (YouTubeMusic.isYtm(t)) return "https://music.youtube.com/watch?v=" + YouTubeMusic.videoIdOf(t.uri);
        if (t.uri.startsWith("spotify:track:")) return "https://open.spotify.com/track/" + t.uri.substring("spotify:track:".length());
        if (Tidal.isTidal(t)) {
            String id = Tidal.trackIdOf(t.uri);
            return id.isEmpty() ? null : "https://tidal.com/browse/track/" + id;
        }
        return null;
    }

    static void share(Context c, Player.Track t) {
        if (t == null) return;
        String link = linkOf(t);
        String by = LocalMusic.knownArtist(t.artist);
        String text = t.name + (by.isEmpty() ? "" : " - " + by) + (link == null ? "" : "\n" + link);
        Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text);
        try { c.startActivity(Intent.createChooser(i, c.getString(R.string.share)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
        catch (Exception e) { Player.toast(R.string.action_failed); }
    }

    /** Keeps the picture in Pictures/Prism and offers it to other apps. */
    static void shareImage(Context c, android.graphics.Bitmap b, String name) {
        android.content.ContentResolver files = c.getContentResolver();
        android.net.Uri uri = null;
        try {
            android.content.ContentValues v = new android.content.ContentValues();
            v.put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name + "_" + System.currentTimeMillis() + ".png");
            v.put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png");
            v.put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Prism");
            uri = files.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
            if (uri == null) { Player.toast(R.string.action_failed); return; }
            try (java.io.OutputStream os = files.openOutputStream(uri)) { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, os); }
        } catch (Exception e) {
            if (uri != null) try { files.delete(uri, null, null); } catch (Exception ignored) {}   // no empty picture left behind
            Player.toast(R.string.action_failed);
            return;
        }
        Intent i = new Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { c.startActivity(Intent.createChooser(i, c.getString(R.string.share))); }
        catch (Exception e) { Player.toast(R.string.action_failed); }
    }

    /** The song's video in a video app (YouTube, or the Play app when it handles the link). */
    static void openVideo(Context c, Player.Track t) {
        if (t == null || !YouTubeMusic.isYtm(t)) return;
        String vid = YouTubeMusic.videoIdOf(t.uri);
        if (Player.playing) Player.toggle();
        try { c.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=" + vid + "&t=" + Player.position() / 1000)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
        catch (Exception e) { Player.toast(R.string.action_failed); }
    }

    // ---------------------------------------------------------------- download / cache
    static void download(Player.Track track) {
        if (track == null || !YouTubeMusic.isYtm(track)) { Player.toast(R.string.download_unsupported); return; }
        final Context c = Img.appContext;
        final String vid = YouTubeMusic.videoIdOf(track.uri);
        if (YtmDirect.isDownloaded(c, vid)) { Player.toast(R.string.download_done); return; }
        Player.toast(R.string.download_started);
        YouTubeMusic.IO.execute(() -> {
            boolean ok = YtmDirect.download(c, vid);
            Spotify.MAIN.post(() -> Player.toast(ok ? R.string.download_done : R.string.download_failed));
        });
    }

    static boolean downloaded(Player.Track t) {
        return t != null && YouTubeMusic.isYtm(t) && YtmDirect.isDownloaded(Img.appContext, YouTubeMusic.videoIdOf(t.uri));
    }

    /** Forgets this song's saved audio, lyrics and lyric choices. */
    static void clearCache(Player.Track t) {
        if (t == null) return;
        Context c = Img.appContext;
        if (YouTubeMusic.isYtm(t)) YtmDirect.deleteOffline(c, YouTubeMusic.videoIdOf(t.uri));
        Lyrics.forget(t.id);
        Player.toast(R.string.cache_cleared_song);
    }

    // ---------------------------------------------------------------- sleep timer
    private static final Handler H = new Handler(Looper.getMainLooper());
    private static long sleepAt;
    private static boolean sleepEndOfSong;
    private static String sleepSongId;
    private static Runnable sleepTrackListener;
    private static final Runnable FIRE = TrackActions::fireSleep;

    static boolean sleepOn() { return sleepAt > 0 || sleepEndOfSong; }

    static String sleepLabel(Context c) {
        if (sleepEndOfSong) return c.getString(R.string.sleep_end_of_song);
        if (sleepAt <= 0) return null;
        long left = Math.max(0, sleepAt - SystemClock.elapsedRealtime());
        long m = (left + 59_999) / 60_000;
        return c.getString(R.string.sleep_left, m);
    }

    /** Counting down minutes (not waiting for the end of the song). */
    static boolean sleepTimed() { return sleepAt > 0; }

    static void setSleep(int minutes) {
        cancelSleep();
        sleepAfter(minutes * 60_000L);
        Player.toast(R.string.sleep_set);
    }

    static final int SLEEP_LONGEST_HOURS = 12, SLEEP_STEP = 5;

    /** B1E7: hours and minutes of the user's own; opens with what was chosen last time. */
    static void askSleepTime(Context c) {
        android.content.SharedPreferences prefs = MainActivity.prefs(c);
        int last = prefs.getInt("sleep_custom", 120);
        android.widget.NumberPicker hours = wheel(c, SLEEP_LONGEST_HOURS, 1, R.string.unit_hours);
        android.widget.NumberPicker minutes = wheel(c, 60 / SLEEP_STEP - 1, SLEEP_STEP, R.string.unit_minutes);
        hours.setValue(last / 60);
        minutes.setValue(last % 60 / SLEEP_STEP);
        android.widget.LinearLayout row = new android.widget.LinearLayout(c);
        row.setGravity(android.view.Gravity.CENTER);
        row.addView(hours);
        row.addView(minutes);
        new android.app.AlertDialog.Builder(c)
                .setTitle(R.string.menu_sleep)
                .setView(row)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    int chosen = Math.max(SLEEP_STEP, hours.getValue() * 60 + minutes.getValue() * SLEEP_STEP);
                    prefs.edit().putInt("sleep_custom", chosen).apply();
                    setSleep(chosen);
                }).show();
    }

    private static android.widget.NumberPicker wheel(Context c, int max, int step, int unit) {
        String[] names = new String[max + 1];
        for (int i = 0; i <= max; i++) names[i] = c.getString(unit, i * step);
        android.widget.NumberPicker p = new android.widget.NumberPicker(c);
        p.setMinValue(0);
        p.setMaxValue(max);
        p.setDisplayedValues(names);
        p.setDescendantFocusability(android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS);   // turned, not typed into
        return p;
    }

    static void extendSleep(int minutes) {
        long left = Math.max(0, sleepAt - SystemClock.elapsedRealtime());
        cancelSleep();
        sleepAfter(left + minutes * 60_000L);
        Player.toast(R.string.sleep_set);
    }

    static void sleepAfter(long ms) {
        sleepAt = SystemClock.elapsedRealtime() + ms;
        H.postDelayed(FIRE, ms);
        H.postDelayed(FADE, Math.max(0, ms - SLEEP_FADE_MS));
    }

    /** B1C3: the music gets quieter over the last seconds instead of stopping at full volume. */
    static final long SLEEP_FADE_MS = 20_000L;
    private static final long FADE_STEP_MS = 250L;
    private static float sleepGain = 1f;
    private static final Runnable UNFADE = () -> setSleepGain(1f);
    private static final Runnable FADE = new Runnable() {
        @Override public void run() {
            if (sleepAt <= 0) return;
            float left = Math.max(0, sleepAt - SystemClock.elapsedRealtime()) / (float) SLEEP_FADE_MS;
            setSleepGain(Math.min(1f, left * left));
            H.postDelayed(this, FADE_STEP_MS);
        }
    };

    /** Part of every engine's volume: 1 except while the sleep timer runs out. */
    static float sleepGain() { return sleepGain; }

    private static void setSleepGain(float g) {
        if (g == sleepGain) return;
        sleepGain = g;
        LocalMusic.applyChannelBalance();
        if (Player.ytm()) YouTubeMusic.applyChannelBalance();
        else if (Player.tidal()) TidalWeb.setGain(g);
        else if (!Player.local()) SpotifyWeb.setGain(g);
    }

    static void setSleepEndOfSong() {
        cancelSleep();
        sleepEndOfSong = true;
        sleepSongId = Player.track == null ? null : Player.track.id;
        sleepTrackListener = () -> {
            Player.Track t = Player.track;
            if (!sleepEndOfSong || t == null || java.util.Objects.equals(t.id, sleepSongId)) return;
            if (announcing) { cancelSleep(); holdNextSong = true; }
            else fireSleep();
        };
        Player.trackListeners.add(sleepTrackListener);
        LocalMusic.loopChanged();   // the song opened to follow must not start
        Player.toast(R.string.sleep_set);
    }

    private static boolean announcing, holdNextSong;

    /**
     * Tells every track listener about the song one of Prism's own engines is about to open. True when the sleep
     * timer ended with the previous song: the engine must then leave this one silent (there is no player to pause yet).
     */
    static boolean announceTrack() {
        announcing = true;
        holdNextSong = false;
        try {
            for (Runnable r : new java.util.ArrayList<>(Player.trackListeners)) r.run();
        } finally { announcing = false; }
        return holdNextSong;
    }

    /** The music is to stop when the playing song ends. */
    static boolean sleepsAtSongEnd() { return sleepEndOfSong; }

    /** A song played to its end: true (once) when the sleep timer was waiting for that. */
    static boolean sleepAtSongEnd() {
        if (!sleepEndOfSong) return false;
        cancelSleep();
        return true;
    }

    static void cancelSleep() {
        H.removeCallbacks(FIRE);
        H.removeCallbacks(FADE);
        H.removeCallbacks(UNFADE);
        UNFADE.run();
        sleepAt = 0;
        sleepEndOfSong = false;
        if (sleepTrackListener != null) Player.trackListeners.remove(sleepTrackListener);
        sleepTrackListener = null;
    }

    private static void fireSleep() {
        H.removeCallbacks(FADE);
        if (Player.playing) Player.toggle();
        float quiet = sleepGain;
        if (quiet < 1f) {
            // full volume again only once the player has really stopped
            sleepAt = 0;
            H.postDelayed(UNFADE, 1500);
        } else cancelSleep();
    }

    // ---------------------------------------------------------------- song info
    static void showInfo(Context c, Player.Track track, Lyrics.Result lyr) {
        String text = songInfo(c, track, lyr);
        new android.app.AlertDialog.Builder(c)
                .setTitle(R.string.menu_song_info)
                .setMessage(text)
                .setPositiveButton(android.R.string.ok, null)
                .setNeutralButton(R.string.copy, (d, w) -> {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("song", text));
                })
                .show();
    }

    static String songInfo(Context c, Player.Track t, Lyrics.Result lyr) {
        StringBuilder b = new StringBuilder();
        line(b, c.getString(R.string.info_title), t.name);
        line(b, c.getString(R.string.info_artist), LocalMusic.knownArtist(t.artist));
        line(b, c.getString(R.string.info_album), t.album);
        if (t.duration > 0) line(b, c.getString(R.string.info_length), Ui.time(t.duration));
        String svc = YouTubeMusic.isYtm(t) ? "YouTube Music" : LocalMusic.isLocal(t) ? c.getString(R.string.src_local) : Tidal.isTidal(t) ? "TIDAL" : "Spotify";
        line(b, c.getString(R.string.info_service), svc);
        if (YouTubeMusic.isYtm(t)) {
            String vid = YouTubeMusic.videoIdOf(t.uri);
            YtmDirect.Stream stream = YtmDirect.current;
            boolean mine = stream != null && vid.equals(stream.videoId) && java.util.Objects.equals(Player.track, t);
            String engine = YtmDirect.isDownloaded(c, vid) ? c.getString(R.string.info_engine_offline)
                    : mine && YtmDirect.active() ? c.getString(R.string.info_engine_direct) : c.getString(R.string.info_engine_web);
            line(b, c.getString(R.string.info_engine), engine);
            if (mine) {
                line(b, c.getString(R.string.info_codec), stream.codecLabel() + (stream.sampleRate > 0 ? " · " + (stream.sampleRate / 1000f) + "kHz" : ""));
                if (stream.loudnessDb != 0) line(b, c.getString(R.string.info_loudness), String.format(Locale.US, "%+.1f dB", stream.loudnessDb));
                if (stream.viewCount != null && !stream.viewCount.isEmpty()) line(b, c.getString(R.string.info_views), stream.viewCount);
            }
            line(b, "Video ID", vid);
        } else if (LocalMusic.isLocal(t)) {
            line(b, c.getString(R.string.smart_f_genre), t.genre);
            if (t.year > 0) line(b, c.getString(R.string.smart_f_year), String.valueOf(t.year));
            line(b, c.getString(R.string.smart_f_folder), t.folder);
        } else if (t.uri != null) {
            line(b, "URI", t.uri);
        }
        if (lyr != null && lyr.source != null && !lyr.source.isEmpty())
            line(b, c.getString(R.string.info_lyrics), lyr.source + (lyr.synced ? " · " + c.getString(R.string.info_synced) : ""));
        int plays = Recap.playsOf(c, t.id);
        if (plays > 0) line(b, c.getString(R.string.info_plays), String.valueOf(plays));
        long[] heard = Recap.heard(c, t.id);
        java.text.DateFormat day = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM, c.getResources().getConfiguration().getLocales().get(0));
        if (heard[0] > 0) line(b, c.getString(R.string.info_first), day.format(new java.util.Date(heard[0])));
        if (heard[1] > 0) line(b, c.getString(R.string.info_last), day.format(new java.util.Date(heard[1])));
        return b.toString().trim();
    }

    private static void line(StringBuilder b, String k, String v) {
        if (v == null || v.trim().isEmpty()) return;
        b.append(k).append(": ").append(v.trim()).append('\n');
    }
}
