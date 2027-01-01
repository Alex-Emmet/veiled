package net.methanium.veiled.infrastructure.navigation.geometry;

import java.util.List;
import net.methanium.veiled.block.VeiledBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CarpetBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.SignBlock;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;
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

    /** Water one block deep, which a player can wade through with their head above it. */
    public static boolean shallow(BlockGetter world, BlockPos pos, BlockState state) {
        return state.getFluidState().getType().isSame(Fluids.WATER) && !state.is(Blocks.BUBBLE_COLUMN)
            && world.getFluidState(pos.above()).isEmpty() && world.getFluidState(pos.below()).isEmpty();
    }

    public static Kind classify(BlockGetter world, BlockPos pos, BlockState state) {
        if (state.isAir() || state.is(VeiledBlocks.ROOM_BORDER) || state.getBlock() instanceof SignBlock) return Kind.AIR;
        if ((!state.getFluidState().isEmpty() && !shallow(world, pos, state)) || NavigationHazards.isHazard(state))
            return Kind.HAZARD;
        if (state.getBlock() instanceof LadderBlock) return Kind.LADDER;
        if (state.getBlock() instanceof TrapDoorBlock) return Kind.TRAPDOOR;
        if (state.getBlock() instanceof CarpetBlock) return Kind.CARPET;
        if (state.getBlock() instanceof DoorBlock) return Kind.DOOR;
        if (state.getCollisionShape(world, pos, CollisionContext.empty()).isEmpty()) return Kind.AIR;
        return Kind.SOLID;
    }

    public static List<AABB> collisionBoxes(BlockGetter world, BlockPos pos, BlockState state, Kind kind) {
        return switch (kind) {
            case AIR, CARPET, LADDER -> List.of();
            case HAZARD -> List.of(new AABB(pos));
            default -> {
                if (kind == Kind.DOOR) state = state.setValue(DoorBlock.OPEN, true);
                if (kind == Kind.TRAPDOOR && state.is(BlockTags.WOODEN_TRAPDOORS))
                    state = state.setValue(TrapDoorBlock.OPEN, true);
                yield state.getCollisionShape(world, pos, CollisionContext.empty()).toAabbs().stream()
                    .map(box -> box.move(pos)).toList();
            }
        };
    }
}
