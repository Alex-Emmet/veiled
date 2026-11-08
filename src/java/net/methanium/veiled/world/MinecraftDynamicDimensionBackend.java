package net.methanium.veiled.world;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.mixin.MinecraftServerWorldAccess;
import net.methanium.veiled.Veiled;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.storage.LevelStorageSource;

/** Owns disposable runtime storage, dimension snapshots, ServerLevel lifecycle coordination, and cleanup state. */
public final class MinecraftDynamicDimensionBackend implements DynamicDimensionBackend {
    private static final boolean TRACK_RELEASED_LEVELS = Boolean.getBoolean("veiled.debug.runtime-retention");
    private final java.lang.ref.ReferenceQueue<ServerLevel> releasedLevelQueue = new java.lang.ref.ReferenceQueue<>();
    private final Map<String, ReleasedLevelReference> releasedLevels = new java.util.LinkedHashMap<>();

    private static final class ReleasedLevelReference extends java.lang.ref.WeakReference<ServerLevel> {
        final String runtimeId;
        final long releasedAtTick;

        ReleasedLevelReference(String runtimeId, long releasedAtTick, ServerLevel level,
                java.lang.ref.ReferenceQueue<ServerLevel> queue) {
            super(level, queue);
            this.runtimeId = runtimeId;
            this.releasedAtTick = releasedAtTick;
        }
    }
    private static final class RuntimeLevel {
        private final ServerLevel level;
        private final LevelStorageSource.LevelStorageAccess storage;
        private final ResourceKey<Level> key;
        private final Path root;
        private final String stemSourceId;
        private RuntimeReleaseState releaseState = RuntimeReleaseState.ATTACHED;
        private RuntimeLevel(ServerLevel level, LevelStorageSource.LevelStorageAccess storage,
                ResourceKey<Level> key, Path root, String stemSourceId) {
            this.level = level; this.storage = storage; this.key = key; this.root = root; this.stemSourceId = stemSourceId;
        }
        ServerLevel level() { return level; }
        LevelStorageSource.LevelStorageAccess storage() { return storage; }
        ResourceKey<Level> key() { return key; }
        Path root() { return root; }
        String stemSourceId() { return stemSourceId; }
    }

    private enum RuntimeReleaseState { ATTACHED, UNREGISTERED, LEVEL_CLOSED, STORAGE_CLOSED, QUARANTINED }

    private record TemplateSource(Path dimensionData, String stemSourceId) {}

    private final MinecraftServer server;
    private final Path runtimeRoot;
    private final Path trashRoot;
    private final LevelStorageSource runtimeStorage;
    private final WorldTemplateStore templates;
    private final WorldTemplateStore matchTemplates;
    private final ServerLevelLifecycle lifecycle;
    private final Map<String, RuntimeLevel> active = new java.util.HashMap<>();
    private final WorldIoExecutor io;
    private final CompletableFuture<Void> recoveryReady;
    private boolean stopping;
    private final DimensionSnapshotCopier dimensionCopier = new DimensionSnapshotCopier();
    private final java.util.Set<String> preparing = new java.util.HashSet<>();
    private final java.util.Map<String, java.util.concurrent.atomic.AtomicBoolean> cloneCancellations = new java.util.HashMap<>();
    private final java.util.Map<String, java.util.concurrent.atomic.AtomicBoolean> waitingClones = new java.util.HashMap<>();
    private final Map<ServerLevel, SourceSnapshot> sourceSnapshots = new java.util.IdentityHashMap<>();

    private static final class SourceSnapshot {
        private final boolean noSave;
        private int readers = 1;
        private SourceSnapshot(boolean noSave) { this.noSave = noSave; }
    }

    public MinecraftDynamicDimensionBackend(MinecraftServer server) {
        this(server, new MinecraftServerLevelLifecycle(server), new WorldTemplateStore(FabricLoader.getInstance().getGameDir()
            .resolve("veiled-worlds").resolve("templates")),
            FabricLoader.getInstance().getGameDir().resolve("veiled-worlds").resolve("runtime"));
    }

