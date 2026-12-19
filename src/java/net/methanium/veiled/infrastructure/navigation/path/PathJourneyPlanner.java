package net.methanium.veiled.infrastructure.navigation.path;

import java.io.IOException;
import net.methanium.veiled.spatial.navigation.path.PathAssetKey;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;
import net.methanium.veiled.infrastructure.navigation.search.NavigationDeadline;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.debug.performance.PerformanceCounter;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.debug.performance.PerformanceTimer;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGraphAccess;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.spatial.navigation.page.ShardedNavigationPage.Key;
import net.methanium.veiled.infrastructure.navigation.search.NavigationPlanWork;
import net.methanium.veiled.infrastructure.navigation.search.NavigationWorkLeases;
import net.methanium.veiled.infrastructure.navigation.search.RouteWindow;
import net.methanium.veiled.infrastructure.navigation.search.RouteWindowBuilder;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.model.position.PositionTarget;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

public final class PathJourneyPlanner implements NavigationPlanWork {
    public enum FallbackReason { EMPTY_NETWORK, UNMATCHED_DESTINATION, NO_ALLOWED_TAIL, NO_LOCAL_CONNECTOR }
    public enum Stage { ARTIFACT, ATTACHMENT, ROAD_QUERY, PASSAGE, WINDOW }
    public enum Attachment { ORIGIN_MARKER, INTERIOR, LOCAL_CONNECTOR }
    public enum Optimality { UNPROVEN, MINIMUM_WITHIN_POLICY, RESOURCE_LIMITED }

    public record SelectionProgress(int walkChecks, int reusedWalkChecks, long physicalSeedNodes, int connectorWork, boolean candidatesComplete,
            Optimality optimality, Long firstUsableNanos, Long minimumNanos) {}

    // Attachment is null until the journey is built; tail is null unless an earlier request offered one.
    public record Progress(Stage stage, NavigationPageId spatialPage, long spatialOrdinal, int spatialOffset,
            int examinedMarkers, int queuedMarkers, int legalConnectors, int workUsed,
            Double journeyCost, Long terminalPassage, Attachment attachment, RoadTail.Use tail, RouteGuarantee guarantee, SelectionProgress selection) {}

    public static final class ReusableRoute {
        private final DestinationKey destination;
        private final RouteWindow window;
        private final double cost;
        private final long terminal;
        private final Attachment attachment;
        private final RoadTail tail;
        private final RouteGuarantee guarantee;
        private final boolean minimum;

        private ReusableRoute(DestinationKey destination, RouteWindow window, double cost, long terminal, Attachment attachment,
                RoadTail tail, RouteGuarantee guarantee, boolean minimum) {
            this.destination = destination;
            this.window = window;
            this.cost = cost;
            this.terminal = terminal;
            this.attachment = attachment;
            this.tail = tail;
            this.guarantee = guarantee;
            this.minimum = minimum;
        }

        public DestinationKey destination() { return destination; }
        public RouteWindow window() { return window; }
        public boolean minimum() { return minimum; }
    }

    public sealed interface Result {
        record Ready(RouteWindow window) implements Result {}
        record Provisional(RouteWindow window) implements Result {}
        record AwaitingPhysical(Set<Key> pages) implements Result {}
        record AwaitingPaths(Set<PathAssetKey> assets) implements Result {}
        record Incomplete() implements Result {}
        record ResourceUnavailable() implements Result {}
        record NotApplicable(FallbackReason reason) implements Result {}
    }

    private static final int ROAD_LABEL_LIMIT = 40_000;
    private static final int ROAD_QUEUE_LIMIT = 80_000;
    private static final int SLICE_LIMIT = 2_048;
    private static final int CONNECTOR_QUANTUM = 384;
    private enum LocalPhase { PREVIEW, WALK, COMPARE }
    static final int MAX_JOURNEY_SEARCH_WORK = 1_000_000;

