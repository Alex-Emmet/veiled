package net.methanium.veiled.world;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.game.MatchId;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.CircularPlayArea;
import net.methanium.veiled.map.RuntimeMap;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.methanium.veiled.acoustic.AcousticCompilationCoordinator;
import net.methanium.veiled.acoustic.AcousticCompilationKey;
import net.methanium.veiled.acoustic.AcousticTopology;
import net.methanium.veiled.acoustic.access.MatchPortalGeometryValidator;

public final class MinecraftWorldHost implements WorldHost {
    @Override public WorldLocation waitingAnchor() {
        return net.methanium.veiled.server.hosting.HostedServerContexts.get(server) == null ? lobby()
            : new WorldLocation(server.overworld(), net.methanium.veiled.server.hosting.ManagedHostBootstrap.ANCHOR);
    }
    private final WorldIoExecutor geometryTasks;
    private final WorldIoExecutor artifactIo = new WorldIoExecutor("Veiled-Artifact-IO", 64);
    private final MinecraftServer server;
    private final DynamicDimensionBackend backend;
    private final VeiledWorldConfig config;
    private final WorldPreparationService preparation;
    private final AcousticCompilationCoordinator acoustics;
    private final java.util.concurrent.ExecutorService acousticWorkers;
    private final net.methanium.veiled.acoustic.AcousticArtifactStore acousticArtifacts;
    private record RuntimeArtifactKey(String namespace, String templateId, long revision) {}
    private final ArtifactResidency<RuntimeArtifactKey, LoadedArtifacts> artifacts;
    private final Map<String, ArtifactResidency<RuntimeArtifactKey, LoadedArtifacts>.Lease> runtimeArtifacts = new HashMap<>();
    private final Map<String, ArtifactResidency<RuntimeArtifactKey, LoadedArtifacts>.Lease> preparationArtifacts = new HashMap<>();
    public ArtifactResidency.Status artifactMemory() { return artifacts.status(); }
    private record LoadedArtifacts(AcousticTopology topology, net.methanium.veiled.navigation.NavigationTransferData navigation, boolean matchTemplate) {}
    private final Map<RuntimeArtifactKey, CompletableFuture<LoadedArtifacts>> artifactLoads = new HashMap<>();
    private final Map<String, ResolvedMatchSource> matchSources = new HashMap<>();
    private final Map<String, RoomBorderCleanupJob> borderCleanups = new HashMap<>();
    private final Map<String, RuntimeMap> templateCleanup = new HashMap<>();
    private final Map<String, java.util.function.Consumer<MatchPreparationProgress>> progressListeners = new HashMap<>();
    private final Map<AcousticCompilationKey, CompletableFuture<AcousticTopology>> inspections = new HashMap<>();
    private final Map<AcousticCompilationKey, ChunkPreparationHandle> inspectionLoads = new HashMap<>();
    private final Map<String, WorldLease> leases = new HashMap<>();
    private final Map<String, ChunkPreparationHandle> preparations = new HashMap<>();
    private final Map<String, MatchChunkPreparation> matchPreparations = new HashMap<>();
    private final Map<String, MatchChunkPreparation> runtimePrefetch = new HashMap<>();
    private final java.util.concurrent.ThreadPoolExecutor acousticRuntimeWorkers = VeiledWorkerScheduler.boundedPool(
        VeiledWorkerScheduler.WorkerDomain.ACOUSTIC_RUNTIME, 2, 32);
    private final Map<String, UUID> templateEditors = new HashMap<>();
    private final Map<MatchId, String> matchCreations = new HashMap<>();
    private final Map<net.methanium.veiled.spatial.SpatialContextId, String> lobbyCreations = new HashMap<>();
    private final Map<String, ChunkPreparationHandle> lobbyResidency = new HashMap<>();
    private final SpatialArtifactPins artifactPins = new SpatialArtifactPins();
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