    public MinecraftDynamicDimensionBackend(MinecraftServer server, ServerLevelLifecycle lifecycle,
            WorldTemplateStore templates, Path runtimeRoot) {
        this(server, lifecycle, templates, runtimeRoot, new WorldIoExecutor());
    }

    MinecraftDynamicDimensionBackend(MinecraftServer server, ServerLevelLifecycle lifecycle,
            WorldTemplateStore templates, Path runtimeRoot, WorldIoExecutor io) {
        this.server = server;
        this.lifecycle = lifecycle;
        this.runtimeRoot = runtimeRoot;
        this.trashRoot = runtimeRoot.resolveSibling("trash");
        this.templates = templates;
        matchTemplates = templates.matchVariants();
        this.io = io;
        runtimeStorage = LevelStorageSource.createDefault(runtimeRoot);
        recoveryReady = io.run(() -> {
            Files.createDirectories(runtimeRoot);
            try (var worlds = Files.newDirectoryStream(runtimeRoot)) {
                for (Path world : worlds) FileTreeOps.deleteTree(world);
            }
            FileTreeOps.deleteTree(trashRoot);
        });
        recoveryReady.whenComplete((ignored, failure) -> {
            if (failure != null) Veiled.LOGGER.error("Veiled runtime recovery failed; world allocation is blocked", failure);
        });
    }

    @Override
    public ServerLevel cloneWorld(WorldSource source, String targetId) {
        CompletableFuture<ServerLevel> ready = cloneWorldAsync(source, targetId);
        server.managedBlock(ready::isDone);
        return ready.join();
    }

    @Override
    public CompletableFuture<ServerLevel> cloneWorldAsync(WorldSource source, String targetId) {
        requireServerThread();
        if (stopping) return CompletableFuture.failedFuture(new IllegalStateException("World backend is stopping"));
        if (active.containsKey(targetId) || preparing.contains(targetId) || waitingClones.containsKey(targetId)) {
            throw new IllegalStateException("Runtime dimension already exists: " + targetId);
        }
        var cancelled = new java.util.concurrent.atomic.AtomicBoolean();
        waitingClones.put(targetId, cancelled);
        return recoveryReady.thenComposeAsync(ignored -> {
            if (cancelled.get()) return CompletableFuture.<ServerLevel>failedFuture(
                new java.util.concurrent.CancellationException("Runtime creation cancelled before recovery"));
            return beginClone(source, targetId);
        }, server).whenCompleteAsync((level, failure) -> waitingClones.remove(targetId), server);
    }

