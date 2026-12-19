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
import net.methanium.veiled.spatial.navigation.path.PathAssetKey;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationObstacles;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
import net.methanium.veiled.spatial.navigation.page.NavigationNode;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.infrastructure.navigation.page.NavigationArtifactIdentity;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGraphAccess;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeRef;
import net.methanium.veiled.spatial.navigation.page.NavigationPage;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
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
    private static final BlockPos HILL_SHORTCUT = new BlockPos(10, 1, 0);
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
    void showsANearbyRouteBeforeFetchingFartherSpatialPages() throws IOException {
        var origin = END.add(-.25, 0, 0);
        var pages = new HashMap<RoadAssetKey, RoadIndex.Page>();
        pages.put(new RoadAssetKey.Destination(DESTINATION), new RoadIndex.Destination());
        pages.put(new RoadAssetKey.Interior(PAGE, 0), new RoadIndex.Absent());
        pages.put(new RoadAssetKey.Approach(END_POINT.id(), DESTINATION), new RoadIndex.Approach(endApproach(0)));
        pages.put(new RoadAssetKey.Outgoing(END_POINT.id(), 0), new RoadIndex.Absent());
        pages.put(new RoadAssetKey.Spatial(PAGE, 0), new RoadIndex.Spatial(List.of(END_POINT), false));

        var physical = planFromNearbyMarker(new PagedRoadTestAssets(pages), origin);
        planner.allowProvisionalRoute();
        var ready = assertInstanceOf(PathJourneyPlanner.Result.Provisional.class, untilSettled(planner));
        assertEquals(List.of(origin, END), ready.window().route().waypoints());
        assertEquals(List.of(PAGE), physical.physicalReads);
        assertEquals(1, planner.progress().examinedMarkers());
        assertEquals(PathJourneyPlanner.Optimality.UNPROVEN, planner.progress().selection().optimality());
    }

    @Test
    void installsAValidatedRoadWithElevationChangesWhileOtherMarkerPagesAreMissing() throws IOException {
        var origin = START.add(.25, 0, 0);
        var high = MIDDLE.add(0, 1, 0);
        var up = new CompiledPathPiece(START, TraversalType.JUMP, TraversalType.JUMP.passageCost(START, List.of(high)),
            List.of(high), List.of());
        var down = Assets.piece(high, END, List.of());
        var road = new RoadIndex.Descriptor(0, new UUID(1, 0), START_POINT.id(), END_POINT.id(), null, null, START, END,
            up.cost() + down.cost(), 2, 1, 0, PathPortalDigest.EMPTY);
        var pages = forwardRoadPages(road);
        pages.put(new RoadAssetKey.Interior(PAGE, 0), new RoadIndex.Absent());
        pages.put(new RoadAssetKey.Approach(START_POINT.id(), DESTINATION), new RoadIndex.Absent());
        var assets = new PagedRoadTestAssets(pages);
        var physical = planFromNearbyMarker(assets, origin);
        planner.allowProvisionalRoute();
        var ready = deliverRoadGeometry(planner, assets, pages, road, List.of(up, down));
        assertEquals(List.of(origin, START, high, END), ready.route().waypoints());
        assertEquals(List.of(TraversalType.WALK, TraversalType.JUMP, TraversalType.WALK), ready.route().segments());
        assertEquals(List.of(PAGE), physical.physicalReads);
        planner.retire().join();

        var onward = Assets.piece(MIDDLE, END, List.of());
        var alternative = new RoadIndex.Descriptor(2, new UUID(1, 2), MIDDLE_POINT.id(), END_POINT.id(), null, null,
            MIDDLE, END, onward.cost(), 1, 1, 0, PathPortalDigest.EMPTY);
        pages.put(new RoadAssetKey.Destination(DESTINATION), new RoadIndex.Destination(TARGET, List.of(
            new RoadIndex.DestinationHint(START_POINT.id(), road.cost(), road.id(), false, END_POINT.id(), 0),
            new RoadIndex.DestinationHint(MIDDLE_POINT.id(), onward.cost(), alternative.id(), false, END_POINT.id(), 0),
            new RoadIndex.DestinationHint(END_POINT.id(), 0, 1, true, null, -1))));
        pages.put(new RoadAssetKey.Spatial(PAGE, 0), new RoadIndex.Spatial(List.of(START_POINT, MIDDLE_POINT), false));
        pages.put(new RoadAssetKey.Outgoing(MIDDLE_POINT.id(), 0), new RoadIndex.Outgoing(List.of(alternative), false));
        pages.put(new RoadAssetKey.Geometry(alternative.id(), 0), new RoadIndex.Geometry(List.of(onward)));
        coverAttachmentPages(pages, origin);
        planFromNearbyMarker(assets, origin);
        var better = assertInstanceOf(PathJourneyPlanner.Result.Ready.class, untilSettled(planner));
        assertEquals(List.of(origin, MIDDLE, END), better.window().route().waypoints());
    }

    private static void coverAttachmentPages(Map<RoadAssetKey, RoadIndex.Page> pages, Vec3 origin) {
        var cursor = PathAttachmentPolicy.DEFAULT.pages(origin);
        while (cursor.page() != null) {
            var coordinate = cursor.page();
            pages.putIfAbsent(new RoadAssetKey.Spatial(coordinate, 0), new RoadIndex.Absent(coordinate.compareTo(PAGE) < 0 ? PAGE : null));
            pages.putIfAbsent(new RoadAssetKey.Interior(coordinate, 0), new RoadIndex.Absent(coordinate.compareTo(PAGE) < 0 ? PAGE : null));
            cursor.advance();
        }
    }

    private Assets planFromNearbyMarker(PathGraphAccess assets, Vec3 origin) {
        var physical = new Assets();
        planner = new PathJourneyPlanner(assets, physical, TARGET, origin, false, SEED, null, Set.of());
        return physical;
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
        roadPages.put(new RoadAssetKey.Spatial(PAGE, 0), new RoadIndex.Spatial(markers, false));
        roadPages.put(new RoadAssetKey.Interior(PAGE, 0), new RoadIndex.Absent());
        coverAttachmentPages(roadPages, origin);
        var endApproach = new RoadAssetKey.Approach(END_POINT.id(), DESTINATION);
        roadPages.put(new RoadAssetKey.Outgoing(END_POINT.id(), 0), new RoadIndex.Absent());

        var legacy = new RoadIndex.Destination();
        var indexed = new RoadIndex.Destination(TARGET, List.of(
            new RoadIndex.DestinationHint(END_POINT.id(), approach.cost(), approach.id(), true, null, -1)));
        for (var destination : List.of(legacy, indexed)) {
            roadPages.put(new RoadAssetKey.Destination(DESTINATION), destination);
            roadPages.remove(endApproach);
            var assets = new PagedRoadTestAssets(roadPages);
            planner = new PathJourneyPlanner(assets, new Assets(), TARGET, origin, false, SEED, null, Set.of());
            var pending = assertInstanceOf(PathJourneyPlanner.Result.AwaitingPaths.class, untilSettled(planner));
            assertEquals(Set.of(endApproach), pending.assets());
            roadPages.put(endApproach, new RoadIndex.Approach(approach));
            var ready = assertInstanceOf(PathJourneyPlanner.Result.Ready.class, untilSettled(planner));
            assertEquals(origin, ready.window().route().waypoints().getFirst());
            assertEquals(END, ready.window().route().waypoints().getLast());
            assertEquals(PathJourneyPlanner.Optimality.MINIMUM_WITHIN_POLICY, planner.progress().selection().optimality());
            assertTrue(planner.progress().selection().candidatesComplete());
            planner.retire().join();
        }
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
            assertEquals(List.of(MIDDLE, END), ready.route().waypoints());
            assertEquals(List.of(TraversalType.JUMP), ready.route().segments());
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
    void aMoveWhilePlanningKeepsTheRoadTailAndRebuildsOnlyTheAttachment() throws IOException {
        var physical = new Assets();
        var prefix = Assets.piece(START, MIDDLE, List.of());
        var suffix = Assets.piece(MIDDLE, END, List.of());
        var road = new RoadIndex.Descriptor(0, new UUID(1, 0), START_POINT.id(), END_POINT.id(), null, null, START, END,
            prefix.cost() + suffix.cost(), 2, 1, 0, PathPortalDigest.EMPTY);
        var roadPages = forwardRoadPages(road);
        roadPages.put(new RoadAssetKey.Interior(PAGE, 0), new RoadIndex.Interior(
            List.of(new RoadIndex.Entry(MIDDLE_POINT.binding(), MIDDLE, START_POINT.id(), 0, 0, 1)), false));
        roadPages.put(new RoadAssetKey.Approach(START_POINT.id(), DESTINATION), new RoadIndex.Absent());
        var assets = new PagedRoadTestAssets(roadPages);
        RoadTail tail;
        var original = new PathJourneyPlanner(assets, physical, TARGET, START, false, SEED, null, Set.of());
        try {
            deliverRoadGeometry(original, assets, roadPages, road, List.of(prefix, suffix));
            tail = original.tail();
            assertEquals(2, tail.passages());
        } finally {
            original.retire().join();
        }

        var locked = new PathJourneyPlanner(assets, physical, TARGET, MIDDLE, false, SEED, null, Set.of(DOOR));
        try {
            assertFalse(locked.reuse(tail));
        } finally {
            locked.retire().join();
        }

        // Without the tail the same pose queries the road onward from the attachment exit.
        var terminal = new RoadAssetKey.Approach(END_POINT.id(), DESTINATION);
        var fresh = new PathJourneyPlanner(assets, physical, TARGET, MIDDLE, false, SEED, null, Set.of());
        try {
            assets.requests().clear();
            assertInstanceOf(PathJourneyPlanner.Result.Ready.class, untilSettled(fresh));
            assertTrue(assets.requests().contains(terminal));
        } finally {
            fresh.retire().join();
        }

        // With it, only the attachment inside the road is rebuilt before continuing along the cached tail.
        var moved = new PathJourneyPlanner(assets, physical, TARGET, MIDDLE, false, SEED, null, Set.of());
        try {
            moved.allowProvisionalRoute();
            assertTrue(moved.reuse(tail));
            assets.requests().clear();
            var ready = assertInstanceOf(PathJourneyPlanner.Result.Provisional.class, untilSettled(moved));
            assertEquals(List.of(MIDDLE, END), ready.window().route().waypoints());
            assertEquals(RoadTail.Use.REUSED, moved.progress().tail());
            assertEquals(PathJourneyPlanner.Attachment.INTERIOR, moved.progress().attachment());
            assertFalse(assets.requests().contains(terminal), assets.requests()::toString);
            assertInstanceOf(PathJourneyPlanner.Result.Ready.class, untilSettled(moved));
            assertTrue(assets.requests().contains(terminal));
        } finally {
            moved.retire().join();
        }
        assertEquals(0, assets.activeLeases());
    }

    @Test
    void rendersAPagedJourneyAndUsesAPhysicalDetourWhenTheRoadIsBlocked() throws IOException {
        var piece = Assets.piece(START, END, List.of());
        var road = new RoadIndex.Descriptor(0, new UUID(1, 0), START_POINT.id(), END_POINT.id(), null, null, START, END,
            piece.cost(), 1, 1, 0, PathPortalDigest.EMPTY);
        var roadPages = forwardRoadPages(road);
        roadPages.put(new RoadAssetKey.Approach(START_POINT.id(), DESTINATION), new RoadIndex.Absent());
        var assets = new PagedRoadTestAssets(roadPages);
        planner = new PathJourneyPlanner(assets, new Assets(), TARGET, START, false, SEED, null, Set.of());
        var ready = deliverRoadGeometry(planner, assets, roadPages, road, List.of(piece));
        assertEquals(List.of(START, END), ready.route().waypoints());
        assertEquals(0, assets.activeLeases());
        planner.retire().join();

        var blocked = new RoadIndex.Descriptor(0, road.linkId(), road.fromId(), road.toId(), null, null, START, END,
            road.cost(), 1, 1, 1, PathPortalDigest.ofPositions(Set.of(DOOR)));
        roadPages.put(new RoadAssetKey.Outgoing(START_POINT.id(), 0), new RoadIndex.Outgoing(List.of(blocked), false));
        roadPages.put(new RoadAssetKey.Dependencies(blocked.id(), 0), new RoadIndex.Dependencies(List.of(DOOR), false));
        roadPages.remove(new RoadAssetKey.Geometry(road.id(), 0));
        planner = new PathJourneyPlanner(assets, new Assets(true), TARGET, START, false, SEED, null, Set.of(DOOR));
        var rerouted = assertInstanceOf(PathJourneyPlanner.Result.Ready.class, untilSettled(planner));
        assertEquals(List.of(START, MIDDLE, END), rerouted.window().route().waypoints());
        assertEquals(0, assets.activeLeases());
    }

    @Test
    void batchesColdGeometryAcrossAHillRouteWithABlockedShortcut() throws IOException {
        int roads = 20;
        var finish = hillPosition(roads);
        var target = new PositionRegion(finish.x, finish.y, finish.z, 0, 0, .25);
        var destination = DestinationKey.of(target);
        var pages = new HashMap<RoadAssetKey, RoadIndex.Page>();
        var geometry = new HashMap<PathAssetKey, RoadIndex.Page>();
        var shortcut = new RoadIndex.Descriptor(roads, new UUID(2, 0), START_POINT.id(), new UUID(0, roads),
            null, null, START, finish, roads * 2, roads, 1, 1, PathPortalDigest.ofPositions(Set.of(HILL_SHORTCUT)));
        pages.put(new RoadAssetKey.Dependencies(shortcut.id(), 0), new RoadIndex.Dependencies(List.of(HILL_SHORTCUT), false));
        pages.put(new RoadAssetKey.Destination(destination), new RoadIndex.Destination());
        pages.put(new RoadAssetKey.Spatial(PAGE, 0), new RoadIndex.Spatial(List.of(START_POINT), false));

        for (int i = 0; i < roads; i++) {
            var from = hillPosition(i);
            var to = hillPosition(i + 1);
            var traversal = to.y > from.y ? TraversalType.JUMP : TraversalType.WALK;
            var passage = List.of(to);
            var piece = new CompiledPathPiece(from, traversal, traversal.passageCost(from, passage), passage, List.of());
            var source = new UUID(0, i);
            var road = new RoadIndex.Descriptor(i, new UUID(1, i), source, new UUID(0, i + 1), null, null, from, to,
                piece.cost(), 1, 1, 0, PathPortalDigest.EMPTY);
            pages.put(new RoadAssetKey.Approach(source, destination), new RoadIndex.Absent());
            pages.put(new RoadAssetKey.Outgoing(source, 0), new RoadIndex.Outgoing(i == 0 ? List.of(shortcut, road) : List.of(road), false));
            geometry.put(new RoadAssetKey.Geometry(i, 0), new RoadIndex.Geometry(List.of(piece)));
        }
        var goal = new UUID(0, roads);
        var approach = new RoadIndex.Descriptor(roads + 1, null, goal, null, destination, target, finish, finish,
            0, 0, 0, 0, PathPortalDigest.EMPTY);
        pages.put(new RoadAssetKey.Approach(goal, destination), new RoadIndex.Approach(approach));
        pages.put(new RoadAssetKey.Outgoing(goal, 0), new RoadIndex.Absent());

        assertEquals(20, deliverHillGeometry(pages, geometry, target, false));
        assertEquals(5, deliverHillGeometry(pages, geometry, target, true));
    }

    private static Vec3 hillPosition(int road) {
        return START.add(road * 2, Math.min(road, 20 - road), 0);
    }

    private static int deliverHillGeometry(Map<RoadAssetKey, RoadIndex.Page> metadata, Map<PathAssetKey, RoadIndex.Page> geometry,
            PositionRegion target, boolean batch) throws IOException {
        var pages = new HashMap<>(metadata);
        var assets = new PagedRoadTestAssets(pages);
        var planner = new PathJourneyPlanner(assets, new Assets(), target, START, false, SEED, null, Set.of(HILL_SHORTCUT));
        try {
            for (int rounds = 0; rounds <= geometry.size(); rounds++) {
                var result = untilSettled(planner, null, 128);
                if (result instanceof PathJourneyPlanner.Result.Ready(var window)) {
                    assertEquals(java.util.stream.IntStream.rangeClosed(0, geometry.size())
                        .mapToObj(PathJourneyPlannerTest::hillPosition).toList(), window.route().waypoints());
                    return rounds;
                }
                var pending = assertInstanceOf(PathJourneyPlanner.Result.AwaitingPaths.class, result);
                assertEquals(new RoadAssetKey.Geometry(pages.size() - metadata.size(), 0), pending.assets().iterator().next());
                for (var key : pending.assets()) {
                    var page = geometry.get(key);
                    assertInstanceOf(RoadIndex.Geometry.class, page);
                    pages.put((RoadAssetKey) key, page);
                    if (!batch) break;
                }
                assertEquals(0, assets.activeLeases());
            }
            throw new AssertionError("Hill route did not settle");
        } finally {
            planner.retire().join();
        }
    }

    @Test
    void pagesMoreThan4096DirectedRoadsAndRetiresOnlyAfterTheWorkerReleasesItsLease(@TempDir Path scratch)
            throws IOException, SQLException {
        int edges = 4102;
        var finish = SealedRoadChain.position(edges);
        var target = new PositionRegion(finish.x, finish.y, finish.z, 0, 0, .001);
        var missing = new RoadAssetKey.Geometry(512, 0);
        try (var assets = new SealedRoadChain(scratch, edges, target)) {
            planner = new PathJourneyPlanner(assets, assets, SealedRoadChain.destination(target), START, false, SEED, null, Set.of());
            var ready = assertInstanceOf(PathJourneyPlanner.Result.Ready.class, untilSettled(planner, null, 97));
            assertEquals(256, ready.window().route().segments().size());
            assertEquals(0, assets.activeLeases());
            double edgeLength = START.distanceTo(SealedRoadChain.position(1));
            assertEquals(edges * edgeLength, planner.progress().journeyCost(), 1e-8);
            assertTrue(planner.retainedUnits() < 520);

            var repeat = new PathJourneyPlanner(assets, assets, SealedRoadChain.destination(target), START, false, SEED, null, Set.of());
            try {
                repeat.reuse(planner.reusableRoute());
                var cached = assertInstanceOf(PathJourneyPlanner.Result.Provisional.class, repeat.advance(1, null));
                assertEquals(ready.window(), cached.window());
                assertEquals(PathJourneyPlanner.Optimality.UNPROVEN, repeat.progress().selection().optimality());
            } finally {
                repeat.retire().join();
            }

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
        boolean waited = false;
        for (int windows = 1; ; windows++) {
            assertEquals(window.startSegment() * edgeLength, window.startDistance(), 1e-8);
            var points = window.route().waypoints();
            for (int i = 0; i < points.size(); i++) {
                assertEquals(SealedRoadChain.position(Math.toIntExact(window.startSegment()) + i), points.get(i));
            }
            if (window.last()) {
                assertEquals(edges, window.startSegment() + window.route().segments().size());
                assertEquals(17, windows);
                assertTrue(waited);
                break;
            }

            var next = untilSettled(planner, window, 97);
            if (next instanceof PathJourneyPlanner.Result.AwaitingPaths waiting) {
                assertEquals(Set.of(missing), waiting.assets());
                assertEquals(0, assets.activeLeases());
                assertEquals(2, windows);
                waited = true;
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

    private static RouteWindow deliverRoadGeometry(PathJourneyPlanner planner,
            PagedRoadTestAssets assets, Map<RoadAssetKey, RoadIndex.Page> pages, RoadIndex.Descriptor road,
            List<CompiledPathPiece> pieces) throws IOException {
        var geometry = new RoadAssetKey.Geometry(road.id(), 0);
        var pending = assertInstanceOf(PathJourneyPlanner.Result.AwaitingPaths.class, untilSettled(planner));
        assertEquals(Set.of(geometry), pending.assets());
        assertEquals(0, assets.activeLeases());

        pages.put(geometry, new RoadIndex.Geometry(pieces));
        var result = untilSettled(planner);
        if (result instanceof PathJourneyPlanner.Result.Provisional(var window)) return window;
        return assertInstanceOf(PathJourneyPlanner.Result.Ready.class, result).window();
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
        throw new AssertionError("Path journey did not settle: " + planner.progress());
    }

    private static final class Assets implements PathGraphAccess, NavigationGraphAccess {
        private final NavigationAccounting accounting = new NavigationAccounting();
        private final List<PathAssetKey> requests = new ArrayList<>();
        private final List<NavigationPageId> physicalReads = new ArrayList<>();
        private final List<CompiledPathPiece> pieces = List.of(piece(START, END, List.of(DOOR)),
            piece(START, MIDDLE, List.of()), piece(MIDDLE, END, List.of()));
        private final PathCatalogue catalogue;
        private final NavigationPage page;
        private boolean directAvailable;

        private Assets() {
            this(false);
        }

        private Assets(boolean detour) {
            catalogue = new PathCatalogue(List.of(START_POINT, MIDDLE_POINT, END_POINT), List.of(
                connection(0, START_POINT, END_POINT), connection(1, START_POINT, MIDDLE_POINT), connection(2, MIDDLE_POINT, END_POINT)),
                List.of(new PathCatalogue.Terminal(END_POINT.id(), DESTINATION, TARGET, END, 0, 0, 0)));
            page = detour
                ? new NavigationPage(PAGE, List.of(node(START_POINT, arc(START_POINT, MIDDLE_POINT)),
                    node(MIDDLE_POINT, arc(MIDDLE_POINT, END_POINT)), node(END_POINT)))
                : new NavigationPage(PAGE, List.of(node(START_POINT), node(MIDDLE_POINT), node(END_POINT)));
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

        private static NavigationPage.Node node(CompiledPathNetwork.Point point, NavigationPage.Arc... outgoing) {
            return new NavigationPage.Node(new NavigationNode(point.binding().localId(), point.position()), List.of(outgoing), List.of());
        }

        private static NavigationPage.Arc arc(CompiledPathNetwork.Point from, CompiledPathNetwork.Point to) {
            return new NavigationPage.Arc(to.binding(), TraversalType.WALK, from.position().distanceTo(to.position()),
                List.of(to.position()), List.of());
        }

        @Override public NavigationArtifactIdentity identity() { throw new UnsupportedOperationException(); }
        @Override public boolean hasCatalogue() { return true; }
        @Override public Asset<PathCatalogue> catalogue() { return new Asset.Available<>(catalogue); }

        @Override public NavigationPageLookup acquire(NavigationPageId id) {
            physicalReads.add(id);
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
