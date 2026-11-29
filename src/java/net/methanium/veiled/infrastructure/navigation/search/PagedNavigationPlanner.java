package net.methanium.veiled.infrastructure.navigation.search;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.debug.performance.PerformanceCounter;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationBoundaryClearance;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationObstacles;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedValidator;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNodeKind;
import net.methanium.veiled.infrastructure.navigation.graph.TraversalType;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGoalCursor;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGraphAccess;
import net.methanium.veiled.infrastructure.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPage;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageCache;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageLookup;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPagePending;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationPage.Key;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import static net.methanium.veiled.infrastructure.navigation.search.PagedNavigationCosts.INFINITY;

public final class PagedNavigationPlanner implements AutoCloseable {
    private static final int RESIDENT_COST_PAGES = 32;
    private static final int PAGE_BATCH_SIZE = 4;
    private static final int PAGE_LOOKAHEAD = 12;

    private static final class Extraction {
        final ArrayList<Vec3> waypoints = new ArrayList<>();
        final ArrayList<TraversalType> segments = new ArrayList<>();
        NavigationNodeRef current;
        ShardedNavigationPage.Node node;
        NavigationPage.Arc best;
        double value = INFINITY;
        long ordinal;

        Extraction(NavigationNodeRef start, Vec3 position) {
            current = start;
            waypoints.add(position);
        }
    }

    private final NavigationGraphAccess graph;
    private final PositionRegion target;
    private Vec3 origin;
    private boolean climbing;
    private final NavigationObstacles obstacles;
    private NavigationSeedGeometry seedGeometry;
    private final CompiledMovementPlan boundary;
    private final NavigationGoalCursor goalCursor;
    private final Set<Key> pendingStartPages = new LinkedHashSet<>();
    private final PagedNavigationCosts costs;

    private final PagedNavigationFrontier frontier;
    private final LinkedHashSet<BlockPos> repairPortals = new LinkedHashSet<>();
    private Set<BlockPos> blockedPortals;
    private String repairCursor;

    private NavigationNodeRef start;
    private Vec3 startPosition;
    private Vec3 priorityStart;
    private double keyModifier;
    private NavigationSeedValidator seedValidator;
    private NavigationSeedValidator.Seed startSeed;
    private boolean startInvalidated;
    private long queueVersion;
    private boolean startSeeded;
    private int goalOffset;
    private long goalShard;
    private long updateOrdinal;
    private double updateBest = INFINITY;
    private NavigationNodeRef expansion;
    private long expansionOrdinal, expansionDegree;
    private double startDistance = NavigationSeedValidator.RADIUS * NavigationSeedValidator.RADIUS;
    private Extraction extraction;
    private PhysicalRouteWitness witness;
    private PagedForwardSearch forward;
    private boolean preferForward;
    private final Path spillDirectory;
    private long witnessGeneration;
    private boolean windowed, witnessSealed;
    private RouteWindow readyWindow;

    private final NavigationWorkLeases work;

    public PagedNavigationPlanner(NavigationGraphAccess graph, PositionRegion target, Vec3 origin, boolean climbing,
            NavigationObstacles obstacles, CompiledMovementPlan boundary, Set<BlockPos> blockedPortals) {
        this(graph, target, origin, climbing, obstacles, boundary, blockedPortals,
            RESIDENT_COST_PAGES, Path.of(System.getProperty("java.io.tmpdir")));
    }

    public PagedNavigationPlanner(NavigationGraphAccess graph, PositionRegion target, Vec3 origin, boolean climbing,
            NavigationSeedGeometry seedGeometry, CompiledMovementPlan boundary, Set<BlockPos> blockedPortals) {
        this(graph, target, origin, climbing, seedGeometry.obstacles(), seedGeometry, boundary, blockedPortals,
            RESIDENT_COST_PAGES, Path.of(System.getProperty("java.io.tmpdir")));
    }

    PagedNavigationPlanner(NavigationGraphAccess graph, PositionRegion target, Vec3 origin, boolean climbing,
            NavigationObstacles obstacles, CompiledMovementPlan boundary, Set<BlockPos> blockedPortals,
            int residentCostPages, Path spillDirectory) {
        this(graph, target, origin, climbing, obstacles, null, boundary, blockedPortals, residentCostPages, spillDirectory);
    }