    private CompletableFuture<ServerLevel> beginClone(WorldSource source, String targetId) {
        requireServerThread();
        if (stopping) return CompletableFuture.failedFuture(new IllegalStateException("World backend is stopping"));
        if (active.containsKey(targetId) || !preparing.add(targetId)) {
            throw new IllegalStateException("Runtime dimension already exists: " + targetId);
        }
        var cancelled = new java.util.concurrent.atomic.AtomicBoolean();
        cloneCancellations.put(targetId, cancelled);
        try {
            Veiled.LOGGER.info("Creating runtime {} from {}", targetId, describe(source));
            TemplateSource template = source instanceof WorldSource.Template managed
                ? templateSource(sourceTemplates(managed), managed.templateId(), managed.revision()) : null;
            if (source instanceof WorldSource.Template managed && template == null)
                throw new IllegalStateException("Missing map template revision: " + managed.templateId());
            String stemSourceId = stemSourceId(source);
            ResourceKey<Level> sourceKey = levelKey(stemSourceId);
            Identifier targetIdentifier = RuntimeDimensionIds.create(targetId);
            ResourceKey<Level> targetKey = ResourceKey.create(Registries.DIMENSION, targetIdentifier);
            if (server.getLevel(targetKey) != null) {
                throw new IllegalStateException("Runtime dimension already exists: " + targetId);
            }

            ResourceKey<LevelStem> stemKey = ResourceKey.create(Registries.LEVEL_STEM, sourceKey.identifier());
            LevelStem stem = server.registryAccess().lookupOrThrow(Registries.LEVEL_STEM)
                .getValue(stemKey);
            if (stem == null) throw new IllegalStateException("Unknown map dimension template: " + stemSourceId);
            Path root = runtimeRoot.resolve(targetId);
            Path sourceDimension = switch (source) {
                case WorldSource.Template ignored -> template.dimensionData();
                case WorldSource.ExistingLevel ignored -> {
                    ServerLevel level = server.getLevel(sourceKey);
                    if (level == null) throw net.methanium.veiled.server.VeiledOperationException.translated(
                        "error.veiled.world.level_unloaded", sourceKey.identifier());
                    yield ((MinecraftServerWorldAccess) server).veiled$storageAccess().getDimensionPath(sourceKey);
                }
                case WorldSource.Directory directory -> validateWorldDirectory(directory.path());
                case WorldSource.Generated ignored -> null;
            };
            ServerLevel snapshotSource = source instanceof WorldSource.ExistingLevel ? server.getLevel(sourceKey) : null;
            if (snapshotSource != null) holdSourceSnapshot(snapshotSource);
            CompletableFuture<ServerLevel> ready;
            try {
                ready = io.supplyTimed(net.methanium.veiled.debug.performance.PerformanceStage.TEMPLATE_COPY, () -> {
                    LevelStorageSource.LevelStorageAccess storage = null;
                    try {
                        if (source instanceof WorldSource.Template managed) {
                            var sourceTemplates = sourceTemplates(managed);
                            if (managed.allowLegacyEditor() && !sourceTemplates.hasManifest(managed.templateId(), managed.revision())) {
                                Veiled.LOGGER.warn("Opening legacy template {}@{} for editing without an integrity manifest; save a new revision before playing",
                                    managed.templateId(), managed.revision());
                            } else {
                                try (var ignored = net.methanium.veiled.debug.performance.PerformanceTimer.start(
                                        net.methanium.veiled.debug.performance.PerformanceStage.TEMPLATE_VERIFY)) {
                                    var validation = sourceTemplates.validate(managed.templateId(), managed.revision(), true);
                                    if (!validation.valid()) throw new IOException(validation.reason());
                                }
                            }
                        }
                        Files.createDirectories(root);
                        storage = runtimeStorage.createAccess(targetId);
                        if (cancelled.get()) throw new java.util.concurrent.CancellationException("Runtime creation cancelled");
                        if (sourceDimension != null) dimensionCopier.copyDimension(
                            sourceDimension, storage.getDimensionPath(targetKey), cancelled::get);
                        return storage;
                    } catch (Throwable failure) {
                        if (storage != null) {
                            try { storage.safeClose(); }
                            catch (Throwable cleanup) { failure.addSuppressed(cleanup); }
                        }
                        try { FileTreeOps.deleteTree(root); }
                        catch (Throwable cleanup) { failure.addSuppressed(cleanup); }
                        throw new java.util.concurrent.CompletionException(failure);
                    }
                }).thenApplyAsync(storage -> {
                    if (cancelled.get()) {
                        var failure = new java.util.concurrent.CancellationException("Runtime creation cancelled");
                        try { storage.safeClose(); }
                        catch (Throwable cleanup) { failure.addSuppressed(cleanup); }
                        scheduleDirectoryDeletion(root, failure);
                        throw failure;
                    }
                    return attachRuntime(targetId, storage, targetKey, stem, root, stemSourceId);
                }, server);
            } catch (Throwable failure) {
                if (snapshotSource != null) releaseSourceSnapshot(snapshotSource);
                throw failure;
            }
            return ready.whenCompleteAsync((level, failure) -> {
                preparing.remove(targetId);
                cloneCancellations.remove(targetId);
                if (snapshotSource != null) releaseSourceSnapshot(snapshotSource);
            }, server);
        } catch (Throwable failure) {
            preparing.remove(targetId);
            cloneCancellations.remove(targetId);
            if (failure instanceof RuntimeException runtimeFailure) throw runtimeFailure;
            if (failure instanceof Error error) throw error;
            throw new IllegalStateException(failure);
        }
    }

