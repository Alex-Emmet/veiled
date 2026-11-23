package net.methanium.veiled.infrastructure.navigation.search;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationBoundaryClearance;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationObstacles;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNodeKind;
import net.methanium.veiled.infrastructure.navigation.graph.TraversalType;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGoalCursor;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGraphAccess;
import net.methanium.veiled.infrastructure.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPage;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageLookup;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import static net.methanium.veiled.infrastructure.navigation.search.PagedNavigationCosts.INFINITY;

public final class PagedNavigationPlanner implements AutoCloseable {
    private static final int RESIDENT_COST_PAGES = 32;
    private static final double START_RADIUS = 1.5;
    private static final double START_VERTICAL_RANGE = .6;

    private record Entry(NavigationNodeRef ref, NavigationPriority key, long version) {}

    private static final class Extraction {
        final ArrayList<Vec3> waypoints = new ArrayList<>();
        final ArrayList<TraversalType> segments = new ArrayList<>();
        final HashSet<NavigationNodeRef> seen = new HashSet<>();
        NavigationNodeRef current;

        Extraction(NavigationNodeRef start, Vec3 position) {
            current = start;
            waypoints.add(position);
            seen.add(start);
        }
    }

    private final NavigationGraphAccess graph;
    private final PositionRegion target;
    private final Vec3 origin;
    private final boolean climbing;
    private final NavigationObstacles obstacles;
    private final CompiledMovementPlan boundary;
    private final NavigationGoalCursor goalCursor;
    private final Set<NavigationPageId> startPages = new LinkedHashSet<>();
    private final PagedNavigationCosts costs;

    // The live priority queue, repair frontier and portal dependency index remain in memory.
    private final HashMap<BlockPos, Set<NavigationNodeRef>> portalEdges = new HashMap<>();
    private final LinkedHashSet<NavigationNodeRef> dirty = new LinkedHashSet<>();
    private final PriorityQueue<Entry> queue = new PriorityQueue<>(Comparator.comparing(Entry::key));
    private Set<BlockPos> blockedPortals;
    private long portalUnits;

    private NavigationNodeRef start;
    private Vec3 startPosition;
    private long queueVersion;
    private boolean startSeeded;
    private int goalOffset;
    private double startDistance = START_RADIUS * START_RADIUS;
    private Extraction extraction;

    private final NavigationWorkLeases work;

    public PagedNavigationPlanner(NavigationGraphAccess graph, PositionRegion target, Vec3 origin, boolean climbing,
            NavigationObstacles obstacles, CompiledMovementPlan boundary, Set<BlockPos> blockedPortals) {
        this(graph, target, origin, climbing, obstacles, boundary, blockedPortals,
            RESIDENT_COST_PAGES, Path.of(System.getProperty("java.io.tmpdir")));
    }

    PagedNavigationPlanner(NavigationGraphAccess graph, PositionRegion target, Vec3 origin, boolean climbing,
            NavigationObstacles obstacles, CompiledMovementPlan boundary, Set<BlockPos> blockedPortals,
            int residentCostPages, Path spillDirectory) {
        costs = new PagedNavigationCosts(residentCostPages, spillDirectory);
        work = new NavigationWorkLeases(costs::close);
        this.graph = graph;
        this.target = target;
        this.origin = origin;
        this.climbing = climbing;
        this.obstacles = obstacles;
        this.boundary = boundary;
        this.blockedPortals = Set.copyOf(blockedPortals);
        goalCursor = graph.goalsIn(target);
        var min = NavigationPageId.containing(origin.add(-START_RADIUS, -START_VERTICAL_RANGE, -START_RADIUS));
        var max = NavigationPageId.containing(origin.add(START_RADIUS, START_VERTICAL_RANGE, START_RADIUS));
        for (int x = min.x(); x <= max.x(); x++) {
            for (int z = min.z(); z <= max.z(); z++) {
                for (int y = min.y(); y <= max.y(); y++) startPages.add(NavigationPageId.at(x, y, z));
            }
        }
    }

    public long retainedUnits() {
        long retained = 1L + costs.retainedUnits() + queue.size() + dirty.size() + portalUnits;
        if (extraction != null) retained += extraction.waypoints.size() + extraction.segments.size() + extraction.seen.size();
        return retained;
    }

    public void access(Set<BlockPos> nextBlocked) {
        if (blockedPortals.equals(nextBlocked)) return;
        var changed = new HashSet<>(blockedPortals);
        for (var portal : nextBlocked) {
            if (!changed.add(portal)) changed.remove(portal);
        }

        blockedPortals = Set.copyOf(nextBlocked);
        for (var portal : changed) {
            var affected = portalEdges.get(portal);
            if (affected != null) dirty.addAll(affected);
        }
        extraction = null;
    }

