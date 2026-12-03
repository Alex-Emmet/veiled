package net.methanium.veiled.infrastructure.world.runtime;

import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
import java.util.function.Function;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.debug.performance.PerformanceTimer;
import net.methanium.veiled.infrastructure.world.WorldWorkBudget;
import net.methanium.veiled.infrastructure.world.preparation.PreparationLimits;
import net.methanium.veiled.mixin.persistence.MinecraftServerWorldAccess;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.storage.LevelStorageSource;

final class RuntimeLevelRegistry {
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
    static final class RuntimeLevel {
        private final ServerLevel level;
        private final LevelStorageSource.LevelStorageAccess storage;
        private final ResourceKey<Level> key;
        private final Path root;
        private final String stemSourceId;
        private RuntimeReleaseState releaseState = RuntimeReleaseState.ATTACHED;
        private RuntimeFlushPreparation closePreparation;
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

    private enum RuntimeReleaseState { ATTACHED, UNREGISTERED, LEVEL_CLOSED }

    private static final class ReleasingRuntime {
        final long generation;
        final java.lang.ref.WeakReference<ServerLevel> previousLevel;
        final RuntimeStorageRelease storage;
        final CompletableFuture<Void> settled = new CompletableFuture<>();
        RuntimeException failure;
        long retryAt;
        int failures;
        WorldIoExecutor.Submission<RuntimeStorageRelease.Quarantine> cleanup;

        ReleasingRuntime(long generation, ServerLevel previousLevel, RuntimeStorageRelease storage) {
            this.generation = generation;
            this.previousLevel = new java.lang.ref.WeakReference<>(previousLevel);
            this.storage = storage;
        }
    }

    private final MinecraftServer server;
    private final ServerLevelLifecycle lifecycle;
    private final Path runtimeRoot;
    private final WorldIoExecutor io;
    private final RuntimeTrashDisposal trash;
    private final Map<String, RuntimeLevel> active = new java.util.HashMap<>();
    private final LinkedHashMap<String, ReleasingRuntime> releasing = new LinkedHashMap<>();
    private final java.util.SequencedSet<String> abandonedStorage = new java.util.LinkedHashSet<>();
    private long releaseGeneration;
    private final Map<ServerLevel, SourceSnapshot> sourceSnapshots = new java.util.IdentityHashMap<>();
    private final java.util.SequencedMap<ServerLevel, RuntimeFlushPreparation> snapshotPreparation = new LinkedHashMap<>();

    private static final class SourceSnapshot {
        private final boolean noSave;
        private int readers = 1;
        private SourceSnapshot(boolean noSave) { this.noSave = noSave; }
    }

    RuntimeLevelRegistry(MinecraftServer server, ServerLevelLifecycle lifecycle, Path runtimeRoot,
            WorldIoExecutor io, RuntimeTrashDisposal trash) {
        this.server = server;
        this.lifecycle = lifecycle;
        this.runtimeRoot = runtimeRoot;
        this.io = io;
        this.trash = trash;
    }

    Path runtimeDirectory(String id) {
        Path expected = runtimeRoot.resolve(id).toAbsolutePath().normalize();
        if (!runtimeRoot.toAbsolutePath().normalize().equals(expected.getParent())
                || !expected.getFileName().toString().equals(id)) {
            throw new IllegalStateException("Invalid runtime directory: " + id);
        }
        return runtimeRoot.resolve(id);
    }

    boolean contains(String id) { return active.containsKey(id) || releasing.containsKey(id); }
    boolean contains(String id, ServerLevel level) {
        var runtime = active.get(id);
        if (runtime != null) return runtime.level() == level;
        var release = releasing.get(id);
        return release != null && release.previousLevel.get() == level;
    }
    boolean hasSourceSnapshot(ServerLevel level) {
        return sourceSnapshots.containsKey(level) || snapshotPreparation.containsKey(level);
    }

    boolean hasSourceSnapshots() { return !sourceSnapshots.isEmpty() || !snapshotPreparation.isEmpty(); }

