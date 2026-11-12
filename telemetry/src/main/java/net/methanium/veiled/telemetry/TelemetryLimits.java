package net.methanium.veiled.telemetry;

public record TelemetryLimits(int queueItems, int outboxItems, long outboxBytes, int itemBytes,
        long retentionMillis, int maxAttempts, long intervalMillis, int timeoutMillis, long shutdownMillis,
        long profileBytes, long profileAgeMillis, long profilePeriodMillis) {
    public TelemetryLimits {
        if (queueItems < 1 || queueItems == Integer.MAX_VALUE || outboxItems < 2 || itemBytes < 1024 || itemBytes == Integer.MAX_VALUE || outboxBytes < 2L * itemBytes
                || retentionMillis < 1000 || maxAttempts < 1 || intervalMillis < 1000
                || timeoutMillis < 1 || shutdownMillis < 1 || profileBytes < 1024 * 1024
                || profileAgeMillis < 1000 || profilePeriodMillis < 10) throw new IllegalArgumentException("Invalid telemetry limits");
    }
    public static TelemetryLimits defaults() {
        return new TelemetryLimits(128, 512, 32L * 1024 * 1024, 2 * 1024 * 1024,
            7L * 24 * 60 * 60 * 1000, 30, 60000, 2000, 3000,
            16L * 1024 * 1024, 600_000, 20);
    }
}
