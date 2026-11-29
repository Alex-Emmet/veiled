package net.methanium.veiled.infrastructure.navigation.path;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.debug.performance.PerformanceCounter;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.debug.performance.PerformanceTimer;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedValidator;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNodeKind;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGraphAccess;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageLookup;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationPage.Key;
import net.methanium.veiled.infrastructure.navigation.search.NavigationRoute;
import net.methanium.veiled.infrastructure.navigation.search.NavigationWorkLeases;
import net.methanium.veiled.infrastructure.navigation.search.RouteWindow;
import net.methanium.veiled.infrastructure.navigation.search.RouteWindowBuilder;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.model.position.PositionTarget;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

public final class PathJourneyPlanner {
    public enum FallbackReason { EMPTY_NETWORK, UNMATCHED_DESTINATION, NO_ALLOWED_TAIL, NO_LOCAL_CONNECTOR }
    public enum Stage { ARTIFACT, ATTACHMENT, ROAD_QUERY, PASSAGE, WINDOW }

    public record Progress(Stage stage, NavigationPageId spatialPage, long spatialOrdinal, int spatialOffset,
            int examinedMarkers, int batchNumber, int queuedMarkers, int legalConnectors, int workUsed,
            Double journeyCost, Long terminalPassage) {}

    public sealed interface Result {
        record Ready(RouteWindow window) implements Result {}
        record AwaitingPhysical(Set<Key> pages) implements Result {}
        record AwaitingPaths(Set<PathAssetKey> assets) implements Result {}
        record Incomplete() implements Result {}
        record ResourceUnavailable() implements Result {}
        record NotApplicable(FallbackReason reason) implements Result {}
    }

    private static final int ROAD_LABEL_LIMIT = 40_000;
    private static final int RETAINED_MARKER_LIMIT = 40_000;
    private static final int ROAD_QUEUE_LIMIT = 80_000;
    private static final int SLICE_LIMIT = 2_048;
    static final int MAX_JOURNEY_SEARCH_WORK = 1_000_000;

