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
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationPage.Key;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageLookup;
import net.methanium.veiled.infrastructure.navigation.search.NavigationRoute;
import net.methanium.veiled.infrastructure.navigation.search.NavigationWorkLeases;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

public final class PathJourneyPlanner {
    public enum FallbackReason { EMPTY_NETWORK, UNMATCHED_DESTINATION, NO_ALLOWED_TAIL, NO_LOCAL_CONNECTOR, RESOURCE_LIMIT }

    public sealed interface Result {
        record Ready(GuidanceJourney.Window window) implements Result {}
        record AwaitingPhysical(Set<Key> pages) implements Result {}
        record AwaitingPaths(Set<PathAssetKey> assets) implements Result {}
        record Incomplete() implements Result {}
        record NotApplicable(FallbackReason reason) implements Result {}
    }

    private static final int ROAD_LABEL_LIMIT = 40_000;
    private static final int ROAD_QUEUE_LIMIT = 80_000;
    private static final int SLICE_LIMIT = 2_048;
    private static final int JOURNEY_PASSAGE_LIMIT = 4_096;
    private static final int MAX_JOURNEY_SEARCH_WORK = 1_000_000;

    private final PathGraphAccess assets;
    private final NavigationGraphAccess graph;
    private final DestinationKey destination;
    private final PathSearchContext context;
    private final PathAttachmentPolicy policy = PathAttachmentPolicy.DEFAULT;
    private final PathPassage.Gate gate;
    private final Comparator<CompiledPathNetwork.Point> closest;
    private final PriorityQueue<CompiledPathNetwork.Point> nearest;
    private final Set<PathPassage.Id> rejected = new HashSet<>();
    private final Set<PathPassage.Id> allowed = new HashSet<>();
    private PathGraphAccess.Asset.Available<PathCatalogue> catalogueLease;
    private final NavigationWorkLeases worker = new NavigationWorkLeases(() -> {
        if (catalogueLease != null) catalogueLease.close();
    });

    private PathCatalogue catalogue;
    private boolean destinationChecked, pagedAnchorChecked, anchorSeedChecked;
    private List<LocalConnectorSearch.Attachment> pagedAnchors;
    private Set<BlockPos> anchorPortals;
    private NavigationGoalCursor spatial;
    private int spatialOffset;
    private long spatialOrdinal;
    private Iterator<CompiledPathNetwork.Point> nearby;
    private List<CompiledPathNetwork.Point> shortlist;
    private LocalConnectorSearch local;
    private List<LocalConnectorSearch.Attachment> entries;
    private LocalConnectorSearch.Step.Found anchor;
    private ForwardRoadQuery query;
    private ForwardRoadQuery.Candidate candidate;
    private GuidanceJourney journey;
    private GuidanceJourney.WindowBuilder window;
    private int groupStart, validationOffset;
    private int totalWork, connectorWork;
    private boolean reachedLocalEntry;

    public PathJourneyPlanner(PathGraphAccess assets, NavigationGraphAccess graph, PositionRegion target, Vec3 origin,
            boolean climbing, NavigationSeedGeometry seed, CompiledMovementPlan boundary, Set<BlockPos> blocked) {
        this.assets = assets;
        this.graph = graph;
        context = new PathSearchContext(origin, climbing, blocked, seed, boundary);
        destination = DestinationKey.of(target);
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
            var group = prepareEntries(work);
            if (group != null) return group;
        }
        if (candidate == null) {
            if (query == null) query = new ForwardRoadQuery(catalogue, assets, destination, entries, rejected, context.blocked(), ROAD_LABEL_LIMIT,
                ROAD_QUEUE_LIMIT, JOURNEY_PASSAGE_LIMIT);
            switch (query.advance(work)) {
                case INCOMPLETE -> { return new Result.Incomplete(); }
                case MISSING -> { return await(query.awaiting()); }
                case LIMIT_REACHED -> { return fallback(FallbackReason.RESOURCE_LIMIT); }
                case UNREACHABLE -> {
                    if (anchor != null) return fallback(FallbackReason.NO_ALLOWED_TAIL);
                    return widen();
                }
                case FOUND -> {
                    candidate = query.candidate();
                    query = null;
                }
            }
        }
        var validation = validateCandidate(work);
        if (validation != null) return validation;

