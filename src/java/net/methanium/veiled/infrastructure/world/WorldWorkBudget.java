package net.methanium.veiled.infrastructure.world;

import java.util.Objects;
import java.util.function.LongSupplier;
import net.methanium.veiled.infrastructure.world.preparation.PreparationLimits;

public final class WorldWorkBudget {
    private final LongSupplier clock;
    private final long started;
    private final long nanos;
    private int probes;
    private int actions;

    public WorldWorkBudget(LongSupplier clock, long nanos, int probes, int actions) {
        if (nanos <= 0 || probes <= 0 || actions <= 0) throw new IllegalArgumentException("Positive world work limits required");
        this.clock = Objects.requireNonNull(clock);
        this.started = clock.getAsLong();
        this.nanos = nanos;
        this.probes = probes;
        this.actions = actions;
    }

    public static WorldWorkBudget forPreparation(PreparationLimits limits) {
        return new WorldWorkBudget(System::nanoTime, Math.max(limits.chunkNanosPerTick(), limits.borderNanosPerTick()),
            Math.max(limits.borderBlocksPerTick(), limits.chunkCandidateBudget()),
            Math.max(limits.borderBlocksPerTick(), limits.chunkReleasesPerTick()));
    }

    public long remainingNanos() { return Math.max(0, nanos - (clock.getAsLong() - started)); }
    public boolean withinTime() { return remainingNanos() > 0; }
    public boolean canProbe() { return probes > 0 && withinTime(); }

    public boolean tryProbe() {
        if (!canProbe()) return false;
        probes--;
        return true;
    }

    public boolean tryAction() {
        if (actions == 0 || !withinTime()) return false;
        actions--;
        return true;
    }
}
