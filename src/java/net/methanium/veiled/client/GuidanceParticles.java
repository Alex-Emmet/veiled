package net.methanium.veiled.client;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.map.PositionKind;
import net.methanium.veiled.navigation.NavigationRoute;
import net.minecraft.world.phys.Vec3;

/** Pure sampling rules shared by guidance renderers. */
public final class GuidanceParticles {
    private GuidanceParticles() {}

    public static boolean visible(double x, double z, double playerX, double playerZ, double distance) {
        double dx = x - playerX;
        double dz = z - playerZ;
        return dx * dx + dz * dz <= distance * distance;
    }

    public static boolean active(PositionKind kind, MatchPhase phase) {
        return switch (kind) {
            case HOUSE -> phase == MatchPhase.RETURN_HOME || phase == MatchPhase.NIGHT_SELECTION || phase == MatchPhase.NIGHT_RESOLUTION;
            case MEETING_SEAT, EXECUTION_SLOT, FREE -> phase == MatchPhase.MEETING;
        };
    }

    public static List<Vec3> localRoute(NavigationRoute route, Vec3 player, double distance) {
        return localRoute(route, 0, player, distance);
    }

    public static List<Vec3> localRoute(NavigationRoute route, int segmentIndex, Vec3 player, double distance) {
        List<Vec3> particles = new ArrayList<>();
        var points = route.waypoints();
        for (int i = Math.max(1, segmentIndex); i < points.size(); i++) {
            Vec3 a = points.get(i - 1);
            Vec3 b = points.get(i);
            // Reject distant segments before sampling. All server segments are short.
            if (Math.min(a.distanceToSqr(player), b.distanceToSqr(player)) > (distance + a.distanceTo(b)) * (distance + a.distanceTo(b))) continue;
            int count = Math.max(1, (int) Math.ceil(a.distanceTo(b) / 0.35));
            for (int sample = 0; sample < count; sample++) {
                Vec3 point = a.lerp(b, sample / (double) count);
                if (point.distanceToSqr(player) <= distance * distance) particles.add(point);
            }
        }
        return List.copyOf(particles);
    }
}