    private PagedNavigationPlanner(NavigationGraphAccess graph, PositionRegion target, Vec3 origin, boolean climbing,
            NavigationObstacles obstacles, NavigationSeedGeometry seedGeometry, CompiledMovementPlan boundary,
            Set<BlockPos> blockedPortals, int residentCostPages, Path spillDirectory) {
        costs = new PagedNavigationCosts(residentCostPages, spillDirectory);
        frontier = new PagedNavigationFrontier(spillDirectory, residentCostPages);
        this.spillDirectory = spillDirectory;
        work = new NavigationWorkLeases(() -> {
            try (var ownedFrontier = frontier; var ownedCosts = costs) {
                forward = null;
                closeWitness();
            }
        });
        this.graph = graph;
        this.target = target;
        this.origin = origin;
        this.climbing = climbing;
        this.obstacles = obstacles;
        this.seedGeometry = seedGeometry;
        preferForward = seedGeometry != null;
        this.boundary = boundary;
        this.blockedPortals = Set.copyOf(blockedPortals);
        if (seedGeometry != null) seedValidator = new NavigationSeedValidator(origin, climbing, seedGeometry, boundary, blockedPortals);
        goalCursor = graph.goalsIn(target);
        resetStart();
    }

    public void moveStart(Vec3 position, boolean nextClimbing, NavigationSeedGeometry geometry) throws IOException {
        origin = position;
        climbing = nextClimbing;
        seedGeometry = geometry;
        seedValidator = new NavigationSeedValidator(origin, climbing, geometry, boundary, blockedPortals);
        resetStart();
        forward = null;
        preferForward = false;
        extraction = null;
        closeWitness();
    }

    private void resetStart() {
        start = null;
        startPosition = null;
        startSeed = null;
        startDistance = NavigationSeedValidator.RADIUS * NavigationSeedValidator.RADIUS;
        startSeeded = false;
        startInvalidated = false;
        pendingStartPages.clear();
        var originPage = NavigationPageId.containing(origin);
        NavigationSeedValidator.candidatePages(origin).stream()
            .sorted(Comparator.comparing(page -> !originPage.equals(page)))
            .map(page -> Key.nodes(page, 0)).forEach(pendingStartPages::add);
    }

    public long retainedUnits() {
        long retained = 1L + costs.retainedUnits() + frontier.retainedUnits() + repairPortals.size();
        if (extraction != null) retained += extraction.waypoints.size() + extraction.segments.size();
        if (witness != null) retained += witness.retainedUnits();
        if (forward != null) retained += forward.retainedUnits();
        return retained;
    }

    public void access(Set<BlockPos> nextBlocked) throws IOException {
        if (blockedPortals.equals(nextBlocked)) return;
        var changed = new HashSet<>(blockedPortals);
        for (var portal : nextBlocked) {
            if (!changed.add(portal)) changed.remove(portal);
        }

        blockedPortals = Set.copyOf(nextBlocked);
        forward = null;
        if (seedGeometry != null) {
            seedValidator = new NavigationSeedValidator(origin, climbing, seedGeometry, boundary, blockedPortals);
            if (startSeeded) {
                startSeed = seedValidator.to(startPosition);
                startInvalidated = startSeed == null;
            } else resetStart();
        }
        if (!repairPortals.isEmpty() && changed.contains(repairPortals.getFirst())) repairCursor = null;
        repairPortals.addAll(changed);
        extraction = null;
        closeWitness();
        updateOrdinal = 0;
        updateBest = INFINITY;
    }

