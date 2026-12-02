package net.methanium.veiled.config.model;

public final class LobbyStability {
    public static final long DEFAULT_MILLIS = 30_000;
    public static final long MAX_MILLIS = 300_000;

    private LobbyStability() {}

    public static boolean valid(long millis) {
        return millis > 0 && millis <= MAX_MILLIS;
    }

    public static void require(long millis) {
        if (!valid(millis)) {
            throw new IllegalArgumentException("Lobby stability period must be between 1 and " + MAX_MILLIS + " ms");
        }
    }
}
