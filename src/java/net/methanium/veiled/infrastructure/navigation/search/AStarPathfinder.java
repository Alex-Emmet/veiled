package net.methanium.veiled.infrastructure.navigation.search;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.minecraft.world.phys.Vec3;

public final class AStarPathfinder {
    private record Candidate(Vec3 point, double cost, double estimate) {}
    private record Link(Vec3 previous, List<Vec3> passage, TraversalType traversal) {}
    private static final double STEP = 0.5;
    private final NavigationSettings settings;

    public AStarPathfinder(NavigationSettings settings) { this.settings = settings; }

    public NavigationRoute find(WalkabilityEvaluator evaluator, Vec3 origin, PositionRegion destination) {
        // Snap to a supported surface, including half-height stairs and slabs.
        var starts = evaluator.landings(origin.x, origin.z, origin.y - 3, origin.y + 0.6);
        if (starts.isEmpty()) return NavigationRoute.EMPTY;
        Vec3 start = starts.stream().min(Comparator.comparingDouble(origin::distanceToSqr)).orElseThrow();
        var open = new PriorityQueue<Candidate>(Comparator.comparingDouble(Candidate::estimate));
        Map<Vec3, Double> costs = new HashMap<>();
        Map<Vec3, Link> links = new HashMap<>();
        var closed = new HashSet<Vec3>();
        costs.put(start, 0.0);
        open.add(new Candidate(start, 0, heuristic(start, destination)));
        int visited = 0;
        while (!open.isEmpty() && visited++ < settings.maxVisitedNodes()) {
            Candidate current = open.remove();
            Vec3 point = current.point();
            if (!closed.add(point)) continue;
            if (destination.target().contains(point.x, point.y, point.z)) return route(point, links);
            List<Vec3> neighbors = new ArrayList<>();
            for (int[] direction : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                for (int distance = 1; distance <= 3; distance++) {
                    double x = point.x + direction[0] * STEP * distance;
                    double z = point.z + direction[1] * STEP * distance;
                    if (Math.abs(x - origin.x) > settings.searchRadius() || Math.abs(z - origin.z) > settings.searchRadius()) continue;
                    neighbors.addAll(evaluator.landings(x, z, point.y - 3, point.y + 1.25));
                }
            }
            // Small regions need not contain a grid point. Try their exact horizontal anchor nearby.
            if (Math.hypot(point.x - destination.x(), point.z - destination.z()) <= 1.5) {
                neighbors.addAll(evaluator.landings(destination.x(), destination.z(), point.y - 3, point.y + 1.25));
            }
            for (Vec3 next : neighbors) {
                if (closed.contains(next) || Math.abs(next.y - origin.y) > settings.verticalRange()) continue;
                if (Math.abs(next.x - origin.x) > settings.searchRadius() || Math.abs(next.z - origin.z) > settings.searchRadius()) continue;
                var walk = evaluator.walk(point, next);
                var traversal = walk.isPresent() ? TraversalType.WALK : TraversalType.JUMP;
                List<Vec3> passage = walk.or(() -> evaluator.jump(point, next)).orElse(List.of());
                if (passage.isEmpty()) continue;
                double cost = current.cost() + point.distanceTo(next) + Math.max(0, next.y - point.y) * 0.5;
                if (cost >= costs.getOrDefault(next, Double.POSITIVE_INFINITY)) continue;
                costs.put(next, cost);
                links.put(next, new Link(point, passage, traversal));
                open.add(new Candidate(next, cost, cost + heuristic(next, destination)));
            }
        }
        return NavigationRoute.EMPTY;
    }

    private double heuristic(Vec3 point, PositionRegion destination) {
        return Math.max(0, Math.hypot(point.x - destination.x(), point.z - destination.z()) - destination.radius());
    }

    private NavigationRoute route(Vec3 goal, Map<Vec3, Link> links) {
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
