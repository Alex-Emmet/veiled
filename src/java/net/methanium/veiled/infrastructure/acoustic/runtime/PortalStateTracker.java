package net.methanium.veiled.infrastructure.acoustic.runtime;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.geometry.PortalDescriptor;

import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

public final class PortalStateTracker {
    private final List<PortalDescriptor> portals;
    private final Function<PortalDescriptor, PortalRuntimeState> readState;
    private final Map<Long, PortalRuntimeState> states = new HashMap<>();
    private final Map<Long, PortalDescriptor> descriptors = new HashMap<>();
    private final java.util.Set<Long> dirty = new java.util.HashSet<>();
    private int ticks;
    private long revision;

    public PortalStateTracker(ServerLevel level, AcousticTopology topology) {
        this(topology.portals(), portal -> level.getChunkSource().getChunkNow(portal.position().getX() >> 4, portal.position().getZ() >> 4) == null
            ? PortalRuntimeState.invalid() : PortalRuntimeState.read(portal, level.getBlockState(portal.position())));
    }

    public PortalStateTracker(List<PortalDescriptor> portals, Function<PortalDescriptor, PortalRuntimeState> readState) {
        this.portals = List.copyOf(portals);
        this.readState = readState;
        for (var portal : portals) {
            descriptors.put(portal.position().asLong(), portal);
            dirty.add(portal.position().asLong());
        }
    }

    public boolean markDirty(BlockPos position) {
        boolean affected = mark(position.asLong());
        for (var direction : net.minecraft.core.Direction.values()) affected |= mark(position.relative(direction).asLong());
        return affected;
    }
    private boolean mark(long position) {
        if (!descriptors.containsKey(position)) return false;
        dirty.add(position);
        return true;
    }

    public void tick() {
        if (++ticks % 20 == 0) dirty.addAll(descriptors.keySet());
        updateDirty();
    }

    public void updateDirty() {
        boolean changed = false;
        for (long packed : dirty) {
            var portal = descriptors.get(packed);
            var current = readState.apply(portal);
            var previous = states.put(portal.position().asLong(), current);
            if (!current.equals(previous)) changed = true;
        }
        dirty.clear();
        if (changed) revision++;
    }

    public PortalRuntimeState stateAt(BlockPos pos) { return states.getOrDefault(pos.asLong(), PortalRuntimeState.invalid()); }
    public long revision() { return revision; }
}
