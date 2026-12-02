package net.methanium.veiled.network.codec.setup;

public final class RoomProtocolLimits {
    public static final int MAX_SETUP_COLLECTION = 4096;
    public static final int ROSTER_PAGE_SIZE = 32;

    private RoomProtocolLimits() {}

    public static int requireSetupCollectionSize(int size) {
        if (size < 0 || size > MAX_SETUP_COLLECTION) throw new IllegalArgumentException("Invalid setup collection size");
        return size;
    }

    public static int requirePageSize(int size) {
        if (size < 0 || size > ROSTER_PAGE_SIZE) throw new IllegalArgumentException("Invalid room roster page size");
        return size;
    }

    public static int lastPageOffset(int rosterSize) {
        return Math.max(0, rosterSize - 1) / ROSTER_PAGE_SIZE * ROSTER_PAGE_SIZE;
    }
}