    @Override public CompletableFuture<RuntimeMap> createLobbyWorldAsync(MapDefinition map, net.methanium.veiled.spatial.SpatialContextId id) {
        if (map.kind() != net.methanium.veiled.map.MapKind.LOBBY) throw new IllegalArgumentException("Lobby map required");
        String runtimeId = "lobby_" + id.value().toString().replace("-", "");
        lobbyCreations.put(id, runtimeId);
        return acquireAsync(runtimeId, WorldPurpose.LOBBY, id.value(), map, WorldSource.runtimeTemplate(map.worldTemplateId(), map.artifactRevision()))
            .whenCompleteAsync((world, failure) -> lobbyCreations.remove(id, runtimeId), server);
    }
    @Override public void cancelLobbyWorldCreation(net.methanium.veiled.spatial.SpatialContextId id) {
        var runtimeId = lobbyCreations.get(id);
        if (runtimeId != null) backend.cancelClone(runtimeId);
    }
    @Override public CompletableFuture<PreparedSpatialRuntime> prepareLobbyWorld(RuntimeMap runtime,
            net.methanium.veiled.server.lobby.LobbyRelease release, net.methanium.veiled.server.spatial.VoiceContributionSink sink) {
        return prepareSpatialWorld(runtime, release, new net.methanium.veiled.spatial.SpatialContextId(requireLease(runtime, WorldPurpose.LOBBY).owner()), sink);
    }
    @Override public CompletableFuture<PreparedSpatialRuntime> prepareCompiledPreview(RuntimeMap runtime,
            net.methanium.veiled.server.lobby.LobbyRelease release, net.methanium.veiled.spatial.SpatialContextId context,
            net.methanium.veiled.server.spatial.VoiceContributionSink sink) {
        requireLease(runtime, WorldPurpose.PREVIEW);
        return prepareSpatialWorld(runtime, release, context, sink);
    }
    private CompletableFuture<PreparedSpatialRuntime> prepareSpatialWorld(RuntimeMap runtime,
            net.methanium.veiled.server.lobby.LobbyRelease release, net.methanium.veiled.spatial.SpatialContextId contextId,
            net.methanium.veiled.server.spatial.VoiceContributionSink sink) {
        var purpose = runtime.purpose();
        requireLease(runtime, purpose);
        if (!runtime.definition().equals(release.definition())) throw new IllegalArgumentException("Lobby release definition mismatch");
        var chunks = registerPreparation(runtime, purpose, preparation.prepareAcousticAreaAsync(runtime.level(), runtime.definition()));
        var data = submitArtifact(net.methanium.veiled.debug.performance.PerformanceStage.ACOUSTIC_ARTIFACT_READ, () -> {
            net.methanium.veiled.server.lobby.LobbyReleaseStore.verifyFiles(acousticArtifacts.worldRoot(), release);
            var map = release.definition();
            var topology = acousticArtifacts.load(map.worldTemplateId(), map.artifactRevision());
            var navigation = new net.methanium.veiled.navigation.NavigationTransferData(
                acousticArtifacts.navigationArtifacts().loadArtifact(map.worldTemplateId(), map.artifactRevision()));
            return new LoadedArtifacts(topology, navigation, true);
        });
        return CompletableFuture.allOf(chunks, data).thenComposeAsync(ignored -> {
            requireLease(runtime, purpose);
            if (!preparations.containsKey(runtime.runtimeId())) throw new java.util.concurrent.CancellationException("Lobby preparation cancelled");
            var report = new net.methanium.veiled.map.validation.MapWorldValidator().validate(runtime.definition(), runtime.level());
            if (!report.valid()) throw new net.methanium.veiled.map.validation.MapCompilationException(report.issues());
            net.methanium.veiled.map.validation.MapWorldValidator.requireSafeStanding(runtime.level(), runtime.definition().daySpawn());
            var loaded = retainRuntimeArtifacts(runtime, data.join());
            var residentChunks = new java.util.HashSet<Long>();
            var spawn = runtime.definition().daySpawn();
            residentChunks.add(net.minecraft.world.level.ChunkPos.pack(net.minecraft.util.Mth.floor(spawn.x()) >> 4, net.minecraft.util.Mth.floor(spawn.z()) >> 4));
            for (var portal : loaded.topology().portals()) residentChunks.add(net.minecraft.world.level.ChunkPos.pack(portal.position().getX() >> 4, portal.position().getZ() >> 4));
            var residency = preparation.prepareRequiredChunks(runtime.level(), residentChunks);
            if (lobbyResidency.putIfAbsent(runtime.runtimeId(), residency) != null) {
                residency.cancel();
                throw new IllegalStateException("Lobby residency already owned");
            }
            return residency.future().thenApplyAsync(ready -> {
                requireLease(runtime, purpose);
                if (lobbyResidency.get(runtime.runtimeId()) != residency) throw new java.util.concurrent.CancellationException("Lobby residency cancelled");
                return new PreparedSpatialRuntime(runtime, new net.methanium.veiled.acoustic.AcousticRuntime(runtime.level(),
                    loaded.topology(), config.acousticSearchMode(), acousticRuntimeWorkers, contextId, sink), loaded.navigation(), runtime.definition().spatial());
            }, server);
        }, server).whenCompleteAsync((ignored, failure) -> {
            if (failure != null) releaseRuntimeArtifacts(runtime.runtimeId());
        }, server);
    }

    public MinecraftWorldHost(MinecraftServer server, DynamicDimensionBackend backend, VeiledWorldConfig config) {
        this(server, backend, config, new net.methanium.veiled.acoustic.AcousticArtifactStore(
            net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().resolve("veiled-worlds/acoustics")));
    }

    public MinecraftWorldHost(MinecraftServer server, DynamicDimensionBackend backend, VeiledWorldConfig config,
            net.methanium.veiled.acoustic.AcousticArtifactStore artifacts) {
        this(server, backend, config, new WorldPreparationService(config.preparationLimits().outstandingChunks()), artifacts);
    }

    public MinecraftWorldHost(MinecraftServer server, DynamicDimensionBackend backend, VeiledWorldConfig config,
            WorldPreparationService preparation) {
        this(server, backend, config, preparation, new net.methanium.veiled.acoustic.AcousticArtifactStore(
            net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().resolve("veiled-worlds/acoustics")));
    }

    public MinecraftWorldHost(MinecraftServer server, DynamicDimensionBackend backend, VeiledWorldConfig config,
            WorldPreparationService preparation, net.methanium.veiled.acoustic.AcousticArtifactStore artifacts) {
        this.server = server;
        this.backend = backend;
        this.config = config;
        this.artifacts = new ArtifactResidency<>(config.artifactRetentionBytes());
        this.preparation = preparation;
        acousticWorkers = VeiledWorkerScheduler.boundedPool(VeiledWorkerScheduler.WorkerDomain.GEOMETRY_COMPILATION,
            config.preparationLimits().geometryWorkers(), config.preparationLimits().geometryQueueCapacity());
        geometryTasks = new WorldIoExecutor((java.util.concurrent.ThreadPoolExecutor) acousticWorkers);
        acousticArtifacts = artifacts;
        acoustics = new AcousticCompilationCoordinator(config.acousticBudget(), acousticWorkers, config.navigationPublicationMode());
    }

    @Override
    public void tick() {
        if (server.getTickCount() % 20 == 0) for (var runtime : java.util.List.copyOf(templateCleanup.values())) {
            try { release(runtime); templateCleanup.remove(runtime.runtimeId()); }
            catch (RuntimeException failure) { net.methanium.veiled.Veiled.LOGGER.warn("Match template runtime cleanup will retry", failure); }
        }
        acoustics.tick(config.acousticScanMode());
        for (var entry : java.util.List.copyOf(borderCleanups.entrySet())) {
            entry.getValue().step(config.preparationLimits().borderBlocksPerTick(), config.preparationLimits().borderNanosPerTick());
            var listener = progressListeners.get(entry.getKey());
            if (listener != null) listener.accept(new MatchPreparationProgress(MatchPreparationStage.REMOVING_ROOM_BORDERS,
                entry.getValue().processed(), entry.getValue().total(), "removed=" + entry.getValue().removed()));
            if (entry.getValue().future().isDone()) borderCleanups.remove(entry.getKey(), entry.getValue());
        }
        for (var entry : java.util.List.copyOf(progressListeners.entrySet())) {
            var matchChunks = matchPreparations.get(entry.getKey());
            if (matchChunks != null && !matchChunks.readiness().initialReady().isDone())
                entry.getValue().accept(new MatchPreparationProgress(MatchPreparationStage.LOADING_CHUNKS,
                    matchChunks.completedChunks(), matchChunks.requiredChunks(), "initial"));
            var chunks = preparations.get(entry.getKey());
            if (chunks != null && !chunks.future().isDone()) entry.getValue().accept(new MatchPreparationProgress(
                MatchPreparationStage.LOADING_CHUNKS, chunks.completedChunks(), chunks.requiredChunks(), ""));
        }
    }

