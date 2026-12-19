package net.methanium.veiled.infrastructure.navigation.path;

import java.io.IOException;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.function.Predicate;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.minecraft.world.phys.Vec3;

final class SpatialRoadPages {
    @FunctionalInterface
    interface MarkerReader {
        PathJourneyPlanner.Result read(CompiledPathNetwork.Point point) throws IOException;
    }

    private record Page(NavigationPageId id, double distanceSquared) {}
    private static final Comparator<Page> NEAREST = Comparator.comparingDouble(Page::distanceSquared)
        .thenComparing(Page::id);

    private final PathGraphAccess assets;
    private final Vec3 origin;
    private final PathAttachmentPolicy policy;
    private final PriorityQueue<Page> pages = new PriorityQueue<>(NEAREST);
    private NavigationPageId scanning;
    private long ordinal;
    private int offset;

    SpatialRoadPages(PathGraphAccess assets, Vec3 origin, PathAttachmentPolicy policy) {
        this.assets = assets;
        this.origin = origin;
        this.policy = policy;
    }

    void begin(NavigationPageId center) {
        var cursor = policy.pages(origin);
        while (cursor.page() != null) {
            var id = cursor.page();
            if (!id.equals(center)) {
                double dx = axisDistance(origin.x, id.x());
                double dy = axisDistance(origin.y, id.y());
                double dz = axisDistance(origin.z, id.z());
                pages.add(new Page(id, dx * dx + dy * dy + dz * dz));
            }
            cursor.advance();
        }
    }

    PathJourneyPlanner.Result collect(PathWork work, MarkerReader reader) throws IOException {
        return collect(work, reader, null);
    }

    PathJourneyPlanner.Result collect(PathWork work, MarkerReader reader, Predicate<NavigationPageId> included) throws IOException {
        while (true) {
            var page = included == null ? pages.peek()
                : pages.stream().filter(next -> included.test(next.id())).min(NEAREST).orElse(null);
            if (page == null) return null;
            var pending = scan(page.id(), work, reader);
            if (pending instanceof PathJourneyPlanner.Result.AwaitingPaths waiting) {
                var requests = new LinkedHashSet<>(waiting.assets());
                for (var next : pages.stream().filter(next -> !next.id().equals(page.id()) && (included == null || included.test(next.id())))
                        .sorted(NEAREST).limit(RoadPages.REQUEST_BATCH_SIZE - 1).toList()) {
                    RoadPages.requestIfMissing(assets, requests, new RoadAssetKey.Spatial(next.id(), 0), work.checkpoint());
                }
                return new PathJourneyPlanner.Result.AwaitingPaths(Collections.unmodifiableSet(requests));
            }
            if (pending != null) return pending;
            if (included == null) pages.remove();
            else pages.remove(page);
        }
    }

    PathJourneyPlanner.Result scan(NavigationPageId coordinate, PathWork work, MarkerReader reader) throws IOException {
        scanning = coordinate;
        while (work.available()) {
            var key = new RoadAssetKey.Spatial(coordinate, ordinal);
            try (var lease = RoadPages.acquire(assets, key, work.checkpoint())) {
                if (lease == null) return new PathJourneyPlanner.Result.AwaitingPaths(Set.of(key));
                if (lease.value() instanceof RoadIndex.Absent absent && ordinal == 0) {
                    work.spend(1);
                    if (absent.spatialSuccessor() != null && absent.spatialSuccessor().compareTo(coordinate) <= 0)
                        throw new IOException("Invalid road spatial successor: " + key);
                    pages.removeIf(page -> absent.coversAfter(coordinate, page.id()));
                    scanning = null;
                    return null;
                }
                if (!(lease.value() instanceof RoadIndex.Spatial(var points, var more)) || points.isEmpty()
                        || points.size() > RoadIndex.RECORDS_PER_PAGE
                        || more && points.size() != RoadIndex.RECORDS_PER_PAGE)
                    throw new IOException("Invalid road spatial page: " + key);
                while (offset < points.size() && work.available()) {
                    var result = reader.read(points.get(offset));
                    if (result != null) return result;
                    work.spend(1);
                    offset++;
                }
                if (offset < points.size()) return new PathJourneyPlanner.Result.Incomplete();
                offset = 0;
                if (!more) {
                    ordinal = 0;
                    scanning = null;
                    return null;
                }
                ordinal++;
            }
        }
        return new PathJourneyPlanner.Result.Incomplete();
    }

    NavigationPageId page() {
        if (scanning != null) return scanning;
        return pages.isEmpty() ? null : pages.element().id();
    }
    long ordinal() { return ordinal; }
    int offset() { return offset; }
    int retainedUnits() { return pages.size(); }

    private static double axisDistance(double position, int pageCoordinate) {
        double lower = (double) pageCoordinate * NavigationPageId.BLOCKS_PER_SIDE;
        return Math.abs(position - Math.clamp(position, lower, lower + NavigationPageId.BLOCKS_PER_SIDE));
    }
}
