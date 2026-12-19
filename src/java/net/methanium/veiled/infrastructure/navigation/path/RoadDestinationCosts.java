package net.methanium.veiled.infrastructure.navigation.path;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.spatial.navigation.path.PathAssetKey;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;

// Compiled remaining costs to one destination, from inline hints or separately paged policy records.
final class RoadDestinationCosts {
    sealed interface Lookup {
        record Known(RoadIndex.DestinationHint hint) implements Lookup {}
        record Unreachable() implements Lookup {}
        record Unknown() implements Lookup {}
        record Pending(RoadAssetKey.Policy page) implements Lookup {}
    }

    static final RoadDestinationCosts NONE = new RoadDestinationCosts(null, null, null, 0, false);
    private static final Lookup UNREACHABLE = new Lookup.Unreachable();
    private static final Lookup UNKNOWN = new Lookup.Unknown();
    private static final int RESIDENT_PAGES = 16;

    private final PathGraphAccess assets;
    private final DestinationKey destination;
    private final RoadIndex.Destination inline;
    private final long pages;
    private final boolean ranged;
    private final Map<Long, RoadIndex.Policy> resident = new LinkedHashMap<>(RESIDENT_PAGES, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Long, RoadIndex.Policy> eldest) {
            return size() > RESIDENT_PAGES;
        }
    };

    private RoadDestinationCosts(PathGraphAccess assets, DestinationKey destination, RoadIndex.Destination inline, long pages,
            boolean ranged) {
        this.assets = assets;
        this.destination = destination;
        this.inline = inline;
        this.pages = pages;
        this.ranged = ranged;
    }

    static RoadDestinationCosts of(PathGraphAccess assets, DestinationKey destination, RoadIndex.Destination index) {
        if (index == null) return NONE;
        if (index.policyPages() > 0)
            return new RoadDestinationCosts(assets, destination, null, index.policyPages(), index.rangedPolicy());
        return index.hints().isEmpty() ? NONE : new RoadDestinationCosts(assets, destination, index, 0, false);
    }

    // Both representations certify completeness, so a point without a record cannot reach the destination.
    boolean indexed() { return inline != null || pages > 0; }

    long records() {
        return inline != null ? RoadIndex.MAX_DESTINATION_HINTS
            : Math.min(pages, Long.MAX_VALUE / RoadIndex.POLICY_RECORDS_PER_PAGE) * RoadIndex.POLICY_RECORDS_PER_PAGE;
    }

    Lookup lookup(UUID point, Runnable checkpoint) throws IOException {
        if (!indexed()) return UNKNOWN;
        if (inline != null) return known(inline.hint(point));

        long ordinal = ranged ? pages - 1 : RoadIndex.policyPage(point, pages);
        for (int level = 0; ordinal >= 0; level++) {
            if (level == Long.SIZE) throw new IOException("Destination policy range tree is too deep");
            checkpoint.run();
            var page = resident.get(ordinal);
            if (page == null) {
                var key = new RoadAssetKey.Policy(destination, ordinal);
                try (var lease = RoadPages.acquire(assets, key, checkpoint)) {
                    if (lease == null) return new Lookup.Pending(key);
                    if (!(lease.value() instanceof RoadIndex.Policy policy) || policy.pages() != (ranged ? 0 : pages)
                            || !policy.ranges().isEmpty() && policy.ranges().getLast().page() >= ordinal)
                        throw new IOException("Missing or invalid destination policy page: " + key);
                    page = policy;
                }
                resident.put(ordinal, page);
            }
            if (page.ranges().isEmpty()) return known(page.hint(point));
            ordinal = page.range(point);
        }
        return UNREACHABLE;
    }

    // Requests the policy records and directed road pages along the preferred continuation from a point.
    void lookahead(UUID point, Set<PathAssetKey> requests, int limit, Runnable checkpoint) throws IOException {
        for (int step = 0; point != null && step < limit && requests.size() < limit; step++) {
            switch (lookup(point, checkpoint)) {
                case Lookup.Pending(var page) -> {
                    requests.add(page);
                    return;
                }
                case Lookup.Unreachable _, Lookup.Unknown _ -> { return; }
                case Lookup.Known(var hint) -> {
                    RoadPages.requestIfMissing(assets, requests, road(point, hint), checkpoint);
                    point = hint.nextPoint();
                }
            }
        }
    }

    RoadAssetKey road(UUID point, RoadIndex.DestinationHint hint) {
        return hint.nextPoint() == null ? new RoadAssetKey.Approach(point, destination)
            : new RoadAssetKey.Outgoing(point, hint.nextRoadPage());
    }

    // Inline hints stay accounted by the destination page's owner.
    long retainedUnits() {
        long units = 0;
        for (var page : resident.values()) units += page.retainedUnits();
        return units;
    }

    private static Lookup known(RoadIndex.DestinationHint hint) {
        return hint == null ? UNREACHABLE : new Lookup.Known(hint);
    }
}
