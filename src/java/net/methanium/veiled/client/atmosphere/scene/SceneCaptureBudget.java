package net.methanium.veiled.client.atmosphere.scene;

import java.util.function.LongSupplier;
import net.methanium.veiled.client.atmosphere.RendererContract;

final class SceneCaptureBudget {
    static final int ACTOR_START_LIMIT = 2 * RendererContract.SCENE_ACTOR_BOUNDS;
    private static final long PUBLICATION_NANOS = 4_000_000;
    private static final long ACTOR_NANOS = 2_000_000;
    private static final long TRANSFER_BYTES = 8L * 1024 * 1024;
    private final LongSupplier clock;
    private final long started;
    private final long cpuNanos;
    private int actorStarts;
    private final Transfer transfer;

    private static final class Transfer {
        private long bytes;

        private Transfer(long bytes) {
            this.bytes = bytes;
        }
    }

    static SceneCaptureBudget forPublication() {
        return new SceneCaptureBudget(System::nanoTime, PUBLICATION_NANOS,
            ACTOR_START_LIMIT, TRANSFER_BYTES);
    }

    SceneCaptureBudget(LongSupplier clock, long cpuNanos, int actorStarts, long transferBytes) {
        this(clock, cpuNanos, actorStarts, new Transfer(transferBytes));
    }

    private SceneCaptureBudget(LongSupplier clock, long cpuNanos, int actorStarts, Transfer transfer) {
        if (cpuNanos < 0 || actorStarts < 0 || transfer.bytes < 0) {
            throw new IllegalArgumentException("Negative capture budget");
        }
        this.clock = clock;
        this.started = clock.getAsLong();
        this.cpuNanos = cpuNanos;
        this.actorStarts = actorStarts;
        this.transfer = transfer;
    }

    SceneCaptureBudget forActors() {
        return new SceneCaptureBudget(clock, ACTOR_NANOS, ACTOR_START_LIMIT, transfer);
    }

    boolean hasCpuTime() {
        return clock.getAsLong() - started < cpuNanos;
    }

    boolean hasActorDiscoveryTime() {
        return clock.getAsLong() - started < cpuNanos / 2;
    }

    boolean tryStartActor() {
        if (actorStarts == 0 || !hasCpuTime()) return false;
        actorStarts--;
        return true;
    }

    boolean reserveTransfer(long bytes) {
        if (bytes < 0 || bytes > transfer.bytes) return false;
        transfer.bytes -= bytes;
        return true;
    }
}
