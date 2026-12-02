package net.methanium.veiled.map.runtime;

import net.methanium.veiled.server.runtime.*;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import net.minecraft.server.level.ServerPlayer;
import net.methanium.veiled.server.runtime.VeiledOperationException;

public final class EditorRuntimeRegistry {
    private final Map<UUID, RuntimeMap> runtimes = new HashMap<>();
    private final Map<String, Long> worldRevisions = new HashMap<>();
    private final Map<String, UUID> workspaceIds = new HashMap<>();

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
        bind(editor, runtime, workspaceIds.getOrDefault(runtime.runtimeId(), UUID.randomUUID()));
    }

    public void bind(UUID editor, RuntimeMap runtime, UUID workspaceId) {
        UUID existing = workspaceIds.get(runtime.runtimeId());
        if (existing != null && !existing.equals(workspaceId)) throw new IllegalStateException("Runtime belongs to another workspace");
        if (runtimes.putIfAbsent(editor, runtime) != null) {
            throw new IllegalStateException("Editor already owns a runtime");
        }
        workspaceIds.putIfAbsent(runtime.runtimeId(), workspaceId);
        worldRevisions.putIfAbsent(runtime.runtimeId(), 0L);
        EditorWorldMutationTracker.bind(runtime, this);
    }

    public long worldRevision(UUID editor) { return worldRevision(runtimes.get(editor)); }

    // Content revision records detected writes to data exported into a template.
    public long worldRevision(RuntimeMap runtime) { return runtime == null ? 0L : worldRevisions.getOrDefault(runtime.runtimeId(), 0L); }

    public long geometryRevision(RuntimeMap runtime) {
        if (runtime == null || runtime.level() == null) return 0L;
        var geometry = EditorWorldMutationTracker.geometry(runtime.level());
        return geometry == null ? 0L : geometry.dirty.revision();
    }

    public EditorContentEvidence contentEvidence(RuntimeMap runtime) {
        // Persistent entity NBT and scheduled state may change without a tracked write.
        return EditorContentEvidence.UNKNOWN;
    }

    public void markWorldChanged(RuntimeMap runtime) {
        invalidateGeometry(runtime);
        markTrackedWorldChanged(runtime);
    }

    public void invalidateGeometry(RuntimeMap runtime) {
        var geometry = EditorWorldMutationTracker.geometry(runtime.level());
        if (geometry != null) geometry.dirty.invalidateAll();
    }
    void markTrackedWorldChanged(RuntimeMap runtime) { worldRevisions.merge(runtime.runtimeId(), 1L, Long::sum); }
    public void released(RuntimeMap runtime) {
        worldRevisions.remove(runtime.runtimeId());
        workspaceIds.remove(runtime.runtimeId());
        EditorWorldMutationTracker.release(runtime);
    }
    public UUID workspaceId(RuntimeMap runtime) { return java.util.Objects.requireNonNull(workspaceIds.get(runtime.runtimeId())); }
    public void markWorldChanged(UUID editor) {
        if (runtimes.containsKey(editor)) markWorldChanged(runtimes.get(editor));
    }

    public RuntimeMap get(UUID editor) { return runtimes.get(editor); }
    public RuntimeMap remove(UUID editor) { return runtimes.remove(editor); }
    public boolean remove(UUID editor, RuntimeMap runtime) {
        return runtimes.remove(editor, runtime);
    }
    public boolean hasAny() { return !runtimes.isEmpty(); }
    public int size() { return runtimes.size(); }
    public Map<UUID, RuntimeMap> snapshot() { return Map.copyOf(runtimes); }
}
