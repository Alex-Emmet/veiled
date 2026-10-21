package net.methanium.veiled.navigation;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

public final class NavigationGraphCompiler {
    private NavigationGraphCompiler() {}
    public static NavigationGraph compile(CapturedMapGeometry geometry) {
        try (var scope = net.methanium.veiled.debug.performance.PerformanceTimer.start(
                net.methanium.veiled.debug.performance.PerformanceStage.NAVIGATION_COMPILE)) {
        var world = new NavigationCollisionSnapshot(geometry);
        var evaluator = new WalkabilityEvaluator(world, .6, 1.8);
        var map = geometry.definition();
        var nodes = new ArrayList<NavigationNode>();
        record Column(double x, double z) {}
        var columns = new LinkedHashMap<Column, List<NavigationNode>>();
        var area = map.playArea();
        for (int x = (int) Math.floor((area.centerX() - area.radius()) * 2); x <= (int) Math.ceil((area.centerX() + area.radius()) * 2); x++) {
            if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
            for (int z = (int) Math.floor((area.centerZ() - area.radius()) * 2); z <= (int) Math.ceil((area.centerZ() + area.radius()) * 2); z++) {
                if (area.contains(x / 2.0, z / 2.0)) {
                    if (columns.size() == NavigationGraphValidator.MAX_NODES) throw new IllegalArgumentException("Navigation area exceeds sample limit");
                    columns.put(new Column(x / 2.0, z / 2.0), List.of());
                }
            }
        }
        var targets = new ArrayList<net.methanium.veiled.map.PositionRegion>();
        if (map.daySpawn() != null) targets.add(map.daySpawn());
        for (var slot : map.playerSlots()) { targets.add(slot.house()); targets.add(slot.meetingSeat()); }
        targets.addAll(map.executionPositions());
        for (var target : targets) if (target != null) columns.putIfAbsent(new Column(target.x(), target.z()), List.of());
        int columnsVisited = 0;
        for (var column : columns.keySet()) {
            if ((columnsVisited++ & 255) == 0 && Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
            var landings = new ArrayList<NavigationNode>();
            for (var point : evaluator.landings(column.x(), column.z(), geometry.getMinY() + .01,
                    geometry.getMinY() + geometry.getHeight() - 1.81)) {
                if (nodes.size() == NavigationGraphValidator.MAX_NODES) throw new IllegalArgumentException("Navigation graph exceeds node limit");
                var node = new NavigationNode(nodes.size(), point);
                nodes.add(node); landings.add(node);
            }
            columns.put(column, List.copyOf(landings));
        }
        var adjacency = new ArrayList<List<NavigationEdge>>();
        var portals = new LinkedHashMap<BlockPos, Integer>();
        int edgeCount = 0;
        for (var from : nodes) {
            if ((from.id() & 255) == 0 && Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
            var candidates = new LinkedHashSet<NavigationNode>();
            var point = from.position();
            for (int[] direction : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) for (int distance = 1; distance <= 3; distance++)
                candidates.addAll(columns.getOrDefault(new Column(point.x + direction[0] * distance / 2.0,
                    point.z + direction[1] * distance / 2.0), List.of()));
            if (point.x * 2 != Math.rint(point.x * 2) || point.z * 2 != Math.rint(point.z * 2)) {
                for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++)
                    candidates.addAll(columns.getOrDefault(new Column((Math.rint(point.x * 2) + dx) / 2,
                        (Math.rint(point.z * 2) + dz) / 2), List.of()));
            }
            for (var target : targets) if (target != null && Math.hypot(point.x - target.x(), point.z - target.z()) <= 1.5)
                candidates.addAll(columns.getOrDefault(new Column(target.x(), target.z()), List.of()));
            var edges = new ArrayList<NavigationEdge>();
            for (var to : candidates) {
                if (to.id() == from.id()) continue;
                var passage = evaluator.passage(point, to.position());
                if (passage.isEmpty()) continue;
                double cost = 0;
                Vec3 previous = point;
                for (var next : passage) { cost += previous.distanceTo(next); previous = next; }
                if (cost == 0) continue;
                var required = world.doors(point, passage).stream().map(pos -> portals.computeIfAbsent(pos, ignored -> portals.size())).toList();
                edges.add(new NavigationEdge(from.id(), to.id(), cost, passage, required));
                if (++edgeCount > NavigationGraphValidator.MAX_EDGES) throw new IllegalArgumentException("Navigation graph exceeds edge limit");
            }
            adjacency.add(List.copyOf(edges));
        }
        var graph = new NavigationGraph(map.revision(), NavigationGraph.STANDARD_PLAYER, nodes, adjacency, List.copyOf(portals.keySet()));
        NavigationGraphValidator.validateDestinations(graph, targets);
        return graph;
        }
    }
}
