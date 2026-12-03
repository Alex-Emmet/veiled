package net.methanium.veiled.infrastructure.world.hosting;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.infrastructure.world.WorldLease;
import net.methanium.veiled.infrastructure.world.WorldPurpose;
import net.methanium.veiled.infrastructure.world.WorldSource;
import net.methanium.veiled.infrastructure.world.runtime.DynamicDimensionBackend;
import net.methanium.veiled.infrastructure.world.storage.IoProgress;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.server.runtime.ServerThreadExecutor;
import net.minecraft.server.MinecraftServer;

public final class RuntimeWorldAcquisition {
    private final MinecraftServer server;
    private final java.util.concurrent.Executor serverTasks;
    private final DynamicDimensionBackend backend;
    private final RuntimeLeaseRegistry leases;

    public RuntimeWorldAcquisition(MinecraftServer server, DynamicDimensionBackend backend, RuntimeLeaseRegistry leases) {
        this.server = server;
        this.serverTasks = ServerThreadExecutor.duringShutdown(server);
        this.backend = backend;
        this.leases = leases;
    }

    public CompletableFuture<RuntimeMap> acquire(String id, WorldPurpose purpose, UUID owner, MapDefinition map, WorldSource source) {
        return acquire(id, purpose, owner, map, source, ignored -> {});
    }

    public CompletableFuture<RuntimeMap> acquire(String id, WorldPurpose purpose, UUID owner, MapDefinition map,
            WorldSource source, java.util.function.Consumer<IoProgress> progress) {
        return acquireOwned(id, purpose, owner, map, source, progress).result();
    }

    public record Acquisition(CompletableFuture<RuntimeMap> result, CompletableFuture<Void> quiesced,
            CompletableFuture<Void> settled) {}

    public Acquisition acquireOwned(String id, WorldPurpose purpose, UUID owner, MapDefinition map,
            WorldSource source, java.util.function.Consumer<IoProgress> progress) {
        // Lease maps are server-thread confined, regardless of the backend's completion thread.
        if (!server.isSameThread()) {
            throw new IllegalStateException("World host mutation outside server thread");
        }
        if (leases.contains(id)) throw new IllegalStateException("World already leased: " + id);
        var clone = backend.cloneWorldOwned(source, id, progress);
        var rollback = new CompletableFuture<Void>();
        var result = clone.result().thenApplyAsync(level -> {
            WorldLease lease = new WorldLease(id, purpose, owner, map.worldTemplateId(), level);
            boolean leaseInstalled = false;
            try {
                leases.install(lease);
                leaseInstalled = true;
                if (purpose == WorldPurpose.LOBBY && !map.verticalBounds().equals(map.verticalBounds().clampedTo(level.getMinY(), level.getMaxY())))
                    throw new IllegalArgumentException("Lobby compiled bounds exceed dimension stem");
                MapDefinition bounded = new MapDefinition(map.schemaVersion(), map.id(), map.displayName(), map.worldTemplateId(),
                    map.playArea(), map.verticalBounds().clampedTo(level.getMinY(), level.getMaxY()), map.daySpawn(),
                    map.playerSlots(), map.executionPositions(), map.gameDefaults(), map.revision(), map.meetingArea(), map.cartography(), map.artifactRevision(), map.kind(), map.spatial(), map.panorama(), map.paths(), map.boundaryCompilerVersion());
                return new RuntimeMap(bounded, id, level, purpose);
            } catch (RuntimeException failure) {
                if (leaseInstalled) {
                    try { leases.remove(lease); }
                    catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
                }
                try {
                    backend.rollbackCloneTracked(id, level).whenComplete((ignored, cleanup) -> {
                        if (cleanup == null) rollback.complete(null);
                        else rollback.completeExceptionally(cleanup);
                    });
                } catch (RuntimeException cleanup) {
                    rollback.completeExceptionally(cleanup);
                    failure.addSuppressed(cleanup);
                }
                throw failure;
            }
        }, serverTasks);
        var quiesced = result.handle((runtime, failure) -> {
            if (runtime != null || clone.result().isCompletedExceptionally()) rollback.complete(null);
            return (Void) null;
        });
        return new Acquisition(result, CompletableFuture.allOf(clone.quiesced(), quiesced),
            CompletableFuture.allOf(clone.settled(), rollback));
    }

}
