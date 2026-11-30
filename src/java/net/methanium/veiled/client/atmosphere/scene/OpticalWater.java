package net.methanium.veiled.client.atmosphere.scene;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;

final class OpticalWater {
    private OpticalWater() {}

    static int flatHeight(ClientLevel level, BlockPos position, BlockState state, BlockPos.MutableBlockPos neighbor) {
        if (!state.is(Blocks.WATER)) return 0;
        if (Fluids.WATER.isSame(level.getFluidState(position.above()).getType())) return 9;

        int height = state.getFluidState().getAmount();
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (dx == 0 && dz == 0) continue;

                neighbor.set(position.getX() + dx, position.getY(), position.getZ() + dz);
                var chunk = level.getChunkSource().getChunkNow(neighbor.getX() >> 4, neighbor.getZ() >> 4);
                if (chunk == null) return 0;

                var adjacent = chunk.getBlockState(neighbor);
                var fluid = adjacent.getFluidState();
                if (Fluids.WATER.isSame(fluid.getType())) {
                    if (fluid.getAmount() != height || Fluids.WATER.isSame(chunk.getFluidState(neighbor.above()).getType())) {
                        return 0;
                    }
                } else if (!adjacent.isSolid()) {
                    return 0;
                }
            }
        }
        return height;
    }
}