    private final PathGraphAccess assets;
    private final NavigationGraphAccess graph;
    private final DestinationKey destination;
    private final PositionTarget target;
    private final PathSearchContext context;
    private final PathAttachmentPolicy policy = PathAttachmentPolicy.DEFAULT;
    private final JourneyPassageValidation passageValidation;
    private final RoadDetour detour;
    private Set<PathPassage.Id> rejected = new HashSet<>();
    private PathGraphAccess.Asset.Available<PathCatalogue> catalogueLease;
    private PathCatalogue catalogue;
    private RoadIndex.Destination destinationIndex;
    private RoadDestinationCosts costs = RoadDestinationCosts.NONE;
    private RoadAttachmentDiscovery discovery;
    private List<ForwardRoadQuery.InteriorEntry> interiorEntries = List.of();
    private List<CompiledPathNetwork.Point> candidates;
    private final Map<CompiledPathNetwork.Point, Double> remainingCosts = new HashMap<>();
    private int costOffset;
    private List<CompiledPathNetwork.Point> previewMarkers;
    private boolean discovered, candidatesComplete, canPreview, previewing, previewAttempted;
    private boolean walksComplete;
    private Vec3 previewTargetEdge;
    private GuidanceJourney previewJourney;
    private GuidanceJourney.WindowBuilder previewWindow;
    private double feasibleCost = Double.POSITIVE_INFINITY;
    private LocalConnectorSearch local;
    private List<LocalConnectorSearch.Attachment> entries;
    private LocalConnectorSearch.Step.Found anchor;
    private ForwardRoadQuery query;
    private ForwardRoadQuery.Candidate candidate;
    private JourneyPassages passages;
    private GuidanceJourney journey;
    private GuidanceJourney.WindowBuilder window;
    private int examinedMarkers;
    private int totalWork, connectorWork;
    private int walkChecks, walkReuses;
    private long physicalSeedNodes;
    private volatile ReusableRoute reusableRoute;
    private ReusableRoute replay;
    private Optimality optimality = Optimality.UNPROVEN;
    private final long started = System.nanoTime();
    private Long firstUsableNanos, minimumNanos;
    private Stage stage = Stage.ARTIFACT;
    private Double journeyCost;
    private Long terminalPassage;
    private Attachment attachment;
    private RouteGuarantee guarantee;
    private RoadTail offered;
    private RoadTail.Use tailUse;
    private volatile RoadTail selectedTail;

    private final NavigationWorkLeases worker = new NavigationWorkLeases(this::release);

    private void release() throws IOException {
        try (var catalogue = catalogueLease; var search = query; var connector = local; var output = passages; var bypass = detour) {
            // The worker has finished using the catalogue and passage file.
        }
    }

    public PathJourneyPlanner(PathGraphAccess assets, NavigationGraphAccess graph, PositionRegion target, Vec3 origin,
            boolean climbing, NavigationSeedGeometry seed, CompiledMovementPlan boundary, Set<BlockPos> blocked) {
        this(assets, graph, DestinationKey.of(target), target.target(), origin, climbing, seed, boundary, blocked);
    }

    public PathJourneyPlanner(PathGraphAccess assets, NavigationGraphAccess graph, DestinationKey destination, Vec3 origin,
            boolean climbing, NavigationSeedGeometry seed, CompiledMovementPlan boundary, Set<BlockPos> blocked) {
        this(assets, graph, destination, null, origin, climbing, seed, boundary, blocked);
    }

    public PathJourneyPlanner(PathGraphAccess assets, NavigationGraphAccess graph, DestinationKey destination,
            PositionTarget target, Vec3 origin, boolean climbing, NavigationSeedGeometry seed, CompiledMovementPlan boundary,
            Set<BlockPos> blocked) {
        this.assets = assets;
        this.graph = graph;
        context = new PathSearchContext(origin, climbing, blocked, seed, boundary);
        discovery = new RoadAttachmentDiscovery(assets, graph, context, policy);
        this.destination = java.util.Objects.requireNonNull(destination);
        this.target = target;
        passageValidation = new JourneyPassageValidation(assets, context);
        detour = new RoadDetour(graph, context);
    }

