package net.methanium.veiled.infrastructure.acoustic.geometry;
import net.methanium.veiled.spatial.geometry.AcousticRoomId;

import net.methanium.veiled.infrastructure.acoustic.runtime.DoorGeometry;
import net.methanium.veiled.infrastructure.acoustic.runtime.TrapdoorGeometry;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.validation.IssueLocation;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.map.validation.MapCompilationException;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

/** Resolves logical exterior faces independently of vanilla door facing. */
final class PortalBoundaryCompiler {
    private PortalBoundaryCompiler() {}

    private record BoundaryCandidate(Direction exterior, AcousticRoomId interiorRoom,
            AcousticRoomId exteriorRoom, int owningSlot) {}

    static void resolve(MapDefinition map, AcousticGrid grid, List<PortalDescriptor> portals,
            Function<BlockPos, BlockState> stateAt) {
        if (portals.isEmpty()) return;

        var separated = NightRoomIndexBuilder.buildAll(grid, new PublishedAcousticGeometry(grid, portals, false));
        Map<AcousticRoomId, Integer> houses = new HashMap<>();
        for (int i = 0; i < map.playerSlots().size(); i++) {
            var house = map.playerSlots().get(i).house();
            if (house == null) continue;
            var room = separated.roomAt(BlockPos.containing(house.x(), house.y(), house.z()));
            if (room != null) houses.putIfAbsent(room, i);
        }

        Map<BlockPos, Direction> doorFaces = new HashMap<>();
        Set<BlockPos> validatedDoors = new HashSet<>();
        for (int i = 0; i < portals.size(); i++) {
            var portal = portals.get(i);
            BlockPos pos = portal.position();
            if (portal.kind() == PortalKind.TRAPDOOR) {
                var frontRoom = separated.roomAt(pos.relative(portal.referenceFace()));
                var backRoom = separated.roomAt(pos);
                boolean boundary = frontRoom != null && backRoom != null && !frontRoom.equals(backRoom);
                portals.set(i, new PortalDescriptor(pos, portal.kind(), portal.referenceFace(), portal.medium(),
                    portal.doorHalf(), boundary ? PortalDescriptor.Classification.BOUNDARY
                        : PortalDescriptor.Classification.DECORATIVE, portal.closedPanelFace()));
                continue;
            }
            BlockPos reference = portal.kind() == PortalKind.DOOR
                    && portal.doorHalf() == DoubleBlockHalf.UPPER ? pos.below() : pos;
            if (portal.kind() == PortalKind.DOOR && validatedDoors.add(reference)) validateDoor(reference, stateAt);

            Direction face;
            boolean boundary;
            if (portal.kind() == PortalKind.DOOR) {
                face = doorFaces.get(reference);
                if (face == null) {
                    face = map.kind() == net.methanium.veiled.map.model.MapKind.LOBBY
                        ? resolveSpatialFace(reference, portal.referenceFace(), separated, stateAt)
                        : resolveFace(reference, portal.referenceFace(), separated, houses, stateAt);
                    doorFaces.put(reference, face);
                }
                boundary = isBoundary(reference, face, separated);
            } else {
                face = map.kind() == net.methanium.veiled.map.model.MapKind.LOBBY
                    ? resolveSpatialFace(pos, portal.referenceFace(), separated, stateAt)
                    : resolveFace(pos, portal.referenceFace(), separated, houses, stateAt);
                boundary = isBoundary(pos, face, separated);
            }
            portals.set(i, new PortalDescriptor(pos, portal.kind(), face, portal.medium(), portal.doorHalf(),
                    boundary ? PortalDescriptor.Classification.BOUNDARY : PortalDescriptor.Classification.DECORATIVE,
                    portal.closedPanelFace()));
        }
    }

    private static boolean isBoundary(BlockPos reference, Direction face, NightRoomIndex separated) {
        var first = separated.roomAt(reference.relative(face.getOpposite()));
        var second = separated.roomAt(reference.relative(face));
        return first != null && second != null && !first.equals(second);
    }
    private static Direction resolveSpatialFace(BlockPos reference, Direction fallback, NightRoomIndex rooms,
            Function<BlockPos, BlockState> stateAt) {
        var candidates = new ArrayList<Direction>();
        for (var direction : List.of(Direction.EAST, Direction.SOUTH)) {
            if (!isBoundary(reference, direction, rooms)) continue;
            var state = stateAt.apply(reference);
            if (state.getBlock() instanceof DoorBlock && !DoorGeometry.closesBoundaryAxis(state, direction)) continue;
            candidates.add(direction);
        }
        if (candidates.size() > 1) throw failure("ambiguous_entrance_axis", reference);
        if (candidates.isEmpty()) return fallback;
        var direction = candidates.getFirst();
        return direction.getAxis() == fallback.getAxis() ? fallback : direction;
    }

