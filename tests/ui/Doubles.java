package com.oneuibook.prism;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import java.io.InputStream;
import java.io.OutputStream;
import java.security.Key;
import java.security.KeyStoreSpi;
import java.security.Provider;
import java.security.SecureRandom;
import java.security.Security;
import java.security.cert.Certificate;
import java.security.spec.AlgorithmParameterSpec;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

import javax.crypto.KeyGenerator;
import javax.crypto.KeyGeneratorSpi;
import javax.crypto.SecretKey;

/**
 * What the tests put in place of the outside world: the answers of the services, the clock of the glow, the key store.
 * The app itself does not know about any of this and has no branch for tests. Only the edges are replaced here
 * (the request, not the screen that shows its answer); without a stand-in set, the real method runs.
 */
final class Doubles {
    private Doubles() {}

    /** "GET /me" and so on -> the answer; null = the service refuses. */
    static volatile Function<String, JSONObject> spotify;
    /** "home_quick", "browse:ID", "search:words" -> the songs of that page. */
    static volatile Function<String, List<Widgets.Item>> ytm;
    static volatile Function<JSONObject, JSONObject> shareRpc;
    static volatile AudioInfo.OutputSpec output;
    static volatile float clock = -1f;

    static void reset() {
        spotify = null; ytm = null; shareRpc = null; output = null; clock = -1f;
        KeyStoreDouble.install();
    }

    // ------------------------------------------------------------------ state left over from another test
    static void closeSidebar() { MainActivity.sidebarWanted = false; MainActivity.desktopSidebarUserCollapsed = false; }

    static void forgetNonces() {
        synchronized (OverrideService.LOCK) {
            OverrideService.NONCE_TIMESTAMPS.clear();
            OverrideService.BEACON_NONCE_TIMESTAMPS.clear();
        }
    }

    static void addPeer(OverrideService.Peer p) {
        synchronized (OverrideService.LOCK) { OverrideService.PEERS.put(p.id, p); }
        OverrideService.notifyPeers();
    }

    static void removePeers() {
        synchronized (OverrideService.LOCK) { OverrideService.PEERS.clear(); }
        OverrideService.notifyPeers();
    }

    static void forgetMeasured() {
        synchronized (ReplayGain.MEASURED_LOCK) { ReplayGain.measuredCache = null; }
        synchronized (ReplayGain.CACHE) { ReplayGain.CACHE.clear(); }
    }

    static void forgetUnified() { synchronized (UnifiedPlaylist.class) { UnifiedPlaylist.cache = null; UnifiedPlaylist.clearActive(); } }

    static void forgetSession(Context c) {
        Spotify.MAIN.removeCallbacks(SessionState.SAVE_TASK);
        SessionState.restoredOnce = false;
        SessionState.file(c).delete();
    }

    static void press(Widgets.Toggle t, float fraction, float pressed) {
        t.pos = fraction;
        t.move.snap(fraction);
        t.press.snap(pressed);
        t.invalidate();
    }

    // ------------------------------------------------------------------ recap
    private static Recap.Entry entry(Player.Track t, String month, int plays, long last) {
        Recap.Entry e = new Recap.Entry();
        e.id = t.id; e.uri = t.uri; e.name = t.name; e.artist = t.artist == null ? "" : t.artist;
        e.album = t.album == null ? "" : t.album;
        e.art = t.artSmall != null ? t.artSmall : t.art;
        e.durationMs = t.duration;
        e.plays = plays;
        e.listenedMs = plays * e.durationMs;
        e.lastPlayedAt = last;
        e.ym = month;
        return e;
    }

    static void recapMonth(Context c, Player.Track t, String month, int plays) {
        synchronized (Recap.LOCK) {
            if (Recap.cache == null) Recap.loadLocked(c);
            Recap.cache.add(entry(t, month, plays, System.currentTimeMillis()));
            Recap.splitMonth = null;
            Recap.saveLocked(c);
        }
    }

