package net.methanium.veiled.map;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import net.minecraft.server.level.ServerPlayer;
import net.methanium.veiled.server.VeiledOperationException;

public final class EditorRuntimeRegistry {
    private final Map<UUID, RuntimeMap> runtimes = new HashMap<>();
    private final Map<UUID, Long> worldRevisions = new HashMap<>();

    public RuntimeMap require(UUID editor) {
        RuntimeMap runtime = runtimes.get(editor);
        if (runtime == null) throw VeiledOperationException.translated("error.veiled.map.no_edit_in_progress");
        return runtime;
    }

    public RuntimeMap requireCurrent(ServerPlayer editor) {
        RuntimeMap runtime = require(editor.getUUID());
        if (editor.level() != runtime.level()) {
            throw VeiledOperationException.translated("error.veiled.map.editor_wrong_world");
        }
        return runtime;
    }

    public void bind(UUID editor, RuntimeMap runtime) {
        if (runtimes.putIfAbsent(editor, runtime) != null) {
            throw new IllegalStateException("Editor already owns a runtime");
        }
        worldRevisions.put(editor, 0L);
    }

    public long worldRevision(UUID editor) { return worldRevisions.getOrDefault(editor, 0L); }
    public void markWorldChanged(UUID editor) {
        if (runtimes.containsKey(editor)) worldRevisions.merge(editor, 1L, Long::sum);
    }

    public RuntimeMap get(UUID editor) { return runtimes.get(editor); }
    public RuntimeMap remove(UUID editor) { worldRevisions.remove(editor); return runtimes.remove(editor); }
    public boolean remove(UUID editor, RuntimeMap runtime) {
        if (!runtimes.remove(editor, runtime)) return false;
        worldRevisions.remove(editor);
        return true;
    }
    public boolean hasAny() { return !runtimes.isEmpty(); }
    public int size() { return runtimes.size(); }
    public Map<UUID, RuntimeMap> snapshot() { return Map.copyOf(runtimes); }
}
