package net.methanium.veiled.network.history;

public final class HistoryTransportLimits {
    public static final int PAGE_BYTES = 64 * 1024;
    public static final int PAGE_ROWS = 64;
    public static final int ENTRY_BYTES = 512 * 1024;
    public static final int SCAN_ROWS = 256;
    public static final int REQUESTS_PER_TICK = 16;
    public static final int FRAGMENT_HEADER_BYTES = 16 + 4 + 4 + 32;
    public static final int FRAGMENT_BYTES = PAGE_BYTES - FRAGMENT_HEADER_BYTES;
    public static final int MAX_FRAGMENTS = (ENTRY_BYTES + FRAGMENT_BYTES - 1) / FRAGMENT_BYTES;
    public static final int RETAINED_PROJECTION_BYTES = 16 * 1024 * 1024;
    public static final int RETAINED_REVISIONS = RETAINED_PROJECTION_BYTES / ENTRY_BYTES;
    public static final long LEASE_TICKS = 200;

    private HistoryTransportLimits() {}
}
