package net.methanium.veiled.infrastructure.world.preparation;


import net.methanium.veiled.infrastructure.navigation.storage.NavigationCompileSource;
import net.methanium.veiled.infrastructure.acoustic.compilation.MapCompilationResult;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.infrastructure.world.ResolvedMatchSource;
import net.methanium.veiled.infrastructure.world.PublishedMatchSource;
import net.methanium.veiled.infrastructure.world.SpatialArtifactPins;
import net.methanium.veiled.infrastructure.world.VeiledWorldConfig;
import net.methanium.veiled.infrastructure.world.WorldHost;
import net.methanium.veiled.infrastructure.world.WorldHostDiagnostics;
import net.methanium.veiled.infrastructure.world.WorldLease;
import net.methanium.veiled.infrastructure.world.WorldLifecycleOwnership;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticRuntime;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.server.lifecycle.DrainOutcome;
import net.methanium.veiled.server.lifecycle.ShutdownDeadline;
import net.methanium.veiled.server.lifecycle.DetachedStorageDrain;
import net.methanium.veiled.server.lobby.bootstrap.InstalledLobby;
import net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyBootstrap;
import net.methanium.veiled.server.spatial.VoiceContributionSink;
import net.methanium.veiled.spatial.SpatialContextId;
import net.methanium.veiled.infrastructure.world.WorldLocation;
import net.methanium.veiled.infrastructure.world.WorldPurpose;
import net.methanium.veiled.infrastructure.world.WorldSource;
import net.methanium.veiled.infrastructure.world.WorldState;
import net.methanium.veiled.infrastructure.world.api.RuntimeCreation;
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

public final class MinecraftWorldHost implements WorldHost {
    @Override public WorldLocation waitingAnchor() {
        return net.methanium.veiled.server.hosting.HostedServerContexts.get(server) == null ? lobby()
            : new WorldLocation(server.overworld(), net.methanium.veiled.server.hosting.ManagedHostBootstrap.ANCHOR);
    }
    private final RuntimeRetirements retirements;
    private final RuntimeRetirements.WorkSettlements runtimeWork;
    private final RuntimeCreator creator;
    private final WorldIoExecutor geometryTasks;
    private final WorldIoExecutor artifactIo = new WorldIoExecutor("Veiled-Artifact-IO", 64);
    private final MinecraftServer server;
    private final DynamicDimensionBackend backend;
    private final net.methanium.veiled.infrastructure.world.hosting.RuntimeWorldAcquisition acquisition;
    private final VeiledWorldConfig config;
    private final WorldPreparationService preparation;
    private final AcousticCompilationCoordinator acoustics;
    private final java.util.concurrent.ExecutorService acousticWorkers;
    private final net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore acousticArtifacts;
    private final RuntimeArtifactResidency artifactResidency;
    private final RuntimePreparationCoordinator preparations;
    public ArtifactResidency.Status artifactMemory() { return artifactResidency.status(); }
    private final Map<String, ResolvedMatchSource> matchSources = new HashMap<>();
    private final EditorWorldOwner editors;
    private final PreviewWorldOwner previews;
    private final PublicationWorldOwner publication;
    private final EditorAcousticInspections inspections;
    private final net.methanium.veiled.infrastructure.world.hosting.RuntimeLeaseRegistry leases;
    private final java.util.concurrent.ThreadPoolExecutor acousticRuntimeWorkers = VeiledWorkerScheduler.boundedPool(
        VeiledWorkerScheduler.WorkerDomain.ACOUSTIC_RUNTIME, 2, 32);

    private final net.methanium.veiled.infrastructure.world.hosting.MatchWorldOwner matches;
    private final Map<net.methanium.veiled.spatial.SpatialContextId, String> lobbyCreations = new HashMap<>();
    private final SpatialArtifactPins artifactPins;
    private final InstalledLobby installedPrimary;
    private net.methanium.veiled.server.spatial.PlayerSceneTransitionService scenes;
    public void configureScenes(net.methanium.veiled.server.spatial.PlayerSceneTransitionService scenes) {
        if (this.scenes != null) throw new IllegalStateException("Scene ownership already configured");
        this.scenes = java.util.Objects.requireNonNull(scenes);
    }
    @Override public void enterLobby(ServerPlayer player) {
        if (scenes == null) WorldHost.super.enterLobby(player); else scenes.enterLobby(player);
    }
    @Override public void leaveScene(ServerPlayer player) {
        if (scenes != null) scenes.leave(player);
    }
    @Override public SpatialArtifactPins artifactPins() { return artifactPins; }

