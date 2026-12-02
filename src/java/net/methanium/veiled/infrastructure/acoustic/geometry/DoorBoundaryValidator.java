package net.methanium.veiled.infrastructure.acoustic.geometry;
import net.methanium.veiled.spatial.geometry.AcousticRoomId;

import net.methanium.veiled.infrastructure.acoustic.runtime.DoorGeometry;

import java.util.HashSet;
import java.util.Set;
import java.util.function.Function;
import net.methanium.veiled.map.model.MapDefinition;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

final class DoorBoundaryValidator {
    private DoorBoundaryValidator() {}

    static void validate(MapDefinition map, AcousticTopology topology, Function<BlockPos, BlockState> stateAt) {
        var houseRooms = houseRooms(map, topology::roomAt);
        var connections = topology.portalRooms();
        for (var portal : topology.portals()) {
            if (portal.kind() != PortalKind.DOOR || portal.doorHalf() != DoubleBlockHalf.LOWER || portal.decorative()) continue;
            var lowerPos = portal.position();
            // Only protected house entrances require a physical collision boundary.
            if (map.kind() == net.methanium.veiled.map.model.MapKind.MATCH && connections.rooms(lowerPos).stream().noneMatch(houseRooms::contains)) continue;
            validateCollision(portal, stateAt);
        }
    }

    static Set<AcousticRoomId> houseRooms(MapDefinition map, Function<BlockPos, AcousticRoomId> roomAt) {
        Set<AcousticRoomId> rooms = new HashSet<>();
        for (var slot : map.playerSlots()) {
            var house = slot.house();
            if (house == null) continue;
            var room = roomAt.apply(BlockPos.containing(house.x(), house.y(), house.z()));
            if (room != null) rooms.add(room);
        }
        return rooms;
    }

    static boolean protectsHouse(PortalDescriptor lower, PortalDescriptor upper, Function<BlockPos, AcousticRoomId> roomAt,
            Set<AcousticRoomId> houses) {
        return net.methanium.veiled.infrastructure.acoustic.access.PortalRoomIndex.connectedRooms(roomAt, lower)
            .stream().anyMatch(houses::contains)
            || net.methanium.veiled.infrastructure.acoustic.access.PortalRoomIndex.connectedRooms(roomAt, upper)
                .stream().anyMatch(houses::contains);
    }

    static void validateCollision(PortalDescriptor portal, Function<BlockPos, BlockState> stateAt) {
        var pos = portal.position();
        var lower = stateAt.apply(pos);
        var upper = stateAt.apply(pos.above());
        try {
            if (!DoorGeometry.closesBoundaryAxis(lower, portal.referenceFace())
                    || !DoorGeometry.closesBoundaryAxis(upper, portal.referenceFace()))
                throw PortalBoundaryCompiler.failure("door_collision_axis", pos);
            if (DoorGeometry.closedPanelFace(lower) != portal.closedPanelFace()
                    || DoorGeometry.closedPanelFace(upper) != portal.closedPanelFace())
                throw PortalBoundaryCompiler.failure("door_panel_mismatch", pos);
        } catch (IllegalArgumentException invalidShape) {
            throw PortalBoundaryCompiler.failure("door_collision_axis", pos);
        }
    }
}
