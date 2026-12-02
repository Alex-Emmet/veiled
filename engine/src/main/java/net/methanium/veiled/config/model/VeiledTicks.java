package net.methanium.veiled.config.model;

public final class VeiledTicks {
    public static final long SECOND = 20L;

    private VeiledTicks() {}

    public static long seconds(long seconds) { return seconds * SECOND; }
    public static long minutes(long minutes) { return seconds(minutes * 60L); }
    public static long minutesAndSeconds(long minutes, long seconds) {
        return minutes(minutes) + seconds(seconds);
    }
}