    public void reuse(ReusableRoute route) {
        if (totalWork != 0 || !destination.equals(route.destination) || !context.origin().equals(route.window.route().waypoints().getFirst()))
            throw new IllegalArgumentException("Cached route has a different origin or destination");
        reusableRoute = replay = route;
        journeyCost = route.cost;
        terminalPassage = route.terminal;
        attachment = route.attachment;
        guarantee = route.guarantee;
        selectedTail = route.tail;
        tailUse = RoadTail.Use.REUSED;
        if (route.minimum) {
            candidatesComplete = true;
            discovery = null;
        } else {
            previewAttempted = true;
            if (route.guarantee == RouteGuarantee.FULLY_VALIDATED) feasibleCost = route.cost;
        }
    }

    public ReusableRoute reusableRoute() { return reusableRoute; }

    public void allowProvisionalRoute() { canPreview = true; }

    // Offers the road tail of an earlier request; the new pose still needs its own local attachment to reach it.
    public boolean reuse(RoadTail tail) {
        // This planner has no destination policy cursor to continue a partial tail.
        if (totalWork != 0 || !tail.matches(destination, context.blocked()) || tail.guarantee() != RouteGuarantee.FULLY_VALIDATED)
            return false;
        offered = tail;
        tailUse = RoadTail.Use.OFFERED;
        return true;
    }

    // The selected road tail, readable while the worker plans; null until selection or after a blocked passage.
    public RoadTail tail() { return selectedTail; }

    public Result advance(int budget, RouteWindow previous) throws IOException {
        return advance(budget, previous, NavigationDeadline.countOnly());
    }

    public Result advance(int budget, RouteWindow previous, NavigationDeadline deadline) throws IOException {
        if (replay != null) {
            stage = Stage.WINDOW;
            firstUsableNanos = System.nanoTime() - started;
            if (replay.minimum) {
                minimumNanos = firstUsableNanos;
                optimality = Optimality.MINIMUM_WITHIN_POLICY;
                return new Result.Ready(replay.window);
            }
            var window = replay.window;
            replay = null;
            return new Result.Provisional(window);
        }
        int slice = Math.min(budget, SLICE_LIMIT);
        if (journey != null) return advanceWindow(previous, new PathWork(slice, deadline));
        slice = Math.min(slice, MAX_JOURNEY_SEARCH_WORK - totalWork);
        if (slice <= 0) return limited();

        var work = new PathWork(slice, deadline);
        int previousMarkers = examinedMarkers;
        try {
            var planning = advanceSearch(work);
            if (planning instanceof Result.ResourceUnavailable) return limited();
            if (planning != null) return planning;
            return advanceWindow(previous, work);
        } finally {
            totalWork += slice - work.remaining();
            if (discovery != null) examinedMarkers = discovery.examinedMarkers();
            if (examinedMarkers != previousMarkers)
                PerformanceRegistry.shared.add(PerformanceCounter.NAVIGATION_ROAD_MARKERS_EXAMINED, examinedMarkers - previousMarkers);
        }
    }

