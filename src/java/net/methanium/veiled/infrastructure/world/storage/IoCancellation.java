package net.methanium.veiled.infrastructure.world.storage;

import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

public final class IoCancellation {
    private final AtomicBoolean requested = new AtomicBoolean();
    private final BooleanSupplier external;
    private final java.util.function.Consumer<IoProgress> progress;
    private final java.util.Map<String, Long> completed = new java.util.HashMap<>();

    public IoCancellation() { this(() -> false); }

    public IoCancellation(BooleanSupplier external) { this(external, ignored -> {}); }

    public IoCancellation(BooleanSupplier external, java.util.function.Consumer<IoProgress> progress) {
        this.external = java.util.Objects.requireNonNull(external);
        this.progress = java.util.Objects.requireNonNull(progress);
    }

    public void report(String operation, IoProgress.State state) {
        progress.accept(new IoProgress(operation, IoProgress.Unit.NONE, 0, 0, state));
    }

    public void advance(String operation, IoProgress.Unit unit, long amount) {
        long value = completed.merge(operation + "/" + unit, amount, Math::addExact);
        progress.accept(new IoProgress(operation, unit, value, 0, IoProgress.State.RUNNING));
    }

    public void request() { requested.set(true); }

    public boolean requested() { return requested.get() || Thread.currentThread().isInterrupted() || external.getAsBoolean(); }

    public void check() {
        if (requested()) throw new CancellationException("World I/O cancelled");
    }
}
