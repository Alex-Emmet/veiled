package net.methanium.veiled.acoustic;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

public final class AcousticTraversal {
    private final AcousticTopology topology;
    private final PortalStateTracker portals;

    public AcousticTraversal(AcousticTopology topology, PortalStateTracker portals) {
        this.topology = topology;
        this.portals = portals;
    }

    public AcousticMedium mediumAt(BlockPos pos, AcousticMode mode) {
        if (mode == AcousticMode.NIGHT)
            return topology.publishedGeometry().mediumAt(topology.grid().index(pos));
        return switch (topology.typeAt(pos)) {
            case AIR, ROOM_BORDER -> AcousticMedium.AIR;
            case WATER -> AcousticMedium.WATER;
            case PORTAL -> {
                var state = portals.stateAt(pos);
                yield topology.portalAt(pos) != null && state.valid() && !state.blockedFaces().equals(FaceMask.ALL)
                    ? state.medium() : null;
            }
            default -> null;
        };
    }

    public FaceMask blockedFaces(BlockPos pos, AcousticMode mode) {
        if (mode == AcousticMode.NIGHT)
            return topology.publishedGeometry().blockedFacesAt(topology.grid().index(pos));
        if (mediumAt(pos, mode) == null) return FaceMask.ALL;
        return topology.typeAt(pos) == AcousticCellType.PORTAL ? portals.stateAt(pos).blockedFaces() : FaceMask.NONE;
    }

    public int traversalCost(BlockPos from, BlockPos to, Direction direction, AcousticMedium medium, AcousticMode mode) {
        if (mediumAt(from, mode) != medium || mediumAt(to, mode) != medium
                || blockedFaces(from, mode).blocks(direction)
                || blockedFaces(to, mode).blocks(direction.getOpposite())) return AcousticConstants.IMPASSABLE;
        var portal = topology.portalAt(to);
        int penalty = topology.typeAt(to) == AcousticCellType.ROOM_BORDER
            || (portal != null && portal.kind() != PortalKind.TRAPDOOR) ? AcousticConstants.ROOM_BORDER_PENALTY : 0;
        return AcousticConstants.STEP_COST + penalty;
    }
}
