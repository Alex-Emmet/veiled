package net.methanium.veiled.telemetry;

public record TelemetryStatus(String state, long admitted, long rejected, long persisted, long attempted,
        long accepted, long retries, long lost, long storageFailures, int pendingItems, long pendingBytes,
        long lastAttemptMillis, long lastAcceptedMillis, String lastFailure,
        String storageState, int memoryPendingItems, long backoffUntilMillis) {
    public TelemetryStatus(String state, long admitted, long rejected, long persisted, long attempted,
            long accepted, long retries, long lost, long storageFailures, int pendingItems, long pendingBytes,
            long lastAttemptMillis, long lastAcceptedMillis, String lastFailure) {
        this(state, admitted, rejected, persisted, attempted, accepted, retries, lost, storageFailures,
            pendingItems, pendingBytes, lastAttemptMillis, lastAcceptedMillis, lastFailure, "UNINITIALIZED", 0, 0);
    }
}
