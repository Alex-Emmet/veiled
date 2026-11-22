package net.methanium.veiled.infrastructure.acoustic.runtime;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.LongPredicate;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.geometry.PortalDescriptor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;

public final class PortalStateTracker {
    private final Function<PortalDescriptor, PortalRuntimeState> readState;
    private final LongPredicate available;
    private final Map<Long, PortalRuntimeState> states = new HashMap<>();
    private final Map<Long, PortalDescriptor> descriptors = new HashMap<>();
    private final Map<Long, List<Long>> byChunk = new HashMap<>();
    private final Set<Long> dirty = new HashSet<>();
    private int ticks;
    private long revision;

    PortalStateTracker(AcousticTopology topology, AcousticChunkMembership<LevelChunk> chunks) {
        this(topology.portals(), portal -> {
            var chunk = chunks.observed(chunk(portal.position()));
            return chunk == null ? PortalRuntimeState.invalid() : PortalRuntimeState.read(portal, chunk.getBlockState(portal.position()));
        }, key -> chunks.observed(key) != null);
    }

    public PortalStateTracker(List<PortalDescriptor> portals, Function<PortalDescriptor, PortalRuntimeState> readState) {
        this(portals, readState, ignored -> true);
    }

    private PortalStateTracker(List<PortalDescriptor> portals, Function<PortalDescriptor, PortalRuntimeState> readState,
            LongPredicate available) {
        this.readState = readState;
        this.available = available;
        for (var portal : portals) {
            long key = portal.position().asLong();
            descriptors.put(key, portal);
            byChunk.computeIfAbsent(chunk(portal.position()), ignored -> new ArrayList<>()).add(key);
            dirty.add(key);
        }
    }

    private static long chunk(BlockPos pos) {
        return ChunkPos.pack(pos.getX() >> 4, pos.getZ() >> 4);
    }

    void markChunkDirty(long chunk) {
        var affected = byChunk.get(chunk);
        if (affected != null) dirty.addAll(affected);
    }

    public boolean markDirty(BlockPos position) {
        boolean affected = mark(position.asLong());
        for (var direction : Direction.values()) affected |= mark(position.relative(direction).asLong());
        return affected;
    }

    private boolean mark(long position) {
        if (!descriptors.containsKey(position)) return false;
        dirty.add(position);
        return true;
    }

    void initializeRequired() {
        for (long chunk : byChunk.keySet()) {
            if (!available.test(chunk)) throw new IllegalStateException("A required lobby portal chunk is unavailable: "
                + ChunkPos.getX(chunk) + "," + ChunkPos.getZ(chunk));
        }
        updateDirty();
    }

    public void tick() {
        if (++ticks % 20 == 0) dirty.addAll(descriptors.keySet());
        updateDirty();
    }

    public void updateDirty() {
        boolean changed = false;
        for (long packed : dirty) {
            var portal = descriptors.get(packed);
            var current = available.test(chunk(portal.position())) ? readState.apply(portal) : PortalRuntimeState.invalid();
            var previous = states.put(packed, current);
            if (!current.equals(previous)) changed = true;
        }
        dirty.clear();
        if (changed) revision++;
    }

    public PortalRuntimeState stateAt(BlockPos pos) {
        return available.test(chunk(pos)) ? states.getOrDefault(pos.asLong(), PortalRuntimeState.invalid()) : PortalRuntimeState.invalid();
    }

    public long revision() { return revision; }
}
