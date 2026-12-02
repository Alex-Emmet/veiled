package net.methanium.veiled.infrastructure.world.preparation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticRuntime;
import net.methanium.veiled.infrastructure.world.ResolvedMatchSource;
import net.methanium.veiled.infrastructure.world.WorldLifecycleOwnership;
import net.methanium.veiled.infrastructure.world.WorldPurpose;
import net.methanium.veiled.infrastructure.world.hosting.RuntimeLeaseRegistry;
import net.methanium.veiled.infrastructure.world.runtime.DynamicDimensionBackend;
import net.methanium.veiled.map.runtime.EditorWorldMutationTracker;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.minecraft.server.MinecraftServer;

final class RuntimeRetirements {
    private static final int ADVANCES_PER_TICK = 8;
    private record Retirement(RuntimeMap runtime, CompletableFuture<Void> settled) {}

    private final MinecraftServer server;
    private final RuntimeLeaseRegistry leases;
    private final Consumer<RuntimeMap> cancelPreparation;
    private final RuntimePreparationCoordinator preparations;
    private final RuntimeArtifactResidency artifacts;
    private final Map<String, ResolvedMatchSource> sources;
    private final EditorWorldOwner editors;
    private final DynamicDimensionBackend backend;
    private final WorkSettlements work;
    private final LinkedHashMap<String, Retirement> queued = new LinkedHashMap<>();
    private final Set<String> detached = new HashSet<>();
    private final Map<String, CompletableFuture<Void>> sourceCleanups = new HashMap<>();

    RuntimeRetirements(MinecraftServer server, RuntimeLeaseRegistry leases, Consumer<RuntimeMap> cancelPreparation,
            RuntimePreparationCoordinator preparations, RuntimeArtifactResidency artifacts, Map<String, ResolvedMatchSource> sources,
            EditorWorldOwner editors, DynamicDimensionBackend backend, WorkSettlements work) {
        this.server = server;
        this.leases = leases;
        this.cancelPreparation = cancelPreparation;
        this.preparations = preparations;
        this.artifacts = artifacts;
        this.sources = sources;
        this.editors = editors;
        this.backend = backend;
        this.work = work;
    }

    CompletableFuture<Void> request(RuntimeMap runtime) {
        if (!server.isSameThread()) throw new IllegalStateException("Runtime retirement requires the server thread");
        var lease = leases.require(runtime, runtime.purpose());
        work.beginRetirement(lease.id());
        return queued.computeIfAbsent(lease.id(),
            ignored -> new Retirement(runtime, new CompletableFuture<>())).settled().copy();
    }

    boolean queueSettled() { return queued.isEmpty(); }

    void tickDuringShutdown() {
        backend.tick();
        drainPreparation();
        tick();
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

        preparations.cancelPreparation(runtime);
        preparations.releaseSpatialAcoustics(lease.id());
        artifacts.releaseRuntime(lease.id());
        var detached = preparations.detachPrimaryLobbyPreparation(runtime);
        leases.remove(lease);
        return detached;
    }

    void tick() {
        int allowance = Math.min(ADVANCES_PER_TICK, queued.size());
        while (allowance-- > 0 && !queued.isEmpty()) {
            var id = queued.firstEntry().getKey();
            try {
                if (advance(queued.get(id).runtime())) continue;
            } catch (RuntimeException failure) {
                Veiled.LOGGER.warn("Runtime {} retirement will retry", id, failure);
            }
            queued.putLast(id, queued.get(id));
        }
    }

    boolean advance(RuntimeMap runtime) {
        var lease = leases.require(runtime, runtime.purpose());
        work.beginRetirement(lease.id());
        boolean disposable = lease.ownership() == WorldLifecycleOwnership.DISPOSABLE_RUNTIME;
        if (disposable && !lease.level().players().isEmpty()) {
            String occupants = lease.level().players().stream()
                .map(player -> player.getGameProfile().name() + "/" + player.getUUID())
                .collect(java.util.stream.Collectors.joining(", "));
            throw new IllegalStateException("Runtime world " + runtime.runtimeId()
                + " still contains players [" + occupants + "]");
        }
        if (!detached.contains(lease.id())) {
            cancelPreparation.accept(runtime);
            preparations.retireSpatialPreparation(runtime, !disposable);
            preparations.releaseSpatialAcoustics(lease.id());
            artifacts.releaseRuntime(lease.id());
            if (disposable) AcousticRuntime.release(runtime.level());
            detached.add(lease.id());
            if (disposable) return false;
        }
        if (!preparations.chunksRetired(lease.id())) return false;
        if (!work.settled(lease.id())) return false;
        var source = sources.get(lease.id());
        if (source != null) {
            sourceCleanups.put(lease.id(), artifacts.retireSourceTracked(source));
            sources.remove(lease.id(), source);
        }
        var sourceCleanup = sourceCleanups.get(lease.id());
        if (sourceCleanup != null) {
            if (!sourceCleanup.isDone()) return false;
            sourceCleanup.join();
            sourceCleanups.remove(lease.id());
        }
        if (disposable) {
            if (!backend.advanceDeleteWorld(lease.id())) return false;
            EditorWorldMutationTracker.runtimeReleased(runtime);
            if (lease.purpose() == WorldPurpose.EDIT) editors.released(lease);
        }
        work.forget(lease.id());
        leases.remove(lease);
        detached.remove(lease.id());
        var entry = queued.remove(lease.id());
        if (entry != null) entry.settled().complete(null);
        return true;
    }

    static final class WorkSettlements {
        private record Work(Object owner, CompletableFuture<Void> receipt) {}

        private static final class State {
            final List<Work> pending = new ArrayList<>();
            boolean retiring;

            boolean settled() {
                pending.removeIf(work -> work.receipt().state() == java.util.concurrent.Future.State.SUCCESS);
                for (var work : pending) {
                    if (work.receipt().isDone()) work.receipt().join();
                }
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

        void forget(String runtimeId) {
            if (!settled(runtimeId)) throw new IllegalStateException("Runtime work still pending: " + runtimeId);
            runtimes.remove(runtimeId);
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
