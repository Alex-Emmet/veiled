package net.methanium.veiled.infrastructure.navigation.geometry;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import net.methanium.veiled.block.VeiledBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.CarpetBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.SignBlock;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;

/** Simplified collision interpretation used only by navigation. */
public final class NavigationBlockPolicy {
    public enum Kind { AIR, CARPET, SOLID, HAZARD, DOOR, TRAPDOOR, LADDER }
    private NavigationBlockPolicy() {}

    public static boolean climbable(BlockState state, BlockState below) {
        if (state.getBlock() instanceof LadderBlock) return true;
        // A trapdoor immediately above a ladder continues its climbable volume.
        // Collision checks still use the open panel, and closed wooden caps require access.
        return state.getBlock() instanceof TrapDoorBlock && below != null && below.getBlock() instanceof LadderBlock
            && (state.getValue(TrapDoorBlock.OPEN) || state.is(BlockTags.WOODEN_TRAPDOORS));
    }

    public static Kind classify(BlockGetter world, BlockPos pos, BlockState state) {
        if (state.isAir() || state.is(VeiledBlocks.ROOM_BORDER) || state.getBlock() instanceof SignBlock) return Kind.AIR;
        if (state.getBlock() instanceof LadderBlock) return Kind.LADDER;
        if (state.getBlock() instanceof TrapDoorBlock) return Kind.TRAPDOOR;
        if (!state.getFluidState().isEmpty() || NavigationHazards.isHazard(state)) return Kind.HAZARD;
        if (state.getBlock() instanceof CarpetBlock) return Kind.CARPET;
        if (state.getBlock() instanceof DoorBlock door && door.type().canOpenByHand()) return Kind.DOOR;
        if (state.getCollisionShape(world, pos, CollisionContext.empty()).isEmpty()) return Kind.AIR;
        return Kind.SOLID;
    }
}
