package net.methanium.veiled.server;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.runtime.RuntimeMap;

import net.methanium.veiled.infrastructure.world.preparation.PreparedMatchRuntime;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticRuntime;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopologyCompiler;
import net.methanium.veiled.infrastructure.acoustic.runtime.TrapdoorGeometry;

import java.util.List;
import java.util.Map;
import java.util.Set;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.infrastructure.acoustic.access.MatchPortalAccessService;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.game.session.state.MatchId;
import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;
import net.methanium.veiled.position.RuntimePositionPlan;
import net.methanium.veiled.server.connection.ClientReadinessTracker;
import net.methanium.veiled.server.lifecycle.PendingPortalPreparation;
import net.methanium.veiled.server.match.MinecraftMatchHost;
import net.methanium.veiled.infrastructure.world.*;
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
    private record Context(net.minecraft.server.level.ServerLevel level, GameManager manager,
            net.methanium.veiled.server.lifecycle.ActiveMatch original) {}
    private static Context context(GameTestHelper helper) {
        var level = helper.getLevel();
        var manager = ServerRuntime.get(level.getServer());
        return new Context(level, manager, manager.matchRuntime.active());
    }
    @GameTest public void horizontalAndVerticalTrapdoorsUseOwnershipAndStrictInsideOccupancy(GameTestHelper helper) {
        var context = context(helper);
        var level = context.level();
        var manager = context.manager();
        var original = context.original();
        var owner = helper.makeMockServerPlayerInLevel();
        var guest = helper.makeMockServerPlayerInLevel();
        var pos = helper.absolutePos(new BlockPos(1, 3, 1));
        try {
            for (var face : List.of(Direction.UP, Direction.DOWN, Direction.EAST)) {
                var inside = face == Direction.EAST ? pos.west() : face == Direction.UP ? pos.below(2) : pos.above();
                var outside = face == Direction.EAST ? pos.east() : face == Direction.UP ? pos.above() : pos.below(2);
                var house = new PositionRegion(inside.getX() + 0.5, inside.getY(), inside.getZ() + 0.5, 0, 0, 1);
                var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "vertical-access", "Vertical access", "test",
                    new CircularPlayArea(house.x(), house.z(), 10), house, List.of(new PlayerSlot(house, house)),
                    List.of(house), GameConfigs.standard(), 1);
                var bounds = face == Direction.EAST
                    ? new AcousticGrid(pos.getX() - 3, pos.getX() + 3, pos.getY(), pos.getY() + 1, pos.getZ(), pos.getZ())
                    : new AcousticGrid(pos.getX(), pos.getX(), pos.getY() - 3, pos.getY() + 3, pos.getZ(), pos.getZ());
                var cells = new BlockState[bounds.cellCount()];
                java.util.Arrays.fill(cells, Blocks.AIR.defaultBlockState());
                var published = TrapdoorGeometry.boundaryState(Blocks.OAK_TRAPDOOR.defaultBlockState(), face);
                cells[bounds.index(pos)] = published;
                if (face == Direction.EAST) cells[bounds.index(pos.above())] = net.methanium.veiled.block.VeiledBlocks.ROOM_BORDER.defaultBlockState();
                var topology = AcousticTopologyCompiler.compile(map, bounds, Map.of(), cells);
                var runtime = new RuntimeMap(map, "vertical-access", level, WorldPurpose.MATCH);
                var prepared = new PreparedMatchRuntime(runtime, new AcousticRuntime(level, topology),
                    new RuntimePositionPlan(Map.of(0, topology.nightRooms().roomAt(inside))));
                var counts = new RosterCounts(1, 0, 0, 0);
                var session = manager.sessions.create(MatchId.create(), GameConfigs.standard(),
                    new RosterConfiguration(counts, Set.of("soldier")), List.of(owner.getUUID()), Set.of(owner.getUUID()),
                    Map.of(owner.getUUID(), "Owner"), prepared, new RoleRoster(Map.of(), List.of(), counts),
                    net.methanium.veiled.game.content.setup.MatchSetupPlan.empty(), 1);
                session.player(owner.getUUID()).setSeatIndex(0);
                level.setBlock(pos, published, 2);
                var houseRooms = Set.of(topology.nightRooms().roomAt(inside));
                new net.methanium.veiled.infrastructure.acoustic.access.MatchPortalGeometryValidator().validate(level, topology, houseRooms);
                var readiness = new ClientReadinessTracker(session.matchId().value(), List.of(owner.getUUID()));
                var portals = new PendingPortalPreparation(session, prepared, manager.worldHost, readiness);
                var access = portals.access();
                var states = portals.states();
                try {
                    helper.assertTrue(portals.step(), "Single-entrance fixture must finish portal preparation");
                    portals.transfer();
                    portals.adopt();
                    ((MinecraftMatchHost) session.host()).installPortalPreparation(portals);
                    net.methanium.veiled.game.session.state.AcousticSessionFixture.phase(session, MatchPhase.FREE_DAY);
                    states.synchronize(net.methanium.veiled.game.session.state.MatchPhase.FREE_DAY);
                    manager.matchRuntime.replaceForFixture(new net.methanium.veiled.server.lifecycle.ActiveMatch(session, prepared, access, states));
                    owner.setGameMode(net.minecraft.world.level.GameType.ADVENTURE);
                    owner.setYRot(90);
                    guest.setGameMode(net.minecraft.world.level.GameType.ADVENTURE);
                    owner.setPos(outside.getX() + 0.5, outside.getY(), outside.getZ() + 0.5);
                    guest.setPos(outside.getX() + 0.5, outside.getY(), outside.getZ() + 0.5);
                    var hit = new BlockHitResult(Vec3.atCenterOf(pos), face, pos, false);
                    helper.assertTrue(guest.gameMode.useItemOn(guest, level, guest.getMainHandItem(), InteractionHand.MAIN_HAND, hit)
                        == InteractionResult.FAIL, "Guest outside cannot operate " + face + " entrance");
                    owner.gameMode.useItemOn(owner, level, owner.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
                    helper.assertTrue(level.getBlockState(pos).getValue(BlockStateProperties.OPEN)
                        != published.getValue(BlockStateProperties.OPEN), "Owner outside can operate " + face + " entrance");
                    owner.gameMode.useItemOn(owner, level, owner.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
                    helper.assertTrue(level.getBlockState(pos).getValue(BlockStateProperties.OPEN)
                        == published.getValue(BlockStateProperties.OPEN), "Owner can restore the entrance");
                    guest.setPos(house.x(), house.y(), house.z());
                    guest.gameMode.useItemOn(guest, level, guest.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
                    helper.assertTrue(level.getBlockState(pos).getValue(BlockStateProperties.OPEN)
                        != published.getValue(BlockStateProperties.OPEN), "Guest inside can operate " + face + " entrance");
                    var opened = level.getBlockState(pos);
                    level.setBlockAndUpdate(pos.east(), Blocks.REDSTONE_BLOCK.defaultBlockState());
                    helper.assertTrue(level.getBlockState(pos).equals(opened), "Daytime redstone cannot alter " + face + " entrance");
                    helper.assertFalse(level.setBlock(pos, published, 2), "Untrusted day writes cannot close the entrance either");
                    portals.destinationPlaced(owner);
                    helper.assertTrue(owner.gameMode.useItemOn(owner, level, owner.getMainHandItem(), InteractionHand.MAIN_HAND, hit)
                        == InteractionResult.FAIL, "The owner must wait for usable portal policy after placement");
                    guest.gameMode.useItemOn(guest, level, guest.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
                    helper.assertTrue(level.getBlockState(pos).getValue(BlockStateProperties.OPEN)
                        == published.getValue(BlockStateProperties.OPEN), "The owner's placement must not hold another player");

                } finally {
                    states.release();
                    access.release();
                    level.setBlock(pos.east(), Blocks.AIR.defaultBlockState(), 2);
                }
            }
        } finally {
            manager.matchRuntime.replaceForFixture(original);
            owner.discard(); guest.discard();
        }
        helper.succeed();
    }

    @GameTest public void manualAccessUsesAssignedOwnersAndStrictGuestOccupancy(GameTestHelper helper) {
        var context = context(helper);
        var level = context.level();
        var manager = context.manager();
        var original = context.original();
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
            new RoleRoster(Map.of(), List.of(), counts), net.methanium.veiled.game.content.setup.MatchSetupPlan.empty(), 1);
        session.player(alice.getUUID()).setSeatIndex(0);
        session.player(bob.getUUID()).setSeatIndex(1);
        net.methanium.veiled.game.session.state.AcousticSessionFixture.phase(session, net.methanium.veiled.game.session.state.MatchPhase.FREE_DAY);
        var access = new MatchPortalAccessService(session, topology, level);
        net.methanium.veiled.infrastructure.acoustic.access.MatchPortalStateController states = null;
        try {
            manager.matchRuntime.replaceForFixture(new net.methanium.veiled.server.lifecycle.ActiveMatch(session, prepared, access, null));
            level.setBlockAndUpdate(door.below(), Blocks.STONE.defaultBlockState());
            level.setBlock(door, lower, 2);
            level.setBlock(door.above(), upper, 2);
            var houseRooms = Set.copyOf(prepared.positions().houseRooms().values());
            new net.methanium.veiled.infrastructure.acoustic.access.MatchPortalGeometryValidator().validate(level, topology, houseRooms);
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
                guest.setPos(door.getX() + 0.85, door.getY(), door.getZ() + 0.5);
                helper.assertFalse(access.mayOperate(guest, pos, guest.position()),
                    "Pushing against the published threshold must not grant room access");
                helper.assertTrue(UseBlockCallback.EVENT.invoker().interact(guest, level, InteractionHand.MAIN_HAND, hit)
                    == InteractionResult.FAIL, "Threshold overlap is denied before vanilla interaction");
                guest.setPos(door.getX() - 0.5, door.getY(), door.getZ() + 0.5);
                helper.assertTrue(UseBlockCallback.EVENT.invoker().interact(guest, level, InteractionHand.MAIN_HAND, hit)
                    == InteractionResult.PASS, "Guest fully inside the owned room may leave");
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
            for (var block : List.of(Blocks.OAK_DOOR, Blocks.OAK_TRAPDOOR)) {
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
            helper.assertTrue(outsideSounds.size() == 1, "Knocker receives one local confirmation");
            helper.assertTrue(insideSounds.getFirst().getSound().equals(net.methanium.veiled.VeiledSounds.DOOR_KNOCK),
                "Delivered packet uses the registered sound holder");
            access.knock(alice, door.above());
            helper.assertTrue(insideSounds.size() == 1, "Both door halves share the per-player cooldown");
            helper.assertTrue(outsideSounds.size() == 1, "Cooldown suppresses duplicate local confirmation");
            bob.setGameMode(net.minecraft.world.level.GameType.ADVENTURE);
            helper.assertTrue(access.knock(bob, door), "Participant inside the doorway can knock");
            helper.assertTrue(insideSounds.size() == 2, "Inside knocker receives one sound without duplicate room delivery");
            helper.assertTrue(outsideSounds.size() == 2, "Exterior participant in a connected acoustic room receives the knock");
            helper.assertTrue(net.minecraft.core.registries.BuiltInRegistries.SOUND_EVENT.getKey(
                net.methanium.veiled.VeiledSounds.DOOR_KNOCK.value()).equals(net.methanium.veiled.Veiled.id("door_knock")),
                "Knock sound must use the sound-event registry");
            level.setBlock(door, lower.setValue(BlockStateProperties.OPEN, true), 2);
            level.setBlock(door.above(), upper.setValue(BlockStateProperties.OPEN, true), 2);
            new net.methanium.veiled.infrastructure.acoustic.access.MatchPortalGeometryValidator().validate(level, topology, houseRooms);
            states = new net.methanium.veiled.infrastructure.acoustic.access.MatchPortalStateController(level, topology, access.ownership(), houseRooms);
            manager.matchRuntime.replaceForFixture(new net.methanium.veiled.server.lifecycle.ActiveMatch(session, prepared, access, states));
            states.synchronize(net.methanium.veiled.game.session.state.MatchPhase.FREE_DAY);
            var beforeRedstone = level.getBlockState(door);
            level.setBlockAndUpdate(door.north(), Blocks.REDSTONE_BLOCK.defaultBlockState());
            helper.assertTrue(level.getBlockState(door).equals(beforeRedstone), "Untrusted daytime redstone cannot operate the entrance");
            guest.setPos(door.getX() - 0.5, door.getY(), door.getZ() + 0.5);
            guest.gameMode.useItemOn(guest, level, guest.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
            helper.assertFalse(level.getBlockState(door).getValue(BlockStateProperties.OPEN), "Guest fully inside the owned room can close the entrance under day protection");
            guest.gameMode.useItemOn(guest, level, guest.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
            helper.assertTrue(level.getBlockState(door).getValue(BlockStateProperties.OPEN), "Authorized doorway guest can reopen under day protection");
            states.synchronize(net.methanium.veiled.game.session.state.MatchPhase.NIGHT_SELECTION);
            helper.assertTrue(states.isNightLocked(door) && states.isNightLocked(door.above()), "Pending night locks both halves before repair");
            states.reconcilePhysicalStates();
            helper.assertTrue(states.physicallySettled(door), "The bounded repair verifies the published entrance");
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
            states.synchronize(net.methanium.veiled.game.session.state.MatchPhase.NIGHT_RESOLUTION);
            helper.assertTrue(states.isNightLocked(door.above()), "Resolution retains upper-half lock");
            states.synchronize(net.methanium.veiled.game.session.state.MatchPhase.FREE_DAY);
            net.methanium.veiled.game.session.state.AcousticSessionFixture.phase(session, net.methanium.veiled.game.session.state.MatchPhase.FREE_DAY);
            helper.assertFalse(level.getBlockState(door).getValue(BlockStateProperties.OPEN), "Morning leaves the last night state");
            alice.gameMode.useItemOn(alice, level, alice.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
            helper.assertTrue(level.getBlockState(door).getValue(BlockStateProperties.OPEN), "Morning restores ordinary owner operation");
            net.methanium.veiled.game.session.state.AcousticSessionFixture.phase(session, net.methanium.veiled.game.session.state.MatchPhase.MEETING);
            states.synchronize(session.phase());
            helper.assertTrue(UseBlockCallback.EVENT.invoker().interact(guest, level, InteractionHand.MAIN_HAND, hit)
                == InteractionResult.PASS, "Meeting must not restrict entrances");
            var graph = new net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph(1,
                net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph.STANDARD_PLAYER, List.of(), List.of(), List.of(door, door.above()));
            var projector = new net.methanium.veiled.server.match.NavigationAccessProjector(states::isNightLocked);
            for (var phase : List.of(net.methanium.veiled.game.session.state.MatchPhase.MEETING, net.methanium.veiled.game.session.state.MatchPhase.RETURN_HOME)) {
                net.methanium.veiled.game.session.state.AcousticSessionFixture.phase(session, phase);
                states.synchronize(phase);
                var projection = projector.forPlayer(session, bob.getUUID(), graph.portals(), 1);
                helper.assertTrue(projection.permitted(), "Guidance is permitted during " + phase);
                for (int i = 0; i < graph.portals().size(); i++) helper.assertTrue(
                    !projection.blockedPortals().contains(i) == manager.matchPortals().mayUseMatchPortal(bob, level, graph.portals().get(i)),
                    "Guidance projection agrees with authoritative interaction permissions");
            }
            states.synchronize(net.methanium.veiled.game.session.state.MatchPhase.NIGHT_SELECTION);
            helper.assertTrue(projector.forPlayer(session, bob.getUUID(), graph.portals(), 2).blockedPortals().size() == 2,
                "Physical night locks remain blocked even before the phase projection changes");
            net.methanium.veiled.game.session.state.AcousticSessionFixture.phase(session, net.methanium.veiled.game.session.state.MatchPhase.FREE_DAY);
            helper.assertFalse(projector.forPlayer(session, bob.getUUID(), graph.portals(), 3).permitted(),
                "Ownership-restricted free day does not enable guidance");
        } finally {
            if (states != null) states.release();
            access.release();
            manager.matchRuntime.replaceForFixture(original);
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
