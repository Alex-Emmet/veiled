package net.methanium.veiled.server;

import java.util.List;
import java.util.Map;
import java.util.Set;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.acoustic.*;
import net.methanium.veiled.acoustic.access.MatchPortalAccessService;
import net.methanium.veiled.config.GameConfigs;
import net.methanium.veiled.game.MatchId;
import net.methanium.veiled.game.role.*;
import net.methanium.veiled.map.*;
import net.methanium.veiled.position.RuntimePositionPlan;
import net.methanium.veiled.world.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

public final class PortalAccessGameTests {
    @GameTest public void manualAccessUsesAssignedOwnersAndStrictGuestOccupancy(GameTestHelper helper) {
        var level = helper.getLevel();
        var manager = ServerRuntime.get(level.getServer());
        var original = manager.startup.activeMatch;
        var alice = helper.makeMockServerPlayerInLevel();
        var bob = helper.makeMockServerPlayerInLevel();
        var guest = helper.makeMockServerPlayerInLevel();
        var left = helper.absolutePos(new BlockPos(1, 2, 1));
        var door = left.east();
        var right = door.east();
        var leftAnchor = new PositionRegion(left.getX() + 0.5, left.getY(), left.getZ() + 0.5, 0, 0, 1);
        var rightAnchor = new PositionRegion(right.getX() + 0.5, right.getY(), right.getZ() + 0.5, 0, 0, 1);
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "portal-test", "Portal test", "test",
            new CircularPlayArea(leftAnchor.x(), leftAnchor.z(), 10), leftAnchor,
            List.of(new PlayerSlot(leftAnchor, leftAnchor), new PlayerSlot(rightAnchor, rightAnchor)),
            List.of(leftAnchor), GameConfigs.standard(), 1);
        var bounds = new AcousticGrid(left.getX(), right.getX(), left.getY(), left.getY() + 1, left.getZ(), left.getZ());
        var lower = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.EAST);
        var upper = lower.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER);
        var cells = new BlockState[bounds.cellCount()];
        for (int i = 0; i < cells.length; i++) cells[i] = bounds.xAt(i) == door.getX()
            ? (bounds.yAt(i) == door.getY() ? lower : upper) : Blocks.AIR.defaultBlockState();
        var topology = AcousticTopologyCompiler.compile(map, bounds, Map.of(), cells);
        var runtime = new RuntimeMap(map, "portal-test", level, WorldPurpose.MATCH);
        var prepared = new PreparedMatchRuntime(runtime, new AcousticRuntime(level, topology), new RuntimePositionPlan(Map.of(
            0, topology.nightRooms().roomAt(left), 1, topology.nightRooms().roomAt(right))));
        var counts = new RosterCounts(2, 0, 0, 0);
        var session = manager.sessions.create(MatchId.create(), GameConfigs.standard(),
            new RosterConfiguration(counts, Set.of("soldier", "washerwoman")), List.of(alice.getUUID(), bob.getUUID()),
            Set.of(alice.getUUID(), bob.getUUID()), Map.of(alice.getUUID(), "Alice", bob.getUUID(), "Bob"), prepared,
            new RoleRoster(Map.of(), List.of(), counts), net.methanium.veiled.game.setup.MatchSetupPlan.empty(), 1);
        session.player(alice.getUUID()).setSeatIndex(0);
        session.player(bob.getUUID()).setSeatIndex(1);
        net.methanium.veiled.game.AcousticSessionFixture.phase(session, net.methanium.veiled.game.MatchPhase.FREE_DAY);
        var access = new MatchPortalAccessService(session, topology);
        try {
            manager.startup.activeMatch = new MatchStartupCoordinator.ActiveMatch(session, prepared, access);
            level.setBlockAndUpdate(door.below(), Blocks.STONE.defaultBlockState());
            level.setBlock(door, lower, 2);
            level.setBlock(door.above(), upper, 2);
            for (var player : List.of(alice, bob, guest)) player.setPos(right.getX() + 2.5, right.getY(), right.getZ() + 0.5);
            for (var pos : List.of(door, door.above())) {
                var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.EAST, pos, false);
                for (var owner : List.of(alice, bob)) helper.assertTrue(UseBlockCallback.EVENT.invoker()
                    .interact(owner, level, InteractionHand.MAIN_HAND, hit) == InteractionResult.PASS, "Both owners may use either half from outside");
                helper.assertTrue(UseBlockCallback.EVENT.invoker().interact(guest, level, InteractionHand.MAIN_HAND, hit)
                    == InteractionResult.FAIL, "Outsider must be denied on either half");
                helper.assertTrue(access.mayOperate(guest, pos, new Vec3(leftAnchor.x(), leftAnchor.y(), leftAnchor.z())),
                    "Navigation must allow opening from a future position inside the room");
                guest.setPos(leftAnchor.x(), leftAnchor.y(), leftAnchor.z());
                helper.assertFalse(access.mayOperate(guest, pos, new Vec3(right.getX() + 2.5, right.getY(), right.getZ() + 0.5)),
                    "Current guest occupancy must not authorize a future outside approach");
                helper.assertTrue(UseBlockCallback.EVENT.invoker().interact(guest, level, InteractionHand.MAIN_HAND, hit)
                    == InteractionResult.PASS, "Physical guest may leave");
                guest.setPos(right.getX() + 2.5, right.getY(), right.getZ() + 0.5);
            }
            var hit = new BlockHitResult(Vec3.atCenterOf(door), Direction.EAST, door, false);
            guest.setGameMode(net.minecraft.world.level.GameType.ADVENTURE);
            for (var stack : List.of(net.minecraft.world.item.ItemStack.EMPTY,
                    new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.WRITTEN_BOOK),
                    new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.PAPER))) {
                guest.setItemInHand(InteractionHand.MAIN_HAND, stack);
                helper.assertTrue(guest.gameMode.useItemOn(guest, level, stack, InteractionHand.MAIN_HAND, hit)
                    == InteractionResult.FAIL, "Adventure-mode item use must not bypass portal denial");
                helper.assertFalse(level.getBlockState(door).getValue(BlockStateProperties.OPEN), "Denied use must leave the physical door closed");
            }
            alice.setGameMode(net.minecraft.world.level.GameType.ADVENTURE);
            alice.gameMode.useItemOn(alice, level, alice.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
            helper.assertTrue(level.getBlockState(door).getValue(BlockStateProperties.OPEN), "Owner must reach vanilla door operation");
            level.setBlock(door, lower, 2);
            level.setBlock(door.above(), upper, 2);
            for (var block : List.of(Blocks.OAK_DOOR, Blocks.OAK_TRAPDOOR, Blocks.OAK_FENCE_GATE)) {
                var state = block.defaultBlockState();
                level.setBlock(door, state, 2);
                helper.assertTrue(UseBlockCallback.EVENT.invoker().interact(guest, level, InteractionHand.MAIN_HAND, hit)
                    == InteractionResult.FAIL, "Unpowered hand portal must be restricted");
                level.setBlock(door, state.setValue(BlockStateProperties.POWERED, true), 2);
                helper.assertTrue(UseBlockCallback.EVENT.invoker().interact(guest, level, InteractionHand.MAIN_HAND, hit)
                    == InteractionResult.PASS, "Powered portal must retain vanilla interaction");
            }
            for (var block : List.of(Blocks.IRON_DOOR, Blocks.IRON_TRAPDOOR)) {
                level.setBlock(door, block.defaultBlockState(), 2);
                helper.assertTrue(UseBlockCallback.EVENT.invoker().interact(guest, level, InteractionHand.MAIN_HAND, hit)
                    == InteractionResult.PASS, "Iron portal must retain vanilla behavior");
            }
            level.setBlock(door, lower, 2);
            net.methanium.veiled.game.AcousticSessionFixture.phase(session, net.methanium.veiled.game.MatchPhase.MEETING);
            helper.assertTrue(UseBlockCallback.EVENT.invoker().interact(guest, level, InteractionHand.MAIN_HAND, hit)
                == InteractionResult.PASS, "Meeting must not restrict entrances");
        } finally {
            manager.startup.activeMatch = original;
            alice.discard(); bob.discard(); guest.discard();
        }
        helper.succeed();
    }
}
