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
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedValidator;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNodeKind;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGoalCursor;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGraphAccess;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageLookup;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationPage.Key;
import net.methanium.veiled.infrastructure.navigation.search.NavigationRoute;
import net.methanium.veiled.infrastructure.navigation.search.NavigationWorkLeases;
import net.methanium.veiled.infrastructure.navigation.search.RouteWindow;
import net.methanium.veiled.map.model.position.PositionRegion;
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
    private static final int MAX_JOURNEY_SEARCH_WORK = 1_000_000;

    private final PathGraphAccess assets;
    private final NavigationGraphAccess graph;
    private final DestinationKey destination;
    private final PathSearchContext context;
    private final PathAttachmentPolicy policy = PathAttachmentPolicy.DEFAULT;
    private final PathPassage.Gate gate;
    private Set<PathPassage.Id> rejected = new HashSet<>();
    private PathGraphAccess.Asset.Available<PathCatalogue> catalogueLease;
    private PathCatalogue catalogue;
    private boolean destinationChecked, pagedAnchorChecked, anchorSeedChecked;
    private List<LocalConnectorSearch.Attachment> pagedAnchors;
    private Set<BlockPos> anchorPortals;
    private List<ForwardRoadQuery.InteriorEntry> interiorEntries = new ArrayList<>();
    private ForwardRoadQuery.InteriorEntry checkingInterior;
    private boolean foundInterior;
    private boolean interiorsChecked;
    private long interiorPage;
    private int interiorOffset;
    private NavigationGoalCursor spatial;
    private int spatialOffset;
    private long spatialOrdinal;
    private Iterator<CompiledPathNetwork.Point> nearby;
    private PriorityQueue<CompiledPathNetwork.Point> nearest;
    private boolean discovered, retentionLimitReached;
    private List<CompiledPathNetwork.Point> batch;
    private LocalConnectorSearch local;
    private List<LocalConnectorSearch.Attachment> entries;
    private LocalConnectorSearch.Step.Found anchor;
    private ForwardRoadQuery query;
    private ForwardRoadQuery.Candidate candidate;
    private JourneyPassages passages;
    private GuidanceJourney journey;
    private GuidanceJourney.WindowBuilder window;
    private long validationOffset;
    private int examinedMarkers, batchNumber;
    private int totalWork, connectorWork;
    private boolean reachedLocalEntry;
    private Stage stage = Stage.ARTIFACT;
    private Double journeyCost;
    private Long terminalPassage;

    private final NavigationWorkLeases worker = new NavigationWorkLeases(() -> {
        try (var catalogue = catalogueLease; var search = query; var connector = local; var output = passages) {
            // The worker has finished using the catalogue and passage file.
        }
    });

    public PathJourneyPlanner(PathGraphAccess assets, NavigationGraphAccess graph, PositionRegion target, Vec3 origin,
            boolean climbing, NavigationSeedGeometry seed, CompiledMovementPlan boundary, Set<BlockPos> blocked) {
        this(assets, graph, DestinationKey.of(target), origin, climbing, seed, boundary, blocked);
    }

    public PathJourneyPlanner(PathGraphAccess assets, NavigationGraphAccess graph, DestinationKey destination, Vec3 origin,
            boolean climbing, NavigationSeedGeometry seed, CompiledMovementPlan boundary, Set<BlockPos> blocked) {
        this.assets = assets;
        this.graph = graph;
        context = new PathSearchContext(origin, climbing, blocked, seed, boundary);
        this.destination = java.util.Objects.requireNonNull(destination);
        gate = new PathPassage.Gate(assets, context);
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
        try {
            var planning = advanceSearch(work);
            if (planning != null) return planning;
            return advanceWindow(previous, work);
        } finally {
            totalWork += slice - work.remaining();
        }
    }

    private Result advanceSearch(PathWork work) throws IOException {
        if (!assets.hasCatalogue()) return fallback(FallbackReason.EMPTY_NETWORK);
        if (assets.pagedRoads()) {
            if (!destinationChecked) {
                var key = new RoadAssetKey.Destination(destination);
                try (var lease = RoadPages.acquire(assets, key)) {
                    if (lease == null) return await(key);
                    if (lease.value() instanceof RoadIndex.Absent) return fallback(FallbackReason.UNMATCHED_DESTINATION);
                    if (!(lease.value() instanceof RoadIndex.Destination)) throw new IOException("Invalid destination page");
                    destinationChecked = true;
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
            var group = prepareEntries(work);
            if (group != null) return group;
            if (anchor != null) nearest = null;
        }
        if (candidate == null) {
            stage = Stage.ROAD_QUERY;
            journeyCost = null;
            terminalPassage = null;
            if (query == null) query = new ForwardRoadQuery(catalogue, assets, destination, entries, interiorEntries,
                rejected, context.blocked(), ROAD_LABEL_LIMIT, ROAD_QUEUE_LIMIT);
            switch (query.advance(work)) {
                case INCOMPLETE -> { return new Result.Incomplete(); }
                case MISSING -> { return await(query.awaiting()); }
                case UNREACHABLE -> {
                    if (anchor != null) return fallback(FallbackReason.NO_ALLOWED_TAIL);
                    return widen();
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
        var validation = validateCandidate(work);
        if (validation != null) return validation;

        var attachment = anchor == null ? local.extract(candidate.entry().point().binding(), work) : anchor;
        return switch (attachment) {
            case LocalConnectorSearch.Step.Found(var route, var ignored) -> {
                journey = new GuidanceJourney(route, passages);
                if (local != null) local.close();
                local = null;
                nearest = null;
                batch = null;
                entries = null;
                interiorEntries = null;
                anchor = null;
                candidate = null;
                rejected = null;
                catalogue = null;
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
            if (nearest.isEmpty()) return fallback(
                reachedLocalEntry ? FallbackReason.NO_ALLOWED_TAIL : FallbackReason.NO_LOCAL_CONNECTOR);
            batch = new ArrayList<>(policy.batchSize());
            batchNumber++;
            while (batch.size() < policy.batchSize() && !nearest.isEmpty()) batch.add(nearest.remove());
        }
        if (!work.available()) return new Result.Incomplete();

        int remaining = policy.cumulativeWork() - connectorWork;
        if (remaining <= 0) return new Result.ResourceUnavailable();
        var localWork = new PathWork(Math.min(remaining, work.remaining()));
        int initial = localWork.remaining();
        var step = local.advance(batch, localWork);
        int used = initial - localWork.remaining();
        connectorWork += used;
        work.spend(used);
        return switch (step) {
            case LocalConnectorSearch.Step.Complete(var attachments) -> {
                if (attachments.isEmpty()) yield widen();
                reachedLocalEntry = true;
                entries = attachments;
                yield null;
            }
            case LocalConnectorSearch.Step.AwaitingPage(var page) -> new Result.AwaitingPhysical(Set.of(page));
            case LocalConnectorSearch.Step.Incomplete ignored -> new Result.Incomplete();
            case LocalConnectorSearch.Step.LimitReached ignored -> new Result.ResourceUnavailable();
            case LocalConnectorSearch.Step.Found ignored -> throw new IllegalStateException("Unexpected local attachment state");
        };
    }

    private Result widen() throws IOException {
        if (query != null) query.close();
        batch = null;
        entries = null;
        query = null;
        return new Result.Incomplete();
    }

    private boolean addNearby(CompiledPathNetwork.Point point) {
        examinedMarkers++;
        var origin = context.origin();
        var position = point.position();
        if (Math.abs(position.x - origin.x) > policy.horizontal() || Math.abs(position.z - origin.z) > policy.horizontal()
                || Math.abs(position.y - origin.y) > policy.vertical()) return true;
        return nearest.size() < RETAINED_MARKER_LIMIT && nearest.offer(point);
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
            var result = scanSpatial(center, pagedAnchors != null, null, work);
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
            if (anchorPortals != null) {
                var result = scanInteriors(center, work);
                if (result != null) return result;
                if (foundInterior) {
                    entries = List.of();
                    anchor = new LocalConnectorSearch.Step.Found(new NavigationRoute(List.of(origin), List.of()), anchorPortals);
                    return null;
                }
            }
            interiorsChecked = true;
            anchorPortals = null;
            if (retentionLimitReached) return new Result.ResourceUnavailable();
            spatial = new NavigationGoalCursor(
                NavigationPageId.containing(origin.add(-policy.horizontal(), -policy.vertical(), -policy.horizontal())),
                NavigationPageId.containing(origin.add(policy.horizontal(), policy.vertical(), policy.horizontal())));
        }
        while (spatial.page() != null) {
            var coordinate = spatial.page();
            if (coordinate.equals(center)) {
                spatial.advance();
            } else {
                var result = scanSpatial(coordinate, false, spatial, work);
                if (result != null) return result;
            }
        }
        spatial = null;
        return null;
    }

    private Result scanInteriors(NavigationPageId coordinate, PathWork work) throws IOException {
        while (work.available()) {
            var key = new RoadAssetKey.Interior(coordinate, interiorPage);
            try (var lease = RoadPages.acquire(assets, key)) {
                if (lease == null) return await(key);
                if (lease.value() instanceof RoadIndex.Absent && interiorPage == 0) {
                    work.take();
                    return null;
                }
                if (!(lease.value() instanceof RoadIndex.Interior(var values, var more)) || values.isEmpty()
                        || values.size() > RoadIndex.RECORDS_PER_PAGE
                        || more && values.size() != RoadIndex.RECORDS_PER_PAGE)
                    throw new IOException("Invalid interior road page: " + key);

                while (interiorOffset < values.size() && work.available()) {
                    var value = values.get(interiorOffset);
                    if (value.position().equals(context.origin())) {
                        var pending = checkInterior(value, work);
                        if (pending != null) return pending;
                    } else {
                        work.take();
                    }
                    interiorOffset++;
                }
                if (interiorOffset < values.size()) return new Result.Incomplete();
                if (!more) return null;
                interiorOffset = 0;
                interiorPage++;
            }
        }
        return new Result.Incomplete();
    }

    private Result checkInterior(RoadIndex.Entry entry, PathWork work) throws IOException {
        if (checkingInterior == null) {
            var ref = entry.witness();
            var physical = Key.nodes(ref.page(), ref.shard());
            switch (graph.acquire(physical)) {
                case NavigationPageLookup.Missing ignored -> { return new Result.AwaitingPhysical(Set.of(physical)); }
                case NavigationPageLookup.Absent ignored -> throw new IOException("Missing interior road witness");
                case NavigationPageLookup.Failed(var id, var failure) -> throw new IOException("Interior road witness failed: " + id, failure);
                case NavigationPageLookup.Available(var lease) -> {
                    try (lease) {
                        if (ref.localId() >= lease.nodeCount()) throw new IOException("Missing interior road witness node");
                        var node = lease.node(ref.localId()).geometry();
                        if (!node.position().equals(entry.position())) throw new IOException("Interior road witness position mismatch");
                        var kind = context.climbing() ? NavigationNodeKind.LADDER : NavigationNodeKind.GROUND;
                        if (node.kind() != kind) {
                            work.take();
                            return null;
                        }
                    }
                }
            }

            foundInterior = true;
            var key = new RoadAssetKey.Outgoing(entry.fromId(), entry.outgoingPage());
            try (var lease = RoadPages.acquire(assets, key)) {
                if (lease == null) return await(key);
                if (!(lease.value() instanceof RoadIndex.Outgoing(var routes, var more)) || entry.outgoingOffset() >= routes.size())
                    throw new IOException("Missing interior road direction: " + key);
                var road = routes.get(entry.outgoingOffset());
                if (!entry.fromId().equals(road.fromId()) || road.destination() != null || entry.firstPiece() >= road.pieces())
                    throw new IOException("Invalid interior road direction: " + key);
                checkingInterior = new ForwardRoadQuery.InteriorEntry(road.toId(), PathPassage.suffix(road, entry));
            }
        }

        var suffix = checkingInterior.suffix();
        int before = work.remaining();
        var status = gate.check(suffix, work);
        if (work.remaining() == before) work.take();
        switch (status) {
            case MISSING -> { return await(gate.awaiting()); }
            case INCOMPLETE -> { return new Result.Incomplete(); }
            case BLOCKED -> {}
            case ALLOWED -> {
                if (interiorEntries.size() >= ROAD_LABEL_LIMIT) return new Result.ResourceUnavailable();
                interiorEntries.add(new ForwardRoadQuery.InteriorEntry(checkingInterior.exit(), suffix.withCost(gate.cost())));
            }
        }
        checkingInterior = null;
        return null;
    }

    private Result scanSpatial(NavigationPageId coordinate, boolean exact, NavigationGoalCursor cursor, PathWork work)
            throws IOException {
        while (work.available()) {
            var key = new RoadAssetKey.Spatial(coordinate, spatialOrdinal);
            try (var lease = RoadPages.acquire(assets, key)) {
                if (lease == null) return await(key);
                if (lease.value() instanceof RoadIndex.Absent(var successor) && spatialOrdinal == 0) {
                    work.take();
                    if (cursor != null) {
                        if (successor != null && successor.compareTo(coordinate) <= 0)
                            throw new IOException("Invalid road spatial successor: " + key);
                        cursor.skipTo(successor);
                    }
                    return null;
                }
                if (!(lease.value() instanceof RoadIndex.Spatial(var points, var more)) || points.isEmpty()
                        || points.size() > RoadIndex.RECORDS_PER_PAGE
                        || more && points.size() != RoadIndex.RECORDS_PER_PAGE)
                    throw new IOException("Invalid road spatial page: " + key);
                while (spatialOffset < points.size() && work.available()) {
                    var point = points.get(spatialOffset);
                    if (exact && point.position().equals(context.origin())) {
                        if (pagedAnchors.size() >= ROAD_LABEL_LIMIT) return new Result.ResourceUnavailable();
                        var result = loadAnchor(point, pagedAnchors);
                        if (result != null) return result;
                    }
                    work.take();
                    if (!addNearby(point)) {
                        if (!exact) return new Result.ResourceUnavailable();
                        retentionLimitReached = true;
                    }
                    spatialOffset++;
                }
                if (spatialOffset < points.size()) return new Result.Incomplete();
                spatialOffset = 0;
                if (!more) {
                    spatialOrdinal = 0;
                    if (cursor != null) cursor.advance();
                    return null;
                }
                spatialOrdinal++;
            }
        }
        return new Result.Incomplete();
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

    private Result validateCandidate(PathWork work) throws IOException {
        while (validationOffset < passages.size() && work.available()) {
            var passage = passages.get(validationOffset);
            if (passage.firstPiece() != 0) {
                work.take();
                validationOffset++;
                continue;
            }
            int before = work.remaining();
            var availability = gate.check(passage, work);
            if (work.remaining() == before) work.take();
            switch (availability) {
                case MISSING -> { return await(gate.awaiting()); }
                case INCOMPLETE -> { return new Result.Incomplete(); }
                case ALLOWED -> validationOffset++;
                case BLOCKED -> {
                    rejected.add(passage.id());
                    passages.close();
                    passages = null;
                    candidate = null;
                    validationOffset = 0;
                    return new Result.Incomplete();
                }
            }
        }
        return validationOffset == passages.size() ? null : new Result.Incomplete();
    }

    private Result advanceWindow(RouteWindow previous, PathWork work) throws IOException {
        stage = Stage.WINDOW;
        if (window == null) window = journey.new WindowBuilder(previous);
        var ready = window.advance(assets, work);
        if (ready == null) return window.awaiting() != null ? await(window.awaiting()) : new Result.Incomplete();
        window = null;
        return new Result.Ready(ready);
    }

    private static Result await(PathAssetKey asset) { return new Result.AwaitingPaths(Set.of(asset)); }
    private static Result fallback(FallbackReason reason) { return new Result.NotApplicable(reason); }

    public Progress progress() {
        return new Progress(stage, spatial == null ? null : spatial.page(), spatialOrdinal, spatialOffset, examinedMarkers,
            batchNumber, nearest == null ? 0 : nearest.size(), (entries == null ? 0 : entries.size()) + (interiorEntries == null ? 0 : interiorEntries.size()), totalWork,
            journeyCost, terminalPassage);
    }

    public long retainedUnits() {
        long units = 1;
        if (rejected != null) units += rejected.size();
        if (interiorEntries != null) units += interiorEntries.size();
        if (nearest != null) units += nearest.size();
        if (batch != null) units += batch.size();
        if (entries != null) units += entries.size();
        if (pagedAnchors != null) units += pagedAnchors.size();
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
