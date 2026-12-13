package com.oneuibook.prism;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Key agreement for handing sign-ins to a TV on the same network. The TV commits to its key before it sees the
 * phone's, so the six digits both screens show cannot be steered by someone in between.
 */
final class LinkCrypto {
    private LinkCrypto() {}

    static final SecureRandom RNG = new SecureRandom();

    static byte[] random(int n) {
        byte[] b = new byte[n];
        RNG.nextBytes(b);
        return b;
    }

    static String b64(byte[] b) { return Base64.getUrlEncoder().withoutPadding().encodeToString(b); }
    static byte[] unb64(String s) { return Base64.getUrlDecoder().decode(s); }

    static KeyPair newKeys() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"), RNG);
        return g.generateKeyPair();
    }

    static byte[] sha256(byte[]... parts) throws Exception {
        MessageDigest d = MessageDigest.getInstance("SHA-256");
        for (byte[] p : parts) {
            d.update(ByteBuffer.allocate(4).putInt(p.length).array());
            d.update(p);
        }
        return d.digest();
    }

    static byte[] commitment(byte[] publicKey, byte[] nonce) throws Exception {
        return sha256("prism-link-commit-v1".getBytes(StandardCharsets.UTF_8), publicKey, nonce);
    }

    static byte[] hmac(byte[] key, byte[] data) throws Exception {
        Mac m = Mac.getInstance("HmacSHA256");
        m.init(new SecretKeySpec(key, "HmacSHA256"));
        return m.doFinal(data);
    }

    /** HKDF-SHA256 for at most 32 bytes of output. */
    static byte[] hkdf(byte[] secret, byte[] salt, String info) throws Exception {
        byte[] prk = hmac(salt, secret);
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        b.write(info.getBytes(StandardCharsets.UTF_8));
        b.write(1);
        return hmac(prk, b.toByteArray());
    }

    /** The peer's key, refused unless it is a P-256 point on the curve. */
    private static PublicKey readKey(byte[] encoded, ECPublicKey own) throws Exception {
        ECPublicKey k = (ECPublicKey) KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(encoded));
        ECParameterSpec want = own.getParams();
        if (!k.getParams().getCurve().equals(want.getCurve()) || !k.getParams().getGenerator().equals(want.getGenerator()))
            throw new SecurityException("wrong curve");
        java.math.BigInteger p = ((java.security.spec.ECFieldFp) want.getCurve().getField()).getP();
        java.math.BigInteger x = k.getW().getAffineX(), y = k.getW().getAffineY();
        java.math.BigInteger right = x.pow(3).add(want.getCurve().getA().multiply(x)).add(want.getCurve().getB()).mod(p);
        if (!y.multiply(y).mod(p).equals(right)) throw new SecurityException("not on the curve");
        return k;
    }

    /** Both directions of an agreed channel. Frame counters are implied, so a dropped or repeated frame fails. */
    static final class Channel {
        final String digits;
        private final byte[] sendKey, readKey;
        private long sent, read;

        Channel(KeyPair mine, byte[] tvKey, byte[] tvNonce, byte[] phoneKey, byte[] phoneNonce, boolean phone) throws Exception {
            KeyAgreement ka = KeyAgreement.getInstance("ECDH");
            ka.init(mine.getPrivate());
            ka.doPhase(readKey(phone ? tvKey : phoneKey, (ECPublicKey) mine.getPublic()), true);
            byte[] secret = ka.generateSecret();
            byte[] salt = sha256("prism-link-v1".getBytes(StandardCharsets.UTF_8), tvKey, tvNonce, phoneKey, phoneNonce);
            byte[] toTv = hkdf(secret, salt, "phone>tv"), toPhone = hkdf(secret, salt, "tv>phone");
            sendKey = phone ? toTv : toPhone;
            readKey = phone ? toPhone : toTv;
            long n = ByteBuffer.wrap(hkdf(secret, salt, "digits")).getLong() & Long.MAX_VALUE;
            digits = String.format(java.util.Locale.US, "%06d", n % 1_000_000L);
        }

        synchronized String seal(String text) throws Exception {
            return b64(crypt(Cipher.ENCRYPT_MODE, sendKey, sent++, text.getBytes(StandardCharsets.UTF_8)));
        }

        synchronized String open(String sealed) throws Exception {
            return new String(crypt(Cipher.DECRYPT_MODE, readKey, read++, unb64(sealed)), StandardCharsets.UTF_8);
        }

        private static byte[] crypt(int mode, byte[] key, long count, byte[] data) throws Exception {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(mode, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(128, ByteBuffer.allocate(12).putInt(0).putLong(count).array()));
            return c.doFinal(data);
        }
    }
}
