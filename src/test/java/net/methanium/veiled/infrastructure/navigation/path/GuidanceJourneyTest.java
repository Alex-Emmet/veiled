package net.methanium.veiled.infrastructure.navigation.path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.IntStream;
import net.methanium.veiled.spatial.navigation.path.PathAssetKey;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.methanium.veiled.infrastructure.navigation.search.RouteWindow;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

final class GuidanceJourneyTest {
    @Test
    void keepsTheBendAndOverlapWhenAdvancingTheDisplayWindow() throws IOException {
        var assets = new Assets(walkingPieces(0, 300));
        var road = new PathPassage(false, 0, position(0), position(300), 450, 300, 2);
        var terminal = new PathPassage(true, 0, position(300), position(300), 0, 0, 0);
        try (var passages = new JourneyPassages()) {
            passages.append(terminal);
            passages.append(road);
            var journey = new GuidanceJourney(new NavigationRoute(List.of(position(0))), passages);
            var builder = journey.new WindowBuilder(null);

            var first = builder.advance(assets, new PathWork(300));
            assertEquals(0, assets.leases);
            assertFalse(first.last());
            assertEquals(0, first.startDistance());
            assertEquals(256, first.route().segments().size());
            assertEquals(position(150), first.route().waypoints().get(150));
            assertEquals(position(151), first.route().waypoints().get(151));

            assets.loaded = false;
            var following = journey.new WindowBuilder(first);
            assertNull(following.advance(assets, new PathWork(300)));
            assertEquals(0, assets.leases);
            assertEquals(Set.of(new PathAssetKey.ConnectionChunk(0, 1)), following.awaiting());

            assets.loaded = true;
            var last = following.advance(assets, new PathWork(300));
            assertEquals(0, assets.leases);
            assertFollowingWindow(first, last);
            assertEquals(position(300), last.route().waypoints().getLast());
            assertTrue(last.route().segments().stream().allMatch(traversal -> traversal == TraversalType.WALK));
        }
    }

    @Test
    void keepsWindowDistancesContinuousWhenAnInteriorSuffixStartsInALaterGeometryPage() throws IOException {
        int firstPiece = 71;
        int lastPiece = 360;
        var origin = position(firstPiece);
        var pages = new HashMap<RoadAssetKey, RoadIndex.Page>();
        for (int start = RoadIndex.PIECES_PER_PAGE; start < lastPiece; start += RoadIndex.PIECES_PER_PAGE) {
            var pieces = walkingPieces(start, Math.min(start + RoadIndex.PIECES_PER_PAGE, lastPiece));
            pages.put(new RoadAssetKey.Geometry(0, start / RoadIndex.PIECES_PER_PAGE), new RoadIndex.Geometry(pieces));
        }
        var assets = new PagedRoadTestAssets(pages);
        var suffix = new PathPassage(false, 0, origin, position(lastPiece), (lastPiece - firstPiece) * 1.5,
            lastPiece, Math.ceilDiv(lastPiece, RoadIndex.PIECES_PER_PAGE), true, firstPiece);
        try (var passages = new JourneyPassages()) {
            passages.append(suffix);
            var journey = new GuidanceJourney(new NavigationRoute(List.of(origin)), passages);

            var first = journey.new WindowBuilder(null).advance(assets, new PathWork(300));
            assertFalse(first.last());
            assertEquals(origin, first.route().waypoints().getFirst());
            assertEquals(position(firstPiece + 256), first.route().waypoints().getLast());

            var last = journey.new WindowBuilder(first).advance(assets, new PathWork(300));
            assertFollowingWindow(first, last);
            assertEquals(position(lastPiece), last.route().waypoints().getLast());
            assertEquals(0, assets.activeLeases());
        }
    }

