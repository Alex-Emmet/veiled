package net.methanium.veiled.navigation;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

public final class NavigationGraphCompiler {
    private static final int[][] DIRECTIONS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private NavigationGraphCompiler() {}
    public static NavigationGraph compile(CapturedMapGeometry geometry) {
        return compileWithStats(geometry).graph();
    }
    public record Compilation(NavigationGraph graph, NavigationCompilationStats stats) {}
    public static Compilation compileWithStats(CapturedMapGeometry geometry) {
        try (var scope = net.methanium.veiled.debug.performance.PerformanceTimer.start(
                net.methanium.veiled.debug.performance.PerformanceStage.NAVIGATION_COMPILE)) {
        var world = new NavigationCollisionSnapshot(geometry);
        var evaluator = new WalkabilityEvaluator(world, .6, 1.8);
        var map = geometry.definition();
        var nodes = new ArrayList<NavigationNode>();
        record Column(double x, double z) {}
        var columns = new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<List<NavigationNode>>();
        var special = new LinkedHashMap<Column, List<NavigationNode>>();
        var surfaces = NavigationSurfaceScanner.scan(geometry, world);
        var targets = new ArrayList<net.methanium.veiled.map.PositionRegion>();
        if (map.daySpawn() != null) targets.add(map.daySpawn());
        for (var slot : map.playerSlots()) { targets.add(slot.house()); targets.add(slot.meetingSeat()); }
        targets.addAll(map.executionPositions());
        long candidateLandings = 0;
        int columnsVisited = 0;
        for (long key : surfaces.keys()) {
            if ((columnsVisited++ & 255) == 0 && Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
            var landings = new ArrayList<NavigationNode>();
            for (double y : surfaces.heights(key)) {
                candidateLandings++;
                var point = new Vec3(NavigationSampling.x(key), y, NavigationSampling.z(key));
                if (!evaluator.standing(point)) continue;
                if (nodes.size() == NavigationGraphValidator.MAX_NODES) throw limitFailure("node_limit", NavigationGraphValidator.MAX_NODES);
                var node = new NavigationNode(nodes.size(), point);
                nodes.add(node); landings.add(node);
            }
            columns.put(key, List.copyOf(landings));
        }
        // Exact destination coordinates are deliberately not rounded into lattice keys.
        for (var target : targets) if (target != null) {
            var column = new Column(target.x(), target.z());
            if (special.containsKey(column)) continue;
            boolean lattice = target.x() * 2 == Math.rint(target.x() * 2) && target.z() * 2 == Math.rint(target.z() * 2);
            if (lattice) { special.put(column, columns.getOrDefault(NavigationSampling.columnKey(target.x(), target.z()), List.of())); continue; }
            var landings = new ArrayList<NavigationNode>();
            for (var point : evaluator.landings(target.x(), target.z(), geometry.getMinY() + .01,
                    geometry.getMinY() + geometry.getHeight() - 1.81)) {
                if (nodes.size() >= NavigationGraphValidator.MAX_NODES) throw limitFailure("node_limit", NavigationGraphValidator.MAX_NODES);
                var node = new NavigationNode(nodes.size(), point);
                nodes.add(node); landings.add(node);
            }
            special.put(column, List.copyOf(landings));
        }
        var adjacency = new ArrayList<List<NavigationEdge>>();
        var portals = new LinkedHashMap<BlockPos, Integer>();
        int edgeCount = 0;
        long candidateEdges = 0;
        for (var from : nodes) {
            if ((from.id() & 255) == 0 && Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
            var candidates = new LinkedHashSet<NavigationNode>();
            var point = from.position();
            boolean lattice = point.x * 2 == Math.rint(point.x * 2) && point.z * 2 == Math.rint(point.z * 2);
            for (int[] direction : DIRECTIONS) for (int distance = 1; distance <= 3; distance++) {
                double x = point.x + direction[0] * distance / 2.0, z = point.z + direction[1] * distance / 2.0;
                candidates.addAll(lattice ? columns.getOrDefault(NavigationSampling.columnKey(x, z), List.of())
                    : special.getOrDefault(new Column(x, z), List.of()));
            }
            if (point.x * 2 != Math.rint(point.x * 2) || point.z * 2 != Math.rint(point.z * 2)) {
                for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++)
                    candidates.addAll(columns.getOrDefault(NavigationSampling.columnKey((Math.rint(point.x * 2) + dx) / 2,
                        (Math.rint(point.z * 2) + dz) / 2), List.of()));
            }
            for (var target : targets) if (target != null && Math.hypot(point.x - target.x(), point.z - target.z()) <= 1.5)
                candidates.addAll(special.getOrDefault(new Column(target.x(), target.z()), List.of()));
            var edges = new ArrayList<NavigationEdge>();
            for (var to : candidates) {
                if (to.id() == from.id()) continue;
                candidateEdges++;
                var passage = evaluator.passage(point, to.position());
                if (passage.isEmpty()) continue;
                double cost = 0;
                Vec3 previous = point;
                for (var next : passage) { cost += previous.distanceTo(next); previous = next; }
                if (cost == 0) continue;
                var required = world.doors(point, passage).stream().map(pos -> portals.computeIfAbsent(pos, ignored -> portals.size())).toList();
                edges.add(new NavigationEdge(from.id(), to.id(), cost, passage, required));
                if (++edgeCount > NavigationGraphValidator.MAX_EDGES) throw limitFailure("edge_limit", NavigationGraphValidator.MAX_EDGES);
            }
            adjacency.add(List.copyOf(edges));
        }
        var graph = new NavigationGraph(map.revision(), NavigationGraph.STANDARD_PLAYER, nodes, adjacency, List.copyOf(portals.keySet()));
        NavigationGraphValidator.validateDestinations(graph, targets);
        var stats = new NavigationCompilationStats(geometry.sections().size(), geometry.sections().size() * 4096L,
            surfaces.size(), candidateLandings, nodes.size(), candidateEdges, edgeCount, candidateEdges - edgeCount, world.cacheEntries());
        var performance = net.methanium.veiled.debug.performance.PerformanceRegistry.shared;
        performance.add(net.methanium.veiled.debug.performance.PerformanceCounter.NAVIGATION_CANDIDATE_COLUMNS, surfaces.size());
        performance.add(net.methanium.veiled.debug.performance.PerformanceCounter.NAVIGATION_VALID_LANDINGS, nodes.size());
        performance.add(net.methanium.veiled.debug.performance.PerformanceCounter.NAVIGATION_GRAPH_NODES, nodes.size());
        performance.add(net.methanium.veiled.debug.performance.PerformanceCounter.NAVIGATION_GRAPH_EDGES, edgeCount);
        return new Compilation(graph, stats);
        }
    }

    private static net.methanium.veiled.map.validation.MapCompilationException limitFailure(String code, int limit) {
        return new net.methanium.veiled.map.validation.MapCompilationException(
            new net.methanium.veiled.map.validation.ValidationIssue(
                net.methanium.veiled.map.validation.IssueSeverity.ERROR, "map.navigation." + code,
                "navigation", List.of(Integer.toString(limit))));
    }
}
