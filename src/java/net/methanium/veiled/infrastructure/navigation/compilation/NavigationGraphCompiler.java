package net.methanium.veiled.infrastructure.navigation.compilation;
import net.methanium.veiled.spatial.navigation.page.NavigationMovementProfile;
import net.methanium.veiled.spatial.navigation.page.LinearMotion;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeKind;
import net.methanium.veiled.spatial.navigation.page.NavigationNode;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.debug.performance.NavigationCompilationStats;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import java.util.*;
import java.util.function.Function;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import net.methanium.veiled.infrastructure.navigation.compilation.NavigationSamplingAnchors.Anchor;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import static net.methanium.veiled.spatial.navigation.page.NavigationMovementProfile.*;

public final class NavigationGraphCompiler {
    private static final int[][] DIRECTIONS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private static final int[][] JUMP_DIRECTIONS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
    private NavigationGraphCompiler() {}
    public static NavigationGraph compile(CapturedMapGeometry geometry) {
        return compileWithStats(geometry).graph();
    }
    public record Compilation(NavigationGraph graph, NavigationCompilationStats stats) {}
    public static Compilation compileWithStats(CapturedMapGeometry geometry) {
        try (var scope = net.methanium.veiled.debug.performance.PerformanceTimer.start(
                net.methanium.veiled.debug.performance.PerformanceStage.NAVIGATION_COMPILE)) {
            return compile(geometry, null, new NavigationSamplingAnchors(geometry.definition()), V5,
                new net.methanium.veiled.infrastructure.world.storage.IoCancellation()::check);
        }
    }

    static Compilation compile(CapturedMapGeometry geometry, NavigationCompileWindow window,
            NavigationSamplingAnchors anchors, NavigationMovementProfile profile, Runnable checkpoint) {
        var output = new LegacyOutput();
        var stats = compileWindow(geometry, window, anchors, profile, checkpoint, output);
        var map = geometry.definition();
        var graph = new NavigationGraph(map.artifactRevision(), profile.id(), output.nodes,
            output.adjacency, List.copyOf(output.portals.keySet()), checkpoint);
        if (window == null) {
            var targets = net.methanium.veiled.map.spatial.SpatialDestinations.required(map);
            NavigationGraphValidator.validateDestinations(graph, targets, checkpoint);
            var performance = net.methanium.veiled.debug.performance.PerformanceRegistry.shared;
            performance.add(net.methanium.veiled.debug.performance.PerformanceCounter.NAVIGATION_CANDIDATE_COLUMNS, stats.candidateColumns());
            performance.add(net.methanium.veiled.debug.performance.PerformanceCounter.NAVIGATION_VALID_LANDINGS, stats.validNodes());
            performance.add(net.methanium.veiled.debug.performance.PerformanceCounter.NAVIGATION_GRAPH_NODES, stats.validNodes());
            performance.add(net.methanium.veiled.debug.performance.PerformanceCounter.NAVIGATION_GRAPH_EDGES, stats.acceptedEdges());
        }
        return new Compilation(graph, stats);
    }

    interface WindowOutput {
        void nodes(List<NavigationNode> nodes);

        default Iterable<NavigationNode> sourceOrder(List<NavigationNode> nodes) { return nodes; }

        default boolean includesArc(NavigationNode from, NavigationNode to) { return true; }

        default boolean certifyLinearMotion() { return false; }

        void arc(NavigationNode from, NavigationNode to, TraversalType traversal, double cost,
            List<Vec3> passage, List<BlockPos> doors, LinearMotion motion);
    }

    static NavigationCompilationStats compileWindow(CapturedMapGeometry geometry, NavigationCompileWindow window,
            NavigationSamplingAnchors anchors, NavigationMovementProfile profile, Runnable checkpoint, WindowOutput output) {
        var traversal = startWindow(geometry, window, anchors, profile, checkpoint, output);
        while (!traversal.advance(Integer.MAX_VALUE)) {
            checkpoint.run();
        }
        return traversal.stats();
    }

