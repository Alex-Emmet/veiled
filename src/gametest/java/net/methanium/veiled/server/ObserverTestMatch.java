package net.methanium.veiled.server;

import net.methanium.veiled.map.cartography.model.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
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
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchId;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;
import net.methanium.veiled.position.RuntimePositionPlan;
import net.methanium.veiled.infrastructure.world.*;
import net.minecraft.server.level.ServerLevel;

/** A short-lived active match for exercising real server and client adapters. */
public final class ObserverTestMatch implements AutoCloseable {
    final GameManager manager;
    final GameSession session;
    final RuntimeMap world;
    private final net.methanium.veiled.server.lifecycle.ActiveMatch previous;
    private final AcousticRuntime acoustics;

    public GameSession session() { return session; }

    public ObserverTestMatch(GameManager manager, ServerLevel level, PositionRegion spawn, List<UUID> participants) {
        this(manager, level, spawn, participants, null);
    }

    ObserverTestMatch(GameManager manager, ServerLevel level, PositionRegion spawn, List<UUID> participants, RuntimeMap owned) {
        this(manager, level, spawn, participants, owned, null);
    }

    ObserverTestMatch(GameManager manager, ServerLevel level, PositionRegion spawn, List<UUID> participants, RuntimeMap owned,
            net.methanium.veiled.map.cartography.model.CartographyDefinition cartography) {
        this.manager = manager;
        previous = manager.matchRuntime.active();
        var slots = participants.stream().map(id -> new PlayerSlot(spawn,
            new PositionRegion(spawn.x() + 20, spawn.y(), spawn.z(), 0, 0, 1))).toList();
        var definition = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "observer-test", "Observer test", "test",
            new CircularPlayArea(spawn.x(), spawn.z(), 32), VerticalPlayBounds.aroundPositions(spawn, spawn, slots, List.of(spawn)),
            spawn, slots, List.of(spawn), GameConfigs.standard(), 1, spawn, cartography);
        world = new RuntimeMap(definition, owned == null ? "observer-test-" + UUID.randomUUID() : owned.runtimeId(), level,
            owned == null ? WorldPurpose.MATCH : owned.purpose());
        int x = (int) Math.floor(spawn.x()), y = (int) Math.floor(spawn.y()), z = (int) Math.floor(spawn.z());
        var grid = new AcousticGrid(x - 8, x + 8, y, y + 3, z - 8, z + 8);
        // Compile using the same detached pipeline as a published map.
        var cells = new net.minecraft.world.level.block.state.BlockState[grid.cellCount()];
        for (int i = 0; i < cells.length; i++) cells[i] = level.getBlockState(new net.minecraft.core.BlockPos(grid.xAt(i), grid.yAt(i), grid.zAt(i)));
        var topology = AcousticTopologyCompiler.compile(definition, grid, Map.of(), cells);
        acoustics = new AcousticRuntime(level, topology);
        var prepared = new PreparedMatchRuntime(world, acoustics, new RuntimePositionPlan(Map.of()));
        var counts = new RosterCounts(participants.size(), 0, 0, 0);
        var rolePool = manager.content.roles().values().stream()
            .filter(role -> role.team() == Team.GOOD && role.archetype() == RoleArchetype.VILLAGER)
            .map(RoleDefinition::id).collect(java.util.stream.Collectors.toUnmodifiableSet());
        session = manager.sessions.create(MatchId.create(), GameConfigs.standard(),
            new RosterConfiguration(counts, rolePool), participants, Set.copyOf(participants), Map.of(), prepared,
            new RoleRoster(Map.of(), List.of(), counts), net.methanium.veiled.game.content.setup.MatchSetupPlan.empty(), 1);
        for (int i = 0; i < participants.size(); i++) {
            session.player(participants.get(i)).setRole(new RoleInstance(manager.content.role("soldier")));
            session.player(participants.get(i)).setSeatIndex(i);
        }
        net.methanium.veiled.game.session.state.AcousticSessionFixture.phase(session, MatchPhase.FREE_DAY);
        manager.matchRuntime.replaceForFixture(new net.methanium.veiled.server.lifecycle.ActiveMatch(session, prepared));
    }

    static net.minecraft.server.level.ServerPlayer player(GameManager manager, String name) {
        var cookie = net.minecraft.server.network.CommonListenerCookie.createInitial(new com.mojang.authlib.GameProfile(UUID.randomUUID(), name), false);
        var player = new net.minecraft.server.level.ServerPlayer(manager.server, manager.server.overworld(), cookie.gameProfile(), cookie.clientInformation());
        var connection = new net.minecraft.network.Connection(net.minecraft.network.protocol.PacketFlow.SERVERBOUND);
        new io.netty.channel.embedded.EmbeddedChannel(connection);
        manager.server.getPlayerList().placeNewPlayer(connection, player, cookie);
        manager.connections.pendingConnections.remove(player.getUUID());
        return player;
    }

    @Override public void close() {
        try {
            manager.observerCoordinator.evacuateMatch(session.matchId());
            for (var participant : session.players()) {
                var player = manager.server.getPlayerList().getPlayer(participant.id());
                if (player != null && !player.isRemoved()) manager.scenes().enterLobby(player);
            }
        }
        finally {
            acoustics.release();
            manager.matchRuntime.replaceForFixture(previous);
            manager.tabs.publish(true);
        }
    }
}
