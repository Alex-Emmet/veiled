package net.methanium.veiled.server;

import net.methanium.veiled.game.participant.player.GamePlayer.RoleMutation;
import net.methanium.veiled.map.cartography.model.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.PlayArea;
import net.methanium.veiled.position.boundary.BoundaryCompiler;
import net.methanium.veiled.position.boundary.BoundaryGeometryContract;
import net.methanium.veiled.server.spatial.PlayerMovementPlan;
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
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;

/** A short-lived active match for exercising real server and client adapters. */
public final class ObserverTestMatch implements AutoCloseable {
    final GameManager manager;
    final GameSession session;
    final RuntimeMap world;
    private final net.methanium.veiled.server.lifecycle.ActiveMatch previous;
    private final AcousticRuntime acoustics;

    public GameSession session() { return session; }

    public ObserverTestMatch(GameManager manager, ServerLevel level, PositionRegion spawn, List<UUID> participants) {
        this(manager, level, spawn, participants, null, null, null);
    }

    public ObserverTestMatch(GameManager manager, ServerLevel level, PositionRegion spawn, List<UUID> participants,
            RosterConfiguration rosterConfiguration) {
        this(manager, level, spawn, participants, null, null, rosterConfiguration);
    }

    ObserverTestMatch(GameManager manager, ServerLevel level, PositionRegion spawn, List<UUID> participants, RuntimeMap owned) {
        this(manager, level, spawn, participants, owned, null);
    }

    ObserverTestMatch(GameManager manager, ServerLevel level, PositionRegion spawn, List<UUID> participants, RuntimeMap owned,
            net.methanium.veiled.map.cartography.model.CartographyDefinition cartography) {
        this(manager, level, spawn, participants, owned, cartography, null);
    }

    ObserverTestMatch(GameManager manager, ServerLevel level, PositionRegion spawn, List<UUID> participants, PlayArea pagedBoundary) {
        this(manager, level, spawn, participants, null, null, null, pagedBoundary);
    }

    private ObserverTestMatch(GameManager manager, ServerLevel level, PositionRegion spawn, List<UUID> participants, RuntimeMap owned,
            net.methanium.veiled.map.cartography.model.CartographyDefinition cartography, RosterConfiguration rosterConfiguration) {
        this(manager, level, spawn, participants, owned, cartography, rosterConfiguration, null);
    }

    private ObserverTestMatch(GameManager manager, ServerLevel level, PositionRegion spawn, List<UUID> participants, RuntimeMap owned,
            net.methanium.veiled.map.cartography.model.CartographyDefinition cartography, RosterConfiguration rosterConfiguration,
            PlayArea pagedBoundary) {
        this.manager = manager;
        previous = manager.matchRuntime.active();
        var slots = participants.stream().map(id -> new PlayerSlot(spawn,
            new PositionRegion(spawn.x() + 20, spawn.y(), spawn.z(), 0, 0, 1))).toList();
        var meeting = new PositionRegion(spawn.x() - 8, spawn.y(), spawn.z(), 0, 0, 1);
        var definition = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "observer-test", "Observer test", "test",
            pagedBoundary == null ? new CircularPlayArea(spawn.x(), spawn.z(), 32) : pagedBoundary,
            VerticalPlayBounds.aroundPositions(spawn, meeting, slots, List.of(spawn)),
            spawn, slots, List.of(spawn), GameConfigs.standard(), 1, meeting, cartography, 1,
            net.methanium.veiled.map.model.MapKind.MATCH, net.methanium.veiled.map.spatial.SpatialMetadata.EMPTY, null,
            net.methanium.veiled.map.navigation.PathNetworkDefinition.EMPTY,
            pagedBoundary == null ? null : BoundaryGeometryContract.V2.compilerVersion());
        world = new RuntimeMap(definition, owned == null ? "observer-test-" + UUID.randomUUID() : owned.runtimeId(), level,
            owned == null ? WorldPurpose.MATCH : owned.purpose());
        int x = (int) Math.floor(spawn.x()), y = (int) Math.floor(spawn.y()), z = (int) Math.floor(spawn.z());
        var grid = new AcousticGrid(x - 8, x + 8, y, y + 3, z - 8, z + 8);
        // Compile using the same detached pipeline as a published map.
        var cells = new net.minecraft.world.level.block.state.BlockState[grid.cellCount()];
        for (int i = 0; i < cells.length; i++) cells[i] = level.getBlockState(new net.minecraft.core.BlockPos(grid.xAt(i), grid.yAt(i), grid.zAt(i)));
        var topology = AcousticTopologyCompiler.compile(definition, grid, Map.of(), cells);
        acoustics = new AcousticRuntime(level, topology);
        var mapBoundary = pagedBoundary == null ? null
            : BoundaryCompiler.forContract(definition.boundaryContract()).compile(PlayerMovementPlan.mapVolume(definition));
        var prepared = new PreparedMatchRuntime(world, acoustics, new RuntimePositionPlan(Map.of()), null,
            java.util.concurrent.CompletableFuture.completedFuture(null), mapBoundary);
        if (rosterConfiguration == null) {
            var rolePool = manager.content.roles().values().stream()
                .filter(role -> role.team() == Team.GOOD && role.archetype() == RoleArchetype.VILLAGER)
                .map(RoleDefinition::id).collect(java.util.stream.Collectors.toUnmodifiableSet());
            rosterConfiguration = new RosterConfiguration(new RosterCounts(participants.size(), 0, 0, 0), rolePool);
        }
        session = manager.sessions.create(MatchId.create(), GameConfigs.standard(),
            rosterConfiguration, participants, Set.copyOf(participants), Map.of(), prepared,
            new RoleRoster(Map.of(), List.of(), rosterConfiguration.publicCounts()),
            net.methanium.veiled.game.content.setup.MatchSetupPlan.empty(), 1);
        for (int i = 0; i < participants.size(); i++) {
            var participant = session.player(participants.get(i));
            RoleMutation.initialize(participant, new RoleInstance(manager.content.role("soldier")), null, List.of());
            participant.setSeatIndex(i);
        }
        net.methanium.veiled.game.session.state.AcousticSessionFixture.phase(session, MatchPhase.FREE_DAY);
        manager.matchRuntime.replaceForFixture(new net.methanium.veiled.server.lifecycle.ActiveMatch(session, prepared));
    }

    public static ServerPlayer player(GameManager manager, String name) {
        return player(manager, new com.mojang.authlib.GameProfile(UUID.randomUUID(), name));
    }

    static ServerPlayer player(GameManager manager, com.mojang.authlib.GameProfile identity) {
        var cookie = CommonListenerCookie.createInitial(identity, false);
        var player = new ServerPlayer(manager.server, manager.server.overworld(), cookie.gameProfile(), cookie.clientInformation());
        var connection = new net.minecraft.network.Connection(net.minecraft.network.protocol.PacketFlow.SERVERBOUND);
        new io.netty.channel.embedded.EmbeddedChannel(connection);
        manager.server.getPlayerList().placeNewPlayer(connection, player, cookie);
        manager.connections.pendingConnections.remove(player.getUUID());
        return player;
    }

    static ServerPlayer obsoletePlayer(ServerPlayer player) {
        var cookie = CommonListenerCookie.createInitial(player.getGameProfile(), false);
        try {
            return new ServerPlayer(player.level().getServer(), player.level(), cookie.gameProfile(), cookie.clientInformation());
        } finally {
            // Minecraft shares the advancement tracker between player objects with the same UUID.
            player.getAdvancements().setPlayer(player);
        }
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
