package net.methanium.veiled.hosting.protocol.admission;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HexFormat;

public final class SecretToken {
    private final String value;

    public SecretToken(String value) {
        if (value == null || !value.matches("[A-Za-z0-9_-]{43}")
                || Base64.getUrlDecoder().decode(value).length != 32
                || !Base64.getUrlEncoder().withoutPadding().encodeToString(Base64.getUrlDecoder().decode(value)).equals(value)) {
            throw new IllegalArgumentException("Invalid capability");
        }
        this.value = value;
    }

    public static SecretToken generate(SecureRandom random) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return new SecretToken(Base64.getUrlEncoder().withoutPadding().encodeToString(bytes));
    }

    public String wireValue() { return value; }

    public String digest() {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    @Override public String toString() { return "[redacted]"; }
}
