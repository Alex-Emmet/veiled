package net.methanium.veiled.server.item.audio;

public final class RadioFrequency {
    public static final int MINIMUM = 880;
    public static final int MAXIMUM = 911;
    private static final int RECEPTION_STEPS = 6;

    private RadioFrequency() {}

    public static int step(int frequency, boolean lower) {
        int offset = frequency - MINIMUM + (lower ? -1 : 1);
        return MINIMUM + Math.floorMod(offset, MAXIMUM - MINIMUM + 1);
    }

    public static int clarity(int tuned, int broadcast) {
        int offset = Math.abs(tuned - broadcast);
        return Math.max(0, (RECEPTION_STEPS - offset) * 100 / RECEPTION_STEPS);
    }

    public static String display(int frequency) {
        return frequency / 10 + "." + frequency % 10;
    }
}
