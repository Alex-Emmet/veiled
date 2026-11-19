package net.methanium.veiled.server.match;

import net.methanium.veiled.game.session.state.*;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.spatial.LiveCartographyDelivery;
import net.methanium.veiled.spatial.*;
import net.minecraft.server.level.ServerPlayer;

public final class MatchCartography {
    private final MinecraftMatchHost host;
    private final GameSession session;
    private final LiveCartographyDelivery delivery;
    public MatchCartography(MinecraftMatchHost host, GameSession session) {
        this.host = host; this.session = session;
        var server = host.runtimeLevel().getServer(); var map = host.runtimeDefinition();
        delivery = new LiveCartographyDelivery(server, ServerRuntime.get(server).spatialContexts(),
            new SpatialContextView(host.acoustics().contextId(), SpatialContextKind.MATCH, host.runtimeWorldId(),
                map.id(), map.revision(), map.artifactRevision()), map.cartography());
    }
    public void tick() {
        delivery.tick(session.players().stream().map(participant -> host.player(participant.id()))
            .filter(Objects::nonNull).filter(player -> player.level() == host.runtimeLevel()).toList());
    }
    public void request(ServerPlayer player, UUID context, long sequence, String hash) { delivery.request(player, context, sequence, hash); }
    public void forget(UUID player) { delivery.forget(player); }
}
