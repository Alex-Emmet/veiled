package net.methanium.veiled.infrastructure.navigation.path;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import net.methanium.veiled.spatial.navigation.path.PathAssetKey;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedValidator;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGraphAccess;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.spatial.navigation.page.ShardedNavigationPage.Key;
import net.methanium.veiled.infrastructure.navigation.search.NavigationDeadline;
import net.methanium.veiled.infrastructure.navigation.search.NavigationPlanWork;
import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.methanium.veiled.infrastructure.navigation.search.NavigationWorkLeases;
import net.methanium.veiled.infrastructure.navigation.search.RouteWindowBuilder;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

public final class AuthoredJourneyPlanner implements NavigationPlanWork {
    public sealed interface Result {
        record Ready(GuidedRouteWindow window) implements Result {}
        record AwaitingPaths(Set<PathAssetKey> assets) implements Result {}
        record AwaitingPhysical(Set<Key> pages) implements Result {}
        record Incomplete() implements Result {}
        record NoLegalJoin() implements Result {}
        record NoAllowedRoute() implements Result {}
        record ResourceUnavailable() implements Result {}
    }

    private static final int LABEL_LIMIT = 40_000;
    private static final int QUEUE_LIMIT = 80_000;
    private static final int SLICE_LIMIT = 2_048;

    private final PathGraphAccess assets;
    private final GuidanceJourney.Proof proof;
    private final PositionRegion target;
    private final DestinationKey destination;
    private final PathSearchContext context;
    private final PathExactAnchors anchors;
    private final SpatialRoadPages spatial;
    private final RoadEntrySearch entrySearch;
    private final PathPassage.Gate gate;
    private final NavigationWorkLeases worker = new NavigationWorkLeases(this::release);
    private final List<LocalConnectorSearch.Attachment> entries = new ArrayList<>();
    private final Set<PathPassage.Id> rejected = new HashSet<>();

    private RoadInteriorSearch interiors;
    private List<ForwardRoadQuery.InteriorEntry> interiorEntries;
    private boolean checkedSeed, scannedMarkers;
    private AuthoredDestinationPolicy policy;
    private ForwardRoadQuery query;
    private JourneyPassages passages;
    private GuidedEntryJoin selectedJoin;
    private GuidanceJourney.WindowBuilder window;
    private GuidanceJourney journey;
    private long checkedPassages, checkedSegments;
    private int searchWork;
    private Result terminal;

    public AuthoredJourneyPlanner(PathGraphAccess assets, NavigationGraphAccess.Sharded graph, PositionRegion target,
            Vec3 origin, boolean climbing, NavigationSeedGeometry seed, CompiledMovementPlan boundary,
            Set<BlockPos> blocked, long itineraryRevision) {
        if (graph.identity().formatVersion() != PagedNavigationFile.CORRIDOR_ENVELOPE_FORMAT || !assets.pagedRoads()
                || target.objectId() == null) throw new IllegalArgumentException("Expected an authenticated authored route");

        this.assets = assets;
        this.target = target;
        destination = DestinationKey.authored(target);
        proof = new GuidanceJourney.Proof(graph.identity(), itineraryRevision, assets, graph, target.target());
        context = new PathSearchContext(origin, climbing, blocked, seed, boundary);
        anchors = new PathExactAnchors(graph, context, LABEL_LIMIT);
        spatial = new SpatialRoadPages(assets, origin, PathAttachmentPolicy.DEFAULT);
        entrySearch = new RoadEntrySearch(proof, context);
        gate = new PathPassage.Gate(assets, context);
    }

    public Result advance(int budget, GuidedRouteWindow previous, NavigationDeadline deadline) throws IOException {
        if (terminal != null) return terminal;
        if (previous != null && journey == null) throw new IllegalArgumentException("No authored itinerary to continue");
        int slice = Math.min(budget, SLICE_LIMIT);
        if (journey == null) {
            slice = Math.min(slice, PathJourneyPlanner.MAX_JOURNEY_SEARCH_WORK - searchWork);
            if (slice <= 0) return terminal = new Result.ResourceUnavailable();
        }
        var work = new PathWork(slice, deadline);
        boolean searching = journey == null;
        try {
            if (searching) {
                var pending = plan(work);
                if (pending != null) return pending;
                var entry = selectedJoin == null ? new NavigationRoute(List.of(context.origin()), List.of()) : selectedJoin.route();
                journey = new GuidanceJourney(entry, passages, null, proof, selectedJoin);
            }
            return window(previous, work);
        } finally {
            if (searching) searchWork += slice - work.remaining();
        }
    }

