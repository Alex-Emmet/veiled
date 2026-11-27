package net.methanium.veiled.infrastructure.world.preparation;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticRuntime;
import net.methanium.veiled.infrastructure.world.WorldLifecycleOwnership;
import net.methanium.veiled.infrastructure.world.WorldPurpose;
import net.methanium.veiled.infrastructure.world.hosting.MatchWorldOwner;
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
    private final MatchWorldOwner matches;
    private final EditorWorldOwner editors;
    private final DynamicDimensionBackend backend;
    private final LinkedHashMap<String, Retirement> queued = new LinkedHashMap<>();
    private final Set<String> detached = new HashSet<>();

    RuntimeRetirements(MinecraftServer server, RuntimeLeaseRegistry leases, Consumer<RuntimeMap> cancelPreparation,
            RuntimePreparationCoordinator preparations, RuntimeArtifactResidency artifacts, MatchWorldOwner matches,
            EditorWorldOwner editors, DynamicDimensionBackend backend) {
        this.server = server;
        this.leases = leases;
        this.cancelPreparation = cancelPreparation;
        this.preparations = preparations;
        this.artifacts = artifacts;
        this.matches = matches;
        this.editors = editors;
        this.backend = backend;
    }

    CompletableFuture<Void> request(RuntimeMap runtime) {
        if (!server.isSameThread()) throw new IllegalStateException("Runtime retirement requires the server thread");
        var lease = leases.require(runtime, runtime.purpose());
        return queued.computeIfAbsent(lease.id(),
            ignored -> new Retirement(runtime, new CompletableFuture<>())).settled().copy();
    }

    boolean queueSettled() { return queued.isEmpty(); }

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
            matches.releaseSource(lease.id());
            if (disposable) AcousticRuntime.release(runtime.level());
            detached.add(lease.id());
            if (disposable) return false;
        }
        if (!preparations.chunksRetired(lease.id())) return false;
        if (disposable) {
            if (!backend.advanceDeleteWorld(lease.id())) return false;
            EditorWorldMutationTracker.runtimeReleased(runtime);
            if (lease.purpose() == WorldPurpose.EDIT) editors.released(lease);
        }
        leases.remove(lease);
        detached.remove(lease.id());
        var entry = queued.remove(lease.id());
        if (entry != null) entry.settled().complete(null);
        return true;
    }
}
