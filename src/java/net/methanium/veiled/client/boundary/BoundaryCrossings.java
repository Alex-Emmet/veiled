package net.methanium.veiled.client.boundary;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.world.phys.Vec3;

/** Shows the boundary around the places where the guidance line passes through it, even out of the boundary's own range. */
public final class BoundaryCrossings {
    static final int LIMIT = 4;

    /** A straight part of the line. */
    public record Segment(Vec3 from, Vec3 to, Strength strength) {}

    @FunctionalInterface
    public interface Strength {
        /** How visible the line is at a point this many blocks from the segment's start, from 0 to 1. */
        double at(Vec3 point, double along);
    }

    record Crossing(Vec3 point, float strength) {}

    private BoundaryCrossings() {}

    static List<Crossing> find(List<BoundaryContour.Wall> walls, List<Segment> line, double low, double high, boolean ring) {
        if (line.isEmpty()) return List.of();
        var found = new ArrayList<Crossing>();
        for (var segment : line) {
            var from = segment.from();
            var delta = segment.to().subtract(from);
            double length = delta.length();
            double minX = Math.min(from.x, segment.to().x), maxX = Math.max(from.x, segment.to().x);
            double minZ = Math.min(from.z, segment.to().z), maxZ = Math.max(from.z, segment.to().z);
            for (var wall : walls) {
                if (Math.max(wall.ax(), wall.bx()) < minX || Math.min(wall.ax(), wall.bx()) > maxX
                    || Math.max(wall.az(), wall.bz()) < minZ || Math.min(wall.az(), wall.bz()) > maxZ) continue;
                double wx = wall.bx() - wall.ax(), wz = wall.bz() - wall.az();
                double determinant = delta.x * wz - delta.z * wx;
                if (Math.abs(determinant) < 1e-9) continue;
                double x = wall.ax() - from.x, z = wall.az() - from.z;
                double t = (x * wz - z * wx) / determinant, u = (x * delta.z - z * delta.x) / determinant;
                if (t < 0 || t > 1 || u < 0 || u >= 1) continue;

                var point = from.add(delta.scale(t));
                if (!ring && (point.y < low || point.y > high)) continue;
                double strength = segment.strength().at(point, t * length);
                // The line runs above a low ring, so the closest part of the ring shows instead.
                if (strength > 0) found.add(new Crossing(new Vec3(point.x, Math.clamp(point.y, low, high), point.z), (float) strength));
            }
        }
        found.sort(Comparator.comparingDouble(Crossing::strength).reversed());
        var strongest = new ArrayList<Crossing>(LIMIT);
        for (var crossing : found) {
            if (strongest.stream().anyMatch(other -> other.point().distanceToSqr(crossing.point()) < 1e-8)) continue;
            strongest.add(crossing);
            if (strongest.size() == LIMIT) break;
        }
        return List.copyOf(strongest);
    }
}
