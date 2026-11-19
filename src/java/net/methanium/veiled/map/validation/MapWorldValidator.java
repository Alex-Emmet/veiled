package net.methanium.veiled.map.validation;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.SignBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

public final class MapWorldValidator {
    public static void requireSafeStanding(ServerLevel level, PositionRegion position) {
        var body = new AABB(position.x() - .3, position.y() + .01, position.z() - .3,
            position.x() + .3, position.y() + 1.8, position.z() + .3);
        String problem = standingProblem(level, position.x(), position.y(), position.z());
        if (problem != null || !level.noCollision(body) || level.noCollision(body.move(0, -.11, 0)))
            throw new IllegalArgumentException("Unsafe spawn at " + position.x() + "," + position.y() + "," + position.z()
                + ": " + (problem == null ? "standing space or ground" : problem));
    }
    public ValidationReport validate(MapDefinition map, ServerLevel level) {
        List<ValidationIssue> issues = new ArrayList<>();
        boolean lobby = map.kind() == net.methanium.veiled.map.model.MapKind.LOBBY;
        check(level, map.daySpawn(), "daySpawn", issues, lobby);
        for (var location : map.spatial().locations()) {
            check(level, location.target(), "spatial.locations[" + location.id() + "].target", issues, true);
        }
        if (lobby) return new ValidationReport(issues);
        for (int i = 0; i < map.playerSlots().size(); i++) {
            var slot = map.playerSlots().get(i);
            check(level, slot.house(), "playerSlots[" + i + "].house", issues, false);
            check(level, slot.meetingSeat(), "playerSlots[" + i + "].meetingSeat", issues, false);
        }
        for (int i = 0; i < map.executionPositions().size(); i++) check(level, map.executionPositions().get(i), "executionPositions[" + i + "]", issues, false);
        return new ValidationReport(issues);
    }

    private static void check(ServerLevel level, PositionRegion region, String path, List<ValidationIssue> issues, boolean strict) {
        if (region == null) return;
        if (region.y() < level.getMinY() || region.y() + 1.8 >= level.getMaxY()) {
            issues.add(new ValidationIssue(IssueSeverity.ERROR, "map.world.height", path, List.of(),
                IssueLocation.from(BlockPos.containing(region.x(), region.y(), region.z()))));
            return;
        }
        String problem = terrainProblem(level, region, strict);
        if (problem != null) {
            issues.add(new ValidationIssue(strict ? IssueSeverity.ERROR : IssueSeverity.WARNING, "map.world." + problem, path, List.of(),
                IssueLocation.from(BlockPos.containing(region.x(), region.y(), region.z()))));
        }
    }

    private static String terrainProblem(ServerLevel level, PositionRegion region, boolean strict) {
        double x = region.x(), y = region.y(), z = region.z();
        AABB search = new AABB(x - 0.3, y - 4, z - 0.3, x + 0.3, y + 5, z + 0.3);
        for (BlockPos pos : BlockPos.betweenClosed(BlockPos.containing(search.minX, search.minY, search.minZ),
                BlockPos.containing(search.maxX, search.maxY, search.maxZ))) {
            if (!level.getChunkSource().hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) return "chunk_unloaded";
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
            if (strict && !region.target().contains(x, height, z)) continue;
            String candidateProblem = standingProblem(level, x, height, z);
            if (candidateProblem == null) return null;
            if (problem.equals("ground_missing")) problem = candidateProblem;
        }
        return problem;
    }

    private static String standingProblem(ServerLevel level, double x, double y, double z) {
        if (y < level.getMinY() || y + 1.8 >= level.getMaxY()) return "height";
        AABB body = new AABB(x - 0.3, y + 0.01, z - 0.3, x + 0.3, y + 1.8, z + 0.3);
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
