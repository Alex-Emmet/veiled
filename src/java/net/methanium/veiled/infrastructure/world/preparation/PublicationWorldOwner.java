package net.methanium.veiled.infrastructure.world.preparation;

import java.nio.file.Files;
import java.util.concurrent.CompletionException;
import java.util.function.Function;
import net.methanium.veiled.debug.performance.PerformanceStage;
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
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.template.PublishedWorldSnapshot;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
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
import net.methanium.veiled.map.authoring.progress.EditorSaveProgress;
import net.methanium.veiled.map.publication.PublicationProgress;
import net.methanium.veiled.map.publication.PublicationRepository;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.methanium.veiled.server.runtime.ServerThreadExecutor;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationCoordinator;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationKey;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.world.hosting.RuntimeWorldAcquisition;

final class PublicationWorldOwner {
    private final java.util.concurrent.Executor serverTasks;
    private final DynamicDimensionBackend backend;
    private final net.methanium.veiled.infrastructure.world.hosting.RuntimeLeaseRegistry leases;
    private final VeiledWorldConfig config;
    private final RuntimePreparationCoordinator preparations;
    private final SpatialArtifactPins artifactPins;
    private final net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore acousticArtifacts;
    private final RuntimeArtifactResidency artifactResidency;
    private final RuntimeWorldAcquisition acquire;
    private final Function<RuntimeMap, CompletableFuture<Void>> retire;
    private final RuntimeArtifactResidency.Submitter io;
    PublicationWorldOwner(MinecraftServer server, DynamicDimensionBackend backend, net.methanium.veiled.infrastructure.world.hosting.RuntimeLeaseRegistry leases, VeiledWorldConfig config, RuntimePreparationCoordinator preparations, SpatialArtifactPins artifactPins, net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore acousticArtifacts, RuntimeArtifactResidency artifactResidency, RuntimeWorldAcquisition acquire, Function<RuntimeMap, CompletableFuture<Void>> retire, RuntimeArtifactResidency.Submitter io) {
        this.serverTasks = ServerThreadExecutor.duringShutdown(server);
        this.backend = backend;
        this.leases = leases;
        this.config = config;
        this.preparations = preparations;
        this.artifactPins = artifactPins;
        this.acousticArtifacts = acousticArtifacts;
        this.artifactResidency = artifactResidency;
        this.acquire = acquire;
        this.retire = retire;
        this.io = io;
    }
    private void invalidatePublishedAcoustics(String id, long revision) { artifactResidency.invalidate(id, revision); }
    public void publishEditorWorld(RuntimeMap editorWorld, MapDefinition definition) {
        requirePublicationLease(editorWorld, definition);
        backend.publishTemplateRevision(definition.worldTemplateId(), definition.artifactRevision(), editorWorld.runtimeId());
    }

    public CompletableFuture<Void> publishEditorWorldAsync(RuntimeMap editorWorld, MapDefinition definition) {
        requirePublicationLease(editorWorld, definition);
        return backend.publishTemplateRevisionAsync(definition.worldTemplateId(), definition.artifactRevision(), editorWorld.runtimeId());
    }

    public CompletableFuture<Void> publishMatchTemplateAsync(MapDefinition definition, AcousticTopology topology) {
        return prepareMatchTemplate(definition, topology,
            new WorldSource.Template(definition.worldTemplateId(), definition.artifactRevision()),
            runtime -> backend.publishMatchTemplateAsync(definition.worldTemplateId(), definition.artifactRevision(), runtime.runtimeId()));
    }

    CompletableFuture<Void> installPublishedWorldAsync(RuntimeMap editor, MapDefinition definition, AcousticTopology topology,
            PublicationRepository repository, PublicationRepository.Intent intent, PublicationProgress progress) {
        requirePublicationLease(editor, definition);
        String templateId = definition.worldTemplateId();
        long revision = definition.artifactRevision();
        return io.submit(PerformanceStage.TEMPLATE_COPY, () -> {
            var root = Files.createDirectories(acousticArtifacts.worldRoot().resolve("publication-staging"));
            return Files.createTempDirectory(root, "world-");
        }).thenComposeAsync(staging -> {
            var templates = new WorldTemplateStore(staging.resolve("templates"));
            CompletableFuture<Void> workflow;
            try {
                workflow = backend.stageTemplateRevisionAsync(templateId, revision, editor.runtimeId(), templates, progress)
                    .thenComposeAsync(ignored -> {
                        progress.entered(EditorSaveProgress.Phase.PREPARING_TEMPLATE);
                        var source = new WorldSource.Template(templateId, revision, false, false, templates);
                        return prepareMatchTemplate(definition, topology, source, runtime ->
                            backend.stageTemplateRevisionAsync(templateId, revision, runtime.runtimeId(),
                                templates.matchVariants(), PublicationProgress.NONE));
                    }, serverTasks).thenCompose(ignored -> io.<Void>submit(PerformanceStage.TEMPLATE_COPY, () -> {
                        var cancellation = new IoCancellation();
                        repository.install(intent, PublicationRepository.ArtifactKind.MATCH_TEMPLATE,
                            owned -> PublishedWorldSnapshot.capture(owned, templates.revisionPath(templateId, revision),
                                templates.matchVariants().revisionPath(templateId, revision), templateId, revision, cancellation),
                            PublishedWorldSnapshot.validator(templateId, revision, intent.worldSnapshot(), cancellation));
                        return null;
                    }));
            } catch (RuntimeException failure) {
                workflow = CompletableFuture.failedFuture(failure);
            }
            return workflow.whenComplete((ignored, failure) ->
                artifactResidency.retireCleanup(() -> FileTreeOps.deleteTree(staging)));
        }, serverTasks).copy();
    }

    private CompletableFuture<Void> prepareMatchTemplate(MapDefinition definition, AcousticTopology topology,
            WorldSource.Template source, Function<RuntimeMap, CompletableFuture<Void>> publish) {
        String id = "match_template_" + UUID.randomUUID().toString().replace("-", "");
        return acquire.acquire(id, WorldPurpose.PREVIEW, null, definition, source)
            .thenComposeAsync(runtime -> {
                CompletableFuture<Void> ready;
                try {
                    ready = preparations.prepareTemplate(runtime, topology, () -> publish.apply(runtime));
                } catch (RuntimeException failure) { ready = CompletableFuture.failedFuture(failure); }
                return ready.handleAsync((ignored, failure) -> retire.apply(runtime).handle((released, cleanup) -> {
                    if (failure != null) {
                        if (cleanup != null && cleanup != failure) failure.addSuppressed(cleanup);
                        throw new CompletionException(failure);
                    }
                    if (cleanup != null) throw new CompletionException(cleanup);
                    return (Void) null;
                }), serverTasks).thenCompose(Function.identity());
            }, serverTasks);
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
