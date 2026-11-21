package net.methanium.veiled.position.boundary;

import java.util.Collection;

public final class BoundaryContactProjection {
    private BoundaryContactProjection() {}

    // Normals point in the blocked direction.
    public static BoundaryVector project(BoundaryVector wanted, Collection<BoundaryVector> normals, double epsilon) {
        if (permitted(wanted, normals, 0)) {
            return wanted;
        }
        var best = BoundaryVector.ZERO;
        double bestError = Math.hypot(wanted.x(), wanted.z());
        for (var normal : normals) {
            var candidate = wanted.sub(normal.mul(wanted.dot(normal) / normal.squared()));
            if (!permitted(candidate, normals, epsilon)) {
                continue;
            }
            candidate = roundIntoCone(candidate, normals);
            var difference = candidate.sub(wanted);
            double error = Math.hypot(difference.x(), difference.z());
            if (error < bestError) {
                best = candidate;
                bestError = error;
            }
        }
        return best;
    }

    private static BoundaryVector roundIntoCone(BoundaryVector candidate, Collection<BoundaryVector> normals) {
        // Only projected candidates may have arithmetic residuals removed.
        for (int pass = 0; pass < normals.size() * 4; pass++) {
            if (permitted(candidate, normals, 0)) {
                return candidate;
            }
            for (var normal : normals) {
                double excess = normal.dot(candidate);
                if (excess <= 0) {
                    continue;
                }
                // Remove the measured excess first; a single ULP of a small component cannot cancel a larger residual.
                if (Math.abs(normal.x()) >= Math.abs(normal.z())) {
                    candidate = new BoundaryVector(inward(candidate.x() - excess / normal.x(), normal.x()), candidate.z());
                } else {
                    candidate = new BoundaryVector(candidate.x(), inward(candidate.z() - excess / normal.z(), normal.z()));
                }
            }
        }
        return permitted(candidate, normals, 0) ? candidate : BoundaryVector.ZERO;
    }

    private static double inward(double component, double normal) {
        return Math.nextAfter(component, normal > 0 ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY);
    }

    private static boolean permitted(BoundaryVector motion, Collection<BoundaryVector> normals, double epsilon) {
        return normals.stream().allMatch(normal -> normal.dot(motion) <= epsilon);
    }
}
