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
import net.minecraft.world.level.Level;
import net.methanium.veiled.acoustic.AcousticCompilationCoordinator;
import net.methanium.veiled.acoustic.AcousticCompilationKey;
import net.methanium.veiled.acoustic.AcousticTopology;

public final class MinecraftWorldHost implements WorldHost {
    private final MinecraftServer server;
    private final DynamicDimensionBackend backend;
    private final VeiledWorldConfig config;
    private final WorldPreparationService preparation;
    private final AcousticCompilationCoordinator acoustics;
    private final java.util.concurrent.ExecutorService acousticWorkers = java.util.concurrent.Executors.newFixedThreadPool(
        Math.max(1, Runtime.getRuntime().availableProcessors() - 1), runnable -> {
        Thread thread = new Thread(runnable, "Veiled-Acoustic-Worker");
        thread.setDaemon(true);
        return thread;
    });
    private final net.methanium.veiled.acoustic.AcousticArtifactStore acousticArtifacts;
    private final Map<net.methanium.veiled.acoustic.PublishedAcousticKey, AcousticTopology> publishedAcoustics = new HashMap<>();
    private final Map<String, java.util.function.Consumer<MatchPreparationProgress>> progressListeners = new HashMap<>();
    private final Map<AcousticCompilationKey, CompletableFuture<AcousticTopology>> inspections = new HashMap<>();
    private final Map<AcousticCompilationKey, ChunkPreparationHandle> inspectionLoads = new HashMap<>();
    private final Map<String, WorldLease> leases = new HashMap<>();
    private final Map<String, ChunkPreparationHandle> preparations = new HashMap<>();
    private final Map<String, UUID> templateEditors = new HashMap<>();
    private final Map<MatchId, String> matchCreations = new HashMap<>();

    public MinecraftWorldHost(MinecraftServer server, DynamicDimensionBackend backend, VeiledWorldConfig config) {
        this(server, backend, config, new net.methanium.veiled.acoustic.AcousticArtifactStore(
            net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().resolve("veiled-worlds/acoustics")));
    }

    public MinecraftWorldHost(MinecraftServer server, DynamicDimensionBackend backend, VeiledWorldConfig config,
            net.methanium.veiled.acoustic.AcousticArtifactStore artifacts) {
        this(server, backend, config, new WorldPreparationService(), artifacts);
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
        this.preparation = preparation;
        acousticArtifacts = artifacts;
        acoustics = new AcousticCompilationCoordinator(config.acousticBudget(), acousticWorkers);
    }

    @Override
    public void tick() {
        acoustics.tick(config.acousticScanMode());
        for (var entry : java.util.List.copyOf(progressListeners.entrySet())) {
            var chunks = preparations.get(entry.getKey());
            if (chunks != null && !chunks.future().isDone()) entry.getValue().accept(new MatchPreparationProgress(
                MatchPreparationStage.LOADING_CHUNKS, chunks.completedChunks(), chunks.requiredChunks(), ""));
        }
    }

    @Override
    public void shutdown() {
        for (String runtimeId : java.util.List.copyOf(matchCreations.values())) backend.cancelClone(runtimeId);
        for (WorldLease lease : java.util.List.copyOf(leases.values())) {
            acoustics.invalidateRuntime(lease.id());
        }
        for (var handle : java.util.List.copyOf(preparations.values())) handle.cancel();
        for (var handle : java.util.List.copyOf(inspectionLoads.values())) handle.cancel();
        preparations.clear();
        progressListeners.clear();
        publishedAcoustics.clear();
        backend.shutdown();
        acousticWorkers.shutdownNow();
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
        for (WorldLease lease : leases.values()) {
            switch (lease.purpose()) {
                case MATCH -> match++;
                case EDIT -> edit++;
                case PREVIEW -> preview++;
            }
        }
        return new WorldHostDiagnostics(leases.size(), match, edit, preview, preparations.size(),
            backend.diagnostics(), acoustics.jobCount(), acoustics.cacheCount() + publishedAcoustics.size());
    }

    @Override
    public WorldState templateState(MapDefinition map) {
        return backend.templateState(map.worldTemplateId(), map.revision());
    }

    @Override
    public WorldState templateState(MapDefinition map, WorldPurpose purpose) {
        return backend.templateState(map.worldTemplateId(), map.revision(), purpose == WorldPurpose.EDIT);
    }

    @Override
    public RuntimeMap createMatchWorld(MapDefinition map, MatchId matchId) {
        return await(createMatchWorldAsync(map, matchId));
    }

