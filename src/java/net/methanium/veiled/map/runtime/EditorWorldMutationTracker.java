package net.methanium.veiled.map.runtime;

import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.server.level.ServerLevel;

/** Server-thread registry for physical editor writes, including command-driven writes. */
public final class EditorWorldMutationTracker {
    private record Binding(RuntimeMap runtime, EditorRuntimeRegistry registry,
            net.methanium.veiled.infrastructure.acoustic.compilation.GeometrySnapshotStore geometry) {}
    private static final Map<ServerLevel, Binding> bindings = new IdentityHashMap<>();
    private static final Map<ServerLevel, Integer> protectedLevels = new IdentityHashMap<>();

    private EditorWorldMutationTracker() {}

    static void bind(RuntimeMap runtime, EditorRuntimeRegistry registry) {
        if (runtime.level() != null && runtime.purpose() == net.methanium.veiled.infrastructure.world.WorldPurpose.EDIT
                && net.methanium.veiled.infrastructure.world.runtime.RuntimeDimensionIds.isRuntime(runtime.level()))
            bindings.computeIfAbsent(runtime.level(), ignored -> new Binding(runtime, registry,
                new net.methanium.veiled.infrastructure.acoustic.compilation.GeometrySnapshotStore()));
    }

    static void release(RuntimeMap runtime) {
        var binding = bindings.remove(runtime.level());
        if (binding != null) binding.geometry().snapshots.clear();
        protectedLevels.remove(runtime.level());
    }

    public static void runtimeReleased(RuntimeMap runtime) {
        var binding = bindings.get(runtime.level());
        if (binding != null && binding.runtime().runtimeId().equals(runtime.runtimeId())) binding.registry().released(runtime);
    }

    public static boolean protectedForSave(ServerLevel level) { return protectedLevels.containsKey(level); }
    public static void protect(ServerLevel level) {
        if (level != null && net.methanium.veiled.infrastructure.world.runtime.RuntimeDimensionIds.isRuntime(level)) protectedLevels.merge(level, 1, Integer::sum);
    }
    public static void unprotect(ServerLevel level) {
        protectedLevels.computeIfPresent(level, (ignored, readers) -> readers == 1 ? null : readers - 1);
    }

    public static void contentChanged(ServerLevel level) {
        if (!level.getServer().isSameThread()) {
            throw new IllegalStateException("Editor mutation outside server thread");
        }
        var binding = bindings.get(level);
        if (binding != null) binding.registry().markTrackedWorldChanged(binding.runtime());
    }

    public static void changed(ServerLevel level) {
        var binding = bindings.get(level);
        if (binding != null) {
            binding.geometry().dirty.invalidateAll();
            binding.registry().markTrackedWorldChanged(binding.runtime());
        }
    }
    public static void changed(ServerLevel level, net.minecraft.core.BlockPos position) {
        var binding = bindings.get(level);
        if (binding != null) {
            binding.geometry().dirty.blockChanged(position);
            binding.registry().markTrackedWorldChanged(binding.runtime());
        }
    }
    public static net.methanium.veiled.infrastructure.acoustic.compilation.GeometrySnapshotStore geometry(ServerLevel level) {
        var binding = bindings.get(level);
        return binding == null ? null : binding.geometry();
    }
}
