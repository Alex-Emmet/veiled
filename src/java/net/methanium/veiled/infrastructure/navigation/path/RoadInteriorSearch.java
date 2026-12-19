package net.methanium.veiled.infrastructure.navigation.path;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import net.methanium.veiled.spatial.navigation.path.PathAssetKey;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeKind;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGraphAccess;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPagePending;
import net.minecraft.world.phys.Vec3;

final class RoadInteriorSearch {
    private static final int ENTRY_LIMIT = 40_000;

    private final PathGraphAccess assets;
    private final NavigationGraphAccess graph;
    private final PathSearchContext context;
    private final RoadIndex.Destination destination;
    private final boolean exactOnly;
    private final PathPassage.Gate gate;
    private final RoadDependencies dependencies;
    private final ArrayList<NavigationPageId> pages = new ArrayList<>();
    private final List<RoadIndex.Entry> exact = new ArrayList<>();
    private final List<RoadIndex.Entry> nearby = new ArrayList<>();
    private Map<CompiledPathNetwork.Point, LocalConnectorSearch.Attachment> byPoint;
    private final List<ForwardRoadQuery.InteriorEntry> resolved = new ArrayList<>();
    private int page, offset, resolving;
    private long ordinal;
    private boolean scanned, exactScanned, eligibleExact;
    private RoadIndex.InteriorRange exactRange;
    private long exactOrdinal;
    private int exactOffset;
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
        pages.add(center);
        if (!exactOnly) {
            var cursor = PathAttachmentPolicy.DEFAULT.pages(origin);
            while (cursor.page() != null) {
                if (!cursor.page().equals(center)) pages.add(cursor.page());
                cursor.advance();
            }
        }
    }

    PathJourneyPlanner.Result scanExact(PathWork work, boolean exactAllowed) throws IOException {
        if (!exactAllowed || exactScanned) return null;
        if (!(graph instanceof NavigationGraphAccess.Sharded sharded)
                || !PagedNavigationFile.indexedDestinationPolicies(sharded.identity().formatVersion())) {
            var pending = scan(work, true, 1);
            exactScanned = pending == null;
            return pending;
        }
        var origin = context.origin();
        if (exactRange == null) {
            if (!work.available()) return new PathJourneyPlanner.Result.Incomplete();
            var key = new RoadAssetKey.InteriorOrigin(origin);
            try (var lease = RoadPages.acquire(assets, key, work.checkpoint())) {
                if (lease == null) return new PathJourneyPlanner.Result.AwaitingPaths(Set.of(key));
                work.spend(1);
                if (lease.value() instanceof RoadIndex.Absent) {
                    exactScanned = true;
                    return null;
                }
                if (!(lease.value() instanceof RoadIndex.InteriorRange range))
                    throw new IOException("Invalid exact interior range: " + key);
                exactRange = range;
                exactOrdinal = range.firstOrdinal();
            }
        }
        while (exactOrdinal <= exactRange.lastOrdinal() && work.available()) {
            var key = new RoadAssetKey.Interior(pages.getFirst(), exactOrdinal);
            try (var lease = RoadPages.acquire(assets, key, work.checkpoint())) {
                if (lease == null) return new PathJourneyPlanner.Result.AwaitingPaths(Set.of(key));
                if (!(lease.value() instanceof RoadIndex.Interior(var values, var more))
                        || !more && exactOrdinal < exactRange.lastOrdinal() || values.isEmpty())
                    throw new IOException("Missing indexed interior road page: " + key);
                while (exactOffset < values.size() && work.take()) {
                    var value = values.get(exactOffset++);
                    if (!value.position().equals(origin)) continue;
                    if (exact.size() == ENTRY_LIMIT) return new PathJourneyPlanner.Result.ResourceUnavailable();
                    exact.add(value);
                }
                if (exactOffset < values.size()) return new PathJourneyPlanner.Result.Incomplete();
                exactOffset = 0;
                if (exactOrdinal == exactRange.lastOrdinal()) {
                    if (exact.isEmpty()) throw new IOException("Exact interior range contains no matching origin: " + key);
                    exactScanned = true;
                    return null;
                }
                exactOrdinal++;
            }
        }
        return new PathJourneyPlanner.Result.Incomplete();
    }

    PathJourneyPlanner.Result scan(PathWork work, boolean exactAllowed) throws IOException {
        return scan(work, exactAllowed, pages.size());
    }

    private PathJourneyPlanner.Result scan(PathWork work, boolean exactAllowed, int pageLimit) throws IOException {
        if (scanned) return null;
        while (page < Math.min(pageLimit, pages.size())) {
            if (!work.available()) return new PathJourneyPlanner.Result.Incomplete();
            var key = new RoadAssetKey.Interior(pages.get(page), ordinal);
            try (var lease = RoadPages.acquire(assets, key, work.checkpoint())) {
                if (lease == null) return request(key, work.checkpoint());
                if (lease.value() instanceof RoadIndex.Absent absent && ordinal == 0) {
                    work.spend(1);
                    var coordinate = key.coordinate();
                    if (absent.spatialSuccessor() != null && absent.spatialSuccessor().compareTo(coordinate) <= 0)
                        throw new IOException("Invalid interior spatial successor: " + key);
                    pages.subList(page + 1, pages.size()).removeIf(next -> absent.coversAfter(coordinate, next));
                    page++;
                    continue;
                }
                if (!(lease.value() instanceof RoadIndex.Interior(var values, var more)) || values.isEmpty()
                        || values.size() > RoadIndex.RECORDS_PER_PAGE || more && values.size() != RoadIndex.RECORDS_PER_PAGE)
                    throw new IOException("Invalid interior road page: " + key);
                while (offset < values.size() && work.take()) {
                    var entry = values.get(offset++);
                    if (exactAllowed && entry.position().equals(context.origin())) {
                        if (exact.size() == ENTRY_LIMIT) return new PathJourneyPlanner.Result.ResourceUnavailable();
                        exact.add(entry);
                    } else if (!exactOnly && PathAttachmentPolicy.DEFAULT.contains(context.origin(), entry.position())) {
                        if (nearby.size() == ENTRY_LIMIT) return new PathJourneyPlanner.Result.ResourceUnavailable();
                        nearby.add(entry);
                    }
                }
                if (offset < values.size()) return new PathJourneyPlanner.Result.Incomplete();
                offset = 0;
                if (more) {
                    ordinal++;
                } else {
                    ordinal = 0;
                    page++;
                }
            }
        }
        scanned = page == pages.size();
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
    List<ForwardRoadQuery.InteriorEntry> entries() { return List.copyOf(resolved); }

    void resetResolution() {
        resolving = 0;
        byPoint = null;
        resolved.clear();
        checking = null;
        summaryRoad = null;
    }

    PathJourneyPlanner.Result resolve(List<LocalConnectorSearch.Attachment> attachments, boolean atOrigin, PathWork work) throws IOException {
        var options = atOrigin ? exact : nearby;
        if (!atOrigin && byPoint == null) {
            byPoint = new HashMap<>();
            for (var attachment : attachments) byPoint.put(attachment.point(), attachment);
        }
        while (resolving < options.size() && work.available()) {
            var entry = options.get(resolving);
            var attachment = atOrigin ? null : byPoint.get(point(entry));
            int before = work.remaining();
            if (atOrigin || attachment != null) {
                var pending = check(entry, attachment, atOrigin, work);
                if (pending != null) return pending;
            }
            if (work.remaining() == before) work.spend(1);
            resolving++;
        }
        return resolving == options.size() ? null : new PathJourneyPlanner.Result.Incomplete();
    }

    private PathJourneyPlanner.Result check(RoadIndex.Entry entry, LocalConnectorSearch.Attachment attachment,
            boolean atOrigin, PathWork work) throws IOException {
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

    long retainedUnits() { return pages.size() + exact.size() + nearby.size() + resolved.size() + (byPoint == null ? 0 : byPoint.size()); }

    private static CompiledPathNetwork.Point point(RoadIndex.Entry entry) {
        return new CompiledPathNetwork.Point(entry.fromId(), entry.position(), entry.witness());
    }

}