    @Override
    public RuntimeMap bindPrimaryLobby(InstalledLobby installed, SpatialContextId context) {
        requireInstallation(installed);
        var level = server.overworld();
        if (level == null || !level.dimension().equals(Level.OVERWORLD) || server.getLevel(Level.OVERWORLD) != level)
            throw new IllegalStateException("Primary level is unavailable");

        var map = installedPrimary.release().definition();
        if (map.kind() != MapKind.LOBBY) throw new IllegalArgumentException("Lobby definition required");
        if (!map.verticalBounds().equals(map.verticalBounds().clampedTo(level.getMinY(), level.getMaxY())))
            throw new IllegalArgumentException("Lobby bounds exceed primary level");
        var id = "primary_lobby_" + context.value().toString().replace("-", "");
        leases.install(new WorldLease(id, WorldPurpose.LOBBY, context.value(), map.worldTemplateId(), level,
            WorldLifecycleOwnership.SERVER_PRIMARY));
        return new RuntimeMap(map, id, level, WorldPurpose.LOBBY);
    }

    @Override
    public OwnedSpatialPreparation prepareInstalledLobby(RuntimeMap runtime, InstalledLobby installed, VoiceContributionSink sink,
            java.util.function.LongSupplier clock) {
        requireInstallation(installed);
        var lease = leases.require(runtime, WorldPurpose.LOBBY);
        if (lease.ownership() != WorldLifecycleOwnership.SERVER_PRIMARY)
            throw new IllegalArgumentException("Installed preparation requires a primary lobby binding");
        return preparations.prepareSpatialWorld(runtime, installedPrimary.release(), installedPrimary,
            new SpatialContextId(lease.owner()), sink, clock);
    }

    private void requireInstallation(InstalledLobby installed) {
        if (!server.isSameThread()) throw new IllegalStateException("Primary lobby requires the server thread");
        if (installedPrimary == null || !installedPrimary.receipt().equals(installed.receipt()))
            throw new IllegalArgumentException("Installation is not owned by this server");
    }

    @Override public CompletableFuture<RuntimeMap> createLobbyWorldAsync(MapDefinition map, net.methanium.veiled.spatial.SpatialContextId id) {
        if (map.kind() != net.methanium.veiled.map.model.MapKind.LOBBY) throw new IllegalArgumentException("Lobby map required");
        String runtimeId = "lobby_" + id.value().toString().replace("-", "");
        lobbyCreations.put(id, runtimeId);
        return acquisition.acquire(runtimeId, WorldPurpose.LOBBY, id.value(), map, WorldSource.runtimeTemplate(map.worldTemplateId(), map.artifactRevision()))
            .whenCompleteAsync((world, failure) -> lobbyCreations.remove(id, runtimeId), server);
    }
    @Override public void cancelLobbyWorldCreation(net.methanium.veiled.spatial.SpatialContextId id) {
        var runtimeId = lobbyCreations.get(id);
        if (runtimeId != null) backend.cancelClone(runtimeId);
    }
    @Override public CompletableFuture<PreparedSpatialRuntime> prepareLobbyWorld(RuntimeMap runtime,
            net.methanium.veiled.server.lobby.LobbyRelease release, net.methanium.veiled.server.spatial.VoiceContributionSink sink) {
        var lease = leases.require(runtime, WorldPurpose.LOBBY);
        if (lease.ownership() == WorldLifecycleOwnership.SERVER_PRIMARY)
            throw new IllegalArgumentException("Primary lobby requires installed preparation");
        return preparations.prepareSpatialWorld(runtime, release, new SpatialContextId(lease.owner()), sink);
    }
    @Override public CompletableFuture<PreparedSpatialRuntime> prepareCompiledPreview(RuntimeMap runtime,
            net.methanium.veiled.server.lobby.LobbyRelease release, net.methanium.veiled.spatial.SpatialContextId context,
            net.methanium.veiled.server.spatial.VoiceContributionSink sink) {
        runtimeWork.requireAccepting(runtime.runtimeId());
        return previews.prepareCompiledPreview(runtime, release, context, sink);
    }
    public MinecraftWorldHost(MinecraftServer server, DynamicDimensionBackend backend, VeiledWorldConfig config) {
        this(server, backend, config, new net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore(
            net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().resolve("veiled-worlds/acoustics")));
    }