    @Override
    public void cancelClone(String runtimeId) {
        requireServerThread();
        var cancelled = cloneCancellations.get(runtimeId);
        if (cancelled != null) cancelled.set(true);
        cancelled = waitingClones.get(runtimeId);
        if (cancelled != null) cancelled.set(true);
    }

    private ServerLevel attachRuntime(String targetId, LevelStorageSource.LevelStorageAccess storage,
            ResourceKey<Level> targetKey, LevelStem stem, Path root, String stemSourceId) {
        requireServerThread();
        ServerLevel attached = null;
        try {
            ServerLevel level;
            try (var ignored = net.methanium.veiled.debug.performance.PerformanceTimer.start(
                    net.methanium.veiled.debug.performance.PerformanceStage.DIMENSION_ATTACH)) {
                level = lifecycle.attach(storage, targetKey, stem);
            }
            attached = level;
            active.put(targetId, new RuntimeLevel(level, storage, targetKey, root, stemSourceId));
            storage.saveDataTag(server.getWorldData());
            return level;
        } catch (Throwable failure) {
            active.remove(targetId);
            if (attached != null) {
                try { lifecycle.unregister(targetKey, attached); }
                catch (Throwable cleanup) { failure.addSuppressed(cleanup); }
                try { lifecycle.close(attached); }
                catch (Throwable cleanup) { failure.addSuppressed(cleanup); }
            }
            try { storage.safeClose(); }
            catch (Throwable cleanup) { failure.addSuppressed(cleanup); }
            scheduleDirectoryDeletion(root, failure);
            if (failure instanceof RuntimeException runtimeFailure) throw runtimeFailure;
            if (failure instanceof Error error) throw error;
            throw new IllegalStateException(failure);
        }
    }

    private void holdSourceSnapshot(ServerLevel level) {
        SourceSnapshot existing = sourceSnapshots.get(level);
        if (existing != null) {
            existing.readers++;
            return;
        }
        net.methanium.veiled.map.EditorWorldMutationTracker.protect(level);
        try { level.save(null, true, false); }
        catch (RuntimeException | Error failure) {
            net.methanium.veiled.map.EditorWorldMutationTracker.unprotect(level);
            throw failure;
        }
        sourceSnapshots.put(level, new SourceSnapshot(level.noSave));
        // Keep the flushed source stable while workers read its region files.
        level.noSave = true;
    }

    private void releaseSourceSnapshot(ServerLevel level) {
        SourceSnapshot snapshot = sourceSnapshots.get(level);
        if (--snapshot.readers == 0) {
            level.noSave = snapshot.noSave;
            sourceSnapshots.remove(level);
            net.methanium.veiled.map.EditorWorldMutationTracker.unprotect(level);
        }
    }

    @Override
    public void saveWorld(String id) {
        try {
            requireServerThread();
            RuntimeLevel runtime = requireRuntime(id);
            if (sourceSnapshots.containsKey(runtime.level())) throw new IllegalStateException("Runtime is being copied: " + id);
            runtime.level().save(null, true, false);
            runtime.storage().saveDataTag(server.getWorldData());
        } catch (Throwable failure) {
            if (failure instanceof RuntimeException runtimeFailure) throw runtimeFailure;
            if (failure instanceof Error error) throw error;
            throw new IllegalStateException(failure);
        }
    }

    @Override
    public void deleteWorld(String id) {
        RuntimeLevel runtime = active.get(id);
        if (runtime == null) return;
        try (var ignored = net.methanium.veiled.debug.performance.PerformanceTimer.start(
                net.methanium.veiled.debug.performance.PerformanceStage.RUNTIME_RELEASE)) {
            requireServerThread();
            releaseRuntime(id, runtime);
        } catch (Throwable failure) {
            Veiled.LOGGER.error("Failed to release Veiled runtime {} while in state {}", id, runtime.releaseState, failure);
            if (failure instanceof RuntimeException runtimeFailure) throw runtimeFailure;
            if (failure instanceof Error error) throw error;
            throw new IllegalStateException(failure);
        }
    }

