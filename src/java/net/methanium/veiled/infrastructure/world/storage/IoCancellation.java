package net.methanium.veiled.infrastructure.world.storage;

import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;

public final class IoCancellation {
    private final AtomicBoolean requested = new AtomicBoolean();

    public void request() { requested.set(true); }

    public boolean requested() { return requested.get() || Thread.currentThread().isInterrupted(); }

    public void check() {
        if (requested()) throw new CancellationException("World I/O cancelled");
    }
}