    private final PathGraphAccess assets;
    private final NavigationGraphAccess graph;
    private final DestinationKey destination;
    private final PositionTarget target;
    private final PathSearchContext context;
    private final PathAttachmentPolicy policy = PathAttachmentPolicy.DEFAULT;
    private final PathPassage.Gate gate;
    private final RoadDetour detour;
    private Set<PathPassage.Id> rejected = new HashSet<>();
    private PathGraphAccess.Asset.Available<PathCatalogue> catalogueLease;
    private PathCatalogue catalogue;
    private RoadIndex.Destination destinationIndex;
    private boolean pagedAnchorChecked, anchorSeedChecked;
    private List<LocalConnectorSearch.Attachment> pagedAnchors;
    private Set<BlockPos> anchorPortals;
    private List<ForwardRoadQuery.InteriorEntry> interiorEntries = new ArrayList<>();
    private RoadInteriorSearch interiors;
    private boolean interiorsChecked, interiorsOffered;
    private Set<CompiledPathNetwork.Point> interiorTargets = Set.of();
    private SpatialRoadPages spatial;
    private Iterator<CompiledPathNetwork.Point> nearby;
    private PriorityQueue<CompiledPathNetwork.Point> nearest;
    private boolean discovered, retentionLimitReached, batchComplete, batchExhausted, roadQueryExhausted;
    private List<CompiledPathNetwork.Point> batch;
    private LocalConnectorSearch local;
    private List<LocalConnectorSearch.Attachment> entries;
    private LocalConnectorSearch.Step.Found anchor;
    private ForwardRoadQuery query;
    private ForwardRoadQuery.Candidate candidate;
    private JourneyPassages passages;
    private GuidanceJourney journey;
    private GuidanceJourney.WindowBuilder window;
    private long validationOffset, validatedSegments;
    private int examinedMarkers, batchNumber;
    private int totalWork, connectorWork;
    private RoadAttachmentRanking ranking;
    private boolean comparedEntries;
    private double incumbent = Double.POSITIVE_INFINITY;
    private boolean reachedLocalEntry;
    private Stage stage = Stage.ARTIFACT;
    private Double journeyCost;
    private Long terminalPassage;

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
        this.destination = java.util.Objects.requireNonNull(destination);
        this.target = target;
        gate = new PathPassage.Gate(assets, context);
        detour = new RoadDetour(graph, context);
        spatial = new SpatialRoadPages(assets, origin, policy);
        nearest = new PriorityQueue<>(Comparator
            .comparingDouble((CompiledPathNetwork.Point point) -> point.position().distanceToSqr(origin))
            .thenComparing(CompiledPathNetwork.Point::id));
    }

    public Result advance(int budget, RouteWindow previous) throws IOException {
        int slice = Math.min(budget, SLICE_LIMIT);
        if (journey != null) return advanceWindow(previous, new PathWork(slice));
        slice = Math.min(slice, MAX_JOURNEY_SEARCH_WORK - totalWork);
        if (slice <= 0) return new Result.ResourceUnavailable();

        var work = new PathWork(slice);
        int previousMarkers = examinedMarkers;
        try {
            var planning = advanceSearch(work);
            if (planning != null) return planning;
            return advanceWindow(previous, work);
        } finally {
            totalWork += slice - work.remaining();
            if (examinedMarkers != previousMarkers)
                PerformanceRegistry.shared.add(PerformanceCounter.NAVIGATION_ROAD_MARKERS_EXAMINED, examinedMarkers - previousMarkers);
        }
    }

    private Result advanceSearch(PathWork work) throws IOException {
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
                try (var lease = RoadPages.acquire(assets, key)) {
                    if (lease == null) return await(key);
                    if (lease.value() instanceof RoadIndex.Absent) return fallback(FallbackReason.UNMATCHED_DESTINATION);
                    if (!(lease.value() instanceof RoadIndex.Destination index)) throw new IOException("Invalid destination page");
                    destinationIndex = index;
                }
            }
        } else if (catalogue == null) {
            switch (assets.catalogue()) {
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
        if (roadQueryExhausted) return refineEntries(work);
        if (candidate == null) {
            stage = Stage.ROAD_QUERY;
            journeyCost = null;
            terminalPassage = null;
            if (query == null) {
                if (interiors != null && anchor == null) {
                    try (var ignored = PerformanceTimer.start(PerformanceStage.NAVIGATION_ROAD_ATTACHMENT)) {
                        var pending = interiors.resolve(entries, false, incumbent, work);
                        if (pending != null) return pending;
                    }
                    interiorEntries = interiors.entries();
                }
                var markers = entries.stream().filter(entry -> !interiorTargets.contains(entry.point())).toList();
                query = new ForwardRoadQuery(catalogue, assets, destination, markers, interiorEntries,
                    rejected, context.blocked(), ROAD_LABEL_LIMIT, ROAD_QUEUE_LIMIT, destinationIndex, target, detour);
            }
            ForwardRoadQuery.Step step;
            try (var ignored = PerformanceTimer.start(PerformanceStage.NAVIGATION_ROAD_QUERY)) {
                step = query.advance(work);
            }
            switch (step) {
                case INCOMPLETE -> { return new Result.Incomplete(); }
                case MISSING -> { return new Result.AwaitingPaths(query.requestedPages()); }
                case UNREACHABLE -> {
                    if (detour.begin()) return new Result.Incomplete();
                    if (anchor != null) return fallback(FallbackReason.NO_ALLOWED_TAIL);
                    if (batchComplete && batchExhausted) return widen();
                    query.close();
                    query = null;
                    roadQueryExhausted = true;
                    return refineEntries(work);
                }
                case FOUND -> {
                    candidate = query.takeCandidate();
                    passages = candidate.itinerary();
                    journeyCost = candidate.cost();
                    terminalPassage = candidate.terminal();
                    query = null;
                }
            }
        }
        stage = Stage.PASSAGE;
        try (var ignored = PerformanceTimer.start(PerformanceStage.NAVIGATION_ROAD_PASSAGE)) {
            long requiredSegments = assets.pagedRoads() ? RouteWindowBuilder.WINDOW_SEGMENTS : Long.MAX_VALUE;
            var validation = validatePassages(work, requiredSegments);
            if (validation != null) return validation;
        }
        var improvement = improveAttachment(work);
        if (improvement != null) return improvement;
        var attachment = anchor == null ? local.extract(candidate.entry().point().binding(), work) : anchor;
        return switch (attachment) {
            case LocalConnectorSearch.Step.Found(var route, var ignored) -> {
                journey = new GuidanceJourney(route, passages, detour.replacement());
                if (local != null) local.close();
                local = null;
                nearest = null;
                spatial = null;
                batch = null;
                entries = null;
                interiorEntries = null;
                interiors = null;
                interiorTargets = Set.of();
                anchor = null;
                candidate = null;
                rejected = null;
                catalogue = null;
                destinationIndex = null;
                if (catalogueLease != null) catalogueLease.close();
                catalogueLease = null;
                yield null;
            }
            case LocalConnectorSearch.Step.LimitReached ignored -> new Result.ResourceUnavailable();
            case LocalConnectorSearch.Step.Incomplete ignored -> new Result.Incomplete();
            default -> throw new IllegalStateException("Unexpected local connector reconstruction state");
        };
    }

    private Result prepareEntries(PathWork work) throws IOException {
        if (!discovered) {
            if (assets.pagedRoads()) {
                var result = collectPagedEntries(work);
                if (result != null || entries != null) return result;
            } else {
                if (nearby == null) {
                    var exact = exactAnchor();
                    if (exact != null || entries != null) return exact;
                    var origin = context.origin();
                    nearby = catalogue.nearby(origin, policy.horizontal(), policy.vertical());
                }
                while (nearby.hasNext() && work.take()) {
                    if (!addNearby(nearby.next())) return new Result.ResourceUnavailable();
                }
                if (nearby.hasNext()) return new Result.Incomplete();
                nearby = null;
            }
            discovered = true;
            local = new LocalConnectorSearch(graph, context, policy);
        }
        if (batch == null) {
            batch = new ArrayList<>(policy.batchSize());
            if (!interiorsOffered && interiors != null && !interiorTargets.isEmpty()) {
                batch.addAll(interiors.targets());
                interiorsOffered = true;
                while (batch.size() < policy.batchSize() && !nearest.isEmpty()) batch.add(nearest.remove());
                batch.sort(Comparator.comparingDouble(point -> point.position().distanceToSqr(context.origin())));
            }
            batchNumber++;
        }
        var pending = collectBatch(work, true);
        if (pending != null) return pending;
        if (batch.isEmpty()) return fallback(
            reachedLocalEntry ? FallbackReason.NO_ALLOWED_TAIL : FallbackReason.NO_LOCAL_CONNECTOR);

        return advanceAttachments(work, true);
    }

    private Result collectBatch(PathWork work, boolean first) throws IOException {
        int size = batch.size();
        var pending = spatial.collect(batch, nearest, first, work,
            point -> addNearby(point) ? null : new Result.ResourceUnavailable());
        if (pending == null && first && destinationIndex != null && !destinationIndex.hints().isEmpty()) {
            while (batch.size() < policy.batchSize() && !nearest.isEmpty()) batch.add(nearest.remove());
        }
        if (batch.size() != size) batchExhausted = false;
        batchComplete = batch.size() == policy.batchSize() || spatial.page() == null && nearest.isEmpty();
        return pending;
    }

    private Result improveAttachment(PathWork work) throws IOException {
        if (comparedEntries || anchor != null || destinationIndex == null || destinationIndex.hints().isEmpty()) return null;
        if (ranking == null) {
            ranking = RoadAttachmentRanking.start(context.origin(), batch, entries, interiorTargets, destinationIndex, candidate.cost());
            if (ranking == null) {
                comparedEntries = true;
                return null;
            }
        }
        LocalConnectorSearch.Step result;
        try (var ignored = PerformanceTimer.start(PerformanceStage.NAVIGATION_ROAD_ATTACHMENT)) {
            result = ranking.advance(local, work);
        }
        if (result instanceof LocalConnectorSearch.Step.Incomplete) return new Result.Incomplete();

        comparedEntries = true;
        ranking = null;
        if (!(result instanceof LocalConnectorSearch.Step.Complete(var additional, var exhausted)) || additional.isEmpty()) return null;
        var expanded = new ArrayList<>(entries);
        expanded.addAll(additional);
        entries = List.copyOf(expanded);
        incumbent = candidate.cost();
        if (interiors != null) interiors.resetResolution();
        discardCandidate();
        return new Result.Incomplete();
    }

    private Result refineEntries(PathWork work) throws IOException {
        stage = Stage.ATTACHMENT;
        try (var ignored = PerformanceTimer.start(PerformanceStage.NAVIGATION_ROAD_ATTACHMENT)) {
            if (!batchComplete) {
                var pending = collectBatch(work, false);
                if (pending != null) return pending;
            }
            if (batchExhausted) return widen();
            return advanceAttachments(work, false);
        }
    }

    private Result advanceAttachments(PathWork work, boolean first) throws IOException {
        return switch (advanceLocal(work, first)) {
            case LocalConnectorSearch.Step.Complete(var attachments, var exhausted) -> {
                batchExhausted = exhausted;
                if (first) {
                    if (attachments.isEmpty() && batchComplete) yield widen();
                    roadQueryExhausted = attachments.isEmpty();
                    reachedLocalEntry |= !roadQueryExhausted;
                    entries = attachments;
                    if (interiors != null) interiors.resetResolution();
                    yield null;
                }
                if (attachments.size() == entries.size()) yield widen();
                entries = attachments;
                if (interiors != null) interiors.resetResolution();
                reachedLocalEntry = true;
                roadQueryExhausted = false;
                yield new Result.Incomplete();
            }
            case LocalConnectorSearch.Step.AwaitingPage(var pages) -> new Result.AwaitingPhysical(pages);
            case LocalConnectorSearch.Step.Incomplete ignored -> new Result.Incomplete();
            case LocalConnectorSearch.Step.LimitReached ignored -> new Result.ResourceUnavailable();
            case LocalConnectorSearch.Step.Found ignored -> throw new IllegalStateException("Unexpected local attachment state");
        };
    }

    private LocalConnectorSearch.Step advanceLocal(PathWork work, boolean first) throws IOException {
        if (!work.available()) return new LocalConnectorSearch.Step.Incomplete();
        int remaining = policy.cumulativeWork() - connectorWork;
        if (remaining <= 0) return new LocalConnectorSearch.Step.LimitReached();
        int budget = Math.min(remaining, work.remaining());
        var localWork = new PathWork(budget);
        try {
            return local.advance(batch, localWork, first, Double.POSITIVE_INFINITY);
        } finally {
            int used = budget - localWork.remaining();
            connectorWork += used;
            work.spend(used);
            if (used != 0) PerformanceRegistry.shared.add(PerformanceCounter.NAVIGATION_ROAD_CONNECTOR_WORK, used);
        }
    }

    private Result widen() throws IOException {
        if (query != null) query.close();
        batch = null;
        entries = null;
        query = null;
        batchComplete = false;
        batchExhausted = false;
        roadQueryExhausted = false;
        incumbent = Double.POSITIVE_INFINITY;
        if (interiors != null) interiors.resetResolution();
        return new Result.Incomplete();
    }

    private boolean addNearby(CompiledPathNetwork.Point point) {
        examinedMarkers++;
        if (!hasDestinationTail(point.id())) return true;
        var origin = context.origin();
        var position = point.position();
        if (Math.abs(position.x - origin.x) > policy.horizontal() || Math.abs(position.z - origin.z) > policy.horizontal()
                || Math.abs(position.y - origin.y) > policy.vertical()) return true;
        return nearest.size() < RETAINED_MARKER_LIMIT && nearest.offer(point);
    }

    private boolean hasDestinationTail(java.util.UUID point) {
        return destinationIndex == null || destinationIndex.hints().isEmpty() || destinationIndex.hint(point) != null;
    }

    private Result collectPagedEntries(PathWork work) throws IOException {
        var origin = context.origin();
        var center = NavigationPageId.containing(origin);
        if (!pagedAnchorChecked) {
            if (!anchorSeedChecked) {
                var seed = new NavigationSeedValidator(origin, context.climbing(), context.seedGeometry(), context.boundary(),
                    context.blocked()).to(origin);
                anchorSeedChecked = true;
                if (seed != null) {
                    if (!context.climbing()) pagedAnchors = new ArrayList<>();
                    anchorPortals = Set.copyOf(seed.portals());
                }
            }
            var result = spatial.scan(center, work, this::readCenterMarker);
            if (result != null) return result;
            if (pagedAnchors != null && !pagedAnchors.isEmpty()) {
                entries = pagedAnchors;
                pagedAnchors = null;
                anchor = new LocalConnectorSearch.Step.Found(new NavigationRoute(List.of(origin), List.of()), anchorPortals);
                anchorPortals = null;
                return null;
            }
            pagedAnchors = null;
            pagedAnchorChecked = true;
        }
        if (!interiorsChecked) {
            if (interiors == null) interiors = new RoadInteriorSearch(assets, graph, context, destinationIndex, anchorPortals != null);
            var pending = interiors.scan(work, anchorPortals != null);
            if (pending != null) return pending;
            if (interiors.hasExact()) {
                pending = interiors.resolve(List.of(), true, Double.POSITIVE_INFINITY, work);
                if (pending != null) return pending;
                var exact = interiors.entries();
                if (interiors.eligibleExact()) {
                    entries = List.of();
                    interiorEntries = exact;
                    anchor = new LocalConnectorSearch.Step.Found(new NavigationRoute(List.of(origin), List.of()), anchorPortals);
                    return null;
                }
                interiors.resetResolution();
            }
            interiorsChecked = true;
            interiorTargets = interiors.targetSet();
            anchorPortals = null;
            if (retentionLimitReached) return new Result.ResourceUnavailable();
            spatial.begin(center);
        }
        return null;
    }

    private Result readCenterMarker(CompiledPathNetwork.Point point) throws IOException {
        if (pagedAnchors != null && point.position().equals(context.origin()) && hasDestinationTail(point.id())) {
            if (pagedAnchors.size() >= ROAD_LABEL_LIMIT) return new Result.ResourceUnavailable();
            var pending = loadAnchor(point, pagedAnchors);
            if (pending != null) return pending;
        }
        if (addNearby(point)) return null;
        if (pagedAnchors == null) return new Result.ResourceUnavailable();
        retentionLimitReached = true;
        return null;
    }

    private Result exactAnchor() throws IOException {
        var origin = context.origin();
        var points = catalogue.exact(origin);
        if (points.isEmpty() || context.climbing()) return null;
        var seed = new NavigationSeedValidator(origin, false, context.seedGeometry(), context.boundary(), context.blocked()).to(origin);
        if (seed == null) return null;
        if (points.size() > ROAD_LABEL_LIMIT) return new Result.ResourceUnavailable();

        var anchored = new ArrayList<LocalConnectorSearch.Attachment>(points.size());
        for (var point : points) {
            var result = loadAnchor(point, anchored);
            if (result != null) return result;
        }
        entries = anchored;
        anchor = new LocalConnectorSearch.Step.Found(new NavigationRoute(List.of(origin), List.of()), Set.copyOf(seed.portals()));
        return null;
    }

    private Result loadAnchor(CompiledPathNetwork.Point point, List<LocalConnectorSearch.Attachment> anchored)
            throws IOException {
        var binding = point.binding();
        var key = Key.nodes(binding.page(), binding.shard());
        switch (graph.acquire(key)) {
            case NavigationPageLookup.Missing ignored -> { return new Result.AwaitingPhysical(Set.of(key)); }
            case NavigationPageLookup.Absent ignored -> throw new IOException("Missing exact path marker page");
            case NavigationPageLookup.Failed(var id, var failure) -> throw new IOException("Exact path marker page failed: " + id, failure);
            case NavigationPageLookup.Available(var lease) -> {
                try (lease) {
                    int id = binding.localId();
                    if (id >= lease.nodeCount() || lease.node(id).geometry().kind() != NavigationNodeKind.GROUND
                            || !lease.node(id).geometry().position().equals(context.origin()))
                        throw new IOException("Exact path marker binding mismatch");
                    anchored.add(new LocalConnectorSearch.Attachment(point, 0));
                }
            }
        }
        return null;
    }

    private Result validatePassages(PathWork work, long requiredSegments) throws IOException {
        while (validatedSegments < requiredSegments && validationOffset < passages.size() && work.available()) {
            var passage = passages.get(validationOffset);
            var replacement = detour.replacement();
            if (replacement != null && replacement.replaces(passage)) {
                work.take();
                validatedSegments = Math.addExact(validatedSegments, replacement.route().segments().size());
                validationOffset++;
                continue;
            }
            if (passage.firstPiece() != 0) {
                work.take();
                validationOffset++;
                continue;
            }
            int before = work.remaining();
            long remaining = requiredSegments - validatedSegments;
            var availability = gate.check(passage, work, remaining);
            if (availability == PathPassage.Availability.INCOMPLETE && gate.segments() >= remaining) return null;
            if (work.remaining() == before) work.take();
            switch (availability) {
                case MISSING -> { return new Result.AwaitingPaths(passages.requestedGeometry(assets, validationOffset, gate.chunk())); }
                case INCOMPLETE -> { return new Result.Incomplete(); }
                case ALLOWED -> {
                    validatedSegments = Math.addExact(validatedSegments, gate.segments());
                    validationOffset++;
                }
                case BLOCKED -> {
                    if (journey != null) return fallback(FallbackReason.NO_ALLOWED_TAIL);
                    rejected.add(passage.id());
                    detour.begin(passage);
                    discardCandidate();
                    return new Result.Incomplete();
                }
            }
        }
        return validatedSegments >= requiredSegments || validationOffset == passages.size() ? null : new Result.Incomplete();
    }

    private void discardCandidate() throws IOException {
        passages.close();
        passages = null;
        candidate = null;
        validationOffset = 0;
        validatedSegments = 0;
    }

    private Result advanceWindow(RouteWindow previous, PathWork work) throws IOException {
        if (previous != null) {
            stage = Stage.PASSAGE;
            try (var ignored = PerformanceTimer.start(PerformanceStage.NAVIGATION_ROAD_PASSAGE)) {
                long requiredSegments = Math.addExact(previous.startSegment(),
                    previous.route().segments().size() + RouteWindowBuilder.WINDOW_SEGMENTS);
                var validation = validatePassages(work, requiredSegments);
                if (validation != null) return validation;
            }
        }
        stage = Stage.WINDOW;
        try (var ignored = PerformanceTimer.start(PerformanceStage.NAVIGATION_ROAD_WINDOW)) {
            if (window == null) window = journey.new WindowBuilder(previous);
            var ready = window.advance(assets, work);
            if (ready == null) return window.awaiting() != null ? new Result.AwaitingPaths(window.awaiting()) : new Result.Incomplete();
            window = null;
            return new Result.Ready(ready);
        }
    }

    private static Result await(PathAssetKey asset) { return new Result.AwaitingPaths(Set.of(asset)); }
    private static Result fallback(FallbackReason reason) { return new Result.NotApplicable(reason); }

    public Progress progress() {
        return new Progress(stage, spatial == null ? null : spatial.page(), spatial == null ? 0 : spatial.ordinal(),
            spatial == null ? 0 : spatial.offset(), examinedMarkers,
            batchNumber, nearest == null ? 0 : nearest.size(), (entries == null ? 0 : entries.size()) + (interiorEntries == null ? 0 : interiorEntries.size()), totalWork,
            journeyCost, terminalPassage);
    }

    public long retainedUnits() {
        long units = 1 + detour.retainedUnits();
        if (rejected != null) units += rejected.size();
        if (interiorEntries != null) units += interiorEntries.size();
        if (interiors != null) units += interiors.retainedUnits();
        if (ranking != null) units += ranking.retainedUnits();
        if (nearest != null) units += nearest.size();
        if (spatial != null) units += spatial.retainedUnits();
        if (batch != null) units += batch.size();
        if (entries != null) units += entries.size();
        if (pagedAnchors != null) units += pagedAnchors.size();
        if (destinationIndex != null) units += destinationIndex.retainedUnits();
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