    @Override
    public void shutdown() {
        var drained = artifactIo.drain();
        server.managedBlock(drained::isDone);
        drained.handle((ignored, failure) -> null).join();
        for (String runtimeId : java.util.List.copyOf(matchCreations.values())) backend.cancelClone(runtimeId);
        for (String runtimeId : java.util.List.copyOf(lobbyCreations.values())) backend.cancelClone(runtimeId);
        for (WorldLease lease : java.util.List.copyOf(leases.values())) {
            acoustics.invalidateRuntime(lease.id());
            net.methanium.veiled.acoustic.AcousticRuntime.release(lease.level());
        }
        for (var handle : java.util.List.copyOf(preparations.values())) handle.cancel();
        for (var handle : java.util.List.copyOf(matchPreparations.values())) handle.cancel();
        for (var handle : java.util.List.copyOf(runtimePrefetch.values())) handle.cancel();
        for (var handle : java.util.List.copyOf(lobbyResidency.values())) handle.cancel();
        lobbyResidency.clear();
        matchPreparations.clear(); runtimePrefetch.clear();
        for (var handle : java.util.List.copyOf(inspectionLoads.values())) handle.cancel();
        preparations.clear();
        progressListeners.clear();
        geometryTasks.drain().handle((ignored, failure) -> null).join();
        runtimeArtifacts.values().forEach(ArtifactResidency.Lease::close); runtimeArtifacts.clear();
        preparationArtifacts.values().forEach(ArtifactResidency.Lease::close); preparationArtifacts.clear();
        artifacts.clear();
        artifactLoads.clear();
        for (var cleanup : borderCleanups.values()) cleanup.cancel();
        borderCleanups.clear();
        backend.shutdown();
        for (var source : matchSources.values()) source.close();
        matchSources.clear();
        geometryTasks.terminate();
        acousticRuntimeWorkers.shutdownNow();
    }

    @Override
    public <T> CompletableFuture<T> submitArtifact(net.methanium.veiled.debug.performance.PerformanceStage stage,
            java.util.concurrent.Callable<T> operation) {
        long submitted = System.nanoTime();
        var work = artifactIo.submit(() -> {
            net.methanium.veiled.debug.performance.PerformanceRegistry.shared.recordQueueWait(stage, System.nanoTime() - submitted);
            return net.methanium.veiled.debug.performance.PerformanceTimer.measure(stage, operation);
        });
        var owned = work.workerFinished().thenCompose(ignored -> work.completion());
        owned.whenComplete((ignored, failure) -> net.methanium.veiled.debug.performance.PerformanceRegistry.shared.recordWall(stage, System.nanoTime() - submitted));
        return owned.copy();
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
        int match = 0;
        int edit = 0;
        int preview = 0;
        int lobby = 0;
        for (WorldLease lease : leases.values()) {
            switch (lease.purpose()) {
                case MATCH -> match++;
                case EDIT -> edit++;
                case PREVIEW -> preview++;
                case LOBBY -> lobby++;
            }
        }
        return new WorldHostDiagnostics(leases.size(), match, edit, preview, preparations.size() + matchPreparations.size() + runtimePrefetch.size(),
            backend.diagnostics(), acoustics.jobCount(), acoustics.cacheCount(), lobby, artifacts.status(), artifactLoads.size());
    }

    @Override
    public WorldState templateState(MapDefinition map) {
        return backend.templateState(map.worldTemplateId(), map.artifactRevision());
    }

    @Override
    public WorldState templateState(MapDefinition map, WorldPurpose purpose) {
        return backend.templateState(map.worldTemplateId(), map.artifactRevision(), purpose == WorldPurpose.EDIT);
    }

    @Override
    public RuntimeMap createMatchWorld(MapDefinition map, MatchId matchId) {
        return await(createMatchWorldAsync(map, matchId));
    }

    @Override
    public CompletableFuture<RuntimeMap> createMatchWorldAsync(MapDefinition map, MatchId matchId) {
        return createMatchWorldAsync(map, matchId, null);
    }

    @Override
    public CompletableFuture<RuntimeMap> createMatchWorldAsync(ResolvedMatchSource source, MatchId matchId) {
        return createMatchWorldAsync(source.definition(), matchId, source);
    }

    private CompletableFuture<RuntimeMap> createMatchWorldAsync(MapDefinition map, MatchId matchId, ResolvedMatchSource source) {
        if (map.kind() != net.methanium.veiled.map.MapKind.MATCH) {
            if (source != null) source.close();
            throw new IllegalArgumentException("Match map required");
        }
        String runtimeId = "match_" + matchId.value().toString().replace("-", "") + "_" + safeId(map.id());
        if (matchCreations.containsKey(matchId) || leases.containsKey(runtimeId)) {
            if (source != null) source.close();
            throw new IllegalStateException("Match runtime already exists");
        }
        if (source != null) matchSources.put(runtimeId, source);
        matchCreations.put(matchId, runtimeId);
        try {
            return acquireAsync(runtimeId, WorldPurpose.MATCH, null, map,
                new WorldSource.Template(map.worldTemplateId(), map.artifactRevision(), false,
                    source == null ? backend.hasMatchTemplate(map.worldTemplateId(), map.artifactRevision())
                        : source.templates().matchVariants().exists(map.worldTemplateId(), map.artifactRevision()),
                    source == null ? null : source.templates()))
                .whenCompleteAsync((ignored, failure) -> {
                    matchCreations.remove(matchId);
                    if (failure != null) releaseMatchSource(runtimeId);
                }, server);
        } catch (RuntimeException failure) {
            matchCreations.remove(matchId);
            releaseMatchSource(runtimeId);
            throw failure;
        }
    }

    @Override
    public void cancelMatchWorldCreation(MatchId matchId) {
        String runtimeId = matchCreations.get(matchId);
        if (runtimeId != null) backend.cancelClone(runtimeId);
    }

