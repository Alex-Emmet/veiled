package net.methanium.veiled.map.validation;

import java.util.List;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.SignBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

public final class MapWorldValidator {
    enum Purpose { EXACT_PLACEMENT, ARRIVAL }

    public static void requireSafeStanding(ServerLevel level, PositionRegion position) {
        String problem = exactStandingProblem(level, position);
        if (problem != null)
            throw new IllegalArgumentException("Unsafe spawn at " + position.x() + "," + position.y() + "," + position.z()
                + ": " + problem);
    }

    static void check(ServerLevel level, PositionRegion region, String path, Purpose purpose, List<ValidationIssue> issues) {
        if (region == null) return;
        String problem = switch (purpose) {
            case EXACT_PLACEMENT -> exactStandingProblem(level, region);
            case ARRIVAL -> arrivalProblem(level, region);
        };
        if (problem != null) {
            issues.add(new ValidationIssue(IssueSeverity.ERROR, "map.world." + problem, path, List.of(),
                IssueLocation.from(BlockPos.containing(region.x(), region.y(), region.z()))));
        }
    }

    private static String exactStandingProblem(ServerLevel level, PositionRegion position) {
        double x = position.x(), y = position.y(), z = position.z();
        if (outsideStandingHeight(level, y)) return "height";
        for (long chunk : TerrainProbe.standingChunks(position)) {
            if (level.getChunkSource().getChunkNow(ChunkPos.getX(chunk), ChunkPos.getZ(chunk)) == null) return "chunk_unloaded";
        }

        String problem = standingProblem(level, x, y, z);
        if (problem != null) return problem;
        var body = TerrainProbe.standingBody(x, y, z);
        if (!level.noCollision(body.setMinY(y))) return "obstructed";
        return level.noBlockCollision(null, body.move(0, -.11, 0)) ? "ground_missing" : null;
    }

    private static String arrivalProblem(ServerLevel level, PositionRegion region) {
        double x = region.x(), y = region.y(), z = region.z();
        if (outsideStandingHeight(level, y)) return "height";
        AABB search = TerrainProbe.terrainSearch(region);
        for (long chunk : TerrainProbe.terrainSearchChunks(search)) {
            if (level.getChunkSource().getChunkNow(ChunkPos.getX(chunk), ChunkPos.getZ(chunk)) == null) return "chunk_unloaded";
        }
        var surfaces = new java.util.TreeSet<Double>(java.util.Comparator
            .<Double>comparingDouble(height -> Math.abs(height - y)).thenComparingDouble(height -> height));
        for (BlockPos pos : BlockPos.betweenClosed(BlockPos.containing(search.minX, search.minY, search.minZ),
                BlockPos.containing(search.maxX, y + 3, search.maxZ))) {
            BlockState state = level.getBlockState(pos);
            if (ignored(state)) continue;
            for (AABB shape : state.getCollisionShape(level, pos).toAabbs()) {
                AABB box = shape.move(pos);
                if (Math.abs(box.maxY - y) <= 3 && box.maxX > x - 0.25 && box.minX < x + 0.25
                        && box.maxZ > z - 0.25 && box.minZ < z + 0.25) surfaces.add(box.maxY);
            }
        }
        if (surfaces.isEmpty()) {
            String problem = standingProblem(level, x, y, z);
            return problem == null ? "ground_missing" : problem;
        }
        String problem = "ground_missing";
        for (double height : surfaces) {
            if (!region.target().contains(x, height, z)) continue;
            String candidateProblem = standingProblem(level, x, height, z);
            if (candidateProblem == null) return null;
            if (problem.equals("ground_missing")) problem = candidateProblem;
        }
        return problem;
    }

    private static String standingProblem(ServerLevel level, double x, double y, double z) {
        if (outsideStandingHeight(level, y)) return "height";
        AABB body = TerrainProbe.standingBody(x, y, z);
        for (BlockPos pos : BlockPos.betweenClosed(BlockPos.containing(body.minX, y - 0.1, body.minZ),
                BlockPos.containing(body.maxX, body.maxY, body.maxZ))) {
            BlockState state = level.getBlockState(pos);
            if (level.getFluidState(pos).is(FluidTags.LAVA)) return "lava";
            if (!level.getFluidState(pos).isEmpty()) return "fluid";
            if (hazard(state)) return "hazard";
        }
        for (BlockPos pos : BlockPos.betweenClosed(BlockPos.containing(body.minX, y - 1, body.minZ),
                BlockPos.containing(body.maxX, body.maxY, body.maxZ))) {
            BlockState state = level.getBlockState(pos);
            if (ignored(state)) continue;
            for (AABB shape : state.getCollisionShape(level, pos).toAabbs()) {
                if (shape.move(pos).intersects(body)) return "obstructed";
            }
        }
        return null;
    }

    private static boolean outsideStandingHeight(ServerLevel level, double y) {
        return y < level.getMinY() || y + 1.8 >= level.getMaxY();
    }

    private static boolean ignored(BlockState state) {
        return state.getBlock() instanceof DoorBlock || state.getBlock() instanceof TrapDoorBlock
            || state.getBlock() instanceof SignBlock;
    }

    private static boolean hazard(net.minecraft.world.level.block.state.BlockState block) {
        return block.is(net.minecraft.world.level.block.Blocks.MAGMA_BLOCK)
            || block.is(net.minecraft.world.level.block.Blocks.FIRE)
            || block.is(net.minecraft.world.level.block.Blocks.SOUL_FIRE)
            || ((block.is(net.minecraft.world.level.block.Blocks.CAMPFIRE)
                || block.is(net.minecraft.world.level.block.Blocks.SOUL_CAMPFIRE))
                && block.getValue(net.minecraft.world.level.block.CampfireBlock.LIT))
            || block.is(net.minecraft.world.level.block.Blocks.CACTUS)
            || block.is(net.minecraft.world.level.block.Blocks.SWEET_BERRY_BUSH)
            || block.is(net.minecraft.world.level.block.Blocks.WITHER_ROSE)
            || block.is(net.minecraft.world.level.block.Blocks.POWDER_SNOW);
    }
}
