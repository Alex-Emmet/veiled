package net.methanium.veiled.infrastructure.world.preparation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import java.util.function.LongSupplier;
import java.util.function.Consumer;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.lifecycle.ReleaseState;
import net.methanium.veiled.infrastructure.lifecycle.ReleaseStatus;
import net.methanium.veiled.server.runtime.RetryPolicy;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticRuntime;
import net.methanium.veiled.infrastructure.world.ResolvedMatchSource;
import net.methanium.veiled.infrastructure.world.RetirementStatus;
import net.methanium.veiled.infrastructure.world.RetirementStatus.Blocker;
import net.methanium.veiled.infrastructure.world.RetirementStatus.Stage;
import net.methanium.veiled.infrastructure.world.WorldWorkBudget;
import net.methanium.veiled.infrastructure.world.WorldLifecycleOwnership;
import net.methanium.veiled.infrastructure.world.WorldPurpose;
import net.methanium.veiled.infrastructure.world.hosting.RuntimeLeaseRegistry;
import net.methanium.veiled.infrastructure.world.runtime.DynamicDimensionBackend;
import net.methanium.veiled.map.runtime.EditorWorldMutationTracker;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.minecraft.server.MinecraftServer;

final class RuntimeRetirements {
    private static final int ADVANCES_PER_TICK = 8;
    static final class Admission {
        private final String runtimeId;
        private final CompletableFuture<Void> settled = new CompletableFuture<>();
        private volatile CompletableFuture<Void> attempt = new CompletableFuture<>();
        private volatile ReleaseStatus status;

        Admission(String runtimeId) { this.runtimeId = runtimeId; }

        String runtimeId() { return runtimeId; }
        CompletableFuture<Void> settled() { return settled.copy(); }
        CompletableFuture<Void> attempt() { return attempt.copy(); }
        ReleaseStatus status() { return status; }
    }

    private static final class Retirement {
        final RuntimeMap runtime;
        final Admission admission;
        int attempts = 1;
        Stage stage = Stage.EVACUATING;
        Blocker blocker = Blocker.NONE;
        long firstBlockedTick = -1;
        long lastProgressTick;
        long retryAt;
        Throwable lastFailure;
        boolean preparationReleased;
        CompletableFuture<Void> sourceCleanup;

        Retirement(RuntimeMap runtime, long tick) {
            this.runtime = runtime;
            admission = new Admission(runtime.runtimeId());
            lastProgressTick = tick;
            update(ReleaseState.READY, null);
        }

        void update(ReleaseState state, String blocker) {
            admission.status = new ReleaseStatus(admission.runtimeId(), stage.name(), state, attempts, System.nanoTime(), blocker);
        }

        RetirementStatus status() {
            return new RetirementStatus(runtime.runtimeId(), stage, blocker, firstBlockedTick, lastProgressTick,
                lastFailure == null ? null : lastFailure.getClass().getSimpleName(), admission.status());
        }
    }

    private final MinecraftServer server;
    private final RuntimeLeaseRegistry leases;
    private final Consumer<RuntimeMap> cancelPreparation;
    private final RuntimePreparationCoordinator preparations;
    private final RuntimeArtifactResidency artifacts;
    private final Map<String, ResolvedMatchSource> sources;
    private final EditorWorldOwner editors;
    private final DynamicDimensionBackend backend;
    private final WorkSettlements work;
    private final Map<String, Retirement> retirements = new LinkedHashMap<>();
    private final java.util.SequencedSet<String> queued = new java.util.LinkedHashSet<>();
    private final LongSupplier clock;
    private final long retryDelay;

    RuntimeRetirements(MinecraftServer server, RuntimeLeaseRegistry leases, Consumer<RuntimeMap> cancelPreparation,
            RuntimePreparationCoordinator preparations, RuntimeArtifactResidency artifacts, Map<String, ResolvedMatchSource> sources,
            EditorWorldOwner editors, DynamicDimensionBackend backend, WorkSettlements work) {
        this(server, leases, cancelPreparation, preparations, artifacts, sources, editors, backend, work,
            System::nanoTime, java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(50));
    }

    RuntimeRetirements(MinecraftServer server, RuntimeLeaseRegistry leases, Consumer<RuntimeMap> cancelPreparation,
            RuntimePreparationCoordinator preparations, RuntimeArtifactResidency artifacts, Map<String, ResolvedMatchSource> sources,
            EditorWorldOwner editors, DynamicDimensionBackend backend, WorkSettlements work, LongSupplier clock, long retryDelay) {
        this.server = server;
        this.leases = leases;
        this.cancelPreparation = cancelPreparation;
        this.preparations = preparations;
        this.artifacts = artifacts;
        this.sources = sources;
        this.editors = editors;
        this.backend = backend;
        this.work = work;
        this.clock = clock;
        this.retryDelay = retryDelay;
    }

