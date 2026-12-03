package net.methanium.veiled.infrastructure.navigation.search;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.function.ToDoubleFunction;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationBoundaryClearance;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationObstacles;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedValidator;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNode;
import net.methanium.veiled.infrastructure.navigation.graph.TraversalType;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGraphAccess;
import net.methanium.veiled.infrastructure.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPage;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageCache;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageLookup;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPagePending;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationPage.Key;
import net.methanium.veiled.map.model.position.PositionTarget;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

final class PagedForwardSearch {
    private static final int MAX_ADMISSIONS = 16_384;
    private static final int PAGE_BATCH_SIZE = 8;
    private static final int MAX_PARKED = 32;
    private static final int MAX_LOOKAHEAD_WORK = 64;

    private record Label(NavigationNodeRef ref, Vec3 point, double cost, double estimate, Label parent,
            NavigationNode source, NavigationPage.Arc arc) {}
    private record Expansion(Label label, ShardedNavigationPage.Node node, long ordinal) {}
    private record Parked(Expansion work, Key page) {}
    private record Passage(TraversalType traversal, List<Vec3> points) {
        long retainedUnits() { return 2L + points.size(); }
    }

    private static final Comparator<Expansion> PRIORITY = Comparator.comparingDouble((Expansion entry) -> entry.label().estimate())
        .thenComparing(Comparator.comparingDouble((Expansion entry) -> entry.label().cost()).reversed())
        .thenComparing(entry -> entry.label().ref());

    private final NavigationGraphAccess graph;
    private final PositionTarget target;
    private final ToDoubleFunction<Vec3> hierarchy;
    private final NavigationObstacles obstacles;
    private final CompiledMovementPlan boundary;
    private final Set<BlockPos> blocked;
    private final Vec3 origin;
    private final NavigationSeedValidator.Seed seed;
    private final HashMap<NavigationNodeRef, Label> labels = new HashMap<>();
    private final PriorityQueue<Expansion> frontier = new PriorityQueue<>(PRIORITY);
    private final ArrayList<Parked> parked = new ArrayList<>();
    private final ArrayDeque<Passage> path = new ArrayDeque<>();

    private Label goal, tracing;
    private long retained, pathUnits;
    private int admitted, pointOffset, lookaheadWork;
    private boolean traced;
    private RouteWindow preceding;
    private RouteWindowBuilder window;

    PagedForwardSearch(NavigationGraphAccess graph, PositionTarget target, Vec3 origin, NavigationNodeRef start,
            Vec3 startPoint, NavigationSeedValidator.Seed seed, NavigationObstacles obstacles,
            CompiledMovementPlan boundary, Set<BlockPos> blocked) {
        this.graph = graph;
        this.target = target;
        hierarchy = graph.remainingCost(target);
        this.origin = seed == null ? startPoint : origin;
        this.seed = seed;
        this.obstacles = obstacles;
        this.boundary = boundary;
        this.blocked = blocked;
        offer(new Label(start, startPoint, 0, estimate(startPoint), null, null, null));
    }

    // Null leaves an over-budget search to the spillable planner.
    PagedRouteResult advance(int budget, RouteWindow previous, NavigationDeadline deadline) throws IOException {
        resumeParked(deadline);
        var newlyParked = new HashSet<Key>();
        for (int work = 0; work < budget && deadline.canStartStep(); work++) {
            deadline.recordWork(1);
            if (traced) return advanceWindow(previous, budget - work, deadline);
            if (tracing != null) {
                trace();
                continue;
            }

            var next = frontier.peek();
            if (next != null && !current(next)) {
                frontier.remove();
                continue;
            }
            boolean ready = next != null && canImprove(next);
            if (!ready || parked.size() >= MAX_PARKED || lookaheadWork >= MAX_LOOKAHEAD_WORK) {
                var missing = requestedPages();
                if (!missing.isEmpty()) return new PagedRouteResult.Searching(new NavigationSearchResult.AwaitingPages(missing));
                if (ready) {
                    parked.clear();
                    lookaheadWork = 0;
                } else {
                    if (goal == null) return new PagedRouteResult.Searching(new NavigationSearchResult.Unreachable());
                    tracing = goal;
                    continue;
                }
            }

            frontier.remove();
            if (!parked.isEmpty()) lookaheadWork++;
            try {
                if (next.node() == null) startExpansion(next.label(), deadline.checkpoint());
                else if (!expand(next, deadline.checkpoint())) return null;
            } catch (NavigationPagePending pending) {
                parked.add(new Parked(next, pending.key()));
                if (newlyParked.add(pending.key()) && newlyParked.size() == PAGE_BATCH_SIZE && budget - work > 1)
                    return incomplete(requestedPages());
            }
        }
        return incomplete(requestedPages());
    }

    private boolean current(Expansion entry) { return labels.get(entry.label().ref()) == entry.label(); }

    private boolean canImprove(Expansion entry) { return goal == null || entry.label().estimate() < goal.cost(); }

    private void resumeParked(NavigationDeadline deadline) {
        for (var iterator = parked.iterator(); iterator.hasNext() && deadline.canStartStep();) {
            var entry = iterator.next();
            if (current(entry.work()) && canImprove(entry.work())) {
                var lookup = graph.acquire(entry.page(), deadline.checkpoint());
                if (lookup instanceof NavigationPageLookup.Missing) continue;
                NavigationPageCache.close(lookup);
                frontier.add(entry.work());
                lookaheadWork = 0;
            }
            iterator.remove();
        }
    }

