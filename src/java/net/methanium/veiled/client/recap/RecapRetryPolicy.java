package net.methanium.veiled.client.recap;

public final class RecapRetryPolicy {
    public static final long TIMEOUT_NANOS = 30_000_000_000L;
    public static final int MAX_ATTEMPTS = 3;
    private RecapRetryPolicy() {}
    public static long backoff(int attempts) { return TIMEOUT_NANOS / 30 * Math.max(1, attempts); }
}
