package com.saatpaneli;

import java.security.MessageDigest;
import java.security.SecureRandom;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Hex + crypto helpers (HMAC-SHA256, HKDF, AES-GCM, AES-CBC). */
public final class Hex {
    private static final char[] D = "0123456789ABCDEF".toCharArray();
    static final SecureRandom RND = new SecureRandom();

    public static String of(byte[] b) {
        if (b == null) return "";
        char[] c = new char[b.length * 2];
        for (int i = 0; i < b.length; i++) {
            c[2 * i] = D[(b[i] >> 4) & 0xF];
            c[2 * i + 1] = D[b[i] & 0xF];
        }
        return new String(c);
    }

    public static byte[] parse(String s) {
        s = s.trim();
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        return b;
    }

    public static byte[] rand(int n) {
        byte[] b = new byte[n];
        RND.nextBytes(b);
        return b;
    }

    public static byte[] cat(byte[]... parts) {
        int n = 0;
        for (byte[] p : parts) n += p.length;
        byte[] r = new byte[n];
        int o = 0;
        for (byte[] p : parts) { System.arraycopy(p, 0, r, o, p.length); o += p.length; }
        return r;
    }

    public static byte[] hmac(byte[] key, byte[] data) {
        try {
            Mac m = Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(key, "HmacSHA256"));
            return m.doFinal(data);
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    public static byte[] sha256(byte[] data) {
        try { return MessageDigest.getInstance("SHA-256").digest(data); }
        catch (Exception e) { throw new RuntimeException(e); }
    }

    public static byte[] hkdf(byte[] ikm, byte[] salt, byte[] info, int n) {
        byte[] prk = hmac(salt, ikm);
        byte[] out = new byte[0], t = new byte[0];
        int i = 1;
        while (out.length < n) {
            t = hmac(prk, cat(t, info, new byte[]{(byte) i}));
            out = cat(out, t);
            i++;
        }
        byte[] r = new byte[n];
        System.arraycopy(out, 0, r, 0, n);
        return r;
    }

    public static byte[] gcm(boolean enc, byte[] key, byte[] nonce, byte[] aad, byte[] data) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(enc ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"),
                new GCMParameterSpec(128, nonce));
        if (aad != null) c.updateAAD(aad);
        return c.doFinal(data);
    }

    public static byte[] cbc(boolean enc, byte[] key, byte[] iv, byte[] data) throws Exception {
        Cipher c = Cipher.getInstance("AES/CBC/PKCS5Padding");
        c.init(enc ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
        return c.doFinal(data);
    }
}
