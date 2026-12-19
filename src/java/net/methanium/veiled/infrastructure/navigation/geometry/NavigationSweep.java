package net.methanium.veiled.infrastructure.navigation.geometry;

import java.util.List;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class NavigationSweep {
    private NavigationSweep() {}

    static boolean clearContinuous(Vec3 from, Vec3 to, NavigationObstacles obstacles, double width, double height) {
        return clearContinuous(from, to, sweepCandidates(from, to, obstacles, width, height), width, height);
    }

    static boolean clear(Vec3 from, Vec3 to, NavigationObstacles obstacles, double width, double height) {
        return clear(from, to, sweepCandidates(from, to, obstacles, width, height), width, height);
    }

    private static List<AABB> sweepCandidates(Vec3 from, Vec3 to, NavigationObstacles obstacles, double width, double height) {
        if (obstacles.boxes().isEmpty()) return List.of();
        return obstacles.collisions(new AABB(from, to).inflate(width / 2, 0, width / 2)
            .expandTowards(0, height, 0).inflate(1e-7));
    }

    static boolean clearContinuous(Vec3 from, Vec3 to, List<AABB> obstacles, double width, double height) {
        double radius = width / 2;
        double clearance = .00001;
        for (var obstacle : obstacles) {
            double[] first = {obstacle.minX - radius, obstacle.minY - height + clearance, obstacle.minZ - radius};
            double[] last = {obstacle.maxX + radius, obstacle.maxY - clearance, obstacle.maxZ + radius};
            double[] start = {from.x, from.y, from.z};
            double[] delta = {to.x - from.x, to.y - from.y, to.z - from.z};
            double entered = 0, exited = 1;
            for (int axis = 0; axis < start.length && entered < exited; axis++) {
                if (delta[axis] == 0) {
                    if (start[axis] <= first[axis] || start[axis] >= last[axis]) exited = entered;
                } else {
                    double a = (first[axis] - start[axis]) / delta[axis];
                    double b = (last[axis] - start[axis]) / delta[axis];
                    entered = Math.max(entered, Math.min(a, b));
                    exited = Math.min(exited, Math.max(a, b));
                }
            }
            if (entered < exited) return false;
        }
        return true;
    }

    public static boolean clear(Vec3 from, Vec3 to, List<AABB> obstacles, double width, double height) {
        if (obstacles.isEmpty()) return true;

        double radius = width / 2;
        double minX = Math.min(from.x, to.x) - radius;
        double minY = Math.min(from.y, to.y) + .00001;
        double minZ = Math.min(from.z, to.z) - radius;
        double maxX = Math.max(from.x, to.x) + radius;
        double maxY = Math.max(from.y, to.y) + height - .00001;
        double maxZ = Math.max(from.z, to.z) + radius;
        int steps = Math.max(1, (int) Math.ceil(from.distanceTo(to) / .25));
        for (var obstacle : obstacles) {
            if (!obstacle.intersects(minX - 1e-7, minY - 1e-7, minZ - 1e-7, maxX + 1e-7, maxY + 1e-7, maxZ + 1e-7))
                continue;
            for (int i = 0; i <= steps; i++) {
                var point = from.lerp(to, i / (double) steps);
                if (obstacle.intersects(point.x - radius, point.y + .00001, point.z - radius,
                        point.x + radius, point.y + height - .00001, point.z + radius))
                    return false;
            }
        }
        return true;
    }
}
