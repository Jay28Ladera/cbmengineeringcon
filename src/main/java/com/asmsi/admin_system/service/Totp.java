package com.asmsi.admin_system.service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;

/** Time-based one-time codes (RFC 6238: SHA-1, 30 seconds, 6 digits), as used by Google and Microsoft Authenticator. */
public final class Totp {
    private static final String B32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    private static final SecureRandom RANDOM = new SecureRandom();
    private Totp() {}

    public static String newSecret() { byte[] b = new byte[20]; RANDOM.nextBytes(b); return encode(b); }
    public static String randomDigits() { return String.format("%06d", RANDOM.nextInt(1_000_000)); }
    public static long step(long epochSeconds) { return epochSeconds / 30; }

    public static String code(String secret, long step) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(decode(secret), "HmacSHA1"));
            byte[] h = mac.doFinal(ByteBuffer.allocate(8).putLong(step).array());
            int o = h[h.length - 1] & 0xf;
            int n = ((h[o] & 0x7f) << 24) | ((h[o + 1] & 0xff) << 16) | ((h[o + 2] & 0xff) << 8) | (h[o + 3] & 0xff);
            return String.format("%06d", n % 1_000_000);
        } catch (GeneralSecurityException e) { throw new IllegalStateException(e); }
    }

    /** The time step the code belongs to (one step early or late is accepted), or null when it's wrong or not newer than {@code after}. */
    public static Long match(String secret, String code, long epochSeconds, Long after) {
        if (secret == null || code == null) return null;
        long now = step(epochSeconds);
        for (long s = now - 1; s <= now + 1; s++)
            if ((after == null || s > after) && same(code(secret, s), code)) return s;
        return null;
    }

    public static boolean same(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(java.nio.charset.StandardCharsets.UTF_8), b.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    static String encode(byte[] data) {
        StringBuilder sb = new StringBuilder();
        int buf = 0, bits = 0;
        for (byte b : data) {
            buf = (buf << 8) | (b & 0xff); bits += 8;
            while (bits >= 5) { sb.append(B32.charAt((buf >> (bits - 5)) & 31)); bits -= 5; }
            buf &= (1 << bits) - 1;
        }
        if (bits > 0) sb.append(B32.charAt((buf << (5 - bits)) & 31));
        return sb.toString();
    }

    static byte[] decode(String s) {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        int buf = 0, bits = 0;
        for (char c : s.toUpperCase().toCharArray()) {
            int v = B32.indexOf(c);
            if (v < 0) continue;
            buf = (buf << 5) | v; bits += 5;
            if (bits >= 8) { out.write((buf >> (bits - 8)) & 0xff); bits -= 8; }
            buf &= (1 << bits) - 1;
        }
        return out.toByteArray();
    }
}
