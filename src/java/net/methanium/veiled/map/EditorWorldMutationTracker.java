package net.methanium.veiled.map;

import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.server.level.ServerLevel;

/** Server-thread registry for physical editor writes, including command-driven writes. */
public final class EditorWorldMutationTracker {
    private record Binding(RuntimeMap runtime, EditorRuntimeRegistry registry) {}
    private static final Map<ServerLevel, Binding> bindings = new IdentityHashMap<>();
    private static final Map<ServerLevel, Integer> protectedLevels = new IdentityHashMap<>();

    private EditorWorldMutationTracker() {}

    static void bind(RuntimeMap runtime, EditorRuntimeRegistry registry) {
        if (runtime.level() != null && runtime.purpose() == net.methanium.veiled.world.WorldPurpose.EDIT
                && net.methanium.veiled.world.RuntimeDimensionIds.isRuntime(runtime.level()))
            bindings.put(runtime.level(), new Binding(runtime, registry));
    }

    static void release(RuntimeMap runtime) {
        bindings.remove(runtime.level());
        protectedLevels.remove(runtime.level());
    }

    public static void runtimeReleased(RuntimeMap runtime) {
        var binding = bindings.get(runtime.level());
        if (binding != null && binding.runtime().runtimeId().equals(runtime.runtimeId())) binding.registry().released(runtime);
    }

    public static boolean protectedForSave(ServerLevel level) { return protectedLevels.containsKey(level); }
    public static void protect(ServerLevel level) {
        if (level != null && net.methanium.veiled.world.RuntimeDimensionIds.isRuntime(level)) protectedLevels.merge(level, 1, Integer::sum);
    }
    public static void unprotect(ServerLevel level) {
        protectedLevels.computeIfPresent(level, (ignored, readers) -> readers == 1 ? null : readers - 1);
    }

    public static void changed(ServerLevel level) {
        var binding = bindings.get(level);
        if (binding != null) binding.registry().markWorldChanged(binding.runtime());
    }
}
