package net.methanium.veiled.map.runtime;

import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.map.authoring.EditorDetachReason;
import net.methanium.veiled.map.authoring.MapAdministrationService;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.navigation.storage.PathPreviewStore;
import net.methanium.veiled.server.diagnostic.FailureCauses;
import net.methanium.veiled.server.lifecycle.ShutdownDeadline;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.methanium.veiled.server.runtime.VeiledOperationException;
import net.methanium.veiled.infrastructure.world.api.EditorWorlds;

import net.minecraft.world.level.GameType;
import net.methanium.veiled.mixin.persistence.PlayerListDataAccess;

final class EditorRuntimeCleanup {
    private final MinecraftServer server;
    private final Executor serverTasks;
    private final MapAdministrationService maps;
    private final EditorWorlds worlds;
    private final EditorRuntimeRegistry runtimes;
    private final Map<String, RuntimeMap> deferredCleanup = new HashMap<>();
    private java.util.function.Predicate<RuntimeMap> releaseBlocked;
    private final ArrayDeque<PathPreviewStore> retiredPreviews = new ArrayDeque<>();
    private CompletableFuture<Void> previewCleanup;

    EditorRuntimeCleanup(MinecraftServer server, MapAdministrationService maps, EditorWorlds worlds, EditorRuntimeRegistry runtimes, Executor serverTasks) {
        this.server = server;
        this.serverTasks = serverTasks;
        this.maps = maps;
        this.worlds = worlds;
        this.runtimes = runtimes;
    }

    void setReleaseBlocked(java.util.function.Predicate<RuntimeMap> releaseBlocked) { this.releaseBlocked = releaseBlocked; }
    void reattached(RuntimeMap runtime) { deferredCleanup.remove(runtime.runtimeId(), runtime); }
    int deferredCount() { return deferredCleanup.size(); }
    void defer(RuntimeMap runtime) { deferredCleanup.put(runtime.runtimeId(), runtime); }
    private boolean releaseBlocked(RuntimeMap runtime) { return releaseBlocked.test(runtime); }

    void retirePathPreview(PathPreviewStore preview) {
        retiredPreviews.add(preview);
    }

    void advancePathPreviewRetirements() {
        if (previewCleanup != null && !previewCleanup.isDone()) return;
        var retired = retiredPreviews.peek();
        if (retired == null) return;

        previewCleanup = worlds.<Void>submitArtifact(PerformanceStage.DEFERRED_CLEANUP, () -> {
            retired.close();
            return null;
        }).whenCompleteAsync((ignored, failure) -> {
            if (failure != null && FailureCauses.unwrap(failure) instanceof RejectedExecutionException) return;
            retiredPreviews.remove();
            if (failure != null) Veiled.LOGGER.warn("Could not remove retired editor path preview", failure);
        }, serverTasks);
    }

    boolean drainPathPreviewRetirements(ShutdownDeadline deadline) {
        return deadline.await(server, () -> {
            advancePathPreviewRetirements();
            return retiredPreviews.isEmpty();
        });
    }

    void cancel(ServerPlayer editor) {
        RuntimeMap runtime = runtimes.get(editor.getUUID());
        RuntimeException cleanupFailure = null;
        try {
            if (runtime != null) {
                try {
                    evacuateEditor(editor);
                } catch (RuntimeException failure) {
                    deferRuntimeWithoutRelease(runtime, editor.getUUID(), "Cancelled map edit", failure);
                    cleanupFailure = VeiledOperationException.translated(
                        "error.veiled.map.cleanup_cancelled_queued");
                    cleanupFailure.addSuppressed(failure);
                }

                if (cleanupFailure == null && !releaseOrDefer(runtime, editor.getUUID(), "Cancelled map edit")) {
                    cleanupFailure = VeiledOperationException.translated(
                        "error.veiled.map.runtime_queued_for_cleanup");
                }
            }
        } finally {
            maps.cancel(editor);
        }
        if (cleanupFailure != null) throw cleanupFailure;
    }

    void deferDisconnected(UUID editorId) {
        RuntimeMap runtime = runtimes.get(editorId);
        if (runtime == null) return;
        maps.detach(editorId, EditorDetachReason.DISCONNECTED);
        runtimes.remove(editorId, runtime);
        if (runtimes.snapshot().containsValue(runtime)) return;
        RuntimeMap existing = deferredCleanup.putIfAbsent(runtime.runtimeId(), runtime);
        if (existing != null && existing != runtime) {
            throw new IllegalStateException("Editor runtime cleanup collision: " + runtime.runtimeId());
        }
    }

    private boolean releaseDeferredIfEmpty(RuntimeMap runtime) {
        if (runtimes.snapshot().containsValue(runtime) || releaseBlocked(runtime)) return false;
        if (!runtime.level().players().isEmpty()) return false;
        try {
            if (!advanceRuntimeRelease(runtime, false)) return false;
            deferredCleanup.remove(runtime.runtimeId(), runtime);
            return true;
        } catch (RuntimeException failure) {
            net.methanium.veiled.Veiled.LOGGER.error(
                "Could not release deferred editor runtime {}", runtime.runtimeId(), failure);
            return false;
        }
    }

