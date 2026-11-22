package net.methanium.veiled.map.validation;

import java.util.HashSet;
import java.util.Set;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;

public final class TerrainProbe {
    private static final double BODY_RADIUS = 0.3;
    private static final double COLLISION_EPSILON = 1.0E-7;

    private TerrainProbe() {}

    static AABB terrainSearch(PositionRegion position) {
        return horizontalBox(position.x(), position.y() - 4, position.z(), position.y() + 5);
    }

    static AABB standingBody(double x, double y, double z) {
        return horizontalBox(x, y + 0.01, z, y + 1.8);
    }

    static Set<Long> terrainSearchChunks(AABB search) {
        return chunks(search, 0, 0);
    }

    public static Set<Long> validationChunks(PositionRegion position) {
        return chunks(terrainSearch(position), COLLISION_EPSILON, 1);
    }

    public static Set<Long> standingChunks(PositionRegion position) {
        // Minecraft's BlockCollisions cursor expands each side by epsilon and one block.
        return chunks(standingBody(position.x(), position.y(), position.z()), COLLISION_EPSILON, 1);
    }

    private static AABB horizontalBox(double x, double minY, double z, double maxY) {
        return new AABB(x - BODY_RADIUS, minY, z - BODY_RADIUS, x + BODY_RADIUS, maxY, z + BODY_RADIUS);
    }

    private static Set<Long> chunks(AABB box, double epsilon, int border) {
        int minX = (Mth.floor(box.minX - epsilon) - border) >> 4;
        int maxX = (Mth.floor(box.maxX + epsilon) + border) >> 4;
        int minZ = (Mth.floor(box.minZ - epsilon) - border) >> 4;
        int maxZ = (Mth.floor(box.maxZ + epsilon) + border) >> 4;
        var chunks = new HashSet<Long>();
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) chunks.add(ChunkPos.pack(x, z));
        }
        return chunks;
    }
}
