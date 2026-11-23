package net.methanium.veiled.infrastructure.navigation.path;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationObstacles;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
import net.methanium.veiled.infrastructure.navigation.page.NavigationArtifactIdentity;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGraphAccess;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.search.NavigationWorkLeases;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

public final class PathJourneyPlanner {
    public enum FallbackReason { EMPTY_NETWORK, UNMATCHED_DESTINATION, NO_ALLOWED_TAIL, NO_LOCAL_CONNECTOR, RESOURCE_LIMIT }

    public sealed interface Result {
        record Ready(GuidanceJourney.Window window, CompletedCosts costs) implements Result {}
        record AwaitingPhysical(Set<NavigationPageId> pages) implements Result {}
        record AwaitingPaths(Set<PathAssetKey> assets) implements Result {}
        record Incomplete() implements Result {}
        record NotApplicable(FallbackReason reason) implements Result {}
    }

    private record CostKey(NavigationArtifactIdentity artifact, DestinationKey destination, long accessRevision,
            long boundaryGeneration, NavigationObstacles obstacles) {}

    public static final class CompletedCosts {
        private final CostKey key;
        private final PathCostSearch search;

        private CompletedCosts(CostKey key, PathCostSearch search) {
            this.key = key;
            this.search = search;
        }

        public long retainedUnits() { return search.retainedUnits(); }
    }

    private static final int ROAD_LABEL_LIMIT = 40_000;
    private static final int ROAD_QUEUE_LIMIT = 80_000;
    private static final int SLICE_LIMIT = 2_048;
    private static final int JOURNEY_PASSAGE_LIMIT = 4_096;
    private static final int MAX_JOURNEY_SEARCH_WORK = 1_000_000;

    private final PathGraphAccess assets;
    private final NavigationGraphAccess graph;
    private final DestinationKey destination;
    private final CostKey costKey;
    private final PathSearchContext context;
    private final PathAttachmentPolicy policy = PathAttachmentPolicy.DEFAULT;
    private final PathPassage.Gate gate;
    private final Comparator<CompiledPathNetwork.Point> closest;
    private final PriorityQueue<CompiledPathNetwork.Point> nearest;
    private final NavigationWorkLeases worker = new NavigationWorkLeases(() -> {});

    private PathCatalogue catalogue;
    private PathCostSearch costs;
    private CompletedCosts completedCosts;
    private List<Integer> terminals;
    private int terminalOffset;
    private Iterator<CompiledPathNetwork.Point> nearby;
    private LocalConnectorSearch local;
    private LocalConnectorSearch.Step.Found entry;
    private final List<PathPassage> itinerary = new ArrayList<>();
    private UUID tail;
    private GuidanceJourney journey;
    private GuidanceJourney.WindowBuilder window;
    private int totalWork, connectorWork;
    private boolean costsComplete;

    public PathJourneyPlanner(PathGraphAccess assets, NavigationGraphAccess graph, PositionRegion target, Vec3 origin,
            boolean climbing, NavigationSeedGeometry seed, CompiledMovementPlan boundary, Set<BlockPos> blocked,
            long accessRevision, long boundaryGeneration, CompletedCosts cached) {
        this.assets = assets;
        this.graph = graph;
        context = new PathSearchContext(origin, climbing, blocked, seed, boundary);
        destination = DestinationKey.of(target);
        costKey = new CostKey(graph.identity(), destination, accessRevision, boundaryGeneration, seed.obstacles());
        if (cached != null && costKey.equals(cached.key)) {
            costs = cached.search;
            costsComplete = true;
        }
        gate = new PathPassage.Gate(assets, context);
        closest = Comparator.comparingDouble((CompiledPathNetwork.Point point) -> point.position().distanceToSqr(origin))
            .thenComparing(CompiledPathNetwork.Point::id);
        nearest = new PriorityQueue<>(closest.reversed());
    }