    private Result advanceSearch(PathWork work) throws IOException {
        if (!work.available()) return new Result.Incomplete();
        if (detour.active()) {
            var pending = detour.advance(work);
            if (pending != null) return pending;
            if (detour.replacement() != null && query != null) {
                query.close();
                query = null;
            }
        }
        if (!assets.hasCatalogue()) return fallback(FallbackReason.EMPTY_NETWORK);
        if (assets.pagedRoads()) {
            if (destinationIndex == null) {
                var key = new RoadAssetKey.Destination(destination);
                try (var lease = RoadPages.acquire(assets, key, work.checkpoint())) {
                    if (lease == null) return await(key);
                    if (lease.value() instanceof RoadIndex.Absent) return fallback(FallbackReason.UNMATCHED_DESTINATION);
                    if (!(lease.value() instanceof RoadIndex.Destination index)) throw new IOException("Invalid destination page");
                    destinationIndex = index;
                    costs = RoadDestinationCosts.of(assets, destination, index);
                }
            }
        } else if (catalogue == null) {
            switch (assets.catalogue(work.checkpoint())) {
                case PathGraphAccess.Asset.Missing ignored -> { return await(new PathAssetKey.Catalogue()); }
                case PathGraphAccess.Asset.Failed(var failure) -> throw new IOException("Path catalogue failed", failure);
                case PathGraphAccess.Asset.Available<PathCatalogue> loaded -> {
                    catalogueLease = loaded;
                    catalogue = loaded.value();
                }
            }
        }
        if (catalogue != null) {
            if (catalogue.points().isEmpty()) return fallback(FallbackReason.EMPTY_NETWORK);
            if (!catalogue.hasDestination(destination)) return fallback(FallbackReason.UNMATCHED_DESTINATION);
        }

        if (entries == null) {
            stage = Stage.ATTACHMENT;
            try (var ignored = PerformanceTimer.start(PerformanceStage.NAVIGATION_ROAD_ATTACHMENT)) {
                var group = prepareEntries(work);
                if (group != null) return group;
            }
        }
        if (candidate == null) {
            stage = Stage.ROAD_QUERY;
            journeyCost = null;
            terminalPassage = null;
            if (query == null) {
                if (anchor == null && !previewing) {
                    var pending = discovery.resolveInteriors(entries, work);
                    if (pending != null) return pending;
                    interiorEntries = discovery.interiorEntries();
                }
                var starts = entries.stream().filter(entry -> discovery.isMarker(entry.point())).toList();
                boolean tryReuse = previewing || anchor != null && canPreview && !previewAttempted;
                var reused = tryReuse && offered != null ? offered.select(starts, interiorEntries) : null;
                if (offered != null && tailUse == RoadTail.Use.OFFERED)
                    tailUse = reused == null ? RoadTail.Use.UNMATCHED : RoadTail.Use.REUSED;
                if (reused != null) {
                    previewing = true;
                    candidate = reused;
                } else {
                    query = new ForwardRoadQuery(catalogue, assets, destination, starts, interiorEntries,
                        rejected, context.blocked(), ROAD_LABEL_LIMIT, ROAD_QUEUE_LIMIT, costs, target, detour);
                }
                offered = null;
            }
            var step = candidate != null ? ForwardRoadQuery.Step.FOUND : queryStep(work);
            switch (step) {
                case INCOMPLETE -> { return new Result.Incomplete(); }
                case MISSING -> { return new Result.AwaitingPaths(query.requestedPages(work.checkpoint())); }
                case UNREACHABLE -> {
                    query.close();
                    query = null;
                    if (previewing) return finishPreview();
                    if (detour.begin()) return new Result.Incomplete();
                    return fallback(FallbackReason.NO_ALLOWED_TAIL);
                }
                case FOUND -> {
                    if (query != null) candidate = query.takeCandidate();
                    passages = candidate.itinerary();
                    journeyCost = candidate.cost();
                    terminalPassage = candidate.terminal();
                    query = null;
                }
            }
        }
        if (previewJourney != null) return emitPreview(work);
        stage = Stage.PASSAGE;
        boolean windowFirst = previewing || canPreview && !previewAttempted;
        try (var ignored = PerformanceTimer.start(PerformanceStage.NAVIGATION_ROAD_PASSAGE)) {
            long requiredSegments = windowFirst ? RouteWindowBuilder.WINDOW_SEGMENTS : Long.MAX_VALUE;
            var validation = passageValidation.advance(passages, detour, work, requiredSegments, this::rejectPassage);
            if (validation != null) return validation;
        }
        var connector = anchor == null ? local.extract(candidate.entry(), work) : anchor;
        return switch (connector) {
            case LocalConnectorSearch.Step.Found(var route, var ignored) -> {
                attachment = passages.get(0).firstPiece() > 0 ? Attachment.INTERIOR
                    : anchor != null ? Attachment.ORIGIN_MARKER : Attachment.LOCAL_CONNECTOR;
                guarantee = passageValidation.complete(passages) ? RouteGuarantee.FULLY_VALIDATED : RouteGuarantee.PREFIX_VALIDATED;
                if (windowFirst && (previewing || guarantee == RouteGuarantee.PREFIX_VALIDATED)) {
                    if (passageValidation.complete(passages)) feasibleCost = candidate.cost();
                    previewJourney = new GuidanceJourney(route, passages, detour.replacement());
                    previewWindow = previewJourney.new WindowBuilder(null);
                    yield emitPreview(work);
                }
                if (detour.replacement() == null)
                    selectedTail = RoadTail.capture(destination, context.blocked(), passages, RouteGuarantee.FULLY_VALIDATED);
                journey = new GuidanceJourney(route, passages, detour.replacement());
                if (local != null) {
                    walkChecks = local.walkChecks();
                    walkReuses = local.walkReuses();
                    physicalSeedNodes = local.physicalSeedNodes();
                    local.close();
                }
                local = null;
                examinedMarkers = discovery.examinedMarkers();
                discovery = null;
                candidates = null;
                remainingCosts.clear();
                previewMarkers = null;
                entries = null;
                interiorEntries = List.of();
                anchor = null;
                candidate = null;
                rejected = null;
                catalogue = null;
                destinationIndex = null;
                costs = RoadDestinationCosts.NONE;
                if (catalogueLease != null) catalogueLease.close();
                catalogueLease = null;
                optimality = Optimality.MINIMUM_WITHIN_POLICY;
                minimumNanos = System.nanoTime() - started;
                yield null;
            }
            case LocalConnectorSearch.Step.LimitReached ignored -> new Result.ResourceUnavailable();
            case LocalConnectorSearch.Step.Incomplete ignored -> new Result.Incomplete();
            default -> throw new IllegalStateException("Unexpected local connector reconstruction state");
        };
    }

