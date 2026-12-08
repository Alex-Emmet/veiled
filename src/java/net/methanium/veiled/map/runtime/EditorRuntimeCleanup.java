package net.methanium.veiled.map.runtime;

import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.map.authoring.EditorDetachReason;
import net.methanium.veiled.map.authoring.MapAdministrationService;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.navigation.storage.PathPreviewStore;
import net.methanium.veiled.server.lifecycle.DetachedStorageDrain;
import net.methanium.veiled.server.lifecycle.DrainOutcome;
import net.methanium.veiled.server.lifecycle.ShutdownDeadline;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.methanium.veiled.server.runtime.VeiledOperationException;
import net.methanium.veiled.infrastructure.world.api.EditorWorlds;

import net.minecraft.world.level.GameType;
import net.methanium.veiled.mixin.persistence.PlayerListDataAccess;

final class EditorRuntimeCleanup {
    private final MinecraftServer server;
    private final MapAdministrationService maps;
    private final EditorWorlds worlds;
    private final EditorRuntimeRegistry runtimes;
    private record DeferredRuntime(RuntimeMap runtime, Runnable retired) {}
    private final Map<String, DeferredRuntime> deferredCleanup = new HashMap<>();
    private java.util.function.Predicate<RuntimeMap> releaseBlocked;
    private final Map<PathPreviewStore, DetachedStorageDrain> retiredPreviews = new HashMap<>();
    private final PreviewDeletion deletePreview;

    @FunctionalInterface
    interface PreviewDeletion {
        void delete(PathPreviewStore preview) throws IOException;
    }

    EditorRuntimeCleanup(MinecraftServer server, MapAdministrationService maps, EditorWorlds worlds, EditorRuntimeRegistry runtimes) {
        this(server, maps, worlds, runtimes, PathPreviewStore::close);
    }

    EditorRuntimeCleanup(MinecraftServer server, MapAdministrationService maps, EditorWorlds worlds,
            EditorRuntimeRegistry runtimes, PreviewDeletion deletePreview) {
        this.server = server;
        this.maps = maps;
        this.worlds = worlds;
        this.runtimes = runtimes;
        this.deletePreview = deletePreview;
    }

    void setReleaseBlocked(java.util.function.Predicate<RuntimeMap> releaseBlocked) { this.releaseBlocked = releaseBlocked; }
    void reattached(RuntimeMap runtime) { completeDeferred(runtime); }
    int deferredCount() { return deferredCleanup.size(); }
    void defer(RuntimeMap runtime) { defer(runtime, null); }
    void defer(RuntimeMap runtime, Runnable retired) {
        deferredCleanup.compute(runtime.runtimeId(), (id, current) -> {
            if (current == null) return new DeferredRuntime(runtime, retired);
            if (current.runtime() != runtime || retired != null && current.retired() != null) {
                throw new IllegalStateException("Editor runtime cleanup collision: " + id);
            }
            return retired == null ? current : new DeferredRuntime(runtime, retired);
        });
    }

    private void completeDeferred(RuntimeMap runtime) {
        var current = deferredCleanup.get(runtime.runtimeId());
        if (current != null && current.runtime() == runtime) {
            if (current.retired() != null) current.retired().run();
            deferredCleanup.remove(runtime.runtimeId(), current);
        }
    }
    private boolean releaseBlocked(RuntimeMap runtime) { return releaseBlocked.test(runtime); }

    DetachedStorageDrain retirePathPreview(PathPreviewStore preview, CompletableFuture<Void> readersFinished) {
        var deletion = deletePreview;
        return retiredPreviews.computeIfAbsent(preview, store -> DetachedStorageDrain.releaseAfterRetrying(
            "Retired editor path preview " + store.manifest().id(), readersFinished, () -> deletion.delete(store)));
    }

    void advancePathPreviewRetirements() {
        retiredPreviews.values().removeIf(drain -> drain.current().isSettled());
    }

    Stream<DrainOutcome> pathPreviewRetirements() {
        return retiredPreviews.values().stream().map(DetachedStorageDrain::current);
    }

    boolean drainPathPreviewRetirements(ShutdownDeadline deadline) {
        boolean settled = deadline.await(server, () -> {
            advancePathPreviewRetirements();
            return retiredPreviews.isEmpty();
        });
        if (!settled) Veiled.LOGGER.warn("Editor path preview cleanup remains at shutdown {}", pathPreviewRetirements().toList());
        return settled;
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
        defer(runtime);
    }

    private boolean releaseDeferredIfEmpty(RuntimeMap runtime) {
        if (runtimes.snapshot().containsValue(runtime) || releaseBlocked(runtime)) return false;
        if (!runtime.level().players().isEmpty()) return false;
        try {
            if (!advanceRuntimeRelease(runtime, false)) return false;
            return true;
        } catch (RuntimeException failure) {
            net.methanium.veiled.Veiled.LOGGER.error(
                "Could not release deferred editor runtime {}", runtime.runtimeId(), failure);
            return false;
        }
    }

    public int releaseEmptyDeferredCleanup() {
        int released = 0;
        for (var deferred : java.util.List.copyOf(deferredCleanup.values())) {
            if (releaseDeferredIfEmpty(deferred.runtime())) released++;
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
        for (var deferred : java.util.List.copyOf(deferredCleanup.values())) {
            var runtime = deferred.runtime();
            if (runtimes.snapshot().containsValue(runtime) || releaseBlocked(runtime)) continue;
            try {
                evacuateRuntime(runtime);
                if (!advanceRuntimeRelease(runtime, shuttingDown)) continue;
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
            defer(runtime);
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
        try { defer(runtime); }
        catch (IllegalStateException conflict) { failure.addSuppressed(conflict); }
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
        completeDeferred(runtime);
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
