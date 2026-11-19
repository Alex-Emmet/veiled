package net.methanium.veiled.map.runtime;

import net.minecraft.server.level.ServerLevel;

/** Owns world protection until the admitted save and its recovery have settled. */
final class EditorSaveGuard implements AutoCloseable {
    private final ServerLevel level;
    private boolean closed;

    private EditorSaveGuard(ServerLevel level) { this.level = level; }

    static EditorSaveGuard acquire(RuntimeMap runtime) {
        var level = runtime.level();
        if (level != null) level.players().forEach(player -> player.closeContainer());
        EditorWorldMutationTracker.protect(level);
        return new EditorSaveGuard(level);
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        EditorWorldMutationTracker.unprotect(level);
    }
}
