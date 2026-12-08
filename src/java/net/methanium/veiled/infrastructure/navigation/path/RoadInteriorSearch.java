package net.methanium.veiled.infrastructure.navigation.path;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import net.methanium.veiled.spatial.navigation.path.PathAssetKey;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeKind;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGraphAccess;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPagePending;
import net.minecraft.world.phys.Vec3;

final class RoadInteriorSearch {
    private static final int MAX_NEARBY_PAGES = 5;
    private static final int MAX_NEARBY_ENTRIES = 5;
    private static final int MAX_EXACT_ENTRIES = 40_000;

    private final PathGraphAccess assets;
    private final NavigationGraphAccess graph;
    private final PathSearchContext context;
    private final RoadIndex.Destination destination;
    private final boolean exactOnly;
    private final PathPassage.Gate gate;
    private final RoadDependencies dependencies;
    private final List<NavigationPageId> pages;
    private final List<RoadIndex.Entry> exact = new ArrayList<>();
    private final TreeSet<RoadIndex.Entry> nearby;
    private final List<ForwardRoadQuery.InteriorEntry> resolved = new ArrayList<>();
    private int page, offset, resolving;
    private long ordinal;
    private boolean scanned, eligibleExact;
    private ForwardRoadQuery.InteriorEntry checking;
    private RoadIndex.Descriptor summaryRoad;

    RoadInteriorSearch(PathGraphAccess assets, NavigationGraphAccess graph, PathSearchContext context,
            RoadIndex.Destination destination, boolean exactAllowed) {
        this(assets, graph, context, destination, exactAllowed, false);
    }

