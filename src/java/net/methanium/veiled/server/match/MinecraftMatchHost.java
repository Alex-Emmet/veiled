package net.methanium.veiled.server.match;

import java.util.UUID;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.MatchHost;
import net.methanium.veiled.game.MatchPresentation;
import net.methanium.veiled.game.MatchViews;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.map.WorldManager;
import net.methanium.veiled.position.PlayerMovementPort;
import net.methanium.veiled.server.InventoryPolicy;
import net.methanium.veiled.server.MinecraftPlayerAdapter;
import net.methanium.veiled.server.PlayerSafetyPolicy;
import net.methanium.veiled.server.VeiledInventoryPolicy;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.clock.ClockTimeMarker;
import net.minecraft.world.clock.ClockTimeMarkers;
import net.minecraft.world.level.GameType;

public final class MinecraftMatchHost implements MatchHost {
    private final MinecraftServer server;
    private final MapDefinition map;
    private final WorldManager worlds;
    private final MinecraftMovementPort movement = new MinecraftMovementPort(this);

    public MinecraftMatchHost(MinecraftServer server, MapDefinition map, WorldManager worlds) {
        this.server = server;
        this.map = map;
        this.worlds = worlds;
    }

    public long currentTick() { return server.getTickCount(); }

    @Override
    public PlayerMovementPort movement() { return movement; }

    public ServerPlayer player(UUID id) {
        return server == null ? null : server.getPlayerList().getPlayer(id);
    }

    public String playerName(UUID id) {
        ServerPlayer player = player(id);
        return player == null ? id.toString() : player.getName().getString();
    }

    public ServerLevel levelFor(PositionRegion region) {
        return worlds.requireLoaded(map.worldTemplateId());
    }

    public void teleport(ServerPlayer player, PositionRegion region) {
        MinecraftPlayerAdapter.teleport(player, levelFor(region), region);
    }

    public void moveMapClock(ResourceKey<ClockTimeMarker> marker) {
        ServerLevel level = levelFor(map.daySpawn());
        var clock = level.dimensionType().defaultClock().orElseThrow(() ->
            new IllegalStateException("Map world has no default clock: " + map.worldTemplateId()));
        level.clockManager().moveToTimeMarker(clock, marker);
    }

    @Override
    public void setDaytime(boolean daytime) {
        moveMapClock(daytime ? ClockTimeMarkers.DAY : ClockTimeMarkers.NIGHT);
    }

    @Override
    public MatchPresentation presentation(GameSession session) {
        return new MinecraftPresentation(session, server, this);
    }

    @Override
    public MatchViews views(GameSession session) {
        return new MatchViewPublisher(session, this);
    }

    public void initializeParticipant(UUID id, PositionRegion house) {
        ServerPlayer player = player(id);
        if (player == null) return;
        PlayerSafetyPolicy.enforce(player);
        player.setGameMode(GameType.ADVENTURE);
        InventoryPolicy.clear(player);
        teleport(player, house);
    }

    public void prepareReconnectedParticipant(UUID id) {
        ServerPlayer player = player(id);
        if (player == null) return;
        PlayerSafetyPolicy.enforce(player);
        player.setGameMode(GameType.ADVENTURE);
    }

    public void enforceRestrictedInventory(UUID id) {
        ServerPlayer player = player(id);
        if (player != null) VeiledInventoryPolicy.enforceRestrictedStorage(player);
    }

    public void releaseParticipant(UUID id, PositionRegion waitingSpawn) {
        ServerPlayer player = player(id);
        if (player == null) return;
        PlayerSafetyPolicy.release(player);
        InventoryPolicy.clear(player);
        player.setGameMode(GameType.ADVENTURE);
        if (waitingSpawn != null) teleport(player, waitingSpawn);
    }
}
