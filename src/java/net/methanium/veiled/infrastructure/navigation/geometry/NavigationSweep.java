package net.methanium.veiled.infrastructure.navigation.geometry;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import java.util.List;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class NavigationSweep {
    private NavigationSweep() {}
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
