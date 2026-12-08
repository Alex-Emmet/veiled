package net.methanium.veiled.client.atmosphere.scene;

import java.util.function.LongSupplier;
import net.methanium.veiled.client.atmosphere.RendererContract;
import net.methanium.veiled.client.atmosphere.ShaderGpuTimings;

final class SceneCaptureBudget {
    enum Phase { TERRAIN_DISCOVERY, MODEL_PUBLICATION, TERRAIN_CAPTURE, UPLOAD, LANTERN, ACTOR_CAPTURE, ACTOR_UPLOAD }

    static final int ACTOR_START_LIMIT = 2 * RendererContract.SCENE_ACTOR_BOUNDS;
    private static final long PUBLICATION_NANOS = 4_000_000;
    private static final long ACTOR_NANOS = 2_000_000;
    private static final long TRANSFER_BYTES = 8L * 1024 * 1024;
    private final LongSupplier clock;
    private final long started;
    private final long cpuNanos;
    private int actorStarts;
    private final Transfer transfer;
    private final Profile profile;

    private static final class Profile {
        final long[] phaseNanos = new long[Phase.values().length];
        Phase crossingPhase;
        int phases, actorsAdmitted, actorsNotAdmitted, transferDenied;
        long bytesReserved, bytesSubmitted, actorBytesUnconfirmed;
    }

    private static final class Transfer {
        private long bytes;

        private Transfer(long bytes) {
            this.bytes = bytes;
        }
    }

    static SceneCaptureBudget forPublication() {
        return forPublication(null);
    }

    static SceneCaptureBudget forPublication(ShaderGpuTimings.Capture capture) {
        if (capture != null) capture.admission(PUBLICATION_NANOS, ACTOR_START_LIMIT, TRANSFER_BYTES);
        return new SceneCaptureBudget(System::nanoTime, PUBLICATION_NANOS, ACTOR_START_LIMIT,
            new Transfer(TRANSFER_BYTES), capture == null ? null : new Profile());
    }

    SceneCaptureBudget(LongSupplier clock, long cpuNanos, int actorStarts, long transferBytes) {
        this(clock, cpuNanos, actorStarts, new Transfer(transferBytes), null);
    }

    private SceneCaptureBudget(LongSupplier clock, long cpuNanos, int actorStarts, Transfer transfer, Profile profile) {
        if (cpuNanos < 0 || actorStarts < 0 || transfer.bytes < 0) {
            throw new IllegalArgumentException("Negative capture budget");
        }
        this.clock = clock;
        this.started = clock.getAsLong();
        this.cpuNanos = cpuNanos;
        this.actorStarts = actorStarts;
        this.transfer = transfer;
        this.profile = profile;
    }

    SceneCaptureBudget forActors() {
        return new SceneCaptureBudget(clock, ACTOR_NANOS, ACTOR_START_LIMIT, transfer, profile);
    }

    boolean hasCpuTime() {
        return clock.getAsLong() - started < cpuNanos;
    }

    boolean hasActorDiscoveryTime() {
        return clock.getAsLong() - started < cpuNanos / 2;
    }

    boolean tryStartActor() {
        if (actorStarts == 0 || !hasCpuTime()) {
            if (profile != null) profile.actorsNotAdmitted++;
            return false;
        }
        actorStarts--;
        if (profile != null) profile.actorsAdmitted++;
        return true;
    }

    boolean reserveTransfer(long bytes) {
        if (bytes < 0 || bytes > transfer.bytes) {
            if (profile != null) profile.transferDenied++;
            return false;
        }
        transfer.bytes -= bytes;
        if (profile != null) profile.bytesReserved += bytes;
        return true;
    }

    long startPhase() {
        return profile == null ? -1 : elapsedNanos();
    }

    void endPhase(Phase phase, long start) {
        if (start < 0) return;

        long end = elapsedNanos();
        profile.phases |= 1 << phase.ordinal();
        profile.phaseNanos[phase.ordinal()] += end - start;
        if (profile.crossingPhase == null && start <= cpuNanos && end > cpuNanos) profile.crossingPhase = phase;
    }

    private long elapsedNanos() {
        return Math.max(0L, clock.getAsLong() - started);
    }

    void submitted(long bytes) {
        if (profile != null) profile.bytesSubmitted += bytes;
    }

    void actorUpload(long bytes, boolean complete) {
        if (profile == null) return;

        if (complete) profile.bytesSubmitted += bytes;
        else profile.actorBytesUnconfirmed += bytes;
    }

    void record(ShaderGpuTimings.Capture capture, boolean complete, String status) {
        long elapsed = elapsedNanos();
        capture.completion(elapsed, cpuNanos, Math.max(0L, elapsed - cpuNanos),
            profile.crossingPhase == null ? null : profile.crossingPhase.name(), complete, profile.actorsAdmitted,
            profile.actorsNotAdmitted, profile.transferDenied, profile.bytesReserved, profile.bytesSubmitted,
            profile.actorBytesUnconfirmed, status);
        for (var phase : Phase.values()) {
            if ((profile.phases & (1 << phase.ordinal())) != 0) capture.phase(phase.name(), profile.phaseNanos[phase.ordinal()]);
        }
    }
}
