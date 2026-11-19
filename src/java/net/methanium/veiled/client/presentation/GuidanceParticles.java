package net.methanium.veiled.client.presentation;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.client.*;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.map.model.position.PositionKind;
import net.methanium.veiled.infrastructure.navigation.search.NavigationRoute;
import net.methanium.veiled.infrastructure.navigation.graph.TraversalType;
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
            i = stairEnd(route, i - 1);
            Vec3 b = points.get(i);
            // Reject distant segments before sampling.
            if (Math.min(a.distanceToSqr(player), b.distanceToSqr(player)) > (distance + a.distanceTo(b)) * (distance + a.distanceTo(b))) continue;
            int count = Math.max(1, (int) Math.ceil(a.distanceTo(b) / 0.35));
            for (int sample = 0; sample < count; sample++) {
                Vec3 point = a.lerp(b, sample / (double) count);
                if (point.distanceToSqr(player) <= distance * distance) particles.add(point);
            }
        }
        return List.copyOf(particles);
    }

    /** Draw straight stair runs as ramps without changing collision-checked waypoints. */
    private static int stairEnd(NavigationRoute route, int start) {
        var points = route.waypoints();
        Vec3 first = points.get(start + 1).subtract(points.get(start));
        boolean ascending = first.y > 0 && first.horizontalDistanceSqr() < 1e-12;
        if (!ascending && (Math.abs(first.y) > 1e-6 || start + 2 >= points.size()
                || points.get(start + 2).y >= points.get(start + 1).y)) return start + 1;

        Vec3 direction = null;
        double horizontal = 0, vertical = 0;
        boolean risen = false;
        int end = start + 1;
        for (int i = start + 1; i < points.size(); i++) {
            if (route.segments().get(i - 1) != TraversalType.WALK) break;
            Vec3 delta = points.get(i).subtract(points.get(i - 1));
            if (delta.horizontalDistanceSqr() < 1e-12) {
                if (ascending ? delta.y <= 0 : delta.y >= 0) break;
                vertical += Math.abs(delta.y);
                if (vertical > .6) break;
                horizontal = 0;
                risen = true;
                if (!ascending && direction != null) end = i;
            } else {
                if (Math.abs(delta.y) > 1e-6) break;
                Vec3 heading = delta.normalize();
                if (direction != null && direction.dot(heading) < 1 - 1e-6) break;
                direction = heading;
                horizontal += delta.horizontalDistance();
                if (horizontal > 1) break;
                vertical = 0;
                if (ascending && risen) end = i;
            }
        }
        return end;
    }
}
