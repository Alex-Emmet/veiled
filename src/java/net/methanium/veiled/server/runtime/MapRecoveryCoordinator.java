package net.methanium.veiled.server.runtime;

import java.util.concurrent.Executor;
import net.methanium.veiled.server.*;

import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.persistence.DeletionRecoveryReport;
import net.methanium.veiled.map.persistence.MapDeletionRecovery;
import net.methanium.veiled.map.persistence.MapDeletionTransactionStore;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.persistence.MapSaveRecovery;
import net.methanium.veiled.map.persistence.MapSaveTransactionStore;
import net.methanium.veiled.map.persistence.MapStorageCoordinator;
import net.methanium.veiled.map.persistence.MapStore;

import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.world.api.RecoveryWorlds;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.minecraft.server.MinecraftServer;

public final class MapRecoveryCoordinator implements net.methanium.veiled.map.publication.ReservedPublicationRecovery {
    private final MinecraftServer server;
    private final Executor serverTasks;
    private final MapRepository maps;
    private final WorldTemplateStore templateStore;
    private final AcousticArtifactStore acousticArtifacts;
    private final MapDeletionTransactionStore deletionTransactions;
    private final MapSaveTransactionStore mapSaveTransactions;
    private final RecoveryWorlds worldHost;
    private final MapStorageCoordinator mapStorage;
    private final MapSaveRecovery recovery;

    public MapRecoveryCoordinator(MinecraftServer server, MapRepository maps, WorldTemplateStore templateStore,
            AcousticArtifactStore acousticArtifacts, MapDeletionTransactionStore deletionTransactions,
            MapSaveTransactionStore mapSaveTransactions, RecoveryWorlds worldHost, MapStorageCoordinator mapStorage, MapSaveRecovery recovery) {
        this.server = server;
        this.serverTasks = ServerThreadExecutor.duringShutdown(server);
        this.maps = maps; this.templateStore = templateStore; this.acousticArtifacts = acousticArtifacts;
        this.deletionTransactions = deletionTransactions; this.mapSaveTransactions = mapSaveTransactions;
        this.worldHost = worldHost; this.mapStorage = mapStorage; this.recovery = recovery;
    }

    private record DeletionRecoveryResult(MapStore.LoadedMaps metadata, DeletionRecoveryReport report) {}

    private DeletionRecoveryResult recoverDeletionsDetached(String mapId) throws java.io.IOException {
        var detached = maps.detachedCopy();
        var metadata = detached.loadDetached();
        try {
            var report = new MapDeletionRecovery(detached, templateStore, acousticArtifacts, deletionTransactions,
                mapSaveTransactions, worldHost.artifactPins()).recover(mapId, maps.retainedDeletions());
            return new DeletionRecoveryResult(metadata, report);
        } catch (RuntimeException | Error failure) {
            metadata.draftBackings().values().forEach(net.methanium.veiled.map.cartography.model.CartographyReadLease::retire);
            throw failure;
        }
    }

    private void installDeletionRecovery(DeletionRecoveryResult result) {
        maps.installDeletionRecovery(result.report());
        maps.installLoaded(result.metadata());
        for (var artifact : result.report().invalidated())
            worldHost.invalidatePublishedAcoustics(artifact.templateId(), artifact.revision());
    }

    public java.util.concurrent.CompletableFuture<DeletionRecoveryReport> recoverDeletionReserved(
            MapStorageCoordinator.Reservation reservation, String mapId) {
        return mapStorage.submit(reservation, () -> recoverDeletionsDetached(mapId)).thenApplyAsync(result -> {
            installDeletionRecovery(result);
            return result.report();
        }, serverTasks);
    }

    public void recoverMapDeletions() {
        var reservation = mapStorage.reserve();
        try {
            var result = mapStorage.submit(reservation, () -> recoverDeletionsDetached(null));
            server.managedBlock(result::isDone);
            installDeletionRecovery(result.join());
        } finally {
            try { worldHost.invalidateTemplateAvailability(); }
            finally { reservation.close(); }
        }
    }

    public java.util.concurrent.CompletableFuture<Void> recoverReserved(net.methanium.veiled.map.persistence.MapStorageCoordinator.Reservation reservation, String mapId) {
        return recoverReserved(reservation, mapId, null);
    }

    private java.util.concurrent.CompletableFuture<Void> recoverReserved(
            MapStorageCoordinator.Reservation reservation, String mapId, MapDefinition requested) {
        var work = recovery.detached(mapId, requested);
        record Result(net.methanium.veiled.map.persistence.MapSaveRecovery.DetachedResult recovery, DeletionRecoveryResult deletions) {}
        return mapStorage.submit(reservation, () -> {
            var recovered = work.call();
            return new Result(recovered, mapId == null ? recoverDeletionsDetached(null) : null);
        }).thenAcceptAsync(result -> {
            recovery.install(result.recovery());
            if (mapId != null && recovery.blocksMap(mapId))
                throw new IllegalStateException("Map recovery remains blocked: " + mapId);
            if (result.deletions() != null) installDeletionRecovery(result.deletions());
        }, serverTasks).whenCompleteAsync((ignored, failure) -> worldHost.invalidateTemplateAvailability(), serverTasks);
    }
    public java.util.concurrent.CompletableFuture<Void> retryMapRecovery() {
        var reservation = mapStorage.reserve();
        return recoverReserved(reservation, null).whenCompleteAsync((ignored, failure) -> reservation.close(), serverTasks);
    }

    @Override public java.util.concurrent.CompletableFuture<Boolean> reconcile(MapStorageCoordinator.Reservation reservation, String mapId) {
        return recoverReserved(reservation, mapId).thenApply(ignored -> true);
    }

    @Override public java.util.concurrent.CompletableFuture<Boolean> reconcile(MapStorageCoordinator.Reservation reservation, MapDefinition requested) {
        return recoverReserved(reservation, requested.id(), requested).thenApply(ignored -> true);
    }

    @Override public net.methanium.veiled.map.publication.PublicationRecoveryEvidence evidence(net.methanium.veiled.map.model.MapDefinition requested) {
        return recovery.evidence(requested);
    }

}