    private Result emitPreview(PathWork work) throws IOException {
        var ready = previewWindow.advance(assets, work);
        if (ready == null) return previewWindow.awaiting() == null ? new Result.Incomplete() : new Result.AwaitingPaths(previewWindow.awaiting());
        if (passageValidation.complete(passages) && detour.replacement() == null)
            selectedTail = RoadTail.capture(destination, context.blocked(), passages, RouteGuarantee.FULLY_VALIDATED);
        firstUsableNanos = System.nanoTime() - started;
        remember(ready, false);
        previewWindow = null;
        previewJourney = null;
        previewAttempted = true;
        if (previewing) finishPreview();
        return new Result.Provisional(ready);
    }

    private Result finishPreview() throws IOException {
        previewing = false;
        previewAttempted = true;
        if (candidate != null) discardCandidate();
        entries = anchor == null ? null : discovery.exact().entries();
        return new Result.Incomplete();
    }

    private Result limited() {
        optimality = Optimality.RESOURCE_LIMITED;
        return new Result.ResourceUnavailable();
    }

    private ForwardRoadQuery.Step queryStep(PathWork work) throws IOException {
        try (var ignored = PerformanceTimer.start(PerformanceStage.NAVIGATION_ROAD_QUERY)) {
            return query.advance(work);
        }
    }

