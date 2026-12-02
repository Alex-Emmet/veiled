package net.methanium.veiled.infrastructure.acoustic.compilation;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellType;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellSource;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticPageKey;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopologyPage;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.spatial.geometry.AcousticRoomId;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.geometry.NightRoomIndex;
import net.methanium.veiled.infrastructure.acoustic.geometry.PortalDescriptor;
import net.methanium.veiled.infrastructure.acoustic.geometry.PortalKind;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.methanium.veiled.map.validation.ValidationReport;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

public final class AcousticMapValidator {
    private record House(int slot, BlockPos position, AcousticRoomId room) {}

    public ValidationReport validate(MapDefinition map, AcousticTopology topology) {
        return validate(map, topology, new IoCancellation()::check);
    }

    public ValidationReport validate(MapDefinition map, AcousticTopology topology, Runnable checkpoint) {
        var issues = new ArrayList<ValidationIssue>();
        try {
            if (!topology.paged()) topology.publishedGeometry().validateRooms(topology.nightRooms(), checkpoint);
        } catch (IllegalArgumentException failure) {
            net.methanium.veiled.Veiled.LOGGER.warn("Invalid published acoustic geometry for {}@{}", map.id(), map.revision(), failure);
            issues.add(error("geometry_invalid", "acoustics", null));
        }
        Map<AcousticRoomId, Integer> houses = new HashMap<>();
        var houseAnchors = new ArrayList<House>();

        for (int i = 0; i < map.playerSlots().size(); i++) {
            var house = map.playerSlots().get(i).house();
            if (house == null) {
                issues.add(error("house_anchor_missing", "player_slots[" + i + "].house", null, Integer.toString(i)));
                continue;
            }
            var pos = BlockPos.containing(house.x(), house.y(), house.z());
            var room = topology.locateRoom(house);
            if (typeOnWorker(topology, pos) != AcousticCellType.AIR || room == null) {
                issues.add(error("house_room_invalid", "acoustics.houses", pos, Integer.toString(i)));
                continue;
            }
            houseAnchors.add(new House(i, pos, room));
            Integer previous = houses.putIfAbsent(room, i);
            if (previous != null) issues.add(error("shared_house_room", "acoustics.houses", pos,
                Integer.toString(previous), Integer.toString(i)));
        }
        var leakingRooms = boundaryRooms(map, topology, houses.keySet(), checkpoint);
        for (var house : houseAnchors) {
            if (!leakingRooms.contains(house.room().value())) continue;
            issues.add(error("house_room_leak", "acoustics.houses", house.position(), Integer.toString(house.slot())));
            net.methanium.veiled.Veiled.LOGGER.warn("Acoustic house leak for {}@{}: slot={}, anchor={}, room={}",
                map.id(), map.revision(), house.slot(), house.position().toShortString(), house.room());
        }
        topology.forEachPublishedBorder(checkpoint, border -> {
            if (!separatesRooms(topology, border)) issues.add(error("ineffective_room_border", "acoustics.borders", border));
        });
        var entrances = topology.portalRooms();
        var portalCount = new long[1];
        topology.forEachPortal(checkpoint, portal -> {
            portalCount[0]++;
            if (portal.kind() == null || typeOnWorker(topology, portal.position()) != AcousticCellType.PORTAL)
                issues.add(error("invalid_portal", "acoustics.portals", portal.position()));
            var connected = entrances.roomsOnWorker(portal);
            if (connected.isEmpty()) issues.add(error("orphan_portal", "acoustics.portals", portal.position()));
            var inside = topology.roomOnWorker(portal.position());
            var outside = topology.roomOnWorker(portal.position().relative(portal.referenceFace()));
            // Decorative doors do not divide rooms, so resolving distinct door sides would reject them.
            if (portal.kind() == PortalKind.DOOR && portal.doorHalf() != null && !portal.decorative()) {
                try {
                    var sides = doorSides(topology, portal);
                    inside = sides.interior();
                    outside = sides.exterior();
                } catch (IllegalArgumentException | IllegalStateException invalidDoorRooms) {
                    issues.add(error("malformed_door", "acoustics.portals", portal.position()));
                }
            }
            if (!portal.decorative() && connected.stream().anyMatch(houses::containsKey)) {
                // Door halves share one logical entrance. One half can face solid blocks.
                if (connected.size() != 2 || inside == null || outside == null || inside.equals(outside)
                        || portal.kind() != PortalKind.TRAPDOOR && !houses.containsKey(inside)) {
                    issues.add(error("invalid_entrance_boundary", "acoustics.portals", portal.position()));
                    net.methanium.veiled.Veiled.LOGGER.warn(
                        "Invalid acoustic entrance for {}@{}: position={}, kind={}, half={}, classification={}, face={}, cellRoom={}, faceRoom={}, connectedRooms={}, ownedSlots={}",
                        map.id(), map.revision(), portal.position().toShortString(), portal.kind(), portal.doorHalf(),
                        portal.classification(), portal.referenceFace(), inside, outside, connected, houses);
                }
            }
            if (map.kind() == net.methanium.veiled.map.model.MapKind.LOBBY && !portal.decorative()
                    && (connected.size() != 2 || inside == null || outside == null || inside.equals(outside)))
                issues.add(error("invalid_entrance_boundary", "acoustics.portals", portal.position()));
            if (portal.kind() == PortalKind.DOOR) {
                var half = portal.doorHalf();
                var other = half == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER
                    ? topology.portalOnWorker(portal.position().below()) : topology.portalOnWorker(portal.position().above());
                // Keep checking that both halves form one door; only boundary doors have room-side cells to validate.
                if (half == null || other == null || other.kind() != PortalKind.DOOR || other.doorHalf() == half
                        || other.referenceFace() != portal.referenceFace()
                        || other.closedPanelFace() != portal.closedPanelFace()
                        || other.classification() != portal.classification()
                        || portal.closedPanelFace() == null
                        || !portal.decorative()
                            && (!DoorRoomSidesCellMatches(topology, portal) || !DoorRoomSidesCellMatches(topology, other)))
                    issues.add(error("malformed_door", "acoustics.portals", portal.position(),
                        Integer.toString(portal.position().getX()), Integer.toString(portal.position().getY()),
                        Integer.toString(portal.position().getZ())));
                if (!portal.decorative() && connected.stream().anyMatch(houses::containsKey) && !validDoorPair(topology, portal))
                    issues.add(error("malformed_door", "acoustics.portals", portal.position(),
                        Integer.toString(portal.position().getX()), Integer.toString(portal.position().getY()),
                        Integer.toString(portal.position().getZ())));
            }
        });
        for (int i = 0; !topology.paged() && i < topology.grid().cellCount(); i++) {
            var grid = topology.grid();
            if (grid.typeAt(i) == AcousticCellType.PORTAL
                    && topology.portalOnWorker(new BlockPos(grid.xAt(i), grid.yAt(i), grid.zAt(i))) == null)
                issues.add(error("portal_geometry_missing", "acoustics.portals", new BlockPos(grid.xAt(i), grid.yAt(i), grid.zAt(i))));
        }
        net.methanium.veiled.Veiled.LOGGER.info("Acoustic validation for {}@{}: houses={}, portals={}, issues={}",
            map.id(), map.revision(), houses.size(), portalCount[0], issues.size());
        for (var issue : issues)
            net.methanium.veiled.Veiled.LOGGER.warn("Acoustic validation issue for {}@{}: {}",
                map.id(), map.revision(), issue.diagnostic());
        return new ValidationReport(issues);
    }

