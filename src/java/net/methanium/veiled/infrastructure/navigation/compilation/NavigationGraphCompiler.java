package net.methanium.veiled.infrastructure.navigation.compilation;
import net.methanium.veiled.debug.performance.NavigationCompilationStats;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import java.util.*;
import net.methanium.veiled.infrastructure.navigation.compilation.NavigationSamplingAnchors.Anchor;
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
            return compile(geometry, null, new NavigationSamplingAnchors(geometry.definition()),
                new net.methanium.veiled.infrastructure.world.storage.IoCancellation()::check);
        }
    }

    static Compilation compile(CapturedMapGeometry geometry, NavigationCompileWindow window,
            NavigationSamplingAnchors anchors, Runnable checkpoint) {
        var sectionKeys = window == null ? geometry.sections().keySet().stream().sorted().toList() : window.sections(geometry);
        var world = new NavigationCollisionSnapshot(geometry);
        var evaluator = new WalkabilityEvaluator(world, WalkabilityEvaluator.STANDARD_BODY_WIDTH,
            WalkabilityEvaluator.STANDARD_BODY_HEIGHT);
        var map = geometry.definition();
        var nodes = new ArrayList<NavigationNode>();
        var columns = new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<List<NavigationNode>>();
        var special = new HashMap<Anchor, List<NavigationNode>>();
        var boundary = NavigationBoundaryClearance.compile(map.playArea());
        var surfaces = NavigationSurfaceScanner.scan(geometry, world, boundary, sectionKeys, checkpoint);
        var targets = net.methanium.veiled.map.spatial.SpatialDestinations.required(map);
        long candidateLandings = 0;
        int columnsVisited = 0;
        for (long key : surfaces.keys()) {
            if ((columnsVisited++ & 255) == 0) checkpoint.run();
            var landings = new ArrayList<NavigationNode>();
            for (double y : surfaces.heights(key)) {
                candidateLandings++;
                var point = new Vec3(NavigationSampling.x(key), y, NavigationSampling.z(key));
                if (window != null && !window.contains(point) || !evaluator.standing(point)) continue;
                if (nodes.size() == NavigationGraphValidator.MAX_NODES) throw limitFailure("node_limit", NavigationGraphValidator.MAX_NODES);
                var node = new NavigationNode(nodes.size(), point);
                nodes.add(node); landings.add(node);
            }
            columns.put(key, List.copyOf(landings));
        }
        // Exact anchors are deliberately not rounded into lattice keys.
        double minSampleY = geometry.getMinY() + .01;
        double maxSampleY = geometry.getMinY() + geometry.getHeight() - WalkabilityEvaluator.STANDARD_BODY_HEIGHT - .01;
        if (window != null) {
            minSampleY = Math.max(minSampleY, window.firstSampleY());
            maxSampleY = Math.min(maxSampleY, window.lastSampleY());
        }
        for (var anchor : anchors.within(window)) {
            checkpoint.run();
            if (!boundary.contains(NavigationBoundaryClearance.body(anchor.x(), anchor.z()))) continue;
            if (anchor.lattice()) {
                special.put(anchor, columns.getOrDefault(NavigationSampling.columnKey(anchor.x(), anchor.z()), List.of()));
                continue;
            }
            var landings = new ArrayList<NavigationNode>();
            if (minSampleY > maxSampleY) continue;
            for (var point : evaluator.landings(anchor.x(), anchor.z(), minSampleY, maxSampleY)) {
                if (window != null && !window.contains(point)) continue;
                if (nodes.size() >= NavigationGraphValidator.MAX_NODES) throw limitFailure("node_limit", NavigationGraphValidator.MAX_NODES);
                var node = new NavigationNode(nodes.size(), point);
                nodes.add(node); landings.add(node);
            }
            special.put(anchor, List.copyOf(landings));
        }
        var ladderColumns = new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<List<NavigationNode>>();
        var ladderPoints = new HashSet<Vec3>();
        for (long sectionKey : sectionKeys) {
            checkpoint.run();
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
                    if (window != null && !window.contains(point)
                            || !boundary.contains(NavigationBoundaryClearance.body(point.x, point.z))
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
            if ((from.id() & 255) == 0) checkpoint.run();
            var candidates = new LinkedHashSet<NavigationNode>();
            var point = from.position();
            boolean lattice = point.x * 2 == Math.rint(point.x * 2) && point.z * 2 == Math.rint(point.z * 2);
            for (int[] direction : DIRECTIONS) for (int distance = 1; distance <= 3; distance++) {
                double x = point.x + direction[0] * distance / 2.0, z = point.z + direction[1] * distance / 2.0;
                candidates.addAll(lattice ? columns.getOrDefault(NavigationSampling.columnKey(x, z), List.of())
                    : special.getOrDefault(new Anchor(x, z), List.of()));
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
            anchors.addNearby(point, special, candidates);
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
                if (point.equals(to.position()) && !climb) continue;
                var required = world.doors(point, passage.get()).stream().map(pos -> portals.computeIfAbsent(pos, ignored -> portals.size())).toList();
                double cost = traversal.passageCost(point, passage.get());
                edges.add(new NavigationEdge(from.id(), to.id(), traversal, cost, passage.get(), required));
                if (edges.size() > 256) throw limitFailure("edge_limit", 256);
                if (++edgeCount > NavigationGraphValidator.MAX_EDGES) throw limitFailure("edge_limit", NavigationGraphValidator.MAX_EDGES);
            }
            adjacency.add(List.copyOf(edges));
        }
        var graph = new NavigationGraph(map.artifactRevision(), NavigationGraph.STANDARD_PLAYER, nodes, adjacency,
            List.copyOf(portals.keySet()), checkpoint);
        if (window == null) NavigationGraphValidator.validateDestinations(graph, targets, checkpoint);
        var stats = new NavigationCompilationStats(sectionKeys.size(), sectionKeys.size() * 4096L,
            surfaces.size(), candidateLandings, nodes.size(), candidateEdges, edgeCount, candidateEdges - edgeCount, world.cacheEntries());
        if (window == null) {
            var performance = net.methanium.veiled.debug.performance.PerformanceRegistry.shared;
            performance.add(net.methanium.veiled.debug.performance.PerformanceCounter.NAVIGATION_CANDIDATE_COLUMNS, surfaces.size());
            performance.add(net.methanium.veiled.debug.performance.PerformanceCounter.NAVIGATION_VALID_LANDINGS, nodes.size());
            performance.add(net.methanium.veiled.debug.performance.PerformanceCounter.NAVIGATION_GRAPH_NODES, nodes.size());
            performance.add(net.methanium.veiled.debug.performance.PerformanceCounter.NAVIGATION_GRAPH_EDGES, edgeCount);
        }
        return new Compilation(graph, stats);
    }

    private static net.methanium.veiled.map.validation.MapCompilationException limitFailure(String code, int limit) {
        return new net.methanium.veiled.map.validation.MapCompilationException(
            new net.methanium.veiled.map.validation.ValidationIssue(
                net.methanium.veiled.map.validation.IssueSeverity.ERROR, "map.navigation." + code,
                "navigation", List.of(Integer.toString(limit))));
    }
}
