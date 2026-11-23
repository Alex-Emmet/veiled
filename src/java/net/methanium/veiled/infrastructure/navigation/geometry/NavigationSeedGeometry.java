package net.methanium.veiled.infrastructure.navigation.geometry;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public record NavigationSeedGeometry(NavigationObstacles obstacles, Set<BlockPos> climbableCells,
        Set<BlockPos> portalCells, Set<BlockPos> hazards, Set<Long> loadedChunks) implements WorldCollisionAdapter {
    public NavigationSeedGeometry {
        Objects.requireNonNull(obstacles);
        climbableCells = Set.copyOf(climbableCells);
        portalCells = Set.copyOf(portalCells);
        hazards = Set.copyOf(hazards);
        loadedChunks = Set.copyOf(loadedChunks);
    }

    @Override public boolean loaded(AABB bounds) {
        int minX = (int) Math.floor(bounds.minX) >> 4;
        int maxX = (int) Math.floor(bounds.maxX) >> 4;
        int minZ = (int) Math.floor(bounds.minZ) >> 4;
        int maxZ = (int) Math.floor(bounds.maxZ) >> 4;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) if (!loadedChunks.contains(ChunkPos.pack(x, z))) return false;
        }
        return true;
    }

    @Override public List<AABB> collisions(AABB bounds) {
        return obstacles.boxes().stream().filter(shape -> shape.intersects(bounds)).toList();
    }

    @Override public boolean safeSupport(AABB bounds) {
        if (hazards.isEmpty()) return true;
        var min = BlockPos.containing(bounds.minX, bounds.minY, bounds.minZ);
        var max = BlockPos.containing(bounds.maxX, bounds.maxY, bounds.maxZ);
        for (var cell : BlockPos.betweenClosed(min, max)) if (hazards.contains(cell)) return false;
        return true;
    }

    @Override public boolean climbable(Vec3 feet) {
        var min = BlockPos.containing(feet.x - 1e-5, feet.y - 1e-5, feet.z - 1e-5);
        for (var cell : BlockPos.betweenClosed(min, BlockPos.containing(feet))) {
            if (climbableCells.contains(cell)) return true;
        }
        return false;
    }
}
