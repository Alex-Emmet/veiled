package net.methanium.veiled.map;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.util.Mth;
import net.methanium.veiled.server.VeiledOperationException;

/** Resolves terrain colors on the server thread without loading chunks. */
public final class CartographyBlockColorSampler {
    public int sampleSurface(ServerLevel level, int x, int z) {
        requireLoaded(level, x, z);
        int y = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1;
        if (y < level.getMinY()) throw VeiledOperationException.translated("screen.veiled.cartography.terrain_no_color");
        return colorAt(level, new BlockPos(x, y, z));
    }

    public int sampleBelow(ServerLevel level, double x, double feetY, double z) {
        int blockX = Mth.floor(x), blockZ = Mth.floor(z);
        requireLoaded(level, blockX, blockZ);
        int startY = Math.min(Mth.floor(feetY - 0.01), level.getMaxY() - 1);
        for (int y = startY; y >= level.getMinY(); y--) {
            BlockPos position = new BlockPos(blockX, y, blockZ);
            if (!level.getBlockState(position).isAir()) return colorAt(level, position);
        }
        throw VeiledOperationException.translated("screen.veiled.cartography.terrain_no_color");
    }

    private int colorAt(ServerLevel level, BlockPos position) {
        BlockState state = level.getBlockState(position);
        MapColor color = state.getMapColor(level, position);
        if (color == MapColor.NONE) throw VeiledOperationException.translated("screen.veiled.cartography.terrain_no_color");
        return 0xFF000000 | color.col & 0x00FFFFFF;
    }

    private static void requireLoaded(ServerLevel level, int x, int z) {
        if (!level.getChunkSource().hasChunk(x >> 4, z >> 4))
            throw VeiledOperationException.translated("screen.veiled.cartography.terrain_unloaded");
    }
}
