package net.methanium.veiled.server.match;

import net.methanium.veiled.game.session.state.*;

import java.util.*;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.spatial.SpatialNavigationDelivery;
import net.methanium.veiled.spatial.*;
import net.minecraft.server.level.ServerPlayer;

public final class MatchNavigation {
    private final MinecraftMatchHost host;
    private final GameSession session;
    private final NavigationTransferData data;
    private final NavigationAccessProjector projector;
    private final SpatialNavigationDelivery delivery;
    public MatchNavigation(MinecraftMatchHost host, GameSession session, NavigationTransferData data) {
        this.host = host; this.session = session; this.data = data;
        var server = host.runtimeLevel().getServer();
        var map = host.runtimeDefinition();
        delivery = new SpatialNavigationDelivery(server, ServerRuntime.get(server).spatialContexts(),
            new SpatialContextView(host.acoustics().contextId(), SpatialContextKind.MATCH, host.runtimeWorldId(),
                map.id(), map.revision(), map.artifactRevision()), data);
        projector = new NavigationAccessProjector(pos ->
            net.methanium.veiled.infrastructure.acoustic.access.MatchPortalStateController.isNightLocked(host.runtimeLevel(), pos));
    }
    public void tick() {
        var players = session.players().stream().map(participant -> host.player(participant.id()))
            .filter(Objects::nonNull).filter(player -> player.level() == host.runtimeLevel()).toList();
        var access = data == null || players.isEmpty() ? new NavigationAccessSnapshot(0, false, Set.of())
            : projector.forMembers(session, data.graph());
        delivery.tick(players, ignored -> access);
        var contexts = ServerRuntime.get(host.runtimeLevel().getServer()).spatialContexts();
        for (var player : players) {
            var assignment = session.positionFor(player.getUUID());
            boolean guide = assignment != null && !session.positionController().atAssignment(player.getUUID())
                && NavigationGuidancePolicy.active(assignment.kind(), session.phase());
            contexts.guidance(player, guide ? session.phase().name() + "." + assignment.kind().name() : "",
                guide ? assignment.target().target() : null);
        }
    }
    public void request(ServerPlayer player, UUID id, long sequence, String hash) { delivery.request(player, id, sequence, hash); }
    public void forget(UUID player) { delivery.forget(player); }
}