    private Result prepareEntries(PathWork work) throws IOException {
        if (!discovered) {
            var pending = discovery.initial(catalogue, destinationIndex, work);
            if (pending != null) return pending;
            discovered = true;
            var exact = discovery.exact();
            if (exact != null) {
                entries = exact.entries();
                anchor = exact.connector();
                interiorEntries = discovery.interiorEntries();
                candidatesComplete = true;
                return null;
            }
            local = new LocalConnectorSearch(graph, context, policy);
            if (canPreview && target != null && !context.climbing() && offered == null)
                previewTargetEdge = discovery.nearbyTargetEdge(target);
        }

        while (true) {
            if (canPreview && !previewAttempted && assets.pagedRoads() && (previewTargetEdge != null || discovery.markers() > 0)) {
                if (previewMarkers == null) {
                    if (previewTargetEdge != null) {
                        var pending = discovery.collectToward(previewTargetEdge, work);
                        if (pending != null) return pending;
                    }
                    previewMarkers = discovery.previewMarkers(previewTargetEdge != null ? target : null);
                }
                if (!previewMarkers.isEmpty()) {
                    var result = advanceLocal(work, previewMarkers, LocalPhase.PREVIEW);
                    if (!(result instanceof LocalConnectorSearch.Step.Complete(var direct, var ignored))) return pending(result);
                    if (!direct.isEmpty()) {
                        entries = direct;
                        previewing = true;
                        return null;
                    }
                }
                previewAttempted = true;
            }

            if (candidatesComplete) break;
            var pending = discovery.collect(work);
            if (pending != null) return pending;
            candidates = discovery.candidates();
            candidatesComplete = true;
        }
        if (candidates.isEmpty()) return fallback(FallbackReason.NO_LOCAL_CONNECTOR);

        if (!walksComplete) {
            var walked = advanceLocal(work, candidates, LocalPhase.WALK);
            if (!(walked instanceof LocalConnectorSearch.Step.Complete)) return pending(walked);
            walksComplete = true;
        }
        if (Double.isFinite(feasibleCost)) {
            while (costOffset < candidates.size() && work.take()) {
                var point = candidates.get(costOffset++);
                double remaining = 0;
                if (target != null) {
                    var position = point.position();
                    remaining = RoutedCostChecks.distanceLowerBound(target.distanceTo(position.x, position.y, position.z), feasibleCost);
                }
                if (costs.indexed() && discovery.isMarker(point) && !discovery.hasInterior(point)
                        && costs.lookup(point.id(), work.checkpoint()) instanceof RoadDestinationCosts.Lookup.Known(var hint))
                    remaining = Math.max(remaining, RoutedCostChecks.reverseLowerBound(hint.cost(), feasibleCost, costs.records()));
                remainingCosts.put(point, remaining);
            }
            if (costOffset < candidates.size()) return new Result.Incomplete();
        }
        var result = advanceLocal(work, candidates, LocalPhase.COMPARE);
        if (!(result instanceof LocalConnectorSearch.Step.Complete(var attachments, var ignored))) return pending(result);
        if (attachments.isEmpty()) return fallback(FallbackReason.NO_LOCAL_CONNECTOR);
        entries = attachments;
        return null;
    }

    private LocalConnectorSearch.Step advanceLocal(PathWork work, List<CompiledPathNetwork.Point> points, LocalPhase phase)
            throws IOException {
        if (!work.available()) return new LocalConnectorSearch.Step.Incomplete();
        int remaining = policy.cumulativeWork() - connectorWork;
        if (remaining <= 0) return new LocalConnectorSearch.Step.LimitReached();
        int budget = Math.min(CONNECTOR_QUANTUM, Math.min(remaining, work.remaining()));
        int reuses = local.walkReuses();
        var localWork = work.slice(budget);
        try {
            return switch (phase) {
                case PREVIEW -> previewTargetEdge != null ? local.previewWalks(points, localWork)
                    : local.advance(points, localWork, true, Double.POSITIVE_INFINITY);
                case WALK -> local.advanceWalks(points, localWork, false);
                case COMPARE -> local.advance(points, localWork, false, feasibleCost, remainingCosts);
            };
        } finally {
            int used = budget - localWork.remaining();
            connectorWork += used;
            if (used != 0) {
                PerformanceRegistry.shared.add(PerformanceCounter.NAVIGATION_ROAD_CONNECTOR_WORK, used);
                if (phase == LocalPhase.COMPARE) PerformanceRegistry.shared.add(PerformanceCounter.NAVIGATION_ROAD_RANKING_WORK, used);
            }
            if (local.walkReuses() != reuses)
                PerformanceRegistry.shared.add(PerformanceCounter.NAVIGATION_WALK_CHECK_REUSES, local.walkReuses() - reuses);
        }
    }

    private static Result pending(LocalConnectorSearch.Step step) {
        return switch (step) {
            case LocalConnectorSearch.Step.AwaitingPage(var pages) -> new Result.AwaitingPhysical(pages);
            case LocalConnectorSearch.Step.Incomplete ignored -> new Result.Incomplete();
            case LocalConnectorSearch.Step.LimitReached ignored -> new Result.ResourceUnavailable();
            default -> throw new IllegalStateException("Unexpected local attachment state");
        };
    }

