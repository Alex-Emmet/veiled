package net.methanium.veiled.client.atmosphere.scene;

import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.methanium.veiled.client.atmosphere.RendererContract;
import net.methanium.veiled.client.atmosphere.ShaderGpuTimings;

final class SceneCaptureBudget {
    record CpuBudgetSample(long elapsedNanos, long limitNanos, long overshootNanos) {}

    enum Phase {
        TERRAIN_DISCOVERY, MODEL_PUBLICATION, TERRAIN_CAPTURE, TERRAIN_SPRITE_CAPTURE,
        ACTOR_DISCOVERY, ACTOR_CAPTURE, ACTOR_SPRITE_COPY, UPLOAD, LANTERN
    }

    private static final long PUBLICATION_NANOS = 4_000_000;
    private static final long TRANSFER_BYTES = 8L * 1024 * 1024;
    private final LongSupplier clock;
    private final long started;
    private final long cpuNanos;
    private final long[] phaseNanos;
    private int actorStarts;
    private long transferBytes;
    private Phase crossingPhase;
    private int phases, actorsAdmitted, actorsNotAdmitted, transferDenied;
    private long bytesReserved, bytesSubmitted, actorBytesUnconfirmed;

    static void publish(ShaderGpuTimings.Capture capture, Predicate<SceneCaptureBudget> operation, Supplier<String> status) {
        if (capture != null) capture.admission(PUBLICATION_NANOS, RendererContract.SCENE_ACTOR_BOUNDS, TRANSFER_BYTES);
        var budget = new SceneCaptureBudget(System::nanoTime, PUBLICATION_NANOS,
            RendererContract.SCENE_ACTOR_BOUNDS, TRANSFER_BYTES, capture != null);
        boolean complete = false;
        try {
            complete = operation.test(budget);
        } finally {
            if (capture != null) budget.record(capture, budget.sample(), complete, status.get());
        }
    }

    SceneCaptureBudget(LongSupplier clock, long cpuNanos, int actorStarts, long transferBytes) {
        this(clock, cpuNanos, actorStarts, transferBytes, false);
    }

    SceneCaptureBudget(LongSupplier clock, long cpuNanos, int actorStarts, long transferBytes, boolean profile) {
        if (cpuNanos < 0 || actorStarts < 0 || transferBytes < 0) {
            throw new IllegalArgumentException("Negative capture budget");
        }
        this.clock = clock;
        this.started = clock.getAsLong();
        this.cpuNanos = cpuNanos;
        this.actorStarts = actorStarts;
        this.transferBytes = transferBytes;
        this.phaseNanos = profile ? new long[Phase.values().length] : null;
    }

    boolean hasCpuTime() {
        return clock.getAsLong() - started < cpuNanos;
    }

    boolean tryStartActor() {
        if (actorStarts == 0 || !hasCpuTime()) {
            if (profiling()) actorsNotAdmitted++;
            return false;
        }
        actorStarts--;
        if (profiling()) actorsAdmitted++;
        return true;
    }

    boolean reserveTransfer(long bytes) {
        if (bytes < 0 || bytes > transferBytes) {
            if (profiling()) transferDenied++;
            return false;
        }
        transferBytes -= bytes;
        if (profiling()) bytesReserved += bytes;
        return true;
    }

    boolean profiling() {
        return phaseNanos != null;
    }

    long elapsedNanos() {
        return Math.max(0L, clock.getAsLong() - started);
    }

    long remainingNanos() {
        return Math.max(0L, cpuNanos - elapsedNanos());
    }

    CpuBudgetSample sample() {
        long elapsed = elapsedNanos();
        return new CpuBudgetSample(elapsed, cpuNanos, Math.max(0L, elapsed - cpuNanos));
    }

    long startPhase() {
        return profiling() ? elapsedNanos() : -1;
    }

    void endPhase(Phase phase, long start) {
        if (start < 0) return;

        long end = elapsedNanos();
        phases |= 1 << phase.ordinal();
        phaseNanos[phase.ordinal()] += Math.max(0L, end - start);
        if (crossingPhase == null && start <= cpuNanos && end > cpuNanos) crossingPhase = phase;
    }

    Phase crossingPhase() {
        return crossingPhase;
    }

    long phaseNanos(Phase phase) {
        return profiling() ? phaseNanos[phase.ordinal()] : 0;
    }

    long bytesReserved() {
        return bytesReserved;
    }

    void actorUpload(long before, boolean complete) {
        long bytes = bytesReserved - before;
        if (complete) bytesSubmitted += bytes;
        else actorBytesUnconfirmed += bytes;
    }

    void submitted(long bytes) {
        if (profiling()) bytesSubmitted += bytes;
    }

    void record(ShaderGpuTimings.Capture capture, CpuBudgetSample sample, boolean complete, String status) {
        capture.completion(sample.elapsedNanos(), sample.limitNanos(), sample.overshootNanos(),
            crossingPhase == null ? null : crossingPhase.name(), complete, actorsAdmitted, actorsNotAdmitted,
            transferDenied, bytesReserved, bytesSubmitted, actorBytesUnconfirmed, status);
        for (var phase : Phase.values()) {
            if ((phases & (1 << phase.ordinal())) != 0) capture.phase(phase.name(), phaseNanos(phase));
        }
    }
}
