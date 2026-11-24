package net.methanium.veiled.infrastructure.navigation.compilation;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import net.methanium.veiled.infrastructure.navigation.compilation.PhysicalRouteSearchState.Label;
import net.methanium.veiled.infrastructure.navigation.compilation.PhysicalRouteSearchState.Pending;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGoalCursor;
import net.methanium.veiled.infrastructure.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork.Point;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.minecraft.world.phys.Vec3;

import static net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationInput.MAX_FINAL_APPROACH_COST;

final class PathTerminalCompiler {

    private final CompilationNavigationPages pages;
    private final Path scratch;
    private final Runnable checkpoint;

    PathTerminalCompiler(CompilationNavigationPages pages, Path scratch, Runnable checkpoint) {
        this.pages = pages;
        this.scratch = scratch;
        this.checkpoint = checkpoint;
    }

    List<Point> compile(DestinationKey key, PositionRegion target, Iterable<Point> points, boolean explicit,
            PathNetworkCompiler.Output output) throws IOException {
        var candidates = new LinkedHashMap<NavigationNodeRef, List<Point>>();
        var arrived = new ArrayList<Point>();
        Point winner = null;
        for (var point : points) {
            checkpoint.run();
            if (contains(target, point.position())) {
                if (explicit) arrived.add(point);
                else winner = first(winner, point);
            } else if (couldReach(target, point.position())) {
                candidates.computeIfAbsent(point.binding(), ignored -> new ArrayList<>()).add(point);
            }
        }
        if (winner != null) {
            output.routedTerminal(winner, key, target, sink -> {});
            return List.of(winner);
        }
        for (var point : arrived) output.routedTerminal(point, key, target, sink -> {});
        if (candidates.isEmpty()) return List.copyOf(arrived);

        try (var state = PhysicalRouteSearchState.open(pages, scratch)) {
            seed(target, candidates.values().stream().map(List::getFirst).toList(), state);
            var remaining = new HashSet<>(candidates.keySet());
            double best = Double.POSITIVE_INFINITY;
            Pending current;
            while ((current = state.poll()) != null && current.cost() <= best) {
                checkpoint.run();
                if (current.cost() != state.label(current.ref()).cost()) continue;
                var reached = candidates.get(current.ref());
                if (reached != null) {
                    remaining.remove(current.ref());
                    if (explicit) {
                        if (remaining.isEmpty()) break;
                    } else {
                        for (var point : reached) {
                            winner = current.cost() < best ? point : first(winner, point);
                            best = current.cost();
                        }
                    }
                }
                if (current.cost() < best) {
                    var settled = current;
                    pages.visitIncoming(settled.ref(), predecessor -> {
                        checkpoint.run();
                        relax(predecessor, settled, state);
                    });
                }
            }
            if (winner != null) {
                var binding = winner.binding();
                output.routedTerminal(winner, key, target, sink -> replay(binding, state, sink));
                return List.of(winner);
            }
            for (var candidate : candidates.entrySet()) {
                if (remaining.contains(candidate.getKey())) continue;
                for (var point : candidate.getValue()) {
                    output.routedTerminal(point, key, target, sink -> replay(candidate.getKey(), state, sink));
                    arrived.add(point);
                }
            }
            return List.copyOf(arrived);
        }
    }

    private static Point first(Point a, Point b) {
        return a == null || b.id().compareTo(a.id()) < 0 ? b : a;
    }

    private void replay(NavigationNodeRef cursor, PhysicalRouteSearchState state, PathNetworkCompiler.RouteSink sink)
            throws IOException {
        while (true) {
            checkpoint.run();
            var label = state.label(cursor);
            if (label == null) throw new IOException("Missing physical terminal successor");
            if (label.adjacent() == null) return;
            pages.emit(cursor, label.ordinal(), sink);
            cursor = label.adjacent();
        }
    }

    private void relax(NavigationNodeRef predecessor, Pending current, PhysicalRouteSearchState state) throws IOException {
        pages.visitOutgoing(predecessor, (ordinal, arc) -> {
            checkpoint.run();
            if (!arc.target().equals(current.ref())) return;
            double cost = current.cost() + arc.cost();
            if (cost > MAX_FINAL_APPROACH_COST) return;

            var previous = state.label(predecessor);
            if (previous != null && previous.cost() <= cost) return;
            state.set(predecessor, new Label(cost, current.ref(), ordinal));
            state.offer(new Pending(predecessor, cost, cost));
        });
    }

    private void seed(PositionRegion target, Iterable<Point> candidates, PhysicalRouteSearchState state)
            throws IOException {
        var limits = seedLimits(target, candidates);
        var cursor = new NavigationGoalCursor(limits.min(), limits.max());
        while (cursor.page() != null) {
            checkpoint.run();
            var id = pages.atOrAfter(cursor.page());
            if (!cursor.page().equals(id)) {
                cursor.skipTo(id);
                continue;
            }
            pages.visitNodes(id, (ref, node) -> {
                if (!contains(target, node.position())) return true;
                state.set(ref, new Label(0, null, 0));
                state.offer(new Pending(ref, 0, 0));
                return true;
            });
            cursor.advance();
        }
    }

    private record Limits(NavigationPageId min, NavigationPageId max) {}

    private static Limits seedLimits(PositionRegion target, Iterable<Point> candidates) {
        double minX = Double.POSITIVE_INFINITY, minY = minX, minZ = minX;
        double maxX = Double.NEGATIVE_INFINITY, maxY = maxX, maxZ = maxX;
        for (var candidate : candidates) {
            var position = candidate.position();
            minX = Math.min(minX, position.x - MAX_FINAL_APPROACH_COST);
            minY = Math.min(minY, position.y - MAX_FINAL_APPROACH_COST);
            minZ = Math.min(minZ, position.z - MAX_FINAL_APPROACH_COST);
            maxX = Math.max(maxX, position.x + MAX_FINAL_APPROACH_COST);
            maxY = Math.max(maxY, position.y + MAX_FINAL_APPROACH_COST);
            maxZ = Math.max(maxZ, position.z + MAX_FINAL_APPROACH_COST);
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

    private static boolean couldReach(PositionRegion target, Vec3 point) {
        double horizontal = Math.max(0, Math.hypot(point.x - target.x(), point.z - target.z()) - target.radius());
        double vertical = Math.max(0, Math.abs(point.y - target.y()) - target.target().verticalTolerance());
        return Math.hypot(horizontal, vertical) <= MAX_FINAL_APPROACH_COST;
    }

    private static boolean contains(PositionRegion target, Vec3 point) {
        return target.target().contains(point.x, point.y, point.z);
    }
}