    public Result advance(int budget, GuidanceJourney.Window previous) throws IOException {
        int slice = Math.min(budget, SLICE_LIMIT);
        if (journey != null) return advanceWindow(previous, new PathWork(slice));
        slice = Math.min(slice, MAX_JOURNEY_SEARCH_WORK - totalWork);
        if (slice <= 0) return fallback(FallbackReason.RESOURCE_LIMIT);

        var work = new PathWork(slice);
        try {
            var planning = advanceSearch(work);
            if (planning != null) return planning;
            return advanceWindow(previous, work);
        } finally {
            totalWork += slice - work.remaining();
        }
    }

    private Result advanceSearch(PathWork work) throws IOException {
        if (catalogue == null) {
            if (!assets.hasCatalogue()) return fallback(FallbackReason.EMPTY_NETWORK);
            switch (assets.catalogue()) {
                case PathGraphAccess.Asset.Missing ignored -> { return await(new PathAssetKey.Catalogue()); }
                case PathGraphAccess.Asset.Failed(var failure) -> throw new IOException("Path catalogue failed", failure);
                case PathGraphAccess.Asset.Available(var loaded) -> catalogue = loaded;
            }
            if (catalogue.points().isEmpty()) return fallback(FallbackReason.EMPTY_NETWORK);
            terminals = catalogue.terminals(destination);
            if (terminals.isEmpty()) return fallback(FallbackReason.UNMATCHED_DESTINATION);
            if (costs == null) costs = new PathCostSearch(catalogue, ROAD_LABEL_LIMIT, ROAD_QUEUE_LIMIT);
        }
        if (!costsComplete) {
            var workResult = advanceCosts(work);
            if (workResult != null) return workResult;
            costsComplete = true;
        }
        if (entry == null) {
            if (local == null) {
                var shortlist = shortlist(work);
                if (shortlist != null) return shortlist;
            }
            var connector = advanceConnector(work);
            if (connector != null) return connector;
        }
        while (tail != null && work.take()) {
            if (itinerary.size() == JOURNEY_PASSAGE_LIMIT) return fallback(FallbackReason.RESOURCE_LIMIT);
            switch (costs.next(tail)) {
                case PathCostSearch.Next.Road(var connection, var nextPoint) -> {
                    itinerary.add(PathPassage.connection(catalogue, connection));
                    tail = nextPoint;
                }
                case PathCostSearch.Next.Terminal(var terminal) -> {
                    itinerary.add(PathPassage.terminal(catalogue, terminal));
                    tail = null;
                }
            }
        }
        if (tail != null) return new Result.Incomplete();
        journey = new GuidanceJourney(entry.route(), entry.portals(), itinerary);
        itinerary.clear();
        entry = null;
        completedCosts = new CompletedCosts(costKey, costs);
        costs = null;
        return null;
    }

    private Result advanceCosts(PathWork work) throws IOException {
        while (terminalOffset < terminals.size() && work.available()) {
            int terminal = terminals.get(terminalOffset);
            int beforeGate = work.remaining();
            var result = gate.check(PathPassage.terminal(catalogue, terminal), work);
            if (work.remaining() == beforeGate) work.take();
            if (result == PathCostSearch.Availability.MISSING) return await(gate.awaiting());
            if (result == PathCostSearch.Availability.INCOMPLETE) return new Result.Incomplete();
            terminalOffset++;
            if (result == PathCostSearch.Availability.ALLOWED && !costs.seed(terminal)) return fallback(FallbackReason.RESOURCE_LIMIT);
        }
        if (terminalOffset < terminals.size()) return new Result.Incomplete();

        return switch (costs.advance(work, (connection, slice) -> gate.check(PathPassage.connection(catalogue, connection), slice))) {
            case COMPLETE -> null;
            case AWAITING_ASSETS -> await(gate.awaiting());
            case INCOMPLETE -> new Result.Incomplete();
            case LIMIT_REACHED -> fallback(FallbackReason.RESOURCE_LIMIT);
        };
    }

