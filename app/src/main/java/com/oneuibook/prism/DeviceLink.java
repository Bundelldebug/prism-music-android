package com.oneuibook.prism;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.security.KeyPair;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Hands the Override passkey and the music service sign-ins from a phone to the user's own TV or watch.
 *
 * <p>TV: waits on the local network ({@link TvSide}), the phone connects ({@link PhoneSide}); both show the same six
 * digits and nothing is sent before the person agreed. Watch: the same bundle travels over the Wear OS link.
 *
 * <p>Spotify and TIDAL rotate their refresh tokens, so a copied one would sign the phone out. For those the TV or
 * watch starts its own sign-in and only borrows the phone's browser for it.
 */
final class DeviceLink {
    private DeviceLink() {}

    static final String SERVICE = "_prismlink._tcp.";
    private static final int VERSION = 1;
    private static final ExecutorService IO = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "prism-link");
        t.setDaemon(true);
        return t;
    });

    // ------------------------------------------------------------------ what is handed over
    /** Settings worth having on the other screen too; nothing personal in here. */
    private static final String[] SHARED_PREFS = {"lang", "player_style", "accent_color", "e_color", "ytm_adblock", "source",
            "lyrics", "lyrics_priority", "lyr_mt_engine"};

    static JSONObject bundle(Context c) throws Exception {
        SharedPreferences p = MainActivity.prefs(c);
        JSONObject out = new JSONObject().put("v", VERSION);
        if (OverrideService.hasValidPasskey(c)) {
            JSONArray hosts = new JSONArray();
            for (String h : OverrideService.localIpv4List()) hosts.put(h);
            out.put("override", new JSONObject().put("passkey", OverrideService.passkey(c))
                    .put("custom", OverrideService.getCustomHosts(c)).put("hosts", hosts));
        }
        JSONObject ytm = YouTubeMusic.exportAccount(c);
        if (ytm != null) out.put("ytm", ytm);
        out.put("spotify", new JSONObject().put("client", p.getString("client_id", ""))
                .put("signedIn", Spotify.prefs != null && Spotify.loggedIn()));
        out.put("tidal", new JSONObject().put("client", p.getString("tidal_client_id", "")).put("signedIn", Tidal.loggedIn()));
        JSONObject shared = new JSONObject();
        Map<String, ?> all = p.getAll();
        for (String k : SHARED_PREFS) if (all.get(k) != null) shared.put(k, all.get(k));
        return out.put("prefs", shared);
    }

    /** What the bundle contains, in words for the person about to send or just having received it. */
    static List<String> describe(Context c, JSONObject bundle) {
        List<String> out = new ArrayList<>();
        if (bundle.has("override")) out.add(c.getString(R.string.override_passkey_title));
        if (bundle.has("ytm")) out.add(c.getString(R.string.source_ytm));
        for (String s : signInsNeeded(bundle)) out.add("spotify".equals(s) ? "Spotify" : c.getString(R.string.source_tidal));
        return out;
    }

    /** Services signed in on the phone that this device still has to sign in to itself. */
    static List<String> signInsNeeded(JSONObject bundle) {
        List<String> out = new ArrayList<>();
        for (String s : new String[]{"spotify", "tidal"}) {
            JSONObject o = bundle.optJSONObject(s);
            if (o != null && o.optBoolean("signedIn") && !o.optString("client").isEmpty()) out.add(s);
        }
        return out;
    }

    static void apply(Context c, JSONObject bundle) {
        SharedPreferences p = MainActivity.prefs(c);
        SharedPreferences.Editor e = p.edit();
        JSONObject shared = bundle.optJSONObject("prefs");
        if (shared != null) {
            for (String k : SHARED_PREFS) {
                Object v = shared.opt(k);
                if (v instanceof Boolean) e.putBoolean(k, (Boolean) v);
                else if (v instanceof String) e.putString(k, (String) v);
            }
        }
        takeClient(bundle, "spotify", "client_id", e);
        takeClient(bundle, "tidal", "tidal_client_id", e);
        JSONObject ov = bundle.optJSONObject("override");
        if (ov != null && ov.optString("passkey").length() >= OverrideService.MIN_PASSKEY_LEN) {
            OverrideService.setPasskey(c, ov.optString("passkey"));
            e.putBoolean(OverrideService.PREF_ENABLED, true);
        }
        e.apply();
        if (ov != null) {
            if (!ov.optString("custom").isEmpty()) OverrideService.setCustomHosts(c, ov.optString("custom"));
            JSONArray hosts = ov.optJSONArray("hosts");
            for (int i = 0; hosts != null && i < hosts.length(); i++) {
                String h = hosts.optString(i);
                if (OverrideService.isAllowedPeerAdvertisedIp(h)) OverrideService.rememberHost(h);
            }
        }
        JSONObject ytm = bundle.optJSONObject("ytm");
        if (ytm != null) YouTubeMusic.importAccount(c, ytm);
    }

    private static void takeClient(JSONObject bundle, String service, String pref, SharedPreferences.Editor e) {
        JSONObject o = bundle.optJSONObject(service);
        if (o != null && !o.optString("client").isEmpty()) e.putString(pref, o.optString("client"));
    }

    // ------------------------------------------------------------------ sign-in borrowed from the phone
    static String beginSignIn(Context c, String service) {
        return "spotify".equals(service) ? Spotify.beginLogin() : Tidal.beginLogin(c);
    }

    static void finishSignIn(String service, String returned, Runnable done, Consumer<String> fail) {
        Uri u = Uri.parse(returned);
        if (!"prismmusic".equals(u.getScheme())) { fail.accept("bad address"); return; }
        if ("spotify".equals(service)) Spotify.handleRedirect(u, done, fail);
        else Tidal.handleRedirect(u, done, fail);
    }

    /** Sign-ins running in this phone's browser for another device, by OAuth state. */
    private static final Map<String, Consumer<String>> RELAYED = new HashMap<>();

    static boolean isSignInPage(String service, String url) {
        Uri u = Uri.parse(url == null ? "" : url);
        if (!"https".equals(u.getScheme()) || u.getUserInfo() != null || u.getPort() != -1) return false;
        boolean spotify = "spotify".equals(service);
        String back = u.getQueryParameter("redirect_uri");
        return (spotify ? "accounts.spotify.com" : "login.tidal.com").equals(u.getHost()) && "/authorize".equals(u.getPath())
                && (spotify ? Spotify.REDIRECT : Tidal.REDIRECT).equals(back) && u.getQueryParameter("state") != null;
    }

    /** Opens the service's own sign-in page here; {@code back} gets the address it returned to, or null. */
    static void relaySignIn(Activity a, String service, String url, Consumer<String> back) {
        if (!isSignInPage(service, url)) { back.accept(null); return; }
        if ("tidal".equals(service)) {
            Tidal.openSignIn(a, url, u -> back.accept(u == null ? null : u.toString()));
            return;
        }
        RELAYED.put(Uri.parse(url).getQueryParameter("state"), back);
        try {
            a.startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            RELAYED.remove(Uri.parse(url).getQueryParameter("state"));
            back.accept(null);
        }
    }

    /** True when the browser came back from a sign-in that belongs to a linked device, not to this phone. */
    static boolean finishRelayedSignIn(Uri returned) {
        String state = returned.isHierarchical() ? returned.getQueryParameter("state") : null;
        Consumer<String> back = state == null ? null : RELAYED.remove(state);
        if (back == null) return false;
        back.accept(returned.toString());
        return true;
    }

    // ------------------------------------------------------------------ connection
    /** One end of an open link: handshake, then sealed JSON messages. */
    private static final class Pipe {
        final Socket socket;
        LinkCrypto.Channel channel;

        Pipe(Socket s) throws Exception {
            socket = s;
            s.setSoTimeout(20_000);
            s.setTcpNoDelay(true);
        }

        void plain(JSONObject o) throws Exception { OverrideService.writeFrame(socket.getOutputStream(), o.toString()); }

        JSONObject plain() throws Exception {
            String s = OverrideService.readFrame(socket.getInputStream());
            if (s == null) throw new java.io.EOFException("closed");
            return new JSONObject(s);
        }

        void send(JSONObject o) throws Exception {
            synchronized (this) { OverrideService.writeFrame(socket.getOutputStream(), channel.seal(o.toString())); }
        }

        JSONObject read() throws Exception {
            String s = OverrideService.readFrame(socket.getInputStream());
            if (s == null) throw new java.io.EOFException("closed");
            return new JSONObject(channel.open(s));
        }

        void close() { try { socket.close(); } catch (Exception ignored) {} }
    }

    private static JSONObject op(String name) throws Exception { return new JSONObject().put("op", name); }

    private static String clean(String name) {
        String n = name == null ? "" : name.replaceAll("\\p{Cntrl}", " ").trim();
        return n.length() > 40 ? n.substring(0, 40) : n;
    }

    interface TvEvents {
        /** Ready for the phone: the address inside the QR code. */
        void waiting(String qrAddress);
        /** Compare these digits; {@code trusted} when the phone scanned the code on this screen. */
        void phone(String name, String digits, boolean trusted);
        void received(JSONObject bundle);
        void failed();
    }

    /** The TV's side: waits for one phone and takes the bundle. Callbacks arrive on the main thread. */
    static final class TvSide {
        private final Context c;
        private final TvEvents events;
        private final byte[] token = LinkCrypto.random(16);
        private volatile boolean closed, agreed;
        private ServerSocket server;
        private volatile Pipe pipe;
        private NsdManager.RegistrationListener registered;
        private KeyPair keys;
        private byte[] nonce;
        private final Map<String, Consumer<String>> signIns = Collections.synchronizedMap(new HashMap<>());

        TvSide(Context c, TvEvents events) { this.c = c.getApplicationContext(); this.events = events; }

        void start() {
            IO.execute(() -> {
                try {
                    server = new ServerSocket(0);
                    if (closed) { server.close(); return; }   // left again before it was ready
                    advertise(server.getLocalPort());
                    if (closed) unadvertise();
                    renewKeys();
                    StringBuilder hosts = new StringBuilder();
                    for (String h : OverrideService.localIpv4List()) hosts.append(hosts.length() == 0 ? "" : ",").append(h);
                    String qr = "prismmusic://pair?h=" + hosts + "&p=" + server.getLocalPort() + "&t=" + LinkCrypto.b64(token);
                    Spotify.MAIN.post(() -> { if (!closed) events.waiting(qr); });
                    while (!closed) serve(new Pipe(server.accept()));
                } catch (Exception e) {
                    if (!closed) Spotify.MAIN.post(events::failed);
                }
            });
        }

        private void renewKeys() throws Exception {
            keys = LinkCrypto.newKeys();
            nonce = LinkCrypto.random(16);
        }

        /** One phone at a time; after a broken attempt the TV simply waits again, with new keys. */
        private void serve(Pipe p) {
            pipe = p;
            agreed = false;
            boolean done = false;
            try {
                byte[] pub = keys.getPublic().getEncoded();
                p.plain(new JSONObject().put("v", VERSION).put("name", DeviceNames.localDeviceName(c)).put("ff", "tv")
                        .put("commit", LinkCrypto.b64(LinkCrypto.commitment(pub, nonce))));
                JSONObject phone = p.plain();
                p.plain(new JSONObject().put("pk", LinkCrypto.b64(pub)).put("n", LinkCrypto.b64(nonce)));
                p.channel = new LinkCrypto.Channel(keys, pub, nonce, LinkCrypto.unb64(phone.getString("pk")),
                        LinkCrypto.unb64(phone.getString("n")), false);
                JSONObject hello = p.read();
                boolean trusted = MessageDigest.isEqual(token, LinkCrypto.unb64(hello.optString("t")));
                agreed = trusted;
                String name = clean(phone.optString("name"));
                Spotify.MAIN.post(() -> { if (!closed) events.phone(name, p.channel.digits, trusted); });
                if (trusted) p.send(op("agree"));
                p.socket.setSoTimeout(300_000);
                while (!closed) {
                    JSONObject m = p.read();
                    switch (m.optString("op")) {
                        case "bundle":
                            if (!agreed) throw new SecurityException("not agreed");
                            JSONObject b = m.getJSONObject("data");
                            apply(c, b);
                            p.send(op("got"));
                            done = true;
                            Spotify.MAIN.post(() -> { if (!closed) events.received(b); });
                            break;
                        case "signed":
                            Consumer<String> back = signIns.remove(m.optString("service"));
                            if (back != null) {
                                String at = m.optString("back");
                                Spotify.MAIN.post(() -> back.accept(at.isEmpty() ? null : at));
                            }
                            break;
                        case "bye":
                            return;
                        default:
                            break;
                    }
                }
            } catch (Exception e) {
                OverrideService.diag("link: " + e.getClass().getSimpleName());
            } finally {
                p.close();
                List<Consumer<String>> left = new ArrayList<>(signIns.values());
                signIns.clear();
                for (Consumer<String> f : left) Spotify.MAIN.post(() -> f.accept(null));
                final boolean had = done;
                if (!closed && !had) Spotify.MAIN.post(() -> { if (!closed) events.phone(null, null, false); });
                try { renewKeys(); } catch (Exception ignored) {}
            }
        }

        /** The person at the TV confirmed that the digits match. */
        void agree() {
            agreed = true;
            send(op("agree"));
        }

        void refuse() { Pipe p = pipe; if (p != null) IO.execute(p::close); }

        private void send(JSONObject o) {
            Pipe p = pipe;
            IO.execute(() -> { try { if (p != null) p.send(o); } catch (Exception e) { p.close(); } });
        }

        private JSONObject op(String name) {
            try { return DeviceLink.op(name); } catch (Exception e) { throw new IllegalStateException(e); }
        }

        /** Opens the sign-in page on the linked phone; {@code done} gets null on success or the reason. */
        void signIn(String service, Consumer<String> done) {
            String url = beginSignIn(c, service);
            signIns.put(service, at -> {
                if (at == null) { done.accept(c.getString(R.string.link_lost)); return; }
                finishSignIn(service, at, () -> done.accept(null), done);
            });
            try { send(op("signin").put("service", service).put("url", url)); } catch (org.json.JSONException ignored) {}
        }

        void stop() {
            closed = true;
            unadvertise();
            IO.execute(() -> {
                Pipe p = pipe;
                if (p != null) p.close();
                try { if (server != null) server.close(); } catch (Exception ignored) {}
            });
        }

        private synchronized void unadvertise() {
            NsdManager nsd = c.getSystemService(NsdManager.class);
            if (nsd != null && registered != null) try { nsd.unregisterService(registered); } catch (Exception ignored) {}
            registered = null;
        }

        private synchronized void advertise(int port) {
            NsdManager nsd = c.getSystemService(NsdManager.class);
            if (nsd == null) return;
            NsdServiceInfo info = new NsdServiceInfo();
            info.setServiceName(DeviceNames.localDeviceName(c));
            info.setServiceType(SERVICE);
            info.setPort(port);
            registered = new NsdManager.RegistrationListener() {
                @Override public void onRegistrationFailed(NsdServiceInfo i, int code) {}
                @Override public void onUnregistrationFailed(NsdServiceInfo i, int code) {}
                @Override public void onServiceRegistered(NsdServiceInfo i) {}
                @Override public void onServiceUnregistered(NsdServiceInfo i) {}
            };
            try { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, registered); } catch (Exception ignored) {}
        }
    }

    interface PhoneEvents {
        /** Compare these digits with the TV before sending. */
        void digits(String tvName, String digits);
        void sent(JSONObject bundle);
        void signIn(String service, String url);
        void failed();
    }

    /** The phone's side of one link. */
    static final class PhoneSide {
        private final Context c;
        private final PhoneEvents events;
        private volatile Pipe pipe;
        private volatile boolean closed, agreedHere, agreedThere, sent;

        PhoneSide(Context c, PhoneEvents events) { this.c = c.getApplicationContext(); this.events = events; }

        void connect(List<String> hosts, int port, byte[] token) {
            IO.execute(() -> {
                try {
                    Pipe p = open(hosts, port);
                    pipe = p;
                    JSONObject tv = p.plain();
                    KeyPair keys = LinkCrypto.newKeys();
                    byte[] pub = keys.getPublic().getEncoded(), nonce = LinkCrypto.random(16);
                    p.plain(new JSONObject().put("v", VERSION).put("name", DeviceNames.localDeviceName(c))
                            .put("pk", LinkCrypto.b64(pub)).put("n", LinkCrypto.b64(nonce)));
                    JSONObject shown = p.plain();
                    byte[] tvKey = LinkCrypto.unb64(shown.getString("pk")), tvNonce = LinkCrypto.unb64(shown.getString("n"));
                    if (!MessageDigest.isEqual(LinkCrypto.commitment(tvKey, tvNonce), LinkCrypto.unb64(tv.getString("commit"))))
                        throw new SecurityException("commitment");
                    p.channel = new LinkCrypto.Channel(keys, tvKey, tvNonce, pub, nonce, true);
                    p.send(op("hello").put("t", token == null ? "" : LinkCrypto.b64(token)));
                    String name = clean(tv.optString("name"));
                    Spotify.MAIN.post(() -> { if (!closed) events.digits(name, p.channel.digits); });
                    p.socket.setSoTimeout(300_000);
                    while (!closed) listen(p);
                } catch (Exception e) {
                    OverrideService.diag("link: " + e.getClass().getSimpleName());
                    if (!closed) Spotify.MAIN.post(events::failed);
                } finally {
                    close();
                }
            });
        }

        private void listen(Pipe p) throws Exception {
            JSONObject m = p.read();
            switch (m.optString("op")) {
                case "agree":
                    agreedThere = true;
                    sendWhenAgreed();
                    break;
                case "signin": {
                    String service = m.optString("service"), url = m.optString("url");
                    if (sent && isSignInPage(service, url)) Spotify.MAIN.post(() -> events.signIn(service, url));
                    break;
                }
                default:
                    break;
            }
        }

        /** The person holding the phone confirmed the digits. */
        void agree() {
            agreedHere = true;
            IO.execute(this::sendWhenAgreed);
        }

        private synchronized void sendWhenAgreed() {
            Pipe p = pipe;
            if (!agreedHere || !agreedThere || sent || p == null) return;
            sent = true;
            try {
                JSONObject b = bundle(c);
                p.send(op("bundle").put("data", b));
                Spotify.MAIN.post(() -> { if (!closed) events.sent(b); });
            } catch (Exception e) {
                p.close();
            }
        }

        void signedIn(String service, String returned) {
            Pipe p = pipe;
            IO.execute(() -> {
                try { if (p != null) p.send(op("signed").put("service", service).put("back", returned == null ? "" : returned)); }
                catch (Exception e) { close(); }
            });
        }

        void close() {
            closed = true;
            Pipe p = pipe;
            if (p != null) IO.execute(p::close);
        }

        private static Pipe open(List<String> hosts, int port) throws Exception {
            Exception last = new java.net.ConnectException("no address");
            for (String h : hosts) {
                if (!h.matches("\\d{1,3}(\\.\\d{1,3}){3}") || !OverrideService.isAllowedPeerAdvertisedIp(h)) continue;
                Socket s = new Socket();
                try {
                    s.connect(new InetSocketAddress(h, port), 3500);
                    return new Pipe(s);
                } catch (Exception e) {
                    last = e;
                    try { s.close(); } catch (Exception ignored) {}
                }
            }
            throw last;
        }
    }

    // ------------------------------------------------------------------ finding TVs that are waiting
    static final class Tv {
        String name;
        final List<String> hosts = new ArrayList<>();
        int port;
    }

    /** Looks for waiting TVs while the link page is open. */
    static final class Finder {
        private final NsdManager nsd;
        private final Consumer<List<Tv>> changed;
        private final Map<String, Tv> found = new java.util.LinkedHashMap<>();
        private NsdManager.DiscoveryListener listener;

        Finder(Context c, Consumer<List<Tv>> changed) {
            nsd = c.getApplicationContext().getSystemService(NsdManager.class);
            this.changed = changed;
        }

        void start() {
            if (nsd == null || listener != null) return;
            listener = new NsdManager.DiscoveryListener() {
                @Override public void onDiscoveryStarted(String type) {}
                @Override public void onDiscoveryStopped(String type) {}
                @Override public void onStartDiscoveryFailed(String type, int code) {}
                @Override public void onStopDiscoveryFailed(String type, int code) {}
                @Override public void onServiceFound(NsdServiceInfo i) { resolve(i, 3); }
                @Override public void onServiceLost(NsdServiceInfo i) {
                    synchronized (found) { found.remove(i.getServiceName()); }
                    publish();
                }
            };
            try { nsd.discoverServices(SERVICE, NsdManager.PROTOCOL_DNS_SD, listener); } catch (Exception e) { listener = null; }
        }

        private void resolve(NsdServiceInfo service, int tries) {
            try {
                nsd.resolveService(service, new NsdManager.ResolveListener() {
                    @Override public void onResolveFailed(NsdServiceInfo i, int code) {
                        // only one look-up runs at a time on older versions
                        if (tries > 1 && listener != null) Spotify.MAIN.postDelayed(() -> resolve(service, tries - 1), 700);
                    }
                    @Override public void onServiceResolved(NsdServiceInfo i) {
                        InetAddress at = i.getHost();
                        if (!(at instanceof Inet4Address)) return;
                        Tv tv = new Tv();
                        tv.name = clean(i.getServiceName());
                        tv.hosts.add(at.getHostAddress());
                        tv.port = i.getPort();
                        synchronized (found) { found.put(i.getServiceName(), tv); }
                        publish();
                    }
                });
            } catch (Exception ignored) {}
        }

        private void publish() {
            List<Tv> now;
            synchronized (found) { now = new ArrayList<>(found.values()); }
            Spotify.MAIN.post(() -> { if (listener != null) changed.accept(now); });
        }

        void stop() {
            NsdManager.DiscoveryListener l = listener;
            listener = null;
            if (l != null) try { nsd.stopServiceDiscovery(l); } catch (Exception ignored) {}
        }
    }

    /** Reads the address from the TV's QR code; null when it is not one. */
    static Tv fromCode(Uri u) {
        try {
            Tv tv = new Tv();
            tv.name = "";
            tv.hosts.addAll(Arrays.asList(u.getQueryParameter("h").split(",")));
            tv.port = Integer.parseInt(u.getQueryParameter("p"));
            return tv.port > 0 && tv.port < 65536 && tv.hosts.size() <= 8 ? tv : null;
        } catch (Exception e) {
            return null;
        }
    }

    static byte[] tokenFrom(Uri u) {
        try { return LinkCrypto.unb64(u.getQueryParameter("t")); } catch (Exception e) { return null; }
    }
}