    public MinecraftWorldHost(MinecraftServer server, DynamicDimensionBackend backend, VeiledWorldConfig config,
            net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore artifacts) {
        this(server, backend, config, artifacts, null, new SpatialArtifactPins());
    }

    public MinecraftWorldHost(MinecraftServer server, DynamicDimensionBackend backend, VeiledWorldConfig config,
            net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore artifacts, InstalledLobby installed,
            SpatialArtifactPins pins) {
        this(server, backend, config, new WorldPreparationService(config.preparationLimits().outstandingChunks()), artifacts, installed, pins);
    }

    private MinecraftWorldHost(MinecraftServer server, DynamicDimensionBackend backend, VeiledWorldConfig config,
            WorldPreparationService preparation, net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore artifacts,
            InstalledLobby installed, SpatialArtifactPins pins) {
        this.server = server;
        if (installed != null) {
            var bootstrap = PrimaryLobbyBootstrap.find(server);
            if (bootstrap == null || !bootstrap.installed().receipt().equals(installed.receipt()))
                throw new IllegalArgumentException("Primary lobby receipt does not match this server's save owner");
        }
        this.installedPrimary = installed;
        this.artifactPins = java.util.Objects.requireNonNull(pins);
        this.leases = new net.methanium.veiled.infrastructure.world.hosting.RuntimeLeaseRegistry(server, backend, installed);
        this.backend = backend;
        this.acquisition = new net.methanium.veiled.infrastructure.world.hosting.RuntimeWorldAcquisition(server, backend, leases);
        this.config = config;
        this.artifactResidency = new RuntimeArtifactResidency(config.artifactRetentionBytes(), backend::hasMatchTemplate, artifacts,
            this::submitArtifact, artifactIo, server, matchSources::get);
        this.matches = new net.methanium.veiled.infrastructure.world.hosting.MatchWorldOwner(server, backend, leases,
            matchSources, (id, definition, source, progress) -> acquisition.acquire(id, WorldPurpose.MATCH, null, definition, source, progress),
            artifactResidency::retireSource, artifactResidency::retireCleanup);
        this.preparation = preparation;
        acousticWorkers = VeiledWorkerScheduler.boundedPool(VeiledWorkerScheduler.WorkerDomain.GEOMETRY_COMPILATION,
            config.preparationLimits().geometryWorkers(), config.preparationLimits().geometryQueueCapacity());
        geometryTasks = new WorldIoExecutor((java.util.concurrent.ThreadPoolExecutor) acousticWorkers);
        preparations = new RuntimePreparationCoordinator(server, preparation, artifactResidency, leases::require, config, geometryTasks, artifactIo, acousticRuntimeWorkers);
        acousticArtifacts = artifacts;
        java.util.concurrent.Executor preparationIo = task -> {
            var submitted = artifactIo.submit(() -> {
                task.run();
                return null;
            });
            if (!submitted.admitted()) throw new java.util.concurrent.RejectedExecutionException("Preparation I/O unavailable");
        };
        var geometry = config.preparationLimits();
        // Navigation can reuse the acoustic classification slots during acoustic reconciliation.
        var partitions = new VeiledWorkerScheduler.PartitionWindow(acousticWorkers, preparationIo,
            Math.min(geometry.geometryWorkers(), geometry.geometryQueueCapacity()), geometry.geometryQueueCapacity());
        runtimeWork = new RuntimeRetirements.WorkSettlements(server);
        acoustics = new AcousticCompilationCoordinator(config.acousticBudget(), acousticWorkers, config.navigationPublicationMode(),
            artifacts.navigationArtifacts(), artifacts, preparationIo, geometry.geometryWorkers(), partitions, artifactResidency::retireCleanupTracked);
        inspections = new EditorAcousticInspections(server, preparation, acoustics, config.geometryCacheSections(),
            runtime -> leases.require(runtime, WorldPurpose.EDIT), runtimeWork, artifactResidency::retireCleanupTracked);
        creator = new RuntimeCreator(server, acquisition, backend, artifactIo, artifactResidency, runtimeWork,
            matchSources, this::retire);
        editors = new EditorWorldOwner(leases, config, preparations, preparation, inspections, creator,
            acousticArtifacts.worldRoot().resolve("editor-publication-staging"));
        previews = new PreviewWorldOwner(preparations, leases, creator,
            acousticArtifacts.worldRoot().resolve("preview-publication-staging"));
        retirements = new RuntimeRetirements(server, leases, this::cancelPreparation, preparations, artifactResidency,
            matchSources, editors, backend, runtimeWork);
        publication = new PublicationWorldOwner(server, backend, leases, config, preparations, artifactPins, artifacts,
            artifactResidency, acquisition, this::retire, this::submitArtifact);
    }

