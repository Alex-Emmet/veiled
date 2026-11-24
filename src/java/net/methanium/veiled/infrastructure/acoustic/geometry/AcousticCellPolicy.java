package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMedium;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMode;
import net.methanium.veiled.infrastructure.acoustic.runtime.PortalRuntimeState;
import net.minecraft.core.Direction;

public record AcousticCellPolicy(AcousticMedium medium, FaceMask impassableFaces, FaceMask mufflingFaces, int entryPenalty) {
    public static final AcousticCellPolicy BLOCKED = new AcousticCellPolicy(null, FaceMask.ALL, FaceMask.NONE, 0);

    public static AcousticCellPolicy cell(AcousticCellSource.Ready cell, PortalRuntimeState state,
            AcousticMode mode, AcousticListeningProfile profile) {
        var type = cell.type();
        var portal = cell.portal();
        int penalty = type == AcousticCellType.ROOM_BORDER || portal != null && portal.kind() != PortalKind.TRAPDOOR
            ? AcousticConstants.ROOM_BORDER_PENALTY : 0;
        if (profile.requiresSameNightRoom() && mode == AcousticMode.NIGHT) {
            var medium = PublishedAcousticGeometry.medium(type, portal, true);
            return new AcousticCellPolicy(medium, PublishedAcousticGeometry.blockedFaces(medium, portal), FaceMask.NONE, penalty);
        }
        return switch (type) {
            case AIR, ROOM_BORDER -> new AcousticCellPolicy(AcousticMedium.AIR, FaceMask.NONE, FaceMask.NONE, penalty);
            case WATER -> new AcousticCellPolicy(AcousticMedium.WATER, FaceMask.NONE, FaceMask.NONE, penalty);
            case PORTAL -> portal(portal, state, profile, penalty);
            default -> new AcousticCellPolicy(null, FaceMask.ALL, FaceMask.NONE, penalty);
        };
    }

    private static AcousticCellPolicy portal(PortalDescriptor portal, PortalRuntimeState state,
            AcousticListeningProfile profile, int penalty) {
        if (portal == null || state == null || !state.valid()) return new AcousticCellPolicy(null, FaceMask.ALL, FaceMask.NONE, penalty);
        var faces = state.blockedFaces();
        if (!profile.transmitsThroughPortalPanels()) return faces.equals(FaceMask.ALL)
            ? new AcousticCellPolicy(null, FaceMask.ALL, FaceMask.NONE, penalty)
            : new AcousticCellPolicy(state.medium(), faces, FaceMask.NONE, penalty);
        if (portal.kind() == PortalKind.FENCE_GATE && faces.equals(FaceMask.ALL)) {
            int blocked = 0, muffled = 0;
            for (var direction : Direction.values()) {
                int bit = 1 << direction.get3DDataValue();
                if (direction.getAxis() == portal.referenceFace().getAxis()) muffled |= bit;
                else blocked |= bit;
            }
            return new AcousticCellPolicy(state.medium(), new FaceMask(blocked), new FaceMask(muffled), penalty);
        }
        return new AcousticCellPolicy(state.medium(), FaceMask.NONE, faces, penalty);
    }

    public static int edgeCost(AcousticCellPolicy from, AcousticCellPolicy to, Direction direction, AcousticMedium medium) {
        if (from.medium != medium || to.medium != medium || from.impassableFaces.blocks(direction)
                || to.impassableFaces.blocks(direction.getOpposite())) return AcousticConstants.IMPASSABLE;
        return AcousticConstants.STEP_COST + to.entryPenalty;
    }
}