    private void releaseRuntime(String id, RuntimeLevel runtime) throws IOException {
        if (sourceSnapshots.containsKey(runtime.level())) throw new IllegalStateException("Runtime is being copied: " + id);
        if (!runtime.level().players().isEmpty()) {
            String occupants = runtime.level().players().stream()
                .map(player -> player.getGameProfile().name() + "/" + player.getUUID())
                .collect(java.util.stream.Collectors.joining(", "));
            throw new IllegalStateException("Cannot unload runtime " + id + " while occupied by [" + occupants + "]");
        }
        if (runtime.releaseState == RuntimeReleaseState.ATTACHED) {
            lifecycle.unregister(runtime.key(), runtime.level());
            runtime.releaseState = RuntimeReleaseState.UNREGISTERED;
        }
        if (runtime.releaseState == RuntimeReleaseState.UNREGISTERED) {
            lifecycle.close(runtime.level());
            runtime.releaseState = RuntimeReleaseState.LEVEL_CLOSED;
        }
        if (runtime.releaseState == RuntimeReleaseState.LEVEL_CLOSED) {
            try (var ignored = net.methanium.veiled.debug.performance.PerformanceTimer.start(
                    net.methanium.veiled.debug.performance.PerformanceStage.STORAGE_CLOSE)) {
                runtime.storage().close();
            }
            runtime.releaseState = RuntimeReleaseState.STORAGE_CLOSED;
        }
        Path quarantined = FileTreeOps.quarantine(runtime.root(), trashRoot);
        runtime.releaseState = RuntimeReleaseState.QUARANTINED;
        if (!active.remove(id, runtime)) throw new IllegalStateException("Runtime registry changed while releasing " + id);
        io.runTimed(net.methanium.veiled.debug.performance.PerformanceStage.DEFERRED_CLEANUP,
            () -> FileTreeOps.deleteTree(quarantined)).exceptionally(failure -> {
            Veiled.LOGGER.warn("Deferred cleanup failed for {}", quarantined, failure);
            return null;
        });
        if (TRACK_RELEASED_LEVELS) {
            reapReleasedLevels();
            releasedLevels.put(id, new ReleasedLevelReference(id, server.getTickCount(),
                runtime.level(), releasedLevelQueue));
        }
    }

    @Override
    public void shutdown() {
        requireServerThread();
        stopping = true;
        cloneCancellations.values().forEach(flag -> flag.set(true));
        waitingClones.values().forEach(flag -> flag.set(true));
        // Pump Minecraft's task queue so snapshot/attachment continuations can settle before closing I/O.
        server.managedBlock(() -> waitingClones.isEmpty() && preparing.isEmpty() && sourceSnapshots.isEmpty());
        var drained = io.drain();
        server.managedBlock(drained::isDone);
        // Operation futures already report failures. Draining must not rethrow a settled recovery failure
        // depending on whether its worker removed it from the pending set before shutdown arrived.
        drained.handle((ignored, failure) -> null).join();
    }

    private void reapReleasedLevels() {
        ReleasedLevelReference reference;
        while ((reference = (ReleasedLevelReference) releasedLevelQueue.poll()) != null) {
            releasedLevels.remove(reference.runtimeId, reference);
        }
    }

    @Override
    public DynamicWorldDiagnostics diagnostics() {
        requireServerThread();
        if (TRACK_RELEASED_LEVELS) reapReleasedLevels();
        int registered = 0;
        for (ServerLevel level : server.getAllLevels()) {
            if (RuntimeDimensionIds.isRuntime(level)) registered++;
        }
        var runtimes = active.entrySet().stream().map(entry -> {
            RuntimeLevel runtime = entry.getValue();
            return new DynamicWorldDiagnostics.RuntimeDiagnostic(entry.getKey(), runtime.releaseState.name(),
                runtime.level().players().size(), runtime.level().getChunkSource().getLoadedChunksCount(),
                runtime.level().getChunkSource().hasActiveTickets());
        }).toList();
        return new DynamicWorldDiagnostics(active.size(), preparing.size(), sourceSnapshots.size(), registered,
            TRACK_RELEASED_LEVELS ? releasedLevels.size() : 0, runtimes,
            stopping ? "STOPPING" : recoveryReady.isCompletedExceptionally() ? "FAILED"
                : recoveryReady.isDone() ? "READY" : "RECOVERING");
    }

