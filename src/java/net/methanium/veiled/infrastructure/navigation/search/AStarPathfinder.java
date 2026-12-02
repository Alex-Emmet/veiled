package net.methanium.veiled.infrastructure.navigation.search;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationBoundaryClearance;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationObstacles;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
import net.methanium.veiled.infrastructure.navigation.geometry.WalkabilityEvaluator;
import net.methanium.veiled.infrastructure.navigation.geometry.WorldCollisionAdapter;
import net.methanium.veiled.infrastructure.navigation.graph.TraversalType;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationSettings;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class AStarPathfinder {
    private record Candidate(Vec3 point, double cost, double estimate) {}
    private record Link(Vec3 previous, List<Vec3> passage, TraversalType traversal) {}
    private static final int[][] DIRECTIONS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private static final double STEP = 0.5;
    private static final int MAX_REJOIN_VISITS = 192;
    private final NavigationSettings settings;

    public AStarPathfinder(NavigationSettings settings) { this.settings = settings; }

    public NavigationRoute find(WalkabilityEvaluator evaluator, Vec3 origin, PositionRegion destination) {
        // Snap to a supported surface, including half-height stairs and slabs.
        var starts = evaluator.landings(origin.x, origin.z, origin.y - 3, origin.y + 0.6);
        if (starts.isEmpty()) return NavigationRoute.EMPTY;
        Vec3 start = starts.stream().min(Comparator.comparingDouble(origin::distanceToSqr)).orElseThrow();
        var delta = new Vec3(settings.searchRadius(), settings.verticalRange(), settings.searchRadius());
        var bounds = new AABB(origin.subtract(delta), origin.add(delta));
        var anchor = new Vec3(destination.x(), destination.y(), destination.z());
        return new Search(evaluator, start, bounds, destination, List.of(anchor), null, settings.maxVisitedNodes())
            .advance(settings.maxVisitedNodes(), () -> {});
    }

    public static Rejoin rejoin(NavigationSeedGeometry geometry, CompiledMovementPlan boundary, Set<BlockPos> blocked,
            Vec3 origin, List<Vec3> goals) {
        var center = BlockPos.containing(origin);
        var minBlock = center.offset(-3, -2, -3);
        var maxBlock = center.offset(3, 4, 3);
        var captured = AABB.encapsulatingFullBlocks(minBlock, maxBlock);
        double radius = WalkabilityEvaluator.STANDARD_BODY_WIDTH / 2;
        var bounds = new AABB(
            Math.max(captured.minX + radius, origin.x - 3), Math.max(center.getY() - 1, origin.y - 1.25),
            Math.max(captured.minZ + radius, origin.z - 3), Math.min(captured.maxX - radius, origin.x + 3),
            origin.y + 1.25, Math.min(captured.maxZ - radius, origin.z + 3));
        var obstacles = new ArrayList<>(geometry.obstacles().boxes());
        var hazards = new HashSet<>(geometry.hazards());
        if (!blocked.isEmpty()) {
            for (var pos : BlockPos.betweenClosed(minBlock, maxBlock)) {
                if (!blocked.contains(pos)) continue;
                obstacles.add(new AABB(pos));
                hazards.add(pos.immutable());
            }
        }
        var collision = new NavigationSeedGeometry(new NavigationObstacles(obstacles), geometry.climbableCells(),
            geometry.portalCells(), hazards, geometry.loadedChunks());
        var evaluator = new WalkabilityEvaluator(new WorldCollisionAdapter() {
            @Override
            public boolean loaded(AABB box) {
                return box.minX >= captured.minX && box.maxX <= captured.maxX
                    && box.minY >= captured.minY && box.maxY <= captured.maxY
                    && box.minZ >= captured.minZ && box.maxZ <= captured.maxZ && collision.loaded(box);
            }

            @Override
            public List<AABB> collisions(AABB box) { return collision.collisions(box); }

            @Override
            public boolean safeSupport(AABB box) { return collision.safeSupport(box); }
        }, WalkabilityEvaluator.STANDARD_BODY_WIDTH, WalkabilityEvaluator.STANDARD_BODY_HEIGHT);
        var anchors = goals.stream().filter(goal -> inside(bounds, goal)).distinct().filter(evaluator::standing).toList();
        var start = !anchors.isEmpty() && evaluator.standing(origin) ? origin : null;
        var search = new Search(evaluator, start, bounds, null, anchors, boundary, MAX_REJOIN_VISITS);
        long capturedUnits = (long) obstacles.size() + hazards.size() + geometry.loadedChunks().size()
            + geometry.climbableCells().size() + geometry.portalCells().size();
        return new Rejoin(search, capturedUnits);
    }

    public static final class Rejoin {
        private final Search search;
        private final long capturedUnits;

        private Rejoin(Search search, long capturedUnits) {
            this.search = search;
            this.capturedUnits = capturedUnits;
        }

        public NavigationRoute advance(int budget) {
            return advance(budget, NavigationDeadline.countOnly().checkpoint());
        }

        public NavigationRoute advance(int budget, Runnable checkpoint) {
            if (budget <= 0) throw new IllegalArgumentException("Expected a positive work budget");
            return search.advance(budget, checkpoint);
        }

        public long retainedUnits() {
            return capturedUnits + search.anchors.size() + search.open.size() + search.costs.size()
                + search.closed.size() + 5L * search.links.size();
        }
    }

    private static final class Search {
        private final WalkabilityEvaluator evaluator;
        private final AABB bounds;
        private final PositionRegion destination;
        private final List<Vec3> anchors;
        private final CompiledMovementPlan boundary;
        private final PriorityQueue<Candidate> open = new PriorityQueue<>(Comparator.comparingDouble(Candidate::estimate));
        private final Map<Vec3, Double> costs = new HashMap<>();
        private final Map<Vec3, Link> links = new HashMap<>();
        private final Set<Vec3> closed = new HashSet<>();
        private int remaining;
        private NavigationRoute result;

        private Search(WalkabilityEvaluator evaluator, Vec3 start, AABB bounds, PositionRegion destination,
                List<Vec3> anchors, CompiledMovementPlan boundary, int maxVisits) {
            this.evaluator = evaluator;
            this.bounds = bounds;
            this.destination = destination;
            this.anchors = anchors;
            this.boundary = boundary;
            remaining = maxVisits;
            if (start != null) {
                costs.put(start, 0.0);
                open.add(new Candidate(start, 0, heuristic(start)));
            }
        }

        private NavigationRoute advance(int budget, Runnable checkpoint) {
            while (result == null && !open.isEmpty() && remaining > 0 && budget > 0) {
                if (destination == null) checkpoint.run();
                remaining--;
                budget--;
                var current = open.remove();
                var point = current.point();
                if (!closed.add(point)) continue;
                boolean reached = destination == null ? anchors.contains(point) : destination.target().contains(point.x, point.y, point.z);
                if (reached) result = route(point, links);
                else expand(current);
            }
            if (result == null && (open.isEmpty() || remaining == 0)) result = NavigationRoute.EMPTY;
            return result;
        }

        private void expand(Candidate current) {
            var point = current.point();
            var neighbors = new ArrayList<Vec3>();
            double minY = point.y - 3;
            double maxY = point.y + 1.25;
            if (destination == null) {
                minY = Math.max(minY, bounds.minY);
                maxY = Math.min(maxY, bounds.maxY);
            }
            for (int[] direction : DIRECTIONS) {
                for (int distance = 1; distance <= 3; distance++) {
                    double x = point.x + direction[0] * STEP * distance;
                    double z = point.z + direction[1] * STEP * distance;
                    if (x < bounds.minX || x > bounds.maxX || z < bounds.minZ || z > bounds.maxZ) continue;
                    neighbors.addAll(evaluator.landings(x, z, minY, maxY));
                }
            }
            for (var anchor : anchors) {
                if (Math.hypot(point.x - anchor.x, point.z - anchor.z) > 1.5) continue;
                if (destination == null) neighbors.add(anchor);
                else neighbors.addAll(evaluator.landings(anchor.x, anchor.z, minY, maxY));
            }
            for (var next : neighbors) {
                if (closed.contains(next) || !inside(bounds, next)) continue;
                var walk = evaluator.walk(point, next);
                var traversal = walk.isPresent() ? TraversalType.WALK : TraversalType.JUMP;
                List<Vec3> passage = walk.or(() -> evaluator.jump(point, next)).orElse(List.of());
                if (passage.isEmpty() || !NavigationBoundaryClearance.allows(boundary, point, passage)) continue;
                double cost = current.cost() + (destination == null ? traversal.passageCost(point, passage)
                    : point.distanceTo(next) + Math.max(0, next.y - point.y) * .5);
                if (cost >= costs.getOrDefault(next, Double.POSITIVE_INFINITY)) continue;
                costs.put(next, cost);
                links.put(next, new Link(point, passage, traversal));
                open.add(new Candidate(next, cost, cost + heuristic(next)));
            }
        }

        private double heuristic(Vec3 point) {
            if (destination != null)
                return Math.max(0, Math.hypot(point.x - destination.x(), point.z - destination.z()) - destination.radius());
            double nearest = Double.POSITIVE_INFINITY;
            for (var anchor : anchors) nearest = Math.min(nearest, point.distanceTo(anchor));
            return nearest;
        }
    }

    private static boolean inside(AABB bounds, Vec3 point) {
        return point.x >= bounds.minX && point.x <= bounds.maxX
            && point.y >= bounds.minY && point.y <= bounds.maxY
            && point.z >= bounds.minZ && point.z <= bounds.maxZ;
    }

    private static NavigationRoute route(Vec3 goal, Map<Vec3, Link> links) {
        List<Link> pieces = new ArrayList<>();
        Vec3 point = goal;
        while (links.containsKey(point)) {
            Link link = links.get(point);
            pieces.add(link);
            point = link.previous();
        }
        Collections.reverse(pieces);
        List<Vec3> points = new ArrayList<>();
        List<TraversalType> segments = new ArrayList<>();
        points.add(point);
        for (var piece : pieces) {
            points.addAll(piece.passage());
            segments.addAll(java.util.Collections.nCopies(piece.passage().size(), piece.traversal()));
        }
        if (points.size() > NavigationRoute.MAX_WAYPOINTS) return NavigationRoute.EMPTY;
        return new NavigationRoute(points, segments);
    }
}
