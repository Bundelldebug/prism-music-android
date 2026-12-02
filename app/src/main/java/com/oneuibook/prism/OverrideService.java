package com.oneuibook.prism;

import android.content.Context;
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
    static final int DISCOVERY_PORT = 48392;
    private static final String MULTICAST_ADDR = "239.255.77.83";
    private static final int MAX_FRAME_BYTES = 262_144;
    private static final long MAX_SKEW_MS = 30_000L;

    static final class DerivedKey {
        final String rawKey;
        final String tag;
        final byte[] encKey;
        final byte[] macKey;

        DerivedKey(String rawKey, String tag, byte[] encKey, byte[] macKey) {
            this.rawKey = rawKey;
            this.tag = tag;
            this.encKey = encKey;
            this.macKey = macKey;
        }
    }

    static final class Peer {
        String id, name, platform, host, acctTag, source, version;
        int port;
        boolean playing;
        long lastSeenMs;
    }

    interface Listener {
        void onPeersChanged(List<Peer> peers);
        void onIncomingOverride(JSONObject msg);
        void onRemoteControl(JSONObject msg);
    }

    private static final Object LOCK = new Object();
    private static final Map<String, DerivedKey> KEYS_BY_TAG = new HashMap<>();
    private static final Map<String, Peer> PEERS = new HashMap<>();
    private static final Deque<String> NONCE_QUEUE = new ArrayDeque<>();
    private static final Set<String> NONCE_SET = new HashSet<>();
    private static final SecureRandom RNG = new SecureRandom();

    private static Context appCtx;
    private static Listener listener;
    private static boolean enabled;
    private static String deviceId = "";
    private static String deviceName = Build.MODEL == null || Build.MODEL.isEmpty() ? "Prism Android" : Build.MODEL;
    private static String activeSource = "";
    private static boolean activePlaying;
    private static JSONObject lastSnapshot = new JSONObject();

    private static volatile boolean running;
    private static ServerSocket tcpServer;
    private static int tcpPort;
    private static MulticastSocket udpSocket;
    private static WifiManager.MulticastLock multicastLock;
    private static ScheduledExecutorService scheduler;

    static boolean enabled(Context c) {
        if (c == null) return false;
        return MainActivity.prefs(c).getBoolean(PREF_ENABLED, true);
    }

    static void setListener(Listener l) {
        synchronized (LOCK) { listener = l; }
    }

    static void resetReplayForTest() {
        synchronized (LOCK) {
            NONCE_QUEUE.clear();
            NONCE_SET.clear();
        }
    }

    static DerivedKey deriveKey(String rawKey) {
        String k = rawKey == null ? "" : rawKey.trim();
        if (k.isEmpty()) return null;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] tHash = md.digest(("prism-override-tag-v1|" + k).getBytes(StandardCharsets.UTF_8));
            StringBuilder tag = new StringBuilder(16);
            for (int i = 0; i < 8; i++) tag.append(String.format(Locale.US, "%02x", tHash[i] & 0xff));
            byte[] enc = md.digest(("prism-override-enc-v1|" + k).getBytes(StandardCharsets.UTF_8));
            byte[] mac = md.digest(("prism-override-mac-v1|" + k).getBytes(StandardCharsets.UTF_8));
            return new DerivedKey(k, tag.toString(), enc, mac);
        } catch (Throwable ignored) {
            return null;
        }
    }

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
        if (nonce == null || nonce.length() < 8) return false;
        if (Math.abs(System.currentTimeMillis() - ts) > MAX_SKEW_MS) return false;
        synchronized (LOCK) {
            if (NONCE_SET.contains(nonce)) return false;
            NONCE_SET.add(nonce);
            NONCE_QUEUE.addLast(nonce);
            while (NONCE_QUEUE.size() > 128) {
                String old = NONCE_QUEUE.removeFirst();
                NONCE_SET.remove(old);
            }
            return true;
        }
    }

    static String encryptEnvelope(DerivedKey dk, JSONObject payload) throws Exception {
        byte[] plain = payload.toString().getBytes(StandardCharsets.UTF_8);
        byte[] iv = new byte[16];
        RNG.nextBytes(iv);
        Cipher c = Cipher.getInstance("AES/CBC/PKCS5Padding");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(dk.encKey, "AES"), new IvParameterSpec(iv));
        byte[] ct = c.doFinal(plain);

        String ivB64 = android.util.Base64.encodeToString(iv, android.util.Base64.NO_WRAP);
        String ctB64 = android.util.Base64.encodeToString(ct, android.util.Base64.NO_WRAP);
        Mac hmac = Mac.getInstance("HmacSHA256");
        hmac.init(new SecretKeySpec(dk.macKey, "HmacSHA256"));
        byte[] mac = hmac.doFinal((dk.tag + "|" + ivB64 + "|" + ctB64).getBytes(StandardCharsets.UTF_8));
        String macB64 = android.util.Base64.encodeToString(mac, android.util.Base64.NO_WRAP);

        return new JSONObject()
                .put("tag", dk.tag)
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

        DerivedKey dk = keyMap.get(tag);
        if (dk == null) return null;

        Mac hmac = Mac.getInstance("HmacSHA256");
        hmac.init(new SecretKeySpec(dk.macKey, "HmacSHA256"));
        byte[] expected = hmac.doFinal((tag + "|" + ivB64 + "|" + ctB64).getBytes(StandardCharsets.UTF_8));
        byte[] got = android.util.Base64.decode(macB64, android.util.Base64.DEFAULT);
        if (!MessageDigest.isEqual(expected, got)) return null;

        byte[] iv = android.util.Base64.decode(ivB64, android.util.Base64.DEFAULT);
        byte[] ct = android.util.Base64.decode(ctB64, android.util.Base64.DEFAULT);
        Cipher c = Cipher.getInstance("AES/CBC/PKCS5Padding");
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(dk.encKey, "AES"), new IvParameterSpec(iv));
        byte[] plain = c.doFinal(ct);
        JSONObject inner = new JSONObject(new String(plain, StandardCharsets.UTF_8));
        if (!acceptReplay(inner.optLong("ts", 0L), inner.optString("nonce"))) return null;
        if (outKey != null && outKey.length > 0) outKey[0] = dk;
        return inner;
    }

    static List<String> collectAccountKeys(Context c) {
        List<String> keys = new ArrayList<>();
        if (Spotify.loggedIn()) {
            String uid = Spotify.userId();
            if (uid != null && !uid.trim().isEmpty()) keys.add("sp:" + uid.trim().toLowerCase(Locale.US));
        }
        if (c != null && YouTubeMusic.signedIn(c)) {
            String yh = YouTubeMusic.accountHandle(c);
            if (yh != null && !yh.trim().isEmpty()) {
                String clean = yh.trim().replaceAll("^@+", "").toLowerCase(Locale.US);
                if (!clean.isEmpty()) keys.add("ytm:" + clean);
            }
        }
        return keys;
    }

    static void syncConfig(Context c) {
        if (c == null) return;
        appCtx = c.getApplicationContext();
        ensureDeviceId(appCtx);
        boolean en = enabled(appCtx);
        List<String> keys = en ? collectAccountKeys(appCtx) : Collections.emptyList();
        boolean shouldRun;
        boolean cleared = false;
        synchronized (LOCK) {
            enabled = en;
            KEYS_BY_TAG.clear();
            for (String k : keys) {
                DerivedKey dk = deriveKey(k);
                if (dk != null) KEYS_BY_TAG.put(dk.tag, dk);
            }
            shouldRun = enabled && !KEYS_BY_TAG.isEmpty();
            if (!shouldRun) {
                cleared = !PEERS.isEmpty();
                PEERS.clear();
            }
        }
        if (shouldRun) startListeners(appCtx);
        else stop();
        if (cleared) notifyPeers();
    }

    static void updateSnapshot(JSONObject snap) {
        synchronized (LOCK) {
            lastSnapshot = snap != null ? snap : new JSONObject();
            activeSource = lastSnapshot.optString("source", "");
            activePlaying = lastSnapshot.optBoolean("playing", false);
        }
    }

    static List<Peer> getPeers() {
        long cutoff = System.currentTimeMillis() - 12_000L;
        List<Peer> out = new ArrayList<>();
        boolean removed = false;
        synchronized (LOCK) {
            Iterator<Map.Entry<String, Peer>> it = PEERS.entrySet().iterator();
            while (it.hasNext()) {
                if (it.next().getValue().lastSeenMs < cutoff) {
                    it.remove();
                    removed = true;
                }
            }
            out.addAll(PEERS.values());
        }
        if (removed) notifyPeers();
        return out;
    }

    private static void notifyPeers() {
        Listener l;
        synchronized (LOCK) { l = listener; }
        if (l != null) {
            List<Peer> list = getPeers();
            Spotify.MAIN.post(() -> l.onPeersChanged(list));
        }
    }

    private static void startListeners(Context c) {
        if (running) {
            Spotify.IO.execute(OverrideService::sendBeacon);
            return;
        }
        synchronized (LOCK) {
            if (running) return;
            running = true;
        }
        if ("robolectric".equals(Build.FINGERPRINT)) return;

        try {
            WifiManager wm = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null && multicastLock == null) {
                multicastLock = wm.createMulticastLock("prism-override");
                multicastLock.setReferenceCounted(false);
                multicastLock.acquire();
            }
        } catch (Throwable ignored) {}

        try {
            tcpServer = new ServerSocket(0);
            tcpPort = tcpServer.getLocalPort();
            Thread t = new Thread(OverrideService::tcpAcceptLoop, "prism-override-tcp");
            t.setDaemon(true);
            t.start();
        } catch (Throwable t) {
            stop();
            return;
        }

        try {
            udpSocket = new MulticastSocket(null);
            udpSocket.setReuseAddress(true);
            udpSocket.bind(new InetSocketAddress(DISCOVERY_PORT));
            try { udpSocket.joinGroup(InetAddress.getByName(MULTICAST_ADDR)); } catch (Throwable ignored) {}
            Thread u = new Thread(OverrideService::udpListenLoop, "prism-override-udp");
            u.setDaemon(true);
            u.start();
        } catch (Throwable ignored) {}

        scheduler = Executors.newSingleThreadScheduledExecutor();
        scheduler.scheduleWithFixedDelay(() -> {
            if (!running) return;
            sendBeacon();
            getPeers();
        }, 250, 3500, TimeUnit.MILLISECONDS);
    }

    static void stop() {
        running = false;
        synchronized (LOCK) {
            try { if (scheduler != null) scheduler.shutdownNow(); } catch (Throwable ignored) {}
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

    static void probe() {
        if (!running) return;
        Spotify.IO.execute(() -> {
            try {
                byte[] msg = new JSONObject().put("t", "p").put("id", deviceId).toString().getBytes(StandardCharsets.UTF_8);
                broadcastUdp(msg);
                sendBeacon();
            } catch (Throwable ignored) {}
        });
    }

    private static void sendBeacon() {
        if (!running || tcpPort <= 0) return;
        try {
            JSONArray tags = new JSONArray();
            String nm, src;
            boolean pl;
            synchronized (LOCK) {
                if (!enabled || KEYS_BY_TAG.isEmpty()) return;
                for (String t : KEYS_BY_TAG.keySet()) tags.put(t);
                nm = deviceName;
                src = activeSource;
                pl = activePlaying;
            }
            byte[] bytes = new JSONObject()
                    .put("t", "b")
                    .put("id", deviceId)
                    .put("name", nm)
                    .put("plat", "android")
                    .put("port", tcpPort)
                    .put("tags", tags)
                    .put("src", src)
                    .put("playing", pl)
                    .put("ver", MainActivity.VERSION)
                    .toString().getBytes(StandardCharsets.UTF_8);
            if (bytes.length <= 1024) broadcastUdp(bytes);
        } catch (Throwable ignored) {}
    }

    private static void broadcastUdp(byte[] bytes) {
        try (DatagramSocket tx = new DatagramSocket()) {
            tx.setBroadcast(true);
            try { tx.send(new DatagramPacket(bytes, bytes.length, InetAddress.getByName(MULTICAST_ADDR), DISCOVERY_PORT)); } catch (Throwable ignored) {}
            try { tx.send(new DatagramPacket(bytes, bytes.length, InetAddress.getByName("255.255.255.255"), DISCOVERY_PORT)); } catch (Throwable ignored) {}
            Enumeration<NetworkInterface> nis = NetworkInterface.getNetworkInterfaces();
            while (nis != null && nis.hasMoreElements()) {
                NetworkInterface ni = nis.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                    InetAddress bc = ia.getBroadcast();
                    if (bc != null) {
                        try { tx.send(new DatagramPacket(bytes, bytes.length, bc, DISCOVERY_PORT)); } catch (Throwable ignored) {}
                    }
                }
            }
        } catch (Throwable ignored) {}
    }

    private static void udpListenLoop() {
        byte[] buf = new byte[2048];
        while (running && udpSocket != null) {
            try {
                DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                udpSocket.receive(pkt);
                String s = new String(pkt.getData(), 0, pkt.getLength(), StandardCharsets.UTF_8);
                JSONObject msg = new JSONObject(s);
                String t = msg.optString("t");
                String pid = msg.optString("id");
                if (pid.isEmpty() || pid.equals(deviceId)) continue;
                if ("p".equals(t)) {
                    Spotify.IO.execute(OverrideService::sendBeacon);
                    continue;
                }
                if (!"b".equals(t)) continue;
                int pPort = msg.optInt("port", 0);
                if (pPort <= 0 || pPort > 65535) continue;
                JSONArray pTags = msg.optJSONArray("tags");
                String matchTag = null;
                synchronized (LOCK) {
                    if (!enabled) continue;
                    if (pTags != null) {
                        for (int i = 0; i < pTags.length(); i++) {
                            String tk = pTags.optString(i);
                            if (KEYS_BY_TAG.containsKey(tk)) { matchTag = tk; break; }
                        }
                    }
                }
                if (matchTag == null) continue;

                boolean changed = false;
                synchronized (LOCK) {
                    Peer existing = PEERS.get(pid);
                    if (existing == null) {
                        existing = new Peer();
                        existing.id = pid;
                        PEERS.put(pid, existing);
                        changed = true;
                    }
                    String nm = msg.optString("name", "Prism");
                    String plat = msg.optString("plat", "windows");
                    String host = pkt.getAddress().getHostAddress();
                    String src = msg.optString("src", "");
                    boolean pl = msg.optBoolean("playing", false);
                    if (!nm.equals(existing.name) || !host.equals(existing.host) || pPort != existing.port
                            || !src.equals(existing.source) || pl != existing.playing) changed = true;
                    existing.name = nm;
                    existing.platform = plat;
                    existing.host = host;
                    existing.port = pPort;
                    existing.acctTag = matchTag;
                    existing.source = src;
                    existing.playing = pl;
                    existing.version = msg.optString("ver", "");
                    existing.lastSeenMs = System.currentTimeMillis();
                }
                if (changed) notifyPeers();
            } catch (Throwable ignored) {
                if (!running) break;
            }
        }
    }

    private static void tcpAcceptLoop() {
        while (running && tcpServer != null) {
            try {
                Socket s = tcpServer.accept();
                Spotify.IO.execute(() -> handleTcpClient(s));
            } catch (Throwable ignored) {
                if (!running) break;
            }
        }
    }

    private static String readFrame(InputStream in) throws Exception {
        DataInputStream dis = new DataInputStream(in);
        int len = dis.readInt();
        if (len <= 0 || len > MAX_FRAME_BYTES) return null;
        byte[] b = new byte[len];
        dis.readFully(b);
        return new String(b, StandardCharsets.UTF_8);
    }

    private static void writeFrame(OutputStream out, String text) throws Exception {
        byte[] b = (text == null ? "{}" : text).getBytes(StandardCharsets.UTF_8);
        DataOutputStream dos = new DataOutputStream(out);
        dos.write(ByteBuffer.allocate(4).putInt(b.length).array());
        dos.write(b);
        dos.flush();
    }

    private static void handleTcpClient(Socket client) {
        try (Socket s = client) {
            s.setSoTimeout(6000);
            boolean isEn;
            synchronized (LOCK) { isEn = enabled; }
            if (!isEn) return;
            String raw = readFrame(s.getInputStream());
            if (raw == null) return;
            DerivedKey[] used = new DerivedKey[1];
            JSONObject msg = decryptEnvelope(raw, used);
            if (msg == null || used[0] == null) return;

            String cmd = msg.optString("cmd");
            JSONObject resp = new JSONObject()
                    .put("ok", true)
                    .put("ts", System.currentTimeMillis())
                    .put("nonce", hexNonce(12))
                    .put("deviceName", deviceName)
                    .put("deviceId", deviceId)
                    .put("platform", "android");

            Listener l;
            synchronized (LOCK) { l = listener; }

            if ("override".equals(cmd)) {
                String src = msg.optString("source");
                if (!"spotify".equals(src) && !"ytm".equals(src)) return;
                msg.put("senderHost", s.getInetAddress().getHostAddress());
                msg.put("acctTag", used[0].tag);
                if (l != null) Spotify.MAIN.post(() -> l.onIncomingOverride(msg));
            } else if ("control".equals(cmd)) {
                String act = msg.optString("action");
                if ("reclaim".equals(act)) {
                    JSONObject snap;
                    synchronized (LOCK) { snap = new JSONObject(lastSnapshot.toString()); }
                    Iterator<String> keys = snap.keys();
                    while (keys.hasNext()) {
                        String k = keys.next();
                        resp.put(k, snap.opt(k));
                    }
                }
                msg.put("acctTag", used[0].tag);
                if (l != null) Spotify.MAIN.post(() -> l.onRemoteControl(msg));
            } else {
                resp.put("ok", false).put("error", "Unknown command");
            }
            writeFrame(s.getOutputStream(), encryptEnvelope(used[0], resp));
        } catch (Throwable ignored) {}
    }

    interface SendCb {
        void done(boolean ok, JSONObject resp, String err);
    }

    static void sendPayload(String host, int port, String acctTag, JSONObject payload, SendCb cb) {
        Spotify.IO.execute(() -> {
            try {
                DerivedKey dk;
                synchronized (LOCK) {
                    if (!enabled) throw new IllegalStateException("Override disabled");
                    dk = KEYS_BY_TAG.get(acctTag);
                    if (dk == null) throw new IllegalStateException("Key mismatch");
                }
                JSONObject body = new JSONObject(payload.toString());
                body.put("v", 1);
                body.put("ts", System.currentTimeMillis());
                body.put("nonce", hexNonce(12));
                body.put("senderId", deviceId);
                body.put("senderName", deviceName);
                body.put("senderPlatform", "android");
                if (tcpPort > 0) body.put("senderPort", tcpPort);

                String env = encryptEnvelope(dk, body);
                try (Socket s = new Socket()) {
                    s.connect(new InetSocketAddress(host, port), 3500);
                    s.setSoTimeout(5000);
                    writeFrame(s.getOutputStream(), env);
                    String rawResp = readFrame(s.getInputStream());
                    JSONObject dec = decryptEnvelope(rawResp, new DerivedKey[1]);
                    if (dec == null || !dec.optBoolean("ok", false)) {
                        String err = dec == null ? "Verify failed" : dec.optString("error", "Failed");
                        if (cb != null) Spotify.MAIN.post(() -> cb.done(false, dec, err));
                        return;
                    }
                    if (cb != null) Spotify.MAIN.post(() -> cb.done(true, dec, null));
                }
            } catch (Throwable t) {
                String msg = t.getMessage() == null ? "Failed" : t.getMessage();
                if (cb != null) Spotify.MAIN.post(() -> cb.done(false, null, msg));
            }
        });
    }
}
