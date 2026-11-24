package net.methanium.veiled.infrastructure.navigation.path;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.methanium.veiled.infrastructure.navigation.graph.TraversalType;
import net.methanium.veiled.infrastructure.navigation.search.NavigationRoute;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

public final class GuidanceJourney {
    private static final int WINDOW_SEGMENTS = 256;
    private static final int OVERLAP_SEGMENTS = 4;

    private record Cursor(int entry, int passage, long chunk, int piece) {}

    public static final class Window {
        private final NavigationRoute route;
        private final long startSegment;
        private final Cursor next;
        private final boolean last;

        private Window(NavigationRoute route, long startSegment, Cursor next, boolean last) {
            this.route = route;
            this.startSegment = startSegment;
            this.next = next;
            this.last = last;
        }

        public NavigationRoute route() { return route; }
        public long startSegment() { return startSegment; }
        public boolean last() { return last; }
        public boolean shouldPrefetch(int displayedSegment) {
            return !last && displayedSegment >= route.segments().size() - 24;
        }
    }

    private final NavigationRoute entry;
    private final Set<BlockPos> entryPortals;
    private final List<PathPassage> itinerary;

    GuidanceJourney(NavigationRoute entry, Set<BlockPos> entryPortals, List<PathPassage> itinerary) {
        this.entry = entry;
        this.entryPortals = entryPortals;
        this.itinerary = List.copyOf(itinerary);
    }

    long retainedUnits() {
        return entry.waypoints().size() + entry.segments().size() + entryPortals.size() + 1L + itinerary.size();
    }

    final class WindowBuilder {
        private final List<Vec3> points = new ArrayList<>();
        private final List<TraversalType> types = new ArrayList<>();
        private final long startSegment;
        private int entryEdge, passageIndex, piece;
        private long chunk;
        private PathAssetKey awaiting;

        WindowBuilder(Window previous) {
            if (previous == null) {
                startSegment = 0;
                points.add(entry.waypoints().getFirst());
            } else {
                int first = Math.max(0, previous.route.segments().size() - OVERLAP_SEGMENTS);
                startSegment = previous.startSegment + first;
                points.addAll(previous.route.waypoints().subList(first, previous.route.waypoints().size()));
                types.addAll(previous.route.segments().subList(first, previous.route.segments().size()));
                entryEdge = previous.next.entry();
                passageIndex = previous.next.passage();
                chunk = previous.next.chunk();
                piece = previous.next.piece();
            }
        }

        PathAssetKey awaiting() { return awaiting; }
        long retainedUnits() { return points.size() + types.size(); }

        Window advance(PathGraphAccess assets, PathWork work) throws IOException {
            awaiting = null;
            while (entryEdge < entry.segments().size() && types.size() < WINDOW_SEGMENTS && work.take()) {
                points.add(entry.waypoints().get(entryEdge + 1));
                types.add(entry.segments().get(entryEdge++));
            }
            while (entryEdge == entry.segments().size() && passageIndex < itinerary.size()
                    && types.size() < WINDOW_SEGMENTS) {
                if (!work.available()) return null;
                var passage = itinerary.get(passageIndex);
                if (chunk == passage.chunks()) {
                    work.take();
                    passageIndex++;
                    chunk = piece = 0;
                    continue;
                }
                try (var lease = passage.acquire(assets, chunk)) {
                    if (lease == null) {
                        awaiting = passage.key(chunk);
                        return null;
                    }
                    var pieces = lease.value();
                    while (piece < pieces.size()) {
                        var part = pieces.get(piece);
                        if (types.size() + part.passage().size() > WINDOW_SEGMENTS) return finish(false);
                        if (!work.take()) return null;
                        if (!points.getLast().equals(part.from())) throw new IOException("Discontinuous journey passage");
                        for (var point : part.passage()) {
                            points.add(point);
                            types.add(part.traversal());
                        }
                        piece++;
                    }
                }
                piece = 0;
                chunk++;
            }

            boolean last = entryEdge == entry.segments().size() && passageIndex == itinerary.size();
            return last || types.size() == WINDOW_SEGMENTS ? finish(last) : null;
        }

        private Window finish(boolean last) {
            var cursor = new Cursor(entryEdge, passageIndex, chunk, piece);
            return new Window(new NavigationRoute(points, types), startSegment, cursor, last);
        }
    }
}