    /** Replaces the recap with these songs, the first one played most. */
    static void recap(Context c, List<Player.Track> songs) {
        synchronized (Recap.LOCK) {
            Recap.cache = new ArrayList<>();
            Recap.splitMonth = null;
            long now = System.currentTimeMillis();
            for (int i = 0; i < songs.size(); i++)
                Recap.cache.add(entry(songs.get(i), Recap.currentYm(), Math.max(2, 18 - i * 3), now - i * 60_000L));
            Recap.saveLocked(c);
        }
    }

    static void recapPlay(Context c, Player.Track t, long at) {
        synchronized (Recap.LOCK) { Recap.logEventLocked(c, t, at, t.duration > 0 ? t.duration : 200_000L); }
    }

    // ------------------------------------------------------------------ the services
    @Implements(Spotify.class)
    public static class SpotifyDouble {
        private static JSONObject answer(String request) throws Spotify.ApiError {
            JSONObject o = spotify.apply(request);
            if (o == null) throw new Spotify.ApiError(404, "refused", "");
            return o;
        }

        @Implementation protected static JSONObject call(String method, String path, String body) throws Exception {
            if (spotify != null) return answer(method + " " + path);
            return Shadow.directlyOn(Spotify.class, "call", ClassParameter.from(String.class, method),
                    ClassParameter.from(String.class, path), ClassParameter.from(String.class, body));
        }

        /** Every test asks its own service: an answer kept from the one before would be wrong. */
        @Implementation protected static boolean cacheable(String method, String path) {
            return spotify == null && Shadow.<Boolean, Spotify>directlyOn(Spotify.class, "cacheable",
                    ClassParameter.from(String.class, method), ClassParameter.from(String.class, path));
        }

        @Implementation protected static String token() throws Exception {
            return spotify != null ? "token" : Shadow.directlyOn(Spotify.class, "token");
        }

        @Implementation protected static void putCover(String playlist, byte[] jpeg, Spotify.Cb cb) throws Exception {
            if (spotify == null) {
                Shadow.directlyOn(Spotify.class, "putCover", ClassParameter.from(String.class, playlist),
                        ClassParameter.from(byte[].class, jpeg), ClassParameter.from(Spotify.Cb.class, cb));
                return;
            }
            JSONObject o = answer("PUT /playlists/" + playlist + "/images");
            Spotify.invalidateUserCache();
            if (cb != null) Spotify.MAIN.post(() -> cb.ok(o));
        }

        @Implementation protected static JSONArray requestEvents(String artist) throws Exception {
            if (spotify == null) return Shadow.directlyOn(Spotify.class, "requestEvents", ClassParameter.from(String.class, artist));
            JSONArray items = answer("EVENTS " + artist).optJSONArray("items");
            return items == null ? new JSONArray() : items;
        }
    }

    @Implements(YouTubeMusic.class)
    public static class YtmDouble {
        private static List<Widgets.Item> page(String key) {
            List<Widgets.Item> l = ytm.apply(key);
            return l == null ? Collections.emptyList() : l;
        }

        @Implementation protected static void fetchHomeSteps(Consumer<Map<String, List<Widgets.Item>>> step, Runnable done) {
            if (ytm == null) {
                Shadow.directlyOn(YouTubeMusic.class, "fetchHomeSteps", ClassParameter.from(Consumer.class, step), ClassParameter.from(Runnable.class, done));
                return;
            }
            Map<String, List<Widgets.Item>> m = new LinkedHashMap<>();
            m.put("quick", page("home_quick"));
            m.put("charts", page("home_charts"));
            Spotify.MAIN.post(() -> { step.accept(m); done.run(); });
        }

        @Implementation protected static void savedHome(Consumer<Map<String, List<Widgets.Item>>> cb) {
            if (ytm == null) Shadow.directlyOn(YouTubeMusic.class, "savedHome", ClassParameter.from(Consumer.class, cb));
        }

        @Implementation protected static void fetchBrowseList(String id, Consumer<List<Widgets.Item>> cb, Consumer<List<Widgets.Item>> more) {
            if (ytm != null) { Spotify.MAIN.post(() -> cb.accept(page("browse:" + id))); return; }
            Shadow.directlyOn(YouTubeMusic.class, "fetchBrowseList", ClassParameter.from(String.class, id),
                    ClassParameter.from(Consumer.class, cb), ClassParameter.from(Consumer.class, more));
        }