    @Override
    public CompletableFuture<RuntimeMap> createMatchWorldAsync(MapDefinition map, MatchId matchId) {
        String runtimeId = "match_" + matchId.value().toString().replace("-", "") + "_" + safeId(map.id());
        matchCreations.put(matchId, runtimeId);
        try {
            return acquireAsync(runtimeId, WorldPurpose.MATCH, null, map,
                new WorldSource.Template(map.worldTemplateId(), map.revision()))
                .whenComplete((ignored, failure) -> matchCreations.remove(matchId));
        } catch (RuntimeException failure) {
            matchCreations.remove(matchId);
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
                new WorldSource.Template(map.worldTemplateId(), map.revision(), true));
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
            new WorldSource.Template(map.worldTemplateId(), map.revision()));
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
        return registerPreparation(runtime, WorldPurpose.MATCH,
            preparation.prepareMatch(runtime.level(), runtime.definition())).thenApplyAsync(ignored -> {
                requireLease(runtime, WorldPurpose.MATCH);
                progress.accept(MatchPreparationProgress.stage(MatchPreparationStage.LOADING_ACOUSTICS));
                var key = new net.methanium.veiled.acoustic.PublishedAcousticKey(
                    runtime.definition().worldTemplateId(), runtime.definition().revision());
                AcousticTopology topology = publishedAcoustics.computeIfAbsent(key,
                    value -> acousticArtifacts.load(value.templateId(), value.revision()));
                progress.accept(MatchPreparationProgress.stage(MatchPreparationStage.VALIDATING_ACOUSTICS));
                var positions = new net.methanium.veiled.position.RuntimePositionPlanBuilder()
                    .build(runtime.definition(), topology);
                for (var pos : topology.roomBorderPositions()) runtime.level().setBlockAndUpdate(pos,
                    net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
                return new PreparedMatchRuntime(runtime,
                    new net.methanium.veiled.acoustic.AcousticRuntime(runtime.level(), topology), positions);
            }, server).whenComplete((ignored, failure) -> progressListeners.remove(runtime.runtimeId()));
    }

    @Override
    public boolean hasCompiledAcoustics(MapDefinition map) {
        return acousticArtifacts.exists(map.worldTemplateId(), map.revision());
    }

    @Override
    public void publishCompiledAcoustics(MapDefinition definition, AcousticTopology topology) {
        publishedAcoustics.put(new net.methanium.veiled.acoustic.PublishedAcousticKey(
            definition.worldTemplateId(), definition.revision()), topology);
    }

    @Override
    public void invalidatePublishedAcoustics(String templateId, long revision) {
        publishedAcoustics.remove(new net.methanium.veiled.acoustic.PublishedAcousticKey(templateId, revision));
    }

    public void invalidateEditorAcoustics(String runtimeId) {
        acoustics.invalidateRuntime(runtimeId);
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
        if (cached.isPresent()) return CompletableFuture.completedFuture(cached.get());
        var existing = inspections.get(key);
        if (existing != null) return existing;
        long loadingStarted = System.nanoTime();
        var loading = preparation.prepareAcousticAreaAsync(runtime.level(), definition);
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
            value.scannedCells(), value.totalCells(), ""));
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
        ChunkPreparationHandle handle = preparations.remove(runtime.runtimeId());
        if (handle != null) handle.cancel();
    }

    @Override
    public PreparationTimeouts preparationTimeouts() { return config.preparationTimeouts(); }

    @Override
    public void cancelPreparation(RuntimeMap runtime) {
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
                source.gameDefaults(), 0L, source.meetingArea());
            return acquireAsync(runtimeId, WorldPurpose.EDIT, editor, definition,
                new WorldSource.Template(source.worldTemplateId(), source.revision(), true));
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
                legacyMap.displayName(), templateId, legacyMap.playArea(), legacyMap.daySpawn(),
                legacyMap.playerSlots(), legacyMap.executionPositions(), legacyMap.gameDefaults(), legacyMap.revision(),
                legacyMap.meetingArea());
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
        backend.publishTemplateRevision(definition.worldTemplateId(), definition.revision(), editorWorld.runtimeId());
    }

    @Override
    public CompletableFuture<Void> publishEditorWorldAsync(RuntimeMap editorWorld, MapDefinition definition) {
        requirePublicationLease(editorWorld, definition);
        return backend.publishTemplateRevisionAsync(definition.worldTemplateId(), definition.revision(), editorWorld.runtimeId());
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
        backend.deleteTemplateRevision(definition.worldTemplateId(), definition.revision());
        acousticArtifacts.delete(definition.worldTemplateId(), definition.revision());
        invalidatePublishedAcoustics(definition.worldTemplateId(), definition.revision());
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
        backend.deleteWorld(lease.id());
        leases.remove(lease.id(), lease);
        net.methanium.veiled.map.EditorWorldMutationTracker.runtimeReleased(runtimeMap);
        if (lease.purpose() == WorldPurpose.MATCH) net.methanium.veiled.voice.VeiledVoiceRouting.clear();
        if (lease.purpose() == WorldPurpose.EDIT) templateEditors.remove(lease.templateId(), lease.owner());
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
                .add(map.revision());
        }
        for (var entry : referenced.entrySet()) {
            var unreferenced = backend.templateRevisions(entry.getKey()).stream()
                .filter(revision -> !entry.getValue().contains(revision))
                .sorted(java.util.Comparator.reverseOrder()).toList();
            for (int index = retainedUnreferencedRevisions; index < unreferenced.size(); index++) {
                backend.deleteTemplateRevision(entry.getKey(), unreferenced.get(index));
                acousticArtifacts.delete(entry.getKey(), unreferenced.get(index));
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
                MapDefinition bounded = new MapDefinition(map.schemaVersion(), map.id(), map.displayName(), map.worldTemplateId(),
                    map.playArea(), map.verticalBounds().clampedTo(level.getMinY(), level.getMaxY()), map.daySpawn(),
                    map.playerSlots(), map.executionPositions(), map.gameDefaults(), map.revision(), map.meetingArea());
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
