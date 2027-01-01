package net.methanium.veiled.infrastructure.navigation.geometry;

import java.util.List;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class NavigationSweep {
    private NavigationSweep() {}

    /** Whether a body moves in a straight line without touching an obstacle, however thin. */
    public static boolean clearContinuous(Vec3 from, Vec3 to, List<AABB> obstacles, double width, double height) {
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
}