    public PagedRouteResult searchWindows(int budget, RouteWindow previous) throws IOException {
        windowed = true;
        try {
            if (preferForward) {
                var result = searchForward(budget, previous);
                if (result != null) return result;
                forward = null;
                preferForward = false;
                PerformanceRegistry.shared.add(PerformanceCounter.NAVIGATION_PHYSICAL_FORWARD_LIMITS, 1);
                return new PagedRouteResult.Searching(new NavigationSearchResult.Incomplete());
            }
            if (witnessSealed) {
                var window = witness.advance(previous, budget);
                return window == null ? new PagedRouteResult.Searching(new NavigationSearchResult.Incomplete())
                    : new PagedRouteResult.Ready(window);
            }
            if (previous != null) throw new IllegalArgumentException("No accepted physical witness");
            var result = search(budget);
            return result instanceof NavigationSearchResult.Found ? new PagedRouteResult.Ready(readyWindow)
                : new PagedRouteResult.Searching(result);
        } catch (IOException | RuntimeException failure) {
            forward = null;
            try { closeWitness(); } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    private PagedRouteResult searchForward(int budget, RouteWindow previous) throws IOException {
        if (startInvalidated) return new PagedRouteResult.Searching(new NavigationSearchResult.NoStartingNode());
        if (!startSeeded) {
            var result = seedStart();
            if (result != null) return new PagedRouteResult.Searching(result);
        }
        if (forward == null) {
            if (previous != null) throw new IllegalArgumentException("No accepted physical witness");
            forward = new PagedForwardSearch(graph, target.target(), origin, start, startPosition, startSeed,
                obstacles, boundary, blockedPortals);
            PerformanceRegistry.shared.add(PerformanceCounter.NAVIGATION_PHYSICAL_FORWARD_SEARCHES, 1);
        }
        return forward.advance(budget, previous);
    }

    private void closeWitness() throws IOException {
        if (witness != null) witness.close();
        witness = null;
        witnessSealed = false;
        readyWindow = null;
    }

    public NavigationSearchResult search(int budget) throws IOException {
        try {
            return searchAvailable(budget, true);
        } catch (NavigationPagePending pending) {
            return awaitingExpansion(pending.key());
        }
    }

    public boolean prepareReverse(int budget) throws IOException {
        if (!preferForward) return true;
        try {
            return searchAvailable(budget, false) == null;
        } catch (NavigationPagePending pending) {
            return false;
        }
    }

    private NavigationSearchResult searchAvailable(int budget, boolean buildRoute) throws IOException {
        if (startInvalidated) return new NavigationSearchResult.NoStartingNode();
        if (!startSeeded) {
            var result = seedStart();
            if (result != null) return result;
        }

        for (int work = 0; work < budget; work++) {
            checkpoint();
            if (!repairPortals.isEmpty()) {
                repairDependency();
                continue;
            }
            if (goalCursor.page() != null) {
                var wait = seedGoal();
                if (wait != null) return wait;
                continue;
            }
            if (expansion != null) {
                expandIncoming();
                continue;
            }
            var dirty = frontier.firstDirty();
            if (dirty != null) {
                updatePending(dirty);
                continue;
            }

            var entry = frontier.peek();
            if (entry != null && costs.get(entry.ref()).pendingVersion() != entry.version()) {
                frontier.removeHead();
                continue;
            }
            var originState = costs.get(start);
            boolean consistent = Double.compare(originState.g(), originState.rhs()) == 0;
            if (consistent && (entry == null || entry.key().compareTo(key(startPosition, originState.g(), originState.rhs())) >= 0)) {
                if (!buildRoute) return null;
                if (!Double.isFinite(originState.g())) return new NavigationSearchResult.Unreachable();
                return extract(budget - work);
            }
            if (entry == null) throw new IllegalStateException("Inconsistent paged navigation priority queue");
            expand(entry);
        }
        return new NavigationSearchResult.Incomplete();
    }

    private void repairDependency() throws IOException {
        var dependency = frontier.nextDependency(repairPortals.getFirst(), repairCursor);
        if (dependency == null) {
            repairPortals.removeFirst();
            repairCursor = null;
        } else {
            frontier.dirty(dependency.ref());
            repairCursor = dependency.cursor();
        }
    }

    private NavigationSearchResult seedStart() throws IOException {
        var nextShards = new ArrayList<Key>();
        for (var iterator = pendingStartPages.iterator(); iterator.hasNext();) {
            checkpoint();
            var page = iterator.next();
            switch (graph.acquire(page)) {
                case NavigationPageLookup.Missing ignored -> {}
                case NavigationPageLookup.Failed(var id, var failure) -> throw pageFailure(id, failure);
                case NavigationPageLookup.Absent ignored -> iterator.remove();
                case NavigationPageLookup.Available(var lease) -> {
                    try (lease) {
                        for (int local = 0; local < lease.nodeCount(); local++) {
                            checkpoint();
                            var geometry = lease.node(local).geometry();
                            var point = geometry.position();
                            if ((geometry.kind() == NavigationNodeKind.LADDER) != climbing
                                    || Math.abs(point.y - origin.y) > NavigationSeedValidator.VERTICAL) continue;
                            double distance = point.distanceToSqr(origin);
                            if (distance >= startDistance) continue;
                            if (seedValidator != null) {
                                var seed = seedValidator.to(point);
                                if (seed == null) continue;
                                startSeed = seed;
                            } else if (!obstacles.allows(origin, List.of(point))) continue;
                            start = new NavigationNodeRef(page.coordinate(), page.shard(), geometry.id());
                            startPosition = point;
                            startDistance = distance;
                            if (distance == 0) {
                                pendingStartPages.clear();
                                seeded();
                                return null;
                            }
                        }
                        if (lease.mayHaveMoreNodes()) nextShards.add(Key.nodes(page.coordinate(), page.shard() + 1));
                    }
                    iterator.remove();
                }
            }
        }
        pendingStartPages.addAll(nextShards);
        if (!pendingStartPages.isEmpty()) return new NavigationSearchResult.AwaitingPages(pendingStartPages);
        if (start == null) return new NavigationSearchResult.NoStartingNode();

        seeded();
        return null;
    }

    private void seeded() {
        if (priorityStart != null) keyModifier += priorityStart.distanceTo(startPosition);
        priorityStart = startPosition;
        startSeeded = true;
    }

    private NavigationSearchResult seedGoal() throws IOException {
        var id = goalCursor.page();
        var key = Key.nodes(id, goalShard);
        return switch (graph.acquire(key)) {
            case NavigationPageLookup.Missing ignored -> awaitingGoal(key);
            case NavigationPageLookup.Failed(var page, var failure) -> throw pageFailure(page, failure);
            case NavigationPageLookup.Absent(var successor) -> {
                goalOffset = 0;
                goalShard = 0;
                goalCursor.skipTo(successor);
                yield null;
            }
            case NavigationPageLookup.Available(var lease) -> {
                try (lease) {
                    var geometry = lease.node(goalOffset++).geometry();
                    var point = geometry.position();
                    if (target.target().contains(point.x, point.y, point.z)
                            && (boundary == null || boundary.contains(NavigationBoundaryClearance.body(point.x, point.z)))) {
                        update(new NavigationNodeRef(id, key.shard(), geometry.id()), point, INFINITY, 0, true, false);
                    }
                    if (goalOffset == lease.nodeCount()) {
                        goalOffset = 0;
                        if (lease.mayHaveMoreNodes()) goalShard++;
                        else {
                            goalShard = 0;
                            goalCursor.advance();
                        }
                    }
                    yield null;
                }
            }
        };
    }

    private void updatePending(NavigationNodeRef ref) throws IOException {
        var node = graph.requireNode(ref);
        var position = node.geometry().position();
        var state = costs.get(ref);
        if (!state.goal() && updateOrdinal < node.outgoing()) {
            updateOrdinal = visitOutgoing(ref, node.outgoing(), updateOrdinal, edge -> {
                if (!state.portalsIndexed()) {
                    for (var portal : edge.portals()) frontier.indexPortal(portal, ref);
                }
                updateBest = Math.min(updateBest, cost(position, edge));
            });
            if (updateOrdinal < node.outgoing()) return;
        }
        double rhs = state.goal() ? state.rhs() : updateBest;
        update(ref, position, state.g(), rhs, state.goal(), !state.goal() || state.portalsIndexed());
        frontier.removeDirty(ref);
        updateOrdinal = 0;
        updateBest = INFINITY;
    }

    @FunctionalInterface
    private interface ArcVisitor {
        void visit(NavigationPage.Arc arc) throws IOException;
    }

    private long visitOutgoing(NavigationNodeRef ref, long degree, long ordinal, ArcVisitor visitor) throws IOException {
        var key = Key.adjacency(ref, ShardedNavigationPage.Kind.OUTGOING, ordinal);
        try (var adjacency = graph.require(key)) {
            var edges = adjacency.outgoing(ref, ordinal);
            requireExtent(degree, ordinal, edges.size());
            for (var edge : edges) visitor.visit(edge);
            return ordinal + edges.size();
        }
    }

    private void expand(PagedNavigationFrontier.Entry entry) throws IOException {
        var ref = entry.ref();
        var node = graph.requireNode(ref);
        var state = costs.get(ref);
        frontier.removeHead();
        var point = node.geometry().position();
        if (entry.key().compareTo(key(point, state.g(), state.rhs())) < 0) {
            update(ref, point, state.g(), state.rhs(), state.goal(), state.portalsIndexed());
            return;
        }

        boolean lowering = state.g() > state.rhs();
        costs.put(ref, new PagedNavigationCosts.State(lowering ? state.rhs() : INFINITY, state.rhs(),
            state.goal(), state.portalsIndexed(), 0, state.witnessGeneration()));
        if (!lowering) frontier.dirty(ref);
        if (node.incoming() == 0) return;

        expansion = ref;
        expansionDegree = node.incoming();
        expansionOrdinal = 0;
        expandIncoming();
    }

    private void expandIncoming() throws IOException {
        var key = Key.adjacency(expansion, ShardedNavigationPage.Kind.INCOMING, expansionOrdinal);
        try (var lease = graph.require(key)) {
            var incoming = lease.incoming(expansion, expansionOrdinal);
            requireExtent(expansionDegree, expansionOrdinal, incoming.size());
            for (var ref : incoming) frontier.dirty(ref);
            expansionOrdinal += incoming.size();
        }
        if (expansionOrdinal == expansionDegree) expansion = null;
    }

    private NavigationSearchResult extract(int budget) throws IOException {
        if (extraction == null) {
            extraction = new Extraction(start, startSeed == null ? startPosition : origin);
            witnessGeneration = Math.incrementExact(witnessGeneration);
            markWitnessNode(start);
            if (windowed) witness = new PhysicalRouteWitness(spillDirectory, extraction.waypoints.getFirst());
            if (startSeed != null) {
                if (windowed && !startSeed.passage().isEmpty())
                    witness.append(start, start, startSeed.traversal(), startSeed.passage(), startSeed.portals());
                else for (var point : startSeed.passage()) {
                    extraction.waypoints.add(point);
                    extraction.segments.add(startSeed.traversal());
                }
            }
        }
        for (int consumed = 0; consumed < budget && !costs.get(extraction.current).goal(); consumed++) {
            checkpoint();
            var current = extraction.current;
            var node = extraction.node;
            if (node == null) node = graph.requireNode(current);
            var geometry = node.geometry();
            if (extraction.ordinal < node.outgoing()) {
                extraction.ordinal = visitOutgoing(current, node.outgoing(), extraction.ordinal, edge -> {
                    double cost = cost(geometry.position(), edge);
                    if (cost < extraction.value) {
                        extraction.best = edge;
                        extraction.value = cost;
                    }
                });
                if (extraction.ordinal < node.outgoing()) continue;
            }

            var best = extraction.best;
            if (best == null || costs.get(best.target()).witnessGeneration() == witnessGeneration)
                throw new IllegalStateException("Paged route reconstruction failed");
            var next = graph.requireNode(best.target());
            best.validateEndpoints(geometry, next.geometry());
            if (windowed) witness.append(current, best);
            else for (var point : best.passage()) {
                if (extraction.waypoints.size() >= NavigationRoute.MAX_WAYPOINTS)
                    throw new IllegalStateException("Navigation route exceeds waypoint limit");
                extraction.waypoints.add(point);
                extraction.segments.add(best.traversal());
            }
            markWitnessNode(best.target());
            extraction.current = best.target();
            extraction.node = next;
            extraction.best = null;
            extraction.ordinal = 0;
            extraction.value = INFINITY;
        }
        if (!costs.get(extraction.current).goal()) return new NavigationSearchResult.Incomplete();

        if (windowed) {
            witness.seal();
            witnessSealed = true;
            extraction = null;
            readyWindow = witness.advance(null, budget);
            return readyWindow == null ? new NavigationSearchResult.Incomplete()
                : new NavigationSearchResult.Found(readyWindow.route());
        }
        var route = new NavigationRoute(extraction.waypoints, extraction.segments);
        extraction = null;
        return new NavigationSearchResult.Found(route);
    }

    private void markWitnessNode(NavigationNodeRef ref) throws IOException {
        var state = costs.get(ref);
        costs.put(ref, new PagedNavigationCosts.State(state.g(), state.rhs(), state.goal(), state.portalsIndexed(),
            state.pendingVersion(), witnessGeneration));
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
            frontier.push(new PagedNavigationFrontier.Entry(ref, key(position, g, rhs), version));
        }
        costs.put(ref, new PagedNavigationCosts.State(g, rhs, goal, indexed, version, costs.get(ref).witnessGeneration()));
    }

    private NavigationPriority key(Vec3 position, double g, double rhs) {
        double best = Math.min(g, rhs);
        return new NavigationPriority(best + startPosition.distanceTo(position) + keyModifier, best);
    }

    public Runnable retainWork() { return work.retain(); }

    public CompletableFuture<Void> retire() { return work.retire(); }
    public CompletableFuture<Void> retire(java.util.concurrent.Executor disposal) { return work.retire(disposal); }

    @Override public void close() { retire().join(); }

    private static void requireExtent(long degree, long ordinal, int size) throws IOException {
        if (size != Math.min(degree - ordinal, ShardedNavigationPage.ADJACENCY_PER_PAGE))
            throw new IOException("Route references an incomplete navigation continuation");
    }

    private NavigationSearchResult awaitingGoal(Key required) {
        var missing = new LinkedHashSet<Key>();
        missing.add(required);
        var lookahead = graph.goalsIn(target);
        lookahead.skipTo(required.coordinate());
        if (lookahead.page() != null) lookahead.advance();
        for (int inspected = 0; inspected < PAGE_LOOKAHEAD && missing.size() < PAGE_BATCH_SIZE
                && lookahead.page() != null; inspected++) {
            var page = lookahead.page();
            var key = Key.nodes(page, 0);
            switch (graph.acquire(key)) {
                case NavigationPageLookup.Absent(var successor) -> {
                    if (successor == null || successor.compareTo(page) > 0) {
                        lookahead.skipTo(successor);
                        continue;
                    }
                }
                case NavigationPageLookup.Available(var lease) -> lease.close();
                case NavigationPageLookup.Missing ignored -> missing.add(key);
                case NavigationPageLookup.Failed ignored -> {}
            }
            lookahead.advance();
        }
        return new NavigationSearchResult.AwaitingPages(missing);
    }

    private NavigationSearchResult awaitingExpansion(Key required) {
        var missing = new LinkedHashSet<Key>();
        missing.add(required);
        // The server can bundle first adjacency pages from the same shard in one transfer.
        var adjacencyShards = new HashSet<Key>();
        if (required.kind() != ShardedNavigationPage.Kind.NODES && required.firstOrdinal() == 0)
            adjacencyShards.add(Key.nodes(required.coordinate(), required.shard()));

        for (var ref : frontier.leadingDirty(PAGE_LOOKAHEAD)) {
            if (missing.size() == PAGE_BATCH_SIZE) break;
            var key = Key.nodes(ref.page(), ref.shard());
            if (missing.contains(key) || adjacencyShards.contains(key)) continue;

            switch (graph.acquire(key)) {
                case NavigationPageLookup.Missing ignored -> missing.add(key);
                case NavigationPageLookup.Available(var lease) -> {
                    try (lease) {
                        if (ref.localId() < lease.nodeCount() && lease.node(ref.localId()).outgoing() > 0
                                && addMissing(missing, Key.adjacency(ref, ShardedNavigationPage.Kind.OUTGOING, 0))) {
                            adjacencyShards.add(key);
                        }
                    }
                }
                default -> {}
            }
        }
        return new NavigationSearchResult.AwaitingPages(missing);
    }

    private boolean addMissing(Set<Key> missing, Key key) {
        var lookup = graph.acquire(key);
        NavigationPageCache.close(lookup);
        return lookup instanceof NavigationPageLookup.Missing && missing.add(key);
    }

    private static IOException pageFailure(NavigationPageId page, Throwable failure) {
        return new IOException("Navigation page " + page.value() + " failed", failure);
    }

    static void checkpoint() {
        if (Thread.currentThread().isInterrupted()) throw new CancellationException("Navigation search cancelled");
    }
}
