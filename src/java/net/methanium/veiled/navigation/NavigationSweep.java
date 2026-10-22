package net.methanium.veiled.navigation;

import java.util.List;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class NavigationSweep {
    private NavigationSweep() {}
    public static boolean clear(Vec3 from, Vec3 to, List<AABB> obstacles, double width, double height) {
        int steps = Math.max(1, (int) Math.ceil(from.distanceTo(to) / .25));
        for (int i = 0; i <= steps; i++) {
            Vec3 point = from.lerp(to, i / (double) steps);
            AABB body = new AABB(point.x - width / 2, point.y + .00001, point.z - width / 2,
                point.x + width / 2, point.y + height - .00001, point.z + width / 2);
            for (AABB obstacle : obstacles) if (obstacle.intersects(body)) return false;
        }
        return true;
    }
}