    private Result plan(PathWork work) throws IOException {
        if (interiorEntries == null) {
            var pending = attach(work);
            if (pending != null) return pending;
        }
        if (policy != null) {
            switch (policy.advance(entries, interiorEntries, work)) {
                case INCOMPLETE -> { return new Result.Incomplete(); }
                case MISSING -> { return new Result.AwaitingPaths(policy.awaiting()); }
                case UNREACHABLE -> { return terminal = new Result.NoAllowedRoute(); }
                case FOUND -> passages = policy.takePassages();
                case SEARCH -> {}
            }
            policy.close();
            policy = null;
        }
        if (passages == null) {
            if (query == null) query = new ForwardRoadQuery(null, assets, destination, entries, interiorEntries, rejected,
                context.blocked(), LABEL_LIMIT, QUEUE_LIMIT, null, target.target());
            switch (query.advance(work)) {
                case INCOMPLETE -> { return new Result.Incomplete(); }
                case MISSING -> { return new Result.AwaitingPaths(query.requestedPages(work.checkpoint())); }
                case UNREACHABLE -> { return terminal = new Result.NoAllowedRoute(); }
                case FOUND -> {
                    var candidate = query.takeCandidate();
                    passages = candidate.itinerary();
                    var join = entrySearch.candidates().get(passages.get(0).index());
                    if (candidate.entry() != null && candidate.entry().cost() > 0) {
                        if (join == null || !join.join().attachment().equals(candidate.entry()))
                            throw new IOException("Selected itinerary lost its compiled entry connector");
                        selectedJoin = join.join();
                    }
                    query = null;
                }
            }
        }
        return validate(RouteWindowBuilder.WINDOW_SEGMENTS, work);
    }

    private Result attach(PathWork work) throws IOException {
        if (!checkedSeed) {
            if (!work.take()) return new Result.Incomplete();
            var seed = new NavigationSeedValidator(context.origin(), context.climbing(), context.seedGeometry(),
                context.boundary(), context.blocked());
            if (seed.to(context.origin()) == null) return terminal = new Result.NoLegalJoin();
            checkedSeed = true;
        }
        if (interiors == null) {
            var key = new RoadAssetKey.Destination(destination);
            try (var lease = RoadPages.acquire(assets, key, work.checkpoint())) {
                if (lease == null) return new Result.AwaitingPaths(Set.of(key));
                if (lease.value() instanceof RoadIndex.Absent) return terminal = new Result.NoAllowedRoute();
                if (!(lease.value() instanceof RoadIndex.Destination index) || !target.equals(index.target()))
                    throw new IOException("Authored destination differs from the requested target");
                interiors = new RoadInteriorSearch(assets, proof.graph(), context, index, true, true);
                if (index.policyPages() > 0) policy = new AuthoredDestinationPolicy(assets, destination, index.policyPages(),
                    context.blocked());
            }
        }
        if (!scannedMarkers && !context.climbing()) {
            var result = spatial.scan(NavigationPageId.containing(context.origin()), work,
                point -> readMarker(point, work.checkpoint()));
            if (result != null) return awaiting(result);
            scannedMarkers = true;
        }
        var result = interiors.scan(work, true);
        if (result == null && interiors.hasExact()) result = interiors.resolve(List.of(), true, Double.POSITIVE_INFINITY, work);
        if (result != null) return awaiting(result);

        if (!context.climbing()) {
            var pending = entrySearch.scan(work);
            if (pending != null) return awaiting(pending);
        }
        var joins = entrySearch.candidates().values();
        if (joins.isEmpty()) {
            interiorEntries = interiors.entries();
        } else {
            var all = new ArrayList<>(interiors.entries());
            for (var join : joins) all.add(join.continuation());
            interiorEntries = List.copyOf(all);
            if (policy != null) {
                policy.close();
                policy = null;
            }
        }
        interiors = null;
        if (entries.isEmpty() && interiorEntries.isEmpty()) return terminal = new Result.NoLegalJoin();
        return null;
    }

