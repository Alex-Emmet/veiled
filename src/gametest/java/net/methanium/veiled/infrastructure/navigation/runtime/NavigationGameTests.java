package net.methanium.veiled.infrastructure.navigation.runtime;

import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.infrastructure.navigation.geometry.WalkabilityEvaluator;
import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.methanium.veiled.server.match.MinecraftNavigationWorld;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.Vec3;

public final class NavigationGameTests {
    @GameTest
    public void collisionAdapterRespectsDoorStateAndHeadroom(GameTestHelper helper) {
        var level = helper.getLevel();
        var base = helper.absolutePos(new BlockPos(1, 2, 1));
        for (int x = 0; x < 6; x++) {
            for (int z = 0; z < 3; z++) {
                level.setBlockAndUpdate(base.offset(x, -1, z), Blocks.STONE.defaultBlockState());
                level.setBlockAndUpdate(base.offset(x, 2, z), Blocks.STONE.defaultBlockState());
                for (int y = 0; y < 2; y++) level.setBlockAndUpdate(base.offset(x, y, z),
                    z == 1 ? Blocks.AIR.defaultBlockState() : Blocks.STONE.defaultBlockState());
            }
        }
        var door = base.offset(2, 0, 1);
        var state = Blocks.OAK_DOOR.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST);
        level.setBlockAndUpdate(door, state);
        level.setBlockAndUpdate(door.above(), state.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER));
        var player = helper.makeMockServerPlayerInLevel();
        try {
            Vec3 start = new Vec3(base.getX() + 0.5, base.getY(), base.getZ() + 1.5);
            Vec3 goal = start.add(5, 0, 0);
            var denied = new WalkabilityEvaluator(new MinecraftNavigationWorld(level, player, (pos, approach) -> false), 0.6, 1.8);
            helper.assertTrue(denied.walk(start, goal).isEmpty(), "An unauthorized closed door must block the corridor");
            var owner = new WalkabilityEvaluator(new MinecraftNavigationWorld(level, player, (pos, approach) -> true), 0.6, 1.8);
            helper.assertTrue(owner.walk(start, goal).isPresent(), "Owner may plan to open a closed door");
            var route = new NavigationRoute(List.of(start, goal));
            helper.assertTrue(owner.valid(route, start), "Closed owned doors must not invalidate cached routes");
            helper.assertFalse(denied.valid(route, start), "Revoked access must invalidate cached routes");
            player.setPos(start.x, start.y, start.z);
            var guest = new WalkabilityEvaluator(new MinecraftNavigationWorld(level, player,
                (pos, approach) -> approach.x >= door.getX() + 1), 0.6, 1.8);
            helper.assertTrue(guest.walk(start, goal).isEmpty(), "Guest outside cannot enter an owned room");
            helper.assertTrue(guest.walk(goal, start).isPresent(), "Guest may open from their projected room even when currently outside it");
            helper.assertTrue(guest.valid(new NavigationRoute(List.of(goal, start)), goal), "Guest exit route must remain valid");
            level.setBlockAndUpdate(door, state.setValue(BlockStateProperties.OPEN, true));
            level.setBlockAndUpdate(door.above(), state.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER)
                .setValue(BlockStateProperties.OPEN, true));
            var open = new WalkabilityEvaluator(new MinecraftNavigationWorld(level, player, (pos, approach) -> false), 0.6, 1.8);
            helper.assertTrue(open.walk(start, goal).isPresent(), "Open door collision must allow a player-sized route");
        } finally {
            player.discard();
        }
        helper.succeed();
    }

    @GameTest
    public void collisionAdapterUsesStairSurfaceHeights(GameTestHelper helper) {
        var level = helper.getLevel();
        var stair = helper.absolutePos(new BlockPos(2, 2, 2));
        level.setBlockAndUpdate(stair.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(stair, Blocks.STONE_STAIRS.defaultBlockState()
            .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST));
        var player = helper.makeMockServerPlayerInLevel();
        try {
            var evaluator = new WalkabilityEvaluator(new MinecraftNavigationWorld(level, player), 0.6, 1.8);
            var lower = evaluator.landings(stair.getX() + 0.15, stair.getZ() + 0.5, stair.getY(), stair.getY() + 1);
            var upper = evaluator.landings(stair.getX() + 0.85, stair.getZ() + 0.5, stair.getY(), stair.getY() + 1);
            helper.assertTrue(lower.stream().anyMatch(point -> point.y == stair.getY() + 0.5), "Lower stair tread must be half-height");
            helper.assertTrue(upper.stream().anyMatch(point -> point.y == stair.getY() + 1), "Upper stair tread must be full-height");
        } finally {
            player.discard();
        }
        helper.succeed();
    }
}