    private void startExpansion(Label next, Runnable checkpoint) throws IOException {
        var loaded = graph.requireNode(next.ref(), checkpoint);
        if (!loaded.geometry().position().equals(next.point())) throw new IOException("Physical route endpoint mismatch");
        if (next.arc() != null) next.arc().validateEndpoints(next.source(), loaded.geometry());

        if (atTarget(next.point())) {
            goal = next;
        } else if (loaded.outgoing() != 0) {
            frontier.add(new Expansion(next, loaded, 0));
        }
    }

    private boolean expand(Expansion expansion, Runnable checkpoint) throws IOException {
        var expanding = expansion.label();
        var node = expansion.node();
        long ordinal = expansion.ordinal();
        var key = Key.adjacency(expanding.ref(), ShardedNavigationPage.Kind.OUTGOING, ordinal);
        try (var lease = graph.require(key, checkpoint)) {
            var edges = lease.outgoing(expanding.ref(), ordinal);
            if (edges.size() != Math.min(node.outgoing() - ordinal, ShardedNavigationPage.ADJACENCY_PER_PAGE))
                throw new IOException("Route references an incomplete navigation continuation");
            for (var arc : edges) {
                checkpoint.run();
                double cost = expanding.cost() + arc.cost();
                var old = labels.get(arc.target());
                if (old != null && old.cost() <= cost || !allowed(expanding.point(), arc)) continue;
                if (admitted == MAX_ADMISSIONS) return false;

                var point = arc.passage().getLast();
                offer(new Label(arc.target(), point, cost, cost + estimate(point), expanding, node.geometry(), arc));
            }
            ordinal += edges.size();
        }
        if (ordinal < node.outgoing()) frontier.add(new Expansion(expanding, node, ordinal));
        return true;
    }

    private boolean allowed(Vec3 from, NavigationPage.Arc arc) {
        for (var portal : arc.portals()) if (blocked.contains(portal)) return false;
        return obstacles.allows(from, arc.passage())
            && (boundary == null || NavigationBoundaryClearance.allows(boundary, from, arc.passage()));
    }

    private void offer(Label label) {
        labels.put(label.ref(), label);
        frontier.add(new Expansion(label, null, 0));
        admitted++;
        retained += 12L + (label.arc() == null ? 0 : label.arc().passage().size() + label.arc().portals().size());
    }

    private boolean atTarget(Vec3 point) {
        return target.contains(point.x, point.y, point.z)
            && (boundary == null || boundary.contains(NavigationBoundaryClearance.body(point.x, point.z)));
    }

    private double estimate(Vec3 point) {
        // Historical edge validation tolerates 1e-9 of rounding per arc.
        double lowerBound = Math.max(target.distanceTo(point.x, point.y, point.z), hierarchy.applyAsDouble(point));
        return Math.max(0, lowerBound - MAX_ADMISSIONS * 1e-9);
    }

    private void trace() {
        if (tracing.parent() != null) {
            var arc = tracing.arc();
            prepend(new Passage(arc.traversal(), arc.passage()));
            tracing = tracing.parent();
            return;
        }
        if (seed != null && !seed.passage().isEmpty()) prepend(new Passage(seed.traversal(), seed.passage()));
        tracing = null;
        labels.clear();
        frontier.clear();
        parked.clear();
        goal = null;
        retained = 0;
        traced = true;
    }

    private void prepend(Passage passage) {
        path.addFirst(passage);
        pathUnits += passage.retainedUnits();
    }

    private PagedRouteResult advanceWindow(RouteWindow previous, int budget, NavigationDeadline deadline) {
        if (previous != preceding) throw new IllegalArgumentException("Stale physical route window");
        if (window == null) window = new RouteWindowBuilder(origin, previous);
        for (int work = 0; work < budget && deadline.canStartStep(); work++) {
            deadline.recordWork(1);
            var passage = path.peekFirst();
            if (passage == null || window.full()) {
                preceding = window.finish(passage == null);
                window = null;
                return new PagedRouteResult.Ready(preceding);
            }
            window.append(passage.points().get(pointOffset++), passage.traversal());
            if (pointOffset == passage.points().size()) {
                path.removeFirst();
                pathUnits -= passage.retainedUnits();
                pointOffset = 0;
            }
        }
        return incomplete(Set.of());
    }

    private Set<Key> requestedPages() {
        if (parked.isEmpty()) return Set.of();
        var pages = new LinkedHashSet<Key>();
        parked.stream().filter(p -> current(p.work()) && canImprove(p.work()))
            .sorted(Comparator.comparing(Parked::work, PRIORITY)).map(Parked::page)
            .distinct().limit(PAGE_BATCH_SIZE).forEachOrdered(pages::add);
        return pages;
    }

    private static PagedRouteResult incomplete(Set<Key> pages) {
        return new PagedRouteResult.Searching(new NavigationSearchResult.Incomplete(pages));
    }

    long retainedUnits() { return retained + 6L * parked.size() + pathUnits + (window == null ? 0 : window.retainedUnits()); }
}