    private static net.methanium.veiled.infrastructure.acoustic.access.DoorRoomSides doorSides(
            AcousticTopology topology, PortalDescriptor portal) {
        return net.methanium.veiled.infrastructure.acoustic.access.DoorRoomSides.resolveOnWorker(topology,
            portal.doorHalf() == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER
                ? portal.position().below() : portal.position());
    }

    private static boolean validDoorPair(AcousticTopology topology, PortalDescriptor portal) {
        if (portal.doorHalf() == null) return false;
        BlockPos otherPos = portal.doorHalf() == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER
            ? portal.position().below() : portal.position().above();
        var other = topology.portalOnWorker(otherPos);
        if (other == null || other.kind() != PortalKind.DOOR || other.doorHalf() == portal.doorHalf()
                || other.referenceFace() != portal.referenceFace()) return false;
        try {
            var sides = doorSides(topology, portal);
            return sides.interior() != null && sides.exterior() != null;
        } catch (IllegalArgumentException | IllegalStateException malformed) { return false; }
    }

    private static boolean DoorRoomSidesCellMatches(AcousticTopology topology, PortalDescriptor portal) {
        try {
            var sides = doorSides(topology, portal);
            var expected = portal.closedPanelFace() == portal.referenceFace() ? sides.interior() : sides.exterior();
            return expected.equals(topology.roomOnWorker(portal.position()));
        } catch (IllegalArgumentException | IllegalStateException malformed) { return false; }
    }

