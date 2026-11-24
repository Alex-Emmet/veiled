package net.methanium.veiled.position.boundary;

import net.methanium.veiled.map.model.geometry.CircularPlayArea;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

record BoundaryCircle(BoundaryVector origin, double radius, List<BoundaryVector> contour) implements BoundaryPrimitive {
    private static final int DISPLAY_SIDES = 128;

    static BoundaryCircle compile(CircularPlayArea source, double skin) {
        source.bounds();
        var origin = new BoundaryVector(source.centerX(), source.centerZ());
        var vertices = new ArrayList<BoundaryVector>(DISPLAY_SIDES);
        var worldVertices = new HashSet<BoundaryVector>();
        for (int i = 0; i < DISPLAY_SIDES; i++) {
            double angle = i * (2 * StrictMath.PI / DISPLAY_SIDES);
            var vertex = new BoundaryVector(StrictMath.cos(angle) * source.radius(), StrictMath.sin(angle) * source.radius());
            var world = origin.add(vertex);
            var error = world.sub(origin).sub(vertex);
            if (!worldVertices.add(world) || Math.abs(error.x()) > skin || Math.abs(error.z()) > skin) {
                throw new IllegalArgumentException("Circle loses precision in local coordinates");
            }
            vertices.add(vertex);
        }
        return new BoundaryCircle(origin, source.radius(), List.copyOf(vertices));
    }

    @Override
    public long estimatedBytes() { return 256L + 40L * contour.size(); }

    @Override
    public boolean contains(BoundaryBox local, double skin) {
        return farthestCorner(local, 0) <= radius + skin;
    }

    @Override
    public boolean hasPlacementClearance(BoundaryBox local, double skin) {
        return farthestCorner(local, skin) < radius;
    }

    private static double farthestCorner(BoundaryBox local, double clearance) {
        double x = Math.max(Math.abs(local.minX()), Math.abs(local.maxX())) + clearance;
        double z = Math.max(Math.abs(local.minZ()), Math.abs(local.maxZ())) + clearance;
        return StrictMath.hypot(x, z);
    }

    @Override
    public HorizontalBoundaryMath.Hit firstHit(BoundaryBox local, BoundaryVector delta, double skin) {
        if (!contains(local, skin)) throw new IllegalStateException("Body starts outside containment");
        double scale = Math.max(Math.abs(delta.x()), Math.abs(delta.z()));
        if (scale == 0) return null;
        double length = StrictMath.hypot(delta.x() / scale, delta.z() / scale);
        double ux = (delta.x() / scale) / length;
        double uz = (delta.z() / scale) / length;

        var contact = new HorizontalBoundaryMath.FirstContact();
        for (double x : new double[] {local.minX(), local.maxX()}) {
            for (double z : new double[] {local.minZ(), local.maxZ()}) {
                double radialDistance = StrictMath.hypot(x, z);
                double coordinateScale = Math.max(radialDistance, radius);
                double dx = x / coordinateScale;
                double dz = z / coordinateScale;
                double localRadius = radius / coordinateScale;
                double along = dx * ux + dz * uz;
                double across = dx * uz - dz * ux;
                double chord = StrictMath.sqrt(Math.max(0, (localRadius - across) * (localRadius + across)));
                double distance = chord - along;
                if (along > 0) {
                    double radial = radialDistance / coordinateScale;
                    distance = ((localRadius - radial) * (localRadius + radial)) / (chord + along);
                }
                distance = Math.max(0, distance);
                double fraction = distance == 0 ? 0 : scaledFraction(distance, coordinateScale, scale, length);
                if (!contact.accepts(fraction)) continue;
                double nx = dx + ux * distance;
                double nz = dz + uz * distance;
                double normalLength = StrictMath.hypot(nx, nz);
                contact.add(normalLength > 0 ? new BoundaryVector(nx / normalLength, nz / normalLength)
                    : new BoundaryVector(ux, uz));
            }
        }
        return contact.hit();
    }

    private static double scaledFraction(double distance, double coordinateScale, double deltaScale, double length) {
        double worldDistance = distance * coordinateScale;
        return Double.isFinite(worldDistance) ? worldDistance / deltaScale / length
            : (coordinateScale / deltaScale) * (distance / length);
    }
}
