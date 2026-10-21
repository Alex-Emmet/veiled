package net.methanium.veiled.navigation;

import java.util.List;
import net.minecraft.world.phys.Vec3;

public record NavigationRoute(List<Vec3> waypoints) {
    public static final int MAX_WAYPOINTS = 4096;
    public static final NavigationRoute EMPTY = new NavigationRoute(List.of());

    public NavigationRoute { waypoints = List.copyOf(waypoints); }

    public double distanceSquared(Vec3 point) {
        double nearest = Double.POSITIVE_INFINITY;
        for (int i = 0; i < waypoints.size(); i++) {
            Vec3 a = waypoints.get(i);
            Vec3 b = waypoints.get(Math.min(i + 1, waypoints.size() - 1));
            Vec3 edge = b.subtract(a);
            double t = edge.lengthSqr() == 0 ? 0 : Math.clamp(point.subtract(a).dot(edge) / edge.lengthSqr(), 0, 1);
            nearest = Math.min(nearest, point.distanceToSqr(a.add(edge.scale(t))));
        }
        return nearest;
    }
}
