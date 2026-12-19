package net.methanium.veiled.infrastructure.navigation.path;

import java.io.IOException;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.infrastructure.navigation.path.RoadDestinationCosts.Lookup;
import net.methanium.veiled.infrastructure.navigation.search.RouteWindowBuilder;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.spatial.navigation.path.PathAssetKey;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;
import net.minecraft.core.BlockPos;

final class AuthoredDestinationPolicy implements AutoCloseable {
    // PREFIX yields a validated prefix that extend() continues; FOUND means every road to the destination was checked.
    enum Step { FOUND, PREFIX, UNREACHABLE, MISSING, INCOMPLETE, SEARCH, TIED }
    // The followed continuation and, when it starts from a compiled entry connector, that validated connector.
    record Selection(JourneyPassages passages, GuidedEntryJoin join) {}

    // Road pieces per yielded prefix: each piece displays at least one segment, so this covers a window plus a margin.
    static final long PREFIX_PIECES = 2L * RouteWindowBuilder.WINDOW_SEGMENTS;
    private static final int LOOKAHEAD = 2 * RoadPages.REQUEST_BATCH_SIZE;

    private final PathGraphAccess assets;
    private final DestinationKey destination;
    private final RoadDestinationCosts costs;
    private final RoadDependencies dependencies;
    private final long prefixPieces;
    private JourneyPassages passages = new JourneyPassages(false);
    private RoadAssetKey awaiting;
    private Set<PathAssetKey> requests = Set.of();
    private int marker, interior, entryJoin;
    private AttachmentScore best;
    private PathPassage suffix;
    private GuidedEntryJoin join;
    private UUID point;
    private RoadIndex.DestinationHint next;
    private RoadIndex.Descriptor road;
    private double previousCost = Double.POSITIVE_INFINITY;
    private long followedPieces, yieldAt;
    private boolean followed, taken, complete, tied;
    private RoadTail tail;
    private int tailOffset = -1;
    private boolean reused;

    AuthoredDestinationPolicy(PathGraphAccess assets, DestinationKey destination, RoadDestinationCosts costs,
            Set<BlockPos> blocked, long prefixPieces) {
        if (!costs.indexed()) throw new IllegalArgumentException("Destination policy needs compiled destination costs");
        if (prefixPieces <= 0) throw new IllegalArgumentException("Destination policy prefix must advance");
        this.assets = assets;
        this.destination = destination;
        this.costs = costs;
        this.prefixPieces = prefixPieces;
        dependencies = new RoadDependencies(assets, blocked);
    }

    Step advance(List<LocalConnectorSearch.Attachment> entries, List<ForwardRoadQuery.InteriorEntry> interiors,
            List<RoadEntrySearch.Candidate> joins, RoadTail offered, PathWork work) throws IOException {
        if (followed) return extend(work);
        var checkpoint = work.checkpoint();
        while (marker < entries.size() && work.available()) {
            var entry = entries.get(marker);
            if (!rank(entry.point().id(), entry.cost(), entry.cost(), null, null, work))
                return rankingMissing(entries, interiors, joins, checkpoint);
            marker++;
        }
        while (interior < interiors.size() && work.available()) {
            var entry = interiors.get(interior);
            double connector = entry.attachment() == null ? 0 : entry.attachment().cost();
            if (!rank(entry.exit(), entry.suffix().cost() + connector, connector, entry.suffix(), null, work))
                return rankingMissing(entries, interiors, joins, checkpoint);
            interior++;
        }
        while (entryJoin < joins.size() && work.available()) {
            var candidate = joins.get(entryJoin);
            var continuation = candidate.continuation();
            double connector = continuation.attachment().cost();
            if (!rank(continuation.exit(), continuation.suffix().cost() + connector, connector, continuation.suffix(),
                    candidate.join(), work))
                return rankingMissing(entries, interiors, joins, checkpoint);
            entryJoin++;
        }
        if (marker < entries.size() || interior < interiors.size() || entryJoin < joins.size()) return Step.INCOMPLETE;
        if (best == null) return Step.UNREACHABLE;
        if (tied) return Step.TIED;
        point = best.pointId();
        if (suffix != null) {
            passages.append(suffix);
            followedPieces = suffix.pieces() - suffix.firstPiece();
        }
        if (offered != null) {
            tailOffset = offered.compiledOffset(point);
            if (tailOffset >= 0) tail = offered;
        }
        followed = true;
        yieldAt = prefixPieces;
        return extend(work);
    }

    boolean reusedTail() { return reused; }
    boolean complete() { return complete; }