    ServerLevel attachRuntime(String targetId, LevelStorageSource.LevelStorageAccess storage,
            ResourceKey<Level> targetKey, LevelStem stem, Path root, String stemSourceId,
            Consumer<CompletableFuture<Void>> cleanupReceipts, Function<ServerLevel, CompletableFuture<Void>> retireAttached) {
        requireDisposableStorage(storage);
        if (contains(targetId)) throw new IllegalStateException("Runtime is already registered or releasing: " + targetId);
        ServerLevel attached = null;
        RuntimeLevel owned = null;
        try {
            if (!targetKey.identifier().equals(RuntimeDimensionIds.create(targetId))
                    || !runtimeDirectory(targetId).toAbsolutePath().normalize().equals(root.toAbsolutePath().normalize())
                    || Files.isSymbolicLink(root))
                throw new IllegalArgumentException("Dynamic level must use its dedicated runtime directory");
            try (var ignored = net.methanium.veiled.debug.performance.PerformanceTimer.start(
                    net.methanium.veiled.debug.performance.PerformanceStage.DIMENSION_ATTACH)) {
                ServerLevel level = lifecycle.attach(storage, targetKey, stem);
                if (!targetKey.equals(level.dimension()) || level == server.overworld())
                    throw new IllegalStateException("Lifecycle returned a foreign level");
                attached = level;
                owned = new RuntimeLevel(level, storage, targetKey, root, stemSourceId);
                if (active.putIfAbsent(targetId, owned) != null)
                    throw new IllegalStateException("Runtime is already registered: " + targetId);
                lifecycle.notifyLoaded(level);
            }
            storage.saveDataTag(server.getWorldData());
            return attached;
        } catch (Throwable failure) {
            if (owned != null && active.get(targetId) == owned) {
                cleanupReceipts.accept(retireAttached.apply(attached));
            } else if (attached != null) {
                var failedLevel = attached;
                boolean unregistered = rollbackLevel(() -> lifecycle.unregister(targetKey, failedLevel), failure, cleanupReceipts);
                boolean closed = rollbackLevel(() -> lifecycle.close(failedLevel), failure, cleanupReceipts);
                if (unregistered && closed) cleanupReceipts.accept(retireFailedStorage(targetId, storage, root));
            } else {
                cleanupReceipts.accept(retireFailedStorage(targetId, storage, root));
            }
            if (failure instanceof RuntimeException runtimeFailure) throw runtimeFailure;
            if (failure instanceof Error error) throw error;
            throw new IllegalStateException(failure);
        }
    }

    private static boolean rollbackLevel(Runnable rollback, Throwable failure, Consumer<CompletableFuture<Void>> cleanupReceipts) {
        try {
            rollback.run();
            return true;
        } catch (Throwable cleanup) {
            cleanupReceipts.accept(CompletableFuture.failedFuture(cleanup));
            if (cleanup != failure) failure.addSuppressed(cleanup);
            return false;
        }
    }

    RuntimeFlushPreparation beginSourceSnapshot(RuntimeLevel source,
            net.methanium.veiled.infrastructure.world.storage.IoCancellation cancellation) {
        var level = source.level();
        if (hasSourceSnapshot(level) || source.closePreparation != null)
            throw new IllegalStateException("Another storage operation owns " + level.dimension().identifier());

        var preparation = new RuntimeFlushPreparation(level, RuntimeFlushPreparation.Purpose.SOURCE_SNAPSHOT,
            () -> flushWorld(source, PerformanceStage.RUNTIME_SNAPSHOT_SAVE), cancellation);
        snapshotPreparation.put(level, preparation);
        return preparation;
    }

    void releaseSourceSnapshot(RuntimeFlushPreparation preparation) {
        preparation.release();
        snapshotPreparation.remove(preparation.level(), preparation);
    }

    void cancelPendingSnapshots() {
        for (var preparation : java.util.List.copyOf(snapshotPreparation.values())) preparation.cancel();
    }

    void advanceSourceSnapshots(WorldWorkBudget budget) {
        int allowance = snapshotPreparation.size();
        while (allowance-- > 0 && !snapshotPreparation.isEmpty() && budget.tryProbe()) {
            var entry = snapshotPreparation.firstEntry();
            var preparation = entry.getValue();
            snapshotPreparation.putLast(entry.getKey(), preparation);
            if (!preparation.isPreparing()) continue;

            preparation.advance(budget);
        }
    }

    private void flushWorld(RuntimeLevel runtime, PerformanceStage stage) {
        try (var ignored = PerformanceTimer.start(stage)) {
            runtime.level().save(null, true, false);
            runtime.storage().saveDataTag(server.getWorldData());
        }
    }

