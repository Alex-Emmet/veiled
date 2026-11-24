package net.methanium.veiled.position.boundary;

import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.model.MapPolygons;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.PolygonArea;
import net.methanium.veiled.map.model.geometry.RectangleArea;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

record BoundaryShape(BoundaryVector origin, List<BoundaryVector> contour,
                     List<BoundaryPlane> planes, List<BoundaryBox> forbidden, int cells) implements BoundaryPrimitive {
    BoundaryShape {
        contour = List.copyOf(contour);
        planes = List.copyOf(planes);
        forbidden = List.copyOf(forbidden);
        var translated = new HashSet<BoundaryVector>();
        for (var vertex : contour) {
            if (!translated.add(origin.add(vertex))) {
                throw new IllegalArgumentException("Boundary vertices collapse in world coordinates");
            }
        }
    }

    @Override
    public long estimatedBytes() {
        return 256L + 40L * contour.size() + 80L * planes.size() + 56L * forbidden.size();
    }

    @Override
    public boolean contains(BoundaryBox local, double skin) {
        return planes.stream().allMatch(plane -> local.support(plane.normal()) - plane.offset() <= skin)
            && forbidden.stream().noneMatch(local::overlaps);
    }

    @Override
    public boolean hasPlacementClearance(BoundaryBox local, double skin) {
        boolean nearPlane = planes.stream().anyMatch(plane -> {
            var normal = plane.normal();
            return plane.offset() - local.support(normal) <= skin * (Math.abs(normal.x()) + Math.abs(normal.z()));
        });
        boolean nearSolid = forbidden.stream().anyMatch(solid ->
            solid.minX() - local.maxX() <= skin && local.minX() - solid.maxX() <= skin
                && solid.minZ() - local.maxZ() <= skin && local.minZ() - solid.maxZ() <= skin);
        return !nearPlane && !nearSolid;
    }

    @Override
    public HorizontalBoundaryMath.Hit firstHit(BoundaryBox local, BoundaryVector delta, double skin) {
        return HorizontalBoundaryMath.firstHit(local, delta, planes, forbidden, skin);
    }

    static BoundaryShape circle(CircularPlayArea source, BoundaryGeometryContract contract) {
        source.bounds();
        double radius = source.radius();
        double error = contract.maxCircleInwardError();
        // The half-angle form avoids cancellation when the radius is large relative to the error.
        double angle = 2 * StrictMath.asin(StrictMath.sqrt(Math.min(0.25, (error / radius) / 2)));
        double required = StrictMath.ceil(StrictMath.PI / angle);
        if (required > contract.maxCircleSides()) {
            throw new IllegalArgumentException("Circle exceeds geometry budget");
        }
        int sides = Math.max(3, (int) required);
        double apothem = radius * StrictMath.cos(StrictMath.PI / sides);
        if (radius - apothem > error) {
            if (sides == contract.maxCircleSides()) {
                throw new IllegalArgumentException("Circle exceeds geometry budget");
            }
            apothem = radius * StrictMath.cos(StrictMath.PI / ++sides);
        }
        if (!(apothem > 0)) {
            throw new IllegalArgumentException("Circle has no positive clearance");
        }

        double step = 2 * StrictMath.PI / sides;
        var vertices = new ArrayList<BoundaryVector>(sides);
        var planes = new ArrayList<BoundaryPlane>(sides);
        for (int i = 0; i < sides; i++) {
            vertices.add(direction(i * step).mul(radius));
            planes.add(new BoundaryPlane(direction((i + 0.5) * step), apothem));
        }
        return new BoundaryShape(new BoundaryVector(source.centerX(), source.centerZ()), vertices,
            planes, List.of(), 0);
    }

    private static BoundaryVector direction(double angle) {
        double x = StrictMath.cos(angle);
        double z = StrictMath.sin(angle);
        double length = StrictMath.hypot(x, z);
        return new BoundaryVector(x / length, z / length);
    }

    static BoundaryShape rectangle(RectangleArea source, double tolerance) {
        var origin = new BoundaryVector(source.minX(), source.minZ());
        var bounds = new BoundaryBox(source.minX(), source.minZ(), source.maxX(), source.maxZ()).relativeTo(origin);
        double x = bounds.maxX();
        double z = bounds.maxZ();
        if (Math.abs(origin.x() + x - source.maxX()) > tolerance
                || Math.abs(origin.z() + z - source.maxZ()) > tolerance) {
            throw new IllegalArgumentException("Rectangle loses precision in local coordinates");
        }
        var contour = List.of(BoundaryVector.ZERO, new BoundaryVector(x, 0),
            new BoundaryVector(x, z), new BoundaryVector(0, z));
        return new BoundaryShape(origin, contour, rectanglePlanes(bounds), List.of(), 0);
    }

    static BoundaryShape polygon(PolygonArea source, BoundaryGeometryContract contract) {
        if (source.vertices().size() > BoundaryLimits.MAX_POLYGON_VERTICES) {
            throw new IllegalArgumentException("Polygon exceeds vertex budget");
        }
        var local = localPolygon(source, contract.contactSkin());
        var contour = local.contour();
        var xs = local.xs();
        var zs = local.zs();
        var localPolygon = contour.stream().map(point -> new MapPoint(point.x(), point.z())).toList();
        int cells = (xs.length - 1) * (zs.length - 1);
        if (cells > contract.maxPolygonOutsideCells()) {
            throw new IllegalArgumentException("Polygon exceeds grid cell budget");
        }

        var bounds = new BoundaryBox(xs[0], zs[0], xs[xs.length - 1], zs[zs.length - 1]);
        var outside = new ArrayList<BoundaryBox>();
        for (int x = 1; x < xs.length; x++) {
            double mx = midpoint(xs[x - 1], xs[x]);
            for (int z = 1; z < zs.length; z++) {
                double mz = midpoint(zs[z - 1], zs[z]);
                if (!MapPolygons.contains(localPolygon, new MapPoint(mx, mz))) {
                    outside.add(new BoundaryBox(xs[x - 1], zs[z - 1], xs[x], zs[z]));
                }
            }
        }
        return new BoundaryShape(local.origin(), contour, rectanglePlanes(bounds), outside, cells);
    }

    record LocalPolygon(BoundaryVector origin, List<BoundaryVector> contour, double[] xs, double[] zs) {}

    static LocalPolygon localPolygon(PolygonArea source, double tolerance) {
        var worldBounds = source.bounds();
        var origin = new BoundaryVector(worldBounds.minX(), worldBounds.minZ());
        var contour = new ArrayList<BoundaryVector>(source.vertices().size());
        for (var point : source.vertices()) {
            var world = new BoundaryVector(point.x(), point.y());
            var local = world.sub(origin);
            var error = local.add(origin).sub(world);
            if (Math.abs(error.x()) > tolerance || Math.abs(error.z()) > tolerance) {
                throw new IllegalArgumentException("Polygon loses precision in local coordinates");
            }
            contour.add(local);
        }
        double[] xs = contour.stream().mapToDouble(BoundaryVector::x).distinct().sorted().toArray();
        double[] zs = contour.stream().mapToDouble(BoundaryVector::z).distinct().sorted().toArray();
        if (xs.length != source.vertices().stream().map(point -> point.x() + 0.0).distinct().count()
                || zs.length != source.vertices().stream().map(point -> point.y() + 0.0).distinct().count()) {
            throw new IllegalArgumentException("Polygon grid coordinates collapse");
        }
        return new LocalPolygon(origin, List.copyOf(contour), xs, zs);
    }

    private static double midpoint(double low, double high) {
        double midpoint = low + (high - low) / 2;
        if (!(low < midpoint && midpoint < high)) {
            throw new IllegalArgumentException("Polygon grid cell has no representable interior");
        }
        return midpoint;
    }

    static List<BoundaryPlane> rectanglePlanes(BoundaryBox box) {
        return List.of(new BoundaryPlane(new BoundaryVector(1, 0), box.maxX()),
            new BoundaryPlane(new BoundaryVector(-1, 0), -box.minX()),
            new BoundaryPlane(new BoundaryVector(0, 1), box.maxZ()),
            new BoundaryPlane(new BoundaryVector(0, -1), -box.minZ()));
    }
}