    Admission admit(RuntimeMap runtime) {
        var retirement = install(runtime);
        queued.add(retirement.admission.runtimeId());
        return retirement.admission;
    }

    private Retirement install(RuntimeMap runtime) {
        if (!server.isSameThread()) throw new IllegalStateException("Runtime retirement requires the server thread");
        var lease = leases.require(runtime, runtime.purpose());
        var previous = retirements.get(lease.id());
        if (previous != null) {
            requireIdentity(previous, runtime);
            return previous;
        }
        var retirement = new Retirement(runtime, server.getTickCount());
        work.beginRetirement(lease.id());
        retirements.put(lease.id(), retirement);
        return retirement;
    }

    boolean queueSettled() { return retirements.isEmpty(); }

    List<RetirementStatus> statuses() {
        return retirements.values().stream().map(Retirement::status).toList();
    }

    void tickDuringShutdown() {
        backend.tick();
        drainPreparation();
        tick(new WorldWorkBudget(clock, java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(2),
            ADVANCES_PER_TICK, ADVANCES_PER_TICK));
    }

    boolean advanceDuringShutdown(RuntimeMap runtime) {
        drainPreparation();
        return advance(runtime);
    }

    private void drainPreparation() {
        preparations.drainChunkSlice();
        artifacts.tick();
    }

    RuntimePreparationCoordinator.DetachedPrimaryPreparation detachPrimaryLobby(RuntimeMap runtime) {
        if (!server.isSameThread()) throw new IllegalStateException("Primary lobby detachment requires the server thread");
        var lease = leases.require(runtime, WorldPurpose.LOBBY);
        if (lease.ownership() != WorldLifecycleOwnership.SERVER_PRIMARY)
            throw new IllegalArgumentException("Detachment requires the primary lobby binding");

        var id = lease.id();
        work.beginRetirement(id);
        cancelPreparation.accept(runtime);
        preparations.releaseSpatialAcoustics(id);
        artifacts.releaseRuntime(id);

        var preparation = preparations.detachPrimaryLobbyPreparation(runtime);
        var retirement = retirements.get(id);
        var cleanup = CompletableFuture.allOf(preparation.cleanup(), work.detach(id));
        if (retirement != null && retirement.sourceCleanup != null) {
            cleanup = CompletableFuture.allOf(cleanup, retirement.sourceCleanup);
        }

        leases.remove(lease);
        queued.remove(id);
        if (retirement != null) {
            retirements.remove(id, retirement);
            cleanup.whenComplete((ignored, failure) -> {
                if (failure == null) release(retirement);
                else {
                    retirement.update(ReleaseState.BLOCKED, failure.toString());
                    retirement.admission.attempt.completeExceptionally(failure);
                }
            });
        }
        return new RuntimePreparationCoordinator.DetachedPrimaryPreparation(cleanup, preparation.otherWorkers());
    }

    void tick(WorldWorkBudget budget) {
        int allowance = Math.min(ADVANCES_PER_TICK, queued.size());
        while (allowance-- > 0 && !queued.isEmpty() && budget.tryProbe()) {
            var id = queued.getFirst();
            if (!advance(retirements.get(id).runtime, budget)) queued.addLast(id);
        }
    }

    boolean advance(RuntimeMap runtime) {
        return advance(runtime, WorldWorkBudget.forPreparation(PreparationLimits.DEFAULT));
    }

    boolean advance(RuntimeMap runtime, WorldWorkBudget budget) {
        var id = runtime.runtimeId();
        var retirement = retirements.get(id);
        if (retirement == null) retirement = install(runtime);
        requireIdentity(retirement, runtime);
        if (retirement.admission.status.state() == ReleaseState.BLOCKED) return false;
        if (retirement.admission.status.state() == ReleaseState.RETRYABLE_FAILURE) {
            if (clock.getAsLong() - retirement.retryAt < 0) return false;
            retirement.attempts++;
            retirement.admission.attempt = new CompletableFuture<>();
            retirement.update(ReleaseState.READY, null);
        }

        try {
            var lease = leases.require(runtime, runtime.purpose());
            work.beginRetirement(id);
            if (!advance(retirement, lease, budget)) return false;
        } catch (RuntimeException failure) {
            var lease = leases.get(id);
            if (lease == null || lease.level() != runtime.level()) {
                return fail(retirement, Blocker.FOREIGN_IDENTITY, failure);
            }
            return fail(retirement, switch (retirement.stage) {
                case RELEASING_SOURCE -> Blocker.SOURCE_DISPOSAL;
                case RELEASING_STORAGE -> Blocker.STORAGE_RELEASE;
                case PREPARING_LEVEL_FLUSH, UNREGISTERING_LEVEL, CLOSING_LEVEL -> Blocker.LEVEL_CLOSE;
                default -> Blocker.WORK_FAILED;
            }, failure);
        }

        work.forget(id);
        retirements.remove(id, retirement);
        queued.remove(id);
        release(retirement);
        return true;
    }

