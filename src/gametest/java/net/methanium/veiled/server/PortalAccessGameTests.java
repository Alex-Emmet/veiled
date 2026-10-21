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
    @GameTest public void upwardAndDownwardEntrancesUseOwnershipAndStrictInsideOccupancy(GameTestHelper helper) {
        var level = helper.getLevel();
        var manager = ServerRuntime.get(level.getServer());
        var original = manager.startup.activeMatch;
        var owner = helper.makeMockServerPlayerInLevel();
        var guest = helper.makeMockServerPlayerInLevel();
        var pos = helper.absolutePos(new BlockPos(1, 3, 1));
        try {
            for (var face : List.of(Direction.UP, Direction.DOWN)) {
                var inside = face == Direction.UP ? pos.below(2) : pos.above();
                var outside = face == Direction.UP ? pos.above() : pos.below(2);
                var house = new PositionRegion(inside.getX() + 0.5, inside.getY(), inside.getZ() + 0.5, 0, 0, 1);
                var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "vertical-access", "Vertical access", "test",
                    new CircularPlayArea(house.x(), house.z(), 10), house, List.of(new PlayerSlot(house, house)),
                    List.of(house), GameConfigs.standard(), 1);
                var bounds = new AcousticGrid(pos.getX(), pos.getX(), pos.getY() - 3, pos.getY() + 3, pos.getZ(), pos.getZ());
                var cells = new BlockState[bounds.cellCount()];
                java.util.Arrays.fill(cells, Blocks.AIR.defaultBlockState());
                var published = TrapdoorGeometry.boundaryState(Blocks.OAK_TRAPDOOR.defaultBlockState(), face);
                cells[bounds.index(pos)] = published;
                var topology = AcousticTopologyCompiler.compile(map, bounds, Map.of(), cells);
                var runtime = new RuntimeMap(map, "vertical-access", level, WorldPurpose.MATCH);
                var prepared = new PreparedMatchRuntime(runtime, new AcousticRuntime(level, topology),
                    new RuntimePositionPlan(Map.of(0, topology.nightRooms().roomAt(inside))));
                var counts = new RosterCounts(1, 0, 0, 0);
                var session = manager.sessions.create(MatchId.create(), GameConfigs.standard(),
                    new RosterConfiguration(counts, Set.of("soldier")), List.of(owner.getUUID()), Set.of(owner.getUUID()),
                    Map.of(owner.getUUID(), "Owner"), prepared, new RoleRoster(Map.of(), List.of(), counts),
                    net.methanium.veiled.game.setup.MatchSetupPlan.empty(), 1);
                session.player(owner.getUUID()).setSeatIndex(0);
                net.methanium.veiled.game.AcousticSessionFixture.phase(session, net.methanium.veiled.game.MatchPhase.FREE_DAY);
                var access = new MatchPortalAccessService(session, topology, level);
                manager.startup.activeMatch = new MatchStartupCoordinator.ActiveMatch(session, prepared, access, null);
                level.setBlock(pos, published, 2);
                owner.setGameMode(net.minecraft.world.level.GameType.ADVENTURE);
                guest.setGameMode(net.minecraft.world.level.GameType.ADVENTURE);
                owner.setPos(outside.getX() + 0.5, outside.getY(), outside.getZ() + 0.5);
                guest.setPos(outside.getX() + 0.5, outside.getY(), outside.getZ() + 0.5);
                var hit = new BlockHitResult(Vec3.atCenterOf(pos), face, pos, false);
                helper.assertTrue(guest.gameMode.useItemOn(guest, level, guest.getMainHandItem(), InteractionHand.MAIN_HAND, hit)
                    == InteractionResult.FAIL, "Guest outside cannot operate " + face + " entrance");
                owner.gameMode.useItemOn(owner, level, owner.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
                helper.assertTrue(level.getBlockState(pos).getValue(BlockStateProperties.OPEN), "Owner outside can open " + face + " entrance");
                level.setBlock(pos, published, 2);
                guest.setPos(house.x(), house.y(), house.z());
                guest.gameMode.useItemOn(guest, level, guest.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
                helper.assertTrue(level.getBlockState(pos).getValue(BlockStateProperties.OPEN), "Guest inside can open " + face + " entrance");
                access.release();
            }
        } finally {
            manager.startup.activeMatch = original;
            owner.discard(); guest.discard();
        }
        helper.succeed();
    }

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
        var rightAnchor = new PositionRegion(right.getX() + 2.5, right.getY(), right.getZ() + 0.5, 0, 0, 1);
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "portal-test", "Portal test", "test",
            new CircularPlayArea(leftAnchor.x(), leftAnchor.z(), 10), leftAnchor,
            List.of(new PlayerSlot(leftAnchor, leftAnchor), new PlayerSlot(rightAnchor, rightAnchor)),
            List.of(leftAnchor), GameConfigs.standard(), 1);
        var bounds = new AcousticGrid(left.getX(), right.getX() + 2, left.getY(), left.getY() + 1, left.getZ(), left.getZ());
        var lower = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.EAST);
        var upper = lower.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER);
        var cells = new BlockState[bounds.cellCount()];
        for (int i = 0; i < cells.length; i++) cells[i] = bounds.xAt(i) == door.getX()
            ? (bounds.yAt(i) == door.getY() ? lower : upper)
            : bounds.xAt(i) == right.getX() + 1 ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState();
        var topology = AcousticTopologyCompiler.compile(map, bounds, Map.of(), cells);
        var runtime = new RuntimeMap(map, "portal-test", level, WorldPurpose.MATCH);
        var prepared = new PreparedMatchRuntime(runtime, new AcousticRuntime(level, topology), new RuntimePositionPlan(Map.of(
            0, topology.nightRooms().roomAt(left), 1, topology.nightRooms().roomAt(right.east(2)))));
        var counts = new RosterCounts(2, 0, 0, 0);
        var session = manager.sessions.create(MatchId.create(), GameConfigs.standard(),
            new RosterConfiguration(counts, Set.of("soldier", "washerwoman")), List.of(alice.getUUID(), bob.getUUID()),
            Set.of(alice.getUUID(), bob.getUUID()), Map.of(alice.getUUID(), "Alice", bob.getUUID(), "Bob"), prepared,
            new RoleRoster(Map.of(), List.of(), counts), net.methanium.veiled.game.setup.MatchSetupPlan.empty(), 1);
        session.player(alice.getUUID()).setSeatIndex(0);
        session.player(bob.getUUID()).setSeatIndex(1);
        net.methanium.veiled.game.AcousticSessionFixture.phase(session, net.methanium.veiled.game.MatchPhase.FREE_DAY);
        var access = new MatchPortalAccessService(session, topology, level);
        net.methanium.veiled.acoustic.access.MatchPortalStateController states = null;
        try {
            manager.startup.activeMatch = new MatchStartupCoordinator.ActiveMatch(session, prepared, access, null);
            level.setBlockAndUpdate(door.below(), Blocks.STONE.defaultBlockState());
            level.setBlock(door, lower, 2);
            level.setBlock(door.above(), upper, 2);
            for (var player : List.of(alice, bob, guest)) player.setPos(right.getX() + 2.5, right.getY(), right.getZ() + 0.5);
            for (var pos : List.of(door, door.above())) {
                var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.EAST, pos, false);
                helper.assertTrue(UseBlockCallback.EVENT.invoker()
                    .interact(alice, level, InteractionHand.MAIN_HAND, hit) == InteractionResult.PASS, "Owner may use either half from outside");
                helper.assertTrue(UseBlockCallback.EVENT.invoker()
                    .interact(bob, level, InteractionHand.MAIN_HAND, hit) == InteractionResult.FAIL, "Unrelated house owner must be denied");
                helper.assertTrue(UseBlockCallback.EVENT.invoker().interact(guest, level, InteractionHand.MAIN_HAND, hit)
                    == InteractionResult.FAIL, "Outsider must be denied on either half");
                helper.assertTrue(access.mayOperate(guest, pos, new Vec3(leftAnchor.x(), leftAnchor.y(), leftAnchor.z())),
                    "Navigation must allow opening from a future position inside the room");
                guest.setPos(leftAnchor.x(), leftAnchor.y(), leftAnchor.z());
                helper.assertFalse(access.mayOperate(guest, pos, new Vec3(right.getX() + 2.5, right.getY(), right.getZ() + 0.5)),
                    "Current guest occupancy must not authorize a future outside approach");
                helper.assertTrue(UseBlockCallback.EVENT.invoker().interact(guest, level, InteractionHand.MAIN_HAND, hit)
                    == InteractionResult.PASS, "Physical guest may leave");
                guest.setPos(door.getX() + 0.5, door.getY(), door.getZ() + 0.5);
                helper.assertTrue(UseBlockCallback.EVENT.invoker().interact(guest, level, InteractionHand.MAIN_HAND, hit)
                    == InteractionResult.PASS, "Guest inside doorway keeps the house room and may leave");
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
                    == InteractionResult.FAIL, "Powered portal must not bypass ownership");
            }
            for (var block : List.of(Blocks.IRON_DOOR, Blocks.IRON_TRAPDOOR)) {
                level.setBlock(door, block.defaultBlockState(), 2);
                helper.assertTrue(UseBlockCallback.EVENT.invoker().interact(guest, level, InteractionHand.MAIN_HAND, hit)
                    == InteractionResult.FAIL, "Iron portal cannot bypass the published entrance policy");
            }
            level.setBlock(door, lower, 2);
            level.setBlock(door.above(), upper, 2);
            alice.setPos(right.getX() + 0.5, right.getY(), right.getZ() + 0.5);
            bob.setPos(door.getX() + 0.5, door.getY(), door.getZ() + 0.5);
            var insideSounds = captureSounds(bob);
            var outsideSounds = captureSounds(alice);
            helper.assertTrue(net.fabricmc.fabric.api.event.player.AttackBlockCallback.EVENT.invoker()
                .interact(alice, level, InteractionHand.MAIN_HAND, right, Direction.WEST) == InteractionResult.PASS,
                "Invalid target must not consume an Adventure attack");
            helper.assertTrue(net.fabricmc.fabric.api.event.player.AttackBlockCallback.EVENT.invoker()
                .interact(alice, level, InteractionHand.MAIN_HAND, door, Direction.WEST) == InteractionResult.SUCCESS,
                "Valid published door must consume an Adventure attack after an invalid attempt");
            helper.assertTrue(insideSounds.size() == 1, "Participant standing in the house doorway receives the knock");
            helper.assertTrue(outsideSounds.isEmpty(), "Exterior participant receives no private knock");
            helper.assertTrue(insideSounds.getFirst().getSound().equals(net.methanium.veiled.VeiledSounds.DOOR_KNOCK),
                "Delivered packet uses the registered sound holder");
            access.knock(alice, door.above());
            helper.assertTrue(insideSounds.size() == 1, "Both door halves share the per-player cooldown");
            helper.assertTrue(net.minecraft.core.registries.BuiltInRegistries.SOUND_EVENT.getKey(
                net.methanium.veiled.VeiledSounds.DOOR_KNOCK.value()).equals(net.methanium.veiled.Veiled.id("door_knock")),
                "Knock sound must use the sound-event registry");
            level.setBlock(door, lower.setValue(BlockStateProperties.OPEN, true), 2);
            level.setBlock(door.above(), upper.setValue(BlockStateProperties.OPEN, true), 2);
            states = new net.methanium.veiled.acoustic.access.MatchPortalStateController(level, topology, access.ownership());
            manager.startup.activeMatch = new MatchStartupCoordinator.ActiveMatch(session, prepared, access, states);
            states.synchronize(net.methanium.veiled.game.MatchPhase.NIGHT_SELECTION);
            for (var pos : List.of(door, door.above())) {
                helper.assertFalse(level.getBlockState(pos).getValue(BlockStateProperties.OPEN), "Night entry closes both halves");
                var nightHit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.EAST, pos, false);
                helper.assertTrue(alice.gameMode.useItemOn(alice, level, alice.getMainHandItem(), InteractionHand.MAIN_HAND, nightHit)
                    == InteractionResult.FAIL, "Night locks deny the owner's actual block interaction");
            }
            level.setBlockAndUpdate(door.north(), Blocks.REDSTONE_BLOCK.defaultBlockState());
            helper.assertFalse(level.getBlockState(door).getValue(BlockStateProperties.OPEN), "Redstone cannot open a locked door");
            helper.assertFalse(level.setBlock(door, lower.setValue(BlockStateProperties.OPEN, true), 2),
                "External state writes are rejected before changing locked geometry");
            states.synchronize(net.methanium.veiled.game.MatchPhase.NIGHT_RESOLUTION);
            helper.assertTrue(states.isNightLocked(door.above()), "Resolution retains upper-half lock");
            states.synchronize(net.methanium.veiled.game.MatchPhase.FREE_DAY);
            net.methanium.veiled.game.AcousticSessionFixture.phase(session, net.methanium.veiled.game.MatchPhase.FREE_DAY);
            helper.assertFalse(level.getBlockState(door).getValue(BlockStateProperties.OPEN), "Morning leaves the last night state");
            alice.gameMode.useItemOn(alice, level, alice.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
            helper.assertTrue(level.getBlockState(door).getValue(BlockStateProperties.OPEN), "Morning restores ordinary owner operation");
            net.methanium.veiled.game.AcousticSessionFixture.phase(session, net.methanium.veiled.game.MatchPhase.MEETING);
            helper.assertTrue(UseBlockCallback.EVENT.invoker().interact(guest, level, InteractionHand.MAIN_HAND, hit)
                == InteractionResult.PASS, "Meeting must not restrict entrances");
        } finally {
            if (states != null) states.release();
            access.release();
            manager.startup.activeMatch = original;
            alice.discard(); bob.discard(); guest.discard();
        }
        helper.succeed();
    }

    private static java.util.List<net.minecraft.network.protocol.game.ClientboundSoundPacket> captureSounds(
            net.minecraft.server.level.ServerPlayer player) {
        var packets = new java.util.ArrayList<net.minecraft.network.protocol.game.ClientboundSoundPacket>();
        var connection = new net.minecraft.network.Connection(net.minecraft.network.protocol.PacketFlow.SERVERBOUND);
        new io.netty.channel.embedded.EmbeddedChannel(connection);
        player.connection = new net.minecraft.server.network.ServerGamePacketListenerImpl(player.level().getServer(), connection,
            player, net.minecraft.server.network.CommonListenerCookie.createInitial(player.getGameProfile(), false)) {
                @Override public void send(net.minecraft.network.protocol.Packet<?> packet) {
                    if (packet instanceof net.minecraft.network.protocol.game.ClientboundSoundPacket sound) packets.add(sound);
                }
            };
        return packets;
    }
}
