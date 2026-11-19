package net.methanium.veiled.infrastructure.world.preparation;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.infrastructure.world.ResolvedMatchSource;
import net.methanium.veiled.infrastructure.world.SpatialArtifactPins;
import net.methanium.veiled.infrastructure.world.VeiledWorldConfig;
import net.methanium.veiled.infrastructure.world.WorldHost;
import net.methanium.veiled.infrastructure.world.WorldHostDiagnostics;
import net.methanium.veiled.infrastructure.world.WorldLease;
import net.methanium.veiled.infrastructure.world.WorldLocation;
import net.methanium.veiled.infrastructure.world.WorldPurpose;
import net.methanium.veiled.infrastructure.world.WorldSource;
import net.methanium.veiled.infrastructure.world.WorldState;
import net.methanium.veiled.infrastructure.world.runtime.DynamicDimensionBackend;
import net.methanium.veiled.infrastructure.world.worker.VeiledWorkerScheduler;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.game.session.state.MatchId;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationCoordinator;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationKey;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;

final class PublicationWorldOwner {
    private final MinecraftServer server;
    private final DynamicDimensionBackend backend;
    private final net.methanium.veiled.infrastructure.world.hosting.RuntimeLeaseRegistry leases;
    private final VeiledWorldConfig config;
    private final RuntimePreparationCoordinator preparations;
    private final SpatialArtifactPins artifactPins;
    private final net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore acousticArtifacts;
    private final RuntimeArtifactResidency artifactResidency;
    private final RuntimeWorldAcquisition acquire;
    private final java.util.function.Consumer<RuntimeMap> release;
    private final Map<String, RuntimeMap> templateCleanup = new HashMap<>();
    PublicationWorldOwner(MinecraftServer server, DynamicDimensionBackend backend, net.methanium.veiled.infrastructure.world.hosting.RuntimeLeaseRegistry leases, VeiledWorldConfig config, RuntimePreparationCoordinator preparations, SpatialArtifactPins artifactPins, net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore acousticArtifacts, RuntimeArtifactResidency artifactResidency, RuntimeWorldAcquisition acquire, java.util.function.Consumer<RuntimeMap> release) {
        this.server = server;
        this.backend = backend;
        this.leases = leases;
        this.config = config;
        this.preparations = preparations;
        this.artifactPins = artifactPins;
        this.acousticArtifacts = acousticArtifacts;
        this.artifactResidency = artifactResidency;
        this.acquire = acquire;
        this.release = release;
    }
    private CompletableFuture<RuntimeMap> acquireAsync(String id, WorldPurpose purpose, UUID owner, MapDefinition map, WorldSource source) { return acquire.acquire(id,purpose,owner,map,source); }
    private void release(RuntimeMap runtime) { release.accept(runtime); }
    private void invalidatePublishedAcoustics(String id, long revision) { artifactResidency.invalidate(id, revision); }
    void tick() { if (server.getTickCount() % 20 == 0) for (var runtime : java.util.List.copyOf(templateCleanup.values())) { try { release(runtime); templateCleanup.remove(runtime.runtimeId()); } catch (RuntimeException failure) { net.methanium.veiled.Veiled.LOGGER.warn("Match template runtime cleanup will retry", failure); } } }
    public void publishEditorWorld(RuntimeMap editorWorld, MapDefinition definition) {
        requirePublicationLease(editorWorld, definition);
        backend.publishTemplateRevision(definition.worldTemplateId(), definition.artifactRevision(), editorWorld.runtimeId());
    }

    public CompletableFuture<Void> publishEditorWorldAsync(RuntimeMap editorWorld, MapDefinition definition) {
        requirePublicationLease(editorWorld, definition);
        return backend.publishTemplateRevisionAsync(definition.worldTemplateId(), definition.artifactRevision(), editorWorld.runtimeId());
    }

    public CompletableFuture<Void> publishMatchTemplateAsync(MapDefinition definition, AcousticTopology topology) {
        String id = "match_template_" + UUID.randomUUID().toString().replace("-", "");
        return acquireAsync(id, WorldPurpose.PREVIEW, null, definition,
            new WorldSource.Template(definition.worldTemplateId(), definition.artifactRevision()))
            .thenComposeAsync(runtime -> {
                CompletableFuture<Void> ready;
                try {
                    ready = preparations.prepareTemplate(runtime, definition, topology, () -> backend.publishMatchTemplateAsync(
                        definition.worldTemplateId(), definition.artifactRevision(), runtime.runtimeId()));
                } catch (RuntimeException failure) { ready = CompletableFuture.failedFuture(failure); }
                return ready.whenCompleteAsync((ignored, failure) -> {
                    try { release(runtime); }
                    catch (RuntimeException cleanup) { templateCleanup.put(runtime.runtimeId(), runtime); throw cleanup; }
                }, server);
            }, server);
    }

    private void requirePublicationLease(RuntimeMap editorWorld, MapDefinition definition) {
        WorldLease lease = leases.require(editorWorld, WorldPurpose.EDIT);
        if (!definition.worldTemplateId().equals(lease.templateId())) {
            throw new IllegalStateException("Editor lease does not own template " + definition.worldTemplateId());
        }
        if (definition.worldTemplateId().equals(config.lobbyLevelId())) throw
            new IllegalStateException("The permanent lobby dimension cannot be a map template");
    }

    public void discardPublishedRevision(MapDefinition definition) {
        if (artifactPins.pinned(definition.worldTemplateId(), definition.artifactRevision())) throw new IllegalStateException("Published revision is retained by a spatial release");
        backend.deleteTemplateRevision(definition.worldTemplateId(), definition.artifactRevision());
        acousticArtifacts.delete(definition.worldTemplateId(), definition.artifactRevision());
        acousticArtifacts.navigationArtifacts().delete(definition.worldTemplateId(), definition.artifactRevision());
        invalidatePublishedAcoustics(definition.worldTemplateId(), definition.artifactRevision());
    }

    public void pruneTemplateHistory(java.util.Collection<MapDefinition> liveDefinitions,
            int retainedUnreferencedRevisions) {
        if (retainedUnreferencedRevisions < 0) {
            throw new IllegalArgumentException("retainedUnreferencedRevisions must be non-negative");
        }
        Map<String, Set<Long>> referenced = new HashMap<>();
        for (MapDefinition map : liveDefinitions) {
            referenced.computeIfAbsent(map.worldTemplateId(), ignored -> new java.util.HashSet<>())
                .add(map.artifactRevision());
        }
        for (var entry : referenced.entrySet()) {
            var unreferenced = backend.templateRevisions(entry.getKey()).stream()
                .filter(revision -> !entry.getValue().contains(revision) && !artifactPins.pinned(entry.getKey(), revision))
                .sorted(java.util.Comparator.reverseOrder()).toList();
            for (int index = retainedUnreferencedRevisions; index < unreferenced.size(); index++) {
                backend.deleteTemplateRevision(entry.getKey(), unreferenced.get(index));
                acousticArtifacts.delete(entry.getKey(), unreferenced.get(index));
                acousticArtifacts.navigationArtifacts().delete(entry.getKey(), unreferenced.get(index));
                invalidatePublishedAcoustics(entry.getKey(), unreferenced.get(index));
            }
        }
    }
    public CompletableFuture<Void> publishEditorWorldAsync(RuntimeMap editorWorld, MapDefinition definition,
            net.methanium.veiled.map.publication.PublicationProgress progress) {
        requirePublicationLease(editorWorld, definition);
        return backend.publishTemplateRevisionAsync(definition.worldTemplateId(), definition.artifactRevision(), editorWorld.runtimeId(), progress);
    }

}
