package net.methanium.veiled.client.performance;

import java.util.Objects;
import java.util.function.LongSupplier;

public final class WorkSlice {
    private final int maximumUnits;
    private final long maximumNanos;
    private final LongSupplier clock;
    private final long started;
    private int used;

    public WorkSlice(int maximumUnits, long maximumNanos, LongSupplier clock) {
        if (maximumUnits <= 0 || maximumNanos <= 0) throw new IllegalArgumentException("Work budgets must be positive");
        this.maximumUnits = maximumUnits;
        this.maximumNanos = maximumNanos;
        this.clock = Objects.requireNonNull(clock);
        this.started = clock.getAsLong();
    }

    public boolean tryAcquire() {
        if (used >= maximumUnits || used != 0 && clock.getAsLong() - started >= maximumNanos) return false;
        used++;
        return true;
    }
}