    @Override
    public void tick() {
        backend.tick();
        long headroom = server.tickRateManager().nanosecondsPerTick() - server.getAverageTickTimeNanos();
        acoustics.tick(config.acousticScanMode(), Math.max(0, headroom));
        artifactResidency.tick();
        preparations.tick();
        retirements.tick();
        creator.settled();
    }

    @Override
    public long shutdownBudgetMillis() {
        return config.shutdownBudgetMillis();
    }

    @Override
    public void shutdown() {
        var deadline = ShutdownDeadline.after(java.time.Duration.ofMillis(shutdownBudgetMillis()), System::nanoTime);
        var outcome = finishShutdown(deadline);
        if (!outcome.isSettled()) throw new IllegalStateException(outcome.toString());
    }

    private CompletableFuture<Void> artifactDrain;
    private CompletableFuture<Void> geometryDrain;
    private boolean shutdownSettled;
    private java.util.function.Supplier<CompletableFuture<Void>> otherArtifactWorkers;

    @Override
    public DetachedStorageDrain detachPrimaryLobbyForShutdown(RuntimeMap runtime, AutoCloseable pin) {
        var detached = retirements.detachPrimaryLobby(runtime);
        if (detached != null) otherArtifactWorkers = detached.otherWorkers();
        return DetachedStorageDrain.releaseAfterRetrying("primary lobby artifacts",
            detached == null ? CompletableFuture.completedFuture(null) : detached.cleanup(), pin);
    }

    @Override
    public void beginShutdown() {
        if (artifactDrain != null) return;
        runtimeWork.beginShutdown();
        creator.cancelAll();
        matches.cancelAll();
        for (String runtimeId : java.util.List.copyOf(lobbyCreations.values())) backend.cancelClone(runtimeId);
        preparations.beginShutdown();
        inspections.cancelAll();
        for (WorldLease lease : leases.values()) {
            AcousticRuntime.retireRouting(lease.level());
            acoustics.invalidateRuntime(lease.id());
        }
        backend.beginShutdown();
        artifactDrain = artifactIo.drain();
        geometryDrain = preparations.closeChunks().thenCompose(ignored -> geometryTasks.drain());
        acousticRuntimeWorkers.shutdown();
    }

    @Override
    public DrainOutcome finishShutdown(ShutdownDeadline deadline) {
        if (shutdownSettled) return DrainOutcome.settled("world host");
        beginShutdown();
        var remainingArtifacts = otherArtifactWorkers == null ? artifactDrain : otherArtifactWorkers.get();
        if (!deadline.await(server, () -> {
            tickRetirementDuringShutdown();
            return retirements.queueSettled() && matches.creationsSettled() && creator.settled();
        })) {
            return DrainOutcome.retained("world host", "Runtime retirements or match creation remain pending");
        }
        try {
            if (!deadline.await(server, () -> {
                artifactResidency.tick();
                return preparations.advanceChunkShutdown(geometryDrain) && remainingArtifacts.isDone()
                    && acousticWorkers.isTerminated() && acousticRuntimeWorkers.isTerminated()
                    && preparations.shutdownSettled() && inspections.shutdownSettled() && runtimeWork.allSettled();
            })) {
                return DrainOutcome.retained("world host", "Preparation, artifact, geometry, or acoustic workers still own runtime resources");
            }
        } catch (RuntimeException failure) {
            return DrainOutcome.failed("world host runtime work", failure);
        }

        var backendOutcome = backend.finishShutdown(deadline);
        if (!backendOutcome.isSettled()) return backendOutcome;
        if (!deadline.await(server, matches::creationsSettled)) {
            return DrainOutcome.retained("world host", "Match source creation still owns storage");
        }
        if (otherArtifactWorkers != null && leases.values().stream()
                .anyMatch(lease -> lease.ownership() == WorldLifecycleOwnership.DISPOSABLE_RUNTIME)) {
            return DrainOutcome.retained("world host", "A disposable runtime still requires server-thread cleanup");
        }

        for (WorldLease lease : leases.values()) {
            preparations.releaseSpatialAcoustics(lease.id());
            if (lease.ownership() == WorldLifecycleOwnership.DISPOSABLE_RUNTIME) AcousticRuntime.release(lease.level());
        }
        preparations.finishShutdown();
        for (String id : java.util.List.copyOf(matchSources.keySet())) matches.releaseSource(id);
        if (!artifactResidency.finishShutdown(server, deadline)) return DrainOutcome.retained("world host", "Runtime artifact retirement pending");
        otherArtifactWorkers = null;
        shutdownSettled = true;
        return DrainOutcome.settled("world host");
    }

