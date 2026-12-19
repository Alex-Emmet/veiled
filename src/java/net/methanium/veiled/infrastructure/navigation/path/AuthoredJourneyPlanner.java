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
    public enum Stage { ARTIFACT, ATTACHMENT, DESTINATION_POLICY, ROAD_QUERY, PASSAGE, WINDOW }
    public enum Attachment { ORIGIN_MARKER, INTERIOR, ENTRY_JOIN }
    // CONTINUATION_BLOCKED: the policy beyond a published prefix is blocked, so the road query continues from its boundary.
    public enum FallbackReason { NO_DESTINATION_POLICY, POLICY_BLOCKED, POLICY_TIED, CONTINUATION_BLOCKED, PASSAGE_BLOCKED }

    // Per-request stage visibility; attachment and guarantee are null until an itinerary is selected, fallback and tail without one.
    public record Progress(Stage stage, Attachment attachment, boolean destinationPolicy, FallbackReason fallback,
            RoadTail.Use tail, RouteGuarantee guarantee, int originMarkers, int interiorEntries, int entryJoins, int rejectedPassages, int pathWaits,
            int physicalWaits, int workUsed, PathJourneyPlanner.SelectionProgress selection) {}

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
    private List<RoadEntrySearch.Candidate> joins = List.of();
    private boolean checkedSeed, scannedMarkers;
    private RoadDestinationCosts costs = RoadDestinationCosts.NONE;
    private AuthoredDestinationPolicy policy;
    private ForwardRoadQuery query;
    private JourneyPassages passages;
    private RouteGuarantee guarantee;
    private GuidedEntryJoin selectedJoin;
    private GuidanceJourney.WindowBuilder window;
    private GuidanceJourney journey;
    private long checkedPassages, checkedSegments;
    private int searchWork;
    private final long started = System.nanoTime();
    private Long firstUsableNanos, minimumNanos;
    private Result terminal;
    private boolean stopping;
    private Stage stage = Stage.ARTIFACT;
    private Attachment attachment;
    private boolean destinationPolicy;
    private FallbackReason fallback;
    private int pathWaits, physicalWaits;
    private RoadTail offered;
    private RoadTail.Use tailUse;
    private volatile RoadTail selectedTail;

    public AuthoredJourneyPlanner(PathGraphAccess assets, NavigationGraphAccess.Sharded graph, PositionRegion target,
            Vec3 origin, boolean climbing, NavigationSeedGeometry seed, CompiledMovementPlan boundary,
            Set<BlockPos> blocked, long itineraryRevision) {
        if (!PagedNavigationFile.corridorEnvelopes(graph.identity().formatVersion()) || !assets.pagedRoads()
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

    // Offers the road tail of an earlier request; the new pose still needs its own validated attachment to reach it.
    public boolean reuse(RoadTail tail) {
        if (searchWork != 0 || !tail.matches(destination, context.blocked())) return false;
        offered = tail;
        tailUse = RoadTail.Use.OFFERED;
        return true;
    }

    // The selected road tail, readable while the worker plans; null until selection or after a blocked passage.
    public RoadTail tail() { return selectedTail; }

    public Result advance(int budget, GuidedRouteWindow previous, NavigationDeadline deadline) throws IOException {
        var result = advanceSlice(budget, previous, deadline);
        if (result instanceof Result.AwaitingPaths) pathWaits++;
        else if (result instanceof Result.AwaitingPhysical) physicalWaits++;
        return result;
    }

    private Result advanceSlice(int budget, GuidedRouteWindow previous, NavigationDeadline deadline) throws IOException {
        if (terminal != null && !stopping) return terminal;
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
                attachment = selectedJoin != null ? Attachment.ENTRY_JOIN
                    : passages.get(0).firstPiece() > 0 ? Attachment.INTERIOR : Attachment.ORIGIN_MARKER;
                journey = new GuidanceJourney(entry, passages, null, proof, selectedJoin);
                journey.guarantee(guarantee);
            }
            return window(previous, work);
        } finally {
            if (searching) searchWork += slice - work.remaining();
        }
    }

    private Result plan(PathWork work) throws IOException {
        if (interiorEntries == null) {
            stage = Stage.ATTACHMENT;
            var pending = attach(work);
            if (pending != null) return pending;
        }
        if (policy != null && passages == null) {
            stage = Stage.DESTINATION_POLICY;
            switch (policyProgress(policy.advance(entries, interiorEntries, joins, offered, work))) {
                case INCOMPLETE -> { return new Result.Incomplete(); }
                case MISSING -> { return new Result.AwaitingPaths(policy.awaiting()); }
                case UNREACHABLE -> { return terminal = new Result.NoAllowedRoute(); }
                case PREFIX, FOUND -> {
                    // The selected entry connector keeps its proof and geometry with the followed continuation.
                    var selection = policy.takeSelection();
                    passages = selection.passages();
                    selectedJoin = selection.join();
                    destinationPolicy = true;
                    validated(policy.complete()
                        ? RouteGuarantee.FULLY_VALIDATED : RouteGuarantee.PREFIX_VALIDATED);
                }
                case SEARCH -> fallback = FallbackReason.POLICY_BLOCKED;
                case TIED -> fallback = FallbackReason.POLICY_TIED;
            }
            if (offered != null && tailUse == RoadTail.Use.OFFERED) tailUse = RoadTail.Use.UNMATCHED;
            offered = null;
            if (guarantee != RouteGuarantee.PREFIX_VALIDATED) {
                policy.close();
                policy = null;
            }
        }
        if (passages == null) {
            if (offered != null && tailUse == RoadTail.Use.OFFERED) tailUse = RoadTail.Use.UNMATCHED;
            offered = null;
            stage = Stage.ROAD_QUERY;
            destinationPolicy = false;
            if (fallback == null) fallback = FallbackReason.NO_DESTINATION_POLICY;
            if (query == null) query = new ForwardRoadQuery(null, assets, destination, entries, continuations(), rejected,
                context.blocked(), LABEL_LIMIT, QUEUE_LIMIT, costs, target.target(), null);
            switch (query.advance(work)) {
                case INCOMPLETE -> { return new Result.Incomplete(); }
                case MISSING -> { return new Result.AwaitingPaths(query.requestedPages(work.checkpoint())); }
                case UNREACHABLE -> { return terminal = new Result.NoAllowedRoute(); }
                case FOUND -> {
                    select(query.takeCandidate(), RouteGuarantee.FULLY_VALIDATED);
                    query = null;
                }
            }
        }
        stage = Stage.PASSAGE;
        return validate(RouteWindowBuilder.WINDOW_SEGMENTS, work);
    }

    private AuthoredDestinationPolicy.Step policyProgress(AuthoredDestinationPolicy.Step result) {
        if (policy.reusedTail()) tailUse = RoadTail.Use.REUSED;
        return result;
    }

    private List<ForwardRoadQuery.InteriorEntry> continuations() {
        var continuations = new ArrayList<>(interiorEntries);
        for (var join : joins) continuations.add(join.continuation());
        return continuations;
    }

    private void select(ForwardRoadQuery.Candidate candidate, RouteGuarantee checked) throws IOException {
        passages = candidate.itinerary();
        var join = entrySearch.candidates().get(passages.get(0).index());
        if (candidate.entry() != null && candidate.entry().cost() > 0) {
            if (join == null || !join.join().attachment().equals(candidate.entry()))
                throw new IOException("Selected itinerary lost its compiled entry connector");
            selectedJoin = join.join();
        }
        validated(checked);
    }

    // Records how far the itinerary is checked; journeys and road tails never claim more than this.
    private void validated(RouteGuarantee checked) throws IOException {
        guarantee = checked;
        if (journey != null) journey.guarantee(checked);
        selectedTail = RoadTail.capture(destination, context.blocked(), passages, checked, destinationPolicy && fallback == null);
    }

    // Extends a validated prefix along the destination policy. Once that is blocked, an unpublished itinerary is planned
    // again by the road query, while published guidance keeps its prefix and the road query continues from its boundary.
    private Result extend(PathWork work) throws IOException {
        if (policy != null) {
            stage = Stage.DESTINATION_POLICY;
            switch (policyProgress(policy.extend(work))) {
                case INCOMPLETE -> { return new Result.Incomplete(); }
                case MISSING -> { return new Result.AwaitingPaths(policy.awaiting()); }
                case PREFIX, FOUND -> {
                    validated(policy.complete()
                        ? RouteGuarantee.FULLY_VALIDATED : RouteGuarantee.PREFIX_VALIDATED);
                    if (guarantee == RouteGuarantee.FULLY_VALIDATED) {
                        policy.close();
                        policy = null;
                    }
                    return null;
                }
                case SEARCH, TIED, UNREACHABLE -> {}
            }
            if (journey == null) return discard(FallbackReason.POLICY_BLOCKED);
            policy.close();
            policy = null;
            selectedTail = null;
            if (tailUse == RoadTail.Use.REUSED) tailUse = RoadTail.Use.INVALIDATED;
            fallback = FallbackReason.CONTINUATION_BLOCKED;
            if (checkedPassages < passages.size()) return null;
        }
        stage = Stage.ROAD_QUERY;
        if (query == null) {
            var key = new RoadAssetKey.Point(passages.get(passages.size() - 1).origin().to());
            try (var lease = RoadPages.acquire(assets, key, work.checkpoint())) {
                if (lease == null) return new Result.AwaitingPaths(Set.of(key));
                if (!(lease.value() instanceof RoadIndex.Point boundary) || !boundary.point().id().equals(key.id()))
                    throw new IOException("Validated prefix ends without its authored marker");
                query = new ForwardRoadQuery(null, assets, destination,
                    List.of(new LocalConnectorSearch.Attachment(boundary.point(), 0)), List.of(), rejected,
                    context.blocked(), LABEL_LIMIT, QUEUE_LIMIT, costs, target.target(), null);
            }
        }
        switch (query.advance(work)) {
            case INCOMPLETE -> { return new Result.Incomplete(); }
            case MISSING -> { return new Result.AwaitingPaths(query.requestedPages(work.checkpoint())); }
            case UNREACHABLE -> { return terminal = new Result.NoAllowedRoute(); }
            case FOUND -> {
                try (var continuation = query.takeCandidate().itinerary()) {
                    for (long i = 0; i < continuation.size(); i++) passages.append(continuation.get(i));
                }
                query = null;
                validated(RouteGuarantee.FULLY_VALIDATED);
                return null;
            }
        }
        throw new IllegalStateException("Unexpected road query step");
    }

    // Drops an unpublished itinerary so the road query plans again from the validated attachment.
    private Result discard(FallbackReason reason) throws IOException {
        selectedTail = null;
        passages.close();
        passages = null;
        guarantee = null;
        selectedJoin = null;
        if (policy != null) policy.close();
        policy = null;
        if (tailUse == RoadTail.Use.REUSED) tailUse = RoadTail.Use.INVALIDATED;
        fallback = reason;
        checkedPassages = checkedSegments = 0;
        return new Result.Incomplete();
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
                costs = RoadDestinationCosts.of(assets, destination, index);
                if (costs.indexed()) policy = new AuthoredDestinationPolicy(assets, destination, costs, context.blocked(),
                    AuthoredDestinationPolicy.PREFIX_PIECES);
            }
        }
        if (!scannedMarkers && !context.climbing()) {
            var result = spatial.scan(NavigationPageId.containing(context.origin()), work,
                point -> readMarker(point, work.checkpoint()));
            if (result != null) return awaiting(result);
            scannedMarkers = true;
        }
        var result = interiors.scanExact(work, true);
        if (result == null && interiors.hasExact()) result = interiors.resolve(List.of(), true, work);
        if (result != null) return awaiting(result);

        if (!context.climbing()) {
            var pending = entrySearch.scan(work, costs);
            if (pending != null) return awaiting(pending);
        }
        joins = List.copyOf(entrySearch.candidates().values());
        interiorEntries = interiors.entries();
        interiors = null;
        if (entries.isEmpty() && interiorEntries.isEmpty() && joins.isEmpty()) return terminal = new Result.NoLegalJoin();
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
        while (checkedSegments < limit && work.available()) {
            if (checkedPassages == passages.size()) {
                if (guarantee == RouteGuarantee.FULLY_VALIDATED) break;
                var pending = extend(work);
                if (pending != null) return pending;
                continue;
            }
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
                    selectedTail = null;
                    if (journey != null) {
                        checkedSegments = Math.addExact(checkedSegments, gate.segments());
                        return terminal = new Result.NoAllowedRoute();
                    }
                    if (rejected.size() >= LABEL_LIMIT) return terminal = new Result.ResourceUnavailable();
                    rejected.add(passage.id());
                    return discard(FallbackReason.PASSAGE_BLOCKED);
                }
            }
        }
        return checkedPassages == passages.size() && guarantee == RouteGuarantee.FULLY_VALIDATED || checkedSegments >= limit
            ? null : new Result.Incomplete();
    }

    private Result window(GuidedRouteWindow previous, PathWork work) throws IOException {
        if (previous != null && !stopping) {
            stage = Stage.PASSAGE;
            long end = Math.addExact(previous.geometry().startSegment(), previous.geometry().route().segments().size());
            var pending = validate(Math.addExact(end, RouteWindowBuilder.WINDOW_SEGMENTS), work);
            // Without a legal continuation, published guidance reaches the last checked segment.
            if (pending instanceof Result.NoAllowedRoute) {
                journey.stopAt(checkedSegments);
                guarantee = RouteGuarantee.PREFIX_VALIDATED;
                stopping = true;
            } else if (pending != null) return pending;
        }
        stage = Stage.WINDOW;
        if (window == null) window = journey.guidedWindow(previous);
        var ready = window.advanceGuided(work);
        if (ready != null) {
            window = null;
            long elapsed = System.nanoTime() - started;
            if (firstUsableNanos == null) firstUsableNanos = elapsed;
            if (ready.geometry().last() && !stopping && fallback != FallbackReason.CONTINUATION_BLOCKED && minimumNanos == null)
                minimumNanos = elapsed;
            return new Result.Ready(ready);
        }
        if (window.stopped()) {
            window = null;
            stopping = false;
            return terminal;
        }
        // Validation always runs a window ahead of display, so guidance never reaches past the validated prefix.
        if (window.awaitingPassages()) throw new IllegalStateException("Guidance window outran its validated prefix");
        if (window.awaitingPhysical() != null) return new Result.AwaitingPhysical(Set.of(window.awaitingPhysical()));
        return window.awaiting() == null ? new Result.Incomplete() : new Result.AwaitingPaths(window.awaiting());
    }

    public Progress progress() {
        return new Progress(stage, attachment, destinationPolicy, fallback, tailUse, guarantee, entries.size(),
            interiorEntries == null ? 0 : interiorEntries.size(), joins.size(), rejected.size(), pathWaits, physicalWaits,
            searchWork, new PathJourneyPlanner.SelectionProgress(0, 0, 0, 0, interiorEntries != null,
                terminal instanceof Result.ResourceUnavailable ? PathJourneyPlanner.Optimality.RESOURCE_LIMITED
                    : minimumNanos != null ? PathJourneyPlanner.Optimality.MINIMUM_WITHIN_POLICY : PathJourneyPlanner.Optimality.UNPROVEN,
                firstUsableNanos, minimumNanos));
    }

    @Override public Runnable retainWork() { return worker.retain(); }
    @Override public CompletableFuture<Void> retire(Executor disposal) { return worker.retire(disposal); }

    @Override public long retainedUnits() {
        return 1L + entries.size() + rejected.size() + entrySearch.retainedUnits() + (interiors == null ? 0 : interiors.retainedUnits())
            + (interiorEntries == null ? 0 : interiorEntries.size()) + (query == null ? 0 : query.retainedUnits())
            + costs.retainedUnits() + (policy == null ? 0 : 1) + (journey == null ? 0 : journey.retainedUnits())
            + (window == null ? 0 : window.retainedUnits());
    }

    private void release() throws IOException {
        try (var direct = policy; var search = query; var itinerary = passages) {
            // Worker-owned resources are released after the last slice returns.
        }
    }
}