    private static void requireIdentity(Retirement retirement, RuntimeMap runtime) {
        if (retirement.runtime.level() != runtime.level() || retirement.runtime.purpose() != runtime.purpose()) {
            throw new IllegalStateException("Retirement runtime identity changed: " + runtime.runtimeId());
        }
    }

    private static void release(Retirement retirement) {
        retirement.update(ReleaseState.RELEASED, null);
        retirement.admission.attempt.complete(null);
        retirement.admission.settled.complete(null);
    }

    private boolean advance(Retirement retirement, net.methanium.veiled.infrastructure.world.WorldLease lease,
            WorldWorkBudget budget) {
        var runtime = retirement.runtime;
        var id = lease.id();
        boolean disposable = lease.ownership() == WorldLifecycleOwnership.DISPOSABLE_RUNTIME;
        if (disposable && !lease.level().players().isEmpty()) return waitFor(retirement, Stage.EVACUATING, Blocker.OCCUPANTS);

        if (retirement.admission.status.state() == ReleaseState.READY) retirement.update(ReleaseState.RUNNING, null);
        if (!retirement.preparationReleased) {
            progressStage(retirement, Stage.RELEASING_PREPARATION);
            cancelPreparation.accept(runtime);
            if (!preparations.retireSpatialPreparation(runtime, !disposable)) {
                return waitFor(retirement, Stage.RELEASING_PREPARATION, Blocker.WORK_PENDING);
            }
            preparations.releaseSpatialAcoustics(id);
            artifacts.releaseRuntime(id);
            if (disposable) AcousticRuntime.release(runtime.level());
            retirement.preparationReleased = true;
            if (disposable) return false;
        }
        if (!preparations.chunksRetired(id)) return waitFor(retirement, Stage.RELEASING_PREPARATION, Blocker.CHUNK_RETIREMENT);

        if (!work.settled(id)) {
            var failure = work.failure(id);
            waitFor(retirement, Stage.WAITING_FOR_WORK, failure == null ? Blocker.WORK_PENDING : Blocker.WORK_FAILED);
            return failure == null ? false : fail(retirement, Blocker.WORK_FAILED, failure);
        }

        var source = sources.get(id);
        if (source != null) {
            waitFor(retirement, Stage.RELEASING_SOURCE, Blocker.SOURCE_DISPOSAL);
            retirement.sourceCleanup = artifacts.retireSourceTracked(source);
            sources.remove(id, source);
        }
        var sourceCleanup = retirement.sourceCleanup;
        if (sourceCleanup != null) {
            waitFor(retirement, Stage.RELEASING_SOURCE, Blocker.SOURCE_DISPOSAL);
            if (!sourceCleanup.isDone()) return false;
            if (sourceCleanup.state() != Future.State.SUCCESS) {
                return fail(retirement, Blocker.SOURCE_DISPOSAL, receiptFailure(sourceCleanup));
            }
            retirement.sourceCleanup = null;
        }
        if (disposable) {
            var stage = backend.retirementStage(id);
            if (stage == DynamicDimensionBackend.RetirementStage.SOURCE_SNAPSHOT)
                return waitFor(retirement, Stage.WAITING_FOR_WORK, Blocker.SOURCE_SNAPSHOT);
            progressStage(retirement, backendStage(stage));
            if (!backend.advanceDeleteWorld(id, budget)) {
                var remaining = backendStage(backend.retirementStage(id));
                return waitFor(retirement, remaining,
                    remaining == Stage.RELEASING_STORAGE ? Blocker.STORAGE_RELEASE : Blocker.NONE);
            }

            EditorWorldMutationTracker.runtimeReleased(runtime);
            if (lease.purpose() == WorldPurpose.EDIT) editors.released(lease);
        }
        leases.remove(lease);
        return true;
    }

    private static Stage backendStage(DynamicDimensionBackend.RetirementStage stage) {
        return switch (stage) {
            case PREPARING_FLUSH -> Stage.PREPARING_LEVEL_FLUSH;
            case ATTACHED -> Stage.UNREGISTERING_LEVEL;
            case UNREGISTERED -> Stage.CLOSING_LEVEL;
            case STORAGE -> Stage.RELEASING_STORAGE;
            case SOURCE_SNAPSHOT -> Stage.WAITING_FOR_WORK;
        };
    }