    void holdSourceSnapshot(ServerLevel level) {
        if (snapshotPreparation.containsKey(level)) throw new IllegalStateException("Runtime copy already owns the source");
        if (server.getLevel(level.dimension()) != level) throw new IllegalStateException("Source level is detached");
        SourceSnapshot existing = sourceSnapshots.get(level);
        if (existing != null) {
            existing.readers++;
            return;
        }
        net.methanium.veiled.map.runtime.EditorWorldMutationTracker.protect(level);
        try (var ignored = PerformanceTimer.start(PerformanceStage.RUNTIME_SNAPSHOT_SAVE)) {
            level.save(null, true, false);
        } catch (RuntimeException | Error failure) {
            net.methanium.veiled.map.runtime.EditorWorldMutationTracker.unprotect(level);
            throw failure;
        }
        sourceSnapshots.put(level, new SourceSnapshot(level.noSave));
        // Keep the flushed source stable while workers read its region files.
        level.noSave = true;
    }

    void releaseSourceSnapshot(ServerLevel level) {
        SourceSnapshot snapshot = sourceSnapshots.get(level);
        if (--snapshot.readers == 0) {
            level.noSave = snapshot.noSave;
            sourceSnapshots.remove(level);
            net.methanium.veiled.map.runtime.EditorWorldMutationTracker.unprotect(level);
        }
    }

    void saveWorld(String id) {
        RuntimeServerThread.require(server);
        RuntimeLevel runtime = requireRuntime(id);
        if (hasSourceSnapshot(runtime.level()) || runtime.closePreparation != null)
            throw new IllegalStateException("Another storage operation owns " + id);
        flushWorld(runtime, PerformanceStage.RUNTIME_EXPLICIT_SAVE);
    }

    void deleteWorld(String id) {
        while (!advanceDeleteWorld(id)) {
            var detached = releasing.get(id);
            if (detached != null && detached.cleanup != null) detached.cleanup.workerFinished().join();
        }
    }

    DynamicDimensionBackend.RetirementStage retirementStage(String id) {
        var runtime = active.get(id);
        if (runtime == null) return DynamicDimensionBackend.RetirementStage.STORAGE;
        if (hasSourceSnapshot(runtime.level())) return DynamicDimensionBackend.RetirementStage.SOURCE_SNAPSHOT;
        return switch (runtime.releaseState) {
            case ATTACHED -> runtime.closePreparation == null || !runtime.closePreparation.isReady()
                ? DynamicDimensionBackend.RetirementStage.PREPARING_FLUSH : DynamicDimensionBackend.RetirementStage.ATTACHED;
            case UNREGISTERED -> DynamicDimensionBackend.RetirementStage.UNREGISTERED;
            case LEVEL_CLOSED -> DynamicDimensionBackend.RetirementStage.STORAGE;
        };
    }

    boolean advanceDeleteWorld(String id) {
        return advanceDeleteWorld(id, WorldWorkBudget.forPreparation(PreparationLimits.DEFAULT));
    }

    boolean advanceDeleteWorld(String id, WorldWorkBudget budget) {
        RuntimeServerThread.require(server);
        var detached = releasing.get(id);
        if (detached != null) return advanceStorageRelease(id, detached, budget);
        RuntimeLevel runtime = active.get(id);
        if (runtime == null) return true;
        try (var ignored = net.methanium.veiled.debug.performance.PerformanceTimer.start(
                net.methanium.veiled.debug.performance.PerformanceStage.RUNTIME_RELEASE)) {
            return advanceReleaseRuntime(id, runtime, budget);
        } catch (IOException failure) {
            throw new java.io.UncheckedIOException("Runtime release failed for " + id, failure);
        }
    }