    @Override
    public RuntimeMap createEditorWorld(MapDefinition map, UUID editor) {
        return await(createEditorWorldAsync(map, editor));
    }

    @Override
    public CompletableFuture<RuntimeMap> createEditorWorldAsync(MapDefinition map, UUID editor) {
        UUID previous = templateEditors.putIfAbsent(map.worldTemplateId(), editor);
        if (previous != null && !previous.equals(editor)) {
            throw new IllegalStateException("Template is already being edited");
        }
        String runtimeId = "editor_" + editor.toString().replace("-", "") + "_" + safeId(map.id())
            + "_" + UUID.randomUUID().toString().replace("-", "");
        try {
            if (leases.values().stream().anyMatch(lease -> lease.purpose() == WorldPurpose.EDIT
                    && map.worldTemplateId().equals(lease.templateId()))) {
                throw new IllegalStateException("Template already has an editor world");
            }
            return acquireAsync(runtimeId, WorldPurpose.EDIT, editor, map,
                new WorldSource.Template(map.worldTemplateId(), map.artifactRevision(), true));
        } catch (RuntimeException failure) {
            templateEditors.remove(map.worldTemplateId(), editor);
            throw failure;
        }
    }

    @Override
    public RuntimeMap createPreviewWorld(MapDefinition map, UUID viewer) {
        return await(createPreviewWorldAsync(map, viewer));
    }

    @Override
    public CompletableFuture<RuntimeMap> createPreviewWorldAsync(MapDefinition map, UUID viewer) {
        String runtimeId = "preview_" + viewer.toString().replace("-", "") + "_" + safeId(map.id())
            + "_" + UUID.randomUUID().toString().replace("-", "");
        return acquireAsync(runtimeId, WorldPurpose.PREVIEW, viewer, map,
            map.kind() == net.methanium.veiled.map.MapKind.LOBBY ? WorldSource.runtimeTemplate(map.worldTemplateId(), map.artifactRevision())
                : new WorldSource.Template(map.worldTemplateId(), map.artifactRevision()));
    }

    @Override
    public RuntimeMap createNewEditorWorld(String templateId, UUID editor, double initialRadius) {
        return createNewEditorWorldFrom(templateId, editor, initialRadius, new WorldSource.Generated(config.newMapStemId()));
    }

    @Override
    public CompletableFuture<RuntimeMap> createNewEditorWorldAsync(String templateId, UUID editor, double initialRadius) {
        return createNewEditorWorldAsync(templateId, editor, initialRadius, new WorldSource.Generated(config.newMapStemId()));
    }

    @Override
    public RuntimeMap createNewEditorWorldFrom(String templateId, UUID editor, double initialRadius, WorldSource source) {
        return await(createNewEditorWorldAsync(templateId, editor, initialRadius, source));
    }

    @Override
    public CompletableFuture<RuntimeMap> createNewEditorWorldAsync(String templateId, UUID editor, double initialRadius, WorldSource source) {
        UUID previous = templateEditors.putIfAbsent(templateId, editor);
        if (previous != null && !editor.equals(previous)) {
            throw new IllegalStateException("Template is already being edited");
        }
        if (leases.values().stream().anyMatch(lease -> lease.purpose() == WorldPurpose.EDIT
                && templateId.equals(lease.templateId()))) {
            templateEditors.remove(templateId, editor);
            throw new IllegalStateException("Template already has an editor world");
        }
        String runtimeId = "newmap_" + editor.toString().replace("-", "") + "_" + safeId(templateId)
            + "_" + UUID.randomUUID().toString().replace("-", "");
        try {
            var editorSpawn = config.lobbySpawn();
            MapDefinition draft = new MapDefinition(MapDefinition.CURRENT_SCHEMA, templateId, templateId,
                templateId, new CircularPlayArea(editorSpawn.x(), editorSpawn.z(), initialRadius),
                editorSpawn, java.util.List.of(), java.util.List.of(),
                net.methanium.veiled.config.GameConfigs.standard(), 0L);
            return acquireAsync(runtimeId, WorldPurpose.EDIT, editor, draft, source);
        } catch (RuntimeException failure) {
            templateEditors.remove(templateId, editor);
            throw failure;
        }
    }

    @Override
    public CompletableFuture<Void> prepareEditorWorld(RuntimeMap runtime) {
        requireLease(runtime, WorldPurpose.EDIT);
        return registerPreparation(runtime, WorldPurpose.EDIT,
            preparation.prepareNewEditorAsync(runtime.level(), runtime.definition().daySpawn()));
    }

    @Override
    public net.methanium.veiled.map.PositionRegion finishNewEditorWorld(RuntimeMap runtime) {
        requireLease(runtime, WorldPurpose.EDIT);
        return preparation.prepareNewEditor(runtime.level(), runtime.definition().daySpawn());
    }

    @Override
    public CompletableFuture<PreparedMatchRuntime> prepareMatchWorld(RuntimeMap runtime) {
        return prepareMatchWorld(runtime, ignored -> {});
    }

