package net.methanium.veiled.server;

import static net.methanium.veiled.network.payload.cartography.CartographyManifestPayload.PREVIEW;

import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferAddress;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol;
import net.methanium.veiled.game.session.state.*;

import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.server.lobby.PublicLobbyCoordinator;
import net.methanium.veiled.server.lobby.PublicLobbyRuntime;
import net.methanium.veiled.server.match.MinecraftMatchHost;
import net.methanium.veiled.server.spatial.PlayerSpatialContexts;
import net.methanium.veiled.spatial.SpatialContextId;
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
        var host = matchHost(player);
        if (host != null) host.requestNavigationGraph(player, context, sequence, hash, page);
    }
    public void requestLiveMapPage(ServerPlayer player, LiveMapPagesProtocol.Request request) {
        if (PREVIEW.equals(request.scope().context())) {
            lobbyCartography.request(player, request);
            return;
        }
        routeCartography(player, request.scope(), lobby -> lobby.requestCartography(player, request),
            match -> match.requestCartography(player, request));
    }

    public void cancelLiveMapView(ServerPlayer player, LiveMapPagesProtocol.Cancel cancel) {
        if (PREVIEW.equals(cancel.scope().context())) {
            lobbyCartography.cancel(player, cancel);
            return;
        }
        routeCartography(player, cancel.scope(), lobby -> lobby.cancelCartography(player, cancel),
            match -> match.cancelCartography(player, cancel));
    }

    private void routeCartography(ServerPlayer player, LiveMapPagesProtocol.Scope scope,
            Consumer<PublicLobbyRuntime> handleLobby, Consumer<MinecraftMatchHost> handleMatch) {
        if (!spatialContexts.matches(player, new SpatialContextId(scope.context()), scope.sequence())) return;
        var lobby = cartographyLobby(player, scope.context());
        if (lobby != null) {
            handleLobby.accept(lobby);
            return;
        }
        var host = matchHost(player);
        if (host != null) handleMatch.accept(host);
    }

    private PublicLobbyRuntime cartographyLobby(ServerPlayer player, UUID context) {
        var preview = previews.compiledRuntime(player.level());
        if (preview != null && preview.prepared().acoustics().contextId().value().equals(context)) return preview;
        return publicLobby.readyLobby().filter(lobby -> lobby.prepared().acoustics().contextId().value().equals(context))
            .orElse(null);
    }

    private MinecraftMatchHost matchHost(ServerPlayer player) {
        var active = session.get();
        return active != null && active.findPlayer(player.getUUID()) != null
            && active.host() instanceof MinecraftMatchHost host ? host : null;
    }
}
