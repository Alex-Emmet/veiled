package net.methanium.veiled.client.voice.geometry;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class AcousticVisibility {
    public enum Visibility { CLEAR, BLOCKED, UNKNOWN }

    public record Segment(Visibility visibility, java.util.Set<net.minecraft.core.BlockPos> panels, boolean outsideCapture) {}

    private AcousticVisibility() {}

    /** Voxel DDA with shape-level slab intersections, including boundary contacts. */
    public static Visibility test(VoiceGeometrySnapshot scene, Vec3 from, Vec3 to) {
        return segment(scene, from, to, net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile.PARTICIPANT).visibility();
    }

    public static Segment segment(VoiceGeometrySnapshot scene, Vec3 from, Vec3 to,
            net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile profile) {
        var crossed = new java.util.HashSet<net.minecraft.core.BlockPos>();
        int x = Mth.floor(from.x), y = Mth.floor(from.y), z = Mth.floor(from.z);
        int endX = Mth.floor(to.x), endY = Mth.floor(to.y), endZ = Mth.floor(to.z);
        double dx = to.x - from.x, dy = to.y - from.y, dz = to.z - from.z;
        int sx = Double.compare(dx, 0), sy = Double.compare(dy, 0), sz = Double.compare(dz, 0);
        double tx = boundary(from.x, dx, x, sx), ty = boundary(from.y, dy, y, sy), tz = boundary(from.z, dz, z, sz);
        double stepX = dx == 0 ? Double.POSITIVE_INFINITY : Math.abs(1 / dx);
        double stepY = dy == 0 ? Double.POSITIVE_INFINITY : Math.abs(1 / dy);
        double stepZ = dz == 0 ? Double.POSITIVE_INFINITY : Math.abs(1 / dz);
        boolean unknown = false;
        boolean outsideCapture = false;
        int limit = Math.abs(endX - x) + Math.abs(endY - y) + Math.abs(endZ - z) + 4;
        for (int i = 0; i < limit; i++) {
            // Shapes such as fences extend outside their owning voxel.
            for (int ox = -1; ox <= 1; ox++) for (int oy = -1; oy <= 1; oy++) for (int oz = -1; oz <= 1; oz++) {
                var boxes = scene.boxes(x + ox, y + oy, z + oz);
                if (boxes == null) {
                    unknown = true;
                    outsideCapture |= !scene.contains(x + ox, y + oy, z + oz);
                } else for (var box : boxes) if (intersects(from, to, box)) {
                    var panel = scene.panel(x + ox, y + oy, z + oz);
                    if (profile.transmitsThroughPortalPanels() && panel != null && panel.boxes().contains(box)) crossed.add(panel.assembly());
                    else return new Segment(Visibility.BLOCKED, java.util.Set.of(), false);
                }
            }
            if (x == endX && y == endY && z == endZ) return new Segment(unknown ? Visibility.UNKNOWN : Visibility.CLEAR,
                java.util.Set.copyOf(crossed), outsideCapture);
            // Advance one axis at a time, conservatively visiting cells on tied edges.
            if (tx <= ty && tx <= tz) { x += sx; tx += stepX; }
            else if (ty <= tz) { y += sy; ty += stepY; }
            else { z += sz; tz += stepZ; }
        }
        return new Segment(Visibility.UNKNOWN, java.util.Set.copyOf(crossed), outsideCapture);
    }

    private static double boundary(double p, double d, int cell, int sign) {
        return d == 0 ? Double.POSITIVE_INFINITY : ((sign > 0 ? cell + 1 : cell) - p) / d;
    }

    public static boolean intersects(Vec3 from, Vec3 to, AABB box) {
        double low = 0, high = 1;
        for (int axis = 0; axis < 3; axis++) {
            double p = axis == 0 ? from.x : axis == 1 ? from.y : from.z;
            double d = (axis == 0 ? to.x : axis == 1 ? to.y : to.z) - p;
            double min = axis == 0 ? box.minX : axis == 1 ? box.minY : box.minZ;
            double max = axis == 0 ? box.maxX : axis == 1 ? box.maxY : box.maxZ;
            if (Math.abs(d) < 1.0e-12) {
                if (p < min || p > max) return false;
            } else {
                double a = (min - p) / d, b = (max - p) / d;
                low = Math.max(low, Math.min(a, b));
                high = Math.min(high, Math.max(a, b));
                if (low > high) return false;
            }
        }
        return true;
    }
}
