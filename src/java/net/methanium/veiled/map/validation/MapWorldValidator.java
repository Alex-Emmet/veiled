package net.methanium.veiled.map.validation;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.PositionRegion;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.phys.AABB;

public final class MapWorldValidator {
    public ValidationReport validate(MapDefinition map, ServerLevel level) {
        List<ValidationIssue> issues = new ArrayList<>();
        check(level, map.daySpawn(), "daySpawn", issues);
        for (int i = 0; i < map.playerSlots().size(); i++) {
            var slot = map.playerSlots().get(i);
            check(level, slot.house(), "playerSlots[" + i + "].house", issues);
            check(level, slot.meetingSeat(), "playerSlots[" + i + "].meetingSeat", issues);
        }
        for (int i = 0; i < map.executionPositions().size(); i++) check(level, map.executionPositions().get(i), "executionPositions[" + i + "]", issues);
        return new ValidationReport(issues);
    }

    private static void check(ServerLevel level, PositionRegion region, String path, List<ValidationIssue> issues) {
        if (region == null) return;
        if (region.y() < level.getMinY() || region.y() + 1.8 >= level.getMaxY()) {
            issues.add(new ValidationIssue(IssueSeverity.ERROR, "map.world.height", path, "Teleport position is outside usable build height"));
            return;
        }
        if (!safe(level, region.x(), region.y(), region.z())) {
            issues.add(new ValidationIssue(IssueSeverity.ERROR, "map.world.unsafe_anchor", path,
                "Teleport position has collision, insufficient headroom, hazardous fluid, or no supporting floor"));
        }
        for (int i = 0; i < 8; i++) {
            double angle = i * Math.PI / 4;
            if (!safe(level, region.x() + Math.cos(angle) * region.radius(), region.y(), region.z() + Math.sin(angle) * region.radius())) {
                issues.add(new ValidationIssue(IssueSeverity.WARNING, "map.world.terrain", path,
                    "Configured radius crosses terrain with collision, hazardous fluid, or missing floor"));
                break;
            }
        }
    }

    private static boolean safe(ServerLevel level, double x, double y, double z) {
        BlockPos feet = BlockPos.containing(x, y, z);
        if (!level.getChunkSource().hasChunk(feet.getX() >> 4, feet.getZ() >> 4)) return false;
        AABB body = new AABB(x - 0.3, y + 0.01, z - 0.3, x + 0.3, y + 1.8, z + 0.3);
        if (!level.noCollision(body)) return false;
        for (BlockPos pos : BlockPos.betweenClosed(BlockPos.containing(body.minX, body.minY, body.minZ), BlockPos.containing(body.maxX, body.maxY, body.maxZ))) {
            if (level.getFluidState(pos).is(FluidTags.LAVA) || !level.getFluidState(pos).isEmpty()) return false;
            if (hazard(level.getBlockState(pos))) return false;
        }
        if (hazard(level.getBlockState(BlockPos.containing(x, y - 0.1, z)))) return false;
        return !level.noCollision(new AABB(x - 0.25, y - 0.15, z - 0.25, x + 0.25, y, z + 0.25));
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
