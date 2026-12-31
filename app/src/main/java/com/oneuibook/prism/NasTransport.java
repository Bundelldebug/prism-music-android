package com.oneuibook.prism;

import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Base64;
import java.util.regex.*;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import javax.net.ssl.*;

/**
 * No ambient trust roots: only the certificate of the paired NAS. An invitation (prism2:address:port:fingerprint:token)
 * carries the SHA-256 of that certificate; what is stored after pairing (prism1:…) carries the certificate itself.
 */
final class NasTransport {
    private static final int KDF_ROUNDS = 600000;   // the same number is in nas/server.py
    private static final int CONNECT_MS = 3500, READ_MS = 8000;
    static final int MAX_ANSWER = 8 << 20;
    private static final Pattern TOKEN = Pattern.compile("\"token\"\\s*:\\s*\"([A-Za-z0-9_-]{43})\"");
    final String address, serverId;
    private final String secret;
    private final byte[] cert;
    private final SSLSocketFactory sockets;
    private final boolean pairing;

    static final class Refused extends IOException {
        final int status;
        Refused(int status) { super("NAS HTTP " + status); this.status = status; }
    }

    /** The five parts of an invitation or stored entry, or null when it is not one. */
    static String[] parts(String entry, String kind) {
        String[] parts = entry.split(":", -1);
        return parts.length == 5 && parts[0].equals(kind) && parts[1].matches("[0-9]{1,3}([.][0-9]{1,3}){3}")
                && parts[2].matches("[0-9]{1,5}") && Integer.parseInt(parts[2]) < 65536
                && parts[4].matches("[A-Za-z0-9_-]{43}") ? parts : null;
    }

    /** Uses up an invitation. Returns the entry to keep in the vault. */
    static String redeem(String invitation, String code, String name) throws Exception {
        String[] p = parts(invitation, "prism2");
        if (p == null) throw new IOException("Invalid invitation");
        String known = "prism1:" + p[1] + ":" + p[2] + ":" + encode(certificate(p[1], Integer.parseInt(p[2]), p[3])) + ":";
        Matcher token = TOKEN.matcher(new NasTransport(known + p[4], true).pair(code, name));
        if (!token.find()) throw new IOException("Invalid NAS response");
        return known + token.group(1);
    }

    /** Reads the certificate of the NAS. The connection only succeeds when it has the invited fingerprint. */
    private static byte[] certificate(String host, int port, String fingerprint) throws Exception {
        byte[] wanted = Base64.getUrlDecoder().decode(fingerprint);
        X509TrustManager only = new X509TrustManager() {
            @Override public void checkClientTrusted(X509Certificate[] chain, String type) throws CertificateException {
                throw new CertificateException("Not a server");
            }
            @Override public void checkServerTrusted(X509Certificate[] chain, String type) throws CertificateException {
                try {
                    if (MessageDigest.isEqual(wanted, MessageDigest.getInstance("SHA-256").digest(chain[0].getEncoded()))) return;
                } catch (NoSuchAlgorithmException e) {
                    throw new CertificateException(e);
                }
                throw new CertificateException("Another certificate than invited");
            }
            @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        };
        SSLContext tls = SSLContext.getInstance("TLS");
        tls.init(null, new TrustManager[]{only}, null);
        try (SSLSocket s = (SSLSocket) tls.getSocketFactory().createSocket()) {
            s.connect(new java.net.InetSocketAddress(host, port), CONNECT_MS);
            s.setSoTimeout(READ_MS);
            s.startHandshake();
            return s.getSession().getPeerCertificates()[0].getEncoded();
        }
    }

    NasTransport(String entry, boolean pairing) throws Exception {
        String[] parts = parts(entry, "prism1");
        if (parts == null) throw new IOException("Invalid NAS entry");
        this.pairing = pairing;
        address = "https://" + parts[1] + ":" + parts[2];
        secret = parts[4];
        cert = Base64.getUrlDecoder().decode(parts[3]);
        serverId = "nas-" + encode(MessageDigest.getInstance("SHA-256").digest(cert));
        X509Certificate leaf = (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(cert));
        leaf.checkValidity();
        KeyStore roots = KeyStore.getInstance(KeyStore.getDefaultType());
        roots.load(null, null);
        roots.setCertificateEntry("nas", leaf);
        TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(roots);
        SSLContext tls = SSLContext.getInstance("TLS");
        tls.init(null, trust.getTrustManagers(), null);
        sockets = tls.getSocketFactory();
    }

    private static String encode(byte[] value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }

    String pair(String code, String name) throws Exception {
        if (!pairing || code.length() < 6) throw new IOException("Security code required");
        PBEKeySpec spec = new PBEKeySpec(code.toCharArray(), cert, KDF_ROUNDS, 256);
        String proof = encode(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded());
        spec.clearPassword();
        String safe = name.replaceAll("[^\\p{L}\\p{N} ._-]", "_");
        String body = "{\"invite\":\"" + secret + "\",\"proof\":\"" + proof + "\",\"name\":\"" + safe + "\"}";
        return new String(request("/v1/pair", body, 0, 0, 0), StandardCharsets.UTF_8);
    }

    String page(int offset) throws Exception {
        return new String(request("/v1/library/" + offset, null, 0, 0, 0), StandardCharsets.UTF_8);
    }

    /** The album picture with this SHA-256. */
    byte[] cover(String hash) throws Exception {
        if (!hash.matches("[0-9a-f]{64}")) throw new IOException("Bad picture");
        return request("/v1/art/" + hash, null, 0, 0, 0);
    }

    byte[] block(String id, long start, int length, long total) throws Exception {
        if (!id.matches("[0-9a-f]{64}") || start < 0 || start >= total || length < 1)
            throw new IOException("Bad range");
        return request("/v1/stream/" + id, null, start, (int)Math.min(total-start,length), total);
    }

    private byte[] request(String path, String body, long start, int count, long total) throws Exception {
        if (pairing != (body != null)) throw new IOException("Wrong credential");
        HttpsURLConnection c = (HttpsURLConnection)new URL(address + path).openConnection();
        c.setSSLSocketFactory(sockets);
        c.setConnectTimeout(CONNECT_MS);
        c.setReadTimeout(READ_MS);
        c.setInstanceFollowRedirects(false);
        c.setUseCaches(false);
        c.setRequestProperty("Accept-Encoding", "identity");
        String range = start + "-" + (start + count - 1);
        boolean consumed = false;
        try {
            if (body != null) {
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                c.setRequestMethod("POST");
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                c.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream out = c.getOutputStream()) { out.write(bytes); }
            } else {
                c.setRequestProperty("Authorization", "Bearer " + secret);
                if (count > 0) c.setRequestProperty("Range", "bytes=" + range);
            }
            int status = c.getResponseCode();
            if (status != (count > 0 ? 206 : 200)) throw new Refused(status);
            int size = c.getContentLength();
            if (size < 0 || size > MAX_ANSWER || (count > 0 && (size != count ||
                    !("bytes " + range + "/" + total).equals(c.getHeaderField("Content-Range")))))
                throw new IOException("Invalid NAS response");
            byte[] result = new byte[size];
            try (DataInputStream in = new DataInputStream(c.getInputStream())) { in.readFully(result); }
            consumed = true;
            return result;
        } finally {
            if (!consumed) c.disconnect();
        }
    }
}