    static WindowTraversal startWindow(CapturedMapGeometry geometry, NavigationCompileWindow window,
            NavigationSamplingAnchors anchors, NavigationMovementProfile profile, Runnable checkpoint, WindowOutput output) {
        int nodeLimit = output instanceof LegacyOutput ? NavigationGraphValidator.MAX_NODES : Integer.MAX_VALUE;
        var sectionKeys = window == null ? geometry.sections().keySet().stream().sorted().toList() : window.sections(geometry);
        var world = new NavigationCollisionSnapshot(geometry);
        var evaluator = new WalkabilityEvaluator(world, WalkabilityEvaluator.STANDARD_BODY_WIDTH,
            WalkabilityEvaluator.STANDARD_BODY_HEIGHT);
        var map = geometry.definition();
        var nodes = new ArrayList<NavigationNode>();
        var columns = new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<List<NavigationNode>>();
        var special = new HashMap<Anchor, List<NavigationNode>>();
        var boundary = NavigationBoundaryClearance.compile(map.playArea(), map.boundaryContract());
        var surfaces = NavigationSurfaceScanner.scan(geometry, world, boundary, sectionKeys, checkpoint);
        long candidateLandings = 0;
        int columnsVisited = 0;
        for (long key : surfaces.keys()) {
            if ((columnsVisited++ & 255) == 0) checkpoint.run();
            var landings = new ArrayList<NavigationNode>();
            for (double y : surfaces.heights(key)) {
                candidateLandings++;
                var point = new Vec3(NavigationSampling.x(key), y, NavigationSampling.z(key));
                if (window != null && !window.contains(point) || !evaluator.standing(point)) continue;
                if (nodes.size() == nodeLimit) throw limitFailure("node_limit", nodeLimit);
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
                if (nodes.size() >= nodeLimit) throw limitFailure("node_limit", nodeLimit);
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
                    if (nodes.size() >= nodeLimit) throw limitFailure("node_limit", nodeLimit);
                    var node = new NavigationNode(nodes.size(), point, NavigationNodeKind.LADDER);
                    nodes.add(node);
                    ladderColumns.computeIfAbsent(NavigationSampling.columnKey(point.x, point.z), ignored -> new ArrayList<>()).add(node);
                }
            });
        }
        output.nodes(nodes);
        return new WindowTraversal(output, output.sourceOrder(nodes).iterator(), checkpoint,
            from -> candidates(from, columns, special, ladderColumns, anchors, profile, checkpoint).iterator(), evaluator, world, boundary,
            profile, sectionKeys.size(), surfaces.size(), candidateLandings, nodes.size());
    }

    private static Set<NavigationNode> candidates(NavigationNode from,
            Long2ObjectMap<List<NavigationNode>> columns, Map<Anchor, List<NavigationNode>> special,
            Long2ObjectMap<List<NavigationNode>> ladderColumns, NavigationSamplingAnchors anchors,
            NavigationMovementProfile profile, Runnable checkpoint) {
        var candidates = new LinkedHashSet<NavigationNode>();
        var point = from.position();
        boolean lattice = point.x * 2 == Math.rint(point.x * 2) && point.z * 2 == Math.rint(point.z * 2);
        for (int[] direction : DIRECTIONS) for (int distance = 1; distance <= WALK_COLUMNS; distance++) {
            double x = point.x + direction[0] * distance * SAMPLE_SPACING, z = point.z + direction[1] * distance * SAMPLE_SPACING;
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
        if (!special.isEmpty()) anchors.visitNearby(point, WALK_REACH,
            anchor -> candidates.addAll(special.getOrDefault(anchor, List.of())));
        if (profile == V6 && from.kind() != NavigationNodeKind.LADDER) {
            boolean boundary = false;
            for (int[] direction : JUMP_DIRECTIONS) {
                double dx = direction[0] * SAMPLE_SPACING, dz = direction[1] * SAMPLE_SPACING;
                if (walkingSupport(columns, point.x + dx, point.z + dz, point.y)) continue;
                boundary = true;
                checkpoint.run();
                double stride = Math.hypot(dx, dz);
                for (int step = (int) (WALK_REACH / stride) + 1; step * stride <= JUMP_REACH; step++) {
                    var landings = columns.getOrDefault(
                        NavigationSampling.columnKey(point.x + dx * step, point.z + dz * step), List.of());
                    for (var landing : landings) {
                        if (sparseJump(point, landing.position())) candidates.add(landing);
                    }
                }
            }
            if (boundary && !special.isEmpty()) {
                anchors.visitNearby(point, JUMP_REACH, anchor -> {
                    if (anchor.lattice()) return;
                    double dx = anchor.x() - point.x, dz = anchor.z() - point.z;
                    double distance = Math.hypot(dx, dz);
                    if (distance <= WALK_REACH || walkingSupport(columns,
                            point.x + dx * SAMPLE_SPACING / distance, point.z + dz * SAMPLE_SPACING / distance, point.y)) return;
                    checkpoint.run();
                    for (var landing : special.getOrDefault(anchor, List.of())) {
                        if (sparseJump(point, landing.position())) candidates.add(landing);
                    }
                });
            }
        }
        return candidates;
    }

    private static boolean walkingSupport(Long2ObjectMap<List<NavigationNode>> columns, double x, double z, double height) {
        for (var node : columns.getOrDefault(NavigationSampling.columnKey(x, z), List.of())) {
            if (Math.abs(node.position().y - height) <= WALK_LANDING_WINDOW) return true;
        }
        return false;
    }

    private static boolean sparseJump(Vec3 from, Vec3 to) {
        double horizontal = Math.hypot(to.x - from.x, to.z - from.z);
        return horizontal > WALK_REACH && canLaunchJump(horizontal, to.y - from.y);
    }

    static final class WindowTraversal {
        private final WindowOutput output;
        private final Iterator<NavigationNode> sources;
        private final Runnable checkpoint;
        private final Function<NavigationNode, Iterator<NavigationNode>> candidates;
        private final WalkabilityEvaluator evaluator;
        private final NavigationCollisionSnapshot world;
        private final CompiledMovementPlan boundary;
        private final NavigationMovementProfile profile;
        private final int sections, columns, nodes;
        private final long landings;
        private NavigationNode from;
        private Iterator<NavigationNode> targets = Collections.emptyIterator();
        private long edgeCount, candidateEdges;

        WindowTraversal(WindowOutput output, Iterator<NavigationNode> sources, Runnable checkpoint,
                Function<NavigationNode, Iterator<NavigationNode>> candidates,
                WalkabilityEvaluator evaluator, NavigationCollisionSnapshot world,
                CompiledMovementPlan boundary, NavigationMovementProfile profile,
                int sections, int columns, long landings, int nodes) {
            this.output = output;
            this.sources = sources;
            this.checkpoint = checkpoint;
            this.candidates = candidates;
            this.evaluator = evaluator;
            this.world = world;
            this.boundary = boundary;
            this.profile = profile;
            this.sections = sections;
            this.columns = columns;
            this.landings = landings;
            this.nodes = nodes;
        }

        boolean advance(int allowance) {
            while (allowance-- > 0) {
                if (targets.hasNext()) {
                    evaluate(targets.next());
                } else {
                    if (!sources.hasNext()) return true;

                    from = sources.next();
                    if ((from.id() & 255) == 0) checkpoint.run();
                    targets = candidates.apply(from);
                }
            }
            return false;
        }

        private void evaluate(NavigationNode to) {
            var point = from.position();
            if (to.id() == from.id() || !output.includesArc(from, to)) return;
            boolean climb = from.kind() == NavigationNodeKind.LADDER || to.kind() == NavigationNodeKind.LADDER;
            if (climb && (Math.abs(point.y - to.position().y) > CLIMB_HEIGHT_LIMIT
                    || Math.hypot(point.x - to.position().x, point.z - to.position().z) > CLIMB_REACH)) return;
            candidateEdges++;
            var verifiedEnds = !climb && output.certifyLinearMotion() ? new ArrayList<Vec3>() : null;
            var walk = climb ? Optional.<List<Vec3>>empty() : evaluator.walk(point, to.position(), verifiedEnds);
            var traversal = climb ? TraversalType.CLIMB : walk.isPresent() ? TraversalType.WALK : TraversalType.JUMP;
            var passage = climb ? evaluator.climb(point, to.position()) : walk.or(() -> evaluator.jump(point, to.position()));
            if (passage.isEmpty() || !NavigationBoundaryClearance.allows(boundary, point, passage.get())) return;
            if (point.equals(to.position()) && !climb) return;
            double cost = traversal.passageCost(point, passage.get());
            List<Vec3> ends = climb && output.certifyLinearMotion() ? passage.get() : verifiedEnds;
            var motion = traversal != TraversalType.JUMP && ends != null && !ends.isEmpty()
                    && ends.size() <= LinearMotion.MAX_ENDS ? new LinearMotion(profile, ends) : null;
            output.arc(from, to, traversal, cost, passage.get(), world.doors(point, passage.get()), motion);
            edgeCount++;
        }

        NavigationCompilationStats stats() {
            return new NavigationCompilationStats(sections, sections * 4096L,
                columns, landings, nodes, candidateEdges, edgeCount, candidateEdges - edgeCount, world.cacheEntries());
        }
    }

    private static final class LegacyOutput implements WindowOutput {
        private List<NavigationNode> nodes;
        private final List<List<NavigationEdge>> adjacency = new ArrayList<>();
        private final Map<BlockPos, Integer> portals = new LinkedHashMap<>();
        private int edges;

        @Override public void nodes(List<NavigationNode> nodes) {
            this.nodes = nodes;
            for (int index = 0; index < nodes.size(); index++) adjacency.add(new ArrayList<>());
        }

        @Override public void arc(NavigationNode from, NavigationNode to, TraversalType traversal, double cost,
                List<Vec3> passage, List<BlockPos> doors, LinearMotion motion) {
            var outgoing = adjacency.get(from.id());
            if (outgoing.size() == 256) throw limitFailure("edge_limit", 256);
            if (edges++ == NavigationGraphValidator.MAX_EDGES) throw limitFailure("edge_limit", NavigationGraphValidator.MAX_EDGES);
            var required = doors.stream().map(pos -> portals.computeIfAbsent(pos, ignored -> portals.size())).toList();
            outgoing.add(new NavigationEdge(from.id(), to.id(), traversal, cost, passage, required));
        }
    }

    private static net.methanium.veiled.map.validation.MapCompilationException limitFailure(String code, int limit) {
        return new net.methanium.veiled.map.validation.MapCompilationException(
            new net.methanium.veiled.map.validation.ValidationIssue(
                net.methanium.veiled.map.validation.IssueSeverity.ERROR, "map.navigation." + code,
                "navigation", List.of(Integer.toString(limit))));
    }
}
