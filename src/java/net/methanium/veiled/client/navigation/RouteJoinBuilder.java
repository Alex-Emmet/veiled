package net.methanium.veiled.client.navigation;

import net.methanium.veiled.client.navigation.RouteSurface.Edge;
import net.methanium.veiled.client.navigation.RouteSurface.Join;
import net.methanium.veiled.client.navigation.RouteSurface.JoinKind;
import net.methanium.veiled.client.navigation.RouteSurface.Span;
import net.minecraft.world.phys.Vec3;

final class RouteJoinBuilder {
    static final int MAX_REPAIR_ATTEMPTS = 8;
    static final double DIRECTION_EPSILON = 1e-6;
    static final double POINT_EPSILON = 1e-8;
    static final double OPPOSING_DOT = -.985;

    private static Vec3 unit(Vec3 value) {
        return value.scale(1 / value.length());
    }

    static Join join(Span in, Span out, double width) {
        var center = in.to();
        var tip = new Edge(center, center);
        if (center.distanceToSqr(out.from()) > 0 || in.tangent().dot(out.tangent()) <= OPPOSING_DOT)
            return new Join(tip, new Edge(out.from(), out.from()), JoinKind.PINCHED_CUSP, 0);

        var planeAxis = in.normal().cross(out.normal());
        if (in.normal().dot(out.normal()) > 0 && planeAxis.lengthSqr() < DIRECTION_EPSILON * DIRECTION_EPSILON
                && Math.abs(in.normal().dot(out.tangent())) < POINT_EPSILON
                && Math.abs(out.normal().dot(in.tangent())) < POINT_EPSILON) {
            var bisector = unit(in.lateral().add(out.lateral()));
            double signedTurn = in.normal().dot(in.tangent().cross(out.tangent()));
            double desired = width / bisector.dot(in.lateral());
            double limit = seamLimit(bisector, in, out, width);
            double miter = Math.min(desired, limit);
            if (Math.abs(signedTurn) < DIRECTION_EPSILON) {
                var seam = Edge.crossSection(center, bisector, miter);
                return new Join(seam, seam, JoinKind.SHARED_SEAM, 0);
            }
            // Narrow both outer offsets to match the bounded inner offset. Two half-planes and one bevel partition the bend.
            var inner = center.add(bisector.scale(Math.copySign(miter, signedTurn)));
            double offset = miter * bisector.dot(in.lateral());
            var inOuter = center.subtract(in.lateral().scale(Math.copySign(offset, signedTurn)));
            var outOuter = center.subtract(out.lateral().scale(Math.copySign(offset, signedTurn)));
            return signedTurn > 0
                ? new Join(new Edge(inner, inOuter), new Edge(inner, outOuter), JoinKind.PLANAR_BEVEL, 0)
                : new Join(new Edge(inOuter, inner), new Edge(outOuter, inner), JoinKind.PLANAR_BEVEL, 0);
        }
        if (planeAxis.lengthSqr() >= DIRECTION_EPSILON * DIRECTION_EPSILON) {
            var direction = unit(planeAxis);
            if (direction.dot(in.lateral()) < 0) direction = direction.scale(-1);
            if (direction.dot(in.lateral()) >= .2 && direction.dot(out.lateral()) >= .2) {
                var seam = Edge.crossSection(center, direction, seamLimit(direction, in, out, width));
                return new Join(seam, seam, JoinKind.SHARED_SEAM, 0);
            }
        }

        var lateral = in.lateral().add(out.lateral());
        if (lateral.lengthSqr() < DIRECTION_EPSILON * DIRECTION_EPSILON)
            return new Join(tip, tip, JoinKind.PINCHED_CUSP, 0);

        double trim = Math.min(width, Math.min(in.length(), out.length()) * .2);
        var crease = Edge.crossSection(center, unit(lateral), trim * .25);
        return new Join(crease, crease, JoinKind.FOLD, trim);
    }

    private static double seamLimit(Vec3 direction, Span in, Span out, double width) {
        double incoming = Math.abs(in.tangent().dot(direction));
        double outgoing = Math.abs(out.tangent().dot(direction));
        return Math.min(Math.min(in.length() * .25 / incoming, out.length() * .25 / outgoing),
            Math.min(width / Math.abs(in.lateral().dot(direction)), width / Math.abs(out.lateral().dot(direction))));
    }
}
