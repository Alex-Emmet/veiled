package net.methanium.veiled.infrastructure.navigation.compilation;
import net.methanium.veiled.debug.performance.NavigationCompilationStats;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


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
        var boundary = NavigationBoundaryClearance.compile(map.playArea());
        var surfaces = NavigationSurfaceScanner.scan(geometry, world, boundary);
        var targets = net.methanium.veiled.map.spatial.SpatialDestinations.required(map);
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
            if (!boundary.contains(NavigationBoundaryClearance.body(target.x(), target.z()))) continue;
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
        var ladderColumns = new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<List<NavigationNode>>();
        var ladderPoints = new HashSet<Vec3>();
        for (long sectionKey : geometry.sections().keySet().stream().sorted().toList()) {
            if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
            var section = net.minecraft.core.SectionPos.of(sectionKey);
            geometry.sections().get(sectionKey).forEachState((x, y, z, state) -> {
                if (!(state.getBlock() instanceof net.minecraft.world.level.block.LadderBlock)
                        && !(state.getBlock() instanceof net.minecraft.world.level.block.TrapDoorBlock)) return;
                var pos = new BlockPos(section.minBlockX() + x, section.minBlockY() + y, section.minBlockZ() + z);
                if (!NavigationBlockPolicy.climbable(state, geometry.getBlockState(pos.below()))) return;
                // Sample the whole block, including its top and sides, so every rung can
                // connect to platforms in any direction. Adjacent blocks share samples.
                for (int dx = 0; dx <= 2; dx++) for (int dy = 0; dy <= 2; dy++) for (int dz = 0; dz <= 2; dz++) {
                    var point = new Vec3(pos.getX() + dx / 2.0, pos.getY() + dy / 2.0, pos.getZ() + dz / 2.0);
                    if (!boundary.contains(NavigationBoundaryClearance.body(point.x, point.z))
                            || !ladderPoints.add(point) || !evaluator.climbing(point)) continue;
                    if (nodes.size() >= NavigationGraphValidator.MAX_NODES) throw limitFailure("node_limit", NavigationGraphValidator.MAX_NODES);
                    var node = new NavigationNode(nodes.size(), point, NavigationNodeKind.LADDER);
                    nodes.add(node);
                    ladderColumns.computeIfAbsent(NavigationSampling.columnKey(point.x, point.z), ignored -> new ArrayList<>()).add(node);
                }
            });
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
            for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) {
                long key = NavigationSampling.columnKey((Math.rint(point.x * 2) + dx) / 2,
                    (Math.rint(point.z * 2) + dz) / 2);
                candidates.addAll(ladderColumns.getOrDefault(key, List.of()));
                if (from.kind() == NavigationNodeKind.LADDER) candidates.addAll(columns.getOrDefault(key, List.of()));
            }
            for (var target : targets) if (target != null && Math.hypot(point.x - target.x(), point.z - target.z()) <= 1.5)
                candidates.addAll(special.getOrDefault(new Column(target.x(), target.z()), List.of()));
            var edges = new ArrayList<NavigationEdge>();
            for (var to : candidates) {
                if (to.id() == from.id()) continue;
                boolean climb = from.kind() == NavigationNodeKind.LADDER || to.kind() == NavigationNodeKind.LADDER;
                if (climb && (Math.abs(point.y - to.position().y) > 1.01
                        || Math.hypot(point.x - to.position().x, point.z - to.position().z) > 1.5)) continue;
                candidateEdges++;
                var walk = climb ? Optional.<List<Vec3>>empty() : evaluator.walk(point, to.position());
                var traversal = climb ? TraversalType.CLIMB : walk.isPresent() ? TraversalType.WALK : TraversalType.JUMP;
                var passage = climb ? evaluator.climb(point, to.position()) : walk.or(() -> evaluator.jump(point, to.position()));
                if (passage.isEmpty() || !NavigationBoundaryClearance.allows(boundary, point, passage.get())) continue;
                double cost = 0;
                Vec3 previous = point;
                for (var next : passage.get()) { cost += previous.distanceTo(next); previous = next; }
                if (cost == 0 && !climb) continue;
                var required = world.doors(point, passage.get()).stream().map(pos -> portals.computeIfAbsent(pos, ignored -> portals.size())).toList();
                double penalty = traversal == TraversalType.CLIMB ? 1 : traversal == TraversalType.JUMP ? 1.5 : 0;
                cost = Math.max(cost + penalty, point.distanceTo(to.position()));
                edges.add(new NavigationEdge(from.id(), to.id(), traversal, cost, passage.get(), required));
                if (edges.size() > 256) throw limitFailure("edge_limit", 256);
                if (++edgeCount > NavigationGraphValidator.MAX_EDGES) throw limitFailure("edge_limit", NavigationGraphValidator.MAX_EDGES);
            }
            adjacency.add(List.copyOf(edges));
        }
        var graph = new NavigationGraph(map.artifactRevision(), NavigationGraph.STANDARD_PLAYER, nodes, adjacency, List.copyOf(portals.keySet()));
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
