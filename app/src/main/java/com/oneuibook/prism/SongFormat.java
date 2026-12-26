package com.oneuibook.prism;

import android.content.Context;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * B1E9: what the song itself is ("FLAC · 24bit / 96kHz", "AAC · 256kbps"), shown under the middle of the seek bar.
 * The badge talks about the output and the assist; this is the file, or what the service really sends. Empty when
 * this device cannot know it (another device plays, or the page has not said yet).
 */
final class SongFormat {
    private SongFormat() {}

    /** Files already looked at, by song address. */
    private static final Map<String, String> files = new ConcurrentHashMap<>();
    private static String streamUri = "", streamText = "";

    /** Main thread: the playing page named what it plays. */
    static void playing(Player.Track t, String text) {
        if (t == null || t.uri == null || text == null || text.isEmpty()) return;
        streamUri = t.uri;
        streamText = text.length() > 48 ? text.substring(0, 48) : text;
    }

    static String of(Context c, Player.Track t) {
        if (t == null || t.uri == null || Player.overrideRemote != null) return "";
        if (YouTubeMusic.isYtm(t)) {
            YtmDirect.Stream s = YtmDirect.active() ? YtmDirect.current : null;
            if (s != null && YouTubeMusic.videoIdOf(t.uri).equals(s.videoId)) return direct(s);
            return streamUri.equals(t.uri) ? streamText : "";
        }
        if (Tidal.isTidal(t)) return streamUri.equals(t.uri) ? streamText : "";
        if (LocalMusic.isLocal(t)) return LocalShare.isSharedTrack(t) ? "" : file(c, t);
        return Player.onThisPhone() ? "AAC · 256kbps" : "";   // Spotify's own figure for its web player
    }

    private static String direct(YtmDirect.Stream s) {
        String label = s.codecLabel().replace(" ", " · ");
        return s.sampleRate > 0 ? label + " · " + khz(s.sampleRate) : label;
    }

    private static String file(Context c, Player.Track t) {
        String known = files.get(t.uri);
        if (known != null) return known;
        if (files.size() > 400) files.clear();
        files.put(t.uri, "");   // asked once; the player looks again by itself
        Context app = c.getApplicationContext();
        Uri at = Uri.parse(t.uri);
        Spotify.IO.execute(() -> {
            files.put(t.uri, read(app, at, t));
            Spotify.MAIN.post(Player::notifyAll0);
        });
        return "";
    }

    private static String read(Context c, Uri at, Player.Track t) {
        MediaExtractor ex = new MediaExtractor();
        try {
            ex.setDataSource(c, at, null);
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime == null || !mime.startsWith("audio/")) continue;
                int bits = f.containsKey("bits-per-sample") ? f.getInteger("bits-per-sample")
                        : f.containsKey(MediaFormat.KEY_PCM_ENCODING) ? BitPerfect.bitsOf(f.getInteger(MediaFormat.KEY_PCM_ENCODING)) : 0;
                int bitrate = f.containsKey(MediaFormat.KEY_BIT_RATE) ? f.getInteger(MediaFormat.KEY_BIT_RATE)
                        : t.size > 0 && t.duration > 0 ? (int) (t.size * 8000L / t.duration) : 0;
                return describe(mime, bits, f.containsKey(MediaFormat.KEY_SAMPLE_RATE) ? f.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 0, bitrate);
            }
        } catch (Exception ignored) {
        } finally { ex.release(); }
        return "";
    }

    /** Lossless files say their bits, the others their bitrate. */
    static String describe(String mime, int bits, int rate, int bitrate) {
        String m = mime.toLowerCase(Locale.ROOT);
        String name = m.contains("flac") ? "FLAC" : m.contains("alac") ? "ALAC" : m.contains("raw") ? "WAV"
                : m.contains("mpeg") ? "MP3" : m.contains("mp4a") || m.contains("aac") ? "AAC" : m.contains("opus") ? "Opus"
                : m.contains("vorbis") ? "Vorbis" : m.substring(m.indexOf('/') + 1).toUpperCase(Locale.ROOT);
        boolean whole = name.equals("FLAC") || name.equals("ALAC") || name.equals("WAV");
        List<String> parts = new ArrayList<>();
        parts.add(name);
        if (!whole && bitrate > 0) parts.add(Math.round(bitrate / 1000f) + "kbps");
        String res = whole && bits > 0 ? bits + "bit" : "";
        if (rate > 0) res += (res.isEmpty() ? "" : " / ") + khz(rate);
        if (!res.isEmpty()) parts.add(res);
        return String.join(" · ", parts);
    }

    private static String khz(int rate) {
        float k = Math.round(rate / 100f) / 10f;
        return (k == Math.round(k) ? String.valueOf(Math.round(k)) : String.format(Locale.US, "%.1f", k)) + "kHz";
    }
}