    public int releaseEmptyDeferredCleanup() {
        int released = 0;
        for (RuntimeMap runtime : java.util.List.copyOf(deferredCleanup.values())) {
            if (releaseDeferredIfEmpty(runtime)) released++;
        }
        return released;
    }

    public boolean hasDeferredCleanup() {
        return !deferredCleanup.isEmpty();
    }

    public int retryDeferredCleanup() {
        return retryDeferredCleanup(false);
    }

    private int retryDeferredCleanup(boolean shuttingDown) {
        int released = 0;
        RuntimeException failure = null;
        for (RuntimeMap runtime : java.util.List.copyOf(deferredCleanup.values())) {
            if (runtimes.snapshot().containsValue(runtime) || releaseBlocked(runtime)) continue;
            try {
                evacuateRuntime(runtime);
                if (!advanceRuntimeRelease(runtime, shuttingDown)) continue;
                deferredCleanup.remove(runtime.runtimeId(), runtime);
                released++;
            } catch (RuntimeException exception) {
                if (failure == null) failure = exception;
                else failure.addSuppressed(exception);
            }
        }
        if (failure != null) throw failure;
        return released;
    }

    boolean shutdown(net.methanium.veiled.server.lifecycle.ShutdownDeadline deadline) {
        RuntimeException failure = null;
        for (RuntimeMap runtime : java.util.Set.copyOf(runtimes.snapshot().values())) {
            try {
                evacuateRuntime(runtime);
                for (var entry : runtimes.snapshot().entrySet()) {
                    if (entry.getValue() != runtime) continue;
                    runtimes.remove(entry.getKey(), runtime);
                    maps.detach(entry.getKey(), EditorDetachReason.SHUTDOWN);
                }
                defer(runtime);
            } catch (RuntimeException exception) {
                if (failure == null) failure = exception;
                else failure.addSuppressed(exception);
            }
        }
        if (failure != null) throw failure;
        return awaitRetirement(deadline, () -> {
            retryDeferredCleanup(true);
            return !hasDeferredCleanup();
        });
    }
    private void evacuateRuntime(RuntimeMap runtime) {
        for (ServerPlayer player : java.util.List.copyOf(runtime.level().players())) {
            evacuateEditor(player);
        }
    }

    private void evacuateEditor(ServerPlayer editor) {
        editor.setGameMode(GameType.ADVENTURE);
        worlds.enterLobby(editor);
        saveLobbyPosition(editor);
    }

    boolean releaseOrDefer(
            RuntimeMap runtime,
            UUID editorId,
            String operation) {
        if (editorId != null) runtimes.remove(editorId, runtime);
        if (runtimes.snapshot().containsValue(runtime) || releaseBlocked(runtime)) return true;
        try {
            if (!advanceRuntimeRelease(runtime, false)) defer(runtime);
            return true;
        } catch (RuntimeException failure) {
            deferredCleanup.put(runtime.runtimeId(), runtime);
            net.methanium.veiled.Veiled.LOGGER.error(
                "{} could not release runtime {}. Runtime entered deferred cleanup.",
                operation, runtime.runtimeId(), failure);
            return false;
        }
    }

    private void deferRuntimeWithoutRelease(RuntimeMap runtime, UUID editorId, String operation,
            RuntimeException failure) {
        if (editorId != null) runtimes.remove(editorId, runtime);
        if (runtimes.snapshot().containsValue(runtime) || releaseBlocked(runtime)) return;
        RuntimeMap existing = deferredCleanup.putIfAbsent(runtime.runtimeId(), runtime);
        if (existing != null && existing != runtime) {
            failure.addSuppressed(new IllegalStateException(
                "Editor runtime cleanup collision: " + runtime.runtimeId()));
        }
        net.methanium.veiled.Veiled.LOGGER.error(
            "{} could not evacuate runtime {}. Runtime entered deferred cleanup.",
            operation, runtime.runtimeId(), failure);
    }

    void discard(ServerPlayer editor, RuntimeMap runtime) {
        if (editor.level() == runtime.level()) {
            evacuateEditor(editor);
        }
        releaseOrDefer(runtime, null, "Discard editor runtime");
    }

    private boolean advanceRuntimeRelease(RuntimeMap runtime, boolean shuttingDown) {
        boolean released = shuttingDown ? worlds.advanceShutdownRelease(runtime) : worlds.advanceRelease(runtime);
        if (!released) return false;
        runtimes.released(runtime);
        return true;
    }

    boolean awaitRetirement(net.methanium.veiled.server.lifecycle.ShutdownDeadline deadline,
            java.util.function.BooleanSupplier settled) {
        return deadline.await(server, () -> {
            worlds.tickRetirementDuringShutdown();
            return settled.getAsBoolean();
        });
    }

    private void saveLobbyPosition(ServerPlayer player) {
        if (player.connection != null) {
            ((PlayerListDataAccess) server.getPlayerList())
                .veiled$playerDataStorage().save(player);
        }
    }

}
