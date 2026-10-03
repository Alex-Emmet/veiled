package net.methanium.veiled.acoustic;

import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

public final class PortalStateTracker {
    private final List<PortalDescriptor> portals;
    private final Predicate<PortalDescriptor> readOpen;
    private final Map<Long, Boolean> openStates = new HashMap<>();
    private long revision;

    public PortalStateTracker(ServerLevel level, AcousticTopology topology) {
        this(topology.portals(), portal -> {
            var state = level.getBlockState(portal.position());
            return AcousticClassifier.portalKind(state) == portal.kind()
                && state.hasProperty(BlockStateProperties.OPEN) && state.getValue(BlockStateProperties.OPEN);
        });
    }

    public PortalStateTracker(List<PortalDescriptor> portals, Predicate<PortalDescriptor> readOpen) {
        this.portals = List.copyOf(portals);
        this.readOpen = readOpen;
    }

    public void tick() {
        boolean changed = false;
        for (var portal : portals) {
            boolean open = readOpen.test(portal);
            Boolean previous = openStates.put(portal.position().asLong(), open);
            if (previous == null || previous != open) changed = true;
        }
        if (changed) revision++;
    }

    public boolean isOpen(BlockPos pos) { return openStates.getOrDefault(pos.asLong(), false); }
    public long revision() { return revision; }
}