    public NavigationSearchResult search(int budget) throws IOException {
        if (!startSeeded) {
            var result = seedStart();
            if (result != null) return result;
        }

        for (int work = 0; work < budget; work++) {
            checkpoint();
            if (goalCursor.page() != null) {
                var wait = seedGoal();
                if (wait != null) return wait;
                continue;
            }
            if (!dirty.isEmpty()) {
                var pending = updatePending();
                if (pending != null) return pending;
                continue;
            }

            var entry = queue.peek();
            if (entry != null && costs.get(entry.ref()).pendingVersion() != entry.version()) {
                queue.remove();
                continue;
            }
            var originState = costs.get(start);
            boolean consistent = Double.compare(originState.g(), originState.rhs()) == 0;
            if (consistent && (entry == null || entry.key().compareTo(key(startPosition, originState.g(), originState.rhs())) >= 0)) {
                if (!Double.isFinite(originState.g())) return new NavigationSearchResult.Unreachable();
                return extract(budget - work);
            }
            if (entry == null) throw new IllegalStateException("Inconsistent paged navigation priority queue");
            var pending = expand(entry);
            if (pending != null) return pending;
        }
        return new NavigationSearchResult.Incomplete();
    }

    private NavigationSearchResult seedStart() throws IOException {
        for (var iterator = startPages.iterator(); iterator.hasNext();) {
            checkpoint();
            var page = iterator.next();
            switch (graph.acquire(page)) {
                case NavigationPageLookup.Missing ignored -> {}
                case NavigationPageLookup.Failed(var id, var failure) -> throw pageFailure(id, failure);
                case NavigationPageLookup.Absent ignored -> iterator.remove();
                case NavigationPageLookup.Available(var lease) -> {
                    try (lease) {
                        for (var node : lease.page().nodes()) {
                            var geometry = node.geometry();
                            var point = geometry.position();
                            if ((geometry.kind() == NavigationNodeKind.LADDER) != climbing
                                    || Math.abs(point.y - origin.y) > START_VERTICAL_RANGE) continue;
                            double distance = point.distanceToSqr(origin);
                            if (distance >= startDistance || !obstacles.allows(origin, List.of(point))) continue;
                            start = new NavigationNodeRef(page, geometry.id());
                            startPosition = point;
                            startDistance = distance;
                        }
                    }
                    iterator.remove();
                }
            }
        }
        if (!startPages.isEmpty()) return new NavigationSearchResult.AwaitingPages(startPages);
        if (start == null) return new NavigationSearchResult.NoStartingNode();

        startSeeded = true;
        return null;
    }

    private NavigationSearchResult seedGoal() throws IOException {
        var id = goalCursor.page();
        return switch (graph.acquire(id)) {
            case NavigationPageLookup.Missing(var page) -> awaiting(page);
            case NavigationPageLookup.Failed(var page, var failure) -> throw pageFailure(page, failure);
            case NavigationPageLookup.Absent(var successor) -> {
                goalOffset = 0;
                goalCursor.skipTo(successor);
                yield null;
            }
            case NavigationPageLookup.Available(var lease) -> {
                try (lease) {
                    var nodes = lease.page().nodes();
                    var geometry = nodes.get(goalOffset++).geometry();
                    var point = geometry.position();
                    if (target.target().contains(point.x, point.y, point.z)
                            && (boundary == null || boundary.contains(NavigationBoundaryClearance.body(point.x, point.z)))) {
                        update(new NavigationNodeRef(id, geometry.id()), point, INFINITY, 0, true, false);
                    }
                    if (goalOffset == nodes.size()) {
                        goalOffset = 0;
                        goalCursor.advance();
                    }
                    yield null;
                }
            }
        };
    }

    private NavigationSearchResult updatePending() throws IOException {
        var ref = dirty.getFirst();
        return withNode(ref, (node, state) -> {
            double rhs = state.goal() ? state.rhs() : updateCost(ref, state, node);
            update(ref, node.geometry().position(), state.g(), rhs, state.goal(), !state.goal() || state.portalsIndexed());
            dirty.removeFirst();
        });
    }

    private double updateCost(NavigationNodeRef ref, PagedNavigationCosts.State state, NavigationPage.Node node) throws IOException {
        double best = INFINITY;
        for (var edge : node.outgoing()) {
            if (!state.portalsIndexed()) {
                for (var portal : edge.portals()) {
                    var references = portalEdges.computeIfAbsent(portal, ignored -> {
                        portalUnits++;
                        return new HashSet<>();
                    });
                    if (references.add(ref)) portalUnits++;
                }
            }
            best = Math.min(best, cost(node.geometry().position(), edge));
        }
        return best;
    }

