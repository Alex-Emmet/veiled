package net.methanium.veiled.infrastructure.navigation.compilation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationBoundaryClearance;
import net.methanium.veiled.infrastructure.navigation.geometry.WalkabilityEvaluator;
import net.methanium.veiled.infrastructure.navigation.graph.TraversalType;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathPiece;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.minecraft.world.phys.Vec3;

final class WalkingPathTracer {
    private static final double SAMPLE_SPACING = .5;
    // A link may cover up to 2,048 horizontal blocks at half-block sampling.
    private static final int MAX_LINK_SAMPLES = 4096;
    private final NavigationCollisionSnapshot collision;
    private final WalkabilityEvaluator evaluator;
    private final CompiledMovementPlan boundary;

    WalkingPathTracer(CapturedMapGeometry geometry) {
        collision = new NavigationCollisionSnapshot(geometry);
        evaluator = new WalkabilityEvaluator(collision, WalkabilityEvaluator.STANDARD_BODY_WIDTH,
            WalkabilityEvaluator.STANDARD_BODY_HEIGHT);
        boundary = NavigationBoundaryClearance.compile(geometry.definition().playArea());
    }

    List<CompiledPathPiece> trace(Vec3 from, Vec3 to, Runnable checkpoint) {
        double span = Math.hypot(to.x - from.x, to.z - from.z);
        if (!(span > 0)) throw new Failure("invalid_span", to);
        double required = Math.ceil(span / SAMPLE_SPACING);
        if (required > MAX_LINK_SAMPLES) throw new Failure("sampling_limit", to);
        int samples = (int) required;
        var pieces = new ArrayList<CompiledPathPiece>(samples);
        var current = from;
        for (int index = 1; index <= samples; index++) {
            checkpoint.run();
            double fraction = index / (double) samples;
            double x = from.x + (to.x - from.x) * fraction;
            double z = from.z + (to.z - from.z) * fraction;
            var next = index == samples ? to : landing(x, current.y, z);
            var passage = evaluator.walk(current, next).orElseThrow(() -> new Failure("unwalkable_line", next));
            if (!NavigationBoundaryClearance.allows(boundary, current, passage)) {
                throw new Failure("outside_boundary", next);
            }
            var portals = collision.doors(current, passage);
            if (portals.size() > 16) throw new Failure("portal_limit", next);
            var travel = TraversalType.WALK;
            pieces.add(new CompiledPathPiece(current, travel, travel.passageCost(current, passage), passage, portals));
            current = next;
        }
        return List.copyOf(pieces);
    }

    private Vec3 landing(double x, double y, double z) {
        var here = new Vec3(x, y, z);
        if (!boundary.contains(NavigationBoundaryClearance.body(x, z))) {
            throw new Failure("outside_boundary", here);
        }
        double window = WalkabilityEvaluator.WALK_LANDING_WINDOW;
        var landings = evaluator.landings(x, z, y - window, y + window).stream()
            .sorted(Comparator.comparingDouble(point -> Math.abs(point.y - y))).toList();
        if (landings.isEmpty()) throw new Failure("unsupported_line", here);
        if (landings.size() > 1 && Double.compare(Math.abs(landings.get(0).y - y), Math.abs(landings.get(1).y - y)) == 0) {
            throw new Failure("ambiguous_floor", here);
        }
        return landings.getFirst();
    }

    static final class Failure extends RuntimeException {
        private final Vec3 position;

        Failure(String code, Vec3 position) {
            super(code);
            this.position = position;
        }

        Vec3 position() { return position; }
    }
}
