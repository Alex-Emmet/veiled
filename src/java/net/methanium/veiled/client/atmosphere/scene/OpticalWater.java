package net.methanium.veiled.client.atmosphere.scene;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

final class OpticalWater {
    private OpticalWater() {}

    static int flatHeight(ClientLevel level, BlockPos position, BlockState state, BlockPos.MutableBlockPos neighbor) {
        if (!state.is(Blocks.WATER)) return 0;
        BlockPos bottom = position.below();
        var below = level.getBlockState(bottom);
        if (!below.is(Blocks.WATER) && !below.isCollisionShapeFullBlock(level, bottom)) return 0;

        int height = columnHeight(state, level.getBlockState(position.above()));
        if (height == 0) return 0;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (dx == 0 && dz == 0) continue;

                neighbor.set(position.getX() + dx, position.getY(), position.getZ() + dz);
                var chunk = level.getChunkSource().getChunkNow(neighbor.getX() >> 4, neighbor.getZ() >> 4);
                if (chunk == null) return 0;

                var adjacent = chunk.getBlockState(neighbor);
                if (adjacent.is(Blocks.WATER)) {
                    if (columnHeight(adjacent, chunk.getBlockState(neighbor.above())) != height) return 0;
                } else if (!adjacent.isCollisionShapeFullBlock(level, neighbor)) {
                    return 0;
                }
            }
        }
        return height;
    }

    private static int columnHeight(BlockState water, BlockState above) {
        if (above.is(Blocks.WATER)) return 9;
        if (!above.getFluidState().isEmpty()) return 0;
        return water.getFluidState().getAmount();
    }
}