    @Override
    public void publishTemplateRevision(String targetId, long revision, String sourceId) {
        try {
            requireServerThread();
            RuntimeLevel source = requireRuntime(sourceId);
            saveWorld(sourceId);
            templates.publish(targetId, revision,
                source.storage().getDimensionPath(source.key()), source.stemSourceId());
        } catch (Throwable failure) {
            if (failure instanceof RuntimeException runtimeFailure) throw runtimeFailure;
            if (failure instanceof Error error) throw error;
            throw new IllegalStateException(failure);
        }
    }

    @Override
    public void deleteTemplateRevision(String templateId, long revision) {
        templates.delete(templateId, revision);
        matchTemplates.delete(templateId, revision);
    }

    @Override public boolean hasMatchTemplate(String id, long revision) { return matchTemplates.exists(id, revision); }
    @Override public CompletableFuture<Void> publishMatchTemplateAsync(String id, long revision, String source) {
        return publishTemplateRevisionAsync(id, revision, source, matchTemplates);
    }

    @Override
    public CompletableFuture<Void> publishTemplateRevisionAsync(String targetId, long revision, String sourceId) {
        return publishTemplateRevisionAsync(targetId, revision, sourceId, templates);
    }
    private CompletableFuture<Void> publishTemplateRevisionAsync(String targetId, long revision, String sourceId, WorldTemplateStore destination) {
        requireServerThread();
        RuntimeLevel source = requireRuntime(sourceId);
        if (sourceSnapshots.containsKey(source.level())) throw new IllegalStateException("Runtime is already being copied: " + sourceId);
        long flushStart = System.nanoTime();
        holdSourceSnapshot(source.level());
        try {
            source.storage().saveDataTag(server.getWorldData());
            Path dimension = source.storage().getDimensionPath(source.key());
            String stemSourceId = source.stemSourceId();
            Veiled.LOGGER.info("Template {} world flushing completed in {} ms", targetId, (System.nanoTime() - flushStart) / 1_000_000.0);
            net.methanium.veiled.debug.performance.PerformanceRegistry.shared.record(
                net.methanium.veiled.debug.performance.PerformanceStage.TEMPLATE_FLUSH, System.nanoTime() - flushStart);
            return io.runTimed(net.methanium.veiled.debug.performance.PerformanceStage.TEMPLATE_COPY, () -> {
                long start = System.nanoTime();
                long timeout = java.time.Duration.ofMinutes(10).toNanos();
                destination.publish(targetId, revision, dimension, stemSourceId,
                    () -> Thread.currentThread().isInterrupted() || System.nanoTime() - start > timeout);
                Veiled.LOGGER.info("Template {} copying completed in {} ms", targetId, (System.nanoTime() - start) / 1_000_000.0);
            }).whenCompleteAsync((ignored, failure) -> releaseSourceSnapshot(source.level()), server);
        } catch (RuntimeException | Error failure) {
            releaseSourceSnapshot(source.level());
            throw failure;
        }
    }

    @Override
    public java.util.Set<Long> templateRevisions(String templateId) {
        return templates.revisions(templateId);
    }

    @Override
    public WorldState templateState(String id, long revision) {
        return templateState(id, revision, false);
    }

