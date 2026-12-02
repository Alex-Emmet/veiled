package net.methanium.veiled.server.runtime;

import net.methanium.veiled.server.*;

import net.methanium.veiled.map.model.MapDefinition;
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
        this.server = server; this.maps = maps; this.templateStore = templateStore; this.acousticArtifacts = acousticArtifacts;
        this.deletionTransactions = deletionTransactions; this.mapSaveTransactions = mapSaveTransactions;
        this.worldHost = worldHost; this.mapStorage = mapStorage; this.recovery = recovery;
    }

    private record DeletionRecoveryResult(net.methanium.veiled.map.persistence.MapStore.LoadedMaps metadata,
            java.util.List<net.methanium.veiled.map.persistence.MapDeletionRecovery.Artifact> invalidated) {}
    private DeletionRecoveryResult recoverDeletionsDetached() throws java.io.IOException {
        var detached = maps.detachedCopy();
        var invalidated = new net.methanium.veiled.map.persistence.MapDeletionRecovery(detached, templateStore,
            acousticArtifacts, deletionTransactions, mapSaveTransactions, worldHost.artifactPins()).recover();
        return new DeletionRecoveryResult(detached.loadDetached(), invalidated);
    }
    private void installDeletionRecovery(DeletionRecoveryResult result) {
        maps.installLoaded(result.metadata());
        for (var artifact : result.invalidated()) worldHost.invalidatePublishedAcoustics(artifact.templateId(), artifact.revision());
    }
    public void recoverMapDeletions() {
        var reservation = mapStorage.reserve();
        try {
            var result = mapStorage.submit(reservation, this::recoverDeletionsDetached);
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
            return new Result(recovered, mapId == null ? recoverDeletionsDetached() : null);
        }).thenAcceptAsync(result -> {
            recovery.install(result.recovery());
            if (mapId != null && recovery.blocksMap(mapId))
                throw new IllegalStateException("Map recovery remains blocked: " + mapId);
            if (result.deletions() != null) installDeletionRecovery(result.deletions());
        }, server).whenCompleteAsync((ignored, failure) -> worldHost.invalidateTemplateAvailability(), server);
    }
    public java.util.concurrent.CompletableFuture<Void> retryMapRecovery() {
        var reservation = mapStorage.reserve();
        return recoverReserved(reservation, null).whenCompleteAsync((ignored, failure) -> reservation.close(), server);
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