    private Result shortlist(PathWork work) {
        var origin = context.origin();
        if (nearby == null) nearby = catalogue.nearby(origin, policy.horizontal(), policy.vertical());
        while (nearby.hasNext() && work.take()) {
            var point = nearby.next();
            var position = point.position();
            if (Math.abs(position.x - origin.x) > policy.horizontal() || Math.abs(position.z - origin.z) > policy.horizontal()
                    || Math.abs(position.y - origin.y) > policy.vertical()) continue;
            if (nearest.size() == policy.maximumCandidates()) {
                if (closest.compare(point, nearest.element()) >= 0) continue;
                nearest.remove();
            }
            nearest.add(point);
        }
        if (nearby.hasNext()) return new Result.Incomplete();
        if (nearest.isEmpty()) return fallback(FallbackReason.NO_LOCAL_CONNECTOR);
        var candidates = nearest.stream().sorted(closest)
            .map(point -> new LocalConnectorSearch.Candidate(point, costs.settledCost(point.id()).orElse(Double.POSITIVE_INFINITY)))
            .toList();
        if (candidates.stream().noneMatch(candidate -> Double.isFinite(candidate.remainingCost())))
            return fallback(FallbackReason.NO_ALLOWED_TAIL);
        local = new LocalConnectorSearch(graph, context, policy, candidates);
        nearest.clear();
        nearby = null;
        return null;
    }

    private Result advanceConnector(PathWork work) throws IOException {
        if (!work.available()) return new Result.Incomplete();
        int remaining = policy.cumulativeWork() - connectorWork;
        if (remaining <= 0) return fallback(FallbackReason.RESOURCE_LIMIT);
        var localWork = new PathWork(Math.min(remaining, work.remaining()));
        int initial = localWork.remaining();
        var result = local.advance(localWork);
        int used = initial - localWork.remaining();
        connectorWork += used;
        work.spend(used);

        return switch (result) {
            case LocalConnectorSearch.Step.Found found -> {
                entry = found;
                tail = found.score().pointId();
                local = null;
                yield null;
            }
            case LocalConnectorSearch.Step.AwaitingPage(var page) -> new Result.AwaitingPhysical(Set.of(page));
            case LocalConnectorSearch.Step.Incomplete ignored -> new Result.Incomplete();
            case LocalConnectorSearch.Step.LimitReached ignored -> fallback(FallbackReason.RESOURCE_LIMIT);
            case LocalConnectorSearch.Step.NoAttachment ignored -> fallback(FallbackReason.NO_LOCAL_CONNECTOR);
        };
    }

    private Result advanceWindow(GuidanceJourney.Window previous, PathWork work) throws IOException {
        if (window == null) window = journey.new WindowBuilder(previous);
        var ready = window.advance(assets, work);
        if (ready == null) return window.awaiting() != null ? await(window.awaiting()) : new Result.Incomplete();
        window = null;
        var reusable = completedCosts;
        completedCosts = null;
        return new Result.Ready(ready, reusable);
    }

    private static Result await(PathAssetKey asset) { return new Result.AwaitingPaths(Set.of(asset)); }
    private static Result fallback(FallbackReason reason) { return new Result.NotApplicable(reason); }

    public long retainedUnits() {
        long units = 1L + nearest.size() + itinerary.size();
        if (costs != null) units += costs.retainedUnits();
        if (completedCosts != null) units += completedCosts.retainedUnits();
        if (local != null) units += local.retainedUnits();
        if (entry != null) units += entry.route().waypoints().size() + entry.route().segments().size() + entry.portals().size();
        if (journey != null) units += journey.retainedUnits();
        if (window != null) units += window.retainedUnits();
        return units;
    }

    public CompletableFuture<Void> retire() { return worker.retire(); }

    public Runnable retainWork() { return worker.retain(); }
}
