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

final class PreviewWorldOwner {
    private final RuntimePreparationCoordinator preparations;
    private final net.methanium.veiled.infrastructure.world.hosting.RuntimeLeaseRegistry leases;
    private final RuntimeWorldAcquisition acquire;
    private final WorldIoExecutor artifactIo;
    private final MinecraftServer server;
    private final java.nio.file.Path publicationStaging;
    private final Map<String, ResolvedMatchSource> sources;
    private final RuntimeArtifactResidency residency;

    PreviewWorldOwner(RuntimePreparationCoordinator preparations, net.methanium.veiled.infrastructure.world.hosting.RuntimeLeaseRegistry leases,
            RuntimeWorldAcquisition acquire, WorldIoExecutor artifactIo, MinecraftServer server,
            java.nio.file.Path publicationStaging, Map<String, ResolvedMatchSource> sources,
            RuntimeArtifactResidency residency) {
        this.preparations = preparations;
        this.leases = leases;
        this.acquire = acquire;
        this.artifactIo = artifactIo;
        this.server = server;
        this.publicationStaging = publicationStaging;
        this.sources = sources;
        this.residency = residency;
    }
    private CompletableFuture<RuntimeMap> acquireAsync(String id, WorldPurpose purpose, UUID owner, MapDefinition map, WorldSource source) { return acquire.acquire(id,purpose,owner,map,source); }
    private static String safeId(String value) { return value.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9_.-]", "_"); }
    public CompletableFuture<RuntimeMap> createPreviewWorldAsync(MapDefinition map, UUID viewer) {
        String runtimeId = "preview_" + viewer.toString().replace("-", "") + "_" + safeId(map.id())
            + "_" + UUID.randomUUID().toString().replace("-", "");
        return acquireAsync(runtimeId, WorldPurpose.PREVIEW, viewer, map,
            map.kind() == net.methanium.veiled.map.model.MapKind.LOBBY ? WorldSource.runtimeTemplate(map.worldTemplateId(), map.artifactRevision())
                : new WorldSource.Template(map.worldTemplateId(), map.artifactRevision()));
    }

    CompletableFuture<RuntimeMap> createPreviewWorldAsync(MapDefinition map, UUID viewer,
            net.methanium.veiled.infrastructure.world.PublishedMatchSource source) {
        var work = artifactIo.submit(() -> source.materialize(publicationStaging,
            new net.methanium.veiled.infrastructure.world.storage.IoCancellation(), residency::retireCleanup));
        var handoff = work.workerFinished().thenCompose(ignored -> work.completion()).thenComposeAsync(materialized -> {
            String runtimeId = "preview_" + viewer.toString().replace("-", "") + "_" + safeId(map.id())
                + "_" + UUID.randomUUID().toString().replace("-", "");
            sources.put(runtimeId, materialized);
            try {
                return acquireAsync(runtimeId, WorldPurpose.PREVIEW, viewer, map,
                    new WorldSource.Template(map.worldTemplateId(), map.artifactRevision(), false,
                        map.kind() == net.methanium.veiled.map.model.MapKind.LOBBY, materialized.templates()))
                    .whenCompleteAsync((runtime, failure) -> {
                        if (failure != null && sources.get(runtimeId) == materialized) {
                            residency.retireSource(materialized);
                            sources.remove(runtimeId, materialized);
                        }
                    }, server);
            } catch (RuntimeException | Error failure) {
                net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup.closeAfterFailure(() -> {
                    residency.retireSource(materialized);
                    sources.remove(runtimeId, materialized);
                }, failure);
                throw failure;
            }
        }, server);
        return residency.trackSourceHandoff(handoff);
    }

    public CompletableFuture<Void> preparePreviewWorld(RuntimeMap runtime) {
        return preparations.preparePreviewWorld(runtime);
    }

    public CompletableFuture<PreparedSpatialRuntime> prepareCompiledPreview(RuntimeMap runtime,
            net.methanium.veiled.server.lobby.LobbyRelease release, net.methanium.veiled.spatial.SpatialContextId context,
            net.methanium.veiled.server.spatial.VoiceContributionSink sink) {
        leases.require(runtime, WorldPurpose.PREVIEW);
        return preparations.prepareSpatialWorld(runtime, release, context, sink);
    }
}