    @Override
    public <T> CompletableFuture<T> submitArtifact(net.methanium.veiled.debug.performance.PerformanceStage stage,
            java.util.concurrent.Callable<T> operation) {
        var work = submitArtifactJob(stage, operation);
        return work.workerFinished().thenCompose(ignored -> work.completion());
    }

    @Override
    public <T> WorldIoExecutor.Submission<T> submitArtifactJob(net.methanium.veiled.debug.performance.PerformanceStage stage,
            java.util.concurrent.Callable<T> operation) {
        long submitted = System.nanoTime();
        var work = artifactIo.submit(() -> {
            net.methanium.veiled.debug.performance.PerformanceRegistry.shared.recordQueueWait(stage, System.nanoTime() - submitted);
            return net.methanium.veiled.debug.performance.PerformanceTimer.measure(stage, operation);
        });
        work.workerFinished().whenComplete((ignored, failure) ->
            net.methanium.veiled.debug.performance.PerformanceRegistry.shared.recordWall(stage, System.nanoTime() - submitted));
        return work;
    }

    @Override
    public WorldLocation lobby() {
        ResourceKey<Level> key = ResourceKey.create(Registries.DIMENSION, Identifier.parse(config.lobbyLevelId()));
        ServerLevel level = server.getLevel(key);
        if (level == null) throw new IllegalStateException("Permanent lobby level is not loaded: " + config.lobbyLevelId());
        return new WorldLocation(level, config.lobbySpawn());
    }

    @Override
    public WorldHostDiagnostics diagnostics() {
        var counts = leases.countByPurpose();
        return new WorldHostDiagnostics(leases.size(), counts.getOrDefault(WorldPurpose.MATCH, 0),
            counts.getOrDefault(WorldPurpose.EDIT, 0), counts.getOrDefault(WorldPurpose.PREVIEW, 0), preparations.count(),
            backend.diagnostics(), acoustics.jobCount(), acoustics.cacheCount(), counts.getOrDefault(WorldPurpose.LOBBY, 0),
            artifactResidency.status(), artifactResidency.loadCount(), artifactResidency.navigationUsage());
    }

    @Override
    public WorldState templateState(MapDefinition map) {
        return backend.templateState(map.worldTemplateId(), map.artifactRevision());
    }

    @Override
    public WorldState templateState(MapDefinition map, WorldPurpose purpose) {
        return backend.templateState(map.worldTemplateId(), map.artifactRevision(), purpose == WorldPurpose.EDIT);
    }

    @Override public void invalidateTemplateAvailability() {
        backend.invalidateTemplateAvailability();
    }

    @Override
    public RuntimeMap createMatchWorld(MapDefinition map, MatchId matchId) {
        return await(createMatchWorldAsync(map, matchId));
    }

