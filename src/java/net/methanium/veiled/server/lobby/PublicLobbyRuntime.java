package net.methanium.veiled.server.lobby;

import net.methanium.veiled.spatial.navigation.NavigationTransferAddress;
import net.methanium.veiled.infrastructure.world.preparation.PreparedSpatialRuntime;

import java.util.*;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMode;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.spatial.PlayerMovementPlan;
import net.methanium.veiled.server.spatial.ServerBoundaryCollision;
import net.methanium.veiled.server.spatial.SpatialBoundaryService;
import net.methanium.veiled.server.spatial.LobbyDestinationDelivery;
import net.methanium.veiled.server.spatial.LiveMapPagesDelivery;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol;
import net.methanium.veiled.spatial.SpatialContextKind;
import net.methanium.veiled.spatial.SpatialContextView;
import net.methanium.veiled.infrastructure.world.*;
import net.minecraft.server.level.ServerPlayer;

public final class PublicLobbyRuntime {
    private static final net.methanium.veiled.infrastructure.navigation.runtime.NavigationAccessSnapshot NAVIGATION_ACCESS =
        new net.methanium.veiled.infrastructure.navigation.runtime.NavigationAccessSnapshot(0, true, Set.of());
    private final PreparedSpatialRuntime prepared;
    private final LobbyRelease release;
    private final Map<UUID, ServerPlayer> occupants = new HashMap<>();
    private final net.methanium.veiled.server.spatial.SpatialNavigationDelivery navigation;
    private final LiveMapPagesDelivery cartography;
    private final LobbyDestinationDelivery destinations;
    private final SpatialContextView context;
    private final PlayerMovementPlan movement;
    public PublicLobbyRuntime(PreparedSpatialRuntime prepared, LobbyRelease release, SpatialContextKind kind) {
        this.prepared = prepared;
        this.release = release;
        var map = release.definition();
        var server = prepared.world().level().getServer();
        var contexts = ServerRuntime.get(server).spatialContexts();
        context = new SpatialContextView(prepared.acoustics().contextId(), kind,
            prepared.world().level().dimension().identifier().toString(), map.id(), map.revision(), map.artifactRevision());
        movement = kind == SpatialContextKind.PUBLIC_LOBBY
            ? PlayerMovementPlan.mapOnly(map)
            : PlayerMovementPlan.UNRESTRICTED;
        navigation = new net.methanium.veiled.server.spatial.SpatialNavigationDelivery(server, contexts, context, prepared.navigation());
        var archive = prepared.cartography();
        cartography = new LiveMapPagesDelivery(server, contexts, context,
            archive == null ? map.cartography() : archive.document(), archive == null ? null : archive.retain());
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
    public java.util.concurrent.CompletableFuture<Void> closeCartography() { return cartography.close(); }
    public void requestCartography(ServerPlayer player, LiveMapPagesProtocol.Request request) {
        if (contains(player)) cartography.request(player, request);
    }
    public void cancelCartography(ServerPlayer player, LiveMapPagesProtocol.Cancel cancel) {
        if (contains(player)) cartography.cancel(player, cancel);
    }
    public void requestNavigation(ServerPlayer player, UUID id, long sequence, String hash, NavigationTransferAddress page) { navigation.request(player, id, sequence, hash, page); }
    public void selectLocation(ServerPlayer player, String id) {
        if (!contains(player)) throw new IllegalArgumentException("Not a lobby occupant");
        var location = release.definition().spatial().locations().stream().filter(value -> value.id().equals(id)).findFirst()
            .orElseThrow(() -> new IllegalArgumentException("Unknown lobby location: " + id));
        net.methanium.veiled.server.ServerRuntime.get(prepared.world().level().getServer()).spatialContexts()
            .guidance(player, location.id(), location.target().target(), false,
                net.methanium.veiled.map.persistence.LegacySourceReader.destinationId(
                    release.definition().id(), "location/" + location.id(), location.target()));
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
        navigation.tick(occupants.values(), player -> NAVIGATION_ACCESS);
        cartography.tick(occupants.values());
        occupants.values().forEach(destinations::publish);
    }
}
