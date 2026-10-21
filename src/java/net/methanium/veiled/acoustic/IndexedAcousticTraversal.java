package net.methanium.veiled.acoustic;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.core.Direction;

/** Detached portal states and published geometry. Safe to search without a live world. */
public final class IndexedAcousticTraversal {
    private final AcousticTopology topology;
    private final Int2ObjectOpenHashMap<PortalRuntimeState> portals = new Int2ObjectOpenHashMap<>();
    private final it.unimi.dsi.fastutil.ints.IntOpenHashSet penalized = new it.unimi.dsi.fastutil.ints.IntOpenHashSet();
    public IndexedAcousticTraversal(AcousticTopology topology, PortalStateTracker states) {
        this.topology = topology;
        for (var portal : topology.portals()) {
            int index = topology.grid().index(portal.position());
            portals.put(index, states.stateAt(portal.position()));
            if (portal.kind() != PortalKind.TRAPDOOR) penalized.add(index);
        }
    }
    public AcousticMedium mediumAt(int index, AcousticMode mode) {
        if (index < 0) return null;
        if (mode == AcousticMode.NIGHT) return topology.publishedGeometry().mediumAt(index);
        return switch (topology.grid().typeAt(index)) {
            case AIR, ROOM_BORDER -> AcousticMedium.AIR;
            case WATER -> AcousticMedium.WATER;
            case PORTAL -> {
                var state = portals.get(index);
                yield state != null && state.valid() && !state.blockedFaces().equals(FaceMask.ALL) ? state.medium() : null;
            }
            default -> null;
        };
    }
    private FaceMask blockedFaces(int index, AcousticMode mode) {
        if (mode == AcousticMode.NIGHT) return topology.publishedGeometry().blockedFacesAt(index);
        if (mediumAt(index, mode) == null) return FaceMask.ALL;
        return topology.grid().typeAt(index) == AcousticCellType.PORTAL ? portals.get(index).blockedFaces() : FaceMask.NONE;
    }
    public int traversalCost(int from, int to, Direction direction, AcousticMedium medium, AcousticMode mode) {
        if (mediumAt(from, mode) != medium || mediumAt(to, mode) != medium
                || blockedFaces(from, mode).blocks(direction) || blockedFaces(to, mode).blocks(direction.getOpposite()))
            return AcousticConstants.IMPASSABLE;
        int penalty = topology.grid().typeAt(to) == AcousticCellType.ROOM_BORDER || penalized.contains(to)
            ? AcousticConstants.ROOM_BORDER_PENALTY : 0;
        return AcousticConstants.STEP_COST + penalty;
    }
}