    private NavigationSearchResult expand(Entry entry) throws IOException {
        var ref = entry.ref();
        return withNode(ref, (node, state) -> {
            queue.remove();
            var point = node.geometry().position();
            if (entry.key().compareTo(key(point, state.g(), state.rhs())) < 0) {
                update(ref, point, state.g(), state.rhs(), state.goal(), state.portalsIndexed());
            } else {
                boolean lowering = state.g() > state.rhs();
                costs.put(ref, new PagedNavigationCosts.State(lowering ? state.rhs() : INFINITY, state.rhs(),
                    state.goal(), state.portalsIndexed(), 0));
                if (!lowering) dirty.add(ref);
                dirty.addAll(node.incoming());
            }
        });
    }

    @FunctionalInterface
    private interface NodeOperation {
        void run(NavigationPage.Node node, PagedNavigationCosts.State state) throws IOException;
    }

    private NavigationSearchResult withNode(NavigationNodeRef ref, NodeOperation operation) throws IOException {
        var lease = require(ref.page());
        if (lease == null) return awaiting(ref.page());
        try (lease) {
            operation.run(node(lease.page(), ref), costs.get(ref));
        }
        return null;
    }

    private NavigationSearchResult extract(int budget) throws IOException {
        if (extraction == null) extraction = new Extraction(start, startPosition);
        for (int consumed = 0; consumed < budget && !costs.get(extraction.current).goal(); consumed++) {
            checkpoint();
            var current = extraction.current;
            var lease = require(current.page());
            if (lease == null) return awaiting(current.page());
            try (lease) {
                var node = node(lease.page(), current);
                NavigationPage.Arc best = null;
                double value = INFINITY;
                for (var edge : node.outgoing()) {
                    double cost = cost(node.geometry().position(), edge);
                    if (cost < value) {
                        best = edge;
                        value = cost;
                    }
                }

                if (best == null || !extraction.seen.add(best.target())) throw new IllegalStateException("Paged route reconstruction failed");
                for (var point : best.passage()) {
                    if (extraction.waypoints.size() >= NavigationRoute.MAX_WAYPOINTS)
                        throw new IllegalStateException("Navigation route exceeds waypoint limit");
                    extraction.waypoints.add(point);
                    extraction.segments.add(best.traversal());
                }
                extraction.current = best.target();
            }
        }
        if (!costs.get(extraction.current).goal()) return new NavigationSearchResult.Incomplete();

        var route = new NavigationRoute(extraction.waypoints, extraction.segments);
        extraction = null;
        return new NavigationSearchResult.Found(route);
    }

    private double cost(Vec3 position, NavigationPage.Arc edge) throws IOException {
        if (edge.portals().stream().anyMatch(blockedPortals::contains)) return INFINITY;
        double targetCost = costs.get(edge.target()).g();
        if (!Double.isFinite(targetCost) || !obstacles.allows(position, edge.passage())
                || boundary != null && !NavigationBoundaryClearance.allows(boundary, position, edge.passage()))
            return INFINITY;
        return edge.cost() + targetCost;
    }

    private void update(NavigationNodeRef ref, Vec3 position, double g, double rhs, boolean goal, boolean indexed) throws IOException {
        long version = 0;
        if (Double.compare(g, rhs) != 0) {
            version = queueVersion = Math.incrementExact(queueVersion);
            queue.add(new Entry(ref, key(position, g, rhs), version));
        }
        costs.put(ref, new PagedNavigationCosts.State(g, rhs, goal, indexed, version));
    }

    private NavigationPriority key(Vec3 position, double g, double rhs) {
        double best = Math.min(g, rhs);
        return new NavigationPriority(best + startPosition.distanceTo(position), best);
    }

    public Runnable retainWork() { return work.retain(); }

    public CompletableFuture<Void> retire() { return work.retire(); }

    @Override public void close() { retire().join(); }

    private net.methanium.veiled.infrastructure.navigation.page.NavigationPageLease require(NavigationPageId page) throws IOException {
        return switch (graph.acquire(page)) {
            case NavigationPageLookup.Missing ignored -> null;
            case NavigationPageLookup.Failed(var id, var failure) -> throw pageFailure(id, failure);
            case NavigationPageLookup.Absent ignored -> throw new IOException("Route references an absent navigation page");
            case NavigationPageLookup.Available(var lease) -> lease;
        };
    }

    private static NavigationPage.Node node(NavigationPage page, NavigationNodeRef ref) throws IOException {
        if (ref.localId() >= page.nodes().size()) throw new IOException("Route references an absent navigation node");
        return page.nodes().get(ref.localId());
    }

    private static NavigationSearchResult awaiting(NavigationPageId page) {
        return new NavigationSearchResult.AwaitingPages(Set.of(page));
    }

    private static IOException pageFailure(NavigationPageId page, Throwable failure) {
        return new IOException("Navigation page " + page.value() + " failed", failure);
    }

    private static void checkpoint() {
        if (Thread.currentThread().isInterrupted()) throw new CancellationException("Navigation search cancelled");
    }
}
