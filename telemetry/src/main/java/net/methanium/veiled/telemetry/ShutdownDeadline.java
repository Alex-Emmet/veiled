package net.methanium.veiled.telemetry;

import java.util.Objects;
import java.util.function.LongSupplier;

public final class ShutdownDeadline {
    private final LongSupplier nanos;
    private final long deadline;

    private ShutdownDeadline(LongSupplier nanos, long deadline) {
        this.nanos = nanos;
        this.deadline = deadline;
    }

    public static ShutdownDeadline afterMillis(long timeoutMillis, LongSupplier nanos) {
        Objects.requireNonNull(nanos);
        if (timeoutMillis < 0 || timeoutMillis > Long.MAX_VALUE / 1_000_000L)
            throw new IllegalArgumentException("Invalid shutdown timeout");
        return new ShutdownDeadline(nanos, nanos.getAsLong() + timeoutMillis * 1_000_000L);
    }

    public long remainingNanos() { return Math.max(0, deadline - nanos.getAsLong()); }
    public boolean expired() { return remainingNanos() == 0; }
    public long deadlineNanos() { return deadline; }
}
