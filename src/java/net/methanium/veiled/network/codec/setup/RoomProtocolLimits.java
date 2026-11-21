package net.methanium.veiled.network.codec.setup;

public final class RoomProtocolLimits {
    public static final int MAX_ROSTER = 4096;

    private RoomProtocolLimits() {}

    public static int requireRosterSize(int size) {
        if (size < 0 || size > MAX_ROSTER) throw new IllegalArgumentException("Invalid room roster size");
        return size;
    }
}
