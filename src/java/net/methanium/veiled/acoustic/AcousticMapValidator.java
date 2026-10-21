package net.methanium.veiled.acoustic;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.methanium.veiled.map.validation.ValidationReport;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

public final class AcousticMapValidator {
    public ValidationReport validate(MapDefinition map, AcousticTopology topology) {
        var issues = new ArrayList<ValidationIssue>();
        try {
            topology.publishedGeometry().validateRooms(topology.nightRooms());
        } catch (IllegalArgumentException failure) {
            net.methanium.veiled.Veiled.LOGGER.warn("Invalid published acoustic geometry for {}@{}", map.id(), map.revision(), failure);
            issues.add(error("geometry_invalid", "acoustics", null));
        }
        Map<AcousticRoomId, Integer> houses = new HashMap<>();
        Set<Integer> leakingRooms = boundaryRooms(map, topology);
        for (int i = 0; i < map.playerSlots().size(); i++) {
            var house = map.playerSlots().get(i).house();
            if (house == null) {
                issues.add(error("house_anchor_missing", "player_slots[" + i + "].house", null, Integer.toString(i)));
                continue;
            }
            var pos = BlockPos.containing(house.x(), house.y(), house.z());
            var room = topology.locateRoom(house);
            if (topology.typeAt(pos) != AcousticCellType.AIR || room == null) {
                issues.add(error("house_room_invalid", "acoustics.houses", pos, Integer.toString(i)));
                continue;
            }
            Integer previous = houses.putIfAbsent(room, i);
            if (previous != null) issues.add(error("shared_house_room", "acoustics.houses", pos,
                Integer.toString(previous), Integer.toString(i)));
            if (leakingRooms.contains(room.value())) issues.add(error("house_room_leak", "acoustics.houses", pos, Integer.toString(i)));
        }
        for (var border : topology.roomBorderPositions()) {
            if (!separatesRooms(topology, border)) issues.add(error("ineffective_room_border", "acoustics.borders", border));
        }
        var entrances = new net.methanium.veiled.acoustic.access.PortalRoomIndex(topology);
        for (var portal : topology.portals()) {
            if (portal.kind() == null || topology.typeAt(portal.position()) != AcousticCellType.PORTAL)
                issues.add(error("invalid_portal", "acoustics.portals", portal.position()));
            var connected = entrances.rooms(portal.position());
            if (connected.isEmpty()) issues.add(error("orphan_portal", "acoustics.portals", portal.position()));
            var inside = topology.nightRooms().roomAt(portal.position());
            var outside = topology.nightRooms().roomAt(portal.position().relative(portal.referenceFace()));
            if (connected.stream().anyMatch(houses::containsKey)) {
                if (connected.size() != 2 || inside == null || outside == null || inside.equals(outside)
                        || !houses.containsKey(inside))
                    issues.add(error("invalid_entrance_boundary", "acoustics.portals", portal.position()));
            }
            if (portal.kind() == PortalKind.DOOR) {
                var half = portal.doorHalf();
                var other = half == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER
                    ? topology.portalAt(portal.position().below()) : topology.portalAt(portal.position().above());
                if (half == null || other == null || other.kind() != PortalKind.DOOR || other.doorHalf() == half
                        || other.referenceFace() != portal.referenceFace()
                        || inside == null || !inside.equals(topology.nightRooms().roomAt(other.position())))
                    issues.add(error("malformed_door", "acoustics.portals", portal.position(),
                        Integer.toString(portal.position().getX()), Integer.toString(portal.position().getY()),
                        Integer.toString(portal.position().getZ())));
            }
        }
        for (int i = 0; i < topology.grid().cellCount(); i++) {
            var grid = topology.grid();
            if (grid.typeAt(i) == AcousticCellType.PORTAL
                    && topology.portalAt(new BlockPos(grid.xAt(i), grid.yAt(i), grid.zAt(i))) == null)
                issues.add(error("portal_geometry_missing", "acoustics.portals", new BlockPos(grid.xAt(i), grid.yAt(i), grid.zAt(i))));
        }
        return new ValidationReport(issues);
    }

    private static Set<Integer> boundaryRooms(MapDefinition map, AcousticTopology topology) {
        Set<Integer> rooms = new HashSet<>();
        var grid = topology.grid();
        var directions = Direction.values();
        for (int index = 0; index < grid.cellCount(); index++) {
            int room = topology.nightRooms().roomAtIndex(index);
            if (room == NightRoomIndex.NO_ROOM) continue;
            for (Direction direction : directions) {
                if (topology.publishedGeometry().blockedFacesAt(index).blocks(direction)) continue;
                int neighbor = grid.neighbor(index, direction);
                // Compilation clips X/Z using integer cell coordinates, so validation uses the same convention.
                if (neighbor < 0 || !map.playArea().contains(grid.xAt(neighbor), grid.zAt(neighbor))) {
                    rooms.add(room);
                    break;
                }
            }
        }
        return rooms;
    }

    private static boolean separatesRooms(AcousticTopology topology, BlockPos boundary) {
        Set<AcousticRoomId> rooms = new HashSet<>();
        for (Direction direction : Direction.values()) {
            var room = topology.nightRooms().roomAt(boundary.relative(direction));
            if (room != null) rooms.add(room);
        }
        return rooms.size() >= 2;
    }

    private static ValidationIssue error(String code, String path, BlockPos position, String... arguments) {
        return new ValidationIssue(IssueSeverity.ERROR, "map.acoustic." + code, path, java.util.List.of(arguments),
            position == null ? null : net.methanium.veiled.map.validation.IssueLocation.from(position));
    }
}