    @Override
    public CompletableFuture<PreparedMatchRuntime> prepareMatchWorld(RuntimeMap runtime,
            java.util.function.Consumer<MatchPreparationProgress> progress) {
        requireLease(runtime, WorldPurpose.MATCH);
        progress.accept(MatchPreparationProgress.stage(MatchPreparationStage.LOADING_CHUNKS));
        progressListeners.put(runtime.runtimeId(), progress);
        var chunks = preparation.prepareMatchStaged(runtime.level(), runtime.definition());
        if (matchPreparations.putIfAbsent(runtime.runtimeId(), chunks) != null) {
            chunks.cancel();
            throw new IllegalStateException("Runtime already has match preparation");
        }
        return chunks.readiness().initialReady().thenComposeAsync(ignored -> {
                requireMatchPreparation(runtime);
                progress.accept(MatchPreparationProgress.stage(MatchPreparationStage.LOADING_ACOUSTICS));
                var source = matchSources.get(runtime.runtimeId());
                var key = artifactKey(runtime);
                var retained = artifacts.acquire(key);
                if (retained != null) {
                    preparationArtifacts.put(runtime.runtimeId(), retained);
                    var cached = retained.value();
                    net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
                        net.methanium.veiled.debug.performance.PerformanceCounter.ACOUSTIC_ARTIFACT_CACHE_HITS, 1);
                    return CompletableFuture.completedFuture(cached);
                }
                var pending = artifactLoads.get(key);
                if (pending != null) return pending;
                // A release retry may outlive runtime cleanup. Each read owns its own source pin.
                var readPin = source == null ? null : source.retain();
                var loading = submitArtifact(net.methanium.veiled.debug.performance.PerformanceStage.ACOUSTIC_ARTIFACT_READ,
                    () -> {
                        var store = source == null ? acousticArtifacts : source.acoustics();
                        var topology = store.load(key.templateId(), key.revision());
                        var navigation = store.navigationArtifacts();
                        boolean matchTemplate = hasMatchTemplate(source, key);
                        if (topology.requiresMatchTemplate() && !matchTemplate)
                            throw new IllegalStateException("Published revision is missing its required match template");
                        if (topology.requiresNavigation() || navigation.exists(key.templateId(), key.revision())) {
                            var artifact = navigation.loadArtifact(key.templateId(), key.revision());
                            return new LoadedArtifacts(topology.withNavigation(artifact.graph()),
                                new net.methanium.veiled.navigation.NavigationTransferData(artifact), matchTemplate);
                        }
                        return new LoadedArtifacts(topology, null, matchTemplate);
                    }).whenComplete((ignoredResult, failure) -> { if (readPin != null) readPin.close(); });
                artifactLoads.put(key, loading);
                loading.whenCompleteAsync((topology, failure) -> artifactLoads.remove(key, loading), server);
                return loading;
            }, server).thenComposeAsync(loaded -> {
                requireMatchPreparation(runtime);
                var definition = runtime.definition();
                progress.accept(MatchPreparationProgress.stage(MatchPreparationStage.VALIDATING_ACOUSTICS));
                var planning = geometryTasks.submit(() -> {
                    var positions = net.methanium.veiled.debug.performance.PerformanceTimer.measure(
                        net.methanium.veiled.debug.performance.PerformanceStage.POSITION_PLAN_BUILD,
                        () -> new net.methanium.veiled.position.RuntimePositionPlanBuilder().build(definition, loaded.topology()));
                    return new PlannedArtifacts(loaded, positions);
                });
                return planning.workerFinished().thenCompose(nothing -> planning.completion());
            }, server).thenComposeAsync(planned -> {
                var loaded = retainRuntimeArtifacts(runtime, planned.loaded());
                var topology = loaded.topology();
                requireMatchPreparation(runtime);
                if (topology.requiresMatchTemplate() && !loaded.matchTemplate())
                    throw new IllegalStateException("Published revision is missing its match template");
                progress.accept(MatchPreparationProgress.stage(MatchPreparationStage.VALIDATING_ACOUSTICS));
                var positions = planned.positions();
                var ownedRooms = new java.util.HashSet<>(positions.houseRooms().values());
                var portalRooms = new net.methanium.veiled.acoustic.access.PortalRoomIndex(topology);
                var requiredEntrances = new java.util.HashSet<Long>();
                for (var portal : topology.portals()) if (portalRooms.rooms(portal.position()).stream().anyMatch(ownedRooms::contains))
                    requiredEntrances.add(net.minecraft.world.level.ChunkPos.pack(portal.position().getX() >> 4, portal.position().getZ() >> 4));
                var entrancesHandle = preparation.prepareRequiredChunks(runtime.level(), requiredEntrances);
                chunks.require(entrancesHandle);
                progress.accept(MatchPreparationProgress.stage(MatchPreparationStage.REMOVING_ROOM_BORDERS));
                var cleanup = new RoomBorderCleanupJob(runtime.level(),
                    loaded.matchTemplate()
                        ? java.util.List.of() : topology.roomBorderPositions());
                borderCleanups.put(runtime.runtimeId(), cleanup);
                var entrancesReady = entrancesHandle.future().thenApply(ignored -> (Void) null);
                return CompletableFuture.allOf(cleanup.future(), entrancesReady).thenApplyAsync(ignored -> {
                    requireMatchPreparation(runtime);
                    progress.accept(MatchPreparationProgress.stage(MatchPreparationStage.VALIDATING_PORTALS));
                    new MatchPortalGeometryValidator().validate(runtime.level(), topology, Set.copyOf(ownedRooms));
                    requireMatchPreparation(runtime);
                    progress.accept(MatchPreparationProgress.stage(MatchPreparationStage.PREPARING_SESSION));
                    return new PreparedMatchRuntime(runtime,
                        new net.methanium.veiled.acoustic.AcousticRuntime(runtime.level(), topology, config.acousticSearchMode(), acousticRuntimeWorkers), positions,
                        config.navigationGraphSharing() ? loaded.navigation() : null,
                        chunks.readiness().phaseReady());
                }, server);
            }, server).whenCompleteAsync((ignored, failure) -> {
                progressListeners.remove(runtime.runtimeId());
                var retained = preparationArtifacts.remove(runtime.runtimeId());
                if (retained != null) retained.close();
                if (failure != null) releaseRuntimeArtifacts(runtime.runtimeId());
            }, server);
    }

    private record PlannedArtifacts(LoadedArtifacts loaded, net.methanium.veiled.position.RuntimePositionPlan positions) {}

    private void requireMatchPreparation(RuntimeMap runtime) {
        requireLease(runtime, WorldPurpose.MATCH);
        var handle = matchPreparations.get(runtime.runtimeId());
        if (handle == null)
            throw new java.util.concurrent.CancellationException("Match preparation was released");
        if (handle.readiness().phaseReady().isCompletedExceptionally()) handle.readiness().phaseReady().join();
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
        artifacts.invalidate(new RuntimeArtifactKey("editable", templateId, revision));
    }

    public void invalidateEditorAcoustics(String runtimeId) {
        acoustics.invalidateRuntime(runtimeId);
        var lease = leases.get(runtimeId);
        var geometry = lease == null ? null : net.methanium.veiled.map.EditorWorldMutationTracker.geometry(lease.level());
        if (geometry != null) geometry.dirty.invalidateAll();
    }

    @Override public void invalidateEditorGeometry() {
        for (var lease : java.util.List.copyOf(leases.values()))
            if (lease.purpose() == WorldPurpose.EDIT) invalidateEditorAcoustics(lease.id());
    }

    @Override
    public CompletableFuture<AcousticTopology> inspectEditorAcoustics(RuntimeMap runtime, MapDefinition definition,
            AcousticCompilationKey key) {
        return compileEditorAcoustics(runtime, definition, key);
    }

    @Override
    public CompletableFuture<AcousticTopology> compileEditorAcoustics(RuntimeMap runtime, MapDefinition definition,
            AcousticCompilationKey key) {
        requireLease(runtime, WorldPurpose.EDIT);
        var cached = acoustics.cached(key);
        var geometryStore = net.methanium.veiled.map.EditorWorldMutationTracker.geometry(runtime.level());
        if (geometryStore != null) geometryStore.snapshots.maximumSections(config.geometryCacheSections());
        if (cached.isPresent()) return CompletableFuture.completedFuture(cached.get());
        var existing = inspections.get(key);
        if (existing != null) return existing;
        long loadingStarted = System.nanoTime();
        net.methanium.veiled.map.EditorWorldMutationTracker.protect(runtime.level());
        final ChunkPreparationHandle loading;
        try { loading = preparation.prepareAcousticAreaAsync(runtime.level(), definition); }
        catch (RuntimeException failure) {
            net.methanium.veiled.map.EditorWorldMutationTracker.unprotect(runtime.level());
            throw failure;
        }
        inspectionLoads.put(key, loading);
        var result = loading.future().thenComposeAsync(lease -> {
            try {
                net.methanium.veiled.Veiled.LOGGER.info("Map {} chunk loading completed in {} ms", definition.id(),
                    (System.nanoTime() - loadingStarted) / 1_000_000.0);
                requireLease(runtime, WorldPurpose.EDIT);
                return acoustics.submit(key, runtime.level(), definition)
                    .whenComplete((ignored, failure) -> lease.release());
            } catch (RuntimeException failure) {
                lease.release();
                return CompletableFuture.failedFuture(failure);
            }
        }, server);
        inspections.put(key, result);
        result.whenComplete((ignored, failure) -> {
            net.methanium.veiled.map.EditorWorldMutationTracker.unprotect(runtime.level());
            inspections.remove(key, result);
            inspectionLoads.remove(key, loading);
        });
        return result;
    }

    @Override
    public java.util.Optional<MatchPreparationProgress> editorAcousticProgress(AcousticCompilationKey key) {
        var chunks = inspectionLoads.get(key);
        if (chunks != null && !chunks.future().isDone()) return java.util.Optional.of(new MatchPreparationProgress(
            MatchPreparationStage.LOADING_CHUNKS, chunks.completedChunks(), chunks.requiredChunks(), ""));
        return acoustics.progress(key).map(value -> new MatchPreparationProgress(
            value.phase() == net.methanium.veiled.acoustic.AcousticCompilationJob.Phase.BUILDING_ROOMS
                ? MatchPreparationStage.BUILDING_ROOMS : MatchPreparationStage.SCANNING_ACOUSTICS,
            value.totalSections() > 0 ? value.processedSections() : value.scannedCells(),
            value.totalSections() > 0 ? value.totalSections() : value.totalCells(),
            value.totalSections() > 0 ? "copied=" + value.copiedSections() + ", reused=" + value.reusedSections() : "cells"));
    }

    @Override
    public CompletableFuture<Void> preparePreviewWorld(RuntimeMap runtime) {
        requireLease(runtime, WorldPurpose.PREVIEW);
        return registerPreparation(runtime, WorldPurpose.PREVIEW,
            preparation.preparePreviewAsync(runtime.level(), runtime.definition()));
    }

    private CompletableFuture<Void> registerPreparation(RuntimeMap runtime, WorldPurpose expected,
            ChunkPreparationHandle handle) {
        if (preparations.putIfAbsent(runtime.runtimeId(), handle) != null) {
            handle.cancel();
            throw new IllegalStateException("Runtime already has preparation work: " + runtime.runtimeId());
        }
        return handle.future().thenAcceptAsync(prepared -> requireLease(runtime, expected), server);
    }

    @Override
    public void releasePreparation(RuntimeMap runtime) {
        var pending = matchPreparations.remove(runtime.runtimeId());
        if (pending != null) pending.cancel();
        var prefetch = runtimePrefetch.remove(runtime.runtimeId());
        if (prefetch != null) prefetch.cancel();
        ChunkPreparationHandle handle = preparations.remove(runtime.runtimeId());
        if (handle != null) handle.cancel();
    }

    @Override
    public void activatePreparedRuntime(RuntimeMap runtime) {
        requireMatchPreparation(runtime);
        var chunks = matchPreparations.get(runtime.runtimeId());
        chunks.readiness().phaseReady().join();
        chunks.transferToRuntime();
        matchPreparations.remove(runtime.runtimeId());
        runtimePrefetch.put(runtime.runtimeId(), chunks);
        chunks.readiness().allReady().whenCompleteAsync((ignored, failure) -> {
            if (!runtimePrefetch.remove(runtime.runtimeId(), chunks)) return;
            if (failure != null) {
                net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
                    net.methanium.veiled.debug.performance.PerformanceCounter.CHUNK_BACKGROUND_FAILURES, 1);
                net.methanium.veiled.Veiled.LOGGER.warn("Background chunk preparation failed for {}", runtime.runtimeId(), failure);
            }
            chunks.release();
        }, server);
    }

    @Override
    public PreparationTimeouts preparationTimeouts() { return config.preparationTimeouts(); }
    @Override public PreparationLimits preparationLimits() { return config.preparationLimits(); }

    @Override
    public void cancelPreparation(RuntimeMap runtime) {
        var cleanup = borderCleanups.remove(runtime.runtimeId());
        if (cleanup != null) cleanup.cancel();
        progressListeners.remove(runtime.runtimeId());
        releasePreparation(runtime);
        acoustics.invalidateRuntime(runtime.runtimeId());
        for (var entry : java.util.List.copyOf(inspectionLoads.entrySet())) {
            if (entry.getKey().runtimeId().equals(runtime.runtimeId())) entry.getValue().cancel();
        }
    }

    @Override
    public RuntimeMap createForkEditorWorld(MapDefinition source, String newId, UUID editor) {
        return await(createForkEditorWorldAsync(source, newId, editor));
    }

    @Override
    public CompletableFuture<RuntimeMap> createForkEditorWorldAsync(MapDefinition source, String newId, UUID editor) {
        if (templateEditors.putIfAbsent(newId, editor) != null) {
            throw new IllegalStateException("Template is already being edited");
        }
        String runtimeId = "newmap_" + editor.toString().replace("-", "") + "_" + safeId(newId)
            + "_" + UUID.randomUUID().toString().replace("-", "");
        try {
            MapDefinition definition = new MapDefinition(MapDefinition.CURRENT_SCHEMA, newId, source.displayName(),
                newId, source.playArea(), source.verticalBounds(), source.daySpawn(), source.playerSlots(), source.executionPositions(),
                source.gameDefaults(), 0L, source.meetingArea(), source.cartography(), 0L, source.kind(), source.spatial(), source.panorama());
            return acquireAsync(runtimeId, WorldPurpose.EDIT, editor, definition,
                new WorldSource.Template(source.worldTemplateId(), source.artifactRevision(), true));
        } catch (RuntimeException failure) {
            templateEditors.remove(newId, editor);
            throw failure;
        }
    }

    @Override
    public RuntimeMap createMigrationWorld(MapDefinition legacyMap, UUID administrator) {
        return await(createMigrationWorldAsync(legacyMap, administrator));
    }

    @Override
    public CompletableFuture<RuntimeMap> createMigrationWorldAsync(MapDefinition legacyMap, UUID administrator) {
        String templateId = legacyMap.id();
        UUID previous = templateEditors.putIfAbsent(templateId, administrator);
        if (previous != null && !previous.equals(administrator)) {
            throw new IllegalStateException("Template is already being edited");
        }
        if (leases.values().stream().anyMatch(lease -> lease.purpose() == WorldPurpose.EDIT
                && templateId.equals(lease.templateId()))) {
            templateEditors.remove(templateId, administrator);
            throw new IllegalStateException("Template already has an editor world");
        }
        String runtimeId = "migration_" + administrator.toString().replace("-", "") + "_" + safeId(templateId)
            + "_" + UUID.randomUUID().toString().replace("-", "");
        try {
            MapDefinition runtimeDefinition = new MapDefinition(MapDefinition.CURRENT_SCHEMA, legacyMap.id(),
                legacyMap.displayName(), templateId, legacyMap.playArea(), legacyMap.verticalBounds() == null
                    ? net.methanium.veiled.map.VerticalPlayBounds.aroundPositions(legacyMap.daySpawn(), legacyMap.meetingArea(),
                        legacyMap.playerSlots(), legacyMap.executionPositions()) : legacyMap.verticalBounds(), legacyMap.daySpawn(),
                legacyMap.playerSlots(), legacyMap.executionPositions(), legacyMap.gameDefaults(), legacyMap.revision(),
                legacyMap.meetingArea(), legacyMap.cartography(), legacyMap.artifactRevision(), legacyMap.kind(), legacyMap.spatial(), legacyMap.panorama());
            return acquireAsync(runtimeId, WorldPurpose.EDIT, administrator, runtimeDefinition,
                new WorldSource.ExistingLevel(legacyMap.worldTemplateId()));
        } catch (RuntimeException failure) {
            templateEditors.remove(templateId, administrator);
            throw failure;
        }
    }

    @Override
    public void publishEditorWorld(RuntimeMap editorWorld, MapDefinition definition) {
        requirePublicationLease(editorWorld, definition);
        backend.publishTemplateRevision(definition.worldTemplateId(), definition.artifactRevision(), editorWorld.runtimeId());
    }

    @Override
    public CompletableFuture<Void> publishEditorWorldAsync(RuntimeMap editorWorld, MapDefinition definition) {
        requirePublicationLease(editorWorld, definition);
        return backend.publishTemplateRevisionAsync(definition.worldTemplateId(), definition.artifactRevision(), editorWorld.runtimeId());
    }

    @Override
    public CompletableFuture<Void> publishMatchTemplateAsync(MapDefinition definition, AcousticTopology topology) {
        String id = "match_template_" + UUID.randomUUID().toString().replace("-", "");
        return acquireAsync(id, WorldPurpose.PREVIEW, null, definition,
            new WorldSource.Template(definition.worldTemplateId(), definition.artifactRevision()))
            .thenComposeAsync(runtime -> {
                CompletableFuture<Void> ready;
                try {
                    ready = registerPreparation(runtime, WorldPurpose.PREVIEW, preparation.prepareMatch(runtime.level(), definition))
                        .thenComposeAsync(ignored -> {
                            var cleanup = new RoomBorderCleanupJob(runtime.level(), topology);
                            borderCleanups.put(runtime.runtimeId(), cleanup);
                            return cleanup.future();
                        }, server).thenComposeAsync(ignored -> backend.publishMatchTemplateAsync(
                            definition.worldTemplateId(), definition.artifactRevision(), runtime.runtimeId()), server);
                } catch (RuntimeException failure) { ready = CompletableFuture.failedFuture(failure); }
                return ready.whenCompleteAsync((ignored, failure) -> {
                    try { release(runtime); }
                    catch (RuntimeException cleanup) { templateCleanup.put(runtime.runtimeId(), runtime); throw cleanup; }
                }, server);
            }, server);
    }

    private void requirePublicationLease(RuntimeMap editorWorld, MapDefinition definition) {
        WorldLease lease = requireLease(editorWorld, WorldPurpose.EDIT);
        if (!definition.worldTemplateId().equals(lease.templateId())) {
            throw new IllegalStateException("Editor lease does not own template " + definition.worldTemplateId());
        }
        if (definition.worldTemplateId().equals(config.lobbyLevelId())) throw
            new IllegalStateException("The permanent lobby dimension cannot be a map template");
    }

    @Override
    public void discardPublishedRevision(MapDefinition definition) {
        if (artifactPins.pinned(definition.worldTemplateId(), definition.artifactRevision())) throw new IllegalStateException("Published revision is retained by a spatial release");
        backend.deleteTemplateRevision(definition.worldTemplateId(), definition.artifactRevision());
        acousticArtifacts.delete(definition.worldTemplateId(), definition.artifactRevision());
        acousticArtifacts.navigationArtifacts().delete(definition.worldTemplateId(), definition.artifactRevision());
        invalidatePublishedAcoustics(definition.worldTemplateId(), definition.artifactRevision());
    }

    @Override
    public void release(RuntimeMap runtimeMap) {
        WorldLease lease = requireLease(runtimeMap, runtimeMap.purpose());
        if (!lease.level().players().isEmpty()) {
            String occupants = lease.level().players().stream()
                .map(player -> player.getGameProfile().name() + "/" + player.getUUID())
                .collect(java.util.stream.Collectors.joining(", "));
            throw new IllegalStateException("Runtime world " + runtimeMap.runtimeId()
                + " still contains players [" + occupants + "]");
        }
        cancelPreparation(runtimeMap);
        var residency = lobbyResidency.remove(runtimeMap.runtimeId());
        if (residency != null) residency.cancel();
        net.methanium.veiled.acoustic.AcousticRuntime.release(runtimeMap.level());
        backend.deleteWorld(lease.id());
        releaseRuntimeArtifacts(runtimeMap.runtimeId());
        net.methanium.veiled.map.EditorWorldMutationTracker.runtimeReleased(runtimeMap);
        if (lease.purpose() == WorldPurpose.EDIT) templateEditors.remove(lease.templateId(), lease.owner());
        // Keep the lease until all release bookkeeping succeeds. Backend deletion is retryable.
        leases.remove(lease.id(), lease);
        releaseMatchSource(lease.id());
    }

    private LoadedArtifacts retainRuntimeArtifacts(RuntimeMap runtime, LoadedArtifacts loaded) {
        var existing = runtimeArtifacts.get(runtime.runtimeId());
        if (existing != null) return existing.value();
        var topology = loaded.topology();
        long cells = topology.grid().cellCount();
        long decoded = Math.addExact(cells * (Byte.BYTES + Integer.BYTES),
            topology.portals().size() * 160L + topology.roomBorderPositions().size() * 32L);
        var graph = loaded.navigation() == null ? topology.navigation() : loaded.navigation().graph();
        if (graph != null) decoded += graph.nodes().size() * 96L
            + graph.adjacency().stream().mapToLong(edges -> 24L + edges.size() * 48L).sum() + graph.portals().size() * 32L;
        var lease = artifacts.admit(artifactKey(runtime), loaded, new ArtifactResidency.Weight(
            loaded.navigation() == null ? 0 : loaded.navigation().length(), decoded),
            (data, retain) -> new LoadedArtifacts(data.topology(), data.navigation() == null ? null
                : data.navigation().withOwnership(retain), data.matchTemplate()));
        runtimeArtifacts.put(runtime.runtimeId(), lease);
        return lease.value();
    }
    private void releaseRuntimeArtifacts(String runtimeId) {
        var retained = runtimeArtifacts.remove(runtimeId); if (retained != null) retained.close();
    }

    private RuntimeArtifactKey artifactKey(RuntimeMap runtime) {
        var source = matchSources.get(runtime.runtimeId());
        return new RuntimeArtifactKey(source == null ? "editable" : source.namespace(),
            runtime.definition().worldTemplateId(), runtime.definition().artifactRevision());
    }

    private boolean hasMatchTemplate(ResolvedMatchSource source, RuntimeArtifactKey key) {
        return source == null ? backend.hasMatchTemplate(key.templateId(), key.revision())
            : source.templates().matchVariants().exists(key.templateId(), key.revision());
    }

    private void releaseMatchSource(String runtimeId) {
        var source = matchSources.remove(runtimeId);
        if (source != null) source.close();
    }

    @Override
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

    private CompletableFuture<RuntimeMap> acquireAsync(String id, WorldPurpose purpose, UUID owner, MapDefinition map, WorldSource source) {
        // Lease maps are server-thread confined, regardless of the backend's completion thread.
        if (!server.isSameThread()) {
            throw new IllegalStateException("World host mutation outside server thread");
        }
        if (leases.containsKey(id)) throw new IllegalStateException("World already leased: " + id);
        return backend.cloneWorldAsync(source, id).thenApplyAsync(level -> {
            WorldLease lease = new WorldLease(id, purpose, owner, map.worldTemplateId(), level);
            boolean leaseInstalled = false;
            try {
                if (leases.putIfAbsent(id, lease) != null)
                    throw new IllegalStateException("World already leased: " + id);
                leaseInstalled = true;
                if (purpose == WorldPurpose.LOBBY && !map.verticalBounds().equals(map.verticalBounds().clampedTo(level.getMinY(), level.getMaxY())))
                    throw new IllegalArgumentException("Lobby compiled bounds exceed dimension stem");
                MapDefinition bounded = new MapDefinition(map.schemaVersion(), map.id(), map.displayName(), map.worldTemplateId(),
                    map.playArea(), map.verticalBounds().clampedTo(level.getMinY(), level.getMaxY()), map.daySpawn(),
                    map.playerSlots(), map.executionPositions(), map.gameDefaults(), map.revision(), map.meetingArea(), map.cartography(), map.artifactRevision(), map.kind(), map.spatial(), map.panorama());
                return new RuntimeMap(bounded, id, level, purpose);
            } catch (RuntimeException failure) {
                if (leaseInstalled) leases.remove(id, lease);
                try { backend.rollbackClone(id); }
                catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
                throw failure;
            }
        }, server).whenCompleteAsync((runtime, failure) -> {
            if (failure != null && purpose == WorldPurpose.EDIT) templateEditors.remove(map.worldTemplateId(), owner);
        }, server);
    }

    private RuntimeMap await(CompletableFuture<RuntimeMap> ready) {
        server.managedBlock(ready::isDone);
        return ready.join();
    }

    private WorldLease requireLease(RuntimeMap runtime, WorldPurpose expected) {
        WorldLease lease = leases.get(runtime.runtimeId());
        if (lease == null) throw new IllegalStateException("No world lease: " + runtime.runtimeId());
        if (lease.purpose() != expected) throw new IllegalStateException("World lease purpose mismatch: " + lease.purpose());
        if (lease.level() != runtime.level()) throw new IllegalStateException("Runtime level does not match lease");
        return lease;
    }

    private static String safeId(String value) {
        return value.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9_.-]", "_");
    }
}