    @Override public CompletableFuture<RuntimeMap> createMatchWorldAsync(MapDefinition map, MatchId matchId) {
        return matches.create(map, matchId);
    }
    @Override public CompletableFuture<RuntimeMap> createMatchWorldAsync(ResolvedMatchSource source, MatchId matchId) {
        return matches.create(source, matchId);
    }
    @Override public CompletableFuture<RuntimeMap> createMatchWorldAsync(PublishedMatchSource source, MatchId matchId) {
        return matches.create(source, matchId, acousticArtifacts.worldRoot().resolve("match-publication-staging"), artifactIo);
    }
    @Override public CompletableFuture<RuntimeMap> createMatchWorldAsync(MapDefinition map, MatchId matchId,
            java.util.function.Consumer<MatchPreparationProgress> progress) {
        return matches.create(map, matchId, value -> progress.accept(MatchPreparationProgress.creation(value)));
    }
    @Override public CompletableFuture<RuntimeMap> createMatchWorldAsync(ResolvedMatchSource source, MatchId matchId,
            java.util.function.Consumer<MatchPreparationProgress> progress) {
        return matches.create(source, matchId, value -> progress.accept(MatchPreparationProgress.creation(value)));
    }
    @Override public CompletableFuture<RuntimeMap> createMatchWorldAsync(PublishedMatchSource source, MatchId matchId,
            java.util.function.Consumer<MatchPreparationProgress> progress) {
        return matches.create(source, matchId, acousticArtifacts.worldRoot().resolve("match-publication-staging"), artifactIo,
            value -> progress.accept(MatchPreparationProgress.creation(value)));
    }
    @Override public CompletableFuture<Void> verifyPublishedMatch(RuntimeMap runtime, PublishedMatchSource source) {
        return matches.verifyPublication(runtime, source, artifactIo);
    }
    @Override public void cancelMatchWorldCreation(MatchId matchId) { matches.cancel(matchId); }

    @Override
    public RuntimeMap createEditorWorld(MapDefinition map, UUID editor) {
        return await(createEditorWorldAsync(map, editor));
    }

    @Override
    public CompletableFuture<RuntimeMap> createEditorWorldAsync(MapDefinition map, UUID editor) {
        return createEditorWorldAsync(map, editor, null);
    }

    @Override
    public CompletableFuture<RuntimeMap> createEditorWorldAsync(MapDefinition map, UUID editor, PublishedMatchSource source) {
        return creator.deliver(openEditorWorld(map, editor, source));
    }

    @Override public RuntimeCreation openEditorWorld(MapDefinition map, UUID editor, PublishedMatchSource source) {
        return editors.openEditorWorld(map, editor, source);
    }

    @Override
    public CompletableFuture<RuntimeMap> createForkEditorWorldAsync(MapDefinition map, String newId, UUID editor,
            PublishedMatchSource source) {
        return creator.deliver(openForkEditorWorld(map, newId, editor, source));
    }

    @Override public RuntimeCreation openForkEditorWorld(MapDefinition map, String newId, UUID editor, PublishedMatchSource source) {
        return editors.openForkEditorWorld(map, newId, editor, source);
    }

    @Override
    public RuntimeMap createPreviewWorld(MapDefinition map, UUID viewer) {
        return await(createPreviewWorldAsync(map, viewer));
    }

    @Override
    public CompletableFuture<RuntimeMap> createPreviewWorldAsync(MapDefinition map, UUID viewer, PublishedMatchSource source) {
        return creator.deliver(openPreviewWorld(map, viewer, source));
    }

    @Override
    public CompletableFuture<RuntimeMap> createPreviewWorldAsync(MapDefinition map, UUID viewer) {
        return createPreviewWorldAsync(map, viewer, null);
    }

    @Override public RuntimeCreation openPreviewWorld(MapDefinition map, UUID viewer, PublishedMatchSource source) {
        return previews.openPreviewWorld(map, viewer, source);
    }

    @Override
    public RuntimeMap createNewEditorWorld(String templateId, UUID editor, double initialRadius) {
        return createNewEditorWorldFrom(templateId, editor, initialRadius, new WorldSource.Generated(config.newMapStemId()));
    }

    @Override
    public CompletableFuture<RuntimeMap> createNewEditorWorldAsync(String templateId, UUID editor, double initialRadius) {
        return createNewEditorWorldAsync(templateId, editor, initialRadius, null);
    }

    @Override
    public RuntimeMap createNewEditorWorldFrom(String templateId, UUID editor, double initialRadius, WorldSource source) {
        return await(createNewEditorWorldAsync(templateId, editor, initialRadius, source));
    }

