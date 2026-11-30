package net.methanium.veiled.infrastructure.navigation.search;

import java.util.concurrent.CancellationException;
import java.util.function.LongSupplier;

public final class NavigationDeadline {
    private static final NavigationDeadline COUNT_ONLY = new NavigationDeadline(() -> 0, Long.MAX_VALUE, () -> {
        if (Thread.currentThread().isInterrupted()) throw new CancellationException("Navigation search cancelled");
    });

    private final LongSupplier clock;
    private final long started;
    private final long allowance;
    private final Runnable checkpoint;
    private long work;

    public NavigationDeadline(LongSupplier clock, long allowance, Runnable checkpoint) {
        if (allowance <= 0) throw new IllegalArgumentException("Non-positive navigation allowance");
        this.clock = clock;
        this.started = clock.getAsLong();
        this.allowance = allowance;
        this.checkpoint = checkpoint;
    }

    public static NavigationDeadline countOnly() { return COUNT_ONLY; }

    public boolean canStartStep() {
        checkpoint.run();
        return clock.getAsLong() - started < allowance;
    }

    public Runnable checkpoint() { return checkpoint; }

    public void recordWork(int units) {
        if (this != COUNT_ONLY) work += units;
    }

    public long work() { return work; }

    public long overshoot() { return Math.max(0, clock.getAsLong() - started - allowance); }
}
