package net.methanium.veiled.position.boundary;

import java.util.ArrayList;
import java.util.List;

final class HorizontalBoundaryMath {
    private HorizontalBoundaryMath() {}

    record Hit(double fraction, List<BoundaryVector> normals) {}

    static Hit firstHit(BoundaryBox body, BoundaryVector delta, CompiledBoundaryVolume volume, double epsilon) {
        var local = body.relativeTo(volume.origin());
        Hit first = firstPlaneExit(local, delta, volume.planes(), epsilon);
        for (var solid : volume.forbidden()) {
            Hit next = sweepSolid(local, delta, solid);
            if (next == null) {
                continue;
            }
            if (first == null || next.fraction() < first.fraction()) {
                first = next;
            } else if (next.fraction() == first.fraction()) {
                var combined = new ArrayList<>(first.normals());
                combined.addAll(next.normals());
                first = new Hit(first.fraction(), combined);
            }
        }
        return first;
    }

    private static Hit firstPlaneExit(BoundaryBox body, BoundaryVector delta, List<BoundaryPlane> planes,
                                      double epsilon) {
        double earliest = Double.POSITIVE_INFINITY;
        var normals = new ArrayList<BoundaryVector>();
        for (var plane : planes) {
            var normal = plane.normal();
            double gap = plane.offset() - body.support(normal);
            if (gap < -epsilon) {
                throw new IllegalStateException("Body starts outside containment");
            }
            double outward = normal.dot(delta);
            if (outward <= 0) {
                continue;
            }
            double fraction = Math.max(0, gap) / outward;
            if (fraction < earliest) {
                earliest = fraction;
                normals.clear();
            }
            if (fraction == earliest) {
                normals.add(normal);
            }
        }
        return earliest <= 1 ? new Hit(earliest, normals) : null;
    }

    private static Hit sweepSolid(BoundaryBox body, BoundaryVector delta, BoundaryBox solid) {
        if (body.overlaps(solid)) {
            throw new IllegalStateException("Body starts in forbidden space");
        }

        var x = slab(body.minX(), body.maxX(), solid.minX(), solid.maxX(), delta.x());
        var z = slab(body.minZ(), body.maxZ(), solid.minZ(), solid.maxZ(), delta.z());
        if (x == null || z == null) {
            return null;
        }
        double entry = Math.max(x.entry(), z.entry());
        double exit = Math.min(x.exit(), z.exit());
        if (entry < 0 || entry > 1 || exit <= entry) {
            return null;
        }

        var normals = new ArrayList<BoundaryVector>(2);
        if (x.entry() == entry) {
            normals.add(new BoundaryVector(Math.signum(delta.x()), 0));
        }
        if (z.entry() == entry) {
            normals.add(new BoundaryVector(0, Math.signum(delta.z())));
        }
        return new Hit(entry, normals);
    }

    private record Slab(double entry, double exit) {}

    private static Slab slab(double low, double high, double solidLow, double solidHigh, double speed) {
        if (speed == 0) {
            return high <= solidLow || low >= solidHigh ? null
                : new Slab(Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY);
        }
        if (speed > 0) {
            return new Slab((solidLow - high) / speed, (solidHigh - low) / speed);
        }
        return new Slab((solidHigh - low) / speed, (solidLow - high) / speed);
    }
}