        @Implementation protected static void fetchOfficialRecap(Consumer<YouTubeMusic.OfficialRecap> cb) {
            if (ytm == null) { Shadow.directlyOn(YouTubeMusic.class, "fetchOfficialRecap", ClassParameter.from(Consumer.class, cb)); return; }
            YouTubeMusic.OfficialRecap r = new YouTubeMusic.OfficialRecap();
            r.topTracks.addAll(page("recap_official"));
            r.fromOfficial = !r.topTracks.isEmpty();
            Spotify.MAIN.post(() -> cb.accept(r));
        }

        @Implementation protected static void fetchExploreCharts(Consumer<List<Widgets.Item>> cb) {
            if (ytm != null) Spotify.MAIN.post(() -> cb.accept(page("charts")));
            else Shadow.directlyOn(YouTubeMusic.class, "fetchExploreCharts", ClassParameter.from(Consumer.class, cb));
        }

        @Implementation protected static void runSearchAll(String words, Consumer<YouTubeMusic.SearchBundle> cb) {
            if (ytm == null) {
                Shadow.directlyOn(YouTubeMusic.class, "runSearchAll", ClassParameter.from(String.class, words), ClassParameter.from(Consumer.class, cb));
                return;
            }
            YouTubeMusic.SearchBundle b = new YouTubeMusic.SearchBundle();
            for (Widgets.Item it : page("search:" + words)) YouTubeMusic.classifyIntoBundle(it, b, false);
            Spotify.MAIN.post(() -> cb.accept(b));
        }

        @Implementation protected static void loadDetail(String id, String type, String title, String subtitle, String image,
                Consumer<List<Widgets.Item>> more, Consumer<YouTubeMusic.DetailData> cb) {
            if (ytm == null) {
                Shadow.directlyOn(YouTubeMusic.class, "loadDetail", ClassParameter.from(String.class, id), ClassParameter.from(String.class, type),
                        ClassParameter.from(String.class, title), ClassParameter.from(String.class, subtitle), ClassParameter.from(String.class, image),
                        ClassParameter.from(Consumer.class, more), ClassParameter.from(Consumer.class, cb));
                return;
            }
            YouTubeMusic.DetailData d = new YouTubeMusic.DetailData();
            d.browseId = id;
            d.type = type;
            d.title = title == null ? "" : title;
            d.subtitle = subtitle == null ? "" : subtitle;
            d.image = image == null ? "" : image;
            for (Widgets.Item it : page("browse:" + id))
                if (it.track != null) d.tracks.add(it); else d.shelves.computeIfAbsent("앨범", k -> new ArrayList<>()).add(it);
            Spotify.MAIN.post(() -> cb.accept(d));
        }

        /** The sound itself: nothing is streamed, the test reports what the player would (handleWebState). */
        @Implementation protected static void openStream(int gen, String video, long at) {
            if (ytm == null) Shadow.directlyOn(YouTubeMusic.class, "openStream", ClassParameter.from(int.class, gen),
                    ClassParameter.from(String.class, video), ClassParameter.from(long.class, at));
        }

        @Implementation protected static boolean hasWebPlayer() {
            return ytm != null || Shadow.<Boolean, YouTubeMusic>directlyOn(YouTubeMusic.class, "hasWebPlayer");
        }
    }

    @Implements(LocalShare.class)
    public static class ShareDouble {
        @Implementation protected static JSONObject rpcBlocking(LocalShare.TrackRef ref, JSONObject request) throws Exception {
            if (shareRpc != null) return shareRpc.apply(request);
            return Shadow.directlyOn(LocalShare.class, "rpcBlocking", ClassParameter.from(LocalShare.TrackRef.class, ref),
                    ClassParameter.from(JSONObject.class, request));
        }
    }

    /** GitHub is not asked for a newer version while the tests run. */
    @Implements(Updater.class)
    public static class UpdaterDouble {
        @Implementation protected static void check(Updater.Cb cb) {}
    }