    @Test
    void splitsOneBentPassageAcrossWindowsWithoutLosingPoints() throws IOException {
        var pieces = IntStream.range(0, 100).mapToObj(index -> {
            var exact = IntStream.rangeClosed(index * 3 + 1, index * 3 + 3)
                .mapToObj(GuidanceJourneyTest::position).toList();
            return new CompiledPathPiece(position(index * 3), TraversalType.JUMP, 6, exact, List.of());
        }).toList();
        var assets = assets(key -> pieces);
        try (var passages = new JourneyPassages()) {
            passages.append(new PathPassage(false, 0, position(0), position(300), 600, 100, 1));
            var journey = new GuidanceJourney(new NavigationRoute(List.of(position(0))), passages);
            var builder = journey.new WindowBuilder(null);
            RouteWindow first = null;
            while (first == null) first = builder.advance(assets, new PathWork(1));
            assertEquals(position(256), first.route().waypoints().getLast());
            var following = journey.new WindowBuilder(first);
            RouteWindow last = null;
            while (last == null) last = following.advance(assets, new PathWork(1));
            assertFollowingWindow(first, last);
            assertEquals(position(300), last.route().waypoints().getLast());
            assertTrue(last.route().segments().stream().allMatch(type -> type == TraversalType.JUMP));
        }
    }

    @Test
    void aGentlyCurvingRoadKeepsBends() throws IOException {
        var points = IntStream.rangeClosed(0, 30).mapToObj(index -> {
            double angle = Math.toRadians(index * 3);
            return new Vec3(80 * Math.sin(angle), 1, 80 * Math.cos(angle));
        }).toList();
        var assets = assets(key -> {
            int road = ((PathAssetKey.ConnectionChunk) key).connection();
            var passage = List.of(points.get(road + 1));
            double cost = TraversalType.WALK.passageCost(points.get(road), passage);
            return List.of(new CompiledPathPiece(points.get(road), TraversalType.WALK, cost, passage, List.of()));
        });
        try (var passages = new JourneyPassages()) {
            for (int i = 29; i >= 0; i--) passages.append(new PathPassage(false, i, points.get(i), points.get(i + 1), 5, 1, 1));
            var window = new GuidanceJourney(new NavigationRoute(List.of(points.getFirst())), passages)
                .new WindowBuilder(null).advance(assets, new PathWork(300));
            assertTrue(window.roadBends().size() >= 9, window.roadBends().toString());
        }
    }

    private static PathGraphAccess assets(Function<PathAssetKey, List<CompiledPathPiece>> chunks) {
        return new PathGraphAccess() {
            @Override public boolean hasCatalogue() { return true; }
            @Override public Asset<PathCatalogue> catalogue() { throw new UnsupportedOperationException(); }
            @Override public Asset<List<CompiledPathPiece>> chunk(PathAssetKey key) {
                return new Asset.Available<>(chunks.apply(key), () -> {});
            }
        };
    }

    private static void assertFollowingWindow(RouteWindow first, RouteWindow last) {
        assertTrue(last.last());
        assertEquals(252, last.startSegment());
        assertEquals(378, last.startDistance());
        assertEquals(first.route().waypoints().subList(252, 257), last.route().waypoints().subList(0, 5));
    }

    private static List<CompiledPathPiece> walkingPieces(int start, int end) {
        return IntStream.range(start, end)
            .mapToObj(index -> new CompiledPathPiece(position(index), TraversalType.WALK, 1.5,
                List.of(position(index + 1)), List.of()))
            .toList();
    }

    private static Vec3 position(int index) {
        return new Vec3(Math.min(index, 150) * 1.5, 1, Math.max(index - 150, 0) * 1.5);
    }

    private static final class Assets implements PathGraphAccess {
        private final List<CompiledPathPiece> pieces;
        private boolean loaded = true;
        private int leases;

        Assets(List<CompiledPathPiece> pieces) { this.pieces = pieces; }

        @Override public boolean hasCatalogue() { return true; }
        @Override public Asset<PathCatalogue> catalogue() { throw new UnsupportedOperationException(); }

        @Override public Asset<List<CompiledPathPiece>> chunk(PathAssetKey key) {
            boolean first = key.equals(new PathAssetKey.ConnectionChunk(0, 0));
            if (!first && !loaded) return new Asset.Missing<>();
            leases++;
            var chunk = first ? pieces.subList(0, 260) : pieces.subList(260, 300);
            return new Asset.Available<>(chunk, () -> leases--);
        }
    }
}
