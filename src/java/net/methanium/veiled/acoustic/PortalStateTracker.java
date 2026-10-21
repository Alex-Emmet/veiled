package net.methanium.veiled.acoustic;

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
    private long revision;

    public PortalStateTracker(ServerLevel level, AcousticTopology topology) {
        this(topology.portals(), portal -> PortalRuntimeState.read(portal, level.getBlockState(portal.position())));
    }

    public PortalStateTracker(List<PortalDescriptor> portals, Function<PortalDescriptor, PortalRuntimeState> readState) {
        this.portals = List.copyOf(portals);
        this.readState = readState;
    }

    public void tick() {
        boolean changed = false;
        for (var portal : portals) {
            var current = readState.apply(portal);
            var previous = states.put(portal.position().asLong(), current);
            if (!current.equals(previous)) changed = true;
        }
        if (changed) revision++;
    }

    public PortalRuntimeState stateAt(BlockPos pos) { return states.getOrDefault(pos.asLong(), PortalRuntimeState.invalid()); }
    public long revision() { return revision; }
}
