package net.methanium.veiled.infrastructure.acoustic.geometry;
import net.methanium.veiled.spatial.geometry.AcousticRoomId;

import net.methanium.veiled.infrastructure.acoustic.runtime.DoorGeometry;
import net.methanium.veiled.infrastructure.acoustic.runtime.TrapdoorGeometry;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
        var houses = houseOwners(map, separated::roomAt);
        for (int i = 0; i < portals.size(); i++)
            portals.set(i, resolvePortal(map, portals.get(i), separated::roomAt, houses, stateAt));
    }

    static Map<AcousticRoomId, Integer> houseOwners(MapDefinition map, Function<BlockPos, AcousticRoomId> rooms) {
        var houses = new HashMap<AcousticRoomId, Integer>();
        for (int i = 0; i < map.playerSlots().size(); i++) {
            var house = map.playerSlots().get(i).house();
            if (house == null) continue;
            var room = rooms.apply(BlockPos.containing(house.x(), house.y(), house.z()));
            if (room != null) houses.putIfAbsent(room, i);
        }
        return houses;
    }

    static PortalDescriptor resolvePortal(MapDefinition map, PortalDescriptor portal,
            Function<BlockPos, AcousticRoomId> separated, Map<AcousticRoomId, Integer> houses,
            Function<BlockPos, BlockState> stateAt) {
        var position = portal.position();
        Direction face = portal.referenceFace();
        if (portal.kind() == PortalKind.TRAPDOOR) {
            var front = separated.apply(position.relative(face));
            var back = separated.apply(position);
            return classified(portal, face, front != null && back != null && !front.equals(back));
        }

        var reference = portal.doorHalf() == DoubleBlockHalf.UPPER ? position.below() : position;
        if (portal.kind() == PortalKind.DOOR) {
            validateDoor(reference, stateAt);
            face = stateAt.apply(reference).getValue(DoorBlock.FACING);
        }
        face = map.kind() == net.methanium.veiled.map.model.MapKind.LOBBY
            ? resolveSpatialFace(reference, face, separated, stateAt)
            : resolveFace(reference, face, separated, houses, stateAt);
        return classified(portal, face, isBoundary(reference, face, separated));
    }

    private static PortalDescriptor classified(PortalDescriptor portal, Direction face, boolean boundary) {
        return new PortalDescriptor(portal.position(), portal.kind(), face, portal.medium(), portal.doorHalf(),
            boundary ? PortalDescriptor.Classification.BOUNDARY : PortalDescriptor.Classification.DECORATIVE,
            portal.closedPanelFace());
    }

    private static boolean isBoundary(BlockPos reference, Direction face, Function<BlockPos, AcousticRoomId> separated) {
        var first = separated.apply(reference.relative(face.getOpposite()));
        var second = separated.apply(reference.relative(face));
        return first != null && second != null && !first.equals(second);
    }
    private static Direction resolveSpatialFace(BlockPos reference, Direction fallback, Function<BlockPos, AcousticRoomId> rooms,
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
            var original = portals.get(i);
            var result = removeIfRedundant(original, rooms::roomAt);
            if (result != original) {
                portals.set(i, result);
                changed = true;
            }
        }
        return changed;
    }

    static PortalDescriptor removeIfRedundant(PortalDescriptor portal, Function<BlockPos, AcousticRoomId> rooms) {
        if (portal.decorative()) return portal;
        if (portal.kind() == PortalKind.DOOR) {
            var lower = portal.doorHalf() == DoubleBlockHalf.UPPER ? portal.position().below() : portal.position();
            if (!sameRoomAcrossBoundary(portal, rooms, lower) || !sameRoomAcrossBoundary(portal, rooms, lower.above())) return portal;
        } else {
            var inside = rooms.apply(portal.position());
            var outside = rooms.apply(portal.position().relative(portal.referenceFace()));
            if (inside == null || !inside.equals(outside)) return portal;
        }
        return classified(portal, portal.referenceFace(), false);
    }

    private static boolean sameRoomAcrossBoundary(PortalDescriptor portal, Function<BlockPos, AcousticRoomId> rooms, BlockPos pos) {
        var interior = rooms.apply(pos.relative(portal.referenceFace().getOpposite()));
        var outside = rooms.apply(pos.relative(portal.referenceFace()));
        return interior != null && interior.equals(outside);
    }

    private static List<BoundaryCandidate> candidates(BlockPos reference, Function<BlockPos, AcousticRoomId> separated,
            Map<AcousticRoomId, Integer> houses) {
        var results = new ArrayList<BoundaryCandidate>();
        for (Direction exterior : Direction.Plane.HORIZONTAL) {
            var interior = separated.apply(reference.relative(exterior.getOpposite()));
            var outside = separated.apply(reference.relative(exterior));
            if (interior == null || outside == null || interior.equals(outside)) continue;
            Integer interiorSlot = houses.get(interior);
            Integer exteriorSlot = houses.get(outside);
            if (interiorSlot == null || exteriorSlot != null && interiorSlot >= exteriorSlot) continue;
            results.add(new BoundaryCandidate(exterior, interior, outside, interiorSlot));
        }
        return results;
    }

    private static Direction resolveFace(BlockPos reference, Direction fallback,
            Function<BlockPos, AcousticRoomId> separated, Map<AcousticRoomId, Integer> houses, Function<BlockPos, BlockState> stateAt) {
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

    static void validateDoor(BlockPos pos, Function<BlockPos, BlockState> stateAt) {
        var state = stateAt.apply(pos);
        if (!(state.getBlock() instanceof DoorBlock)) throw failure("malformed_door", pos);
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
