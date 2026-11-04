package net.methanium.veiled.client;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.methanium.veiled.config.ConfigStore;
import net.methanium.veiled.network.payload.gameplay.NavigationRoutePayload;
import net.methanium.veiled.network.view.PlayerGameView;
import net.methanium.veiled.network.view.PositionView;
import net.minecraft.client.Minecraft;
import net.minecraft.core.particles.ParticleTypes;

public final class NavigationPathRenderer {
    private static NavigationRoutePayload guidance;
    private static int tick;
    private static double visibilityDistance;
    private static int routeSegment;

    private NavigationPathRenderer() {}

    public static void register() {
        visibilityDistance = ConfigStore.loadNavigationSettings().visibilityDistance();
        ClientTickEvents.END_CLIENT_TICK.register(NavigationPathRenderer::onTick);
    }

    public static void update(NavigationRoutePayload payload) {
        guidance = payload.route().waypoints().isEmpty() ? null : payload;
        routeSegment = 0;
    }

    public static void progress(int segmentIndex) { routeSegment = Math.max(routeSegment, segmentIndex); }

    public static void clear() { guidance = null; }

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
                && Math.abs(minecraft.player.getY() - target.y()) <= net.methanium.veiled.map.PositionRegion.DEFAULT_VERTICAL_TOLERANCE) return;
        for (var point : GuidanceParticles.localRoute(guidance.route(), routeSegment, minecraft.player.position(), visibilityDistance)) {
            minecraft.level.addParticle(ParticleTypes.END_ROD, point.x, point.y + 0.12, point.z, 0, 0, 0);
        }
    }
}
