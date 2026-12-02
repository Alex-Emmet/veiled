package net.methanium.veiled.telemetry;

public record OperationTiming(long startedUnixMillis, long durationNanos) {
    public OperationTiming {
        if (startedUnixMillis < 0 || durationNanos < 0) throw new IllegalArgumentException("Invalid operation time");
        Math.addExact(Math.multiplyExact(startedUnixMillis, 1_000_000L), durationNanos);
    }

    public long startEpochNanos() { return Math.multiplyExact(startedUnixMillis, 1_000_000L); }
    public long endEpochNanos() { return Math.addExact(startEpochNanos(), durationNanos); }
}
