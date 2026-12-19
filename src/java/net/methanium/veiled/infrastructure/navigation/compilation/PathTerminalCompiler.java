package net.methanium.veiled.infrastructure.navigation.compilation;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import net.methanium.veiled.infrastructure.navigation.compilation.PathNetworkCompiler.RouteInput;
import net.methanium.veiled.infrastructure.navigation.compilation.PhysicalRouteSearchState.Label;
import net.methanium.veiled.infrastructure.navigation.compilation.PhysicalRouteSearchState.Pending;
import net.methanium.veiled.infrastructure.navigation.compilation.PhysicalRouteSearchState.Relaxation;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeKind;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGoalCursor;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeRef;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.PhysicalArcRef;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork.Point;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.minecraft.world.phys.Vec3;

import static net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationInput.MAX_FINAL_APPROACH_COST;

final class PathTerminalCompiler {

    private final RouteInput routes;
    private final boolean allAutomaticApproaches;

    PathTerminalCompiler(RouteInput routes, boolean allAutomaticApproaches) {
        this.routes = routes;
        this.allAutomaticApproaches = allAutomaticApproaches;
    }

    List<Point> compile(DestinationKey key, PositionRegion target, Iterable<Point> points, boolean explicit,
            PathNetworkCompiler.Output output) throws IOException {
        var candidates = new LinkedHashMap<NavigationNodeRef, List<Point>>();
        var arrived = new ArrayList<Point>();
        boolean retainAll = explicit || allAutomaticApproaches;
        Point winner = null;
        for (var point : points) {
            routes.checkpoint().run();
            if (contains(target, point.position())) {
                if (retainAll) arrived.add(point);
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

        try (var state = PhysicalRouteSearchState.open(routes.pages(), routes.scratch())) {
            seed(target, candidates.values().stream().map(List::getFirst).toList(), state);
            var remaining = new HashSet<>(candidates.keySet());
            double best = Double.POSITIVE_INFINITY;
            Pending current;
            while ((current = state.pollCurrent(best, routes.checkpoint())) != null) {
                var reached = candidates.get(current.ref());
                if (reached != null) {
                    remaining.remove(current.ref());
                    if (retainAll) {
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
                    routes.pages().visitIncoming(settled.ref(), predecessor -> {
                        routes.checkpoint().run();
                        relax(predecessor, settled, state);
                    });
                }
            }
            if (winner != null) {
                var binding = winner.binding();
                output.routedTerminal(winner, key, target, routes.steps(sink -> replay(binding, state, sink)));
                return List.of(winner);
            }
            for (var candidate : candidates.entrySet()) {
                if (remaining.contains(candidate.getKey())) continue;
                for (var point : candidate.getValue()) {
                    output.routedTerminal(point, key, target, routes.steps(sink -> replay(candidate.getKey(), state, sink)));
                    arrived.add(point);
                }
            }
            return List.copyOf(arrived);
        }
    }

    @FunctionalInterface
    interface Points {
        void visit(PointRow visitor, NavigationCompileSteps.Step done) throws IOException;
    }

    @FunctionalInterface
    interface PointRow {
        void accept(Point point, NavigationCompileSteps.Step next) throws IOException;
    }

    void compileBounded(DestinationKey key, PositionRegion target, Points points, boolean explicit,
            PathNetworkCompiler.Output output, NavigationCompileSteps.Result<Point> reached,
            NavigationCompileSteps.Result<Point> unreachable, NavigationCompileSteps<?> work,
            NavigationCompileSteps.Step done) throws IOException {
        new TerminalSearch(key, target, points, explicit, output, reached, unreachable, work, done).start();
    }

    private final class TerminalSearch {
        private final DestinationKey key;
        private final PositionRegion target;
        private final Points points;
        private final boolean explicit;
        private final boolean retainAll;
        private final PathNetworkCompiler.Output output;
        private final NavigationCompileSteps.Result<Point> reached, unreachable;
        private final NavigationCompileSteps<?> work;
        private final NavigationCompileSteps.Step done;
        private final SeedBounds limits = new SeedBounds();
        private final BestPoint winner = new BestPoint();
        private PhysicalRouteSearchState state;
        private NavigationGoalCursor goal;
        private long nodeShard;
        private Pending current;
        private long incomingOrdinal, outgoingOrdinal;
        private CompilationNavigationPages.Adjacency<NavigationNodeRef> incoming;
        private int predecessorIndex;
        private NavigationNodeRef predecessor;

        TerminalSearch(DestinationKey key, PositionRegion target, Points points, boolean explicit,
                PathNetworkCompiler.Output output, NavigationCompileSteps.Result<Point> reached,
                NavigationCompileSteps.Result<Point> unreachable, NavigationCompileSteps<?> work,
                NavigationCompileSteps.Step done) {
            this.key = key;
            this.target = target;
            this.points = points;
            this.explicit = explicit;
            retainAll = explicit || allAutomaticApproaches;
            this.output = output;
            this.reached = reached;
            this.unreachable = unreachable;
            this.work = work;
            this.done = done;
        }

        void start() throws IOException {
            points.visit((point, next) -> {
                if (contains(target, point.position())) {
                    if (retainAll) {
                        output.routedTerminal(point, key, target, sink -> {});
                        reached.accept(point);
                    } else {
                        winner.consider(point, 0);
                    }
                } else if (couldReach(target, point.position())) {
                    limits.include(point.position());
                }
                next.run();
            }, this::begin);
        }

        private void begin() throws IOException {
            if (winner.point != null) {
                output.routedTerminal(winner.point, key, target, sink -> {});
                reached.accept(winner.point);
                done.run();
                return;
            }

            state = work.own(PhysicalRouteSearchState.open(routes.pages(), routes.scratch()));
            if (limits.present()) {
                var bounds = limits.finish(target);
                goal = new NavigationGoalCursor(bounds.min(), bounds.max());
                work.io(this::seed);
            } else collectReached();
        }

        private void seed() throws IOException {
            var coordinate = goal.page();
            if (coordinate == null) {
                poll();
                return;
            }
            if (nodeShard == 0) {
                var id = routes.pages().atOrAfter(coordinate);
                if (!coordinate.equals(id)) {
                    goal.skipTo(id);
                    work.io(this::seed);
                    return;
                }
            }

            var page = routes.pages().nodes(coordinate, nodeShard);
            if (page == null) {
                goal.advance();
                nodeShard = 0;
            } else {
                for (var entry : page.entries()) {
                    routes.checkpoint().run();
                    var node = entry.geometry();
                    if (node.kind() != NavigationNodeKind.GROUND || !contains(target, node.position())) continue;
                    var ref = new NavigationNodeRef(coordinate, nodeShard, node.id());
                    state.set(ref, new Label(0, null, 0));
                    state.offer(new Pending(ref, 0, 0));
                }
                nodeShard++;
            }
            work.io(this::seed);
        }

        private void poll() {
            state.next(work, routes.checkpoint(), settled -> {
                current = settled;
                incomingOrdinal = 0;
                readIncoming();
            }, this::collectReached);
        }

        private void readIncoming() throws IOException {
            incoming = routes.pages().incoming(current.ref(), incomingOrdinal);
            incomingOrdinal = incoming.next();
            predecessorIndex = 0;
            nextPredecessor();
        }

        private void nextPredecessor() {
            if (predecessorIndex == incoming.entries().size()) {
                if (incoming.exhausted()) poll();
                else work.io(this::readIncoming);
            } else {
                predecessor = incoming.entries().get(predecessorIndex++);
                outgoingOrdinal = 0;
                work.io(this::readOutgoing);
            }
        }

        private void readOutgoing() throws IOException {
            var page = routes.pages().outgoing(predecessor, outgoingOrdinal);
            if (page.entries().isEmpty()) {
                nextPredecessor();
                return;
            }
            state.relaxPage(work, current, outgoingOrdinal, page.entries(), routes.checkpoint(), (arc, cost, ordinal) -> {
                if (!arc.target().equals(current.ref()) || cost > MAX_FINAL_APPROACH_COST) return null;
                return new Relaxation(new Pending(predecessor, cost, cost), new Label(cost, current.ref(), ordinal));
            }, () -> {
                outgoingOrdinal = page.next();
                if (page.exhausted()) nextPredecessor();
                else work.io(this::readOutgoing);
            });
        }

        private void collectReached() throws IOException {
            points.visit((point, next) -> {
                if (!contains(target, point.position())) {
                    var label = couldReach(target, point.position()) ? state.label(point.binding()) : null;
                    if (label == null) {
                        if (explicit) unreachable.accept(point);
                    } else if (retainAll) {
                        emit(point, next);
                        return;
                    } else {
                        winner.consider(point, label.cost());
                    }
                }
                next.run();
            }, () -> {
                if (winner.point == null) finish();
                else emit(winner.point, this::finish);
            });
        }

        private void emit(Point point, NavigationCompileSteps.Step next) throws IOException {
            NavigationCompileSteps.Step recorded = () -> {
                reached.accept(point);
                next.run();
            };
            if (output instanceof PathNetworkCompiler.WitnessOutput witnesses) {
                witnesses.beginTerminal(point, key, target);
                work.io(() -> emitBatch(point.binding(), witnesses, recorded));
            } else {
                output.routedTerminal(point, key, target, routes.steps(sink -> replay(point.binding(), state, sink)));
                recorded.run();
            }
        }

        private void emitBatch(NavigationNodeRef start, PathNetworkCompiler.WitnessOutput witnesses,
                NavigationCompileSteps.Step next) throws IOException {
            var cursor = start;
            for (int index = 0; index < PhysicalRouteSearchState.BATCH; index++) {
                var label = state.label(cursor);
                if (label == null) throw new IOException("Missing physical terminal successor");
                if (label.adjacent() == null) {
                    witnesses.endRoute();
                    next.run();
                    return;
                }
                witnesses.accept(new PhysicalArcRef(cursor, label.ordinal()));
                cursor = label.adjacent();
            }
            var resume = cursor;
            work.io(() -> emitBatch(resume, witnesses, next));
        }

        private void finish() throws IOException {
            work.close(state);
            done.run();
        }
    }

    private static final class BestPoint {
        private Point point;
        private double cost = Double.POSITIVE_INFINITY;

        void consider(Point candidate, double candidateCost) {
            if (candidateCost < cost) {
                point = candidate;
                cost = candidateCost;
            } else if (candidateCost == cost) {
                point = first(point, candidate);
            }
        }
    }

    private static Point first(Point a, Point b) {
        return a == null || b.id().compareTo(a.id()) < 0 ? b : a;
    }

    private void replay(NavigationNodeRef cursor, PhysicalRouteSearchState state, PathNetworkCompiler.WitnessSink sink)
            throws IOException {
        while (true) {
            routes.checkpoint().run();
            var label = state.label(cursor);
            if (label == null) throw new IOException("Missing physical terminal successor");
            if (label.adjacent() == null) return;
            sink.accept(new PhysicalArcRef(cursor, label.ordinal()));
            cursor = label.adjacent();
        }
    }

    private void relax(NavigationNodeRef predecessor, Pending current, PhysicalRouteSearchState state) throws IOException {
        routes.pages().visitOutgoing(predecessor, (ordinal, arc) -> {
            routes.checkpoint().run();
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
        var bounds = new SeedBounds();
        for (var candidate : candidates) bounds.include(candidate.position());
        seed(target, bounds.finish(target), state);
    }

    private void seed(PositionRegion target, Limits limits, PhysicalRouteSearchState state) throws IOException {
        var cursor = new NavigationGoalCursor(limits.min(), limits.max());
        while (cursor.page() != null) {
            routes.checkpoint().run();
            var id = routes.pages().atOrAfter(cursor.page());
            if (!cursor.page().equals(id)) {
                cursor.skipTo(id);
                continue;
            }
            routes.pages().visitNodes(id, (ref, node) -> {
                if (node.kind() != NavigationNodeKind.GROUND || !contains(target, node.position())) return true;
                state.set(ref, new Label(0, null, 0));
                state.offer(new Pending(ref, 0, 0));
                return true;
            });
            cursor.advance();
        }
    }

    private record Limits(NavigationPageId min, NavigationPageId max) {}

    private static final class SeedBounds {
        private double minX = Double.POSITIVE_INFINITY, minY = minX, minZ = minX;
        private double maxX = Double.NEGATIVE_INFINITY, maxY = maxX, maxZ = maxX;

        void include(Vec3 position) {
            minX = Math.min(minX, position.x - MAX_FINAL_APPROACH_COST);
            minY = Math.min(minY, position.y - MAX_FINAL_APPROACH_COST);
            minZ = Math.min(minZ, position.z - MAX_FINAL_APPROACH_COST);
            maxX = Math.max(maxX, position.x + MAX_FINAL_APPROACH_COST);
            maxY = Math.max(maxY, position.y + MAX_FINAL_APPROACH_COST);
            maxZ = Math.max(maxZ, position.z + MAX_FINAL_APPROACH_COST);
        }

        boolean present() {
            return minX != Double.POSITIVE_INFINITY;
        }

        Limits finish(PositionRegion target) {
            double radius = target.radius();
            double vertical = target.target().verticalTolerance();
            return new Limits(
                pageAt(Math.max(minX, target.x() - radius), Math.max(minY, target.y() - vertical), Math.max(minZ, target.z() - radius)),
                pageAt(Math.min(maxX, target.x() + radius), Math.min(maxY, target.y() + vertical), Math.min(maxZ, target.z() + radius)));
        }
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
