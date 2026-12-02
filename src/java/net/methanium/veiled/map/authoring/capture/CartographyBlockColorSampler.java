package net.methanium.veiled.map.authoring.capture;

import net.methanium.veiled.server.runtime.*;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.util.Mth;
import net.methanium.veiled.server.runtime.VeiledOperationException;

/** Resolves terrain colors on the server thread without loading chunks. */
public final class CartographyBlockColorSampler {
    private record TerrainColor(int color, int height) {}

    public int sampleSurface(ServerLevel level, int x, int z) {
        return sample(level, x, z, level.getMaxY() - 1);
    }

    public int sampleBelow(ServerLevel level, double x, double feetY, double z) {
        int blockX = Mth.floor(x), blockZ = Mth.floor(z);
        int startY = Math.min(Mth.floor(feetY - 0.01), level.getMaxY() - 1);
        return sample(level, blockX, blockZ, startY);
    }

    private int sample(ServerLevel level, int x, int z, int maxY) {
        requireLoaded(level, x, z);
        TerrainColor terrain = columnColor(level, x, z, maxY);
        if (terrain == null) throw VeiledOperationException.translated("screen.veiled.cartography.terrain_no_color");

        // Compare northward heights, not brush order, so separate strokes shade consistently.
        TerrainColor north = level.getChunkSource().hasChunk(x >> 4, (z - 1) >> 4)
            ? columnColor(level, x, z - 1, maxY) : null;
        double brightness = north == null ? 1 : 1 + Mth.clamp(terrain.height() - north.height(), -2, 2) * 0.12;
        int color = terrain.color();
        int red = Math.min(255, (int) (((color >> 16) & 255) * brightness));
        int green = Math.min(255, (int) (((color >> 8) & 255) * brightness));
        int blue = Math.min(255, (int) ((color & 255) * brightness));
        return 0xFF000000 | red << 16 | green << 8 | blue;
    }

    private TerrainColor columnColor(ServerLevel level, int x, int z, int maxY) {
        int startY = Math.min(maxY, level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1);
        for (int y = startY; y >= level.getMinY(); y--) {
            BlockPos position = new BlockPos(x, y, z);
            var state = level.getBlockState(position);
            if (state.isAir()) continue;
            MapColor color = state.getMapColor(level, position);
            // Colored partial blocks use their own color. Decorations without one reveal the block below.
            if (color != MapColor.NONE) return new TerrainColor(color.col, y);
        }
        return null;
    }

    private static void requireLoaded(ServerLevel level, int x, int z) {
        if (!level.getChunkSource().hasChunk(x >> 4, z >> 4))
            throw VeiledOperationException.translated("screen.veiled.cartography.terrain_unloaded");
    }
}
