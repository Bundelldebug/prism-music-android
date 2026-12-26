package com.oneuibook.prism;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;

/**
 * B1B8: real volume leveling for music on this device. Reads the ReplayGain values that taggers write into the files
 * (ID3v2 TXXX, APEv2, Vorbis comments in FLAC / Ogg / Opus including R128, iTunes freeform atoms in MP4) and turns them
 * into a volume. MediaPlayer cannot play louder than the file, so songs are only ever turned down.
 */
final class ReplayGain {
    private ReplayGain() {}

    static final class Tags {
        /** dB, NaN when the file does not say. */
        float track = Float.NaN, album = Float.NaN;

        boolean any() { return !Float.isNaN(track) || !Float.isNaN(album); }

        float db(boolean wholeAlbum) {
            float want = wholeAlbum ? album : track, other = wholeAlbum ? track : album;
            return Float.isNaN(want) ? other : want;
        }
    }

    // ---------------------------------------------------------------- volume
    private static final String PREF_TYPICAL = "rg_typical_db";
    private static final String MEASURED_FILE = "replaygain_measured_v1.json";
    private static final float TARGET_LUFS = -18.0f;
    private static final float UNKNOWN_DB = -1.3f;
    private static final Map<String, Tags> CACHE = new LinkedHashMap<String, Tags>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Tags> e) { return size() > 400; }
    };
    private static final ExecutorService READER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "prism-replaygain");
        t.setDaemon(true);
        return t;
    });
    private static final ExecutorService MEASURE_IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "prism-rg-measure");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY + 1);
        return t;
    });
    private static final Object MEASURED_LOCK = new Object();
    private static Map<String, float[]> measuredCache; // id -> [durationMs, gainDb]
    private static final AtomicBoolean analyzing = new AtomicBoolean(false);
    private static final AtomicBoolean cancelMeasure = new AtomicBoolean(false);
    private static final java.util.Set<String> pendingMeasure = java.util.Collections.synchronizedSet(new java.util.HashSet<>());

    static float volume(float db) { return Math.min(1f, (float) Math.pow(10, Math.max(-24f, db) / 20.0)); }

    /** Gain (dB) to move an integrated LUFS measurement toward ReplayGain's -18 LUFS target. */
    static float gainForLufs(float lufs) {
        if (Float.isNaN(lufs) || Float.isInfinite(lufs)) return Float.NaN;
        return Math.max(-18f, Math.min(6f, TARGET_LUFS - lufs));
    }

    /** Volume for the song; one without values uses a measured value if cached, else the library's typical level. */
    static float factor(Context c, Player.Track t, boolean wholeAlbum) {
        if (c == null || t == null || !BitPerfect.replayGain(c)) return 1f;
        Tags g;
        synchronized (CACHE) { g = CACHE.get(t.id); }
        if (g != null && g.any()) return volume(g.db(wholeAlbum));
        float m = measuredDb(c, t);
        if (!Float.isNaN(m)) return volume(m);
        return volume(MainActivity.prefs(c).getFloat(PREF_TYPICAL, UNKNOWN_DB));
    }

    private static boolean known(String id) { synchronized (CACHE) { return CACHE.containsKey(id); } }

    /** Runs {@code then} on the main thread once the song's values are read: at once when leveling is off or they are known. */
    static void whenKnown(Context c, Player.Track t, Runnable then) {
        if (c == null || t == null || t.uri == null || !BitPerfect.replayGain(c) || known(t.id) || LocalShare.isSharedTrack(t)) {
            then.run();
            return;
        }
        final Context app = c.getApplicationContext();
        final String id = t.id;
        final Uri uri = Uri.parse(t.uri);
        final long dur = t.duration;
        // a slow card must not keep the music waiting
        final boolean[] ran = {false};
        Runnable once = () -> { if (!ran[0]) { ran[0] = true; then.run(); } };
        Spotify.MAIN.postDelayed(once, 400L);
        READER.execute(() -> {
            Tags g = readTagsForUri(app, uri);
            float measured = Float.NaN;
            if (!g.any()) {
                measured = measuredDb(app, t);
                if (!Float.isNaN(measured)) g.track = measured;
            }
            synchronized (CACHE) { CACHE.put(id, g); }
            if (g.any()) learn(app, g.db(false));
            Spotify.MAIN.post(once);
            // Tagless & unmeasured: analyze in the background and re-level if still playing this track.
            if (!g.any() && Float.isNaN(measured) && pendingMeasure.add(id)) {
                MEASURE_IO.execute(() -> {
                    try {
                        float lufs = measureUri(app, uri, dur);
                        float db = gainForLufs(lufs);
                        if (!Float.isNaN(db)) {
                            putMeasured(app, id, dur, db);
                            Tags updated = new Tags();
                            updated.track = db;
                            synchronized (CACHE) { CACHE.put(id, updated); }
                            learn(app, db);
                            Spotify.MAIN.post(() -> {
                                Player.Track cur = Player.track;
                                if (cur != null && id.equals(cur.id)) LocalMusic.applyChannelBalance();
                            });
                        }
                    } finally {
                        pendingMeasure.remove(id);
                    }
                });
            }
        });
    }

    private static Tags readTagsForUri(Context c, Uri uri) {
        Tags g = new Tags();
        try (ParcelFileDescriptor fd = c.getContentResolver().openFileDescriptor(uri, "r")) {
            if (fd != null) try (FileInputStream in = new FileInputStream(fd.getFileDescriptor())) { g = read(in.getChannel()); }
        } catch (Exception unreadable) { /* plays like a song without values */ }
        return g;
    }

    private static void learn(Context c, float db) {
        SharedPreferences p = MainActivity.prefs(c);
        float old = p.getFloat(PREF_TYPICAL, Float.NaN);
        float now = Float.isNaN(old) ? db : old + (db - old) * 0.1f;
        p.edit().putFloat(PREF_TYPICAL, Math.max(-12f, Math.min(0f, now))).apply();
    }

    // ---------------------------------------------------------------- B1C1: measured cache
    private static File cacheFile(Context c) { return new File(c.getFilesDir(), MEASURED_FILE); }

    private static Map<String, float[]> loadMeasuredLocked(Context c) {
        if (measuredCache != null) return measuredCache;
        measuredCache = new HashMap<>();
        File f = cacheFile(c);
        if (!f.isFile()) return measuredCache;
        try {
            String raw = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            JSONObject root = new JSONObject(raw);
            for (Iterator<String> it = root.keys(); it.hasNext(); ) {
                String k = it.next();
                JSONObject o = root.optJSONObject(k);
                if (o == null) continue;
                double d = o.optDouble("d", 0);
                double g = o.optDouble("g", Double.NaN);
                if (!Double.isNaN(g) && Math.abs(g) <= 30) measuredCache.put(k, new float[]{(float) d, (float) g});
            }
        } catch (Exception ignored) {}
        return measuredCache;
    }

    private static void saveMeasuredLocked(Context c) {
        if (measuredCache == null) return;
        File f = cacheFile(c);
        File tmp = new File(f.getParentFile(), MEASURED_FILE + ".tmp");
        try {
            JSONObject root = new JSONObject();
            for (Map.Entry<String, float[]> e : measuredCache.entrySet()) {
                float[] v = e.getValue();
                root.put(e.getKey(), new JSONObject().put("d", Math.round(v[0])).put("g", Math.round(v[1] * 100f) / 100.0));
            }
            Files.write(tmp.toPath(), root.toString().getBytes(StandardCharsets.UTF_8));
            Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception e) {
            try { Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING); } catch (Exception ignored) {}
        }
    }

    static float measuredDb(Context c, Player.Track t) {
        if (c == null || t == null || t.id == null) return Float.NaN;
        synchronized (MEASURED_LOCK) {
            float[] v = loadMeasuredLocked(c).get(t.id);
            if (v == null) return Float.NaN;
            if (t.duration > 0 && v[0] > 0 && Math.abs(t.duration - v[0]) > 2000f) return Float.NaN;
            return v[1];
        }
    }

    static void putMeasured(Context c, String id, long durationMs, float gainDb) {
        if (c == null || id == null || Float.isNaN(gainDb)) return;
        synchronized (MEASURED_LOCK) {
            loadMeasuredLocked(c).put(id, new float[]{(float) Math.max(0L, durationMs), gainDb});
            saveMeasuredLocked(c);
        }
    }

    static int measuredCount(Context c) {
        if (c == null) return 0;
        synchronized (MEASURED_LOCK) { return loadMeasuredLocked(c).size(); }
    }

    static boolean isAnalyzing() { return analyzing.get(); }

    static void cancelAnalysis() { cancelMeasure.set(true); }

    static void analyzeMissing(Context c, List<Player.Track> songs, BiConsumer<Integer, Integer> onProgress, Runnable onDone) {
        if (c == null || songs == null || !analyzing.compareAndSet(false, true)) {
            if (onDone != null) Spotify.MAIN.post(onDone);
            return;
        }
        cancelMeasure.set(false);
        final Context app = c.getApplicationContext();
        final List<Player.Track> list = new ArrayList<>(songs);
        MEASURE_IO.execute(() -> {
            try {
                int total = list.size();
                int done = 0;
                for (Player.Track t : list) {
                    if (cancelMeasure.get()) break;
                    done++;
                    if (t == null || t.uri == null || LocalShare.isSharedTrack(t)) continue;
                    Tags tags = readTagsForUri(app, Uri.parse(t.uri));
                    if (tags.any() || !Float.isNaN(measuredDb(app, t))) {
                        final int cur = done;
                        if (onProgress != null && (cur == total || cur % 5 == 0)) Spotify.MAIN.post(() -> onProgress.accept(cur, total));
                        continue;
                    }
                    float lufs = measureUri(app, Uri.parse(t.uri), t.duration);
                    float db = gainForLufs(lufs);
                    if (!Float.isNaN(db)) {
                        putMeasured(app, t.id, t.duration, db);
                        Tags updated = new Tags();
                        updated.track = db;
                        synchronized (CACHE) { CACHE.put(t.id, updated); }
                        learn(app, db);
                    }
                    final int cur = done;
                    if (onProgress != null) Spotify.MAIN.post(() -> onProgress.accept(cur, total));
                }
            } finally {
                analyzing.set(false);
                if (onDone != null) Spotify.MAIN.post(onDone);
            }
        });
    }

    /** Test/helper hook: clears in-memory measured cache so disk reload can be verified. */
    static void resetMeasuredForTest() {
        synchronized (MEASURED_LOCK) { measuredCache = null; }
        synchronized (CACHE) { CACHE.clear(); }
    }

    // ---------------------------------------------------------------- B1C1: ITU-R BS.1770-4 / EBU R128 LUFS meter
    static final class LoudnessMeter {
        private final int channels;
        private final int blockFrames;
        private final double[] b0 = new double[2], b1 = new double[2], b2 = new double[2];
        private final double[] a1 = new double[2], a2 = new double[2];
        private final double[][] z1, z2;
        private final List<Double> blockPower = new ArrayList<>();
        private double blockSum;
        private int blockCount;

        LoudnessMeter(int sampleRate, int channels) {
            double sr = Math.max(8000, sampleRate);
            this.channels = Math.max(1, Math.min(8, channels));
            this.blockFrames = Math.max(1, (int) Math.round(sr * 0.4));
            this.z1 = new double[2][this.channels];
            this.z2 = new double[2][this.channels];
            computeKWeight(sr);
        }

        /** Two-stage K-weighting biquads (BS.1770-4 high-shelf + RLB high-pass) generalized for sample rate. */
        private void computeKWeight(double sr) {
            // Stage 1: pre-filter high shelf (+4 dB around 1682 Hz)
            double f0 = 1681.974450955533;
            double g = 3.999843853973347;
            double q = 0.7071752369554196;
            double k = Math.tan(Math.PI * f0 / sr);
            double vh = Math.pow(10.0, g / 20.0);
            double vb = Math.pow(vh, 0.4996667741545416);
            double a0 = 1.0 + k / q + k * k;
            b0[0] = (vh + vb * k / q + k * k) / a0;
            b1[0] = 2.0 * (k * k - vh) / a0;
            b2[0] = (vh - vb * k / q + k * k) / a0;
            a1[0] = 2.0 * (k * k - 1.0) / a0;
            a2[0] = (1.0 - k / q + k * k) / a0;

            // Stage 2: RLB high-pass filter (38.135 Hz)
            double f0hp = 38.13547087602444;
            double qhp = 0.5003270373238773;
            double khp = Math.tan(Math.PI * f0hp / sr);
            double d = 1.0 + khp / qhp + khp * khp;
            b0[1] = 1.0 / d;
            b1[1] = -2.0 / d;
            b2[1] = 1.0 / d;
            a1[1] = 2.0 * (khp * khp - 1.0) / d;
            a2[1] = (1.0 - khp / qhp + khp * khp) / d;
        }

        /** Resets filter state and partial block accumulator between seek windows while keeping completed blocks. */
        void resetSegment() {
            for (int s = 0; s < 2; s++) {
                java.util.Arrays.fill(z1[s], 0.0);
                java.util.Arrays.fill(z2[s], 0.0);
            }
            blockSum = 0.0;
            blockCount = 0;
        }

        void copyBlocksFrom(LoudnessMeter other) {
            if (other != null) blockPower.addAll(other.blockPower);
        }

        private double biquad(int stage, int ch, double x) {
            double y = b0[stage] * x + z1[stage][ch];
            z1[stage][ch] = b1[stage] * x - a1[stage] * y + z2[stage][ch];
            z2[stage][ch] = b2[stage] * x - a2[stage] * y;
            return y;
        }

        private double channelWeight(int ch) {
            if (channels == 6) return ch == 3 ? 0.0 : ch > 3 ? 1.41 : 1.0;   // the bass channel does not count
            if (channels == 5 && ch >= 3) return 1.41; // surround
            return 1.0;
        }

        void feedPcm16(short[] pcm, int count) {
            int frames = count / channels;
            for (int f = 0; f < frames; f++) {
                double frameEnergy = 0.0;
                int base = f * channels;
                for (int ch = 0; ch < channels; ch++) {
                    double s = pcm[base + ch] / 32768.0;
                    double y = biquad(1, ch, biquad(0, ch, s));
                    frameEnergy += channelWeight(ch) * y * y;
                }
                blockSum += frameEnergy;
                if (++blockCount >= blockFrames) {
                    blockPower.add(blockSum / blockFrames);
                    blockSum = 0.0;
                    blockCount = 0;
                }
            }
        }

        void feedBytesLE(byte[] buf, int len) {
            feedBytesLE(buf, len, android.media.AudioFormat.ENCODING_PCM_16BIT);
        }

        /** Decoded audio as the decoder gives it: 24-bit and 32-bit files may come out wider than 16 bits. */
        void feedBytesLE(byte[] buf, int len, int encoding) {
            ByteBuffer in = ByteBuffer.wrap(buf, 0, len).order(ByteOrder.LITTLE_ENDIAN);
            if (encoding != android.media.AudioFormat.ENCODING_PCM_16BIT) {
                boolean packed = encoding == android.media.AudioFormat.ENCODING_PCM_24BIT_PACKED, real = encoding == android.media.AudioFormat.ENCODING_PCM_FLOAT;
                int size = packed ? 3 : 4;
                short[] narrow = new short[len / size];
                for (int i = 0; i < narrow.length; i++) {
                    narrow[i] = real ? (short) Math.max(-32768, Math.min(32767, Math.round(in.getFloat(i * size) * 32768f)))
                            : in.getShort(i * size + size - 2);
                }
                feedPcm16(narrow, narrow.length);
                return;
            }
            int samples = len / 2;
            short[] pcm = new short[samples];
            in.asShortBuffer().get(pcm);
            feedPcm16(pcm, samples);
        }

        /** Integrated loudness (LUFS) with -70 LUFS absolute gate and -10 LU relative gate. */
        float finishLufs() {
            if (blockCount >= blockFrames / 2) blockPower.add(blockSum / blockCount);
            if (blockPower.isEmpty()) return Float.NaN;
            double absGate = Math.pow(10.0, (-70.0 + 0.691) / 10.0);
            double sum1 = 0.0;
            int n1 = 0;
            for (double p : blockPower) {
                if (p > absGate) { sum1 += p; n1++; }
            }
            if (n1 == 0) return Float.NaN;
            double relGate = (sum1 / n1) * 0.1; // -10 LU
            double sum2 = 0.0;
            int n2 = 0;
            for (double p : blockPower) {
                if (p > absGate && p > relGate) { sum2 += p; n2++; }
            }
            if (n2 == 0) return Float.NaN;
            return (float) (-0.691 + 10.0 * Math.log10(sum2 / n2));
        }
    }

    /** Decodes audio via MediaExtractor + MediaCodec and measures integrated LUFS (up to 3x15s windows for long files). */
    static float measureUri(Context c, Uri uri, long hintDurationMs) {
        MediaExtractor ex = new MediaExtractor();
        MediaCodec codec = null;
        try {
            ex.setDataSource(c, uri, null);
            int trackIdx = -1;
            MediaFormat fmt = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) { trackIdx = i; fmt = f; break; }
            }
            if (trackIdx < 0 || fmt == null) return Float.NaN;
            String mime = fmt.getString(MediaFormat.KEY_MIME);
            int sr = fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE) ? fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 44100;
            int ch = fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT) ? fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 2;
            long durUs = fmt.containsKey(MediaFormat.KEY_DURATION) ? fmt.getLong(MediaFormat.KEY_DURATION) : hintDurationMs * 1000L;
            ex.selectTrack(trackIdx);

            codec = MediaCodec.createDecoderByType(mime);
            codec.configure(fmt, null, null, 0);
            codec.start();

            LoudnessMeter meter = new LoudnessMeter(sr, ch);
            long[] startsUs = durUs > 45_000_000L
                    ? new long[]{durUs / 5L, durUs / 2L, (durUs * 4L) / 5L}
                    : new long[]{0L};
            long windowUs = durUs > 45_000_000L ? 15_000_000L : 600_000_000L;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            byte[] scratch = new byte[16384];
            int encoding = android.media.AudioFormat.ENCODING_PCM_16BIT;

            for (long startUs : startsUs) {
                if (startUs > 0L) {
                    ex.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC);
                    codec.flush();
                    meter.resetSegment();
                }
                long endUs = startUs + windowUs;
                boolean inDone = false, outDone = false;
                int eosRetries = 0;
                while (!outDone) {
                    if (!inDone) {
                        int inIdx = codec.dequeueInputBuffer(5000);
                        if (inIdx >= 0) {
                            ByteBuffer inBuf = codec.getInputBuffer(inIdx);
                            int read = inBuf != null ? ex.readSampleData(inBuf, 0) : -1;
                            long pts = ex.getSampleTime();
                            if (read < 0 || pts >= endUs) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                                inDone = true;
                            } else {
                                codec.queueInputBuffer(inIdx, 0, read, pts, 0);
                                ex.advance();
                            }
                        }
                    }
                    int outIdx = codec.dequeueOutputBuffer(info, 5000);
                    if (outIdx >= 0) {
                        eosRetries = 0;
                        ByteBuffer outBuf = codec.getOutputBuffer(outIdx);
                        if (outBuf != null && info.size > 0) {
                            outBuf.position(info.offset);
                            outBuf.limit(info.offset + info.size);
                            if (scratch.length < info.size) scratch = new byte[info.size];
                            outBuf.get(scratch, 0, info.size);
                            meter.feedBytesLE(scratch, info.size, encoding);
                        }
                        codec.releaseOutputBuffer(outIdx, false);
                        if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outDone = true;
                    } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        MediaFormat of = codec.getOutputFormat();
                        if (of.containsKey(MediaFormat.KEY_PCM_ENCODING)) encoding = of.getInteger(MediaFormat.KEY_PCM_ENCODING);
                        int newSr = of.containsKey(MediaFormat.KEY_SAMPLE_RATE) ? of.getInteger(MediaFormat.KEY_SAMPLE_RATE) : sr;
                        int newCh = of.containsKey(MediaFormat.KEY_CHANNEL_COUNT) ? of.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : ch;
                        if (newSr != sr || newCh != ch) {
                            sr = newSr;
                            ch = newCh;
                            LoudnessMeter nextMeter = new LoudnessMeter(sr, ch);
                            nextMeter.copyBlocksFrom(meter);
                            meter = nextMeter;
                        }
                    } else if (inDone && outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                        if (++eosRetries >= 20) break;
                    }
                }
            }
            return meter.finishLufs();
        } catch (Throwable ignored) {
            return Float.NaN;
        } finally {
            if (codec != null) codec.release();   // also when it failed, where stop() would throw
            ex.release();
        }
    }

    // ---------------------------------------------------------------- reading
    private static final int MAX_BLOCK = 4 * 1024 * 1024;

    static Tags read(FileChannel f) throws IOException {
        Tags out = new Tags();
        long start = 0;
        byte[] h = bytes(f, 0, 12);
        if (h.length < 12) return out;
        if (h[0] == 'I' && h[1] == 'D' && h[2] == '3') {
            int size = syncsafe(h, 6);
            id3(bytes(f, 0, Math.min(size + 10, MAX_BLOCK)), out);
            start = size + 10L + ((h[5] & 0x10) != 0 ? 10 : 0);
            h = bytes(f, start, 12);
        }
        if (starts(h, 0, "fLaC")) flac(f, start + 4, out);
        else if (starts(h, 0, "OggS")) ogg(f, start, out);
        else if (starts(h, 4, "ftyp")) mp4(f, 0, f.size(), 0, out);
        if (!out.any()) ape(f, out);
        return out;
    }

    /** One "name = value" pair of whatever tag format. */
    static void take(String name, String value, Tags out) {
        String n = name.trim().toLowerCase(Locale.ROOT);
        boolean album = n.endsWith("album_gain");
        if (!album && !n.endsWith("track_gain")) return;
        float db;
        try {
            if (n.startsWith("replaygain_")) db = Float.parseFloat(value.toLowerCase(Locale.ROOT).replace("db", "").replace(',', '.').trim());
            // Opus: 1/256 dB towards -23 LUFS; ReplayGain aims at -18
            else if (n.startsWith("r128_")) db = Integer.parseInt(value.trim()) / 256f + 5f;
            else return;
        } catch (NumberFormatException e) { return; }
        if (!(Math.abs(db) <= 60f)) return;
        // a file with both kinds keeps the first one it names
        if (album) { if (Float.isNaN(out.album)) out.album = db; }
        else if (Float.isNaN(out.track)) out.track = db;
    }

    private static void id3(byte[] b, Tags out) {
        int ver = b[3], end = b.length, p = 10;
        if (ver < 2 || ver > 4) return;
        if ((b[5] & 0x80) != 0 && ver < 4) { b = unsync(b); end = b.length; }
        if ((b[5] & 0x40) != 0 && ver > 2 && p + 4 <= end) p += ver == 4 ? syncsafe(b, p) : 4 + be32(b, p);
        int head = ver == 2 ? 6 : 10;
        while (p >= 10 && p + head <= end && b[p] != 0) {
            int size = ver == 2 ? (b[p + 3] & 255) << 16 | (b[p + 4] & 255) << 8 | b[p + 5] & 255
                    : ver == 4 ? syncsafe(b, p + 4) : be32(b, p + 4);
            int body = p + head;
            if (size <= 0 || size > end - body) return;
            if (starts(b, p, ver == 2 ? "TXX" : "TXXX")) {
                byte[] frame = java.util.Arrays.copyOfRange(b, body, body + size);
                if (ver == 4 && (b[p + 9] & 0x01) != 0 && frame.length > 4) frame = java.util.Arrays.copyOfRange(frame, 4, frame.length);
                userText(frame, out);
            }
            p = body + size;
        }
    }

    /** encoding, description, 0, value */
    private static void userText(byte[] b, Tags out) {
        if (b.length < 3) return;
        int enc = b[0];
        Charset cs = enc == 1 ? StandardCharsets.UTF_16 : enc == 2 ? StandardCharsets.UTF_16BE
                : enc == 3 ? StandardCharsets.UTF_8 : StandardCharsets.ISO_8859_1;
        int wide = enc == 1 || enc == 2 ? 2 : 1, z = 1;
        while (z + wide <= b.length && (b[z] != 0 || wide == 2 && b[z + 1] != 0)) z += wide;
        if (z + wide > b.length) return;
        String value = new String(b, z + wide, b.length - z - wide, cs);
        int nul = value.indexOf('\0');
        take(new String(b, 1, z - 1, cs), nul < 0 ? value : value.substring(0, nul), out);
    }

    private static byte[] unsync(byte[] b) {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream(b.length);
        o.write(b, 0, 10);
        for (int i = 10; i < b.length; i++) {
            o.write(b[i]);
            if ((b[i] & 255) == 0xFF && i + 1 < b.length && b[i + 1] == 0) i++;
        }
        return o.toByteArray();
    }

    private static void flac(FileChannel f, long p, Tags out) throws IOException {
        for (int blocks = 0; blocks < 128; blocks++) {
            byte[] h = bytes(f, p, 4);
            if (h.length < 4) return;
            int size = (h[1] & 255) << 16 | (h[2] & 255) << 8 | h[3] & 255;
            if ((h[0] & 0x7F) == 4) { comments(bytes(f, p + 4, Math.min(size, MAX_BLOCK)), 0, out); return; }
            if ((h[0] & 0x80) != 0) return;
            p += 4L + size;
        }
    }

    /** Vorbis comment block: vendor, count, then "NAME=value" with little-endian lengths. */
    private static void comments(byte[] b, int p, Tags out) {
        if (p + 4 > b.length) return;
        long at = p + 4L + le32(b, p);
        if (at < p || at + 4 > b.length) return;
        long n = le32(b, (int) at);
        at += 4;
        for (long i = 0; i < n && at + 4 <= b.length; i++) {
            long len = le32(b, (int) at);
            at += 4;
            if (len < 0 || at + len > b.length) return;
            if (len < 256) {
                String s = new String(b, (int) at, (int) len, StandardCharsets.UTF_8);
                int eq = s.indexOf('=');
                if (eq > 0) take(s.substring(0, eq), s.substring(eq + 1), out);
            }
            at += len;
        }
    }

    /** The second packet of the first stream holds the comments; it may span many pages when it carries a cover. */
    private static void ogg(FileChannel f, long p, Tags out) throws IOException {
        java.io.ByteArrayOutputStream packet = new java.io.ByteArrayOutputStream();
        int number = 0;
        for (int pages = 0; pages < 2000 && packet.size() < MAX_BLOCK; pages++) {
            byte[] h = bytes(f, p, 27);
            if (h.length < 27 || !starts(h, 0, "OggS")) return;
            byte[] lace = bytes(f, p + 27, h[26] & 255);
            int total = 0;
            for (byte s : lace) total += s & 255;
            byte[] body = bytes(f, p + 27 + lace.length, total);
            int at = 0;
            for (byte s : lace) {
                int len = s & 255;
                if (at + len > body.length) return;
                if (number == 1) packet.write(body, at, len);
                at += len;
                if (len == 255) continue;
                if (number++ == 1) {
                    byte[] c = packet.toByteArray();
                    if (starts(c, 0, "OpusTags")) comments(c, 8, out);
                    else if (starts(c, 1, "vorbis")) comments(c, 7, out);
                    return;
                }
            }
            p += 27L + lace.length + total;
        }
    }

    /** moov / udta / meta / ilst / ---- : a "name" and a "data" atom side by side. */
    private static void mp4(FileChannel f, long p, long end, int depth, Tags out) throws IOException {
        for (int n = 0; p + 8 <= end && n < 4000; n++) {
            byte[] h = bytes(f, p, 16);
            if (h.length < 8) return;
            long size = be32(h, 0) & 0xFFFFFFFFL;
            int head = 8;
            if (size == 1 && h.length == 16) { size = ByteBuffer.wrap(h, 8, 8).getLong(); head = 16; }
            else if (size == 0) size = end - p;
            if (size < head || size > end - p) return;
            String type = new String(h, 4, 4, StandardCharsets.ISO_8859_1);
            boolean inside = depth == 0 && type.equals("moov") || depth == 1 && type.equals("udta")
                    || depth == 2 && type.equals("meta") || depth == 3 && type.equals("ilst");
            if (inside) { mp4(f, p + head + (type.equals("meta") ? 4 : 0), p + size, depth + 1, out); if (depth == 0) return; }
            else if (depth == 4 && type.equals("----") && size < 4096) freeform(bytes(f, p + head, (int) size - head), out);
            p += size;
        }
    }

    private static void freeform(byte[] b, Tags out) {
        String name = null, value = null;
        for (int p = 0; p + 8 <= b.length; ) {
            int size = be32(b, p);
            if (size < 12 || size > b.length - p) return;
            if (starts(b, p + 4, "name")) name = new String(b, p + 12, size - 12, StandardCharsets.UTF_8);
            else if (starts(b, p + 4, "data") && size > 16) value = new String(b, p + 16, size - 16, StandardCharsets.UTF_8);
            p += size;
        }
        if (name != null && value != null) take(name, value, out);
    }

    /** APEv2 at the end of the file (mp3gain and others), possibly in front of an ID3v1 tag. */
    private static void ape(FileChannel f, Tags out) throws IOException {
        long end = f.size();
        byte[] foot = bytes(f, end - 32, 32);
        if (!starts(foot, 0, "APETAGEX")) {
            if (!starts(bytes(f, end - 128, 3), 0, "TAG")) return;
            end -= 128;
            foot = bytes(f, end - 32, 32);
            if (!starts(foot, 0, "APETAGEX")) return;
        }
        long size = le32(foot, 12);
        if (size < 32 || size > MAX_BLOCK || size > end) return;
        byte[] b = bytes(f, end - size, (int) size - 32);
        for (int p = 0; p + 9 < b.length; ) {
            long len = le32(b, p);
            int z = p + 8;
            while (z < b.length && b[z] != 0) z++;
            if (len < 0 || z + 1 + len > b.length) return;
            if (len < 64) take(new String(b, p + 8, z - p - 8, StandardCharsets.ISO_8859_1), new String(b, z + 1, (int) len, StandardCharsets.UTF_8), out);
            p = z + 1 + (int) len;
        }
    }

    /** Up to {@code n} bytes at {@code at}; shorter at the end of the file. */
    private static byte[] bytes(FileChannel f, long at, int n) throws IOException {
        if (at < 0 || n <= 0 || at >= f.size()) return new byte[0];
        ByteBuffer b = ByteBuffer.allocate((int) Math.min(n, f.size() - at));
        while (b.hasRemaining()) { int r = f.read(b, at + b.position()); if (r <= 0) break; }
        return b.position() == b.capacity() ? b.array() : java.util.Arrays.copyOf(b.array(), b.position());
    }

    private static boolean starts(byte[] b, int at, String s) {
        if (at < 0 || at + s.length() > b.length) return false;
        for (int i = 0; i < s.length(); i++) if (b[at + i] != (byte) s.charAt(i)) return false;
        return true;
    }

    private static int be32(byte[] b, int p) { return (b[p] & 255) << 24 | (b[p + 1] & 255) << 16 | (b[p + 2] & 255) << 8 | b[p + 3] & 255; }
    private static long le32(byte[] b, int p) { return (b[p] & 255L) | (b[p + 1] & 255L) << 8 | (b[p + 2] & 255L) << 16 | (b[p + 3] & 255L) << 24; }
    private static int syncsafe(byte[] b, int p) { return (b[p] & 127) << 21 | (b[p + 1] & 127) << 14 | (b[p + 2] & 127) << 7 | b[p + 3] & 127; }
}