    @Override
    public CompletableFuture<RuntimeMap> createNewEditorWorldAsync(String templateId, UUID editor, double initialRadius, WorldSource source) {
        return creator.deliver(openNewEditorWorld(templateId, editor, initialRadius, source));
    }

    @Override public RuntimeCreation openNewEditorWorld(String templateId, UUID editor, double initialRadius, WorldSource source) {
        return source == null ? editors.openNewEditorWorld(templateId, editor, initialRadius)
            : editors.openNewEditorWorld(templateId, editor, initialRadius, source);
    }

    @Override
    public CompletableFuture<Void> prepareEditorWorld(RuntimeMap runtime) {
        runtimeWork.requireAccepting(runtime.runtimeId());
        return editors.prepareEditorWorld(runtime);
    }

    @Override
    public net.methanium.veiled.map.model.position.PositionRegion finishNewEditorWorld(RuntimeMap runtime) {
        return editors.finishNewEditorWorld(runtime);
    }

    @Override public CompletableFuture<PreparedMatchRuntime> prepareMatchWorld(RuntimeMap runtime) {
        return preparations.prepareMatchWorld(runtime, ignored -> {});
    }

    @Override public CompletableFuture<PreparedMatchRuntime> prepareMatchWorld(RuntimeMap runtime, java.util.function.Consumer<MatchPreparationProgress> progress) {
        return preparations.prepareMatchWorld(runtime, progress);
    }

    @Override
    public boolean hasCompiledAcoustics(MapDefinition map) {
        return acousticArtifacts.exists(map.worldTemplateId(), map.artifactRevision());
    }

    @Override
    public boolean hasRuntimeTemplate(MapDefinition map) {
        return backend.hasMatchTemplate(map.worldTemplateId(), map.artifactRevision());
    }

    @Override
    public void publishCompiledAcoustics(MapDefinition definition, AcousticTopology topology) {
        // Publication warms no optional cache; the first load includes its encoded navigation payload.
    }

    @Override
    public void invalidatePublishedAcoustics(String templateId, long revision) {
        artifactResidency.invalidate(templateId, revision);
    }

    public void invalidateEditorAcoustics(String runtimeId) {
        editors.invalidateEditorAcoustics(runtimeId);
    }

    @Override public void invalidateEditorGeometry() {
        editors.invalidateEditorGeometry();
    }

    @Override
    public CompletableFuture<AcousticTopology> inspectEditorAcoustics(RuntimeMap runtime, MapDefinition definition,
            AcousticCompilationKey key) {
        return compileEditorAcoustics(runtime, definition, key).thenApply(MapCompilationResult::topology);
    }

    @Override
    public CompletableFuture<MapCompilationResult> compileEditorAcoustics(RuntimeMap runtime, MapDefinition definition,
            AcousticCompilationKey key) {
        return editors.compileEditorAcoustics(runtime, definition, key);
    }

    @Override
    public CompletableFuture<MapCompilationResult> compileEditorAcoustics(RuntimeMap runtime, MapDefinition definition,
            AcousticCompilationKey key, PreparationTrace trace) {
        return editors.compileEditorAcoustics(runtime, definition, key, trace);
    }

    @Override
    public CompletableFuture<MapCompilationResult> compileEditorAcoustics(RuntimeMap runtime, MapDefinition definition,
            AcousticCompilationKey key, PreparationTrace trace, NavigationCompileSource source) {
        return editors.compileEditorAcoustics(runtime, definition, key, trace, source);
    }

    @Override
    public java.util.Optional<MatchPreparationProgress> editorAcousticProgress(AcousticCompilationKey key) {
        return editors.editorAcousticProgress(key);
    }

    @Override
    public CompletableFuture<Void> preparePreviewWorld(RuntimeMap runtime) {
        runtimeWork.requireAccepting(runtime.runtimeId());
        return previews.preparePreviewWorld(runtime);
    }

    @Override public void releasePreparation(RuntimeMap runtime) {
        if (leases.contains(runtime.runtimeId())) leases.require(runtime, runtime.purpose());
        preparations.releasePreparation(runtime);
    }
    @Override public void activatePreparedRuntime(RuntimeMap runtime) { preparations.activatePreparedRuntime(runtime); }

    @Override
    public PreparationTimeouts preparationTimeouts() { return config.preparationTimeouts(); }
    @Override public PreparationLimits preparationLimits() { return config.preparationLimits(); }

