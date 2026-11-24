package net.methanium.veiled.infrastructure.navigation.path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationObstacles;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNode;
import net.methanium.veiled.infrastructure.navigation.graph.TraversalType;
import net.methanium.veiled.infrastructure.navigation.page.NavigationArtifactIdentity;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGraphAccess;
import net.methanium.veiled.infrastructure.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPage;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageLease;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageLookup;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

final class PathJourneyPlannerTest {
    private static final Vec3 START = new Vec3(.5, 1, .5);
    private static final Vec3 MIDDLE = new Vec3(1.5, 1, 1.5);
    private static final Vec3 END = new Vec3(2.5, 1, .5);
    private static final NavigationPageId PAGE = NavigationPageId.containing(START);
    private static final BlockPos DOOR = new BlockPos(1, 1, 0);
    private static final PathAssetKey DIRECT = new PathAssetKey.ConnectionChunk(0, 0);

    @Test
    void waitsForTheCheapestCandidateThenReroutesOnlyWhenItsDoorIsKnownBlocked() throws IOException {
        var target = new PositionRegion(END.x, END.y, END.z, 0, 0, .25);
        var assets = new Assets(target);
        var floor = new NavigationObstacles(List.of(new AABB(0, 0, 0, 8, 1, 8)));
        var seed = new NavigationSeedGeometry(floor, Set.of(), Set.of(), Set.of(), Set.of(ChunkPos.pack(0, 0)));
        var planner = new PathJourneyPlanner(assets, assets, target, START, false, seed, null, Set.of(DOOR));
        try {
            var pending = assertInstanceOf(PathJourneyPlanner.Result.AwaitingPaths.class, untilSettled(planner));
            assertEquals(Set.of(DIRECT), pending.assets());
            assertEquals(List.of(DIRECT), assets.requests);

            assets.directAvailable = true;
            var ready = assertInstanceOf(PathJourneyPlanner.Result.Ready.class, untilSettled(planner));
            assertEquals(List.of(START, MIDDLE, END), ready.window().route().waypoints());
        } finally {
            planner.retire().join();
        }
    }

    @Test
    void rendersAnExactPagedJourneyAfterItsGeometryArrives() throws IOException {
        var target = new PositionRegion(END.x, END.y, END.z, 0, 0, .25);
        var destination = DestinationKey.of(target);
        var physical = new Assets(target);
        var start = physical.catalogue.points().getFirst();
        var end = physical.catalogue.points().getLast();
        var piece = Assets.piece(START, END, List.of());
        var road = new RoadIndex.Descriptor(0, new UUID(1, 0), start.id(), end.id(), null, null, START, END,
            piece.cost(), 1, 1, 0, PathPortalDigest.EMPTY);
        var approach = new RoadIndex.Descriptor(1, null, end.id(), null, destination, target, END, END,
            0, 0, 0, 0, PathPortalDigest.EMPTY);
        var roadPages = new HashMap<RoadAssetKey, RoadIndex.Page>();
        roadPages.put(new RoadAssetKey.Destination(destination), new RoadIndex.Destination());
        roadPages.put(new RoadAssetKey.Spatial(PAGE, 0), new RoadIndex.Spatial(List.of(start, end), false));
        roadPages.put(new RoadAssetKey.Approach(start.id(), destination), new RoadIndex.Absent());
        roadPages.put(new RoadAssetKey.Approach(end.id(), destination), new RoadIndex.Approach(approach));
        roadPages.put(new RoadAssetKey.Outgoing(start.id(), 0), new RoadIndex.Outgoing(List.of(road), false));
        roadPages.put(new RoadAssetKey.Outgoing(end.id(), 0), new RoadIndex.Absent());
        var geometry = new RoadAssetKey.Geometry(road.id(), 0);
        var assets = new PagedRoadTestAssets(roadPages);
        var floor = new NavigationObstacles(List.of(new AABB(0, 0, 0, 8, 1, 8)));
        var seed = new NavigationSeedGeometry(floor, Set.of(), Set.of(), Set.of(), Set.of(ChunkPos.pack(0, 0)));
        var planner = new PathJourneyPlanner(assets, physical, target, START, false, seed, null, Set.of());
        try {
            var pending = assertInstanceOf(PathJourneyPlanner.Result.AwaitingPaths.class, untilSettled(planner));
            assertEquals(Set.of(geometry), pending.assets());
            assertEquals(0, assets.activeLeases());

            roadPages.put(geometry, new RoadIndex.Geometry(List.of(piece)));
            var ready = assertInstanceOf(PathJourneyPlanner.Result.Ready.class, untilSettled(planner));
            assertEquals(List.of(START, END), ready.window().route().waypoints());
            assertEquals(0, assets.activeLeases());
        } finally {
            planner.retire().join();
        }
    }

    private static PathJourneyPlanner.Result untilSettled(PathJourneyPlanner planner) throws IOException {
        for (int slice = 0; slice < 100; slice++) {
            var result = planner.advance(1, null);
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

        private Assets(PositionRegion target) {
            var start = point(0, START);
            var middle = point(1, MIDDLE);
            var end = point(2, END);
            catalogue = new PathCatalogue(List.of(start, middle, end), List.of(
                connection(0, start, end), connection(1, start, middle), connection(2, middle, end)),
                List.of(new PathCatalogue.Terminal(end.id(), DestinationKey.of(target), target, END, 0, 0, 0)));
            page = new NavigationPage(PAGE, List.of(node(start), node(middle), node(end)));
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
