package net.methanium.veiled.server;

import net.methanium.veiled.spatial.portal.PortalInteractionRule;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.client.session.*;

import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.runtime.RuntimeMap;

import net.methanium.veiled.infrastructure.world.preparation.PreparedMatchRuntime;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticRuntime;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopologyCompiler;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.methanium.veiled.VeiledSounds;
import net.methanium.veiled.infrastructure.acoustic.access.*;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.game.session.state.MatchId;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;
import net.methanium.veiled.game.participant.player.GamePlayer.RoleMutation;
import net.methanium.veiled.position.RuntimePositionPlan;
import net.methanium.veiled.infrastructure.world.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;

/** A real Adventure-mode attack crosses the multiplayer connection and plays the registered sound. */
@SuppressWarnings("UnstableApiUsage")
public final class PortalKnockingClientGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        var heard = new AtomicInteger();
        var occupantPackets = new AtomicInteger();
        var door = new BlockPos(2, -60, 0);
        var original = new net.methanium.veiled.server.lifecycle.ActiveMatch[1];
        var active = new net.methanium.veiled.server.lifecycle.ActiveMatch[1];
        var occupant = new ServerPlayer[1];
        var matchId = new UUID[1];
        var panelFace = new Direction[1];
        var volumes = new double[2];
        net.minecraft.client.sounds.SoundEventListener soundListener = (sound, event, distance) -> {
            if (sound.getIdentifier().equals(net.methanium.veiled.Veiled.id("door_knock"))) heard.incrementAndGet();
        };
        try (var world = context.worldBuilder().createServer(net.methanium.veiled.TestServerProperties.ephemeralPort()); var connection = world.connect()) {
            context.waitFor(client -> client.player != null && client.gui.screen() == null);
            context.waitTicks(5);
            context.runOnClient(client -> {
                volumes[0] = client.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).get();
                volumes[1] = client.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.BLOCKS).get();
                client.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(1.0);
                client.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.BLOCKS).set(1.0);
                client.getSoundManager().addListener(soundListener);
            });
            try {
                world.runOnServer(server -> {
                    var level = server.overworld();
                    var player = server.getPlayerList().getPlayers().getFirst();
                    var manager = ServerRuntime.get(server);
                    original[0] = manager.matchRuntime.active();
                    var cookie = net.minecraft.server.network.CommonListenerCookie.createInitial(
                        new com.mojang.authlib.GameProfile(UUID.randomUUID(), "HouseOccupant"), false);
                    occupant[0] = new ServerPlayer(server, level, cookie.gameProfile(), cookie.clientInformation());
                    var network = new net.minecraft.network.Connection(net.minecraft.network.protocol.PacketFlow.SERVERBOUND);
                    new io.netty.channel.embedded.EmbeddedChannel(network);
                    occupant[0].connection = new net.minecraft.server.network.ServerGamePacketListenerImpl(server, network, occupant[0], cookie) {
                        @Override public void send(net.minecraft.network.protocol.Packet<?> packet) {
                            if (packet instanceof ClientboundSoundPacket sound && sound.getSound().equals(VeiledSounds.DOOR_KNOCK))
                                occupantPackets.incrementAndGet();
                        }
                    };
                    var house = new PositionRegion(1.5, -60, 0.5, 0, 0, 1);
                    var ownHouse = new PositionRegion(5.5, -60, 0.5, 0, 0, 1);
                    var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "client-knock", "Client knock", "test",
                        new CircularPlayArea(3, 0, 16), house,
                        List.of(new PlayerSlot(house, house), new PlayerSlot(ownHouse, ownHouse)), List.of(house), GameConfigs.standard(), 1,
                        ownHouse);
                    var grid = new AcousticGrid(0, 6, -61, -58, -1, 1);
                    var cells = new BlockState[grid.cellCount()];
                    java.util.Arrays.fill(cells, Blocks.STONE.defaultBlockState());
                    for (int x : new int[]{1, 3, 5}) for (int y = -60; y <= -59; y++)
                        cells[grid.index(x, y, 0)] = Blocks.AIR.defaultBlockState();
                    var lower = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.EAST);
                    cells[grid.index(door)] = lower;
                    cells[grid.index(door.above())] = lower.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER);
                    var topology = AcousticTopologyCompiler.compile(map, grid, Map.of(), cells);
                    panelFace[0] = topology.portalAt(door).closedPanelFace();
                    for (int i = 0; i < cells.length; i++)
                        level.setBlock(new BlockPos(grid.xAt(i), grid.yAt(i), grid.zAt(i)), cells[i], 2);
                    var runtime = new RuntimeMap(map, "client-knock", level, WorldPurpose.MATCH);
                    var prepared = new PreparedMatchRuntime(runtime, new AcousticRuntime(level, topology), new RuntimePositionPlan(Map.of(
                        0, topology.nightRooms().roomAt(door.west()), 1, topology.nightRooms().roomAt(door.east(3)))));
                    var counts = new RosterCounts(2, 0, 0, 0);
                    var session = manager.sessions.create(MatchId.create(), GameConfigs.standard(),
                        new RosterConfiguration(counts, Set.of("soldier", "washerwoman")), List.of(occupant[0].getUUID(), player.getUUID()),
                        Set.of(player.getUUID()), Map.of(occupant[0].getUUID(), "HouseOccupant", player.getUUID(), "Knocker"), prepared,
                        new RoleRoster(Map.of(), List.of(), counts), net.methanium.veiled.game.content.setup.MatchSetupPlan.empty(), 1);
                    matchId[0] = session.matchId().value();
                    for (var participant : session.players())
                        RoleMutation.initialize(participant, new RoleInstance(session.content().role("soldier")), null, List.of());
                    session.player(occupant[0].getUUID()).setSeatIndex(0);
                    session.player(player.getUUID()).setSeatIndex(1);
                    net.methanium.veiled.game.session.state.AcousticSessionFixture.phase(session, MatchPhase.FREE_DAY);
                    var access = new MatchPortalAccessService(session, topology, level);
                    var states = new MatchPortalStateController(level, topology, access.ownership());
                    states.synchronize(session.phase());
                    active[0] = new net.methanium.veiled.server.lifecycle.ActiveMatch(session, prepared, access, states);
                    manager.matchRuntime.replaceForFixture(active[0]);
                    occupant[0].setPos(house.x(), house.y(), house.z());
                    level.addNewPlayer(occupant[0]);
                    player.setGameMode(GameType.ADVENTURE);
                    player.connection.teleport(3.5, -60, 0.5, 90, 0);
                    access.synchronize();
                });
                context.waitFor(client -> client.player != null
                    && client.player.position().distanceToSqr(new Vec3(3.5, -60, 0.5)) < 0.25
                    && client.level.getBlockState(door).getBlock() instanceof DoorBlock
                    && !client.level.getBlockState(door).getValue(BlockStateProperties.OPEN));
                context.runOnClient(client -> {
                    var dimension = client.level.dimension().identifier();
                    net.methanium.veiled.client.session.ClientPortalPolicyState.matchLoading(matchId[0], dimension);
                    var hit = new net.minecraft.world.phys.BlockHitResult(
                        net.minecraft.world.phys.Vec3.atCenterOf(door), Direction.EAST, door, false);
                    var denied = new net.methanium.veiled.network.payload.gameplay.spatial.PortalInteractionSnapshotPayload(
                        matchId[0], dimension, 1, MatchPhase.FREE_DAY, false, false, List.of(
                            new PortalInteractionRule(
                                door, Direction.EAST, panelFace[0], false, true, false, false)));
                    net.methanium.veiled.client.session.ClientPortalPolicyState.receive(denied);
                    if (net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.invoker()
                            .interact(client.player, client.level, InteractionHand.MAIN_HAND, hit) != InteractionResult.FAIL
                            || client.level.getBlockState(door).getValue(
                                net.minecraft.world.level.block.state.properties.BlockStateProperties.OPEN))
                        throw new AssertionError("Denied protected-door click must not predict an opening");
                    var authorized = new net.methanium.veiled.network.payload.gameplay.spatial.PortalInteractionSnapshotPayload(
                        matchId[0], dimension, 2, MatchPhase.FREE_DAY, false, false, List.of(
                            new PortalInteractionRule(
                                door, Direction.EAST, panelFace[0], true, true, false, false)));
                    net.methanium.veiled.client.session.ClientPortalPolicyState.receive(authorized);
                    if (net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.invoker()
                            .interact(client.player, client.level, InteractionHand.MAIN_HAND, hit) != InteractionResult.SUCCESS
                            || client.level.getBlockState(door).getValue(
                                net.minecraft.world.level.block.state.properties.BlockStateProperties.OPEN))
                        throw new AssertionError("Authorized protected-door click must wait for server state");
                });
                context.waitFor(client -> client.player != null && !client.player.mayBuild()
                    && client.level.getBlockState(door).getBlock() instanceof DoorBlock
                    && AttackBlockCallback.EVENT.invoker().interact(client.player, client.level, InteractionHand.MAIN_HAND,
                        door, Direction.EAST) == InteractionResult.SUCCESS);
                context.getInput().lookAt(door);
                context.waitFor(client -> client.hitResult instanceof net.minecraft.world.phys.BlockHitResult hit
                    && (hit.getBlockPos().equals(door) || hit.getBlockPos().equals(door.above())));
                context.runOnClient(client -> client.mouseHandler.grabMouse());
                context.waitTick();
                context.getInput().pressKey(options -> options.keyAttack);
                try {
                    context.waitFor(client -> heard.get() >= 1 && occupantPackets.get() >= 1);
                } catch (AssertionError failure) {
                    throw new AssertionError("Client attack delivered occupant packets=" + occupantPackets.get()
                        + ", client sounds=" + heard.get(), failure);
                }
                context.waitTicks(10);
                world.runOnServer(server -> server.getPlayerList().getPlayers().getFirst().connection.teleport(2.5, -60, 0.5, 90, 0));
                context.waitFor(client -> Math.abs(client.player.getX() - 2.5) < 0.1);
                context.getInput().lookAt(90, 0);
                context.waitFor(client -> client.hitResult instanceof net.minecraft.world.phys.BlockHitResult hit
                    && (hit.getBlockPos().equals(door) || hit.getBlockPos().equals(door.above())));
                context.getInput().pressKey(options -> options.keyAttack);
                context.waitFor(client -> heard.get() >= 2 && occupantPackets.get() >= 2);
                context.waitTicks(2);
                if (heard.get() != 2 || occupantPackets.get() != 2)
                    throw new AssertionError("Knocker inside the doorway must receive exactly one confirmation per accepted knock");
            } finally {
                context.runOnClient(client -> {
                    net.methanium.veiled.client.session.ClientPortalPolicyState.clear();
                    client.getSoundManager().removeListener(soundListener);
                    client.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(volumes[0]);
                    client.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.BLOCKS).set(volumes[1]);
                });
                world.runOnServer(server -> {
                    if (active[0] != null) {
                        active[0].portalStates().release();
                        active[0].portalAccess().release();
                        ServerRuntime.get(server).matchRuntime.replaceForFixture(original[0]);
                    }
                    if (occupant[0] != null) occupant[0].discard();
                });
            }
        }
    }
}
