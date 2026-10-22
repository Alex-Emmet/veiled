package net.methanium.veiled.navigation;

import net.methanium.veiled.block.VeiledBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.CarpetBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.SignBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;

/** Simplified collision interpretation used only by navigation. */
public final class NavigationBlockPolicy {
    public enum Kind { AIR, CARPET, SOLID, HAZARD, DOOR }
    private NavigationBlockPolicy() {}

    public static Kind classify(BlockGetter world, BlockPos pos, BlockState state) {
        if (state.isAir() || state.is(VeiledBlocks.ROOM_BORDER) || state.getBlock() instanceof SignBlock) return Kind.AIR;
        if (!state.getFluidState().isEmpty() || NavigationHazards.isHazard(state)) return Kind.HAZARD;
        if (state.getBlock() instanceof CarpetBlock) return Kind.CARPET;
        if (state.getBlock() instanceof DoorBlock door && door.type().canOpenByHand()) return Kind.DOOR;
        if (state.getCollisionShape(world, pos, CollisionContext.empty()).isEmpty()) return Kind.AIR;
        return Kind.SOLID;
    }
}
