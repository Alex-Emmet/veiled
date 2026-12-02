package net.methanium.veiled.map.model;

import java.util.regex.Pattern;

public final class MapIds {
    public static final int MAX_LENGTH = 80;
    private static final Pattern SYNTAX = Pattern.compile("[a-z0-9_-]+");

    private MapIds() {}

    public static boolean valid(String value) {
        return value != null && value.length() <= MAX_LENGTH && SYNTAX.matcher(value).matches();
    }

    public static void require(String value) {
        if (!valid(value)) throw new IllegalArgumentException("Invalid map ID");
    }
}
