package net.methanium.veiled.map;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import net.minecraft.server.level.ServerPlayer;
import net.methanium.veiled.server.VeiledOperationException;

public final class EditorRuntimeRegistry {
    private final Map<UUID, RuntimeMap> runtimes = new HashMap<>();

    public RuntimeMap require(UUID editor) {
        RuntimeMap runtime = runtimes.get(editor);
        if (runtime == null) throw new VeiledOperationException("No map edit in progress.");
        return runtime;
    }

    public RuntimeMap requireCurrent(ServerPlayer editor) {
        RuntimeMap runtime = require(editor.getUUID());
        if (editor.level() != runtime.level()) {
            throw new VeiledOperationException("Stand in the active editor world to set map positions.");
        }
        return runtime;
    }

    public void bind(UUID editor, RuntimeMap runtime) {
        if (runtimes.putIfAbsent(editor, runtime) != null) {
            throw new IllegalStateException("Editor already owns a runtime");
        }
    }

    public RuntimeMap get(UUID editor) { return runtimes.get(editor); }
    public RuntimeMap remove(UUID editor) { return runtimes.remove(editor); }
    public boolean remove(UUID editor, RuntimeMap runtime) { return runtimes.remove(editor, runtime); }
    public boolean hasAny() { return !runtimes.isEmpty(); }
    public int size() { return runtimes.size(); }
    public Map<UUID, RuntimeMap> snapshot() { return Map.copyOf(runtimes); }
}
