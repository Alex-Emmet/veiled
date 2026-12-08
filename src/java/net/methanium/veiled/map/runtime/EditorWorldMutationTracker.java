package net.methanium.veiled.map.runtime;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;

/** Server-thread registry for physical editor writes, including command-driven writes. */
public final class EditorWorldMutationTracker {
    private record Binding(RuntimeMap runtime, EditorRuntimeRegistry registry,
            net.methanium.veiled.infrastructure.acoustic.compilation.GeometrySnapshotStore geometry,
            AtomicLong chunkReadiness) {}
    private static final Map<ServerLevel, Binding> bindings = new IdentityHashMap<>();
    private static final Map<ServerLevel, Integer> protectedLevels = new IdentityHashMap<>();

    private EditorWorldMutationTracker() {}

    public static void registerChunkReadiness() {
        ServerChunkEvents.CHUNK_LOAD.register((level, chunk, generated) -> readinessChanged(level));
        ServerChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> readinessChanged(level));
        ServerChunkEvents.FULL_CHUNK_STATUS_CHANGE.register((level, chunk, previous, next) -> {
            if (previous == FullChunkStatus.INACCESSIBLE || next == FullChunkStatus.INACCESSIBLE) readinessChanged(level);
        });
    }

    private static void readinessChanged(ServerLevel level) {
        var binding = mutationBinding(level);
        if (binding != null) binding.chunkReadiness().incrementAndGet();
    }

    public static long chunkReadinessRevision(ServerLevel level) {
        var binding = bindings.get(level);
        return binding == null ? 0 : binding.chunkReadiness().get();
    }

    static void bind(RuntimeMap runtime, EditorRuntimeRegistry registry) {
        if (runtime.level() != null && runtime.purpose() == net.methanium.veiled.infrastructure.world.WorldPurpose.EDIT
                && net.methanium.veiled.infrastructure.world.runtime.RuntimeDimensionIds.isRuntime(runtime.level()))
            bindings.computeIfAbsent(runtime.level(), ignored -> new Binding(runtime, registry,
                new net.methanium.veiled.infrastructure.acoustic.compilation.GeometrySnapshotStore(), new AtomicLong()));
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

    public static long contentRevision(ServerLevel level) {
        var binding = bindings.get(level);
        return binding == null ? 0L : binding.registry().worldRevision(binding.runtime());
    }

    public static boolean protectedForSave(ServerLevel level) { return protectedLevels.containsKey(level); }
    public static void protect(ServerLevel level) {
        if (level != null && net.methanium.veiled.infrastructure.world.runtime.RuntimeDimensionIds.isRuntime(level)) protectedLevels.merge(level, 1, Integer::sum);
    }
    public static void unprotect(ServerLevel level) {
        protectedLevels.computeIfPresent(level, (ignored, readers) -> readers == 1 ? null : readers - 1);
    }

    public static boolean tracksEntity(net.minecraft.world.entity.Entity entity) {
        return !(entity instanceof net.minecraft.world.entity.player.Player)
            && entity.level() instanceof ServerLevel level && bindings.containsKey(level) && entity.shouldBeSaved();
    }

    private static Binding mutationBinding(ServerLevel level) {
        var binding = bindings.get(level);
        if (binding != null && !level.getServer().isSameThread()) {
            throw new IllegalStateException("Editor mutation outside server thread");
        }
        return binding;
    }

    public static void contentChanged(ServerLevel level) {
        var binding = mutationBinding(level);
        if (binding != null) binding.registry().markTrackedWorldChanged(binding.runtime());
    }

    public static void changed(ServerLevel level) {
        var binding = mutationBinding(level);
        if (binding == null) return;
        binding.registry().markWorldChanged(binding.runtime());
    }

    public static void changed(ServerLevel level, net.minecraft.core.BlockPos position) {
        var binding = mutationBinding(level);
        if (binding == null) return;
        binding.geometry().dirty.blockChanged(position);
        binding.registry().markTrackedWorldChanged(binding.runtime());
    }

    public static net.methanium.veiled.infrastructure.acoustic.compilation.GeometrySnapshotStore geometry(ServerLevel level) {
        var binding = bindings.get(level);
        return binding == null ? null : binding.geometry();
    }
}
