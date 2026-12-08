package net.methanium.veiled.infrastructure.navigation.search;

import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import java.util.*;
import net.minecraft.world.phys.Vec3;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.debug.performance.*;

public final class NavigationGraphPathfinder {
    public NavigationRoute find(NavigationGraph graph, NavigationAccessSnapshot access, Vec3 origin, PositionRegion target) {
        return find(graph, access, origin, target, NavigationObstacles.EMPTY);
    }
    public NavigationRoute find(NavigationGraph graph, NavigationAccessSnapshot access, Vec3 origin, PositionRegion target, NavigationObstacles obstacles) {
        var result = search(PreparedNavigationGraph.build(graph), access, origin, target, obstacles);
        return result instanceof NavigationSearchResult.Found found ? found.route() : NavigationRoute.EMPTY;
    }
    public NavigationSearchResult search(PreparedNavigationGraph prepared, NavigationAccessSnapshot access, Vec3 origin, PositionRegion target, NavigationObstacles obstacles) {
        try (var ignored = PerformanceTimer.start(PerformanceStage.NAVIGATION_SEARCH)) {
            var graph = prepared.graph();
            if (!access.permitted()) return new NavigationSearchResult.Unreachable();
            int start = prepared.spatialIndex().nearest(graph, origin, obstacles);
            if (start < 0) return new NavigationSearchResult.NoStartingNode();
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
                    var pieces = new ArrayList<NavigationEdge>();
                    int cursor = current.id();
                    while (links[cursor] != null) { var edge = links[cursor]; pieces.add(edge); cursor = edge.from(); }
                    Collections.reverse(pieces);
                    var route = new ArrayList<Vec3>(); route.add(graph.nodes().get(start).position());
                    var segments = new ArrayList<TraversalType>();
                    for (var piece : pieces) {
                        route.addAll(piece.passage());
                        segments.addAll(Collections.nCopies(piece.passage().size(), piece.traversal()));
                        if (route.size() > NavigationRoute.MAX_WAYPOINTS) throw new IllegalStateException("Navigation route exceeds waypoint limit");
                    }
                    return new NavigationSearchResult.Found(new NavigationRoute(route, segments));
                }
                for (var edge : graph.adjacency().get(current.id())) {
                    if (!access.allows(edge) || !obstacles.allows(point, edge.passage())) continue;
                    double cost = current.cost() + edge.cost();
                    if (cost >= costs[edge.to()]) continue;
                    costs[edge.to()] = cost; links[edge.to()] = edge;
                    queue.add(new Candidate(edge.to(), cost));
                }
            }
            return new NavigationSearchResult.Unreachable();
        }
    }
}
