package net.methanium.veiled.infrastructure.navigation.path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationObstacles;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNode;
import net.methanium.veiled.infrastructure.navigation.graph.TraversalType;
import net.methanium.veiled.infrastructure.navigation.page.NavigationArtifactIdentity;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGoalCursor;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGraphAccess;
import net.methanium.veiled.infrastructure.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPage;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageLease;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageLookup;
import net.methanium.veiled.infrastructure.navigation.search.RouteWindow;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class PathJourneyPlannerTest {
    private static final Vec3 START = new Vec3(.5, 1, .5);
    private static final Vec3 MIDDLE = new Vec3(1.5, 1, 1.5);
    private static final Vec3 END = new Vec3(2.5, 1, .5);
    private static final NavigationPageId PAGE = NavigationPageId.containing(START);
    private static final PositionRegion TARGET = new PositionRegion(END.x, END.y, END.z, 0, 0, .25);
    private static final DestinationKey DESTINATION = DestinationKey.of(TARGET);
    private static final NavigationSeedGeometry SEED = new NavigationSeedGeometry(
        new NavigationObstacles(List.of(new AABB(0, 0, 0, 8, 1, 8))), Set.of(), Set.of(), Set.of(), Set.of(ChunkPos.pack(0, 0)));
    private static final BlockPos DOOR = new BlockPos(1, 1, 0);
    private static final PathAssetKey DIRECT = new PathAssetKey.ConnectionChunk(0, 0);
    private static final CompiledPathNetwork.Point START_POINT = Assets.point(0, START);
    private static final CompiledPathNetwork.Point MIDDLE_POINT = Assets.point(1, MIDDLE);
    private static final CompiledPathNetwork.Point END_POINT = Assets.point(2, END);

    private PathJourneyPlanner planner;

    @AfterEach
    void retirePlanner() {
        if (planner != null) planner.retire().join();
    }

    @Test
    void waitsForTheCheapestCandidateThenReroutesOnlyWhenItsDoorIsKnownBlocked() throws IOException {
        var assets = new Assets();
        planner = new PathJourneyPlanner(assets, assets, TARGET, START, false, SEED, null, Set.of(DOOR));
        var pending = assertInstanceOf(PathJourneyPlanner.Result.AwaitingPaths.class, untilSettled(planner));
        assertEquals(Set.of(DIRECT), pending.assets());
        assertEquals(List.of(DIRECT), assets.requests);

        assets.directAvailable = true;
        var ready = assertInstanceOf(PathJourneyPlanner.Result.Ready.class, untilSettled(planner));
        assertEquals(List.of(START, MIDDLE, END), ready.window().route().waypoints());
    }

    @Test
    void widensBeyondTwentyCloserMarkersWithoutALegalTail() throws IOException {
        var origin = START.add(.5, 0, 0);
        var markers = new ArrayList<CompiledPathNetwork.Point>();
        var roadPages = new HashMap<RoadAssetKey, RoadIndex.Page>();
        for (int i = 0; i < 20; i++) {
            var marker = new CompiledPathNetwork.Point(new UUID(1, i), START, START_POINT.binding());
            markers.add(marker);
            roadPages.put(new RoadAssetKey.Approach(marker.id(), DESTINATION), new RoadIndex.Absent());
            roadPages.put(new RoadAssetKey.Outgoing(marker.id(), 0), new RoadIndex.Absent());
        }
        markers.add(END_POINT);
        var approach = endApproach(0);
        roadPages.put(new RoadAssetKey.Destination(DESTINATION), new RoadIndex.Destination());
        roadPages.put(new RoadAssetKey.Spatial(PAGE, 0), new RoadIndex.Spatial(markers, false));
        roadPages.put(new RoadAssetKey.Interior(PAGE, 0), new RoadIndex.Absent());
        var cursor = new NavigationGoalCursor(NavigationPageId.containing(origin.add(-24, -5, -24)),
            NavigationPageId.containing(origin.add(24, 5, 24)));
        while (cursor.page() != null) {
            var coordinate = cursor.page();
            roadPages.putIfAbsent(new RoadAssetKey.Spatial(coordinate, 0),
                new RoadIndex.Absent(coordinate.compareTo(PAGE) < 0 ? PAGE : null));
            cursor.advance();
        }
        var endApproach = new RoadAssetKey.Approach(END_POINT.id(), DESTINATION);
        roadPages.put(new RoadAssetKey.Outgoing(END_POINT.id(), 0), new RoadIndex.Absent());

        var assets = new PagedRoadTestAssets(roadPages);
        planner = new PathJourneyPlanner(assets, new Assets(), TARGET, origin, false, SEED, null, Set.of());
        var pending = assertInstanceOf(PathJourneyPlanner.Result.AwaitingPaths.class, untilSettled(planner));
        assertEquals(Set.of(endApproach), pending.assets());
        roadPages.put(endApproach, new RoadIndex.Approach(approach));
        var ready = assertInstanceOf(PathJourneyPlanner.Result.Ready.class, untilSettled(planner));
        assertEquals(origin, ready.window().route().waypoints().getFirst());
        assertEquals(END, ready.window().route().waypoints().getLast());
    }

    @Test
    void entersOnlyTheWitnessedForwardSuffixAndChecksDoorsAtTheJoinAndAhead() throws IOException {
        var physical = new Assets();
        var ahead = new BlockPos(2, 1, 0);
        var prefix = Assets.piece(START, MIDDLE, List.of(DOOR));
        var suffix = new CompiledPathPiece(MIDDLE, TraversalType.JUMP, MIDDLE.distanceTo(END) + 1.5,
            List.of(END), List.of(ahead));
        var digest = PathPortalDigest.ofPieces(List.of(prefix, suffix));
        var road = new RoadIndex.Descriptor(0, new UUID(1, 0), START_POINT.id(), END_POINT.id(), null, null, START, END,
            prefix.cost() + suffix.cost(), 2, 1, 2, digest);
        var roadPages = forwardRoadPages(road);
        roadPages.put(new RoadAssetKey.Interior(PAGE, 0), new RoadIndex.Interior(
            List.of(new RoadIndex.Entry(MIDDLE_POINT.binding(), MIDDLE, START_POINT.id(), 0, 0, 1)), false));
        var assets = new PagedRoadTestAssets(roadPages);
        var planner = new PathJourneyPlanner(assets, physical, TARGET, MIDDLE, false, SEED, null, Set.of(DOOR));
        try {
            var ready = deliverRoadGeometry(planner, assets, roadPages, road, List.of(prefix, suffix));
            assertEquals(List.of(MIDDLE, END), ready.window().route().waypoints());
            assertEquals(List.of(TraversalType.JUMP), ready.window().route().segments());
            assertEquals(suffix.cost(), planner.progress().journeyCost());
        } finally {
            planner.retire().join();
        }

        assertNoAllowedTail(new PathJourneyPlanner(assets, physical, TARGET, MIDDLE, false, SEED, null, Set.of(ahead)));

        var reverseTarget = new PositionRegion(START.x, START.y, START.z, 0, 0, .25);
        var reverse = DestinationKey.of(reverseTarget);
        roadPages.put(new RoadAssetKey.Destination(reverse), new RoadIndex.Destination());
        roadPages.put(new RoadAssetKey.Approach(START_POINT.id(), reverse), new RoadIndex.Approach(new RoadIndex.Descriptor(
            2, null, START_POINT.id(), null, reverse, reverseTarget, START, START, 0, 0, 0, 0, PathPortalDigest.EMPTY)));
        roadPages.put(new RoadAssetKey.Approach(END_POINT.id(), reverse), new RoadIndex.Absent());
        assertNoAllowedTail(new PathJourneyPlanner(assets, physical, reverseTarget, MIDDLE, false, SEED, null, Set.of()));
    }

    @Test
    void rendersAnExactPagedJourneyAfterItsGeometryArrives() throws IOException {
        var piece = Assets.piece(START, END, List.of());
        var road = new RoadIndex.Descriptor(0, new UUID(1, 0), START_POINT.id(), END_POINT.id(), null, null, START, END,
            piece.cost(), 1, 1, 0, PathPortalDigest.EMPTY);
        var roadPages = forwardRoadPages(road);
        roadPages.put(new RoadAssetKey.Approach(START_POINT.id(), DESTINATION), new RoadIndex.Absent());
        var assets = new PagedRoadTestAssets(roadPages);
        planner = new PathJourneyPlanner(assets, new Assets(), TARGET, START, false, SEED, null, Set.of());
        var ready = deliverRoadGeometry(planner, assets, roadPages, road, List.of(piece));
        assertEquals(List.of(START, END), ready.window().route().waypoints());
        assertEquals(0, assets.activeLeases());
    }

    @Test
    void pagesMoreThan4096DirectedRoadsAndRetiresOnlyAfterTheWorkerReleasesItsLease(@TempDir Path scratch)
            throws IOException, SQLException {
        int edges = 4102;
        var finish = SealedRoadChain.position(edges);
        var target = new PositionRegion(finish.x, finish.y, finish.z, 0, 0, .001);
        var missing = new RoadAssetKey.Geometry(512, 0);
        try (var assets = new SealedRoadChain(scratch, edges, target)) {
            assets.delay(missing);
            planner = new PathJourneyPlanner(assets, assets, SealedRoadChain.destination(target), START, false, SEED, null, Set.of());
            var pending = assertInstanceOf(PathJourneyPlanner.Result.AwaitingPaths.class, untilSettled(planner, null, 97));
            assertEquals(Set.of(missing), pending.assets());
            assertEquals(0, assets.activeLeases());
            assertTrue(planner.retainedUnits() < 520);

            assets.delay(null);
            var ready = assertInstanceOf(PathJourneyPlanner.Result.Ready.class, untilSettled(planner, null, 97));
            assertEquals(256, ready.window().route().segments().size());
            double edgeLength = START.distanceTo(SealedRoadChain.position(1));
            assertEquals(edges * edgeLength, planner.progress().journeyCost(), 1e-8);
            assertTrue(planner.retainedUnits() < 520);

            assets.delay(missing);
            assertWindows(assets, ready.window(), missing, edges, edgeLength);

            var releaseWorker = planner.retainWork();
            var retirement = planner.retire();
            try {
                assertFalse(retirement.isDone());
            } finally {
                releaseWorker.run();
            }
            retirement.join();
            assertEquals(0, assets.activeLeases());
        }
    }

    private void assertWindows(SealedRoadChain assets, RouteWindow window, RoadAssetKey missing, int edges,
            double edgeLength) throws IOException {
        for (int windows = 1; ; windows++) {
            assertEquals(window.startSegment() * edgeLength, window.startDistance(), 1e-8);
            var points = window.route().waypoints();
            for (int i = 0; i < points.size(); i++) {
                assertEquals(SealedRoadChain.position(Math.toIntExact(window.startSegment()) + i), points.get(i));
            }
            if (window.last()) {
                assertEquals(edges, window.startSegment() + window.route().segments().size());
                assertEquals(17, windows);
                break;
            }

            var next = untilSettled(planner, window, 97);
            if (next instanceof PathJourneyPlanner.Result.AwaitingPaths waiting) {
                assertEquals(Set.of(missing), waiting.assets());
                assertEquals(0, assets.activeLeases());
                assertEquals(2, windows);
                assets.delay(null);
                next = untilSettled(planner, window, 97);
            }
            window = assertInstanceOf(PathJourneyPlanner.Result.Ready.class, next).window();
            assertEquals(windows * 252L, window.startSegment());
        }
    }

    private static Map<RoadAssetKey, RoadIndex.Page> forwardRoadPages(RoadIndex.Descriptor road) {
        var pages = new HashMap<RoadAssetKey, RoadIndex.Page>();
        pages.put(new RoadAssetKey.Destination(DESTINATION), new RoadIndex.Destination());
        pages.put(new RoadAssetKey.Spatial(PAGE, 0), new RoadIndex.Spatial(List.of(START_POINT, END_POINT), false));
        pages.put(new RoadAssetKey.Outgoing(START_POINT.id(), 0), new RoadIndex.Outgoing(List.of(road), false));
        pages.put(new RoadAssetKey.Outgoing(END_POINT.id(), 0), new RoadIndex.Absent());
        pages.put(new RoadAssetKey.Approach(END_POINT.id(), DESTINATION), new RoadIndex.Approach(endApproach(1)));
        return pages;
    }

    private static RoadIndex.Descriptor endApproach(int id) {
        return new RoadIndex.Descriptor(id, null, END_POINT.id(), null, DESTINATION, TARGET, END, END,
            0, 0, 0, 0, PathPortalDigest.EMPTY);
    }

    private static PathJourneyPlanner.Result.Ready deliverRoadGeometry(PathJourneyPlanner planner,
            PagedRoadTestAssets assets, Map<RoadAssetKey, RoadIndex.Page> pages, RoadIndex.Descriptor road,
            List<CompiledPathPiece> pieces) throws IOException {
        var geometry = new RoadAssetKey.Geometry(road.id(), 0);
        var pending = assertInstanceOf(PathJourneyPlanner.Result.AwaitingPaths.class, untilSettled(planner));
        assertEquals(Set.of(geometry), pending.assets());
        assertEquals(0, assets.activeLeases());

        pages.put(geometry, new RoadIndex.Geometry(pieces));
        return assertInstanceOf(PathJourneyPlanner.Result.Ready.class, untilSettled(planner));
    }

    private static void assertNoAllowedTail(PathJourneyPlanner planner) throws IOException {
        try {
            assertEquals(new PathJourneyPlanner.Result.NotApplicable(PathJourneyPlanner.FallbackReason.NO_ALLOWED_TAIL),
                untilSettled(planner));
        } finally {
            planner.retire().join();
        }
    }

    private static PathJourneyPlanner.Result untilSettled(PathJourneyPlanner planner) throws IOException {
        return untilSettled(planner, null, 1);
    }

    private static PathJourneyPlanner.Result untilSettled(PathJourneyPlanner planner, RouteWindow window, int budget)
            throws IOException {
        for (int slice = 0; slice < 500; slice++) {
            var result = planner.advance(budget, window);
            if (!(result instanceof PathJourneyPlanner.Result.Incomplete)) return result;
        }
        throw new AssertionError("Path journey did not settle");
    }

    private static final class Assets implements PathGraphAccess, NavigationGraphAccess {
        private final NavigationAccounting accounting = new NavigationAccounting();
        private final List<PathAssetKey> requests = new ArrayList<>();
        private final List<CompiledPathPiece> pieces = List.of(piece(START, END, List.of(DOOR)),
            piece(START, MIDDLE, List.of()), piece(MIDDLE, END, List.of()));
        private final PathCatalogue catalogue;
        private final NavigationPage page;
        private boolean directAvailable;

        private Assets() {
            catalogue = new PathCatalogue(List.of(START_POINT, MIDDLE_POINT, END_POINT), List.of(
                connection(0, START_POINT, END_POINT), connection(1, START_POINT, MIDDLE_POINT), connection(2, MIDDLE_POINT, END_POINT)),
                List.of(new PathCatalogue.Terminal(END_POINT.id(), DESTINATION, TARGET, END, 0, 0, 0)));
            page = new NavigationPage(PAGE, List.of(node(START_POINT), node(MIDDLE_POINT), node(END_POINT)));
        }

        private PathCatalogue.Connection connection(int id, CompiledPathNetwork.Point from, CompiledPathNetwork.Point to) {
            return new PathCatalogue.Connection(new UUID(1, id), from.id(), to.id(), pieces.get(id).cost(), 1, 1);
        }

        private static CompiledPathPiece piece(Vec3 from, Vec3 to, List<BlockPos> doors) {
            return new CompiledPathPiece(from, TraversalType.WALK, from.distanceTo(to), List.of(to), doors);
        }

        private static CompiledPathNetwork.Point point(int id, Vec3 position) {
            return new CompiledPathNetwork.Point(new UUID(0, id), position, new NavigationNodeRef(PAGE, id));
        }

        private static NavigationPage.Node node(CompiledPathNetwork.Point point) {
            return new NavigationPage.Node(new NavigationNode(point.binding().localId(), point.position()), List.of(), List.of());
        }

        @Override public NavigationArtifactIdentity identity() { throw new UnsupportedOperationException(); }
        @Override public boolean hasCatalogue() { return true; }
        @Override public Asset<PathCatalogue> catalogue() { return new Asset.Available<>(catalogue); }

        @Override public NavigationPageLookup acquire(NavigationPageId id) {
            return PAGE.equals(id) ? new NavigationPageLookup.Available(new NavigationPageLease(page, accounting))
                : new NavigationPageLookup.Absent(null);
        }

        @Override public Asset<List<CompiledPathPiece>> chunk(PathAssetKey key) {
            requests.add(key);
            if (key.equals(DIRECT) && !directAvailable) return new Asset.Missing<>();
            var connection = (PathAssetKey.ConnectionChunk) key;
            return new Asset.Available<>(List.of(pieces.get(connection.connection())));
        }
    }
}
