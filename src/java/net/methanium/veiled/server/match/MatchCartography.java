package net.methanium.veiled.server.match;

import net.methanium.veiled.game.session.state.*;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol;
import net.methanium.veiled.server.spatial.LiveMapPagesDelivery;
import net.methanium.veiled.spatial.*;
import net.minecraft.server.level.ServerPlayer;

public final class MatchCartography {
    private final MinecraftMatchHost host;
    private final GameSession session;
    private final LiveMapPagesDelivery delivery;
    public MatchCartography(MinecraftMatchHost host, GameSession session) {
        this.host = host; this.session = session;
        var server = host.runtimeLevel().getServer(); var map = host.runtimeDefinition();
        delivery = new LiveMapPagesDelivery(server, ServerRuntime.get(server).spatialContexts(),
            new SpatialContextView(host.acoustics().contextId(), SpatialContextKind.MATCH, host.runtimeWorldId(),
                map.id(), map.revision(), map.artifactRevision()), map.cartography());
    }
    public void tick() {
        delivery.tick(session.players().stream().map(participant -> host.player(participant.id()))
            .filter(Objects::nonNull).filter(player -> player.level() == host.runtimeLevel()).toList());
    }
    public void request(ServerPlayer player, LiveMapPagesProtocol.Request request) { delivery.request(player, request); }
    public void cancel(ServerPlayer player, LiveMapPagesProtocol.Cancel cancel) { delivery.cancel(player, cancel); }
    public void forget(UUID player) { delivery.forget(player); }
}
