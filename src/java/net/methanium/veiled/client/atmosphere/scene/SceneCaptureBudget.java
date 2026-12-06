package net.methanium.veiled.client.atmosphere.scene;

import java.util.function.LongSupplier;
import net.methanium.veiled.client.atmosphere.RendererContract;

final class SceneCaptureBudget {
    static final int ACTOR_START_LIMIT = 2 * RendererContract.SCENE_ACTOR_BOUNDS;
    private static final long PUBLICATION_NANOS = 4_000_000;
    private static final long TRANSFER_BYTES = 8L * 1024 * 1024;
    private final LongSupplier clock;
    private final long started;
    private final long cpuNanos;
    private int actorStarts;
    private long transferBytes;

    static SceneCaptureBudget forPublication() {
        return new SceneCaptureBudget(System::nanoTime, PUBLICATION_NANOS,
            ACTOR_START_LIMIT, TRANSFER_BYTES);
    }

    SceneCaptureBudget(LongSupplier clock, long cpuNanos, int actorStarts, long transferBytes) {
        if (cpuNanos < 0 || actorStarts < 0 || transferBytes < 0) {
            throw new IllegalArgumentException("Negative capture budget");
        }
        this.clock = clock;
        this.started = clock.getAsLong();
        this.cpuNanos = cpuNanos;
        this.actorStarts = actorStarts;
        this.transferBytes = transferBytes;
    }

    boolean hasCpuTime() {
        return clock.getAsLong() - started < cpuNanos;
    }

    boolean tryStartActor() {
        if (actorStarts == 0 || !hasCpuTime()) return false;
        actorStarts--;
        return true;
    }

    boolean reserveTransfer(long bytes) {
        if (bytes < 0 || bytes > transferBytes) return false;
        transferBytes -= bytes;
        return true;
    }
}
