package net.methanium.veiled.server.lobby;

import net.methanium.veiled.server.connection.*;

import net.methanium.veiled.infrastructure.world.preparation.PreparedSpatialRuntime;

import java.util.*;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMode;
import net.methanium.veiled.server.connection.MinecraftPlayerAdapter;
import net.methanium.veiled.server.spatial.VoiceContributionLease;
import net.methanium.veiled.infrastructure.world.*;
import net.minecraft.server.level.ServerPlayer;

public final class PublicLobbyRuntime {
    private final PreparedSpatialRuntime prepared;
    private final LobbyRelease release;
    private final VoiceContributionLease voice;
    private final AutoCloseable pin;
    private final Map<UUID, ServerPlayer> occupants = new HashMap<>();
    private final net.methanium.veiled.server.spatial.SpatialNavigationDelivery navigation;
    private final net.methanium.veiled.server.spatial.LiveCartographyDelivery cartography;
    public PublicLobbyRuntime(PreparedSpatialRuntime prepared, LobbyRelease release, VoiceContributionLease voice, AutoCloseable pin) {
        this(prepared, release, voice, pin, net.methanium.veiled.spatial.SpatialContextKind.PUBLIC_LOBBY);
    }
    public PublicLobbyRuntime(PreparedSpatialRuntime prepared, LobbyRelease release, VoiceContributionLease voice, AutoCloseable pin,
            net.methanium.veiled.spatial.SpatialContextKind kind) {
        this.prepared = prepared; this.release = release; this.voice = voice; this.pin = pin;
        var map = release.definition();
        navigation = new net.methanium.veiled.server.spatial.SpatialNavigationDelivery(prepared.world().level().getServer(),
            net.methanium.veiled.server.ServerRuntime.get(prepared.world().level().getServer()).spatialContexts(),
            new net.methanium.veiled.spatial.SpatialContextView(prepared.acoustics().contextId(), kind,
                prepared.world().level().dimension().identifier().toString(), map.id(), map.revision(), map.artifactRevision()), prepared.navigation());
        cartography = new net.methanium.veiled.server.spatial.LiveCartographyDelivery(prepared.world().level().getServer(),
            net.methanium.veiled.server.ServerRuntime.get(prepared.world().level().getServer()).spatialContexts(),
            new net.methanium.veiled.spatial.SpatialContextView(prepared.acoustics().contextId(), kind,
                prepared.world().level().dimension().identifier().toString(), map.id(), map.revision(), map.artifactRevision()), map.cartography());
    }
    public PreparedSpatialRuntime prepared() { return prepared; }
    public LobbyRelease release() { return release; }
    public WorldLocation destination() { return new WorldLocation(prepared.world().level(), release.definition().daySpawn()); }
    public List<ServerPlayer> occupants() { return List.copyOf(occupants.values()); }
    public void admit(ServerPlayer player) {
        if (player.level() != prepared.world().level()) throw new IllegalArgumentException("Lobby admission requires physical presence");
        occupants.put(player.getUUID(), player);
    }
    public void forget(ServerPlayer player) { occupants.remove(player.getUUID(), player); navigation.forget(player.getUUID()); cartography.forget(player.getUUID()); }
    public void requestCartography(ServerPlayer player, UUID id, long sequence, String hash) { cartography.request(player, id, sequence, hash); }
    public void requestNavigation(ServerPlayer player, UUID id, long sequence, String hash) { navigation.request(player, id, sequence, hash); }
    public void selectLocation(ServerPlayer player, String id) {
        if (occupants.get(player.getUUID()) != player || player.level() != prepared.world().level()) throw new IllegalArgumentException("Not a lobby occupant");
        var location = release.definition().spatial().locations().stream().filter(value -> value.id().equals(id)).findFirst()
            .orElseThrow(() -> new IllegalArgumentException("Unknown lobby location: " + id));
        net.methanium.veiled.server.ServerRuntime.get(prepared.world().level().getServer()).spatialContexts()
            .guidance(player, location.id(), location.target().target());
    }
    public void tick() {
        var level = prepared.world().level();
        for (var player : List.copyOf(occupants.values())) {
            if (player.level() == level && level.getServer().getPlayerList().getPlayer(player.getUUID()) == player && !player.isRemoved()) continue;
            forget(player);
            if (level.getServer().getPlayerList().getPlayer(player.getUUID()) == player && !player.isRemoved())
                net.methanium.veiled.server.ServerRuntime.get(level.getServer()).scenes().leave(player);
        }
        for (var player : occupants.values()) {
            var map = release.definition();
            if (!map.playArea().contains(player.getX(), player.getZ()) || !map.verticalBounds().contains(player.getY())) {
                net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(level.getServer()).transitioning(player);
                var manager = net.methanium.veiled.server.ServerRuntime.get(level.getServer());
                manager.spatialContexts().clear(player);
                MinecraftPlayerAdapter.teleport(player, level, map.daySpawn());
                if (!map.daySpawn().target().contains(player.getX(), player.getY(), player.getZ()))
                    throw new IllegalStateException("Lobby boundary recovery failed");
            }
        }
        prepared.acoustics().tick(occupants.values(), AcousticMode.DAY);
        navigation.tick(occupants.values(), player -> new net.methanium.veiled.infrastructure.navigation.runtime.NavigationAccessSnapshot(0, true, Set.of()));
        cartography.tick(occupants.values());
    }
    public void revoke() { voice.close(); }
    public void released() throws Exception { pin.close(); }
}
