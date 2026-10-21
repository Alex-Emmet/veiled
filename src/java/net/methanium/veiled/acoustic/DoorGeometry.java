package net.methanium.veiled.acoustic;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;

public final class DoorGeometry {
    private DoorGeometry() {}

    /** Select facing by the closed collision plate, preserving half, hinge and material properties. */
    public static BlockState boundaryState(BlockState state, Direction exterior) {
        if (!(state.getBlock() instanceof DoorBlock) || !exterior.getAxis().isHorizontal())
            throw new IllegalArgumentException("Doors require a horizontal exterior face");
        var closed = state.setValue(DoorBlock.OPEN, false);
        for (var facing : Direction.Plane.HORIZONTAL) {
            var candidate = closed.setValue(DoorBlock.FACING, facing);
            if (blockedFace(candidate) == exterior) return candidate;
        }
        throw new IllegalArgumentException("Door collision cannot represent boundary " + exterior);
    }

    public static Direction blockedFace(BlockState state) {
        var shape = state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        if (shape.isEmpty()) throw new IllegalArgumentException("Door has no collision plate");
        var bounds = shape.bounds();
        if (bounds.maxX <= 3.0 / 16) return Direction.WEST;
        if (bounds.minX >= 13.0 / 16) return Direction.EAST;
        if (bounds.maxZ <= 3.0 / 16) return Direction.NORTH;
        if (bounds.minZ >= 13.0 / 16) return Direction.SOUTH;
        throw new IllegalArgumentException("Door collision is not a boundary plate");
    }
}
