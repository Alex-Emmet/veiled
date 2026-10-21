package net.methanium.veiled.navigation;

import java.util.*;
import net.minecraft.world.phys.Vec3;
import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.debug.performance.*;

public final class NavigationGraphPathfinder {
    public NavigationRoute find(NavigationGraph graph, NavigationAccessSnapshot access, Vec3 origin, PositionRegion target) {
        return find(graph, access, origin, target, NavigationObstacles.EMPTY);
    }
    public NavigationRoute find(NavigationGraph graph, NavigationAccessSnapshot access, Vec3 origin, PositionRegion target, NavigationObstacles obstacles) {
        try (var ignored = PerformanceTimer.start(PerformanceStage.NAVIGATION_SEARCH)) {
            if (!access.permitted() || graph.nodes().isEmpty()) return NavigationRoute.EMPTY;
            int start = -1;
            double nearest = 2.25;
            for (var node : graph.nodes()) {
                double distance = node.position().distanceToSqr(origin);
                if (distance < nearest && Math.abs(node.position().y - origin.y) <= .6 && obstacles.allows(origin, List.of(node.position()))) {
                    start = node.id(); nearest = distance;
                }
            }
            if (start < 0) return NavigationRoute.EMPTY;
            record Candidate(int id, double cost) {}
            var queue = new PriorityQueue<Candidate>(Comparator.comparingDouble(Candidate::cost));
            double[] costs = new double[graph.nodes().size()]; Arrays.fill(costs, Double.POSITIVE_INFINITY);
            NavigationEdge[] links = new NavigationEdge[costs.length];
            costs[start] = 0; queue.add(new Candidate(start, 0));
            int visited = 0;
            while (!queue.isEmpty()) {
                if ((visited++ & 255) == 0 && Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
                var current = queue.remove();
                if (current.cost() != costs[current.id()]) continue;
                Vec3 point = graph.nodes().get(current.id()).position();
                if (target.target().contains(point.x, point.y, point.z)) {
                    var pieces = new ArrayList<List<Vec3>>();
                    int cursor = current.id();
                    while (links[cursor] != null) { var edge = links[cursor]; pieces.add(edge.passage()); cursor = edge.from(); }
                    Collections.reverse(pieces);
                    var route = new ArrayList<Vec3>(); route.add(graph.nodes().get(start).position());
                    for (var piece : pieces) {
                        route.addAll(piece);
                        if (route.size() > NavigationRoute.MAX_WAYPOINTS) return NavigationRoute.EMPTY;
                    }
                    return new NavigationRoute(route);
                }
                for (var edge : graph.adjacency().get(current.id())) {
                    if (!access.allows(edge) || !obstacles.allows(point, edge.passage())) continue;
                    double cost = current.cost() + edge.cost();
                    if (cost >= costs[edge.to()]) continue;
                    costs[edge.to()] = cost; links[edge.to()] = edge;
                    queue.add(new Candidate(edge.to(), cost));
                }
            }
            return NavigationRoute.EMPTY;
        }
    }
}
