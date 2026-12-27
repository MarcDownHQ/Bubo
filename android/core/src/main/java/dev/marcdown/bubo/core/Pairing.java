package dev.marcdown.bubo.core;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Locale;

public final class Pairing {
    public static final int NONCE = 32;

    private Pairing() {}

    public static byte[] nonce() {
        byte[] nonce = new byte[NONCE];
        new SecureRandom().nextBytes(nonce);
        return nonce;
    }

    public static byte[] sha256(byte[]... parts) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (byte[] part : parts) digest.update(part);
            return digest.digest();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String code(String sender, String tv, byte[] senderNonce, byte[] tvNonce) {
        byte[] hash = sha256("element-cast pairing 1".getBytes(StandardCharsets.US_ASCII),
            unhex(sender), unhex(tv), senderNonce, tvNonce);
        return String.format(Locale.ROOT, "%06d", (ByteBuffer.wrap(hash).getInt() & 0xffffffffL) % 1_000_000);
    }

    public static boolean equal(byte[] a, byte[] b) { return MessageDigest.isEqual(a, b); }

    public static String hex(byte[] bytes) {
        StringBuilder text = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) text.append(Character.forDigit(b >> 4 & 15, 16)).append(Character.forDigit(b & 15, 16));
        return text.toString();
    }

    public static byte[] unhex(String text) {
        if (text.length() % 2 != 0) throw new IllegalArgumentException("Odd length");
        byte[] bytes = new byte[text.length() / 2];
        for (int i = 0; i < bytes.length; i++) bytes[i] = (byte) Integer.parseInt(text.substring(2 * i, 2 * i + 2), 16);
        return bytes;
    }
}