    private Result rejectPassage(PathPassage passage) throws IOException {
        if (previewing) {
            if (tailUse == RoadTail.Use.REUSED) tailUse = RoadTail.Use.INVALIDATED;
            return finishPreview();
        }
        selectedTail = null;
        reusableRoute = null;
        if (tailUse == RoadTail.Use.REUSED) tailUse = RoadTail.Use.INVALIDATED;
        if (journey != null) return fallback(FallbackReason.NO_ALLOWED_TAIL);
        rejected.add(passage.id());
        detour.begin(passage);
        discardCandidate();
        return new Result.Incomplete();
    }

    private void discardCandidate() throws IOException {
        passages.close();
        passages = null;
        candidate = null;
        passageValidation.reset();
    }

    private Result advanceWindow(RouteWindow previous, PathWork work) throws IOException {
        if (previous != null) {
            stage = Stage.PASSAGE;
            try (var ignored = PerformanceTimer.start(PerformanceStage.NAVIGATION_ROAD_PASSAGE)) {
                long requiredSegments = Math.addExact(previous.startSegment(),
                    previous.route().segments().size() + RouteWindowBuilder.WINDOW_SEGMENTS);
                var validation = passageValidation.advance(passages, detour, work, requiredSegments, this::rejectPassage);
                if (validation != null) return validation;
            }
        }
        stage = Stage.WINDOW;
        try (var ignored = PerformanceTimer.start(PerformanceStage.NAVIGATION_ROAD_WINDOW)) {
            if (window == null) window = journey.new WindowBuilder(previous);
            var ready = window.advance(assets, work);
            if (ready == null) return window.awaiting() != null ? new Result.AwaitingPaths(window.awaiting()) : new Result.Incomplete();
            window = null;
            if (firstUsableNanos == null) firstUsableNanos = System.nanoTime() - started;
            if (previous == null) remember(ready, ready.last() && optimality == Optimality.MINIMUM_WITHIN_POLICY);
            return new Result.Ready(ready);
        }
    }

    private void remember(RouteWindow window, boolean minimum) {
        if (detour.replacement() == null)
            reusableRoute = new ReusableRoute(destination, window, journeyCost, terminalPassage, attachment,
                selectedTail, guarantee, minimum);
    }

    private static Result await(PathAssetKey asset) { return new Result.AwaitingPaths(Set.of(asset)); }
    private static Result fallback(FallbackReason reason) { return new Result.NotApplicable(reason); }

    public Progress progress() {
        return new Progress(stage, discovery == null ? null : discovery.page(), discovery == null ? 0 : discovery.ordinal(),
            discovery == null ? 0 : discovery.offset(), examinedMarkers,
            discovery == null ? 0 : discovery.markers(), (entries == null ? 0 : entries.size()) + interiorEntries.size(), totalWork,
            journeyCost, terminalPassage, attachment, tailUse, guarantee,
            new SelectionProgress(local == null ? walkChecks : local.walkChecks(), local == null ? walkReuses : local.walkReuses(),
                local == null ? physicalSeedNodes : local.physicalSeedNodes(), connectorWork, candidatesComplete, optimality, firstUsableNanos, minimumNanos));
    }

    public long retainedUnits() {
        long units = 1L + detour.retainedUnits() + remainingCosts.size();
        if (rejected != null) units += rejected.size();
        units += interiorEntries.size();
        if (discovery != null) units += discovery.retainedUnits();
        if (candidates != null) units += candidates.size();
        if (previewMarkers != null) units += previewMarkers.size();
        if (previewJourney != null) units += previewJourney.retainedUnits();
        if (previewWindow != null) units += previewWindow.retainedUnits();
        if (entries != null) units += entries.size();
        if (destinationIndex != null) units += destinationIndex.retainedUnits();
        units += costs.retainedUnits();
        if (query != null) units += query.retainedUnits();
        if (passages != null) units++;
        if (local != null) units += local.retainedUnits();
        if (journey != null) units += journey.retainedUnits();
        if (window != null) units += window.retainedUnits();
        return units;
    }

    public CompletableFuture<Void> retire() { return worker.retire(); }
    public CompletableFuture<Void> retire(java.util.concurrent.Executor disposal) { return worker.retire(disposal); }

    public Runnable retainWork() { return worker.retain(); }
}