    @Override
    public WorldState templateState(String id, long revision, boolean allowLegacyEditor) {
        try {
            if (recoveryReady.isCompletedExceptionally() || stopping) return WorldState.FAILED;
            if (!recoveryReady.isDone()) return WorldState.UNAVAILABLE;
            if (templates.exists(id, revision) && (!allowLegacyEditor || templates.hasManifest(id, revision))
                    && !templates.validate(id, revision).valid()) return WorldState.FAILED;
            TemplateSource template = templateSource(id, revision);
            if (template == null) return WorldState.UNAVAILABLE;
            return hasStem(template.stemSourceId()) ? WorldState.AVAILABLE : WorldState.UNAVAILABLE;
        } catch (RuntimeException exception) {
            Veiled.LOGGER.error("Failed to inspect template {}@{}", id, revision, exception);
            return WorldState.FAILED;
        }
    }

    private RuntimeLevel requireRuntime(String id) {
        RuntimeLevel runtime = active.get(id);
        if (runtime == null) throw new IllegalStateException("No runtime dimension lease: " + id);
        return runtime;
    }

    private TemplateSource templateSource(String id, long revision) {
        return templateSource(templates, id, revision);
    }
    private TemplateSource templateSource(WorldTemplateStore store, String id, long revision) {
        if (!store.exists(id, revision)) return null;
        var descriptor = store.require(id, revision);
        return new TemplateSource(descriptor.dimension(), descriptor.stemSourceId());
    }

    private String stemSourceId(WorldSource source) {
        return switch (source) {
            case WorldSource.Template template -> sourceTemplates(template).require(template.templateId(), template.revision()).stemSourceId();
            case WorldSource.ExistingLevel existing -> existing.levelId();
            case WorldSource.Directory directory -> directory.stemSourceId();
            case WorldSource.Generated generated -> generated.stemSourceId();
        };
    }

    private Path validateWorldDirectory(Path requested) throws IOException {
        Path serverFolder = FabricLoader.getInstance().getGameDir().toRealPath();
        Path world = requested.isAbsolute() ? requested.toRealPath() : serverFolder.resolve(requested).toRealPath();
        if (!world.startsWith(serverFolder)) throw net.methanium.veiled.server.VeiledOperationException.translated(
            "error.veiled.world.import_outside_server", requested);
        if (!Files.isRegularFile(world.resolve("level.dat")))
            throw net.methanium.veiled.server.VeiledOperationException.translated("error.veiled.world.import_level_missing", requested);
        if (!Files.isDirectory(world.resolve("region")))
            throw net.methanium.veiled.server.VeiledOperationException.translated("error.veiled.world.import_regions_missing", requested);
        return world;
    }

    private WorldTemplateStore sourceTemplates(WorldSource.Template source) {
        if (source.store() != null) return source.matchVariant() ? source.store().matchVariants() : source.store();
        return source.matchVariant() ? matchTemplates : templates;
    }

    private static String describe(WorldSource source) {
        return switch (source) {
            case WorldSource.Template template -> "template " + template.templateId() + "@" + template.revision();
            case WorldSource.ExistingLevel level -> "loaded level " + level.levelId();
            case WorldSource.Directory directory -> "world directory " + directory.path();
            case WorldSource.Generated generated -> "generated stem " + generated.stemSourceId();
        };
    }

    private boolean hasStem(String id) {
        try {
            ResourceKey<LevelStem> key = ResourceKey.create(Registries.LEVEL_STEM, Identifier.parse(id));
            return server.registryAccess().lookupOrThrow(Registries.LEVEL_STEM).getValue(key) != null;
        } catch (RuntimeException exception) {
            return false;
        }
    }

    private void requireServerThread() {
        if (!server.isSameThread()) throw new IllegalStateException("World lifecycle must run on the server thread");
    }

    private void scheduleDirectoryDeletion(Path root, Throwable originalFailure) {
        io.run(() -> FileTreeOps.deleteTree(root)).exceptionally(failure -> {
            originalFailure.addSuppressed(failure);
            Veiled.LOGGER.warn("Could not clean failed runtime directory {}", root, failure);
            return null;
        });
    }

    private static ResourceKey<Level> levelKey(String id) {
        return ResourceKey.create(Registries.DIMENSION, Identifier.parse(id));
    }

}
