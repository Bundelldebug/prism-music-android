package com.oneuibook.prism;

import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * B1E5: songs of this device start at their first sound and end after their last one. Only the first and last half
 * minute are looked at, and only silence worth skipping counts. The PC keeps the same rules in local.js.
 */
final class SilenceSkip {
    static final String PREF = "skip_silence";
    /** About -55 dB: the noise of a quiet recording stays below, a soft fade-in is above. */
    static final float LOUD = 0.0018f;
    static final long WINDOW_MS = 30_000L, KEEP_BEFORE_MS = 80L, KEEP_AFTER_MS = 250L, WORTH_MS = 600L, MIN_MUSIC_MS = 10_000L;
    private static final long[] NONE = {0, 0};

    private SilenceSkip() {}

    /** Song id → where its music starts and ends in ms (0 = at the file's own start or end). */
    private static final Map<String, long[]> KNOWN = Collections.synchronizedMap(new LinkedHashMap<String, long[]>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, long[]> e) { return size() > 400; }
    });
    /** Main thread only: who waits for a song that is being read. */
    private static final Map<String, List<Runnable>> WAITING = new HashMap<>();
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "prism-silence");
        t.setDaemon(true);
        return t;
    });

    static boolean on() { return Spotify.prefs != null && Spotify.prefs.getBoolean(PREF, false); }

    private static boolean fits(Player.Track t) {
        return t != null && t.id != null && t.uri != null && LocalMusic.isLocal(t) && !LocalShare.isSharedTrack(t)
                && t.duration > 0 && t.duration < LongSongs.MIN_LENGTH_MS;
    }

    private static long[] known(Player.Track t) {
        long[] k = on() && fits(t) ? KNOWN.get(t.id) : null;
        return k == null ? NONE : k;
    }

    /** Where the music starts, or 0. */
    static long startOf(Player.Track t) { return known(t)[0]; }

    /** Where the music is over, or 0 when that is the end of the file (or not known yet). */
    static long endOf(Player.Track t) { return known(t)[1]; }

    /** Runs {@code then} on the main thread once the song was read; at once when there is nothing to read. */
    static void whenKnown(Player.Track t, Runnable then) {
        if (!on() || !fits(t) || KNOWN.containsKey(t.id)) { then.run(); return; }
        List<Runnable> waiting = WAITING.get(t.id);
        if (waiting != null) { waiting.add(then); return; }
        waiting = new ArrayList<>();
        waiting.add(then);
        WAITING.put(t.id, waiting);
        final String id = t.id;
        final Uri uri = Uri.parse(t.uri);
        final long length = t.duration;
        IO.execute(() -> {
            long[] found = read(uri, length);
            KNOWN.put(id, found);
            Spotify.MAIN.post(() -> {
                List<Runnable> all = WAITING.remove(id);
                if (all != null) for (Runnable r : all) r.run();
            });
        });
    }

    /** The rule: what to skip of a song whose first sound is at {@code first} and whose last one ends at {@code last}. */
    static long[] bounds(long length, long first, long last) {
        long start = first - KEEP_BEFORE_MS, end = last + KEEP_AFTER_MS;
        if (start < WORTH_MS) start = 0;
        if (length - end < WORTH_MS) end = 0;
        return (end > 0 ? end : length) - start < MIN_MUSIC_MS ? NONE : new long[]{start, end};
    }

    private static long[] read(Uri uri, long length) {
        long first = edge(uri, 0, Math.min(WINDOW_MS, length), true);
        if (first == UNREADABLE) return NONE;
        long from = Math.max(0, length - WINDOW_MS);
        long last = edge(uri, from, Long.MAX_VALUE, false);
        if (last == UNREADABLE) return NONE;
        return bounds(length, first < 0 ? Math.min(WINDOW_MS, length) : first, last < 0 ? from : last);
    }

    private static final long UNREADABLE = -2;

    /** The time of the first (or last) sound between two times, -1 when all of it is silent. */
    private static long edge(Uri uri, long fromMs, long toMs, boolean first) {
        MediaExtractor ex = new MediaExtractor();
        MediaCodec codec = null;
        try {
            ex.setDataSource(LocalMusic.app, uri, null);
            MediaFormat format = null;
            for (int i = 0; i < ex.getTrackCount() && format == null; i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) { format = f; ex.selectTrack(i); }
            }
            if (format == null) return UNREADABLE;
            if (fromMs > 0) ex.seekTo(fromMs * 1000L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME));
            codec.configure(format, null, null, 0);
            codec.start();
            return scan(ex, codec, format, toMs, first);
        } catch (Throwable unreadable) {
            return UNREADABLE;
        } finally {
            if (codec != null) try { codec.release(); } catch (Throwable ignored) {}
            try { ex.release(); } catch (Throwable ignored) {}
        }
    }

    private static long scan(MediaExtractor ex, MediaCodec codec, MediaFormat format, long toMs, boolean first) {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        boolean fed = false;
        long found = -1;
        int idle = 0;
        while (idle < 200) {
            if (!fed) {
                int in = codec.dequeueInputBuffer(5000);
                if (in >= 0) {
                    int size = ex.readSampleData(codec.getInputBuffer(in), 0);
                    long at = ex.getSampleTime();
                    fed = size < 0 || at / 1000L >= toMs;
                    codec.queueInputBuffer(in, 0, fed ? 0 : size, fed ? 0 : at, fed ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
                    if (!fed) ex.advance();
                }
            }
            int out = codec.dequeueOutputBuffer(info, 5000);
            if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { format = codec.getOutputFormat(); continue; }
            if (out < 0) { idle++; continue; }
            idle = 0;
            ByteBuffer pcm = codec.getOutputBuffer(out);
            if (pcm != null && info.size > 0) {
                pcm.position(info.offset);
                pcm.limit(info.offset + info.size);
                int encoding = format.containsKey(MediaFormat.KEY_PCM_ENCODING) ? format.getInteger(MediaFormat.KEY_PCM_ENCODING) : AudioFormat.ENCODING_PCM_16BIT;
                int channels = Math.max(1, format.getInteger(MediaFormat.KEY_CHANNEL_COUNT));
                int frame = frameOf(pcm.order(ByteOrder.LITTLE_ENDIAN), encoding, channels, first);
                if (frame == -2) return UNREADABLE;
                if (frame >= 0) {
                    found = info.presentationTimeUs / 1000L + frame * 1000L / Math.max(1, format.getInteger(MediaFormat.KEY_SAMPLE_RATE));
                    if (first) return found;
                }
            }
            codec.releaseOutputBuffer(out, false);
            if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return found;
        }
        return UNREADABLE;
    }

    /** The first (or last) frame that can be heard, -1 for none, -2 for samples of an unknown kind. */
    static int frameOf(ByteBuffer pcm, int encoding, int channels, boolean first) {
        boolean floats = encoding == AudioFormat.ENCODING_PCM_FLOAT;
        if (!floats && encoding != AudioFormat.ENCODING_PCM_16BIT) return -2;
        int bytes = floats ? 4 : 2, base = pcm.position(), count = pcm.remaining() / bytes;
        for (int i = 0; i < count; i++) {
            int s = first ? i : count - 1 - i;
            float v = floats ? pcm.getFloat(base + s * 4) : pcm.getShort(base + s * 2) / 32768f;
            if (Math.abs(v) > LOUD) return s / channels;
        }
        return -1;
    }

    /** Test hook: what a song's file would have said. */
    static void put(String id, long start, long end) { KNOWN.put(id, new long[]{start, end}); }
}
