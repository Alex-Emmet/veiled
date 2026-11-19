package net.methanium.veiled.hosting.protocol.session;

import java.security.SecureRandom;
import java.util.Objects;

public record JoinCode(String value) {
    public static final String ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
    public static final int LENGTH = 4;

    public JoinCode {
        Objects.requireNonNull(value, "value");
        if (value.length() != LENGTH) throw new IllegalArgumentException("Incomplete join code");
        for (int i = 0; i < value.length(); i++) {
            if (ALPHABET.indexOf(value.charAt(i)) < 0) throw new IllegalArgumentException("Noncanonical join code");
        }
    }

    public static String normalizeInput(String raw) {
        Objects.requireNonNull(raw, "raw");
        StringBuilder normalized = new StringBuilder(LENGTH);
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == ' ' || c == '-') continue;
            if (c >= 'a' && c <= 'z') c = (char) (c - 'a' + 'A');
            c = switch (c) {
                case 'I', 'L' -> '1';
                case 'O' -> '0';
                default -> c;
            };
            if (ALPHABET.indexOf(c) < 0) throw new IllegalArgumentException("Unsupported code character");
            normalized.append(c);
            if (normalized.length() > LENGTH) throw new IllegalArgumentException("Join code is too long");
        }
        return normalized.toString();
    }

    public static JoinCode parse(String raw) { return new JoinCode(normalizeInput(raw)); }

    public static JoinCode generate(SecureRandom random) {
        Objects.requireNonNull(random);
        char[] value = new char[LENGTH];
        for (int i = 0; i < value.length; i++) value[i] = ALPHABET.charAt(random.nextInt(ALPHABET.length()));
        return new JoinCode(new String(value));
    }
}
