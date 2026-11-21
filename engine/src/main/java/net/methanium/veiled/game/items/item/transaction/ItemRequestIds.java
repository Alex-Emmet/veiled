package net.methanium.veiled.game.items.item.transaction;

import java.util.UUID;

public final class ItemRequestIds {
    static final long RETENTION_MILLIS = 120_000;
    static final long FUTURE_SKEW_MILLIS = 30_000;

    private static final long TIME_ORIGIN = System.currentTimeMillis();
    private static final long NANO_ORIGIN = System.nanoTime();

    private ItemRequestIds() {}

    public static long nowMillis() {
        return TIME_ORIGIN + (System.nanoTime() - NANO_ORIGIN) / 1_000_000L;
    }

    public static UUID create() { return createAt(nowMillis()); }

    public static UUID createAt(long timestamp) {
        UUID random = UUID.randomUUID();
        long timeAndVersion = (timestamp << 16) | 0x7000L;
        return new UUID(timeAndVersion | (random.getMostSignificantBits() & 0xfffL), random.getLeastSignificantBits());
    }

    public static boolean timed(UUID id) {
        return id != null && id.version() == 7 && id.variant() == 2;
    }

    public static boolean retained(UUID id, long watermarkMillis) {
        if (!timed(id)) return false;
        long issuedAt = issuedAt(id);
        return issuedAt > watermarkMillis - RETENTION_MILLIS && issuedAt <= watermarkMillis + FUTURE_SKEW_MILLIS;
    }

    public static boolean expired(UUID id, long watermarkMillis) {
        return issuedAt(id) <= watermarkMillis - RETENTION_MILLIS;
    }

    static long issuedAt(UUID id) {
        return id.getMostSignificantBits() >>> 16;
    }
}