    RoadInteriorSearch(PathGraphAccess assets, NavigationGraphAccess graph, PathSearchContext context,
            RoadIndex.Destination destination, boolean exactAllowed, boolean exactOnly) {
        this.assets = assets;
        this.graph = graph;
        this.context = context;
        this.destination = destination;
        this.exactOnly = exactOnly;
        gate = new PathPassage.Gate(assets, context);
        dependencies = new RoadDependencies(assets, context.blocked());
        var origin = context.origin();
        var center = NavigationPageId.containing(origin);
        var buckets = new ArrayList<NavigationPageId>();
        if (exactAllowed || !destination.hints().isEmpty()) buckets.add(center);
        if (!exactOnly && !destination.hints().isEmpty()) {
            var neighbors = new ArrayList<NavigationPageId>();
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx != 0 || dy != 0 || dz != 0)
                            neighbors.add(NavigationPageId.at(center.x() + dx, center.y() + dy, center.z() + dz));
                    }
                }
            }
            neighbors.sort(Comparator.comparingDouble(bucket -> centerOf(bucket).distanceToSqr(origin)));
            buckets.addAll(neighbors.subList(0, MAX_NEARBY_PAGES - 1));
        }
        pages = List.copyOf(buckets);
        nearby = new TreeSet<>(Comparator.comparingDouble((RoadIndex.Entry entry) -> entry.position().distanceToSqr(origin))
            .thenComparing(RoadIndex.Entry::witness).thenComparing(RoadIndex.Entry::fromId)
            .thenComparingLong(RoadIndex.Entry::outgoingPage).thenComparingInt(RoadIndex.Entry::outgoingOffset)
            .thenComparingLong(RoadIndex.Entry::firstPiece));
    }

    PathJourneyPlanner.Result scan(PathWork work, boolean exactAllowed) throws IOException {
        if (scanned) return null;
        while (page < pages.size()) {
            if (!work.available()) return new PathJourneyPlanner.Result.Incomplete();
            var key = new RoadAssetKey.Interior(pages.get(page), ordinal);
            try (var lease = RoadPages.acquire(assets, key, work.checkpoint())) {
                if (lease == null) return request(key, work.checkpoint());
                if (lease.value() instanceof RoadIndex.Absent && ordinal == 0) {
                    work.spend(1);
                    page++;
                    continue;
                }
                if (!(lease.value() instanceof RoadIndex.Interior(var values, var more)) || values.isEmpty()
                        || values.size() > RoadIndex.RECORDS_PER_PAGE || more && values.size() != RoadIndex.RECORDS_PER_PAGE)
                    throw new IOException("Invalid interior road page: " + key);
                while (offset < values.size() && work.take()) {
                    var entry = values.get(offset++);
                    if (exactAllowed && entry.position().equals(context.origin())) {
                        if (exact.size() == MAX_EXACT_ENTRIES) return new PathJourneyPlanner.Result.ResourceUnavailable();
                        exact.add(entry);
                    } else if (!exactOnly) {
                        nearby.add(entry);
                        if (nearby.size() > MAX_NEARBY_ENTRIES) nearby.pollLast();
                    }
                }
                if (offset < values.size()) return new PathJourneyPlanner.Result.Incomplete();
                offset = 0;
                if (more && page == 0) {
                    ordinal++;
                } else {
                    ordinal = 0;
                    page++;
                    if (!exact.isEmpty()) break;
                }
            }
        }
        scanned = true;
        return null;
    }

    private PathJourneyPlanner.Result request(RoadAssetKey.Interior key, Runnable checkpoint) {
        var requests = new LinkedHashSet<PathAssetKey>();
        requests.add(key);
        if (page > 0) {
            for (int next = page + 1; next < pages.size() && requests.size() < RoadPages.REQUEST_BATCH_SIZE; next++)
                RoadPages.requestIfMissing(assets, requests, new RoadAssetKey.Interior(pages.get(next), 0), checkpoint);
        }
        return new PathJourneyPlanner.Result.AwaitingPaths(Collections.unmodifiableSet(requests));
    }

    boolean hasExact() { return !exact.isEmpty(); }
    boolean eligibleExact() { return eligibleExact; }
    List<CompiledPathNetwork.Point> targets() { return nearby.stream().map(RoadInteriorSearch::point).distinct().toList(); }
    Set<CompiledPathNetwork.Point> targetSet() { return Set.copyOf(targets()); }
    List<ForwardRoadQuery.InteriorEntry> entries() { return List.copyOf(resolved); }

    void resetResolution() {
        resolving = 0;
        resolved.clear();
        checking = null;
        summaryRoad = null;
    }

    PathJourneyPlanner.Result resolve(List<LocalConnectorSearch.Attachment> attachments, boolean atOrigin, double incumbent,
            PathWork work) throws IOException {
        var options = atOrigin ? exact : List.copyOf(nearby);
        while (resolving < options.size() && work.available()) {
            var entry = options.get(resolving);
            var attachment = atOrigin ? null : attachments.stream().filter(candidate -> candidate.point().equals(point(entry)))
                .findFirst().orElse(null);
            int before = work.remaining();
            if (atOrigin || attachment != null) {
                var pending = check(entry, attachment, atOrigin, incumbent, work);
                if (pending != null) return pending;
            }
            if (work.remaining() == before) work.spend(1);
            resolving++;
        }
        return resolving == options.size() ? null : new PathJourneyPlanner.Result.Incomplete();
    }

    private PathJourneyPlanner.Result check(RoadIndex.Entry entry, LocalConnectorSearch.Attachment attachment,
            boolean atOrigin, double incumbent, PathWork work) throws IOException {
        if (checking == null) {
            try {
                var node = graph.requireNode(entry.witness(), work.checkpoint()).geometry();
                if (!node.position().equals(entry.position())) throw new IOException("Interior road witness position mismatch");
                if (atOrigin && (node.kind() == NavigationNodeKind.LADDER) != context.climbing()) return null;
            } catch (NavigationPagePending pending) {
                return new PathJourneyPlanner.Result.AwaitingPhysical(Set.of(pending.key()));
            }
            var key = new RoadAssetKey.Outgoing(entry.fromId(), entry.outgoingPage());
            try (var lease = RoadPages.acquire(assets, key, work.checkpoint())) {
                if (lease == null) return new PathJourneyPlanner.Result.AwaitingPaths(Set.of(key));
                if (!(lease.value() instanceof RoadIndex.Outgoing outgoing) || entry.outgoingOffset() >= outgoing.routes().size())
                    throw new IOException("Missing interior road direction: " + key);
                var road = outgoing.routes().get(entry.outgoingOffset());
                if (!entry.fromId().equals(road.fromId()) || road.destination() != null || entry.firstPiece() >= road.pieces())
                    throw new IOException("Invalid interior road direction: " + key);
                var hint = exactOnly ? null : destination.hint(road.toId());
                if (!exactOnly && !destination.hints().isEmpty() && hint == null) return null;
                double connector = attachment == null ? 0 : attachment.cost();
                if (hint != null && connector + entry.position().distanceTo(road.to()) + hint.cost() > incumbent + 1e-6)
                    return null;
                var suffix = PathPassage.suffix(road, entry);
                if (exactOnly) {
                    var suffixKey = new RoadAssetKey.Suffix(road.id(), suffix.firstChunk());
                    try (var summary = RoadPages.acquire(assets, suffixKey, work.checkpoint())) {
                        if (summary == null) return new PathJourneyPlanner.Result.AwaitingPaths(Set.of(suffixKey));
                        if (summary.value() instanceof RoadIndex.Suffix(var costs)) {
                            if (costs.size() != Math.min(RoadIndex.PIECES_PER_PAGE,
                                    road.pieces() - suffix.firstChunk() * RoadIndex.PIECES_PER_PAGE + 1))
                                throw new IOException("Invalid road suffix extent: " + suffixKey);
                            suffix = suffix.withCost(costs.get(suffix.firstOffset()));
                            if ((context.boundary() == null || context.boundary().volumes().isEmpty())
                                    && context.seedGeometry().obstacles().boxes().isEmpty()) summaryRoad = road;
                        } else if (!(summary.value() instanceof RoadIndex.Absent) || destination.policyPages() > 0) {
                            throw new IOException("Invalid road suffix: " + suffixKey);
                        }
                    }
                }
                checking = new ForwardRoadQuery.InteriorEntry(road.toId(), suffix, attachment);
                if (atOrigin && !exactOnly) eligibleExact = true;
            }
        }
        var suffix = checking.suffix();
        var availability = summaryRoad == null ? gate.check(suffix, work) : dependencies.check(summaryRoad, suffix.firstPiece(), work);
        return switch (availability) {
            case MISSING -> new PathJourneyPlanner.Result.AwaitingPaths(Set.of(summaryRoad == null ? gate.awaiting() : dependencies.awaiting()));
            case INCOMPLETE -> new PathJourneyPlanner.Result.Incomplete();
            case BLOCKED, ALLOWED -> {
                if (availability == PathPassage.Availability.ALLOWED) {
                    if (atOrigin) eligibleExact = true;
                    if (suffix.cost() == 0) suffix = suffix.withCost(gate.cost());
                    resolved.add(new ForwardRoadQuery.InteriorEntry(checking.exit(), suffix, attachment));
                }
                checking = null;
                summaryRoad = null;
                yield null;
            }
        };
    }

    long retainedUnits() { return pages.size() + exact.size() + nearby.size() + resolved.size(); }

    private static CompiledPathNetwork.Point point(RoadIndex.Entry entry) {
        return new CompiledPathNetwork.Point(entry.fromId(), entry.position(), entry.witness());
    }

    private static Vec3 centerOf(NavigationPageId page) {
        int side = NavigationPageId.BLOCKS_PER_SIDE;
        return new Vec3((page.x() + .5) * side, (page.y() + .5) * side, (page.z() + .5) * side);
    }
}