    @Override
    public void cancelPreparation(RuntimeMap runtime) {
        if (leases.contains(runtime.runtimeId())) leases.require(runtime, runtime.purpose());
        preparations.cancelPreparation(runtime);
        inspections.cancel(runtime.runtimeId());
    }

    @Override
    public RuntimeMap createForkEditorWorld(MapDefinition source, String newId, UUID editor) {
        return await(createForkEditorWorldAsync(source, newId, editor));
    }

    @Override
    public CompletableFuture<RuntimeMap> createForkEditorWorldAsync(MapDefinition source, String newId, UUID editor) {
        return createForkEditorWorldAsync(source, newId, editor, null);
    }

    @Override
    public RuntimeMap createMigrationWorld(MapDefinition legacyMap, UUID administrator) {
        return await(createMigrationWorldAsync(legacyMap, administrator));
    }

    @Override
    public CompletableFuture<RuntimeMap> createMigrationWorldAsync(MapDefinition legacyMap, UUID administrator) {
        return creator.deliver(openMigrationWorld(legacyMap, administrator));
    }

    @Override public RuntimeCreation openMigrationWorld(MapDefinition legacyMap, UUID administrator) {
        return editors.openMigrationWorld(legacyMap, administrator);
    }


    @Override
    public void publishEditorWorld(RuntimeMap editorWorld, MapDefinition definition) {
        publication.publishEditorWorld(editorWorld, definition);
    }

    @Override
    public CompletableFuture<Void> publishEditorWorldAsync(RuntimeMap editorWorld, MapDefinition definition) {
        return publication.publishEditorWorldAsync(editorWorld, definition);
    }

    @Override
    public CompletableFuture<Void> publishEditorWorldAsync(RuntimeMap editorWorld, MapDefinition definition,
            net.methanium.veiled.map.publication.PublicationProgress progress) {
        return publication.publishEditorWorldAsync(editorWorld, definition, progress);
    }


    @Override
    public CompletableFuture<Void> publishMatchTemplateAsync(MapDefinition definition, AcousticTopology topology) {
        return publication.publishMatchTemplateAsync(definition, topology);
    }

    @Override
    public CompletableFuture<Void> installPublishedWorldAsync(RuntimeMap editor, MapDefinition definition, AcousticTopology topology,
            net.methanium.veiled.map.publication.PublicationRepository repository,
            net.methanium.veiled.map.publication.PublicationRepository.Intent intent,
            net.methanium.veiled.map.publication.PublicationProgress progress) {
        var installing = publication.installPublishedWorldAsync(editor, definition, topology, repository, intent, progress);
        installing.whenCompleteAsync((ignored, failure) -> invalidateTemplateAvailability(), server);
        return installing;
    }

    @Override
    public void discardPublishedRevision(MapDefinition definition) {
        publication.discardPublishedRevision(definition);
    }

    @Override
    public void release(RuntimeMap runtimeMap) {
        var deadline = ShutdownDeadline.after(java.time.Duration.ofMillis(shutdownBudgetMillis()), System::nanoTime);
        var completed = new boolean[1];
        if (!deadline.await(server, () -> completed[0] || (completed[0] = advanceShutdownRelease(runtimeMap))))
            throw new IllegalStateException("Runtime release remains pending: " + runtimeMap.runtimeId());
    }

    @Override
    public CompletableFuture<Void> retire(RuntimeMap runtime) {
        return retirements.request(runtime);
    }

    @Override
    public void tickRetirementDuringShutdown() {
        retirements.tickDuringShutdown();
    }

    @Override
    public boolean advanceShutdownRelease(RuntimeMap runtimeMap) {
        return retirements.advanceDuringShutdown(runtimeMap);
    }

    @Override
    public boolean advanceRelease(RuntimeMap runtimeMap) {
        return retirements.advance(runtimeMap);
    }

    @Override
    public void pruneTemplateHistory(java.util.Collection<MapDefinition> liveDefinitions,
            int retainedUnreferencedRevisions) {
        publication.pruneTemplateHistory(liveDefinitions, retainedUnreferencedRevisions);
    }

    private RuntimeMap await(CompletableFuture<RuntimeMap> ready) {
        server.managedBlock(ready::isDone);
        return ready.join();
    }

}
