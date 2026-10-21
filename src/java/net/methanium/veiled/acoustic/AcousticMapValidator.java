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
            issues.add(error(failure.getMessage()));
        }
        Map<AcousticRoomId, Integer> houses = new HashMap<>();
        Set<Integer> leakingRooms = boundaryRooms(map, topology);
        for (int i = 0; i < map.playerSlots().size(); i++) {
            var house = map.playerSlots().get(i).house();
            if (house == null) {
                issues.add(error("Player slot " + i + " has no house anchor."));
                continue;
            }
            var pos = BlockPos.containing(house.x(), house.y(), house.z());
            var room = topology.locateRoom(house);
            if (topology.typeAt(pos) != AcousticCellType.AIR || room == null) {
                issues.add(error("Player slot " + i + " house does not resolve to an AIR night room."));
                continue;
            }
            Integer previous = houses.putIfAbsent(room, i);
            if (previous != null) issues.add(error("Player slots " + previous + " and " + i
                + " share the same night room. Check room borders around their houses."));
            if (leakingRooms.contains(room.value())) issues.add(error("Player slot " + i
                + " night room reaches the acoustic map boundary. The house is not fully enclosed by solids, portals or room borders."));
        }
        for (var border : topology.roomBorderPositions()) {
            if (!separatesRooms(topology, border)) issues.add(error("Room border at " + border.toShortString()
                + " does not separate two night rooms. The boundary can probably be bypassed around or above."));
        }
        var entrances = new net.methanium.veiled.acoustic.access.PortalRoomIndex(topology);
        for (var portal : topology.portals()) {
            if (portal.kind() == null || topology.typeAt(portal.position()) != AcousticCellType.PORTAL)
                issues.add(error("Invalid portal at " + portal.position()));
            if (entrances.rooms(portal.position()).isEmpty() && map.playerSlots().stream().anyMatch(slot ->
                    slot.house() != null && BlockPos.containing(slot.house().x(), slot.house().y(), slot.house().z())
                        .distSqr(portal.position()) <= 16)) {
                issues.add(new ValidationIssue(IssueSeverity.WARNING, "map.acoustic.invalid", "acoustics",
                    java.util.List.of("Portal near a house at " + portal.position().toShortString()
                        + " has no associated night rooms and will be unrestricted.")));
            }
        }
        for (int i = 0; i < topology.grid().cellCount(); i++) {
            var grid = topology.grid();
            if (grid.typeAt(i) == AcousticCellType.PORTAL
                    && topology.portalAt(new BlockPos(grid.xAt(i), grid.yAt(i), grid.zAt(i))) == null)
                issues.add(error("Missing portal geometry at " + grid.xAt(i) + ", " + grid.yAt(i) + ", " + grid.zAt(i)));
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

    private static ValidationIssue error(String message) {
        return new ValidationIssue(IssueSeverity.ERROR, "map.acoustic.invalid", "acoustics", java.util.List.of(message));
    }
}
