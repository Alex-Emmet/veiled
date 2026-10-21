package net.methanium.veiled.acoustic;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.validation.MapCompilationException;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.map.validation.IssueLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

/** Resolves logical exterior faces independently of vanilla door facing. */
final class PortalBoundaryCompiler {
    private PortalBoundaryCompiler() {}

    static void resolve(MapDefinition map, AcousticGrid grid, List<PortalDescriptor> portals,
            Function<BlockPos, BlockState> stateAt) {
        if (portals.stream().allMatch(portal -> portal.kind() == PortalKind.TRAPDOOR)) return;
        var separated = NightRoomIndexBuilder.buildAll(grid, new PublishedAcousticGeometry(grid, portals, false));
        Map<AcousticRoomId, Integer> houses = new HashMap<>();
        for (int i = 0; i < map.playerSlots().size(); i++) {
            var house = map.playerSlots().get(i).house();
            if (house == null) continue;
            var room = separated.roomAt(BlockPos.containing(house.x(), house.y(), house.z()));
            if (room != null) houses.putIfAbsent(room, i);
        }
        for (int i = 0; i < portals.size(); i++) {
            var portal = portals.get(i);
            if (portal.kind() == PortalKind.TRAPDOOR) continue;
            var pos = portal.position();
            if (portal.kind() == PortalKind.DOOR) validateDoor(pos, stateAt);
            var face = portal.referenceFace();
            // Resolve both door halves using the lower block.
            var reference = portal.kind() == PortalKind.DOOR && portal.doorHalf() == DoubleBlockHalf.UPPER
                ? pos.below() : pos;
            var frontRoom = separated.roomAt(reference.relative(face));
            var backRoom = separated.roomAt(reference.relative(face.getOpposite()));
            Integer frontSlot = houses.get(frontRoom);
            Integer backSlot = houses.get(backRoom);
            // Prefer the owned room, breaking ties with the lower player-slot index.
            if (frontSlot != null && (backSlot == null || frontSlot < backSlot)) {
                face = face.getOpposite();
            }
            portals.set(i, new PortalDescriptor(pos, portal.kind(), face, portal.medium(), portal.doorHalf()));
        }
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