    private boolean waitFor(Retirement retirement, Stage stage, Blocker blocker) {
        progressStage(retirement, stage);
        if (blocker != retirement.blocker) {
            retirement.blocker = blocker;
            retirement.firstBlockedTick = blocker == Blocker.NONE ? -1 : server.getTickCount();
        }
        var state = blocker == Blocker.NONE ? ReleaseState.RUNNING : ReleaseState.WAITING_FOR_DEPENDENCIES;
        var reason = blocker == Blocker.NONE ? null : blocker.name();
        if (retirement.admission.status.state() != state || !java.util.Objects.equals(reason, retirement.admission.status.blocker())) {
            retirement.update(state, reason);
        }
        return false;
    }

    private void progressStage(Retirement retirement, Stage stage) {
        if (stage == retirement.stage) return;
        retirement.stage = stage;
        retirement.lastProgressTick = server.getTickCount();
        retirement.update(ReleaseState.RUNNING, null);
    }

    private boolean fail(Retirement retirement, Blocker blocker, Throwable failure) {
        waitFor(retirement, retirement.stage, blocker);
        boolean retryable = failure instanceof DynamicDimensionBackend.RetryableRetirementFailure;
        retirement.lastFailure = failure;
        retirement.update(retryable ? ReleaseState.RETRYABLE_FAILURE : ReleaseState.BLOCKED, failure.toString());
        retirement.admission.attempt.completeExceptionally(failure);
        if (!retryable || RetryPolicy.shouldLog(retirement.attempts, 0, 0)) {
            Veiled.LOGGER.warn("Runtime {} retirement stalled at {}", retirement.runtime.runtimeId(), blocker, failure);
        }
        retirement.retryAt = clock.getAsLong() + retryDelay * RetryPolicy.ancillaryDelay(retirement.attempts - 1);
        return false;
    }

    private static Throwable receiptFailure(CompletableFuture<Void> receipt) {
        return receipt.state() == Future.State.CANCELLED
            ? new java.util.concurrent.CancellationException("Runtime ownership receipt cancelled") : receipt.exceptionNow();
    }

    static final class WorkSettlements {
        private record Work(Object owner, CompletableFuture<Void> receipt) {}

        private static final class State {
            final List<Work> pending = new ArrayList<>();
            boolean retiring;

            boolean settled() {
                pending.removeIf(work -> work.receipt().state() == java.util.concurrent.Future.State.SUCCESS);
                return pending.isEmpty();
            }
        }

        private final MinecraftServer server;
        private final Map<String, State> runtimes = new HashMap<>();
        private boolean stopping;

        WorkSettlements(MinecraftServer server) {
            this.server = server;
        }

        void requireAccepting(String runtimeId) {
            requireOwner();
            var state = runtimes.get(runtimeId);
            if (stopping || state != null && state.retiring)
                throw new IllegalStateException("Runtime work admission closed: " + runtimeId);
        }

        void retain(String runtimeId, Object owner, CompletableFuture<Void> receipt) {
            requireAccepting(runtimeId);
            var state = runtimes.computeIfAbsent(runtimeId, ignored -> new State());
            state.settled();
            state.pending.add(new Work(owner, receipt));
        }

        void beginRetirement(String runtimeId) {
            requireOwner();
            runtimes.computeIfAbsent(runtimeId, ignored -> new State()).retiring = true;
        }

        boolean settled(String runtimeId) {
            requireOwner();
            var state = runtimes.get(runtimeId);
            return state == null || state.settled();
        }

        Throwable failure(String runtimeId) {
            requireOwner();
            var state = runtimes.get(runtimeId);
            if (state == null) return null;
            return state.pending.stream().map(Work::receipt)
                .filter(receipt -> receipt.state() == Future.State.FAILED || receipt.state() == Future.State.CANCELLED)
                .findFirst().map(RuntimeRetirements::receiptFailure).orElse(null);
        }

        void forget(String runtimeId) {
            if (!settled(runtimeId)) throw new IllegalStateException("Runtime work still pending: " + runtimeId);
            runtimes.remove(runtimeId);
        }

        CompletableFuture<Void> detach(String runtimeId) {
            requireOwner();
            var state = runtimes.get(runtimeId);
            var receipt = CompletableFuture.allOf(state.pending.stream()
                .map(Work::receipt).toArray(CompletableFuture[]::new));
            runtimes.remove(runtimeId, state);
            return receipt;
        }

        void beginShutdown() {
            requireOwner();
            stopping = true;
        }

        boolean allSettled() {
            requireOwner();
            boolean settled = true;
            for (var state : runtimes.values()) settled &= state.settled();
            return settled;
        }

        private void requireOwner() {
            if (!server.isSameThread()) throw new IllegalStateException("Runtime work settlement requires the server thread");
        }
    }
}
