package net.methanium.veiled.client.navigation;

import net.methanium.veiled.client.presentation.*;
import net.methanium.veiled.client.session.*;

import net.methanium.veiled.client.*;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.methanium.veiled.config.persistence.ConfigStore;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationRoutePayload;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.methanium.veiled.network.view.gameplay.participant.PositionView;
import net.minecraft.client.Minecraft;
import net.minecraft.core.particles.ParticleTypes;

public final class NavigationPathRenderer {
    private static NavigationRoutePayload guidance;
    private static net.methanium.veiled.client.navigation.GuidanceRoute spatialGuidance;
    private static int tick;
    private static double visibilityDistance;
    private static int routeSegment;

    private NavigationPathRenderer() {}

    public static void register() {
        visibilityDistance = ConfigStore.loadNavigationSettings().visibilityDistance();
        ClientTickEvents.END_CLIENT_TICK.register(NavigationPathRenderer::onTick);
    }

    public static void update(NavigationRoutePayload payload) {
        if (ClientSpatialState.sequence() > 0) return;
        guidance = payload.route().waypoints().isEmpty() ? null : payload;
        routeSegment = 0;
    }
    public static void update(net.methanium.veiled.client.navigation.GuidanceRoute route) {
        guidance = null;
        spatialGuidance = route.route().waypoints().isEmpty() ? null : route;
        routeSegment = 0;
    }

    public static void progress(int segmentIndex) { routeSegment = Math.max(routeSegment, segmentIndex); }

    public static void clear() { guidance = null; spatialGuidance = null; }

    public static boolean matches(NavigationRoutePayload payload, PlayerGameView view) {
        if (view == null || view.requiredPosition() == null || !view.matchId().equals(payload.matchId())
                || view.phase() != payload.phase()) return false;
        PositionView a = payload.destination();
        PositionView b = view.requiredPosition();
        return !b.atRequiredPosition() && a.kind() == b.kind() && a.levelId().equals(b.levelId())
            && a.x() == b.x() && a.y() == b.y() && a.z() == b.z() && a.radius() == b.radius();
    }

    public static void reconcile(PlayerGameView view) {
        if (guidance != null && !matches(guidance, view)) clear();
    }

    private static void onTick(Minecraft minecraft) {
        if (spatialGuidance != null) {
            var route = spatialGuidance;
            if (!ClientSpatialState.matches(route.target().contextId(), route.contextSequence()) || !route.target().equals(ClientSpatialState.target())) {
                spatialGuidance = null;
                return;
            }
            if (++tick % 5 != 0 || minecraft.player == null || minecraft.level == null
                    || !minecraft.level.dimension().identifier().toString().equals(route.dimension())) return;
            if (route.target().destination().contains(minecraft.player.getX(), minecraft.player.getY(), minecraft.player.getZ())) return;
            for (var point : GuidanceParticles.localRoute(route.route(), routeSegment, minecraft.player.position(), visibilityDistance))
                minecraft.level.addParticle(ParticleTypes.END_ROD, point.x, point.y + 0.12, point.z, 0, 0, 0);
            return;
        }
        if (++tick % 5 != 0 || guidance == null || minecraft.player == null || minecraft.level == null) return;
        var view = ClientGameState.view();
        if (!matches(guidance, view)) {
            clear();
            return;
        }
        var target = guidance.destination();
        if (!minecraft.level.dimension().identifier().toString().equals(target.levelId())) return;
        double dx = minecraft.player.getX() - target.x();
        double dz = minecraft.player.getZ() - target.z();
        if (dx * dx + dz * dz <= target.radius() * target.radius()
                && Math.abs(minecraft.player.getY() - target.y()) <= net.methanium.veiled.map.model.position.PositionRegion.DEFAULT_VERTICAL_TOLERANCE) return;
        for (var point : GuidanceParticles.localRoute(guidance.route(), routeSegment, minecraft.player.position(), visibilityDistance)) {
            minecraft.level.addParticle(ParticleTypes.END_ROD, point.x, point.y + 0.12, point.z, 0, 0, 0);
        }
    }
}
