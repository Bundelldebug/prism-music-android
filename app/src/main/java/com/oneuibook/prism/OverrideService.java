package com.oneuibook.prism;

import android.content.Context;
import android.content.Intent;
import android.net.wifi.WifiManager;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Cross-device Override discovery (UDP 48392 multicast/broadcast) and AES-256-CBC + HMAC-SHA256
 * encrypted TCP handoff between Prism instances signed into the same Spotify or YouTube Music account.
 */
final class OverrideService {
    private OverrideService() {}

    static final String PREF_ENABLED = "override_enabled";
    static final String PREF_PASSKEY = "override_passkey";
    static final int MIN_PASSKEY_LEN = 6;
    private static final int PBKDF2_ITERATIONS = 120_000;
    private static final int PBKDF2_LEGACY_ITERATIONS = 10_000;
    private static final String PASSKEY_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
    static final String PREF_BG_OPEN = "override_bg_open";
    static final String PREF_BG_PROMPTED = "override_bg_prompted";
    static final String PREF_CUSTOM_HOSTS = "override_custom_hosts";
    private static final String PREF_KNOWN_HOSTS = "override_known_hosts";
    private static final String PREF_KNOWN_PEERS = "override_known_peers";
    private static final long PEER_OFFLINE_CUTOFF_MS = 35_000L;
    private static final long BLE_OFFLINE_CUTOFF_MS = 200_000L;
    private static final long PEER_EXPIRE_MS = 30L * 86_400_000L;
    static final int DISCOVERY_PORT = 48392;
    static final int DEFAULT_TCP_PORT = 48393;
    private static final String MULTICAST_ADDR = "239.255.77.83";
    private static final int MAX_FRAME_BYTES = 524_288;
    private static final long MAX_SKEW_MS = 90_000L;

    static final class DerivedKey {
        final String rawKey;
        final String tag;
        final byte[] encKey;
        final byte[] macKey;
        final byte[] beaconEncKey;
        final byte[] beaconMacKey;

        DerivedKey(String rawKey, String tag, byte[] encKey, byte[] macKey, byte[] beaconEncKey, byte[] beaconMacKey) {
            this.rawKey = rawKey;
            this.tag = tag;
            this.encKey = encKey;
            this.macKey = macKey;
            this.beaconEncKey = beaconEncKey;
            this.beaconMacKey = beaconMacKey;
        }
    }

    static final class Peer {
        String id, name, platform, formFactor, host, acctTag, source, version;
        String bleAddress = "";
        long lastBleMs = 0L;
        String trackId, trackTitle, trackArtist, trackArt;
        long posMs, durMs;
        boolean streamable;
        boolean online = true;
        final List<String> hosts = new ArrayList<>();
        int port;
        boolean playing;
        long lastSeenMs;
    }

    interface Listener {
        void onPeersChanged(List<Peer> peers);
        void onIncomingOverride(JSONObject msg);
        void onRemoteControl(JSONObject msg);
        default void onPullRequest(JSONObject msg) {}
    }

    private static final Object LOCK = new Object();
    private static final int MAX_REPLAY_CACHE = 4096;
    private static final Map<String, DerivedKey> KEYS_BY_TAG = new HashMap<>();
    private static final Map<String, Peer> PEERS = new HashMap<>();
    private static final Map<String, Long> NONCE_TIMESTAMPS = new java.util.LinkedHashMap<>();
    private static final Map<String, Long> BEACON_NONCE_TIMESTAMPS = new java.util.LinkedHashMap<>();
    private static final Map<String, DerivedKey> KEY_CACHE = new HashMap<>();
    private static String pendingLaunchToken;
    private static long lastProbeReplyMs;
    private static final SecureRandom RNG = new SecureRandom();

