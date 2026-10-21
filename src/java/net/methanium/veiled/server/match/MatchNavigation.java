package net.methanium.veiled.server.match;

import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.map.PositionKind;
import net.methanium.veiled.navigation.NavigationService;
import net.methanium.veiled.navigation.NavigationSettings;
import net.methanium.veiled.navigation.WalkabilityEvaluator;
import net.methanium.veiled.network.payload.NavigationRoutePayload;
import net.methanium.veiled.network.view.PositionView;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;

public final class MatchNavigation {
    private final MinecraftMatchHost host;
    private final GameSession session;
    private final NavigationService navigation;

    public MatchNavigation(MinecraftMatchHost host, GameSession session, NavigationSettings settings) {
        this.host = host;
        this.session = session;
        navigation = new NavigationService(settings, (id, route) -> {
            var player = host.player(id);
            if (player == null) return;
            var assignment = session.positionFor(id);
            var region = assignment == null ? session.map().daySpawn() : assignment.target();
            var target = new PositionView(assignment == null ? PositionKind.FREE : assignment.kind(),
                host.runtimeWorldId(), region.x(), region.y(), region.z(), region.radius(), 0);
            ServerPlayNetworking.send(player, new NavigationRoutePayload(session.matchId().value(), session.phase(), target, route));
        });
    }

    public void tick() {
        for (var participant : session.players()) {
            UUID id = participant.id();
            var player = host.player(id);
            var request = NavigationService.request(session.positionFor(id), session.positionController().transition(id), session.phase());
            if (player == null || !participant.connected() || player.level() != host.runtimeLevel() || request == null) {
                navigation.cancel(id);
                continue;
            }
            var evaluator = new WalkabilityEvaluator(new MinecraftNavigationWorld(host.runtimeLevel(), player),
                player.getBbWidth(), player.getBbHeight());
            navigation.update(id, request, player.position(), evaluator, session.currentTick());
            if (request.kind() == PositionKind.HOUSE && session.currentTick() < request.deadlineTick()
                    && session.currentTick() % 5 == 0 && navigation.route(id).waypoints().isEmpty()
                    && !request.destination().target().contains(player.getX(), player.getY(), player.getZ())) {
                player.connection.send(new ClientboundLevelParticlesPacket(new DustParticleOptions(0xFF0000, 1.0F),
                    true, false, player.getX(), player.getY() - 0.05, player.getZ(), 0, 0, 0, 0, 1));
            }
        }
    }

    public void forget(UUID id) { navigation.cancel(id); }
}
