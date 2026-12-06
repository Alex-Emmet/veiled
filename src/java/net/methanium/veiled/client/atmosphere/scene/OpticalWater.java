package net.methanium.veiled.client.atmosphere.scene;

import net.fabricmc.fabric.api.client.render.fluid.v1.FluidRenderingRegistry;
import net.methanium.veiled.client.atmosphere.RendererContract;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;

final class OpticalWater {
    private OpticalWater() {}

    static int topology(ClientLevel level, BlockPos position, BlockState state, BlockPos.MutableBlockPos neighbor) {
        if (!state.is(Blocks.WATER) || FluidRenderingRegistry.getOverride(Fluids.WATER) != null
                || FluidRenderingRegistry.getOverride(Fluids.FLOWING_WATER) != null) return 0;
        BlockPos bottom = position.below();
        var below = level.getBlockState(bottom);
        if (!below.is(Blocks.WATER) && (!below.getFluidState().isEmpty()
                || !below.isCollisionShapeFullBlock(level, bottom))) return 0;

        int height = columnHeight(state, level.getBlockState(position.above()));
        if (height == 0) return 0;
        int sides = 0;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (dx == 0 && dz == 0) continue;

                neighbor.set(position.getX() + dx, position.getY(), position.getZ() + dz);
                var chunk = level.getChunkSource().getChunkNow(neighbor.getX() >> 4, neighbor.getZ() >> 4);
                if (chunk == null) return 0;

                var adjacent = chunk.getBlockState(neighbor);
                if (adjacent.is(Blocks.WATER)) {
                    if (columnHeight(adjacent, chunk.getBlockState(neighbor.above())) != height) return 0;
                } else {
                    if (!adjacent.getFluidState().isEmpty()) return 0;
                    if (height == 9 && adjacent.isAir()) {
                        if (dx == 0 || dz == 0) {
                            Direction side = dx < 0 ? Direction.WEST : dx > 0 ? Direction.EAST
                                : dz < 0 ? Direction.NORTH : Direction.SOUTH;
                            sides |= 1 << side.get3DDataValue();
                        }
                    } else if (!adjacent.isSolid() || !adjacent.isCollisionShapeFullBlock(level, neighbor)) {
                        return 0;
                    }
                }
            }
        }
        return (height << RendererContract.SCENE_WATER_HEIGHT_SHIFT) | (sides << RendererContract.SCENE_WATER_SIDE_SHIFT);
    }

    private static int columnHeight(BlockState water, BlockState above) {
        if (above.is(Blocks.WATER)) return 9;
        if (!above.getFluidState().isEmpty()) return 0;
        return water.getFluidState().getAmount();
    }
}
