package net.methanium.veiled.server;

import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferAddress;
import net.methanium.veiled.game.session.state.*;

import java.util.UUID;
import java.util.function.Supplier;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.server.lobby.PublicLobbyCoordinator;
import net.methanium.veiled.server.spatial.PlayerSpatialContexts;
import net.minecraft.server.level.ServerPlayer;

public final class SpatialAssetRequests {
    private final PlayerSpatialContexts spatialContexts;
    private final MapPreviewCoordinator previews;
    private final PublicLobbyCoordinator publicLobby;
    private final Supplier<GameSession> session;
    private final UpcomingMatchCartography lobbyCartography;

    SpatialAssetRequests(PlayerSpatialContexts spatialContexts, MapPreviewCoordinator previews,
            PublicLobbyCoordinator publicLobby, Supplier<GameSession> session, UpcomingMatchCartography lobbyCartography) {
        this.spatialContexts = spatialContexts; this.previews = previews; this.publicLobby = publicLobby;
        this.session = session; this.lobbyCartography = lobbyCartography;
    }

    public void requestNavigationGraph(ServerPlayer player, UUID context, long sequence, String hash, NavigationTransferAddress page) {
        if (!spatialContexts.matches(player, new net.methanium.veiled.spatial.SpatialContextId(context), sequence)) return;
        if (previews.requestNavigation(player, context, sequence, hash, page)) return;
        var lobby = publicLobby.readyLobby().orElse(null);
        if (lobby != null && lobby.prepared().acoustics().contextId().value().equals(context)) {
            lobby.requestNavigation(player, context, sequence, hash, page);
            return;
        }
        var active = session.get();
        if (active != null && active.findPlayer(player.getUUID()) != null
                 && active.host() instanceof net.methanium.veiled.server.match.MinecraftMatchHost host)
            host.requestNavigationGraph(player, context, sequence, hash, page);
    }
    public void requestCartography(UUID player, UUID match, String hash) {
        lobbyCartography.request(player, match, hash);
    }
    public void requestLiveCartography(ServerPlayer player, UUID context, long sequence, String hash) {
        if (!spatialContexts.matches(player, new net.methanium.veiled.spatial.SpatialContextId(context), sequence)) return;
        if (previews.requestCartography(player, context, sequence, hash)) return;
        var lobby = publicLobby.readyLobby().orElse(null);
        if (lobby != null && lobby.prepared().acoustics().contextId().value().equals(context)) {
            lobby.requestCartography(player, context, sequence, hash);
            return;
        }
        if (session.get() != null && session.get().findPlayer(player.getUUID()) != null
                && session.get().host() instanceof net.methanium.veiled.server.match.MinecraftMatchHost host)
            host.requestCartography(player, context, sequence, hash);
    }
}
