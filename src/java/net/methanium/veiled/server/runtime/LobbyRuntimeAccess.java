package net.methanium.veiled.server.runtime;

import net.methanium.veiled.server.*;

import net.methanium.veiled.server.lobby.PublicLobbyCoordinator;
import net.methanium.veiled.network.payload.spatial.SelectLobbyDestinationPayload;
import net.methanium.veiled.spatial.SpatialContextId;
import net.methanium.veiled.spatial.SpatialContextKind;
import net.minecraft.server.level.ServerPlayer;

public final class LobbyRuntimeAccess {
    public enum SelectionResult { ACCEPTED, STALE_CONTEXT, UNAVAILABLE, UNKNOWN_LOCATION }

    private final PublicLobbyCoordinator publicLobby;
    private final MapPreviewCoordinator previews;
    public LobbyRuntimeAccess(PublicLobbyCoordinator publicLobby, MapPreviewCoordinator previews) {
        this.publicLobby = publicLobby; this.previews = previews;
    }

    public net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> lobbyDimension() {
        return publicLobby.currentDestination().level().dimension();
    }




    public boolean isLobbyLevel(net.minecraft.world.level.Level level) { return publicLobby.owns(level) || previews.compiledRuntime(level) != null; }
    public net.methanium.veiled.server.lobby.PublicLobbyRuntime lobbyRuntime(net.minecraft.world.level.Level level) {
        return publicLobby.readyLobby().filter(lobby -> lobby.prepared().world().level() == level).orElseGet(() -> previews.compiledRuntime(level));
    }
    public void guideToLocation(ServerPlayer player, String location) {
        var runtime = lobbyRuntime(player.level());
        if (runtime == null) throw new IllegalStateException("No compiled lobby or preview is active here");
        runtime.selectLocation(player, location);
    }
    public SelectionResult selectDestination(ServerPlayer player, SelectLobbyDestinationPayload request) {
        var server = player.level().getServer();
        if (!server.isSameThread()) throw new IllegalStateException("Lobby selection requires server thread");
        var contexts = ServerRuntime.get(server).spatialContexts();
        var id = new SpatialContextId(request.contextId());
        if (!contexts.canPublishDependents(player, id, request.contextSequence())) return SelectionResult.STALE_CONTEXT;
        var runtime = publicLobby.readyLobby().orElse(null);
        if (runtime == null || !runtime.contains(player) || !runtime.prepared().acoustics().contextId().equals(id))
            return SelectionResult.UNAVAILABLE;
        var context = contexts.current(player).context().orElseThrow();
        if (context.kind() != SpatialContextKind.PUBLIC_LOBBY || context.metadataRevision() != request.metadataRevision()
                || runtime.release().definition().revision() != request.metadataRevision()) return SelectionResult.STALE_CONTEXT;
        if (runtime.release().definition().spatial().locations().stream().noneMatch(location -> location.id().equals(request.locationId())))
            return SelectionResult.UNKNOWN_LOCATION;
        runtime.selectLocation(player, request.locationId());
        return SelectionResult.ACCEPTED;
    }
    public boolean permitsLobbyChange(net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos pos, net.minecraft.world.level.block.state.BlockState next) {
        var runtime = lobbyRuntime(level);
        return net.methanium.veiled.server.lobby.LobbyInteractionPolicy.permitsChange(runtime, level, pos, next);
    }
}