    // Follows the selected sequence until the next prefix boundary, the destination, or a blocked road.
    Step extend(PathWork work) throws IOException {
        if (!followed || complete) throw new IllegalStateException("No destination policy continuation to extend");
        var checkpoint = work.checkpoint();
        while (work.available()) {
            if (tail != null) {
                var passage = tail.passage(tailOffset++);
                work.spend(1);
                passages.append(passage);
                reused = true;
                if (passage.terminal()) {
                    complete = true;
                    return Step.FOUND;
                }
                point = passage.origin().to();
                if (tailOffset == tail.passages()) tail = null;
                if (prefixReady(passage.pieces())) return Step.PREFIX;
                continue;
            }
            if (next == null) {
                switch (costs.lookup(point, checkpoint)) {
                    case Lookup.Pending(var page) -> { return followingMissing(page, checkpoint); }
                    case Lookup.Unknown ignored -> { return Step.SEARCH; }
                    case Lookup.Unreachable ignored -> throw new IOException("Destination policy does not advance toward its terminal");
                    case Lookup.Known(var hint) -> {
                        if (hint.cost() >= previousCost) throw new IOException("Destination policy does not advance toward its terminal");
                        next = hint;
                    }
                }
            }
            if (road == null) {
                var key = costs.road(point, next);
                try (var lease = RoadPages.acquire(assets, key, checkpoint)) {
                    if (lease == null) return followingMissing(key, checkpoint);
                    road = preferred(lease.value());
                }
            }
            int before = work.remaining();
            switch (dependencies.check(road, work)) {
                case MISSING -> { return followingMissing(dependencies.awaiting(), checkpoint); }
                case INCOMPLETE -> { return Step.INCOMPLETE; }
                case BLOCKED -> { return Step.SEARCH; }
                case ALLOWED -> {
                    if (work.remaining() == before) work.spend(1);
                    passages.append(PathPassage.paged(road));
                    if (road.destination() != null) {
                        complete = true;
                        return Step.FOUND;
                    }
                    point = road.toId();
                    boolean prefix = prefixReady(road.pieces());
                    previousCost = next.cost();
                    next = null;
                    road = null;
                    if (prefix) return Step.PREFIX;
                }
            }
        }
        return Step.INCOMPLETE;
    }

    private boolean prefixReady(long pieces) {
        followedPieces = Math.addExact(followedPieces, pieces);
        if (followedPieces < yieldAt) return false;
        yieldAt = Math.addExact(followedPieces, prefixPieces);
        return true;
    }

    private boolean rank(UUID point, double cost, double connector, PathPassage passage, GuidedEntryJoin entry, PathWork work)
            throws IOException {
        switch (costs.lookup(point, work.checkpoint())) {
            case Lookup.Pending(var page) -> {
                awaiting = page;
                return false;
            }
            case Lookup.Unreachable ignored -> work.spend(1);
            case Lookup.Unknown ignored -> throw new IllegalStateException("Destination policy is unavailable during ranking");
            case Lookup.Known(var hint) -> {
                work.spend(1);
                var candidate = new AttachmentScore(cost + hint.cost(), connector, point);
                int order = best == null ? -1 : candidate.compareTo(best);
                if (order < 0) {
                    best = candidate;
                    suffix = passage;
                    join = entry;
                    tied = false;
                } else if (order == 0 && (!Objects.equals(suffix, passage) || !Objects.equals(join, entry))) {
                    tied = true;
                }
            }
        }
        return true;
    }

    // Ranking reads independent policy records, so the next unranked candidates are requested together.
    private Step rankingMissing(List<LocalConnectorSearch.Attachment> entries, List<ForwardRoadQuery.InteriorEntry> interiors,
            List<RoadEntrySearch.Candidate> joins, Runnable checkpoint) throws IOException {
        var pages = new LinkedHashSet<PathAssetKey>();
        pages.add(awaiting);
        for (int i = marker; i < entries.size() && pages.size() < LOOKAHEAD; i++)
            requestCost(entries.get(i).point().id(), pages, checkpoint);
        for (int i = interior; i < interiors.size() && pages.size() < LOOKAHEAD; i++)
            requestCost(interiors.get(i).exit(), pages, checkpoint);
        for (int i = entryJoin; i < joins.size() && pages.size() < LOOKAHEAD; i++)
            requestCost(joins.get(i).road().toId(), pages, checkpoint);
        requests = Collections.unmodifiableSet(pages);
        return Step.MISSING;
    }

    private void requestCost(UUID point, Set<PathAssetKey> pages, Runnable checkpoint) throws IOException {
        if (costs.lookup(point, checkpoint) instanceof Lookup.Pending(var page)) pages.add(page);
    }

    // Routing metadata along the selected policy comes first, then the first display window, then deeper routing.
    private Step followingMissing(RoadAssetKey key, Runnable checkpoint) throws IOException {
        awaiting = key;
        var pages = new LinkedHashSet<PathAssetKey>();
        if (key instanceof RoadAssetKey.Dependencies) pages.addAll(dependencies.requestedPages(checkpoint));
        else pages.add(key);
        costs.lookahead(point, pages, RoadPages.REQUEST_BATCH_SIZE, checkpoint);
        if (!taken && passages.size() > 0) {
            var first = passages.get(0);
            RoadPages.requestIfMissing(assets, pages, first.key(first.firstChunk()), checkpoint);
        }
        costs.lookahead(point, pages, LOOKAHEAD, checkpoint);
        requests = Collections.unmodifiableSet(pages);
        return Step.MISSING;
    }

    private RoadIndex.Descriptor preferred(RoadIndex.Page page) throws IOException {
        if (next.nextPoint() == null && page instanceof RoadIndex.Approach(var approach)
                && approach.id() == next.nextPassage() && point.equals(approach.fromId())
                && destination.equals(approach.destination())) return approach;
        if (next.nextPoint() != null && page instanceof RoadIndex.Outgoing(var routes, var ignored)) {
            for (var candidate : routes) {
                if (candidate.id() == next.nextPassage() && point.equals(candidate.fromId())
                        && next.nextPoint().equals(candidate.toId())) return candidate;
            }
        }
        throw new IOException("Destination policy names a missing directed passage");
    }

    Set<PathAssetKey> awaiting() { return requests; }

    // Hands the itinerary to the caller after PREFIX or FOUND; extend() keeps appending to it until FOUND.
    Selection takeSelection() {
        taken = true;
        return new Selection(passages, join);
    }

    @Override public void close() throws IOException {
        if (!taken) passages.close();
    }
}
