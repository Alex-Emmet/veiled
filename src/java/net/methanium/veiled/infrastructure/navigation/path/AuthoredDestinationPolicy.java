package net.methanium.veiled.infrastructure.navigation.path;

import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.spatial.navigation.path.PathAssetKey;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.minecraft.core.BlockPos;

final class AuthoredDestinationPolicy implements AutoCloseable {
    enum Step { FOUND, UNREACHABLE, MISSING, INCOMPLETE, SEARCH }

    private final PathGraphAccess assets;
    private final DestinationKey destination;
    private final long pages;
    private final RoadDependencies dependencies;
    private JourneyPassages passages = new JourneyPassages(false);
    private PathAssetKey awaiting;
    private int marker, interior;
    private AttachmentScore best;
    private PathPassage suffix;
    private UUID point;
    private RoadIndex.DestinationHint next;
    private RoadIndex.Descriptor road;
    private double previousCost = Double.POSITIVE_INFINITY;
    private boolean followed;

    AuthoredDestinationPolicy(PathGraphAccess assets, DestinationKey destination, long pages, Set<BlockPos> blocked) {
        this.assets = assets;
        this.destination = destination;
        this.pages = pages;
        dependencies = new RoadDependencies(assets, blocked);
    }

    Step advance(List<LocalConnectorSearch.Attachment> entries, List<ForwardRoadQuery.InteriorEntry> interiors,
            PathWork work) throws IOException {
        while (marker < entries.size() && work.available()) {
            var entry = entries.get(marker);
            if (!rank(entry.point().id(), entry.cost(), entry.cost(), null, work)) return Step.MISSING;
            marker++;
        }
        while (interior < interiors.size() && work.available()) {
            var entry = interiors.get(interior);
            double connector = entry.attachment() == null ? 0 : entry.attachment().cost();
            if (!rank(entry.exit(), entry.suffix().cost() + connector, connector, entry.suffix(), work)) return Step.MISSING;
            interior++;
        }
        if (marker < entries.size() || interior < interiors.size()) return Step.INCOMPLETE;
        if (best == null) return Step.UNREACHABLE;
        if (!followed) {
            point = best.pointId();
            if (suffix != null) passages.append(suffix);
            followed = true;
        }

        while (work.available()) {
            if (next == null) {
                try (var lease = policy(point, work)) {
                    if (lease == null) return Step.MISSING;
                    next = hint(lease, point);
                    if (next == null || next.cost() >= previousCost)
                        throw new IOException("Destination policy does not advance toward its terminal");
                }
            }
            if (road == null) {
                var key = next.nextPoint() == null ? new RoadAssetKey.Approach(point, destination)
                    : new RoadAssetKey.Outgoing(point, next.nextRoadPage());
                awaiting = key;
                try (var lease = RoadPages.acquire(assets, key, work.checkpoint())) {
                    if (lease == null) return Step.MISSING;
                    road = preferred(lease.value());
                }
            }
            int before = work.remaining();
            switch (dependencies.check(road, work)) {
                case MISSING -> {
                    awaiting = dependencies.awaiting();
                    return Step.MISSING;
                }
                case INCOMPLETE -> { return Step.INCOMPLETE; }
                case BLOCKED -> { return Step.SEARCH; }
                case ALLOWED -> {
                    if (work.remaining() == before) work.spend(1);
                    passages.append(PathPassage.paged(road));
                    if (road.destination() != null) return Step.FOUND;
                    point = road.toId();
                    previousCost = next.cost();
                    next = null;
                    road = null;
                }
            }
        }
        return Step.INCOMPLETE;
    }

    private boolean rank(UUID point, double cost, double connector, PathPassage passage, PathWork work) throws IOException {
        try (var lease = policy(point, work)) {
            if (lease == null) return false;
            work.spend(1);
            var hint = hint(lease, point);
            if (hint == null) return true;
            var candidate = new AttachmentScore(cost + hint.cost(), connector, point);
            if (best == null || candidate.compareTo(best) < 0) {
                best = candidate;
                suffix = passage;
            }
            return true;
        }
    }

    private PathGraphAccess.Asset.Available<RoadIndex.Page> policy(UUID point, PathWork work) throws IOException {
        var key = new RoadAssetKey.Policy(destination, RoadIndex.policyPage(point, pages));
        awaiting = key;
        return RoadPages.acquire(assets, key, work.checkpoint());
    }

    private RoadIndex.DestinationHint hint(PathGraphAccess.Asset.Available<RoadIndex.Page> lease, UUID point) throws IOException {
        if (!(lease.value() instanceof RoadIndex.Policy policy) || policy.pages() != pages)
            throw new IOException("Missing or invalid destination policy page: " + awaiting);
        return policy.hint(point);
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

    Set<PathAssetKey> awaiting() { return Set.of(awaiting); }

    JourneyPassages takePassages() {
        var result = passages;
        passages = null;
        return result;
    }

    @Override public void close() throws IOException {
        if (passages != null) passages.close();
    }
}
