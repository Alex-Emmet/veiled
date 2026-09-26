package net.methanium.veiled.map;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import net.minecraft.server.level.ServerPlayer;

public final class EditorRuntimeRegistry {
    private final Map<UUID, RuntimeMap> runtimes = new HashMap<>();

    public RuntimeMap require(UUID editor) {
        RuntimeMap runtime = runtimes.get(editor);
        if (runtime == null) throw new IllegalStateException("No editor world is open");
        return runtime;
    }

    public RuntimeMap requireCurrent(ServerPlayer editor) {
        RuntimeMap runtime = require(editor.getUUID());
        if (editor.level() != runtime.level()) {
            throw new IllegalStateException("Spatial map editing requires standing in the active editor world");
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
    public Map<UUID, RuntimeMap> snapshot() { return Map.copyOf(runtimes); }
}
