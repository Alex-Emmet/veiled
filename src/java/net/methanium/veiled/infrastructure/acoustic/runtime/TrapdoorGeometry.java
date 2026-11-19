package net.methanium.veiled.infrastructure.acoustic.runtime;

import net.methanium.veiled.infrastructure.acoustic.geometry.FaceMask;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;

public final class TrapdoorGeometry {
    private TrapdoorGeometry() {}

    public static Direction blockedFace(BlockState state) {
        if (!(state.getBlock() instanceof TrapDoorBlock)) throw new IllegalArgumentException("Block is not a trapdoor");
        if (!state.getValue(TrapDoorBlock.OPEN))
            return state.getValue(TrapDoorBlock.HALF) == Half.BOTTOM ? Direction.DOWN : Direction.UP;
        // In 26.3 the NORTH shape is the plate at z=13/16..1, on the south face.
        return state.getValue(TrapDoorBlock.FACING).getOpposite();
    }

    public static AcousticMedium medium(BlockState state) {
        return state.getValue(TrapDoorBlock.WATERLOGGED) ? AcousticMedium.WATER : AcousticMedium.AIR;
    }

    public static BlockState boundaryState(BlockState state, Direction face) {
        if (face.getAxis().isVertical()) return state.setValue(TrapDoorBlock.OPEN, false)
            .setValue(TrapDoorBlock.HALF, face == Direction.UP ? Half.TOP : Half.BOTTOM);
        return state.setValue(TrapDoorBlock.OPEN, true).setValue(TrapDoorBlock.FACING, face.getOpposite());
    }

    public static FaceMask blockedFaces(BlockState state) {
        return FaceMask.blocking(blockedFace(state));
    }
}