        var attachment = anchor == null ? local.extract(candidate.entry().point().binding(), work) : anchor;
        return switch (attachment) {
            case LocalConnectorSearch.Step.Found(var route, var portals) -> {
                journey = new GuidanceJourney(route, portals, candidate.itinerary());
                local = null;
                shortlist = null;
                entries = null;
                anchor = null;
                candidate = null;
                allowed.clear();
                rejected.clear();
                catalogue = null;
                if (catalogueLease != null) catalogueLease.close();
                catalogueLease = null;
                yield null;
            }
            case LocalConnectorSearch.Step.LimitReached ignored -> fallback(FallbackReason.RESOURCE_LIMIT);
            case LocalConnectorSearch.Step.Incomplete ignored -> new Result.Incomplete();
            default -> throw new IllegalStateException("Unexpected local connector reconstruction state");
        };
    }

    private Result prepareEntries(PathWork work) throws IOException {
        if (shortlist == null) {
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
                var result = collectShortlist(work);
                if (result != null) return result;
            }
        }
        if (groupStart == shortlist.size()) return fallback(
            reachedLocalEntry ? FallbackReason.NO_ALLOWED_TAIL : FallbackReason.NO_LOCAL_CONNECTOR);
        if (!work.available()) return new Result.Incomplete();

        int remaining = policy.cumulativeWork() - connectorWork;
        if (remaining <= 0) return fallback(FallbackReason.RESOURCE_LIMIT);
        var localWork = new PathWork(Math.min(remaining, work.remaining()));
        int initial = localWork.remaining();
        int end = Math.min(groupStart + policy.initialCandidates(), shortlist.size());
        var step = local.advance(shortlist.subList(groupStart, end), localWork);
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
            case LocalConnectorSearch.Step.LimitReached ignored -> fallback(FallbackReason.RESOURCE_LIMIT);
            case LocalConnectorSearch.Step.Found ignored -> throw new IllegalStateException("Unexpected local attachment state");
        };
    }

    private Result widen() {
        groupStart = Math.min(groupStart + policy.initialCandidates(), shortlist.size());
        entries = null;
        query = null;
        return new Result.Incomplete();
    }

    private Result collectShortlist(PathWork work) {
        while (nearby.hasNext() && work.take()) addNearby(nearby.next());
        if (nearby.hasNext()) return new Result.Incomplete();
        finishShortlist();
        return null;
    }

    private void addNearby(CompiledPathNetwork.Point point) {
        var origin = context.origin();
        var position = point.position();
        if (Math.abs(position.x - origin.x) > policy.horizontal() || Math.abs(position.z - origin.z) > policy.horizontal()
                || Math.abs(position.y - origin.y) > policy.vertical()) return;
        if (nearest.size() == policy.maximumCandidates()) {
            if (closest.compare(point, nearest.element()) >= 0) return;
            nearest.remove();
        }
        nearest.add(point);
    }

    private void finishShortlist() {
        shortlist = nearest.stream().sorted(closest).toList();
        nearest.clear();
        nearby = null;
        local = new LocalConnectorSearch(graph, context, policy);
    }

    private Result collectPagedEntries(PathWork work) throws IOException {
        var origin = context.origin();
        var center = NavigationPageId.containing(origin);
        if (!pagedAnchorChecked) {
            if (!context.climbing() && !anchorSeedChecked) {
                var seed = new NavigationSeedValidator(origin, false, context.seedGeometry(), context.boundary(),
                    context.blocked()).to(origin);
                anchorSeedChecked = true;
                if (seed != null) {
                    pagedAnchors = new ArrayList<>();
                    anchorPortals = Set.copyOf(seed.portals());
                }
            }
            var result = scanSpatial(center, pagedAnchors != null, null, work);
            if (result != null) return result;
            if (pagedAnchors != null && !pagedAnchors.isEmpty()) {
                entries = pagedAnchors;
                pagedAnchors = null;
                nearest.clear();
                anchor = new LocalConnectorSearch.Step.Found(new NavigationRoute(List.of(origin), List.of()), anchorPortals);
                anchorPortals = null;
                return null;
            }
            pagedAnchors = null;
            anchorPortals = null;
            pagedAnchorChecked = true;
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
        finishShortlist();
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
                        if (pagedAnchors.size() >= ROAD_LABEL_LIMIT) return fallback(FallbackReason.RESOURCE_LIMIT);
                        var result = loadAnchor(point, pagedAnchors);
                        if (result != null) return result;
                    }
                    work.take();
                    addNearby(point);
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
        if (points.size() > ROAD_LABEL_LIMIT) return fallback(FallbackReason.RESOURCE_LIMIT);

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
        var itinerary = candidate.itinerary();
        while (validationOffset < itinerary.size() && work.available()) {
            var passage = itinerary.get(validationOffset);
            var id = passage.id();
            if (allowed.contains(id)) {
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
                case ALLOWED -> {
                    allowed.add(id);
                    validationOffset++;
                }
                case BLOCKED -> {
                    rejected.add(id);
                    candidate = null;
                    validationOffset = 0;
                    return new Result.Incomplete();
                }
            }
        }
        return validationOffset == itinerary.size() ? null : new Result.Incomplete();
    }

    private Result advanceWindow(GuidanceJourney.Window previous, PathWork work) throws IOException {
        if (window == null) window = journey.new WindowBuilder(previous);
        var ready = window.advance(assets, work);
        if (ready == null) return window.awaiting() != null ? await(window.awaiting()) : new Result.Incomplete();
        window = null;
        return new Result.Ready(ready);
    }

    private static Result await(PathAssetKey asset) { return new Result.AwaitingPaths(Set.of(asset)); }
    private static Result fallback(FallbackReason reason) { return new Result.NotApplicable(reason); }

    public long retainedUnits() {
        long units = 1L + nearest.size() + allowed.size() + rejected.size();
        if (shortlist != null) units += shortlist.size();
        if (entries != null) units += entries.size();
        if (pagedAnchors != null) units += pagedAnchors.size();
        if (query != null) units += query.retainedUnits();
        if (candidate != null) units += candidate.itinerary().size();
        if (local != null) units += local.retainedUnits();
        if (journey != null) units += journey.retainedUnits();
        if (window != null) units += window.retainedUnits();
        return units;
    }

    public CompletableFuture<Void> retire() { return worker.retire(); }

    public Runnable retainWork() { return worker.retain(); }
}