    private static Set<Long> boundaryRooms(MapDefinition map, AcousticTopology topology, Set<AcousticRoomId> houseRooms,
            Runnable checkpoint) {
        var leaks = new HashSet<Long>();
        if (houseRooms.isEmpty()) return leaks;

        if (topology.paged()) {
            try {
                for (long ordinal = 0; ordinal < topology.pageCount(); ordinal++) {
                    checkpoint.run();
                    var page = topology.page(ordinal);
                    for (int cell = 0; cell < AcousticPageKey.CELL_COUNT; cell++) {
                        long room = page.roomAt(cell);
                        if (room == AcousticTopologyPage.NO_ROOM || !houseRooms.contains(new AcousticRoomId(room))) continue;
                        var faces = page.blockedFacesAt(cell);
                        if (reachesBoundary(map, topology, page.key().position(cell), faces)) leaks.add(room);
                    }
                }
            } catch (java.io.IOException failure) {
                throw new java.io.UncheckedIOException(failure);
            }
            return leaks;
        }

        var grid = topology.grid();
        for (int index = 0; index < grid.cellCount(); index++) {
            if ((index & 4095) == 0) checkpoint.run();
            long room = topology.nightRooms().roomAtIndex(index);
            if (room == NightRoomIndex.NO_ROOM || !houseRooms.contains(new AcousticRoomId(room))) continue;
            var position = new BlockPos(grid.xAt(index), grid.yAt(index), grid.zAt(index));
            if (reachesBoundary(map, topology, position, topology.publishedGeometry().blockedFacesAt(index))) leaks.add(room);
        }
        return leaks;
    }

    private static boolean reachesBoundary(MapDefinition map, AcousticTopology topology, BlockPos position,
            net.methanium.veiled.infrastructure.acoustic.geometry.FaceMask faces) {
        for (Direction direction : Direction.values()) {
            if (faces.blocks(direction)) continue;
            var neighbor = position.relative(direction);
            if (!topology.bounds().contains(neighbor.getX(), neighbor.getY(), neighbor.getZ())
                    || !map.playArea().contains(neighbor.getX(), neighbor.getZ())) return true;
        }
        return false;
    }

    private static AcousticCellType typeOnWorker(AcousticTopology topology, BlockPos position) {
        return ((AcousticCellSource.Ready) topology.sampleOnWorker(position)).type();
    }

    private static boolean separatesRooms(AcousticTopology topology, BlockPos boundary) {
        Set<AcousticRoomId> rooms = new HashSet<>();
        for (Direction direction : Direction.values()) {
            var room = topology.roomOnWorker(boundary.relative(direction));
            if (room != null) rooms.add(room);
        }
        return rooms.size() >= 2;
    }

    private static ValidationIssue error(String code, String path, BlockPos position, String... arguments) {
        return new ValidationIssue(IssueSeverity.ERROR, "map.acoustic." + code, path, java.util.List.of(arguments),
            position == null ? null : net.methanium.veiled.map.validation.IssueLocation.from(position));
    }
}