    static boolean removeRedundantBoundaries(List<PortalDescriptor> portals, NightRoomIndex rooms) {
        boolean changed = false;
        for (int i = 0; i < portals.size(); i++) {
            var portal = portals.get(i);
            if (portal.decorative()) continue;
            if (portal.kind() == PortalKind.DOOR) {
                BlockPos lower = portal.doorHalf() == DoubleBlockHalf.UPPER ? portal.position().below() : portal.position();
                BlockPos upper = lower.above();
                if (!sameRoomAcrossBoundary(portal, rooms, lower) || !sameRoomAcrossBoundary(portal, rooms, upper)) continue;
            } else {
                var inside = rooms.roomAt(portal.position());
                var outside = rooms.roomAt(portal.position().relative(portal.referenceFace()));
                if (inside == null || !inside.equals(outside)) continue;
            }
            portals.set(i, new PortalDescriptor(portal.position(), portal.kind(), portal.referenceFace(),
                portal.medium(), portal.doorHalf(), PortalDescriptor.Classification.DECORATIVE, portal.closedPanelFace()));
            changed = true;
        }
        return changed;
    }

    private static boolean sameRoomAcrossBoundary(PortalDescriptor portal, NightRoomIndex rooms, BlockPos pos) {
        var interior = rooms.roomAt(pos.relative(portal.referenceFace().getOpposite()));
        var outside = rooms.roomAt(pos.relative(portal.referenceFace()));
        return interior != null && interior.equals(outside);
    }

    private static List<BoundaryCandidate> candidates(BlockPos reference, NightRoomIndex separated,
            Map<AcousticRoomId, Integer> houses) {
        var results = new ArrayList<BoundaryCandidate>();
        for (Direction exterior : Direction.Plane.HORIZONTAL) {
            var interior = separated.roomAt(reference.relative(exterior.getOpposite()));
            var outside = separated.roomAt(reference.relative(exterior));
            if (interior == null || outside == null || interior.equals(outside)) continue;
            Integer interiorSlot = houses.get(interior);
            Integer exteriorSlot = houses.get(outside);
            if (interiorSlot == null || exteriorSlot != null && interiorSlot >= exteriorSlot) continue;
            results.add(new BoundaryCandidate(exterior, interior, outside, interiorSlot));
        }
        return results;
    }

    private static Direction resolveFace(BlockPos reference, Direction fallback,
            NightRoomIndex separated, Map<AcousticRoomId, Integer> houses, Function<BlockPos, BlockState> stateAt) {
        var possible = candidates(reference, separated, houses);
        if (possible.size() == 1) return possible.getFirst().exterior();
        if (possible.size() > 1) {
            // Trapdoor jamb cells can belong to different rooms. Their physical panels
            // still identify the wall's axis, independently of the door's facing.
            var framed = possible.stream().filter(candidate -> trapdoorFrame(reference, candidate.exterior(), stateAt)).toList();
            if (framed.size() == 1) return framed.getFirst().exterior();
            throw failure("ambiguous_entrance_axis", reference);
        }
        // A door beside a house is not necessarily an entrance. Decorative doors and
        // doors with both sides in the same room have no exterior boundary to resolve.
        return fallback;
    }

    private static boolean trapdoorFrame(BlockPos reference, Direction exterior, Function<BlockPos, BlockState> stateAt) {
        var side = exterior.getClockWise();
        for (var jamb : List.of(side, side.getOpposite())) for (int y = 0; y <= 1; y++) {
            var state = stateAt.apply(reference.relative(jamb).above(y));
            if (!(state.getBlock() instanceof TrapDoorBlock) || !state.getValue(TrapDoorBlock.OPEN)
                    || TrapdoorGeometry.blockedFace(state).getAxis() != exterior.getAxis()) return false;
        }
        return true;
    }

    private static void validateDoor(BlockPos pos, Function<BlockPos, BlockState> stateAt) {
        var state = stateAt.apply(pos);
        var half = state.getValue(DoorBlock.HALF);
        var other = stateAt.apply(half == DoubleBlockHalf.LOWER ? pos.above() : pos.below());
        if (other.getBlock() != state.getBlock() || other.getValue(DoorBlock.HALF) == half
                || other.getValue(DoorBlock.FACING) != state.getValue(DoorBlock.FACING)
                || other.getValue(DoorBlock.HINGE) != state.getValue(DoorBlock.HINGE)
                || other.getValue(DoorBlock.OPEN) != state.getValue(DoorBlock.OPEN)
                || other.getValue(DoorBlock.POWERED) != state.getValue(DoorBlock.POWERED))
            throw failure("malformed_door", pos);
    }

    static MapCompilationException failure(String code, BlockPos pos) {
        return new MapCompilationException(new ValidationIssue(IssueSeverity.ERROR, "map.acoustic." + code,
            "acoustics.portals", List.of(Integer.toString(pos.getX()), Integer.toString(pos.getY()),
                Integer.toString(pos.getZ())), IssueLocation.from(pos)));
    }
}