    private boolean advanceReleaseRuntime(String id, RuntimeLevel runtime, WorldWorkBudget budget) throws IOException {
        if (hasSourceSnapshot(runtime.level())) throw new IllegalStateException("Runtime is being copied: " + id);
        if (!runtime.level().players().isEmpty()) {
            String occupants = runtime.level().players().stream()
                .map(player -> player.getGameProfile().name() + "/" + player.getUUID())
                .collect(java.util.stream.Collectors.joining(", "));
            throw new IllegalStateException("Cannot unload runtime " + id + " while occupied by [" + occupants + "]");
        }
        if (runtime.releaseState == RuntimeReleaseState.ATTACHED) {
            if (runtime.closePreparation == null)
                runtime.closePreparation = new RuntimeFlushPreparation(runtime.level(), RuntimeFlushPreparation.Purpose.RETIREMENT, () -> {});
            runtime.closePreparation.advance(budget);
            if (!runtime.closePreparation.isReady()) {
                if (!runtime.closePreparation.isPreparing()) {
                    var failed = runtime.closePreparation;
                    try {
                        failed.ready().join();
                    } catch (CompletionException | CancellationException failure) {
                        if (failed.canRetry()) {
                            runtime.closePreparation = null;
                            throw new DynamicDimensionBackend.RetryableRetirementFailure(
                                "Runtime changed during flush preparation for " + id, failure);
                        }
                        throw new IllegalStateException("Runtime flush failed and still owns " + id, failure);
                    }
                }
                return false;
            }
            if (!budget.tryAction()) return false;
            lifecycle.unregister(runtime.key(), runtime.level());
            runtime.releaseState = RuntimeReleaseState.UNREGISTERED;
            return false;
        }
        if (runtime.releaseState == RuntimeReleaseState.UNREGISTERED) {
            if (!budget.tryAction()) return false;
            try (var ignored = net.methanium.veiled.debug.performance.PerformanceTimer.start(
                    net.methanium.veiled.debug.performance.PerformanceStage.RUNTIME_LEVEL_CLOSE)) {
                lifecycle.close(runtime.level());
            }
            runtime.releaseState = RuntimeReleaseState.LEVEL_CLOSED;
            return false;
        }
        if (runtime.closePreparation != null) {
            runtime.closePreparation.requireChunkWritesSucceeded();
            runtime.closePreparation.release();
            runtime.closePreparation = null;
        }
        Path expected = runtimeDirectory(id).toAbsolutePath().normalize();
        if (!runtime.root().toAbsolutePath().normalize().equals(expected)) {
            throw new IllegalStateException("Invalid runtime directory: " + runtime.root());
        }
        // Level close flushes chunk and entity storage. LevelStorageAccess.close only releases its directory lock.
        var detached = new ReleasingRuntime(++releaseGeneration, runtime.level(),
            trash.prepareRelease(expected, runtime.storage()::close));
        releasing.put(id, detached);
        if (!active.remove(id, runtime)) throw new IllegalStateException("Runtime registry changed while releasing " + id);
        if (TRACK_RELEASED_LEVELS) {
            reapReleasedLevels();
            releasedLevels.put(id, new ReleasedLevelReference(id, server.getTickCount(),
                runtime.level(), releasedLevelQueue));
        }
        return advanceStorageRelease(id, detached, budget);
    }

    private boolean advanceStorageRelease(String id, ReleasingRuntime detached, WorldWorkBudget budget) {
        if (detached.failure != null) {
            if (!(detached.failure instanceof DynamicDimensionBackend.RetryableRetirementFailure)) throw detached.failure;
            if (System.nanoTime() - detached.retryAt < 0) return false;
        }
        try {
            return advanceStorageAttempt(id, detached, budget);
        } catch (RuntimeException failure) {
            detached.failure = failure;
            detached.retryAt = System.nanoTime() + java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(
                50 * net.methanium.veiled.server.runtime.RetryPolicy.ancillaryDelay(detached.failures++));
            throw failure;
        }
    }

    private boolean advanceStorageAttempt(String id, ReleasingRuntime detached, WorldWorkBudget budget) {
        if (detached.cleanup == null) {
            if (!budget.tryAction()) return false;
            var work = detached.storage.submit(io);
            if (!work.admitted()) {
                var cause = work.completion().exceptionNow();
                if (cause instanceof java.util.concurrent.RejectedExecutionException) {
                    throw new DynamicDimensionBackend.RetryableRetirementFailure("Runtime storage worker rejected " + id, cause);
                }
                throw new IllegalStateException("Runtime storage close is unresolved for " + id, cause);
            }
            detached.cleanup = work;
            return false;
        }
        if (!detached.cleanup.workerFinished().isDone()) return false;
        RuntimeStorageRelease.Quarantine quarantine;
        try {
            quarantine = detached.cleanup.completion().join();
        } catch (java.util.concurrent.CompletionException | java.util.concurrent.CancellationException failure) {
            detached.cleanup = null;
            var cause = failure.getCause() == null ? failure : failure.getCause();
            if (cause instanceof RuntimeStorageRelease.QuarantineFailure) {
                throw new DynamicDimensionBackend.RetryableRetirementFailure("Runtime quarantine failed for " + id, cause);
            }
            throw new IllegalStateException("Runtime storage cleanup failed for " + id
                + " at release generation " + detached.generation, cause);
        }
        trash.retain(quarantine);
        if (!releasing.remove(id, detached)) throw new IllegalStateException("Runtime release identity changed for " + id);
        abandonedStorage.remove(id);
        detached.settled.complete(null);
        return true;
    }

