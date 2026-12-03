package net.methanium.veiled.map.runtime;

import net.methanium.veiled.map.authoring.MapEditorWorkspace;
import net.minecraft.server.level.ServerLevel;

final class EditorSaveGuard implements AutoCloseable {
    private final MapEditorWorkspace workspace;
    private final ServerLevel level;
    private final long started = System.nanoTime();
    private boolean closed;

    private EditorSaveGuard(MapEditorWorkspace workspace, ServerLevel level) {
        this.workspace = workspace;
        this.level = level;
    }

    static EditorSaveGuard acquire(MapEditorWorkspace workspace) {
        var level = workspace.runtime().level();
        if (level != null) level.players().forEach(player -> player.closeContainer());
        workspace.requireEditable();
        EditorWorldMutationTracker.protect(level);
        var guard = new EditorSaveGuard(workspace, level);
        try {
            workspace.beginSave();
            return guard;
        } catch (RuntimeException | Error failure) {
            try (guard) {
                throw failure;
            }
        }
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        net.methanium.veiled.Veiled.LOGGER.info("Map {} editor capture guard held for {} ms", workspace.mapId(),
            (System.nanoTime() - started) / 1_000_000);
        Throwable failure = null;
        try {
            if (workspace.state() == MapEditorWorkspace.State.SAVING) workspace.endSave();
        } catch (RuntimeException | Error error) {
            failure = error;
            throw error;
        } finally {
            try {
                EditorWorldMutationTracker.unprotect(level);
            } catch (RuntimeException | Error cleanup) {
                if (failure == null) throw cleanup;
                if (failure != cleanup) failure.addSuppressed(cleanup);
            }
        }
    }
}