    private static final ScheduledExecutorService SCHED = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread th = new Thread(r, "prism-override-sched");
        th.setDaemon(true);
        return th;
    });
    /** Dedicated IO pool so LAN/VPN Override discovery & sockets never starve Spotify/YTM API calls. */
    private static final java.util.concurrent.ExecutorService OVERRIDE_IO = Executors.newFixedThreadPool(4, r -> {
        Thread th = new Thread(r, "prism-override-io");
        th.setDaemon(true);
        return th;
    });

    /*
     * Separate pools for the time-critical paths. Probing dead hosts blocks for seconds, so it must never share
     * threads with incoming handoffs or outgoing commands (that starvation made Override arrive very late).
     */
    private static java.util.concurrent.ExecutorService pool(String name) {
        return Executors.newCachedThreadPool(r -> {
            Thread th = new Thread(r, name);
            th.setDaemon(true);
            return th;
        });
    }
    private static final java.util.concurrent.ExecutorService INBOUND_IO = pool("prism-override-in");
    private static final java.util.concurrent.ExecutorService SEND_IO = pool("prism-override-send");
    private static final java.util.concurrent.ExecutorService CONNECT_IO = pool("prism-override-connect");
    private static final java.util.concurrent.ExecutorService PROBE_IO = Executors.newFixedThreadPool(8, r -> {
        Thread th = new Thread(r, "prism-override-probe");
        th.setDaemon(true);
        return th;
    });
    private static final java.util.concurrent.atomic.AtomicBoolean PROBING = new java.util.concurrent.atomic.AtomicBoolean();
    /** BLE hellos block for seconds each: their own thread, so they never wait behind TCP probes (or delay them). */
    private static final java.util.concurrent.ExecutorService BLE_IO = Executors.newSingleThreadExecutor(r -> {
        Thread th = new Thread(r, "prism-override-ble");
        th.setDaemon(true);
        return th;
    });
    static final int MAX_PROBE_TARGETS = 24, MAX_PEER_HOSTS = 8;

    /*
     * B1A7: diagnostic log. Override failures between phones could not be seen from outside; every step (listening,
     * greeting an address, sending, receiving, decrypting) now leaves a line here, shown in Settings > Override >
     * Diagnostics and in logcat (tag PrismOv). Holds no keys and no message contents.
     */
    private static final java.util.ArrayDeque<String> DIAG = new java.util.ArrayDeque<>();
    private static final java.text.SimpleDateFormat DIAG_TIME = new java.text.SimpleDateFormat("HH:mm:ss.SSS", Locale.US);

    static final String PERM_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK";

    /**
     * B1A7: Android 17's local network protection. For an app targeting it, every outgoing connection to a LAN /
     * Tailscale address is silently dropped until the user grants "local network" access, while Bluetooth and
     * incoming connections still work: the other phone showed up (over Bluetooth) but sending and pulling failed.
     * True when this OS has the permission and it is not granted.
     */
    static boolean needsLocalNetworkPermission(Context c) {
        if (c == null || "robolectric".equals(Build.FINGERPRINT)) return false;
        try {
            c.getPackageManager().getPermissionInfo(PERM_LOCAL_NETWORK, 0);
        } catch (Throwable unknownOnThisOs) {
            return false;
        }
        return c.checkSelfPermission(PERM_LOCAL_NETWORK) != android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    static void diag(String line) {
        String t;
        synchronized (DIAG_TIME) { t = DIAG_TIME.format(new java.util.Date()); }
        try { android.util.Log.i("PrismOv", line); } catch (Throwable ignored) {}
        synchronized (DIAG) {
            DIAG.addLast(t + "  " + line);
            while (DIAG.size() > 500) DIAG.removeFirst();
        }
    }

    private static String errText(Throwable t) {
        if (t == null) return "?";
        String m = t.getMessage();
        return t.getClass().getSimpleName() + (m == null ? "" : ": " + (m.length() > 160 ? m.substring(0, 160) : m));
    }

    /** Current state and the recent log, for the diagnostics screen (copy and send it). */
    static String diagText() {
        StringBuilder sb = new StringBuilder();
        sb.append("Prism ").append(MainActivity.version()).append("  Android ").append(Build.VERSION.RELEASE)
                .append(" (").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append(")\n");
        synchronized (LOCK) {
            sb.append("enabled=").append(enabled).append(" running=").append(running).append(" tcpPort=").append(tcpPort)
                    .append(" udp=").append(udpSocket != null).append(" id=").append(deviceId.length() > 8 ? deviceId.substring(0, 8) : deviceId)
                    .append(" name=").append(deviceName).append('\n');
            sb.append("keys:");
            for (DerivedKey dk : KEYS_BY_TAG.values()) {
                String kind = dk.rawKey == null ? "?" : dk.rawKey.startsWith("prism:") ? "shared" : dk.rawKey.startsWith("sp:") ? "spotify"
                        : dk.rawKey.startsWith("ytm") ? "ytm" : dk.rawKey.startsWith("tidal") ? "tidal" : "acct";
                sb.append(' ').append(kind).append('/').append(dk.tag.length() > 6 ? dk.tag.substring(0, 6) : dk.tag);
            }
            sb.append('\n');
        }
        sb.append("local-network-permission=").append(appCtx == null ? "?" : needsLocalNetworkPermission(appCtx) ? "MISSING" : "ok").append('\n');
        sb.append("my ips: ").append(ownIpv4Set()).append("  wifi=").append(findWifiNetwork(appCtx) != null).append('\n');
        try {
            android.os.PowerManager pm = appCtx == null ? null : (android.os.PowerManager) appCtx.getSystemService(Context.POWER_SERVICE);
            if (pm != null) sb.append("battery-optimization-exempt=").append(pm.isIgnoringBatteryOptimizations(appCtx.getPackageName())).append('\n');
        } catch (Throwable ignored) {}
        long now = System.currentTimeMillis();
        synchronized (LOCK) {
            for (Peer p : PEERS.values()) {
                sb.append("peer ").append(p.name).append(" [").append(p.id == null ? "" : p.id.length() > 8 ? p.id.substring(0, 8) : p.id)
                        .append("] online=").append(p.online).append(" seen=").append(p.lastSeenMs == 0 ? "never" : ((now - p.lastSeenMs) / 1000) + "s")
                        .append(" ver=").append(p.version).append(" tag=").append(p.acctTag == null ? "" : p.acctTag.length() > 6 ? p.acctTag.substring(0, 6) : p.acctTag)
                        .append(" hosts=").append(p.hosts).append(p.bleAddress.isEmpty() ? "" : " ble").append('\n');
            }
        }
        sb.append("----\n");
        synchronized (DIAG) { for (String l : DIAG) sb.append(l).append('\n'); }
        return sb.toString();
    }

    private static Context appCtx;
    private static Listener listener;
    private static boolean enabled;
    private static String deviceId = "";
    private static String deviceName = DeviceNames.resolve(null, Build.MODEL == null || Build.MODEL.isEmpty() ? "Prism Android" : Build.MODEL, Build.MANUFACTURER);
    private static String activeSource = "";
    private static boolean activePlaying;
    private static JSONObject lastSnapshot = new JSONObject();
    private static JSONObject pendingIncomingOverride;
    private static long lastSnapshotBeaconMs;
    private static String lastConfigSig = "";

    private static volatile boolean running;
    private static ServerSocket tcpServer;
    private static int tcpPort;
    private static MulticastSocket udpSocket;
    private static WifiManager.MulticastLock multicastLock;
    private static ScheduledExecutorService scheduler;
    private static Set<String> knownHostsCache;
    private static volatile List<String> cachedIpv4s = Collections.emptyList();
    private static volatile long cachedIpv4Ms;

    /** Override is opt-in: off until the user turns it on AND has set a pairing passkey. */
    static boolean enabled(Context c) {
        if (c == null) return false;
        return MainActivity.prefs(c).getBoolean(PREF_ENABLED, false);
    }

    static String passkey(Context c) {
        if (c == null) return "";
        String v = SecureVault.get(MainActivity.prefs(c), PREF_PASSKEY);
        return v == null ? "" : v.trim();
    }

    static boolean hasValidPasskey(Context c) {
        return passkey(c).length() >= MIN_PASSKEY_LEN;
    }

    static void setPasskey(Context c, String passkey) {
        if (c == null) return;
        String v = passkey == null ? "" : passkey.trim();
        if (v.isEmpty()) SecureVault.remove(MainActivity.prefs(c), PREF_PASSKEY);
        else SecureVault.put(MainActivity.prefs(c), PREF_PASSKEY, v);
    }

    /** Human-typable high-entropy passkey: XXXX-XXXX-XXXX from an unambiguous alphabet (~60 bits). */
    static String generateRandomPasskey() {
        StringBuilder sb = new StringBuilder(14);
        for (int i = 0; i < 12; i++) {
            if (i > 0 && i % 4 == 0) sb.append('-');
            sb.append(PASSKEY_ALPHABET.charAt(RNG.nextInt(PASSKEY_ALPHABET.length())));
        }
        return sb.toString();
    }

    static boolean bgOpenEnabled(Context c) {
        if (c == null) return false;
        return MainActivity.prefs(c).getBoolean(PREF_BG_OPEN, false);
    }

    static void setBgOpenEnabled(Context c, boolean on) {
        if (c == null) return;
        MainActivity.prefs(c).edit().putBoolean(PREF_BG_OPEN, on).putBoolean(PREF_BG_PROMPTED, true).apply();
        OverrideKeepAliveService.clearLegacyNotifications(c);
    }

    static synchronized JSONObject consumePendingOverride() {
        pendingLaunchToken = null;
        JSONObject out = pendingIncomingOverride;
        pendingIncomingOverride = null;
        // a handoff left over from long ago must not restart old music the next time the app is opened
        if (out != null && System.currentTimeMillis() - out.optLong("rxMs", System.currentTimeMillis()) > 120_000L) return null;
        return out;
    }

    static synchronized JSONObject consumePendingOverrideForToken(String token) {
        if (token == null || token.isEmpty() || pendingLaunchToken == null) return null;
        if (!MessageDigest.isEqual(
                token.getBytes(StandardCharsets.UTF_8),
                pendingLaunchToken.getBytes(StandardCharsets.UTF_8))) return null;
        return consumePendingOverride();
    }

    static boolean isRunning() { return running; }

    static void setListener(Listener l) {
        synchronized (LOCK) { listener = l; }
    }

    /** The window is gone: hand incoming commands back to the headless listener instead of a dead Activity. */
    static void releaseListener(Context c) {
        setListener(null);
        attachBackgroundListener(c);
    }

    /** Installs a lightweight background listener when no Activity is open so closed-app Overrides work with zero idle notifications. */
    static void attachBackgroundListener(Context c) {
        if (c == null) return;
        final Context app = c.getApplicationContext();
        appCtx = app;
        synchronized (LOCK) {
            if (listener != null) return;
            listener = new Listener() {
                @Override public void onPeersChanged(List<Peer> peers) {}
                @Override public void onIncomingOverride(JSONObject msg) {
                    Player.handleIncomingOverrideBackground(app, msg);
                }
                @Override public void onRemoteControl(JSONObject msg) {
                    Player.handleRemoteControlBackground(app, msg);
                }
                @Override public void onPullRequest(JSONObject msg) {
                    Player.handlePullRequest(app, msg);
                }
            };
        }
    }

    static void resetReplayForTest() {
        synchronized (LOCK) {
            NONCE_TIMESTAMPS.clear();
            BEACON_NONCE_TIMESTAMPS.clear();
        }
    }

    private static byte[] hmac(byte[] key, byte[] data) throws Exception {
        Mac m = Mac.getInstance("HmacSHA256");
        m.init(new SecretKeySpec(key, "HmacSHA256"));
        return m.doFinal(data);
    }

    /** Single-block PBKDF2-HMAC-SHA256 (dkLen 32); identical on Windows so both sides agree byte for byte. */
    static byte[] pbkdf2Sha256(byte[] password, byte[] salt, int iterations) throws Exception {
        Mac m = Mac.getInstance("HmacSHA256");
        m.init(new SecretKeySpec(password, "HmacSHA256"));
        byte[] s1 = Arrays.copyOf(salt, salt.length + 4);
        s1[salt.length + 3] = 1;
        byte[] u = m.doFinal(s1);
        byte[] t = u.clone();
        for (int i = 1; i < iterations; i++) {
            u = m.doFinal(u);
            for (int j = 0; j < t.length; j++) t[j] ^= u[j];
        }
        return t;
    }

    /**
     * Derives the Override key set from the account (public id) AND a user-shared pairing passkey.
     * Returns null without a passkey of at least {@link #MIN_PASSKEY_LEN} characters.
     */
    static DerivedKey deriveKey(String rawKey, String passkey) {
        return deriveKeyIter(rawKey, passkey, PBKDF2_ITERATIONS);
    }

    private static DerivedKey deriveKeyIter(String rawKey, String passkey, int iterations) {
        String k = rawKey == null ? "" : rawKey.trim().toLowerCase(Locale.US);
        String pk = passkey == null ? "" : passkey.trim();
        if (k.isEmpty() || pk.length() < MIN_PASSKEY_LEN) return null;
        String cacheKey = k + "|" + iterations + "|" + pk;
        synchronized (KEY_CACHE) {
            DerivedKey hit = KEY_CACHE.get(cacheKey);
            if (hit != null) return hit;
        }
        try {
            byte[] master = pbkdf2Sha256(pk.getBytes(StandardCharsets.UTF_8),
                    ("prism-override-v2|" + k).getBytes(StandardCharsets.UTF_8), iterations);
            byte[] tagBytes = hmac(master, "tag".getBytes(StandardCharsets.UTF_8));
            StringBuilder tag = new StringBuilder(16);
            for (int i = 0; i < 8; i++) tag.append(String.format(Locale.US, "%02x", tagBytes[i] & 0xff));
            DerivedKey key = new DerivedKey(k, tag.toString(),
                    hmac(master, "enc".getBytes(StandardCharsets.UTF_8)),
                    hmac(master, "mac".getBytes(StandardCharsets.UTF_8)),
                    hmac(master, "beacon-enc".getBytes(StandardCharsets.UTF_8)),
                    hmac(master, "beacon-mac".getBytes(StandardCharsets.UTF_8)));
            synchronized (KEY_CACHE) {
                if (KEY_CACHE.size() > 32) KEY_CACHE.clear();
                KEY_CACHE.put(cacheKey, key);
            }
            return key;
        } catch (Throwable ignored) {
            return null;
        }
    }

    // ---- encrypted discovery beacons (v2) ----

    private static boolean recordNonce(Map<String, Long> map, long ts, String nonce) {
        long now = System.currentTimeMillis();
        if (nonce == null || nonce.length() < 8) return false;
        if (Math.abs(now - ts) > MAX_SKEW_MS) return false;
        synchronized (LOCK) {
            Iterator<Map.Entry<String, Long>> it = map.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<String, Long> e = it.next();
                if (now - e.getValue() > MAX_SKEW_MS) it.remove();
                else break;
            }
            if (map.containsKey(nonce)) return false;
            map.put(nonce, now);
            while (map.size() > MAX_REPLAY_CACHE) {
                Iterator<String> ki = map.keySet().iterator();
                if (!ki.hasNext()) break;
                ki.next();
                ki.remove();
            }
            return true;
        }
    }

    private static boolean acceptBeaconReplay(long ts, String nonce) {
        return recordNonce(BEACON_NONCE_TIMESTAMPS, ts, nonce);
    }

    /** Wraps the sensitive beacon fields (name, IPs, track) in AES-256-CBC + HMAC; only the tag stays in clear. */
    static String encryptBeacon(DerivedKey key, JSONObject inner) throws Exception {
        inner.put("ts", System.currentTimeMillis()).put("nonce", hexNonce(8));
        byte[] iv = new byte[16];
        RNG.nextBytes(iv);
        Cipher c = Cipher.getInstance("AES/CBC/PKCS5Padding");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key.beaconEncKey, "AES"), new IvParameterSpec(iv));
        byte[] ct = c.doFinal(inner.toString().getBytes(StandardCharsets.UTF_8));
        String ivB64 = android.util.Base64.encodeToString(iv, android.util.Base64.NO_WRAP);
        String ctB64 = android.util.Base64.encodeToString(ct, android.util.Base64.NO_WRAP);
        byte[] mac = hmac(key.beaconMacKey, ("b2|" + key.tag + "|" + ivB64 + "|" + ctB64).getBytes(StandardCharsets.UTF_8));
        return new JSONObject().put("t", "b").put("v", 2).put("tag", key.tag).put("iv", ivB64).put("ct", ctB64)
                .put("mac", android.util.Base64.encodeToString(mac, android.util.Base64.NO_WRAP)).toString();
    }

    static JSONObject decryptBeacon(String raw, Map<String, DerivedKey> keyMap, DerivedKey[] outKey) {
        try {
            if (raw == null || keyMap == null) return null;
            JSONObject env = new JSONObject(raw);
            if (env.optInt("v", 0) != 2) return null;
            String tag = env.optString("tag"), ivB64 = env.optString("iv"), ctB64 = env.optString("ct"), macB64 = env.optString("mac");
            DerivedKey key = keyMap.get(tag);
            if (key == null || ivB64.isEmpty() || ctB64.isEmpty() || macB64.isEmpty()) return null;
            byte[] expected = hmac(key.beaconMacKey, ("b2|" + tag + "|" + ivB64 + "|" + ctB64).getBytes(StandardCharsets.UTF_8));
            if (!MessageDigest.isEqual(expected, android.util.Base64.decode(macB64, android.util.Base64.DEFAULT))) return null;
            Cipher c = Cipher.getInstance("AES/CBC/PKCS5Padding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key.beaconEncKey, "AES"),
                    new IvParameterSpec(android.util.Base64.decode(ivB64, android.util.Base64.DEFAULT)));
            JSONObject inner = new JSONObject(new String(c.doFinal(android.util.Base64.decode(ctB64, android.util.Base64.DEFAULT)), StandardCharsets.UTF_8));
            if (!acceptBeaconReplay(inner.optLong("ts", 0L), inner.optString("nonce"))) return null;
            if (outKey != null && outKey.length > 0) outKey[0] = key;
            return inner;
        } catch (Throwable t) {
            return null;
        }
    }

    static String buildProbe(DerivedKey dk) throws Exception {
        long ts = System.currentTimeMillis();
        byte[] mac = hmac(dk.beaconMacKey, ("p|" + dk.tag + "|" + ts).getBytes(StandardCharsets.UTF_8));
        return new JSONObject().put("t", "p").put("v", 2).put("tag", dk.tag).put("ts", ts)
                .put("mac", android.util.Base64.encodeToString(mac, android.util.Base64.NO_WRAP)).toString();
    }

    static boolean verifyProbe(JSONObject msg, Map<String, DerivedKey> keyMap) {
        try {
            if (msg.optInt("v", 0) != 2) return false;
            String tag = msg.optString("tag");
            long ts = msg.optLong("ts", 0L);
            DerivedKey dk = keyMap.get(tag);
            if (dk == null || Math.abs(System.currentTimeMillis() - ts) > MAX_SKEW_MS) return false;
            byte[] expected = hmac(dk.beaconMacKey, ("p|" + tag + "|" + ts).getBytes(StandardCharsets.UTF_8));
            return MessageDigest.isEqual(expected, android.util.Base64.decode(msg.optString("mac"), android.util.Base64.DEFAULT));
        } catch (Throwable t) {
            return false;
        }
    }

    private static final String[] ART_HOST_SUFFIXES = {".scdn.co", ".spotifycdn.com", ".ytimg.com", ".ggpht.com",
            ".googleusercontent.com", ".mzstatic.com", ".tidal.com"};

    /** Remote artwork must be a short https URL on a known music/artwork CDN; everything else becomes "". */
    static String sanitizeRemoteArtUrl(String url) {
        if (url == null || url.isEmpty() || url.length() > 512) return "";
        try {
            java.net.URI u = new java.net.URI(url);
            if (!"https".equals(u.getScheme()) || u.getUserInfo() != null) return "";
            String host = u.getHost();
            if (host == null || host.isEmpty()) return "";
            host = host.toLowerCase(Locale.US);
            if (host.equals("localhost") || host.endsWith(".local") || host.matches("[0-9.]+") || host.contains(":")) return "";
            for (String suf : ART_HOST_SUFFIXES) {
                if (host.endsWith(suf) || host.equals(suf.substring(1))) return url;
            }
            return "";
        } catch (Throwable t) {
            return "";
        }
    }

    static String myDeviceId() { return deviceId; }
    static int currentTcpPort() { return tcpPort > 0 ? tcpPort : DEFAULT_TCP_PORT; }
    static String myDeviceName() { return deviceName; }

    private static String ensureDeviceId(Context c) {
        if (!deviceId.isEmpty()) return deviceId;
        if (c != null) {
            String saved = MainActivity.prefs(c).getString("override_device_id", "");
            if (!saved.isEmpty()) { deviceId = saved; return deviceId; }
        }
        byte[] b = new byte[12];
        RNG.nextBytes(b);
        StringBuilder sb = new StringBuilder("an-");
        for (byte x : b) sb.append(String.format(Locale.US, "%02x", x & 0xff));
        deviceId = sb.toString();
        if (c != null) MainActivity.prefs(c).edit().putString("override_device_id", deviceId).apply();
        return deviceId;
    }

    private static String hexNonce(int byteLen) {
        byte[] b = new byte[byteLen];
        RNG.nextBytes(b);
        StringBuilder sb = new StringBuilder(byteLen * 2);
        for (byte x : b) sb.append(String.format(Locale.US, "%02x", x & 0xff));
        return sb.toString();
    }

    private static boolean acceptReplay(long ts, String nonce) {
        return recordNonce(NONCE_TIMESTAMPS, ts, nonce);
    }

    static String encryptEnvelope(DerivedKey key, JSONObject payload) throws Exception {
        byte[] plain = payload.toString().getBytes(StandardCharsets.UTF_8);
        byte[] iv = new byte[16];
        RNG.nextBytes(iv);
        Cipher c = Cipher.getInstance("AES/CBC/PKCS5Padding");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key.encKey, "AES"), new IvParameterSpec(iv));
        byte[] ct = c.doFinal(plain);

        String ivB64 = android.util.Base64.encodeToString(iv, android.util.Base64.NO_WRAP);
        String ctB64 = android.util.Base64.encodeToString(ct, android.util.Base64.NO_WRAP);
        Mac hmac = Mac.getInstance("HmacSHA256");
        hmac.init(new SecretKeySpec(key.macKey, "HmacSHA256"));
        byte[] mac = hmac.doFinal((key.tag + "|" + ivB64 + "|" + ctB64).getBytes(StandardCharsets.UTF_8));
        String macB64 = android.util.Base64.encodeToString(mac, android.util.Base64.NO_WRAP);

        return new JSONObject()
                .put("tag", key.tag)
                .put("iv", ivB64)
                .put("ct", ctB64)
                .put("mac", macB64)
                .toString();
    }

    static JSONObject decryptEnvelope(String rawEnvJson, DerivedKey[] outKey) throws Exception {
        Map<String, DerivedKey> copy;
        synchronized (LOCK) { copy = new HashMap<>(KEYS_BY_TAG); }
        return decryptEnvelope(rawEnvJson, copy, outKey);
    }

    static JSONObject decryptEnvelope(String rawEnvJson, Map<String, DerivedKey> keyMap, DerivedKey[] outKey) throws Exception {
        if (rawEnvJson == null || rawEnvJson.isEmpty() || keyMap == null) return null;
        JSONObject env = new JSONObject(rawEnvJson);
        String tag = env.optString("tag");
        String ivB64 = env.optString("iv");
        String ctB64 = env.optString("ct");
        String macB64 = env.optString("mac");
        if (tag.isEmpty() || ivB64.isEmpty() || ctB64.isEmpty() || macB64.isEmpty()) return null;

        DerivedKey key = keyMap.get(tag);
        if (key == null) return null;

        Mac hmac = Mac.getInstance("HmacSHA256");
        hmac.init(new SecretKeySpec(key.macKey, "HmacSHA256"));
        byte[] expected = hmac.doFinal((tag + "|" + ivB64 + "|" + ctB64).getBytes(StandardCharsets.UTF_8));
        byte[] got = android.util.Base64.decode(macB64, android.util.Base64.DEFAULT);
        if (!MessageDigest.isEqual(expected, got)) return null;

        byte[] iv = android.util.Base64.decode(ivB64, android.util.Base64.DEFAULT);
        byte[] ct = android.util.Base64.decode(ctB64, android.util.Base64.DEFAULT);
        Cipher c = Cipher.getInstance("AES/CBC/PKCS5Padding");
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key.encKey, "AES"), new IvParameterSpec(iv));
        byte[] plain = c.doFinal(ct);
        JSONObject inner = new JSONObject(new String(plain, StandardCharsets.UTF_8));
        if (!acceptReplay(inner.optLong("ts", 0L), inner.optString("nonce"))) return null;
        if (outKey != null && outKey.length > 0) outKey[0] = key;
        return inner;
    }

    /** Why an envelope did not open: unknown key tag (different passkey or account), bad MAC, or replay / clock. */
    private static String whyUnreadable(String raw) {
        try {
            JSONObject env = new JSONObject(raw);
            String tag = env.optString("tag");
            DerivedKey dk;
            synchronized (LOCK) { dk = KEYS_BY_TAG.get(tag); }
            if (dk == null) return "unknown key " + (tag.length() > 6 ? tag.substring(0, 6) : tag) + " - passkey differs?";
            Mac hmac = Mac.getInstance("HmacSHA256");
            hmac.init(new SecretKeySpec(dk.macKey, "HmacSHA256"));
            byte[] expected = hmac.doFinal((tag + "|" + env.optString("iv") + "|" + env.optString("ct")).getBytes(StandardCharsets.UTF_8));
            if (!MessageDigest.isEqual(expected, android.util.Base64.decode(env.optString("mac"), android.util.Base64.DEFAULT))) return "bad mac";
            Cipher c = Cipher.getInstance("AES/CBC/PKCS5Padding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(dk.encKey, "AES"),
                    new IvParameterSpec(android.util.Base64.decode(env.optString("iv"), android.util.Base64.DEFAULT)));
            JSONObject inner = new JSONObject(new String(c.doFinal(android.util.Base64.decode(env.optString("ct"), android.util.Base64.DEFAULT)), StandardCharsets.UTF_8));
            long skew = (inner.optLong("ts", 0L) - System.currentTimeMillis()) / 1000;
            return "replay or clock skew " + skew + "s";
        } catch (Throwable t) {
            return errText(t);
        }
    }

    private static DerivedKey sharedKeyLocked() {
        for (DerivedKey k : KEYS_BY_TAG.values()) if (k != null && "prism:shared".equals(k.rawKey)) return k;
        return null;
    }

    /**
     * Key for a message to another device: the tag that device uses when we hold it too, otherwise the
     * passkey-only shared key every device with the same passkey has. Falling back to our own account key
     * (a Spotify/YTM account the other device is not signed into) made the receiver drop the message.
     */
    private static DerivedKey pickKeyLocked(String acctTag, String host) {
        DerivedKey key = acctTag != null ? KEYS_BY_TAG.get(acctTag) : null;
        if (key == null && host != null) {
            for (Peer p : PEERS.values()) {
                if ((host.equals(p.host) || p.hosts.contains(host)) && p.acctTag != null && KEYS_BY_TAG.containsKey(p.acctTag)) {
                    key = KEYS_BY_TAG.get(p.acctTag);
                    break;
                }
            }
        }
        if (key == null) key = sharedKeyLocked();
        if (key == null && !KEYS_BY_TAG.isEmpty()) key = KEYS_BY_TAG.values().iterator().next();
        return key;
    }

    private static boolean isSharedKeyTagLocked(String tag) {
        if (tag == null || tag.isEmpty()) return false;
        DerivedKey dk = KEYS_BY_TAG.get(tag);
        return dk != null && "prism:shared".equals(dk.rawKey);
    }

    private static String primaryBleTagLocked() {
        // B1A5: the shared (passkey) tag first - every Prism with the same passkey holds it, whichever Spotify/YTM
        // account it is signed in to, so a nearby device always recognises our advertisement.
        String fallback = "";
        for (DerivedKey dk : KEYS_BY_TAG.values()) {
            if (dk == null || dk.tag == null || dk.tag.isEmpty()) continue;
            if ("prism:shared".equals(dk.rawKey)) return dk.tag;
            if (fallback.isEmpty()) fallback = dk.tag;
        }
        return fallback;
    }

    static String bleDevHash(String id) {
        try {
            byte[] dh = java.security.MessageDigest.getInstance("SHA-256").digest((id == null ? "" : id).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(8);
            for (int i = 0; i < 4; i++) sb.append(String.format(Locale.US, "%02x", dh[i] & 0xff));
            return sb.toString();
        } catch (Throwable t) { return ""; }
    }

    private static android.net.Network findWifiNetwork(Context c) {
        if (c == null) return null;
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return null;
            for (android.net.Network n : cm.getAllNetworks()) {
                android.net.NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                if (nc != null
                        && nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)
                        && nc.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) {
                    return n;
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    /** Allows only private RFC1918 LAN, Tailscale CGNAT (100.64.0.0/10), or link-local (169.254/16) IPs advertised by peers. */
    static boolean isAllowedPeerAdvertisedIp(String address) {
        if (address == null || address.isEmpty() || isPrivateLanIpv4(address)) return address != null && isPrivateLanIpv4(address);
        String[] parts = address.split("\\.");
        if (parts.length != 4) return false;
        try {
            int a = Integer.parseInt(parts[0]);
            int b = Integer.parseInt(parts[1]);
            int c = Integer.parseInt(parts[2]);
            int d = Integer.parseInt(parts[3]);
            if (a < 0 || a > 255 || b < 0 || b > 255 || c < 0 || c > 255 || d < 0 || d > 255) return false;
            if (a == 100 && b >= 64 && b <= 127) return true;
            if (a == 169 && b == 254) return true;
        } catch (Throwable ignored) {}
        return false;
    }

    private static boolean isPrivateLanIpv4(String address) {
        if (address == null || address.isEmpty()) return false;
        if (address.startsWith("192.168.") || address.startsWith("10.")) return true;
        if (address.startsWith("172.")) {
            int dot = address.indexOf('.', 4);
            if (dot > 4) {
                try {
                    int b = Integer.parseInt(address.substring(4, dot));
                    return b >= 16 && b <= 31;
                } catch (Throwable ignored) {}
            }
        }
        return false;
    }

    static List<String> collectAccountKeys(Context c) {
        List<String> keys = new ArrayList<>();
        if (Spotify.loggedIn()) {
            String uid = Spotify.userId();
            if (uid != null && !uid.trim().isEmpty()) keys.add("sp:" + uid.trim().toLowerCase(Locale.US));
        }
        if (c != null && YouTubeMusic.signedIn(c)) {
            for (String yk : YouTubeMusic.overrideAccountKeys(c)) {
                if (!keys.contains(yk)) keys.add(yk);
            }
        }
        if (Tidal.loggedIn()) {
            String tuid = Tidal.userId();
            if (tuid != null && !tuid.trim().isEmpty()) {
                String tk = "tidal:" + tuid.trim().toLowerCase(Locale.US);
                if (!keys.contains(tk)) keys.add(tk);
            }
        }
        if (c != null && hasValidPasskey(c)) {
            keys.add("prism:shared");
        }
        return keys;
    }

    /**
     * B1E8: the same without making the main thread wait. Working out the keys from the passkey is slow on purpose
     * (about half a second), which every start of the app used to pay before its first frame.
     */
    static void syncConfigSoon(Context c) {
        final Context app = c.getApplicationContext();
        OVERRIDE_IO.execute(() -> {
            synchronized (WARM_LOCK) {
                String pk = enabled(app) ? passkey(app) : "";
                if (pk.length() >= MIN_PASSKEY_LEN) {
                    for (String k : collectAccountKeys(app)) {
                        deriveKey(k, pk);
                        deriveKeyIter(k, pk, PBKDF2_LEGACY_ITERATIONS);
                    }
                }
            }
            Spotify.MAIN.post(() -> syncConfig(app));
        });
    }

    private static final Object WARM_LOCK = new Object();

    static void syncConfig(Context c) {
        if (c == null) return;
        final Context app = c.getApplicationContext();
        appCtx = app;
        deviceName = DeviceNames.localDeviceName(app);
        ensureDeviceId(app);
        OverrideKeepAliveService.clearLegacyNotifications(app);
        OverrideKeepAliveService.sync(app);
        boolean en = enabled(app);
        final String pk = passkey(app);
        List<String> keys = (en && pk.length() >= MIN_PASSKEY_LEN) ? collectAccountKeys(app) : Collections.emptyList();
        boolean shouldRun;
        boolean cleared = false;
        boolean sigChanged;
        synchronized (LOCK) {
            enabled = en;
            List<String> tags = rebuildKeysLocked(keys, pk);
            String sig = (en ? "1|" : "0|") + tags.toString();
            sigChanged = !sig.equals(lastConfigSig);
            lastConfigSig = sig;
            shouldRun = enabled && !KEYS_BY_TAG.isEmpty();
            cleared = stopLocked(shouldRun, cleared, app);
        }
        if (cleared) notifyPeers();
        if (!sigChanged && running == shouldRun) return;
        OVERRIDE_IO.execute(() -> {
            if (shouldRun) startListeners(app);
            else stop();
        });
    }

    /** Replaces KEYS_BY_TAG and returns the sorted tags of the current keys (legacy ones are only accepted, not listed). */
    private static List<String> rebuildKeysLocked(List<String> keys, String pk) {
        KEYS_BY_TAG.clear();
        List<String> tags = new ArrayList<>();
        for (String k : keys) {
            DerivedKey dk = deriveKey(k, pk);
            if (dk != null) {
                KEYS_BY_TAG.put(dk.tag, dk);
                tags.add(dk.tag);
            }
            DerivedKey legacy = deriveKeyIter(k, pk, PBKDF2_LEGACY_ITERATIONS);
            if (legacy != null && !KEYS_BY_TAG.containsKey(legacy.tag)) {
                KEYS_BY_TAG.put(legacy.tag, legacy);
            }
        }
        Collections.sort(tags);
        return tags;
    }

    private static boolean stopLocked(boolean shouldRun, boolean cleared, Context app) {
        if (!shouldRun) {
            cleared = !PEERS.isEmpty();
            PEERS.clear();
        } else {
            DerivedKey fbShared = sharedKeyLocked();
            String fallbackTag = fbShared != null ? fbShared.tag : primaryBleTagLocked();
            for (Peer ep : PEERS.values()) {
                if (ep.acctTag == null || !KEYS_BY_TAG.containsKey(ep.acctTag)) {
                    ep.acctTag = fallbackTag;
                    cleared = true;
                }
            }
            if (loadKnownPeersLocked(app)) cleared = true;
        }
        return cleared;
    }

    static void updateSnapshot(JSONObject snap) {
        boolean stateChanged;
        synchronized (LOCK) {
            String prevTid = "";
            JSONObject prevTr = lastSnapshot != null ? lastSnapshot.optJSONObject("track") : null;
            if (prevTr != null) prevTid = prevTr.optString("id", "");
            boolean prevPlaying = activePlaying;
            lastSnapshot = snap != null ? snap : new JSONObject();
            activeSource = lastSnapshot.optString("source", "");
            activePlaying = lastSnapshot.optBoolean("playing", false);
            JSONObject nextTr = lastSnapshot.optJSONObject("track");
            String nextTid = nextTr != null ? nextTr.optString("id", "") : "";
            stateChanged = activePlaying != prevPlaying || !prevTid.equals(nextTid);
        }
        long now = System.currentTimeMillis();
        if (running && (stateChanged || now - lastSnapshotBeaconMs > 5000L)) {
            lastSnapshotBeaconMs = now;
            OVERRIDE_IO.execute(() -> {
                sendBeacon();
                if (stateChanged) scheduleNextTick(nextTickDelayMs());
            });
        }
    }

    private static String trunc(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static void appendTrackSummary(JSONObject dst, JSONObject snap) {
        if (dst == null || snap == null) return;
        try {
            JSONObject tr = snap.optJSONObject("track");
            String src = snap.optString("source", "");
            boolean stream = "spotify".equals(src) || "ytm".equals(src) || "tidal".equals(src) || "local".equals(src);
            dst.put("st", stream);
            if (tr != null && stream) {
                dst.put("tid", trunc(tr.optString("id", tr.optString("uri", "")), 64));
                dst.put("title", trunc(tr.optString("title", tr.optString("name", "")), 60));
                dst.put("artist", trunc(tr.optString("artist", ""), 48));
                dst.put("art", trunc(tr.optString("art", ""), 260));
                dst.put("posMs", Math.max(0L, snap.optLong("positionMs", 0L)));
                dst.put("durMs", Math.max(0L, tr.optLong("duration", 0L)));
            } else {
                dst.put("tid", "");
                dst.put("title", "");
                dst.put("artist", "");
                dst.put("art", "");
                dst.put("posMs", 0L);
                dst.put("durMs", 0L);
            }
        } catch (Throwable ignored) {}
    }

    /** Returns the most recently active online remote peer that is currently playing a streamable track, or null. */
    static Peer activePlayingPeer() {
        Peer best = null;
        for (Peer p : getPeers()) {
            boolean stream = p != null && p.online && p.playing && p.streamable
                    && ((p.trackId != null && !p.trackId.isEmpty())
                    || "spotify".equals(p.source) || "ytm".equals(p.source) || "tidal".equals(p.source) || "local".equals(p.source));
            if (stream) {
                if (best == null || p.lastSeenMs > best.lastSeenMs) best = p;
            }
        }
        return best;
    }

    /** Test seam for injecting peers without live sockets. */
    static void upsertPeerForTest(Peer p) {
        if (p == null || p.id == null || p.id.isEmpty()) return;
        synchronized (LOCK) {
            PEERS.put(p.id, p);
        }
        notifyPeers();
    }

    static void clearPeersForTest() {
        synchronized (LOCK) { PEERS.clear(); }
        notifyPeers();
    }

    private static boolean loadKnownPeersLocked(Context c) {
        if (c == null) return false;
        boolean added = false;
        try {
            String raw = MainActivity.prefs(c).getString(PREF_KNOWN_PEERS, "[]");
            JSONArray arr = new JSONArray(raw);
            long expiry = System.currentTimeMillis() - PEER_EXPIRE_MS;
            added = restorePeer(arr, expiry, added);
        } catch (Throwable ignored) {}
        return added;
    }

    private static boolean restorePeer(JSONArray array, long expiry, boolean added) {
        for (int i = 0; i < array.length(); i++) {
            JSONObject json = array.optJSONObject(i);
            if (json == null) continue;
            String peerId = json.optString("id");
            String tag = json.optString("acctTag");
            int pPort = json.optInt("port", DEFAULT_TCP_PORT);
            long seen = json.optLong("lastSeenMs", 0L);
            if (peerId.isEmpty() || peerId.equals(deviceId) || tag.isEmpty() || !KEYS_BY_TAG.containsKey(tag) || pPort <= 0 || seen < expiry) continue;
            if (PEERS.containsKey(peerId)) continue;
            Peer peer = new Peer();
            peer.id = peerId;
            peer.name = json.optString("name", "Prism");
            peer.platform = json.optString("platform", "windows");
            peer.formFactor = json.optString("formFactor", "");
            peer.host = json.optString("host", "");
            peer.bleAddress = json.optString("bleAddress", "");
            peer.port = pPort;
            peer.acctTag = tag;
            peer.version = json.optString("version", "");
            peer.lastSeenMs = seen;
            peer.online = false;
            peer.playing = false;
            peer.streamable = false;
            JSONArray hs = json.optJSONArray("hosts");
            if (hs != null) {
                for (int j = 0; j < hs.length(); j++) {
                    String h = cleanIpv4(hs.optString(j));
                    if (isAllowedPeerAdvertisedIp(h) && !peer.hosts.contains(h)) peer.hosts.add(h);
                }
            }
            if (!peer.host.isEmpty() && !peer.hosts.contains(peer.host)) peer.hosts.add(0, peer.host);
            while (peer.hosts.size() > MAX_PEER_HOSTS) peer.hosts.remove(peer.hosts.size() - 1);
            PEERS.put(peerId, peer);
            added = true;
        }
        return added;
    }

    private static void saveKnownPeersAsync() {
        final Context c = appCtx;
        if (c == null) return;
        final String jsonOut;
        synchronized (LOCK) {
            try {
                List<Peer> copy = new ArrayList<>(PEERS.values());
                Collections.sort(copy, (a, b) -> Long.compare(b.lastSeenMs, a.lastSeenMs));
                long expiry = System.currentTimeMillis() - PEER_EXPIRE_MS;
                JSONArray array = new JSONArray();
                for (Peer peer : copy) {
                    if (array.length() >= 12) break;
                    if (peer.id == null || peer.id.isEmpty() || peer.lastSeenMs < expiry) continue;
                    JSONArray hs = new JSONArray();
                    for (String h : peer.hosts) if (h != null && !h.isEmpty()) hs.put(h);
                    array.put(new JSONObject()
                            .put("id", peer.id)
                            .put("name", peer.name == null ? "Prism" : peer.name)
                            .put("platform", peer.platform == null ? "windows" : peer.platform)
                            .put("formFactor", peer.formFactor == null ? "" : peer.formFactor)
                            .put("host", peer.host == null ? "" : peer.host)
                            .put("bleAddress", peer.bleAddress == null ? "" : peer.bleAddress)
                            .put("hosts", hs)
                            .put("port", peer.port)
                            .put("acctTag", peer.acctTag == null ? "" : peer.acctTag)
                            .put("version", peer.version == null ? "" : peer.version)
                            .put("lastSeenMs", peer.lastSeenMs));
                }
                jsonOut = array.toString();
            } catch (Throwable ignored) { return; }
        }
        OVERRIDE_IO.execute(() -> {
            try { MainActivity.prefs(c).edit().putString(PREF_KNOWN_PEERS, jsonOut).apply(); } catch (Throwable ignored) {}
        });
    }

    static String localPlatform(Context c) {
        return Ui.detectGoogleBook(c) ? "googlebook" : "android";
    }

    static final String PREF_OWN_NAME = "ov_own_name", PREF_OWN_ICON = "ov_own_icon";
    static final String[] OWN_ICONS = {"", "phone", "foldable", "tablet", "pc", "watch", "tv"};

    static String detectFormFactor(Context c) {
        if (c != null) {
            try {
                String own = MainActivity.prefs(c).getString(PREF_OWN_ICON, "");
                if (own != null && !own.isEmpty()) return own;
            } catch (Throwable ignored) {}
        }
        if (FormFactor.isWatch(c)) return "watch";
        if (FormFactor.isTv(c)) return "tv";
        if (Ui.detectGoogleBook(c)) return "pc";
        if (c != null && Settings.isFoldable(c)) return "foldable";
        String model = ((Build.MODEL == null ? "" : Build.MODEL) + " " + (Build.DEVICE == null ? "" : Build.DEVICE)).toLowerCase(Locale.US);
        if (model.contains("fold") || model.contains("flip") || model.contains("sm-f9") || model.contains("sm-f7") || model.contains("sm-w9")) {
            return "foldable";
        }
        if (c != null && c.getResources().getConfiguration().smallestScreenWidthDp >= 600) return "tablet";
        return "phone";
    }

    static List<Peer> getPeers() {
        long now = System.currentTimeMillis();
        long cutoff = now - PEER_OFFLINE_CUTOFF_MS;
        long expiryCutoff = now - PEER_EXPIRE_MS;
        List<Peer> out = new ArrayList<>();
        boolean changed = false;
        synchronized (LOCK) {
            Iterator<Map.Entry<String, Peer>> it = PEERS.entrySet().iterator();
            while (it.hasNext()) {
                Peer peer = it.next().getValue();
                if (peer.lastSeenMs < expiryCutoff) {
                    it.remove();
                    changed = true;
                } else if (peer.online && peer.lastSeenMs < cutoff && (peer.lastBleMs == 0L || peer.lastBleMs < now - BLE_OFFLINE_CUTOFF_MS)) {
                    peer.online = false;
                    peer.playing = false;
                    peer.streamable = false;
                    peer.trackId = "";
                    peer.trackTitle = "";
                    peer.trackArtist = "";
                    peer.trackArt = "";
                    peer.posMs = 0L;
                    peer.durMs = 0L;
                    changed = true;
                }
            }
            out.addAll(PEERS.values());
        }
        Collections.sort(out, (a, b) -> {
            if (a.online != b.online) return a.online ? -1 : 1;
            return Long.compare(b.lastSeenMs, a.lastSeenMs);
        });
        if (changed) notifyPeers();
        return out;
    }

    private static void notifyPeers() {
        Listener l;
        synchronized (LOCK) { l = listener; }
        if (appCtx != null) {
            try { RemoteNowBar.sync(appCtx); } catch (Throwable ignored) {}
        }
        if (l != null) {
            List<Peer> list = getPeers();
            Spotify.MAIN.post(() -> l.onPeersChanged(list));
        }
    }

    private static void startListeners(Context c) {
        if (running) {
            holdMulticast(true);
            OVERRIDE_IO.execute(OverrideService::sendBeacon);
            return;
        }
        synchronized (LOCK) {
            if (running) return;
            running = true;
        }
        if ("robolectric".equals(Build.FINGERPRINT)) return;

        openTcpServer(c);

        if (startTcpLoop()) return;

        startUdpLoop();

        scheduler = SCHED;
        registerScreenOnReceiver(c);
        scheduleNextTick(400L);
        try {
            String firstTag;
            synchronized (LOCK) { firstTag = primaryBleTagLocked(); }
            BleOverride.registerPassiveWake(c);
            BleOverride.startServerAndAdvertise(c, firstTag, deviceId, activePlaying, detectFormFactor(c));
            scanBleForPeers(c);
        } catch (Throwable ignored) {}
    }

    private static void openTcpServer(Context c) {
        try {
            WifiManager wm = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null && multicastLock == null) {
                multicastLock = wm.createMulticastLock("prism-override");
                multicastLock.setReferenceCounted(false);
                multicastLock.acquire();
            }
        } catch (Throwable ignored) {}
    }

    private static boolean startTcpLoop() {
        try {
            try {
                tcpServer = new ServerSocket(DEFAULT_TCP_PORT);
            } catch (Throwable busy) {
                tcpServer = new ServerSocket(0);
            }
            tcpPort = tcpServer.getLocalPort();
            diag("listening tcp " + tcpPort + (tcpPort != DEFAULT_TCP_PORT ? " (48393 busy!)" : ""));
            Thread t = new Thread(OverrideService::tcpAcceptLoop, "prism-override-tcp");
            t.setDaemon(true);
            t.start();
        } catch (Throwable t) {
            diag("tcp listen failed: " + errText(t));
            stop();
            return true;
        }
        return false;
    }

    private static void startUdpLoop() {
        try {
            udpSocket = new MulticastSocket(null);
            udpSocket.setReuseAddress(true);
            udpSocket.bind(new InetSocketAddress(DISCOVERY_PORT));
            InetAddress group = InetAddress.getByName(MULTICAST_ADDR);
            try { udpSocket.joinGroup(group); } catch (Throwable ignored) {}
            try {
                Enumeration<NetworkInterface> nis = NetworkInterface.getNetworkInterfaces();
                while (nis != null && nis.hasMoreElements()) {
                    NetworkInterface ni = nis.nextElement();
                    if (!ni.isUp() || ni.isLoopback() || !ni.supportsMulticast()) continue;
                    try { udpSocket.joinGroup(new InetSocketAddress(group, DISCOVERY_PORT), ni); } catch (Throwable ignored) {}
                }
            } catch (Throwable ignored) {}
            Thread u = new Thread(OverrideService::udpListenLoop, "prism-override-udp");
            u.setDaemon(true);
            u.start();
        } catch (Throwable ignored) {}
    }

    private static volatile long lastBeaconTickMs;
    /** Beacon spacing while nobody looks at the app; both stay well inside the 35s after which peers call us offline. */
    static final long BEACON_BACKGROUND_MS = 12_000L, BEACON_SCREEN_OFF_MS = 18_000L, PROBE_HIDDEN_MS = 180_000L;

    /** How long to wait between beacons: 0 = every scheduler tick (the app is on screen). */
    static long beaconSpacing(boolean foreground, boolean screenOn) {
        return foreground ? 0L : screenOn ? BEACON_BACKGROUND_MS : BEACON_SCREEN_OFF_MS;
    }

    /**
     * B1B8 battery: hidden with nobody else around, each beacon doubles the wait for the next one up to a minute. A
     * device that turns up is answered at once and brings the usual pace back (see {@link #peerTurnedUp}).
     */
    static final long BEACON_ALONE_MS = 60_000L;
    private static volatile int aloneBeacons;

    static long aloneSpacing(int beacons, boolean saving) {
        long ms = BEACON_BACKGROUND_MS << Math.min(3, Math.max(0, beacons / (saving ? 1 : 3)));
        return Math.min(BEACON_ALONE_MS, ms);
    }

    private static boolean anyoneOnline() {
        synchronized (LOCK) { for (Peer p : PEERS.values()) if (p.online) return true; }
        return false;
    }

    /** Spacing with the app hidden and the screen on. */
    private static long hiddenSpacing() { return anyoneOnline() ? BEACON_BACKGROUND_MS : aloneSpacing(aloneBeacons, Power.saving()); }

    private static void peerTurnedUp() {
        aloneBeacons = 0;
        if (!running || MainActivity.isForeground) return;
        lastBeaconTickMs = 0L;
        scheduleNextTick(300L);
    }

    /**
     * Discovery follows what the user can see. On screen nothing changes. Hidden, beacons and the TCP sweep of known
     * hosts are spaced out; with the screen off the Wi-Fi multicast filter is let go as well. The TCP server and BLE
     * wake stay up, so an Override sent to this phone arrives just as fast.
     */
    private static android.content.BroadcastReceiver screenOnRx;
    private static java.util.concurrent.ScheduledFuture<?> tickFuture;
    private static int tickGen;

    private static void scheduleNextTick(long delayMs) {
        if (!running) return;
        final int gen;
        synchronized (LOCK) {
            if (tickFuture != null) { tickFuture.cancel(false); tickFuture = null; }
            gen = ++tickGen;
        }
        tickFuture = SCHED.schedule(() -> {
            if (!running) return;
            synchronized (LOCK) { if (gen != tickGen) return; }
            powerAwareTick();
            getPeers();
            if (running) scheduleNextTick(nextTickDelayMs());
        }, Math.max(0L, delayMs), TimeUnit.MILLISECONDS);
    }

    private static long nextTickDelayMs() {
        Context c = appCtx;
        boolean foreground = MainActivity.isForeground, screenOn = true;
        try {
            android.os.PowerManager pm = c == null ? null : (android.os.PowerManager) c.getSystemService(Context.POWER_SERVICE);
            if (pm != null) screenOn = pm.isInteractive();
        } catch (Throwable ignored) {}
        if (foreground && screenOn) return 6000L;
        if (screenOn) return hiddenSpacing();
        return activePlaying ? BEACON_SCREEN_OFF_MS : 120_000L;
    }

    private static void registerScreenOnReceiver(Context c) {
        if (c == null || screenOnRx != null) return;
        try {
            screenOnRx = new android.content.BroadcastReceiver() {
                @Override public void onReceive(Context ctx, Intent intent) {
                    if (!running) return;
                    OVERRIDE_IO.execute(() -> {
                        powerAwareTick();
                        scheduleNextTick(nextTickDelayMs());
                    });
                }
            };
            android.content.IntentFilter f = new android.content.IntentFilter(Intent.ACTION_SCREEN_ON);
            f.addAction(Intent.ACTION_SCREEN_OFF);
            if (Build.VERSION.SDK_INT >= 33) c.getApplicationContext().registerReceiver(screenOnRx, f, Context.RECEIVER_NOT_EXPORTED);
            else c.getApplicationContext().registerReceiver(screenOnRx, f);
        } catch (Throwable ignored) {}
    }

    private static void unregisterScreenOnReceiver(Context c) {
        if (c == null || screenOnRx == null) return;
        try { c.getApplicationContext().unregisterReceiver(screenOnRx); } catch (Throwable ignored) {}
        screenOnRx = null;
    }

    private static void powerAwareTick() {
        Context c = appCtx;
        boolean foreground = MainActivity.isForeground, screenOn = true;
        try {
            android.os.PowerManager pm = c == null ? null : (android.os.PowerManager) c.getSystemService(Context.POWER_SERVICE);
            if (pm != null) screenOn = pm.isInteractive();
        } catch (Throwable ignored) {}
        holdMulticast(screenOn);
        // B1A5: screen off and nothing playing = idle: no advertising (a peer's wake burst brings it back, see onBleWake)
        boolean idle = !screenOn && !activePlaying && System.currentTimeMillis() > wokeUntilMs;
        if (c != null) BleOverride.setIdle(c, idle);
        // Screen off and nothing playing: TCP server + BLE passive wake stay listening with zero periodic wakeups.
        if (!foreground && !screenOn && !activePlaying) return;
        long now = android.os.SystemClock.elapsedRealtime();
        boolean shown = foreground && screenOn;
        long spacing = !shown && screenOn ? hiddenSpacing() : beaconSpacing(shown, screenOn);
        if (spacing > 0 && now - lastBeaconTickMs < spacing - 500L) return;
        lastBeaconTickMs = now;
        aloneBeacons = shown || anyoneOnline() ? 0 : aloneBeacons + 1;
        sendBeacon();
        // B1A6 battery: knocking on addresses and sweeping the Wi-Fi subnet only help the phone that is looking for
        // others. Hidden with the screen on: a light probe every few minutes; screen off: none (the TCP server and
        // the beacons keep this phone reachable); the subnet sweep only while the app is open.
        boolean fg = foreground && screenOn;
        if (fg || (screenOn && System.currentTimeMillis() - lastDirectProbeMs >= PROBE_HIDDEN_MS)) probeDirectHostsAsync();
        if (fg) maybeSweepLan(true);
        // scanning costs more than advertising: only while the screen is on (a playing phone in a pocket is the one
        // being pulled, it only needs to be visible)
        long bleEvery = foreground && screenOn ? 20_000L : (screenOn ? 120_000L : 0L);
        if (bleEvery > 0 && System.currentTimeMillis() - lastBleScanMs >= bleEvery && c != null) {
            scanBleForPeers(c);
            String tag;
            synchronized (LOCK) { tag = primaryBleTagLocked(); }
            BleOverride.startServerAndAdvertise(c, tag, deviceId, activePlaying, detectFormFactor(c));
        }
    }

    private static void holdMulticast(boolean on) {
        try {
            synchronized (LOCK) {
                if (multicastLock == null || !running) return;
                if (on && !multicastLock.isHeld()) multicastLock.acquire();
                else if (!on && multicastLock.isHeld()) multicastLock.release();
            }
        } catch (Throwable ignored) {}
    }

    private static long lastWakeBurstMs = 0L;
    private static volatile long wokeUntilMs = 0L, lastBleWakeMs = 0L;

    /**
     * A nearby Prism asked us to wake (its user opened the device list or is sending us something). Advertise for
     * 90 s so it can connect over BLE, and refresh our addresses - but never answer with a wake burst of our own:
     * two phones used to keep waking each other that way.
     */
    static void onBleWake(Context c) {
        long now = System.currentTimeMillis();
        wokeUntilMs = now + 90_000L;
        if (now - lastBleWakeMs < 15_000L) return;
        lastBleWakeMs = now;
        if (c == null) return;
        if (!running) syncConfig(c); // process was started by the wake itself
        String tag;
        synchronized (LOCK) { tag = primaryBleTagLocked(); }
        BleOverride.startServerAndAdvertise(c, tag, deviceId, activePlaying, detectFormFactor(c));
        OVERRIDE_IO.execute(() -> {
            try { sendBeacon(); probeDirectHostsNow(); } catch (Throwable ignored) {}
        });
    }

    private static final Map<String, Long> BLE_HELLO_AT = new HashMap<>();
    private static long lastBleScanMs = 0L;

    /**
     * B1A5: Bluetooth finds Prism devices nearby on ANY network (different Wi-Fi, mobile data, no Tailscale).
     * Before this, a scan only attached a Bluetooth address to a device already found over the network, so two
     * phones on different networks never showed up. Now an unknown advertiser gets an encrypted hello over
     * BLE GATT; its answer creates the device, and later pulls/pushes go over BLE when no address answers.
     */
    private static void scanBleForPeers(Context c) {
        Set<String> tags;
        synchronized (LOCK) { tags = new HashSet<>(KEYS_BY_TAG.keySet()); }
        if (c == null || tags.isEmpty()) return;
        lastBleScanMs = System.currentTimeMillis();
        BleOverride.scanNearby(c, tags, (addr, info) -> {
            if (addr == null || info == null) return;
            boolean known = false, changed = false;
            long now = System.currentTimeMillis();
            synchronized (LOCK) {
                for (Peer p : PEERS.values()) {
                    if (!info.devHashHex.equals(bleDevHash(p.id))) continue;
                    known = true;
                    if (!addr.equals(p.bleAddress)) { p.bleAddress = addr; changed = true; }
                    if (!p.online) changed = true;
                    p.online = true;
                    p.lastBleMs = now;
                    p.lastSeenMs = Math.max(p.lastSeenMs, now);
                }
                if (!known) {
                    Long at = BLE_HELLO_AT.get(addr);
                    if (at != null && now - at < 45_000L) return;
                    BLE_HELLO_AT.put(addr, now);
                }
            }
            if (changed) { notifyPeers(); saveKnownPeersAsync(); }
            if (!known) {
                final String tag = info.tagHex;
                BLE_IO.execute(() -> bleHello(addr, tag));
            }
        });
    }

    private static void bleHello(String bleAddr, String tag) {
        try {
            DerivedKey key;
            String name, src;
            boolean isPlaying;
            int port;
            synchronized (LOCK) {
                if (!enabled) return;
                key = KEYS_BY_TAG.get(tag);
                name = deviceName; src = activeSource; isPlaying = activePlaying; port = tcpPort;
            }
            if (key == null) return;
            JSONArray ipsArr = new JSONArray();
            for (String ip : localIpv4List()) ipsArr.put(ip);
            JSONObject body = helloBody(name, port, src, isPlaying, ipsArr);
            String raw = BleOverride.sendGattEnvelopeBlocking(appCtx, bleAddr, encryptEnvelope(key, body));
            if (raw == null) return;
            JSONObject dec = decryptEnvelope(raw, new DerivedKey[1]);
            if (dec == null || !dec.optBoolean("ok", false)) return;
            learnHosts(dec.optJSONArray("knownHosts"));
            String peerId = dec.optString("deviceId");
            upsertPeer(peerId, dec.optString("deviceName", "Prism"), dec.optString("platform", "android"),
                    dec.optString("ff", ""), "", dec.optInt("port", DEFAULT_TCP_PORT), key.tag,
                    dec.optString("src", ""), dec.optBoolean("playing", false), dec.optString("ver", ""),
                    dec.optJSONArray("ips"), dec);
            synchronized (LOCK) {
                Peer p = PEERS.get(peerId);
                if (p != null) { p.bleAddress = bleAddr; p.lastBleMs = System.currentTimeMillis(); }
            }
            saveKnownPeersAsync();
            notifyPeers();
        } catch (Throwable ignored) {}
    }

    private static JSONObject helloBody(String name, int port, String src, boolean isPlaying, JSONArray ipsArr) throws org.json.JSONException {
        JSONObject body = new JSONObject()
                .put("cmd", "hello")
                .put("senderId", deviceId)
                .put("senderName", name)
                .put("senderPlatform", localPlatform(appCtx))
                .put("ff", detectFormFactor(appCtx))
                .put("senderPort", port)
                .put("src", src)
                .put("playing", isPlaying)
                .put("ips", ipsArr)
                .put("knownHosts", shareableHosts())
                .put("ver", MainActivity.version())
                .put("ts", System.currentTimeMillis())
                .put("nonce", hexNonce(12));
        return body;
    }

    static void stop() {
        running = false;
        BleOverride.stop();
        unregisterScreenOnReceiver(appCtx);
        synchronized (LOCK) {
            tickGen++;
            if (tickFuture != null) { tickFuture.cancel(false); tickFuture = null; }
            scheduler = null;
            try { if (tcpServer != null) tcpServer.close(); } catch (Throwable ignored) {}
            tcpServer = null;
            tcpPort = 0;
            try { if (udpSocket != null) udpSocket.close(); } catch (Throwable ignored) {}
            udpSocket = null;
            try {
                if (multicastLock != null && multicastLock.isHeld()) multicastLock.release();
            } catch (Throwable ignored) {}
            multicastLock = null;
        }
    }

    static String getCustomHosts(Context c) {
        if (c == null) return "";
        return MainActivity.prefs(c).getString(PREF_CUSTOM_HOSTS, "");
    }

    static void setCustomHosts(Context c, String raw) {
        if (c == null) return;
        MainActivity.prefs(c).edit().putString(PREF_CUSTOM_HOSTS, raw == null ? "" : raw.trim()).apply();
    }

    private static List<String> parseHostList(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null || raw.trim().isEmpty()) return out;
        for (String part : raw.split("[,;\\s]+")) {
            String h = part.trim();
            if (!h.isEmpty() && !h.startsWith("127.") && !"::1".equals(h) && !out.contains(h)) out.add(h);
        }
        return out;
    }

    static void rememberHost(String host) {
        Context c = appCtx;
        if (c == null || host == null || host.isEmpty() || host.startsWith("127.")) return;
        try {
            synchronized (LOCK) {
                if (knownHostsCache == null) {
                    knownHostsCache = new HashSet<>(parseHostList(MainActivity.prefs(c).getString(PREF_KNOWN_HOSTS, "")));
                }
                if (knownHostsCache.contains(host)) return;
            }
            List<String> cur = parseHostList(MainActivity.prefs(c).getString(PREF_KNOWN_HOSTS, ""));
            cur.remove(host);
            cur.add(0, host);
            if (cur.size() > 8) cur = cur.subList(0, 8);
            synchronized (LOCK) {
                knownHostsCache = new HashSet<>(cur);
            }
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < cur.size(); i++) {
                if (i > 0) sb.append(',');
                sb.append(cur.get(i));
            }
            MainActivity.prefs(c).edit().putString(PREF_KNOWN_HOSTS, sb.toString()).apply();
        } catch (Throwable ignored) {}
    }

    /**
     * B1A4: addresses other Prism devices told us about. A phone cannot list the tailnet the way the PC runs
     * "tailscale status", and on many Wi-Fi networks phones never hear each other's broadcast, so two phones
     * only learn each other's Tailscale/LAN address when a device that knows both passes it on.
     */
    private static final LinkedHashSet<String> GOSSIP_HOSTS = new LinkedHashSet<>();

    private static String hostPart(String h) {
        if (h == null) return "";
        int col = h.lastIndexOf(':');
        return col > 0 ? h.substring(0, col) : h;
    }

    /** Addresses of every Prism device we know, shared inside encrypted hellos. */
    private static JSONArray shareableHosts() {
        JSONArray out = new JSONArray();
        List<String> mine = localIpv4List();
        List<String> seen = new ArrayList<>();
        for (String h : collectDirectProbeHosts()) {
            String hp = hostPart(h);
            if (!isAllowedPeerAdvertisedIp(hp) || mine.contains(hp) || seen.contains(h)) continue;
            seen.add(h);
            out.put(h);
            if (seen.size() >= 24) break;
        }
        return out;
    }

    private static void learnHosts(JSONArray array) {
        if (array == null || array.length() == 0) return;
        List<String> mine = localIpv4List();
        boolean added = false;
        synchronized (LOCK) {
            for (int i = 0; i < array.length() && i < 48; i++) {
                String h = array.optString(i, "").trim();
                String hp = hostPart(h);
                if (h.isEmpty() || h.length() > 64 || !isAllowedPeerAdvertisedIp(hp) || mine.contains(hp) || GOSSIP_HOSTS.contains(h)) continue;
                GOSSIP_HOSTS.add(h);
                added = true;
                while (GOSSIP_HOSTS.size() > 32) GOSSIP_HOSTS.remove(GOSSIP_HOSTS.iterator().next());
            }
        }
        // new addresses: say hello to them right away instead of waiting for the next tick
        if (added && SCHED != null) SCHED.schedule(OverrideService::probeDirectHostsNow, 300, TimeUnit.MILLISECONDS);
    }

    /**
     * B1A4: find other Prism devices on the same Wi-Fi without Tailscale or a PC. Many routers drop broadcast and
     * multicast between Wi-Fi clients (and a phone with screen off releases its multicast lock), so phones never
     * heard each other's beacon. This knocks on the override TCP port of every address in our own /24 (or smaller)
     * Wi-Fi subnet; only hosts that accept become hello targets, and the hello itself is still encrypted with the
     * passkey, so a stranger on the LAN learns nothing.
     */
    private static final java.util.concurrent.atomic.AtomicBoolean SWEEPING = new java.util.concurrent.atomic.AtomicBoolean(false);
    private static long lastSweepMs = 0L;
    static final long SWEEP_FG_MS = 90_000L, SWEEP_BG_MS = 600_000L;

    static List<String> lanSweepTargets(String address, int prefix) {
        List<String> out = new ArrayList<>();
        if (address == null || !isPrivateLanIpv4(address)) return out;
        String[] p = address.split("\\.");
        if (p.length != 4) return out;
        int a, b, c, d;
        try { a = Integer.parseInt(p[0]); b = Integer.parseInt(p[1]); c = Integer.parseInt(p[2]); d = Integer.parseInt(p[3]); }
        catch (Throwable t) { return out; }
        int pf = Math.max(24, Math.min(30, prefix <= 0 ? 24 : prefix));
        int size = 1 << (32 - pf);
        int base = d & ~(size - 1);
        for (int i = 1; i < size - 1; i++) {
            int h = base + i;
            if (h == d) continue;
            out.add(a + "." + b + "." + c + "." + h);
        }
        return out;
    }

    private static void maybeSweepLan(boolean foreground) {
        long now = System.currentTimeMillis();
        if (now - lastSweepMs < (foreground ? SWEEP_FG_MS : SWEEP_BG_MS)) return;
        if (!SWEEPING.compareAndSet(false, true)) return;
        lastSweepMs = now;
        OVERRIDE_IO.execute(() -> {
            java.util.concurrent.ExecutorService pool = null;
            try {
                Context c = appCtx;
                android.net.Network wifi = c == null ? null : findWifiNetwork(c);
                if (wifi == null) return;
                android.net.ConnectivityManager cm = (android.net.ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
                android.net.LinkProperties lp = cm == null ? null : cm.getLinkProperties(wifi);
                if (lp == null) return;
                List<String> targets = new ArrayList<>();
                for (android.net.LinkAddress la : lp.getLinkAddresses()) {
                    if (!(la.getAddress() instanceof java.net.Inet4Address)) continue;
                    targets.addAll(lanSweepTargets(la.getAddress().getHostAddress(), la.getPrefixLength()));
                }
                if (targets.isEmpty()) return;
                final android.net.Network net = wifi;
                final List<String> found = Collections.synchronizedList(new ArrayList<>());
                pool = Executors.newFixedThreadPool(32, r -> { Thread t = new Thread(r, "prism-ov-sweep"); t.setDaemon(true); return t; });
                final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(targets.size());
                knockOnHosts(targets, pool, net, found, latch);
                try { latch.await(6, TimeUnit.SECONDS); } catch (Throwable ignored) {}
                if (!found.isEmpty() && addGossipHosts(found)) probeDirectHostsNow();
            } catch (Throwable ignored) {
            } finally {
                if (pool != null) pool.shutdownNow();
                SWEEPING.set(false);
            }
        });
    }

    private static boolean addGossipHosts(List<String> found) {
        boolean added = false;
        synchronized (LOCK) {
            for (String h : found) {
                if (GOSSIP_HOSTS.add(h)) added = true;
                while (GOSSIP_HOSTS.size() > 32) GOSSIP_HOSTS.remove(GOSSIP_HOSTS.iterator().next());
            }
        }
        return added;
    }

    private static void knockOnHosts(List<String> targets, java.util.concurrent.ExecutorService pool, android.net.Network net,
            List<String> found, java.util.concurrent.CountDownLatch latch) {
        for (String host : targets) {
            pool.execute(() -> {
                try (Socket s = new Socket()) {
                    try { net.bindSocket(s); } catch (Throwable ignored) {}
                    s.connect(new InetSocketAddress(host, DEFAULT_TCP_PORT), 350);
                    found.add(host);
                } catch (Throwable ignored) {
                } finally { latch.countDown(); }
            });
        }
    }

    /**
     * Addresses to greet, most likely first (B1A6): typed-in hosts, each known device's current addresses, the last
     * hosts that answered, then gossip. Rounds are capped at MAX_PROBE_TARGETS, and gossip (up to 32 addresses)
     * used to come first and push the real devices out.
     */
    private static List<String> collectDirectProbeHosts() {
        List<String> out = new ArrayList<>();
        Context c = appCtx;
        Set<String> own = ownIpv4Set();
        if (c != null) for (String h : parseHostList(getCustomHosts(c))) if (!out.contains(h)) out.add(h);
        synchronized (LOCK) {
            List<Peer> ps = new ArrayList<>(PEERS.values());
            Collections.sort(ps, (a, b) -> Long.compare(b.lastSeenMs, a.lastSeenMs));
            for (int round = 0; round < MAX_PEER_HOSTS; round++) {
                for (Peer p : ps) {
                    if (round < p.hosts.size()) {
                        String h = p.hosts.get(round);
                        if (h != null && !h.isEmpty() && !out.contains(h)) out.add(h);
                    }
                }
            }
        }
        if (c != null) for (String h : parseHostList(MainActivity.prefs(c).getString(PREF_KNOWN_HOSTS, ""))) if (!out.contains(h)) out.add(h);
        synchronized (LOCK) { for (String h : GOSSIP_HOSTS) if (!out.contains(h)) out.add(h); }
        out.removeIf(h -> own.contains(hostPart(h)));
        return out;
    }

    static List<String> localIpv4List() {
        long now = System.currentTimeMillis();
        if (now - cachedIpv4Ms < 12_000L && !cachedIpv4s.isEmpty()) return cachedIpv4s;
        List<String> lan = new ArrayList<>();
        List<String> other = new ArrayList<>();
        try {
            Enumeration<NetworkInterface> nis = NetworkInterface.getNetworkInterfaces();
            while (nis != null && nis.hasMoreElements()) {
                NetworkInterface ni = nis.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                String niName = ni.getName() == null ? "" : ni.getName().toLowerCase(Locale.US);
                boolean isVpnTun = niName.startsWith("tun") || niName.startsWith("wg") || niName.startsWith("ppp") || niName.startsWith("ipsec");
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress ia = addrs.nextElement();
                    if (ia instanceof java.net.Inet4Address && !ia.isLoopbackAddress()) {
                        String ip = ia.getHostAddress();
                        if (ip == null || ip.isEmpty()) continue;
                        if (!isVpnTun && isPrivateLanIpv4(ip)) {
                            if (!lan.contains(ip)) lan.add(ip);
                        } else if (!isVpnTun || ip.startsWith("100.")) {
                            if (!other.contains(ip)) other.add(ip);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
        List<String> out = new ArrayList<>(lan.size() + other.size());
        out.addAll(lan);
        for (String ip : other) if (!out.contains(ip)) out.add(ip);
        cachedIpv4s = Collections.unmodifiableList(out);
        cachedIpv4Ms = now;
        return cachedIpv4s;
    }

    private static volatile Set<String> cachedOwnIps = Collections.emptySet();
    private static volatile long cachedOwnIpsMs;

    /**
     * B1A6: every IPv4 address this phone holds right now, on any interface (VPN and mobile data included). A
     * peer's address list keeps addresses it had before; after the router hands one of them to THIS phone, the
     * sender connected to itself, "received" its own Override (the window showed) and reported success.
     */
    static Set<String> ownIpv4Set() {
        long now = System.currentTimeMillis();
        if (now - cachedOwnIpsMs < 8_000L && !cachedOwnIps.isEmpty()) return cachedOwnIps;
        Set<String> out = new HashSet<>(localIpv4List());
        try {
            Enumeration<NetworkInterface> nis = NetworkInterface.getNetworkInterfaces();
            while (nis != null && nis.hasMoreElements()) {
                NetworkInterface ni = nis.nextElement();
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress ia = addrs.nextElement();
                    if (ia instanceof java.net.Inet4Address) out.add(ia.getHostAddress());
                }
            }
        } catch (Throwable ignored) {}
        cachedOwnIps = Collections.unmodifiableSet(out);
        cachedOwnIpsMs = now;
        return cachedOwnIps;
    }

    /** That address answered as a different device (or as us): it is no longer the peer's. */
    private static void forgetPeerHost(String peerId, String host) {
        if (peerId == null || peerId.isEmpty() || host == null || host.isEmpty()) return;
        synchronized (LOCK) {
            Peer p = PEERS.get(peerId);
            if (p == null) return;
            p.hosts.remove(host);
            if (host.equals(p.host)) p.host = p.hosts.isEmpty() ? "" : p.hosts.get(0);
        }
        saveKnownPeersAsync();
    }

    private static long lastDirectProbeMs = 0L;

    static void probe() {
        if (!running) return;
        OVERRIDE_IO.execute(() -> {
            try {
                byte[] msg;
                List<DerivedKey> keys;
                synchronized (LOCK) { keys = new ArrayList<>(KEYS_BY_TAG.values()); }
                for (DerivedKey dk : keys) {
                    msg = buildProbe(dk).getBytes(StandardCharsets.UTF_8);
                    broadcastUdp(msg);
                }
                sendBeacon();
                probeDirectHostsNow();
                maybeSweepLan(true);
                if (appCtx != null && !KEYS_BY_TAG.isEmpty()) {
                    String firstTag;
                    synchronized (LOCK) { firstTag = primaryBleTagLocked(); }
                    long nowMs = System.currentTimeMillis();
                    if (nowMs - lastWakeBurstMs > 60_000L) {
                        lastWakeBurstMs = nowMs;
                        BleOverride.emitWakeBurst(appCtx, firstTag, deviceId, detectFormFactor(appCtx));
                    }
                    scanBleForPeers(appCtx);
                }
            } catch (Throwable ignored) {}
        });
    }

    private static void probeDirectHostsAsync() {
        long now = System.currentTimeMillis();
        if (now - lastDirectProbeMs < 15_000L) return;
        OVERRIDE_IO.execute(OverrideService::probeDirectHostsNow);
    }

    private static void probeDirectHostsNow() {
        if (!running) return;
        lastDirectProbeMs = System.currentTimeMillis();
        List<String> targets = collectDirectProbeHosts();
        if (targets.isEmpty() || !PROBING.compareAndSet(false, true)) return;
        List<DerivedKey> keys;
        String name, src;
        boolean isPlaying;
        int port;
        synchronized (LOCK) {
            if (!enabled || KEYS_BY_TAG.isEmpty()) { PROBING.set(false); return; }
            keys = new ArrayList<>(KEYS_BY_TAG.values());
            name = deviceName; src = activeSource; isPlaying = activePlaying; port = tcpPort;
        }
        List<String> myIps = localIpv4List();
        final Set<String> ownIps = ownIpv4Set();
        JSONArray ipsArr = new JSONArray();
        for (String ip : myIps) ipsArr.put(ip);
        final String myFf = detectFormFactor(appCtx);
        final JSONArray shareHosts = shareableHosts();
        // B1A6: one round at a time. A round used to be cut off after 2.2 s while its tasks kept running, so with
        // many stale addresses (they pile up over weeks) rounds queued behind each other and a phone that had
        // just come online was only greeted minutes later.
        if (targets.size() > MAX_PROBE_TARGETS) targets = new ArrayList<>(targets.subList(0, MAX_PROBE_TARGETS));
        final java.util.concurrent.atomic.AtomicInteger left = new java.util.concurrent.atomic.AtomicInteger(targets.size());
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(targets.size());
        for (String rawTarget : targets) {
            probeTarget(rawTarget, ownIps, keys, name, myFf, port, src, isPlaying, ipsArr, shareHosts, latch, left);
        }
        try { latch.await(2200, TimeUnit.MILLISECONDS); } catch (Throwable ignored) {}
    }

    private static void probeTarget(String rawTarget, Set<String> ownIps, List<OverrideService.DerivedKey> keys, String name, String myFf,
            int port, String src, boolean isPlaying, JSONArray ipsArr, JSONArray shareHosts, java.util.concurrent.CountDownLatch latch,
            java.util.concurrent.atomic.AtomicInteger left) {
        final String targetStr = rawTarget;
        PROBE_IO.execute(() -> {
            try {
                probeHost(targetStr, ownIps, keys, name, myFf, port, src, isPlaying, ipsArr, shareHosts);
            } finally {
                latch.countDown();
                if (left.decrementAndGet() == 0) PROBING.set(false);
            }
        });
    }

    private static void probeHost(String targetStr, Set<String> ownIps, List<OverrideService.DerivedKey> dks, String name, String myFf,
            int port, String src, boolean isPlaying, JSONArray ipsArr, JSONArray shareHosts) {
        String host = targetStr;
        int tPort = DEFAULT_TCP_PORT;
        int col = targetStr.lastIndexOf(':');
        if (col > 0 && col < targetStr.length() - 1) {
            try {
                tPort = Integer.parseInt(targetStr.substring(col + 1));
                host = targetStr.substring(0, col);
            } catch (Throwable ignored) {}
        }
        if (!ownIps.contains(host) && !host.startsWith("127.")) {
            for (DerivedKey key : dks) {
                boolean connected = false;
                try {
                    JSONObject body = probeBody(name, myFf, port, src, isPlaying, ipsArr, shareHosts);
                    synchronized (LOCK) { appendTrackSummary(body, lastSnapshot); }
                    String env = encryptEnvelope(key, body);
                    try (Socket s = new Socket()) {
                        android.net.Network wifiNet = isPrivateLanIpv4(host) ? findWifiNetwork(appCtx) : null;
                        if (wifiNet != null) { try { wifiNet.bindSocket(s); } catch (Throwable ignored) {} }
                        try {
                            s.connect(new InetSocketAddress(host, tPort), 1200);
                        } catch (Throwable unreachable) {
                            diag("hello " + host + ":" + tPort + " no connection: " + errText(unreachable));
                            break; // nothing listens there: the other keys would only wait again
                        }
                        connected = true;
                        s.setSoTimeout(2000);
                        writeFrame(s.getOutputStream(), env);
                        String rawResp = readFrame(s.getInputStream());
                        JSONObject dec = decryptEnvelope(rawResp, new DerivedKey[1]);
                        diagHello(host, key, rawResp, dec);
                        if (dec != null && !deviceId.isEmpty() && deviceId.equals(dec.optString("deviceId"))) break; // that is us
                        learnFromHello(dec, targetStr, host, tPort, key);
                    }
                } catch (Throwable ignored) {}
                if (!connected) break;
            }
        }
    }

    private static void diagHello(String host, DerivedKey dk, String rawResp, JSONObject dec) {
        diag("hello " + host + " key " + dk.tag.substring(0, Math.min(6, dk.tag.length())) + ": "
                + (rawResp == null ? "no answer (other passkey/account?)" : dec == null ? "answer unreadable (" + whyUnreadable(rawResp) + ")"
                : "ok " + dec.optString("deviceName") + " [" + dec.optString("deviceId").substring(0, Math.min(8, dec.optString("deviceId").length())) + "]"));
    }

    private static JSONObject probeBody(String name, String myFf, int port, String src, boolean isPlaying, JSONArray ipsArr, JSONArray shareHosts) throws org.json.JSONException {
        JSONObject body = new JSONObject()
                .put("cmd", "hello")
                .put("senderId", deviceId)
                .put("senderName", name)
                .put("senderPlatform", localPlatform(appCtx))
                .put("ff", myFf)
                .put("senderPort", port)
                .put("src", src)
                .put("playing", isPlaying)
                .put("ips", ipsArr)
                .put("knownHosts", shareHosts)
                .put("ver", MainActivity.version())
                .put("ts", System.currentTimeMillis())
                .put("nonce", hexNonce(12));
        return body;
    }

    private static void learnFromHello(JSONObject dec, String targetStr, String host, int tPort, OverrideService.DerivedKey key) {
        if (dec != null && dec.optBoolean("ok", false)) {
            learnHosts(dec.optJSONArray("knownHosts"));
            rememberHost(targetStr);
            if (targetStr.indexOf(':') > 0) FORWARDED.put(host, tPort); else FORWARDED.remove(host);
            upsertPeer(
                    dec.optString("deviceId"),
                    dec.optString("deviceName", "Prism"),
                    dec.optString("platform", "windows"),
                    dec.optString("ff", ""),
                    host,
                    dec.optInt("port", tPort),
                    key.tag,
                    dec.optString("src", ""),
                    dec.optBoolean("playing", false),
                    dec.optString("ver", ""),
                    dec.optJSONArray("ips"),
                    dec
            );
        }
    }

    private static void sendBeacon() {
        if (!running || tcpPort <= 0) return;
        try {
            List<DerivedKey> keys;
            String nm, src;
            boolean isPlaying;
            JSONObject snapCopy;
            synchronized (LOCK) {
                if (!enabled || KEYS_BY_TAG.isEmpty()) return;
                keys = new ArrayList<>(KEYS_BY_TAG.values());
                nm = deviceName;
                src = activeSource;
                isPlaying = activePlaying;
                snapCopy = lastSnapshot;
            }
            JSONArray ips = new JSONArray();
            for (String ip : localIpv4List()) ips.put(ip);
            for (DerivedKey key : keys) {
                JSONObject inner = new JSONObject()
                        .put("id", deviceId)
                        .put("name", nm)
                        .put("plat", localPlatform(appCtx))
                        .put("ff", detectFormFactor(appCtx))
                        .put("port", tcpPort)
                        .put("ips", ips)
                        .put("src", src)
                        .put("playing", isPlaying)
                        .put("ver", MainActivity.version());
                appendTrackSummary(inner, snapCopy);
                if (inner.toString().length() > 900) inner.remove("art");
                byte[] bytes = encryptBeacon(key, inner).getBytes(StandardCharsets.UTF_8);
                if (bytes.length <= 1400) broadcastUdp(bytes);
            }
        } catch (Throwable ignored) {}
    }

    private static void broadcastUdp(byte[] bytes) {
        try {
            InetAddress mcast = InetAddress.getByName(MULTICAST_ADDR);
            InetAddress bcast = InetAddress.getByName("255.255.255.255");
            android.net.Network wifiNet = findWifiNetwork(appCtx);
            Enumeration<NetworkInterface> nis = NetworkInterface.getNetworkInterfaces();
            broadcastOnInterfaces(nis, wifiNet, bytes, bcast, mcast);
            List<String> direct = collectDirectProbeHosts();
            // B1A6: the likeliest few (the list is ordered); every stale address used to get a packet per key
            if (direct.size() > 8) direct = direct.subList(0, 8);
            sendToKnownHosts(direct, wifiNet, bytes);
        } catch (Throwable ignored) {}
    }

    private static void broadcastOnInterfaces(Enumeration<NetworkInterface> nis, android.net.Network wifiNet, byte[] bytes,
            InetAddress bcast, InetAddress mcast) throws java.net.SocketException {
        while (nis != null && nis.hasMoreElements()) {
            NetworkInterface ni = nis.nextElement();
            if (!ni.isUp() || ni.isLoopback()) continue;
            for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                InetAddress addr = ia.getAddress();
                if (!(addr instanceof java.net.Inet4Address)) continue;
                // Bind TX socket to physical Wi-Fi network (bypasses external VPN tun0) + interface IP
                try (DatagramSocket tx = new DatagramSocket(new InetSocketAddress(addr, 0))) {
                    tx.setBroadcast(true);
                    if (wifiNet != null && isPrivateLanIpv4(addr.getHostAddress())) {
                        try { wifiNet.bindSocket(tx); } catch (Throwable ignored) {}
                    }
                    InetAddress bc = ia.getBroadcast();
                    if (bc != null) {
                        try { tx.send(new DatagramPacket(bytes, bytes.length, bc, DISCOVERY_PORT)); } catch (Throwable ignored) {}
                    }
                    try { tx.send(new DatagramPacket(bytes, bytes.length, bcast, DISCOVERY_PORT)); } catch (Throwable ignored) {}
                    try { tx.send(new DatagramPacket(bytes, bytes.length, mcast, DISCOVERY_PORT)); } catch (Throwable ignored) {}
                } catch (Throwable ignored) {}
            }
        }
    }

    private static void sendToKnownHosts(List<String> direct, android.net.Network wifiNet, byte[] bytes) {
        if (!direct.isEmpty()) {
            for (String rawH : direct) {
                String host = rawH.contains(":") ? rawH.substring(0, rawH.lastIndexOf(':')) : rawH;
                try (DatagramSocket utx = new DatagramSocket()) {
                    if (wifiNet != null && isPrivateLanIpv4(host)) {
                        try { wifiNet.bindSocket(utx); } catch (Throwable ignored) {}
                    }
                    utx.send(new DatagramPacket(bytes, bytes.length, InetAddress.getByName(host), DISCOVERY_PORT));
                } catch (Throwable ignored) {}
            }
        }
    }

    private static String cleanIpv4(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.startsWith("::ffff:") || s.startsWith("::FFFF:")) s = s.substring(7);
        return s.contains(":") ? "" : s;
    }

    private static void upsertPeer(String peerId, String nm, String plat, String ff, String primaryHost, int pPort,
                                   String matchTag, String src, boolean isPlaying, String ver, JSONArray ipsArr, JSONObject meta) {
        primaryHost = cleanIpv4(primaryHost);
        if (peerId == null || peerId.isEmpty() || peerId.equals(deviceId) || pPort <= 0 || pPort > 65535) return;
        String resolvedName = peerName(nm);
        String tid = meta == null ? "" : meta.optString("tid", "");
        String tTitle = meta == null ? "" : meta.optString("title", "");
        String tArtist = meta == null ? "" : meta.optString("artist", "");
        String reportedArt = OverrideService.sanitizeRemoteArtUrl(meta == null ? "" : meta.optString("art", ""));
        long posMs = meta == null ? 0L : Math.max(0L, meta.optLong("posMs", 0L));
        long durMs = meta == null ? 0L : Math.max(0L, meta.optLong("durMs", 0L));
        boolean streamable = meta != null && meta.optBoolean("st",
                "spotify".equals(src) || "ytm".equals(src) || "tidal".equals(src) || "local".equals(src));

        boolean changed = false;
        boolean persist = false;
        final Set<String> ownIps = ownIpv4Set();
        synchronized (LOCK) {
            Peer existing = PEERS.get(peerId);
            if (existing == null) {
                existing = addPeerLocked(peerId);
                diag("new device " + nm + " (" + plat + ") at " + (primaryHost.isEmpty() ? "bluetooth" : primaryHost));
                changed = true;
                persist = true;
            }
            if (!existing.online || !resolvedName.equals(existing.name) || (!primaryHost.isEmpty() && !primaryHost.equals(existing.host)) || pPort != existing.port) {
                persist = true;
            }
            String effectiveTag = accountTagLocked(existing, matchTag);
            // B1C3: a cover fetched from the device itself (PeerCover) stays for as long as that song does
            String tArt = reportedArt.isEmpty() && !tid.isEmpty() && tid.equals(existing.trackId) && existing.trackArt != null
                    ? existing.trackArt : reportedArt;
            if (!existing.online || !resolvedName.equals(existing.name) || !primaryHost.equals(existing.host) || pPort != existing.port
                    || !effectiveTag.equals(existing.acctTag)
                    || !src.equals(existing.source) || isPlaying != existing.playing
                    || streamable != existing.streamable
                    || !tid.equals(existing.trackId) || !tArt.equals(existing.trackArt)
                    || (ff != null && !ff.isEmpty() && !ff.equals(existing.formFactor))) changed = true;
            persist = updatePeer(existing, resolvedName, plat, ff, primaryHost, pPort, effectiveTag, src, isPlaying, streamable, tid, tTitle, tArtist, tArt, posMs, durMs, ver, persist, ipsArr, ownIps);
        }
        rememberHost(primaryHost);
        if (persist) saveKnownPeersAsync();
        if (changed) notifyPeers();
        if (isPlaying && reportedArt.isEmpty()) fetchPeerCover(peerId);
    }

    private static void fetchPeerCover(String peerId) {
        Peer p;
        synchronized (LOCK) { p = PEERS.get(peerId); }
        if (p == null) return;
        final String tid = p.trackId;
        PeerCover.want(appCtx, p, art -> {
            synchronized (LOCK) {
                if (!tid.equals(p.trackId) || art.equals(p.trackArt)) return;
                p.trackArt = art;
            }
            notifyPeers();
        });
    }

    private static String peerName(String reported) {
        String resolved = DeviceNames.resolve(appCtx, reported, "");
        if (resolved.isEmpty()) return reported == null ? "Prism" : reported;
        return resolved;
    }

    private static Peer addPeerLocked(String pid) {
        Peer peer = new Peer();
        peer.id = pid;
        peer.online = false;   // until updatePeer notes that it turned up
        PEERS.put(pid, peer);
        return peer;
    }

    /** Preserve account-specific (sp:/ytm:) tag over prism:shared so A1B7 & A1C1 peers stay 100% compatible. */
    private static String accountTagLocked(Peer existing, String matchTag) {
        if (isSharedKeyTagLocked(matchTag) && existing.acctTag != null && !existing.acctTag.isEmpty()
                && KEYS_BY_TAG.containsKey(existing.acctTag) && !isSharedKeyTagLocked(existing.acctTag)) {
            return existing.acctTag;
        }
        return matchTag;
    }

    private static boolean updatePeer(OverrideService.Peer existing, String resolvedName, String plat, String ff, String primaryHost,
            int pPort, String effectiveTag, String src, boolean isPlaying, boolean streamable, String tid, String tTitle, String tArtist,
            String tArt, long posMs, long durMs, String ver, boolean persist, JSONArray ipsArr, Set<String> ownIps) {
        if (!existing.online) peerTurnedUp();
        existing.online = true;
        existing.name = resolvedName;
        existing.platform = plat;
        if (ff != null && !ff.isEmpty()) existing.formFactor = ff;
        if (!primaryHost.isEmpty() || existing.host == null) existing.host = primaryHost;
        existing.port = pPort;
        existing.acctTag = effectiveTag;
        existing.source = src;
        existing.playing = isPlaying;
        existing.streamable = streamable;
        existing.trackId = tid;
        existing.trackTitle = tTitle;
        existing.trackArtist = tArtist;
        existing.trackArt = tArt;
        existing.posMs = posMs;
        existing.durMs = durMs;
        existing.version = ver;
        existing.lastSeenMs = System.currentTimeMillis();
        persist = moveHostToFront(primaryHost, existing, persist);
        persist = addReportedHosts(ipsArr, existing, primaryHost, persist);
        existing.hosts.removeAll(ownIps);
        while (existing.hosts.size() > MAX_PEER_HOSTS) { existing.hosts.remove(existing.hosts.size() - 1); persist = true; }
        if (existing.host != null && !existing.host.isEmpty() && !existing.hosts.contains(existing.host))
            existing.host = existing.hosts.isEmpty() ? "" : existing.hosts.get(0);
        return persist;
    }

    private static boolean moveHostToFront(String primaryHost, OverrideService.Peer existing, boolean persist) {
        if (primaryHost != null && !primaryHost.isEmpty()) {
            if (!existing.hosts.contains(primaryHost)) {
                existing.hosts.add(0, primaryHost);
                persist = true;
            } else if (!primaryHost.equals(existing.hosts.get(0))) {
                existing.hosts.remove(primaryHost);
                existing.hosts.add(0, primaryHost);
            }
        }
        return persist;
    }

    private static boolean addReportedHosts(JSONArray ipsArr, OverrideService.Peer existing, String primaryHost, boolean persist) {
        if (ipsArr != null) {
            // B1A6: the addresses the peer holds NOW come right after the one it spoke from; older ones go to
            // the back and fall off past MAX_PEER_HOSTS (the list used to grow for weeks)
            int at = existing.hosts.isEmpty() ? 0 : 1;
            for (int i = 0; i < ipsArr.length(); i++) {
                String ip = cleanIpv4(ipsArr.optString(i));
                if (!isAllowedPeerAdvertisedIp(ip) || ip.equals(primaryHost)) continue;
                int was = existing.hosts.indexOf(ip);
                if (was == at) { at++; continue; }
                if (was >= 0) existing.hosts.remove(was);
                else persist = true;
                existing.hosts.add(Math.min(at, existing.hosts.size()), ip);
                at++;
            }
        }
        return persist;
    }

    private static void udpListenLoop() {
        byte[] buf = new byte[2048];
        while (running && udpSocket != null) {
            try {
                readDatagram(buf);
            } catch (Throwable ignored) {
                if (!running) break;
            }
        }
    }

    private static void readDatagram(byte[] buf) throws Exception {
        DatagramPacket pkt = new DatagramPacket(buf, buf.length);
        udpSocket.receive(pkt);
        String s = new String(pkt.getData(), 0, pkt.getLength(), StandardCharsets.UTF_8);
        JSONObject msg = new JSONObject(s);
        String t = msg.optString("t");
        if ("p".equals(t)) {
            answerProbe(msg);
            return;
        }
        if (!"b".equals(t)) return;
        Map<String, DerivedKey> km2;
        synchronized (LOCK) { if (!enabled) return; km2 = new HashMap<>(KEYS_BY_TAG); }
        DerivedKey[] used = new DerivedKey[1];
        JSONObject inner = decryptBeacon(s, km2, used);
        if (inner == null || used[0] == null) return;
        String peerId = inner.optString("id");
        if (peerId.isEmpty() || peerId.equals(deviceId)) return;
        int pPort = inner.optInt("port", 0);
        if (pPort <= 0 || pPort > 65535) return;
        String matchTag = used[0].tag;
        upsertPeer(
                peerId,
                inner.optString("name", "Prism"),
                inner.optString("plat", "windows"),
                inner.optString("ff", ""),
                pkt.getAddress().getHostAddress(),
                pPort,
                matchTag,
                inner.optString("src", ""),
                inner.optBoolean("playing", false),
                inner.optString("ver", ""),
                inner.optJSONArray("ips"),
                inner
        );
    }

    private static void answerProbe(JSONObject msg) throws Exception {
        Map<String, DerivedKey> km;
        synchronized (LOCK) { if (!enabled) return; km = new HashMap<>(KEYS_BY_TAG); }
        long nowMs = System.currentTimeMillis();
        if (verifyProbe(msg, km) && nowMs - lastProbeReplyMs > 1500L) {
            lastProbeReplyMs = nowMs;
            OVERRIDE_IO.execute(OverrideService::sendBeacon);
        }
    }

    private static void tcpAcceptLoop() {
        while (running && tcpServer != null) {
            try {
                Socket s = tcpServer.accept();
                INBOUND_IO.execute(() -> handleTcpClient(s));
            } catch (Throwable ignored) {
                if (!running) break;
            }
        }
    }

    static String readFrame(InputStream in) throws Exception {
        DataInputStream dis = new DataInputStream(in);
        int len = dis.readInt();
        if (len <= 0 || len > MAX_FRAME_BYTES) return null;
        byte[] b = new byte[len];
        dis.readFully(b);
        return new String(b, StandardCharsets.UTF_8);
    }

    static void writeFrame(OutputStream out, String text) throws Exception {
        byte[] b = (text == null ? "{}" : text).getBytes(StandardCharsets.UTF_8);
        DataOutputStream dos = new DataOutputStream(out);
        dos.write(ByteBuffer.allocate(4).putInt(b.length).array());
        dos.write(b);
        dos.flush();
    }

    private static void handleTcpClient(Socket client) {
        try (Socket s = client) {
            s.setSoTimeout(6000);
            String from = s.getInetAddress().getHostAddress();
            String raw = readFrame(s.getInputStream());
            if (raw == null) { diag("in " + from + ": empty frame"); return; }
            String respEnv = handleExternalEnvelope(raw, from);
            if (respEnv != null) writeFrame(s.getOutputStream(), respEnv);
            if (respEnv != null && respEnv.length() > 60_000) {
                // a tunnel may drop what is still on its way when this side closes first
                s.setSoTimeout(3000);
                try { s.getInputStream().read(); } catch (java.io.IOException clientGone) { /* done either way */ }
            }
        } catch (Throwable t) {
            diag("in error: " + errText(t));
        }
    }

    /** Decrypts and dispatches an incoming encrypted envelope from either TCP LAN/VPN or BLE GATT. */
    static String handleExternalEnvelope(String raw, String remoteAddr) {
        try {
            boolean isEn;
            synchronized (LOCK) { isEn = enabled; }
            if (!isEn || raw == null) return null;
            DerivedKey[] used = new DerivedKey[1];
            JSONObject msg = decryptEnvelope(raw, used);
            if (msg == null || used[0] == null) {
                diag("in " + remoteAddr + ": cannot open (" + whyUnreadable(raw) + ")");
                return null;
            }

            String cmd = msg.optString("cmd");
            diag("in " + remoteAddr + ": " + cmd + " from " + msg.optString("senderName", "?") + " (" + msg.optString("ver", "") + ")");
            // B1A6: an envelope addressed to another device (it reached us through that device's old address), or
            // one we sent ourselves: do nothing, and say who we are so the sender tries its next address
            String to = msg.optString("to", "");
            if ((!deviceId.isEmpty() && deviceId.equals(msg.optString("senderId", ""))) || (!to.isEmpty() && !to.equals(deviceId))) {
                return encryptEnvelope(used[0], new JSONObject()
                        .put("ok", false).put("error", "wrong_device")
                        .put("ts", System.currentTimeMillis()).put("nonce", hexNonce(12))
                        .put("deviceId", deviceId).put("deviceName", deviceName));
            }
            JSONObject resp = okAnswer();
            Listener l;
            synchronized (LOCK) { l = listener; }

            String safeHost = cleanIpv4(remoteAddr);
            msg.put("rxMs", System.currentTimeMillis());
            if (!runCommand(cmd, msg, safeHost, used, resp, l)) return null;
            return encryptEnvelope(used[0], resp);
        } catch (Throwable t) {
            diag("in " + remoteAddr + ": no answer: " + errText(t));
            return null;
        }
    }

    private static JSONObject okAnswer() throws Exception {
        return new JSONObject()
                .put("ok", true)
                .put("ts", System.currentTimeMillis())
                .put("nonce", hexNonce(12))
                .put("deviceName", deviceName)
                .put("deviceId", deviceId)
                .put("platform", localPlatform(appCtx));
    }

    /** Carries out one verified command and fills the answer; false = do not answer. */
    private static boolean runCommand(String cmd, JSONObject msg, String safeHost, DerivedKey[] used, JSONObject resp, Listener l) throws Exception {
        if ("override".equals(cmd)) {
            return receiveOverride(msg, safeHost, used[0], l);
        } else if ("local_open".equals(cmd)) {
            copyInto(resp, LocalShare.handleLocalOpen(appCtx, msg));
        } else if ("local_chunk".equals(cmd)) {
            copyInto(resp, LocalShare.handleLocalChunk(appCtx, msg));
        } else if ("local_art".equals(cmd)) {
            copyInto(resp, LocalShare.handleLocalArt(appCtx, msg));
        } else if (PeerCover.CMD.equals(cmd)) {
            copyInto(resp, LocalShare.handleNowArt(appCtx, msg));
        } else if ("pull_override".equals(cmd)) {
            handleOverrideCommand(msg, safeHost, used, resp, l);
        } else if ("hello".equals(cmd)) {
            answerHello(msg, safeHost, used, resp);
        } else if ("control".equals(cmd)) {
            receiveControl(msg, used[0], resp, l);
        } else {
            resp.put("ok", false).put("error", "Unknown command");
        }
        return true;
    }

    private static boolean receiveOverride(JSONObject msg, String safeHost, DerivedKey used, Listener l) throws Exception {
        String src = msg.optString("source");
        if (!"spotify".equals(src) && !"ytm".equals(src) && !"tidal".equals(src) && !"local".equals(src)) return false;
        // Spotify and TIDAL have no player on a watch: the sender keeps its song
        if (("spotify".equals(src) || "tidal".equals(src)) && FormFactor.isWatch(appCtx)) return false;
        msg.put("senderHost", safeHost);
        msg.put("acctTag", used.tag);
        if (MainActivity.isForeground && l != null) {
            Spotify.MAIN.post(() -> l.onIncomingOverride(msg));
        } else {
            synchronized (LOCK) { pendingIncomingOverride = msg; }
            if (appCtx != null) {
                Spotify.MAIN.post(() -> Player.handleIncomingOverrideBackground(appCtx, msg));
                if (bgOpenEnabled(appCtx)) launchAppForIncomingOverride(appCtx, msg);
            }
        }
        return true;
    }

    private static void answerHello(JSONObject msg, String safeHost, DerivedKey[] used, JSONObject resp) throws Exception {
        JSONArray myIps = new JSONArray();
        for (String ip : localIpv4List()) myIps.put(ip);
        resp.put("port", tcpPort).put("ips", myIps)
                .put("ff", detectFormFactor(appCtx))
                .put("src", activeSource).put("playing", activePlaying)
                .put("ver", MainActivity.version())
                .put("knownHosts", shareableHosts());
        learnHosts(msg.optJSONArray("knownHosts"));
        synchronized (LOCK) { appendTrackSummary(resp, lastSnapshot); }
        rememberSender(safeHost, msg, used);
    }

    private static void receiveControl(JSONObject msg, DerivedKey used, JSONObject resp, Listener l) throws Exception {
        String act = msg.optString("action");
        if ("reclaim".equals(act)) {
            JSONObject snap = liveSnapshot();
            if (snap != null) copyInto(resp, snap);
        }
        msg.put("acctTag", used.tag);
        if (l != null) Spotify.MAIN.post(() -> l.onRemoteControl(msg));
        else if (appCtx != null) Spotify.MAIN.post(() -> Player.handleRemoteControlBackground(appCtx, msg));
    }

    private static void handleOverrideCommand(JSONObject msg, String safeHost, OverrideService.DerivedKey[] used, JSONObject resp,
            OverrideService.Listener l) throws Exception {
        msg.put("senderHost", safeHost);
        msg.put("acctTag", used[0].tag);
        // "inline": the puller takes the song from this very reply, so nothing has to connect back to it
        boolean inline = msg.optBoolean("inline", false);
        if (inline) {
            JSONObject snap = liveSnapshot();
            if (snap != null) {
                copyInto(resp, snap);
                final String puller = msg.optString("senderName", "Prism");
                Spotify.MAIN.post(() -> Player.onPulledAway(puller));
            } else {
                resp.put("ok", false).put("error", "Nothing playing");
            }
        }
        if (!safeHost.isEmpty()) {
            upsertPeer(
                    msg.optString("senderId"),
                    msg.optString("senderName", "Prism"),
                    msg.optString("senderPlatform", "windows"),
                    msg.optString("ff", ""),
                    safeHost,
                    msg.optInt("senderPort", DEFAULT_TCP_PORT),
                    used[0].tag,
                    msg.optString("src", ""),
                    false,
                    msg.optString("ver", ""),
                    msg.optJSONArray("ips"),
                    msg
            );
        }
        if (!inline) {
            if (l != null) Spotify.MAIN.post(() -> l.onPullRequest(msg));
            else if (appCtx != null) Spotify.MAIN.post(() -> Player.handlePullRequest(appCtx, msg));
        }
    }

    private static void rememberSender(String safeHost, JSONObject msg, OverrideService.DerivedKey[] used) {
        if (!safeHost.isEmpty()) {
            upsertPeer(
                    msg.optString("senderId"),
                    msg.optString("senderName", "Prism"),
                    msg.optString("senderPlatform", "windows"),
                    msg.optString("ff", ""),
                    safeHost,
                    msg.optInt("senderPort", DEFAULT_TCP_PORT),
                    used[0].tag,
                    msg.optString("src", ""),
                    msg.optBoolean("playing", false),
                    msg.optString("ver", ""),
                    msg.optJSONArray("ips"),
                    msg
            );
        }
    }

    private static void copyInto(JSONObject dst, JSONObject src) throws Exception {
        Iterator<String> keys = src.keys();
        while (keys.hasNext()) {
            String k = keys.next();
            dst.put(k, src.opt(k));
        }
    }

    /** The song as it is right now (position included), read on the main thread; the cached snapshot as a fallback. */
    private static JSONObject liveSnapshot() {
        final JSONObject[] out = new JSONObject[1];
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            out[0] = Player.currentOverrideSnapshot();
        } else {
            final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
            Spotify.MAIN.post(() -> {
                try { out[0] = Player.currentOverrideSnapshot(); } finally { done.countDown(); }
            });
            try { done.await(900, TimeUnit.MILLISECONDS); } catch (Throwable ignored) {}
        }
        if (out[0] != null) return out[0];
        synchronized (LOCK) {
            if (lastSnapshot == null || lastSnapshot.optJSONObject("track") == null) return null;
            try { return new JSONObject(lastSnapshot.toString()); } catch (Throwable t) { return null; }
        }
    }

    private static final class Link {
        final Socket socket;
        final String host;
        Link(Socket socket, String host) { this.socket = socket; this.host = host; }
    }

    /**
     * Connects to every candidate address at once (the first one gets a short head start) and returns the first
     * that answers, so stale or unreachable addresses no longer add seconds each.
     */
    private static Link race(List<InetSocketAddress> candidates) {
        final java.util.concurrent.LinkedBlockingQueue<Object> results = new java.util.concurrent.LinkedBlockingQueue<>();
        final java.util.concurrent.atomic.AtomicBoolean decided = new java.util.concurrent.atomic.AtomicBoolean();
        final android.net.Network wifiNet = findWifiNetwork(appCtx);
        for (int i = 0; i < candidates.size(); i++) {
            final InetSocketAddress at = candidates.get(i);
            final long delay = i == 0 ? 0L : 220L;
            CONNECT_IO.execute(() -> {
                Socket s = new Socket();
                try {
                    if (delay > 0) Thread.sleep(delay);
                    if (decided.get()) throw new IllegalStateException();
                    if (wifiNet != null && isPrivateLanIpv4(at.getHostString())) {
                        try { wifiNet.bindSocket(s); } catch (Throwable ignored) {}
                    }
                    s.connect(new InetSocketAddress(at.getHostString(), at.getPort()), 2600);
                    if (decided.compareAndSet(false, true)) {
                        results.add(new Link(s, at.getHostString()));
                        return;
                    }
                } catch (Throwable ignored) {}
                try { s.close(); } catch (Throwable ignored) {}
                results.add(Boolean.FALSE);
            });
        }
        try {
            for (int i = 0; i < candidates.size(); i++) {
                Object r = results.poll(3200, TimeUnit.MILLISECONDS);
                if (r == null) break;
                if (r instanceof Link) return (Link) r;
            }
        } catch (InterruptedException ignored) {}
        decided.set(true);
        return null;
    }

    interface SendCb {
        void done(boolean ok, JSONObject resp, String err);
    }

    /** Synchronous encrypted TCP request/reply for high-throughput Local Music Share chunks & art. */
    static JSONObject sendPayloadBlocking(String peerId, String host, int port, String acctTag, JSONObject payload, int timeoutMs) throws Exception {
        DerivedKey key = sendKey(acctTag, host);
        JSONObject body = stampedBody(payload);
        // another device may now hold one of its old addresses: it refuses, and the next address is tried
        if (peerId != null && !peerId.isEmpty()) body.put("to", peerId);

        String env = encryptEnvelope(key, body);
        List<String> tryHosts = new ArrayList<>();
        if (host != null && !host.isEmpty()) tryHosts.add(host);
        synchronized (LOCK) {
            for (Peer p : PEERS.values()) {
                // by id too: the song outlives the address it came from (new Wi-Fi, a tunnel)
                if (p.id.equals(peerId) || host != null && (host.equals(p.host) || p.hosts.contains(host))) {
                    addHosts(p, tryHosts);
                }
            }
        }
        tryHosts.removeAll(ownIpv4Set());
        int[] portsToTry = (port == DEFAULT_TCP_PORT) ? new int[]{port} : new int[]{port, DEFAULT_TCP_PORT};
        List<InetSocketAddress> candidates = new ArrayList<>();
        addCandidates(portsToTry, tryHosts, candidates);
        Throwable lastErr = null;
        while (!candidates.isEmpty()) {
            Link link = race(candidates);
            if (link == null) break;
            try (Socket s = link.socket) {
                s.setSoTimeout(Math.max(2000, timeoutMs));
                writeFrame(s.getOutputStream(), env);
                String rawResp = readFrame(s.getInputStream());
                JSONObject dec = decryptEnvelope(rawResp, new DerivedKey[1]);
                if (dec != null && !isFromOtherDevice(dec, peerId)) {
                    try { dec.put("_resolvedHost", link.host); } catch (Throwable ignored) {}
                    return dec;
                }
                lastErr = new IllegalStateException(dec == null ? "Verify failed" : "Wrong device at " + link.host);
                diag("share: " + link.host + " " + lastErr.getMessage());
            } catch (Throwable err) {
                lastErr = err;
            }
            final String bad = link.host;
            candidates.removeIf(a -> a.getHostString().equals(bad));
        }
        throw lastErr != null ? (lastErr instanceof Exception ? (Exception) lastErr : new Exception(lastErr)) : new IllegalStateException("Unreachable");
    }

    private static boolean isFromOtherDevice(JSONObject answer, String targetId) {
        String answeredBy = answer.optString("deviceId", "");
        return (!answeredBy.isEmpty() && deviceId.equals(answeredBy)) || "wrong_device".equals(answer.optString("error"))
                || (targetId != null && !targetId.isEmpty() && !answeredBy.isEmpty() && !answeredBy.equals(targetId));
    }

    private static DerivedKey sendKey(String acctTag, String host) {
        synchronized (LOCK) {
            if (!enabled) throw new IllegalStateException("Override disabled");
            DerivedKey dk = pickKeyLocked(acctTag, host);
            if (dk == null) throw new IllegalStateException("Key mismatch");
            return dk;
        }
    }

    private static JSONObject stampedBody(JSONObject payload) throws Exception {
        JSONObject body = new JSONObject(payload.toString());
        body.put("v", 1);
        body.put("ts", System.currentTimeMillis());
        body.put("nonce", hexNonce(12));
        body.put("senderId", deviceId);
        body.put("senderName", deviceName);
        body.put("senderPlatform", localPlatform(appCtx));
        if (tcpPort > 0) body.put("senderPort", tcpPort);
        return body;
    }

    private static void addHosts(Peer p, List<String> tryHosts) {
        for (String h : p.hosts) if (h != null && !h.isEmpty() && !tryHosts.contains(h)) tryHosts.add(h);
    }

    /** Addresses the user entered with a port of their own (a forwarded one): what a device behind it announces does not apply. */
    private static final Map<String, Integer> FORWARDED = new java.util.concurrent.ConcurrentHashMap<>();

    private static void addCandidates(int[] portsToTry, List<String> tryHosts, List<InetSocketAddress> candidates) {
        for (String h : tryHosts) {
            Integer own = FORWARDED.get(h);
            if (own != null) candidates.add(InetSocketAddress.createUnresolved(h, own));
        }
        for (int tp : portsToTry) {
            for (String h : tryHosts) {
                if (FORWARDED.containsKey(h)) continue;
                if (tp > 0 && tp <= 65535) candidates.add(InetSocketAddress.createUnresolved(h, tp));
            }
        }
    }

    static void sendPayload(String targetPeerId, String host, int port, String acctTag, JSONObject payload, SendCb cb) {
        SEND_IO.execute(() -> {
            try {
                deliver(targetPeerId, acctTag, host, payload, port, cb);
            } catch (Throwable t) {
                diag("send failed: " + errText(t));
                String msg = t.getMessage() == null ? "Failed" : t.getMessage();
                if (cb != null) Spotify.MAIN.post(() -> cb.done(false, null, msg));
            }
        });
    }

    private static void deliver(String targetPeerId, String acctTag, String host, JSONObject payload, int port, OverrideService.SendCb cb) throws Throwable {
        DerivedKey key = sendKey(acctTag, host);
        JSONObject body = stampedBody(payload);
        Route route = routeTo(targetPeerId, acctTag, host);
        String targetId = route.targetId;
        // B1A6: name the device this is for; another device that now holds one of its old addresses refuses it
        if (targetId != null && !targetId.isEmpty()) body.put("to", targetId);
        Delivery delivery = new Delivery(targetId, key, body, cb);
        int[] portsToTry = (port == DEFAULT_TCP_PORT) ? new int[]{port} : new int[]{port, DEFAULT_TCP_PORT};
        List<InetSocketAddress> candidates = new ArrayList<>();
        addCandidates(portsToTry, route.hosts, candidates);
        delivery.findSharedKey();
        diag("send " + payload.optString("cmd") + " to " + (targetId == null ? "?" : targetId.substring(0, Math.min(8, targetId.length())))
                + " via " + route.hosts + (route.bleAddress.isEmpty() ? "" : " +ble"));
        if (delivery.run(candidates)) return;
        // Cross-network / killed-peer fallback: emit BLE wake burst and try direct BLE GATT send
        if (wakeByBle(acctTag, route.bleAddress, delivery.env, cb)) return;
        throw delivery.lastErr != null ? delivery.lastErr : new IllegalStateException("Unreachable");
    }

    /** Where a message goes: the device it is for, its network addresses and its Bluetooth address. */
    private static final class Route {
        String targetId;
        String bleAddress = "";
        final List<String> hosts = new ArrayList<>();
        Route(String targetId) { this.targetId = targetId; }
    }

    private static Route routeTo(String targetPeerId, String acctTag, String host) {
        Route route = new Route(targetPeerId);
        List<String> tryHosts = route.hosts;
        if (host != null && !host.isEmpty()) tryHosts.add(host);
        synchronized (LOCK) {
            if (targetPeerId != null && !targetPeerId.isEmpty()) {
                Peer exact = PEERS.get(targetPeerId);
                if (exact != null) {
                    addHosts(exact, tryHosts);
                    if (exact.bleAddress != null && !exact.bleAddress.isEmpty()) route.bleAddress = exact.bleAddress;
                }
            } else if (host == null || host.isEmpty()) {
                Peer best = null;
                for (Peer p : PEERS.values()) {
                    if (p.bleAddress == null || p.bleAddress.isEmpty()) continue;
                    if (acctTag != null && !acctTag.isEmpty() && !acctTag.equals(p.acctTag)) continue;
                    if (best == null || p.lastBleMs > best.lastBleMs) best = p;
                }
                if (best != null) {
                    route.bleAddress = best.bleAddress;
                    route.targetId = best.id;
                    addHosts(best, tryHosts);
                }
            } else {
                for (Peer p : PEERS.values()) {
                    if (host != null && (host.equals(p.host) || p.hosts.contains(host))) {
                        addHosts(p, tryHosts);
                        if (p.bleAddress != null && !p.bleAddress.isEmpty()) route.bleAddress = p.bleAddress;
                    }
                }
            }
        }
        tryHosts.removeAll(ownIpv4Set());
        return route;
    }

    /** Sends one message over TCP, address by address, switching once to the shared key when the first key is refused. */
    private static final class Delivery {
        final String targetId;
        final JSONObject body;
        final SendCb cb;
        DerivedKey key, shared;
        String env;
        boolean sharedTried;
        Throwable lastErr;
        private boolean answered, retryShared;

        Delivery(String targetId, DerivedKey key, JSONObject body, SendCb cb) throws Exception {
            this.targetId = targetId;
            this.key = key;
            this.body = body;
            this.cb = cb;
            env = encryptEnvelope(key, body);
        }

        void findSharedKey() {
            synchronized (LOCK) { shared = sharedKeyLocked(); }
            sharedTried = shared == null || shared == key;
        }

        /** True when a device answered (the callback has its answer). */
        boolean run(List<InetSocketAddress> candidates) throws Throwable {
            while (!candidates.isEmpty()) {
                Link link = race(candidates);
                if (link == null) { diag("send: no address accepted a connection"); break; }
                diag("send: connected " + link.host);
                attempt(link);
                if (answered) return true;
                if (retryShared) {
                    switchToSharedKey();
                    candidates.add(0, InetSocketAddress.createUnresolved(link.host, link.socket.getPort()));
                    continue;
                }
                diag("send: " + link.host + " failed: " + errText(lastErr));
                final String bad = link.host;
                candidates.removeIf(a -> a.getHostString().equals(bad));
            }
            return false;
        }

        private void attempt(Link link) throws Throwable {
            boolean delivered = false;
            retryShared = false;
            try (Socket s = link.socket) {
                s.setSoTimeout(8000);
                writeFrame(s.getOutputStream(), env);
                delivered = true;
                String rawResp = readFrame(s.getInputStream());
                JSONObject dec = decryptEnvelope(rawResp, new DerivedKey[1]);
                if (fromWrongDevice(dec)) {
                    forgetPeerHost(targetId, link.host);
                    lastErr = new IllegalStateException("Wrong device at " + link.host);
                } else if (dec != null) {
                    report(dec, link.host);
                    answered = true;
                } else {
                    lastErr = new IllegalStateException("Verify failed");
                    retryShared = !sharedTried;
                }
                delivered = false; // something else listens there: try the remaining addresses
            } catch (java.net.SocketTimeoutException slow) {
                // the command may well have arrived: sending it again would only be rejected as a replay
                if (delivered) throw slow;
                lastErr = slow;
            } catch (Throwable connErr) {
                lastErr = connErr;
                // the peer closed without answering: it most likely does not hold the key we used
                retryShared = delivered && !sharedTried;
            }
        }

        private boolean fromWrongDevice(JSONObject dec) {
            return dec != null && isFromOtherDevice(dec, targetId);
        }

        private void report(JSONObject dec, String host) {
            try { dec.put("_resolvedHost", host); } catch (Throwable ignored) {}
            boolean ok = dec.optBoolean("ok", false);
            String err = ok ? null : dec.optString("error", "Failed");
            if (ok) rememberHost(host);
            diag("send: " + host + " answered " + (ok ? "ok" : err));
            if (cb != null) Spotify.MAIN.post(() -> cb.done(ok, dec, err));
        }

        private void switchToSharedKey() throws Exception {
            sharedTried = true;
            key = shared;
            body.put("nonce", hexNonce(12));
            body.put("ts", System.currentTimeMillis());
            env = encryptEnvelope(key, body);
        }
    }

    private static boolean wakeByBle(String acctTag, String peerBleAddr, String env, OverrideService.SendCb cb) throws Exception {
        if (appCtx != null) {
            BleOverride.emitWakeBurst(appCtx, acctTag, deviceId, detectFormFactor(appCtx));
            if (!peerBleAddr.isEmpty()) {
                String bleRespRaw = BleOverride.sendGattEnvelopeBlocking(appCtx, peerBleAddr, env);
                if (bleRespRaw != null) {
                    JSONObject bleDec = decryptEnvelope(bleRespRaw, new DerivedKey[1]);
                    if (bleDec != null && bleDec.optBoolean("ok", false)) {
                        if (cb != null) Spotify.MAIN.post(() -> cb.done(true, bleDec, null));
                        return true;
                    }
                }
            }
        }
        return false;
    }

    static void requestPullOverride(Peer target, SendCb cb) {
        if (target == null) {
            if (cb != null) cb.done(false, null, "No target");
            return;
        }
        try {
            JSONArray myIps = new JSONArray();
            for (String ip : localIpv4List()) myIps.put(ip);
            JSONObject payload = new JSONObject()
                    .put("cmd", "pull_override")
                    .put("inline", true)
                    .put("ff", detectFormFactor(appCtx))
                    .put("ips", myIps)
                    .put("ver", MainActivity.version());
            sendPayload(target.id, target.host, target.port, target.acctTag, payload, cb);
        } catch (Throwable t) {
            if (cb != null) cb.done(false, null, t.getMessage());
        }
    }

    private static void launchAppForIncomingOverride(Context c, JSONObject msg) {
        if (c == null || msg == null || "robolectric".equals(Build.FINGERPRINT)) return;
        try {
            String token = hexNonce(16);
            synchronized (OverrideService.class) {
                pendingIncomingOverride = msg;
                pendingLaunchToken = token;
            }
            Intent launch = new Intent(c, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                    .putExtra("override_incoming_anim", true)
                    .putExtra("override_launch_token", token);
            c.startActivity(launch);
        } catch (Throwable ignored) {}
    }
}
