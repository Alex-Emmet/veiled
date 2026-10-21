package net.methanium.veiled.acoustic;

import java.util.HashSet;
import java.util.List;
import java.util.function.Function;
import net.methanium.veiled.map.MapDefinition;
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
        var houses = new HashSet<AcousticRoomId>();
        for (var slot : map.playerSlots()) {
            if (slot.house() == null) continue;
            var house = slot.house();
            var room = separated.roomAt(BlockPos.containing(house.x(), house.y(), house.z()));
            if (room != null) houses.add(room);
        }
        for (int i = 0; i < portals.size(); i++) {
            var portal = portals.get(i);
            if (portal.kind() == PortalKind.TRAPDOOR) continue;
            var pos = portal.position();
            if (portal.kind() == PortalKind.DOOR) validateDoor(pos, stateAt);
            var face = portal.referenceFace();
            boolean forward = houses.contains(separated.roomAt(pos.relative(face)));
            boolean backward = houses.contains(separated.roomAt(pos.relative(face.getOpposite())));
            if (forward && backward && !separated.roomAt(pos.relative(face)).equals(
                    separated.roomAt(pos.relative(face.getOpposite())))) throw new IllegalArgumentException(
                "Ambiguous entrance between owned rooms at " + pos + ". Use separate entrances and a shared room.");
            if (forward) face = face.getOpposite();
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
            throw new IllegalArgumentException("Malformed door assembly at " + pos);
    }
}
