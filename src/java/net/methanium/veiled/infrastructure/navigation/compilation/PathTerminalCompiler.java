package net.methanium.veiled.infrastructure.navigation.compilation;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import net.methanium.veiled.infrastructure.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork.Point;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork.Terminal;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathPiece;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.minecraft.world.phys.Vec3;

final class PathTerminalCompiler {
    private static final double MAX_COST = 24;
    private static final int MAX_GOAL_PAGE_PROBES = 512;
    private static final int MAX_RELAXATIONS = 65_536;
    private static final int MAX_PIECES = 256;

    private record Pending(NavigationNodeRef ref, double cost) {}
    private record Label(double cost, NavigationNodeRef next, CompiledPathPiece piece) {}

    private final CompilationNavigationPages pages;
    private final Runnable checkpoint;

    PathTerminalCompiler(CompilationNavigationPages pages, Runnable checkpoint) {
        this.pages = pages;
        this.checkpoint = checkpoint;
    }

    boolean compile(DestinationKey key, PositionRegion target, Iterable<Point> points, PathNetworkCompiler.Output output) throws IOException {
        boolean covered = false;
        var candidates = new LinkedHashMap<NavigationNodeRef, List<Point>>();
        for (var point : points) {
            checkpoint.run();
            var position = point.position();
            if (contains(target, position)) {
                output.terminal(new Terminal(point.id(), key, target, position, List.of()));
                covered = true;
            } else if (couldReach(target, position)) {
                candidates.computeIfAbsent(point.binding(), ignored -> new ArrayList<>()).add(point);
            }
        }
        if (candidates.isEmpty()) return covered;

        var labels = new HashMap<NavigationNodeRef, Label>();
        var pending = new PriorityQueue<>(Comparator.comparingDouble(Pending::cost)
            .thenComparing(state -> state.ref().page()).thenComparingInt(state -> state.ref().localId()));
        seed(target, candidates, labels, pending);
        int work = 0;
        while (!pending.isEmpty() && !candidates.isEmpty() && work < MAX_RELAXATIONS) {
            checkpoint.run();
            var current = pending.remove();
            if (current.cost() != labels.get(current.ref()).cost()) continue;

            var arrived = candidates.remove(current.ref());
            if (arrived != null) {
                var pieces = reconstruct(current.ref(), labels);
                if (pieces.size() <= MAX_PIECES) {
                    for (var point : arrived) output.terminal(new Terminal(point.id(), key, target, point.position(), pieces));
                    covered = true;
                }
            }
            if (candidates.isEmpty()) break;
            for (var predecessor : pages.node(current.ref()).incoming()) {
                if (++work > MAX_RELAXATIONS) break;
                relax(predecessor, current, labels, pending);
            }
        }
        return covered;
    }

    private void relax(NavigationNodeRef predecessor, Pending current, Map<NavigationNodeRef, Label> labels,
            PriorityQueue<Pending> pending) throws IOException {
        var node = pages.node(predecessor);
        for (var arc : node.outgoing()) {
            if (!arc.target().equals(current.ref())) continue;
            double cost = current.cost() + arc.cost();
            var previous = labels.get(predecessor);
            if (cost > MAX_COST || previous != null && previous.cost() <= cost) continue;
            var piece = new CompiledPathPiece(node.geometry().position(), arc.traversal(), arc.cost(), arc.passage(), arc.portals());
            labels.put(predecessor, new Label(cost, current.ref(), piece));
            pending.add(new Pending(predecessor, cost));
        }
    }

    private void seed(PositionRegion target, Map<NavigationNodeRef, List<Point>> candidates, Map<NavigationNodeRef, Label> labels,
            PriorityQueue<Pending> pending) throws IOException {
        var limits = seedLimits(target, candidates);
        int probes = 0;
        for (int x = limits.min().x(); x <= limits.max().x(); x++) {
            for (int z = limits.min().z(); z <= limits.max().z(); z++) {
                for (int y = limits.min().y(); y <= limits.max().y(); y++) {
                    if (probes++ >= MAX_GOAL_PAGE_PROBES || labels.size() >= MAX_RELAXATIONS) return;
                    checkpoint.run();
                    var id = NavigationPageId.at(x, y, z);
                    var page = pages.page(id);
                    if (page == null) continue;
                    for (var node : page.nodes()) {
                        if (!contains(target, node.geometry().position())) continue;
                        if (labels.size() == MAX_RELAXATIONS) return;
                        var ref = new NavigationNodeRef(id, node.geometry().id());
                        labels.put(ref, new Label(0, null, null));
                        pending.add(new Pending(ref, 0));
                    }
                }
            }
        }
    }

    private record Limits(NavigationPageId min, NavigationPageId max) {}

    private static Limits seedLimits(PositionRegion target, Map<NavigationNodeRef, List<Point>> candidates) {
        double minX = Double.POSITIVE_INFINITY, minY = minX, minZ = minX;
        double maxX = Double.NEGATIVE_INFINITY, maxY = maxX, maxZ = maxX;
        for (var group : candidates.values()) {
            var position = group.getFirst().position();
            minX = Math.min(minX, position.x - MAX_COST);
            minY = Math.min(minY, position.y - MAX_COST);
            minZ = Math.min(minZ, position.z - MAX_COST);
            maxX = Math.max(maxX, position.x + MAX_COST);
            maxY = Math.max(maxY, position.y + MAX_COST);
            maxZ = Math.max(maxZ, position.z + MAX_COST);
        }
        double radius = target.radius();
        double vertical = target.target().verticalTolerance();
        return new Limits(
            pageAt(Math.max(minX, target.x() - radius), Math.max(minY, target.y() - vertical), Math.max(minZ, target.z() - radius)),
            pageAt(Math.min(maxX, target.x() + radius), Math.min(maxY, target.y() + vertical), Math.min(maxZ, target.z() + radius)));
    }

    private static NavigationPageId pageAt(double x, double y, double z) {
        return NavigationPageId.containing(new Vec3(Math.clamp(x, -30_000_000, 30_000_000),
            Math.clamp(y, -4096, 4096), Math.clamp(z, -30_000_000, 30_000_000)));
    }

    private static List<CompiledPathPiece> reconstruct(NavigationNodeRef candidate, Map<NavigationNodeRef, Label> labels) {
        var pieces = new ArrayList<CompiledPathPiece>();
        var label = labels.get(candidate);
        while (label.next() != null && pieces.size() <= MAX_PIECES) {
            pieces.add(label.piece());
            label = labels.get(label.next());
        }
        return pieces;
    }

    private static boolean couldReach(PositionRegion target, Vec3 point) {
        double horizontal = Math.max(0, Math.hypot(point.x - target.x(), point.z - target.z()) - target.radius());
        double vertical = Math.max(0, Math.abs(point.y - target.y()) - target.target().verticalTolerance());
        return Math.hypot(horizontal, vertical) <= MAX_COST;
    }

    private static boolean contains(PositionRegion target, Vec3 point) {
        return target.target().contains(point.x, point.y, point.z);
    }
}
