package net.methanium.veiled.server.runtime;

import net.methanium.veiled.server.*;

import net.methanium.veiled.server.lobby.PublicLobbyCoordinator;
import net.minecraft.server.level.ServerPlayer;

public final class LobbyRuntimeAccess {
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
    public boolean permitsLobbyChange(net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos pos, net.minecraft.world.level.block.state.BlockState next) {
        var runtime = lobbyRuntime(level);
        return net.methanium.veiled.server.lobby.LobbyInteractionPolicy.permitsChange(runtime, level, pos, next);
    }
}
