package net.methanium.veiled.infrastructure.navigation.path;

import java.io.IOException;
import java.util.Set;
import net.methanium.veiled.infrastructure.navigation.search.NavigationRoute;
import net.methanium.veiled.infrastructure.navigation.search.RouteWindow;
import net.methanium.veiled.infrastructure.navigation.search.RouteWindowBuilder;

public final class GuidanceJourney {
    private final NavigationRoute entry;
    private final JourneyPassages passages;
    private final RoadDetour.Replacement detour;
    private int entryEdge, piece, pointOffset, detourEdge;
    private long passageIndex, chunk = -1;
    private RouteWindow preceding;

    GuidanceJourney(NavigationRoute entry, JourneyPassages passages) {
        this(entry, passages, null);
    }

    GuidanceJourney(NavigationRoute entry, JourneyPassages passages, RoadDetour.Replacement detour) {
        this.entry = entry;
        this.passages = passages;
        this.detour = detour;
    }

    long retainedUnits() {
        return entry.waypoints().size() + entry.segments().size() + 1L;
    }

    final class WindowBuilder {
        private final RouteWindowBuilder display;
        private PathPassage passage;
        private Set<PathAssetKey> awaiting;

        WindowBuilder(RouteWindow previous) {
            if (previous != preceding) throw new IllegalArgumentException("Stale journey window");
            display = new RouteWindowBuilder(entry.waypoints().getFirst(), previous);
        }

        Set<PathAssetKey> awaiting() { return awaiting; }
        long retainedUnits() { return display.retainedUnits(); }

        RouteWindow advance(PathGraphAccess assets, PathWork work) throws IOException {
            awaiting = null;
            while (entryEdge < entry.segments().size() && !display.full() && work.take()) {
                display.append(entry.waypoints().get(entryEdge + 1), entry.segments().get(entryEdge++));
            }
            while (entryEdge == entry.segments().size() && passageIndex < passages.size()) {
                if (passage == null) {
                    if (!work.take()) break;
                    passage = passages.get(passageIndex);
                    if (chunk == -1) {
                        chunk = passage.firstChunk();
                        piece = passage.firstOffset();
                    }
                }
                if (detour != null && detour.replaces(passage)) {
                    var route = detour.route();
                    if (!display.end().equals(route.waypoints().get(detourEdge)))
                        throw new IOException("Discontinuous road detour");
                    while (detourEdge < route.segments().size() && !display.full() && work.take()) {
                        display.append(route.waypoints().get(detourEdge + 1), route.segments().get(detourEdge));
                        detourEdge++;
                    }
                    if (detourEdge < route.segments().size()) return display.full() ? finish(false) : null;

                    detourEdge = 0;
                    finishPassage();
                    continue;
                }
                if (chunk == passage.chunks()) {
                    if (!work.take()) break;
                    finishPassage();
                    continue;
                }
                if (display.full()) return finish(false);
                if (!work.available()) return null;
                try (var lease = passage.acquire(assets, chunk, work.checkpoint())) {
                    if (lease == null) {
                        awaiting = passages.requestedGeometry(assets, passageIndex, chunk, work.checkpoint());
                        return null;
                    }
                    var pieces = lease.value();
                    while (piece < pieces.size()) {
                        var part = pieces.get(piece);
                        if (pointOffset == 0 && !display.end().equals(part.from()))
                            throw new IOException("Discontinuous journey passage");
                        while (pointOffset < part.passage().size()) {
                            if (display.full()) return finish(false);
                            if (!work.take()) return null;
                            display.append(part.passage().get(pointOffset++), part.traversal());
                        }
                        pointOffset = 0;
                        piece++;
                    }
                }
                piece = 0;
                chunk++;
            }

            boolean last = entryEdge == entry.segments().size() && passageIndex == passages.size();
            return last || display.full() && entryEdge < entry.segments().size() ? finish(last) : null;
        }

        private void finishPassage() {
            passageIndex++;
            passage = null;
            chunk = -1;
        }

        private RouteWindow finish(boolean last) {
            preceding = display.finish(last);
            return preceding;
        }
    }
}