    private void reapReleasedLevels() {
        ReleasedLevelReference reference;
        while ((reference = (ReleasedLevelReference) releasedLevelQueue.poll()) != null) {
            releasedLevels.remove(reference.runtimeId, reference);
        }
    }

    DynamicWorldDiagnostics diagnostics(int preparing, String state) {
        if (TRACK_RELEASED_LEVELS) reapReleasedLevels();
        int registered = 0;
        for (ServerLevel level : server.getAllLevels()) {
            if (RuntimeDimensionIds.isRuntime(level)) registered++;
        }
        var runtimes = new java.util.ArrayList<>(active.entrySet().stream().map(entry -> {
            RuntimeLevel runtime = entry.getValue();
            var flush = runtime.closePreparation == null ? snapshotPreparation.get(runtime.level()) : runtime.closePreparation;
            return new DynamicWorldDiagnostics.RuntimeDiagnostic(entry.getKey(), runtime.releaseState.name(),
                runtime.level().players().size(), runtime.level().getChunkSource().getLoadedChunksCount(),
                runtime.level().getChunkSource().hasActiveTickets(), flush == null ? null : flush.stage().name());
        }).toList());
        releasing.keySet().forEach(id -> runtimes.add(new DynamicWorldDiagnostics.RuntimeDiagnostic(
            id, "STORAGE_RELEASE", 0, 0, false, null)));
        return new DynamicWorldDiagnostics(active.size() + releasing.size(), preparing, sourceSnapshots.size() + snapshotPreparation.size(), registered,
            TRACK_RELEASED_LEVELS ? releasedLevels.size() : 0, runtimes, state);
    }

    RuntimeLevel requireRuntime(String id) {
        RuntimeLevel runtime = active.get(id);
        if (runtime == null || runtime.releaseState != RuntimeReleaseState.ATTACHED)
            throw new IllegalStateException("No attached runtime dimension lease: " + id);
        return runtime;
    }

    CompletableFuture<Void> retireFailedStorage(String id, LevelStorageSource.LevelStorageAccess storage, Path root) {
        requireDisposableStorage(storage);
        Path expected = runtimeDirectory(id).toAbsolutePath().normalize();
        if (!expected.equals(root.toAbsolutePath().normalize()) || active.containsKey(id))
            throw new IllegalStateException("Failed clone does not own runtime storage: " + id);

        var detached = new ReleasingRuntime(++releaseGeneration, null,
            trash.prepareRelease(expected, storage == null ? () -> {} : storage::close));
        if (releasing.putIfAbsent(id, detached) != null)
            throw new IllegalStateException("Runtime storage cleanup is already owned: " + id);
        abandonedStorage.add(id);
        return detached.settled.copy();
    }

    private void requireDisposableStorage(LevelStorageSource.LevelStorageAccess storage) {
        RuntimeServerThread.require(server);
        if (storage == ((MinecraftServerWorldAccess) server).veiled$storageAccess())
            throw new IllegalArgumentException("Primary storage belongs to server lifecycle");
    }

    boolean retryAbandonedStorage(WorldWorkBudget budget) {
        int allowance = Math.min(8, abandonedStorage.size());
        for (int i = 0; i < allowance && budget.tryProbe(); i++) {
            String id = abandonedStorage.removeFirst();
            var detached = releasing.get(id);
            if (detached == null) continue;
            int failures = detached.failures;
            try {
                if (advanceStorageRelease(id, detached, budget)) continue;
            } catch (RuntimeException failure) {
                if (failures != detached.failures && net.methanium.veiled.server.runtime.RetryPolicy.shouldLog(
                        detached.failures, 0, 0)) {
                    Veiled.LOGGER.warn("Abandoned runtime {} storage cleanup failed", id, failure);
                }
            }
            abandonedStorage.addLast(id);
        }
        return abandonedStorage.isEmpty();
    }

    boolean finishStorageReleases(WorldWorkBudget budget) {
        abandonedStorage.addAll(releasing.keySet());
        return retryAbandonedStorage(budget);
    }
}
