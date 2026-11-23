package net.methanium.veiled.infrastructure.world.runtime;

import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import net.methanium.veiled.Veiled;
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

    private final MinecraftServer server;
    private final ServerLevelLifecycle lifecycle;
    private final Path runtimeRoot;
    private final Path trashRoot;
    private final WorldIoExecutor io;
    private final Map<String, RuntimeLevel> active = new java.util.HashMap<>();
    private final Map<ServerLevel, SourceSnapshot> sourceSnapshots = new java.util.IdentityHashMap<>();

    private static final class SourceSnapshot {
        private final boolean noSave;
        private int readers = 1;
        private SourceSnapshot(boolean noSave) { this.noSave = noSave; }
    }

    RuntimeLevelRegistry(MinecraftServer server, ServerLevelLifecycle lifecycle, Path runtimeRoot,
            Path trashRoot, WorldIoExecutor io) {
        this.server = server;
        this.lifecycle = lifecycle;
        this.runtimeRoot = runtimeRoot;
        this.trashRoot = trashRoot;
        this.io = io;
    }

    Path runtimeDirectory(String id) {
        Path expected = runtimeRoot.resolve(id).toAbsolutePath().normalize();
        if (!runtimeRoot.toAbsolutePath().normalize().equals(expected.getParent())
                || !expected.getFileName().toString().equals(id)) {
            throw new IllegalStateException("Invalid runtime directory: " + id);
        }
        return runtimeRoot.resolve(id);
    }

    boolean contains(String id) { return active.containsKey(id); }
    boolean contains(String id, ServerLevel level) {
        var runtime = active.get(id);
        return runtime != null && runtime.level() == level;
    }
    boolean hasSourceSnapshot(ServerLevel level) { return sourceSnapshots.containsKey(level); }
    boolean hasSourceSnapshots() { return !sourceSnapshots.isEmpty(); }

    ServerLevel attachRuntime(String targetId, LevelStorageSource.LevelStorageAccess storage,
            ResourceKey<Level> targetKey, LevelStem stem, Path root, String stemSourceId) {
        RuntimeServerThread.require(server);
        if (storage == ((MinecraftServerWorldAccess) server).veiled$storageAccess())
            throw new IllegalArgumentException("Primary storage belongs to server lifecycle");
        ServerLevel attached = null;
        RuntimeLevel owned = null;
        try {
            if (!targetKey.identifier().equals(RuntimeDimensionIds.create(targetId))
                    || !runtimeDirectory(targetId).toAbsolutePath().normalize().equals(root.toAbsolutePath().normalize())
                    || Files.isSymbolicLink(root))
                throw new IllegalArgumentException("Dynamic level must use its dedicated runtime directory");
            ServerLevel level;
            try (var ignored = net.methanium.veiled.debug.performance.PerformanceTimer.start(
                    net.methanium.veiled.debug.performance.PerformanceStage.DIMENSION_ATTACH)) {
                level = lifecycle.attach(storage, targetKey, stem);
            }
            if (!targetKey.equals(level.dimension()) || level == server.overworld())
                throw new IllegalStateException("Lifecycle returned a foreign level");
            attached = level;
            owned = new RuntimeLevel(level, storage, targetKey, root, stemSourceId);
            if (active.putIfAbsent(targetId, owned) != null)
                throw new IllegalStateException("Runtime is already registered: " + targetId);
            storage.saveDataTag(server.getWorldData());
            return level;
        } catch (Throwable failure) {
            if (owned != null) active.remove(targetId, owned);
            if (attached != null) {
                try { lifecycle.unregister(targetKey, attached); }
                catch (Throwable cleanup) { failure.addSuppressed(cleanup); }
                try { lifecycle.close(attached); }
                catch (Throwable cleanup) { failure.addSuppressed(cleanup); }
            }
            closeFailedStorage(storage, root, failure);
            if (failure instanceof RuntimeException runtimeFailure) throw runtimeFailure;
            if (failure instanceof Error error) throw error;
            throw new IllegalStateException(failure);
        }
    }

    void holdSourceSnapshot(ServerLevel level) {
        SourceSnapshot existing = sourceSnapshots.get(level);
        if (existing != null) {
            existing.readers++;
            return;
        }
        net.methanium.veiled.map.runtime.EditorWorldMutationTracker.protect(level);
        try { level.save(null, true, false); }
        catch (RuntimeException | Error failure) {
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
        try {
            RuntimeServerThread.require(server);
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

    void deleteWorld(String id) {
        while (!advanceDeleteWorld(id)) { }
    }

    boolean advanceDeleteWorld(String id) {
        RuntimeLevel runtime = active.get(id);
        if (runtime == null) return true;
        try (var ignored = net.methanium.veiled.debug.performance.PerformanceTimer.start(
                net.methanium.veiled.debug.performance.PerformanceStage.RUNTIME_RELEASE)) {
            RuntimeServerThread.require(server);
            return advanceReleaseRuntime(id, runtime);
        } catch (Throwable failure) {
            Veiled.LOGGER.error("Failed to release Veiled runtime {} while in state {}", id, runtime.releaseState, failure);
            if (failure instanceof RuntimeException runtimeFailure) throw runtimeFailure;
            if (failure instanceof Error error) throw error;
            throw new IllegalStateException(failure);
        }
    }

    private boolean advanceReleaseRuntime(String id, RuntimeLevel runtime) throws IOException {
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
            return false;
        }
        if (runtime.releaseState == RuntimeReleaseState.UNREGISTERED) {
            try (var ignored = net.methanium.veiled.debug.performance.PerformanceTimer.start(
                    net.methanium.veiled.debug.performance.PerformanceStage.RUNTIME_LEVEL_CLOSE)) {
                lifecycle.close(runtime.level());
            }
            runtime.releaseState = RuntimeReleaseState.LEVEL_CLOSED;
            return false;
        }
        if (runtime.releaseState == RuntimeReleaseState.LEVEL_CLOSED) {
            try (var ignored = net.methanium.veiled.debug.performance.PerformanceTimer.start(
                    net.methanium.veiled.debug.performance.PerformanceStage.STORAGE_CLOSE)) {
                runtime.storage().close();
            }
            runtime.releaseState = RuntimeReleaseState.STORAGE_CLOSED;
            return false;
        }
        Path expected = runtimeDirectory(id).toAbsolutePath().normalize();
        if (!runtime.root().toAbsolutePath().normalize().equals(expected)) {
            throw new IllegalStateException("Invalid runtime directory: " + runtime.root());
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
        var runtimes = active.entrySet().stream().map(entry -> {
            RuntimeLevel runtime = entry.getValue();
            return new DynamicWorldDiagnostics.RuntimeDiagnostic(entry.getKey(), runtime.releaseState.name(),
                runtime.level().players().size(), runtime.level().getChunkSource().getLoadedChunksCount(),
                runtime.level().getChunkSource().hasActiveTickets());
        }).toList();
        return new DynamicWorldDiagnostics(active.size(), preparing, sourceSnapshots.size(), registered,
            TRACK_RELEASED_LEVELS ? releasedLevels.size() : 0, runtimes, state);
    }

    RuntimeLevel requireRuntime(String id) {
        RuntimeLevel runtime = active.get(id);
        if (runtime == null) throw new IllegalStateException("No runtime dimension lease: " + id);
        return runtime;
    }

    void closeFailedStorage(LevelStorageSource.LevelStorageAccess storage, Path root, Throwable failure) {
        if (storage == ((MinecraftServerWorldAccess) server).veiled$storageAccess()) return;
        try { storage.safeClose(); }
        catch (Throwable cleanup) { failure.addSuppressed(cleanup); }
        if (runtimeRoot.toAbsolutePath().normalize().equals(root.toAbsolutePath().normalize().getParent())) {
            scheduleDirectoryDeletion(root, failure);
        }
    }

    private void scheduleDirectoryDeletion(Path root, Throwable originalFailure) {
        io.run(() -> FileTreeOps.deleteTree(root)).exceptionally(failure -> {
            originalFailure.addSuppressed(failure);
            Veiled.LOGGER.warn("Could not clean failed runtime directory {}", root, failure);
            return null;
        });
    }
}
