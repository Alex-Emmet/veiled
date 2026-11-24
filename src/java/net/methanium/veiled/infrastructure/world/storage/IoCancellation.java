package net.methanium.veiled.infrastructure.world.storage;

import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

public final class IoCancellation {
    private final AtomicBoolean requested = new AtomicBoolean();
    private final BooleanSupplier external;

    public IoCancellation() { this(() -> false); }

    public IoCancellation(BooleanSupplier external) { this.external = java.util.Objects.requireNonNull(external); }

    public void request() { requested.set(true); }

    public boolean requested() { return requested.get() || Thread.currentThread().isInterrupted() || external.getAsBoolean(); }

    public void check() {
        if (requested()) throw new CancellationException("World I/O cancelled");
    }
}
