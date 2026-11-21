package net.methanium.veiled.server.lobby;

import net.methanium.veiled.infrastructure.world.preparation.PreparedSpatialRuntime;

import java.util.*;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMode;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.position.boundary.BoundarySnapshot;
import net.methanium.veiled.server.spatial.PlayerMovementPlan;
import net.methanium.veiled.server.spatial.ServerBoundaryCollision;
import net.methanium.veiled.server.spatial.SpatialBoundaryService;
import net.methanium.veiled.server.spatial.VoiceContributionLease;
import net.methanium.veiled.server.spatial.LobbyDestinationDelivery;
import net.methanium.veiled.spatial.SpatialContextKind;
import net.methanium.veiled.spatial.SpatialContextView;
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
    private final LobbyDestinationDelivery destinations;
    private final SpatialContextView context;
    private final PlayerMovementPlan movement;
    public PublicLobbyRuntime(PreparedSpatialRuntime prepared, LobbyRelease release, VoiceContributionLease voice, AutoCloseable pin) {
        this(prepared, release, voice, pin, SpatialContextKind.PUBLIC_LOBBY);
    }
    public PublicLobbyRuntime(PreparedSpatialRuntime prepared, LobbyRelease release, VoiceContributionLease voice, AutoCloseable pin,
            SpatialContextKind kind) {
        this.prepared = prepared; this.release = release; this.voice = voice; this.pin = pin;
        var map = release.definition();
        var server = prepared.world().level().getServer();
        var contexts = ServerRuntime.get(server).spatialContexts();
        context = new SpatialContextView(prepared.acoustics().contextId(), kind,
            prepared.world().level().dimension().identifier().toString(), map.id(), map.revision(), map.artifactRevision());
        movement = kind == SpatialContextKind.PUBLIC_LOBBY
            ? new PlayerMovementPlan(new BoundarySnapshot(List.of(PlayerMovementPlan.mapVolume(map))), null, 0)
            : PlayerMovementPlan.UNRESTRICTED;
        navigation = new net.methanium.veiled.server.spatial.SpatialNavigationDelivery(server, contexts, context, prepared.navigation());
        cartography = new net.methanium.veiled.server.spatial.LiveCartographyDelivery(server, contexts, context, map.cartography());
        destinations = new LobbyDestinationDelivery(contexts, context, kind == SpatialContextKind.PUBLIC_LOBBY ? map.spatial().locations() : List.of());
    }
    public SpatialBoundaryService.Projection boundary(ServerPlayer player) {
        return contains(player)
            ? new SpatialBoundaryService.Projection(context, prepared.world().level(), movement)
            : null;
    }
    public PreparedSpatialRuntime prepared() { return prepared; }
    public LobbyRelease release() { return release; }
    public WorldLocation destination() { return new WorldLocation(prepared.world().level(), release.definition().daySpawn()); }
    public List<ServerPlayer> occupants() { return List.copyOf(occupants.values()); }
    public boolean ownsOccupant(ServerPlayer player) { return occupants.get(player.getUUID()) == player; }
    public boolean contains(ServerPlayer player) {
        var level = prepared.world().level();
        return ownsOccupant(player) && player.level() == level
            && level.getServer().getPlayerList().getPlayer(player.getUUID()) == player && !player.isRemoved();
    }
    public void admit(ServerPlayer player) {
        if (player.level() != prepared.world().level()) throw new IllegalArgumentException("Lobby admission requires physical presence");
        occupants.put(player.getUUID(), player);
        if (context.kind() == SpatialContextKind.PUBLIC_LOBBY)
            ServerRuntime.get(player.level().getServer()).boundaries().refresh(player);
    }
    public void forget(ServerPlayer player) {
        if (ownsOccupant(player)) occupants.remove(player.getUUID());
        navigation.forget(player);
        cartography.forget(player);
        destinations.forget(player);
    }
    public void requestCartography(ServerPlayer player, UUID id, long sequence, String hash) { cartography.request(player, id, sequence, hash); }
    public void requestNavigation(ServerPlayer player, UUID id, long sequence, String hash) { navigation.request(player, id, sequence, hash); }
    public void selectLocation(ServerPlayer player, String id) {
        if (!contains(player)) throw new IllegalArgumentException("Not a lobby occupant");
        var location = release.definition().spatial().locations().stream().filter(value -> value.id().equals(id)).findFirst()
            .orElseThrow(() -> new IllegalArgumentException("Unknown lobby location: " + id));
        net.methanium.veiled.server.ServerRuntime.get(prepared.world().level().getServer()).spatialContexts()
            .guidance(player, location.id(), location.target().target());
    }
    public void tick() {
        var level = prepared.world().level();
        var scenes = ServerRuntime.get(level.getServer()).scenes();
        var boundaries = ServerRuntime.get(level.getServer()).boundaries();
        var map = release.definition();
        for (var player : List.copyOf(occupants.values())) {
            if (!contains(player)) {
                forget(player);
                if (level.getServer().getPlayerList().getPlayer(player.getUUID()) == player && !player.isRemoved()) {
                    if (net.methanium.veiled.infrastructure.world.runtime.RuntimeDimensionIds.isRuntime(player.level())) {
                        scenes.leave(player);
                    } else {
                        scenes.requestLobby(player);
                    }
                }
            } else if (context.kind() == SpatialContextKind.PUBLIC_LOBBY
                    ? !ServerBoundaryCollision.acceptsPose(boundaries.collisionPlan(player), player)
                    : !map.playArea().contains(player.getX(), player.getZ()) || !map.verticalBounds().contains(player.getY())) {
                scenes.requestLobby(player);
            }
        }
        prepared.acoustics().tick(occupants.values(), AcousticMode.DAY);
        navigation.tick(occupants.values(), player -> new net.methanium.veiled.infrastructure.navigation.runtime.NavigationAccessSnapshot(0, true, Set.of()));
        cartography.tick(occupants.values());
        occupants.values().forEach(destinations::publish);
    }
    public void revoke() { voice.close(); }
    public void released() throws Exception { pin.close(); }
}