    /** Several test runs work at the same time on one computer: none of them opens Override's ports. */
    @Implements(OverrideListener.class)
    public static class OverrideDouble {
        @Implementation protected static void start(Context c) {}
    }

    // ------------------------------------------------------------------ the device
    @Implements(AudioInfo.class)
    public static class OutputDouble {
        @Implementation protected static AudioInfo.OutputSpec current(Context c) {
            return output != null ? output : Shadow.directlyOn(AudioInfo.class, "current", ClassParameter.from(Context.class, c));
        }
    }

    @Implements(Energy.class)
    public static class ClockDouble {
        @Implementation protected static float clock() {
            return clock >= 0f ? clock : Shadow.<Float, Energy>directlyOn(Energy.class, "clock");
        }
    }

    /** The key store of a device, kept in memory: SecureVault runs exactly as it does on a phone. */
    static final class KeyStoreDouble extends Provider {
        static final Map<String, SecretKey> KEYS = Collections.synchronizedMap(new LinkedHashMap<>());
        private static final String NAME = "AndroidKeyStore";

        private KeyStoreDouble() {
            super(NAME, "1", "in memory");
            put("KeyStore." + NAME, Store.class.getName());
            put("KeyGenerator.AES", Generator.class.getName());
        }

        static void install() {
            KEYS.clear();
            Security.removeProvider(NAME);
            Security.addProvider(new KeyStoreDouble());
        }

        public static final class Generator extends KeyGeneratorSpi {
            private android.security.keystore.KeyGenParameterSpec spec;
            @Override protected void engineInit(SecureRandom r) { throw new UnsupportedOperationException(); }
            @Override protected void engineInit(int size, SecureRandom r) { throw new UnsupportedOperationException(); }
            @Override protected void engineInit(AlgorithmParameterSpec s, SecureRandom r) { spec = (android.security.keystore.KeyGenParameterSpec) s; }
            @Override protected SecretKey engineGenerateKey() {
                try {
                    KeyGenerator g = KeyGenerator.getInstance("AES", "SunJCE");
                    g.init(spec.getKeySize());
                    SecretKey k = g.generateKey();
                    KEYS.put(spec.getKeystoreAlias(), k);
                    return k;
                } catch (Exception e) { throw new IllegalStateException(e); }
            }
        }

        public static final class Store extends KeyStoreSpi {
            @Override public Key engineGetKey(String alias, char[] password) { return KEYS.get(alias); }
            @Override public java.security.KeyStore.Entry engineGetEntry(String alias, java.security.KeyStore.ProtectionParameter p) {
                SecretKey k = KEYS.get(alias);
                return k == null ? null : new java.security.KeyStore.SecretKeyEntry(k);
            }
            @Override public boolean engineContainsAlias(String alias) { return KEYS.containsKey(alias); }
            @Override public boolean engineIsKeyEntry(String alias) { return KEYS.containsKey(alias); }
            @Override public boolean engineIsCertificateEntry(String alias) { return false; }
            @Override public Enumeration<String> engineAliases() { return Collections.enumeration(KEYS.keySet()); }
            @Override public int engineSize() { return KEYS.size(); }
            @Override public void engineDeleteEntry(String alias) { KEYS.remove(alias); }
            @Override public Date engineGetCreationDate(String alias) { return null; }
            @Override public Certificate engineGetCertificate(String alias) { return null; }
            @Override public Certificate[] engineGetCertificateChain(String alias) { return null; }
            @Override public String engineGetCertificateAlias(Certificate c) { return null; }
            @Override public void engineSetKeyEntry(String a, Key k, char[] p, Certificate[] c) { throw new UnsupportedOperationException(); }
            @Override public void engineSetKeyEntry(String a, byte[] k, Certificate[] c) { throw new UnsupportedOperationException(); }
            @Override public void engineSetCertificateEntry(String a, Certificate c) { throw new UnsupportedOperationException(); }
            @Override public void engineStore(OutputStream o, char[] p) {}
            @Override public void engineLoad(InputStream i, char[] p) {}
        }
    }
}
