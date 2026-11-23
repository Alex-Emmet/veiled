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
    private static final int RECONCILIATION_TICKS = 20;
    private static final int MAX_RECONCILIATION_PER_TICK = 64;
    private final Function<PortalDescriptor, PortalRuntimeState> readState;
    private final LongPredicate available;
    private final List<PortalDescriptor> ordered;
    private final Map<Long, PortalRuntimeState> states = new HashMap<>();
    private final Map<Long, PortalDescriptor> descriptors = new HashMap<>();
    private final Map<Long, List<Long>> byChunk = new HashMap<>();
    private final Set<Long> dirty = new HashSet<>();
    private int cursor;
    private int reconciliationTick;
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
        ordered = List.copyOf(portals);
        for (var portal : ordered) {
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
        boolean changed = false;
        for (long packed : dirty) changed |= refresh(descriptors.get(packed));

        long total = ordered.size();
        long before = reconciliationTick * total / RECONCILIATION_TICKS;
        long after = ++reconciliationTick * total / RECONCILIATION_TICKS;
        if (reconciliationTick == RECONCILIATION_TICKS) reconciliationTick = 0;
        long count = Math.min(MAX_RECONCILIATION_PER_TICK, after - before);
        for (int i = 0; i < count; i++) {
            var portal = ordered.get(cursor);
            if (++cursor == ordered.size()) cursor = 0;
            if (!dirty.contains(portal.position().asLong())) changed |= refresh(portal);
        }
        dirty.clear();
        if (changed) revision++;
    }

    public void updateDirty() {
        boolean changed = false;
        for (long packed : dirty) changed |= refresh(descriptors.get(packed));
        dirty.clear();
        if (changed) revision++;
    }

    private boolean refresh(PortalDescriptor portal) {
        var current = available.test(chunk(portal.position())) ? readState.apply(portal) : PortalRuntimeState.invalid();
        return !current.equals(states.put(portal.position().asLong(), current));
    }

    public PortalRuntimeState stateAt(BlockPos pos) {
        return available.test(chunk(pos)) ? states.getOrDefault(pos.asLong(), PortalRuntimeState.invalid()) : PortalRuntimeState.invalid();
    }

    public long revision() { return revision; }
}