    private PathJourneyPlanner.Result readMarker(CompiledPathNetwork.Point point, Runnable checkpoint) throws IOException {
        if (!point.position().equals(context.origin())) return null;
        if (entries.size() >= LABEL_LIMIT) return new PathJourneyPlanner.Result.ResourceUnavailable();
        var key = new RoadAssetKey.Point(point.id());
        try (var lease = RoadPages.acquire(assets, key, checkpoint)) {
            if (lease == null) return new PathJourneyPlanner.Result.AwaitingPaths(Set.of(key));
            if (!(lease.value() instanceof RoadIndex.Point marker) || marker.gate() == null || !point.equals(marker.point()))
                throw new IOException("Authored marker differs from its authenticated gate");
        }
        return anchors.load(point, entries, checkpoint);
    }

    private Result awaiting(PathJourneyPlanner.Result result) {
        return switch (result) {
            case PathJourneyPlanner.Result.AwaitingPaths(var keys) -> new Result.AwaitingPaths(keys);
            case PathJourneyPlanner.Result.AwaitingPhysical(var keys) -> new Result.AwaitingPhysical(keys);
            case PathJourneyPlanner.Result.Incomplete ignored -> new Result.Incomplete();
            case PathJourneyPlanner.Result.ResourceUnavailable ignored -> terminal = new Result.ResourceUnavailable();
            default -> throw new IllegalStateException("Unexpected authored attachment outcome");
        };
    }

    private Result validate(long limit, PathWork work) throws IOException {
        while (checkedPassages < passages.size() && checkedSegments < limit && work.available()) {
            var passage = passages.get(checkedPassages);
            long remaining = limit - checkedSegments;
            int before = work.remaining();
            var availability = gate.check(passage, work, remaining);
            if (work.remaining() == before) work.spend(1);
            switch (availability) {
                case MISSING -> { return new Result.AwaitingPaths(Set.of(gate.awaiting())); }
                case INCOMPLETE -> { return gate.segments() >= remaining ? null : new Result.Incomplete(); }
                case ALLOWED -> {
                    checkedSegments = Math.addExact(checkedSegments, gate.segments());
                    checkedPassages++;
                }
                case BLOCKED -> {
                    if (journey != null) return terminal = new Result.NoAllowedRoute();
                    if (rejected.size() >= LABEL_LIMIT) return terminal = new Result.ResourceUnavailable();
                    rejected.add(passage.id());
                    passages.close();
                    passages = null;
                    selectedJoin = null;
                    checkedPassages = checkedSegments = 0;
                    return new Result.Incomplete();
                }
            }
        }
        return checkedPassages == passages.size() || checkedSegments >= limit ? null : new Result.Incomplete();
    }

    private Result window(GuidedRouteWindow previous, PathWork work) throws IOException {
        if (previous != null) {
            long end = Math.addExact(previous.geometry().startSegment(), previous.geometry().route().segments().size());
            var pending = validate(Math.addExact(end, RouteWindowBuilder.WINDOW_SEGMENTS), work);
            if (pending != null) return pending;
        }
        if (window == null) window = journey.guidedWindow(previous);
        var ready = window.advanceGuided(work);
        if (ready != null) {
            window = null;
            return new Result.Ready(ready);
        }
        if (window.awaitingPhysical() != null) return new Result.AwaitingPhysical(Set.of(window.awaitingPhysical()));
        return window.awaiting() == null ? new Result.Incomplete() : new Result.AwaitingPaths(window.awaiting());
    }

    @Override public Runnable retainWork() { return worker.retain(); }
    @Override public CompletableFuture<Void> retire(Executor disposal) { return worker.retire(disposal); }

    @Override public long retainedUnits() {
        return 1L + entries.size() + rejected.size() + entrySearch.retainedUnits() + (interiors == null ? 0 : interiors.retainedUnits())
            + (interiorEntries == null ? 0 : interiorEntries.size()) + (query == null ? 0 : query.retainedUnits())
            + (policy == null ? 0 : 1) + (journey == null ? 0 : journey.retainedUnits())
            + (window == null ? 0 : window.retainedUnits());
    }

    private void release() throws IOException {
        try (var direct = policy; var search = query; var itinerary = passages) {
            // Worker-owned resources are released after the last slice returns.
        }
    }
}
