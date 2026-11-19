package net.methanium.veiled.infrastructure.acoustic.geometry;
import net.methanium.veiled.spatial.geometry.AcousticRoomId;

import net.methanium.veiled.infrastructure.acoustic.runtime.DoorGeometry;

import java.util.HashSet;
import java.util.Set;
import java.util.function.Function;
import net.methanium.veiled.infrastructure.acoustic.access.PortalRoomIndex;
import net.methanium.veiled.map.model.MapDefinition;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

final class DoorBoundaryValidator {
    private DoorBoundaryValidator() {}

    static void validate(MapDefinition map, AcousticTopology topology, Function<BlockPos, BlockState> stateAt) {
        Set<AcousticRoomId> houseRooms = new HashSet<>();
        for (var slot : map.playerSlots()) {
            if (slot.house() == null) continue;
            var room = topology.locateRoom(slot.house());
            if (room != null) houseRooms.add(room);
        }
        var connections = new PortalRoomIndex(topology);
        for (var portal : topology.portals()) {
            if (portal.kind() != PortalKind.DOOR || portal.doorHalf() != DoubleBlockHalf.LOWER || portal.decorative()) continue;
            var lowerPos = portal.position();
            // Only protected house entrances require a physical collision boundary.
            if (map.kind() == net.methanium.veiled.map.model.MapKind.MATCH && connections.rooms(lowerPos).stream().noneMatch(houseRooms::contains)) continue;
            var lower = stateAt.apply(lowerPos);
            var upper = stateAt.apply(lowerPos.above());
            try {
                if (!DoorGeometry.closesBoundaryAxis(lower, portal.referenceFace())
                        || !DoorGeometry.closesBoundaryAxis(upper, portal.referenceFace()))
                    throw PortalBoundaryCompiler.failure("door_collision_axis", lowerPos);
                if (DoorGeometry.closedPanelFace(lower) != portal.closedPanelFace()
                        || DoorGeometry.closedPanelFace(upper) != portal.closedPanelFace())
                    throw PortalBoundaryCompiler.failure("door_panel_mismatch", lowerPos);
            } catch (IllegalArgumentException invalidShape) {
                throw PortalBoundaryCompiler.failure("door_collision_axis", lowerPos);
            }
        }
    }
}
