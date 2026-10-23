package net.methanium.veiled.acoustic;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;

public final class DoorGeometry {
    private DoorGeometry() {}

    /** Checks the closed collision axis without changing the state or requiring a particular side. */
    public static boolean closesBoundaryAxis(BlockState state, Direction referenceFace) {
        if (!(state.getBlock() instanceof DoorBlock)) return false;
        if (!referenceFace.getAxis().isHorizontal()) return false;
        var closed = state.setValue(DoorBlock.OPEN, false);
        return blockedFace(closed).getAxis() == referenceFace.getAxis();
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
