package net.methanium.veiled.infrastructure.navigation.direction;

import static net.methanium.veiled.infrastructure.navigation.direction.DirectionScene.AIR;
import static net.methanium.veiled.infrastructure.navigation.direction.DirectionScene.STONE;
import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticClassifierTest;
import net.methanium.veiled.map.navigation.PathLink.Direction;
import net.methanium.veiled.map.navigation.PathLink.Preference;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class DirectionMapTest {
    @BeforeAll static void bootstrap() { AcousticClassifierTest.loadActualClassificationTags(); }

    /** A platform with a staircase on its west side. The meeting area lies below its east edge. */
    private static DirectionScene platform(int height, boolean lavaBelow) {
        var scene = new DirectionScene().fill(24, 1, 19, 30, height, 28, STONE);
        for (int step = 1; step < height; step++) scene.fill(24 - step, 1, 22, 24 - step, height - step, 24, STONE);
        if (lavaBelow) scene.fill(31, 0, 19, 32, 0, 28, Blocks.LAVA.defaultBlockState());
        return scene.house(27.5, height + 1, 23.5).meeting(35.5, 1, 23.5);
    }

    private static double highestDrop(List<Vec3> route) {
        return IntStream.range(1, route.size()).mapToDouble(index -> route.get(index - 1).y - route.get(index).y).max().orElse(0);
    }

    private static double highestRise(List<Vec3> route) {
        return IntStream.range(1, route.size()).mapToDouble(index -> route.get(index).y - route.get(index - 1).y).max().orElse(0);
    }

    private static boolean passes(List<Vec3> route, Predicate<Vec3> place) { return route.stream().anyMatch(place); }

    @Test
    void ledgesAreJumpedDownButNeverClimbed() throws Exception {
        for (int height : new int[] {3, 8}) for (boolean farLanding : new boolean[] {false, true}) checkLedge(height, farLanding);
    }

    private static void checkLedge(int height, boolean farLanding) throws Exception {
        var map = platform(height, farLanding).publish();

        var down = map.route(new Vec3(27.5, height + 1, 23.5), map.meeting());
        assertEquals(height, highestDrop(down), 1e-3);
        assertFalse(passes(down, spot -> spot.x < 24), "Took the stairs");

        var up = map.route(new Vec3(35.5, 1, 23.5), map.house(0));
        assertTrue(highestRise(up) <= 1.3, "Climbed the ledge");
        assertTrue(passes(up, spot -> spot.x < 24), "Did not go round");
    }

    @Test
    void aOneBlockLedgeIsUsedInBothDirections() throws Exception {
        for (boolean farLanding : new boolean[] {false, true}) {
            var map = platform(1, farLanding).publish();
            assertEquals(1, highestDrop(map.route(new Vec3(27.5, 2, 23.5), map.meeting())), 1e-3);
            assertEquals(1, highestRise(map.route(new Vec3(35.5, 1, 23.5), map.house(0))), 1e-3);
        }
    }

    @Test
    void aNineBlockLedgeIsNeverUsed() throws Exception {
        for (boolean farLanding : new boolean[] {false, true}) {
            var map = platform(9, farLanding).publish();
            var down = map.route(new Vec3(27.5, 10, 23.5), map.meeting());
            assertTrue(highestDrop(down) <= 8);
            assertFalse(passes(down, spot -> spot.x > 31 && spot.x < 33 && spot.y > 1.5), "Jumped off the edge");
            assertTrue(passes(down, spot -> spot.x < 24), "Did not take the stairs");
        }
    }

    @Test
    void aRoadAcrossALedgeDoesNotMakeItClimbable() throws Exception {
        var map = platform(3, false).road(Direction.FORWARD, Preference.STRONG, new Vec3(29.5, 4, 23.5), new Vec3(33.5, 1, 23.5)).publish();
        assertEquals(3, highestDrop(map.route(new Vec3(27.5, 4, 23.5), map.meeting())), 1e-3);
        assertTrue(highestRise(map.route(new Vec3(35.5, 1, 23.5), map.house(0))) <= 1.3);
    }

    @Test
    void aPitWithoutAWayOutIsReported() throws Exception {
        var scene = new DirectionScene().fill(0, 1, 0, 47, 4, 47, STONE).fill(22, 2, 22, 25, 4, 25, AIR)
            .meeting(10.5, 5, 24.5).house(38.5, 5, 24.5);
        var deadEnd = scene.publish().compiled().issues().getFirst();
        assertEquals("map.navigation.dead_end", deadEnd.code());
        assertEquals(IssueSeverity.WARNING, deadEnd.severity());
        assertEquals("2.0", deadEnd.arguments().get(1));

        for (int y = 2; y <= 4; y++) scene.block(22, y, 23, Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, net.minecraft.core.Direction.EAST));
        assertEquals(List.of(), scene.publish().issues());
    }

    @Test
    void theStrongerOfTwoEqualRoadsIsChosen() throws Exception {
        for (boolean south : new boolean[] {false, true}) {
            var scene = new DirectionScene().fill(14, 1, 20, 34, 3, 28, STONE).meeting(38.5, 1, 24).house(9.5, 1, 24);
            for (int side : new int[] {-1, 1}) {
                double z = 24 + side * 8;
                scene.road(Direction.BOTH, south == side > 0 ? Preference.PREFERRED : Preference.NORMAL,
                    new Vec3(9.5, 1, 24), new Vec3(12, 1, z), new Vec3(36, 1, z), new Vec3(38.5, 1, 24));
            }
            var map = scene.publish();
            assertTrue(passes(map.route(new Vec3(9.5, 1, 24), map.meeting()), spot -> south ? spot.z > 29 : spot.z < 19));
            assertTrue(passes(map.route(new Vec3(38.5, 1, 24), map.house(0)), spot -> south ? spot.z > 29 : spot.z < 19));
        }
    }

    @Test
    void higherPreferenceLevelsJustifyLongerDetours() throws Exception {
        assertTrue(RoadNetwork.cost(Preference.STRONG) > 0);
        assertTrue(takesDetour(Preference.PREFERRED, 4) && !takesDetour(Preference.NORMAL, 4), "A short detour needs a preferred road");
        assertTrue(takesDetour(Preference.STRONG, 12) && !takesDetour(Preference.PREFERRED, 12), "A long detour needs a strongly preferred road");
    }

    /** Whether a road that swings this far aside is chosen over a straight normal road. */
    private static boolean takesDetour(Preference preference, int aside) throws Exception {
        Vec3 west = new Vec3(9.5, 1, 24), east = new Vec3(38.5, 1, 24);
        var map = new DirectionScene().house(west.x, west.y, west.z).meeting(east.x, east.y, east.z)
            .road(Direction.BOTH, Preference.NORMAL, west, east)
            .road(Direction.BOTH, preference, west, new Vec3(west.x, 1, 24 - aside), new Vec3(east.x, 1, 24 - aside), east).publish();
        return passes(map.route(west, map.meeting()), spot -> spot.z < 25 - aside);
    }

    @Test
    void aRoadIsJoinedInTheMiddleOfALink() throws Exception {
        var map = new DirectionScene().meeting(40.5, 1, 24)
            .road(Direction.BOTH, Preference.STRONG, new Vec3(8.5, 1, 20), new Vec3(40.5, 1, 20)).publish();
        var trace = map.trace(new Vec3(20, 1, 24), map.meeting());
        assertTrue(trace.spots().stream().anyMatch(spot -> spot.road() && spot.position().x < 27), "Did not join the road");
        assertTrue(trace.spots().stream().noneMatch(spot -> spot.position().x < 19.5), "Went back to the start of the road");
    }

    /** A house that closes the gap in a long wall, with a doorway on both sides. */
    private static DirectionScene houseInWall() {
        return new DirectionScene().fill(24, 1, 6, 24, 4, 41, STONE).fill(20, 1, 20, 28, 4, 28, STONE).fill(21, 1, 21, 27, 3, 27, AIR)
            .fill(20, 1, 24, 20, 2, 24, AIR).fill(28, 1, 24, 28, 2, 24, AIR)
            .room(21, 1, 21, 27, 3, 27).house(24.5, 1, 22.5).house(12.5, 1, 24.5).meeting(35.5, 1, 24.5);
    }

    private static boolean insideHouse(Vec3 spot) { return spot.x > 21 && spot.x < 28 && spot.z > 21 && spot.z < 28; }

    @Test
    void aHouseIsNoShortcutButCanBeLeftAndReached() throws Exception {
        var map = houseInWall().publish();
        assertFalse(passes(map.route(new Vec3(12.5, 1, 24.5), map.meeting()), DirectionMapTest::insideHouse));
        assertTrue(map.route(new Vec3(22.5, 1, 24.5), map.meeting()).size() < 60, "Did not leave by the nearest door");
        assertTrue(insideHouse(map.route(new Vec3(12.5, 1, 24.5), map.house(0)).getLast()));
    }

    @Test
    void aHouseIsCrossedWhenThereIsNoOtherWay() throws Exception {
        var map = houseInWall().fill(24, 1, 0, 24, 4, 19, STONE).fill(24, 1, 29, 24, 4, 47, STONE).publish();
        assertTrue(passes(map.route(new Vec3(12.5, 1, 24.5), map.meeting()), DirectionMapTest::insideHouse));
    }

    @Test
    void aHouseIsLeftOverAOneWayDrop() throws Exception {
        // The only opening of the raised house is three blocks above the ground.
        var map = new DirectionScene().fill(20, 1, 20, 28, 7, 28, STONE).fill(21, 4, 21, 27, 6, 27, AIR).fill(28, 4, 24, 28, 5, 24, AIR)
            .room(21, 4, 21, 27, 6, 27).house(24.5, 4, 24.5).meeting(38.5, 1, 24.5).publish();
        assertEquals(3, highestDrop(map.route(new Vec3(24.5, 4, 24.5), map.meeting())), 1e-3);
        assertTrue(map.issues().contains("map.navigation.destination_unreachable"));
    }

    @Test
    void aHouseIsLeftThroughAConnectedHouse() throws Exception {
        var map = new DirectionScene().fill(16, 1, 20, 32, 4, 28, STONE).fill(17, 1, 21, 23, 3, 27, AIR).fill(25, 1, 21, 31, 3, 27, AIR)
            .fill(24, 1, 24, 24, 2, 24, AIR).fill(32, 1, 24, 32, 2, 24, AIR)
            .room(17, 1, 21, 23, 3, 27).room(25, 1, 21, 31, 3, 27).house(20.5, 1, 24.5).house(28.5, 1, 24.5).meeting(40.5, 1, 24.5).publish();
        assertTrue(passes(map.route(new Vec3(20.5, 1, 24.5), map.meeting()), spot -> spot.x > 25 && spot.x < 32));
        assertTrue(passes(map.route(new Vec3(40.5, 1, 24.5), map.house(0)), spot -> spot.x > 25 && spot.x < 32));
    }

    @Test
    void floorsAboveEachOtherAreDifferentDestinations() throws Exception {
        var scene = new DirectionScene().fill(18, 5, 18, 30, 5, 30, STONE).fill(17, 1, 24, 17, 5, 24, STONE).block(18, 5, 24, AIR)
            .meeting(26.5, 1, 24.5).house(26.5, 6, 24.5);
        for (int y = 1; y <= 5; y++) scene.block(18, y, 24, Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, net.minecraft.core.Direction.EAST));
        var map = scene.publish();

        var up = map.trace(new Vec3(26.5, 1, 24.5), map.house(0));
        assertTrue(up.traversals().contains(TraversalType.CLIMB));
        assertEquals(6, up.spots().getLast().position().y, .01);
        assertEquals(1, map.route(new Vec3(26.5, 6, 24.5), map.meeting()).getLast().y, .01);
    }

    @Test
    void aDestinationSmallerThanTheGridIsReachedFromTheSpotBesideIt() throws Exception {
        var map = new DirectionScene().meeting(20.25, 1, 20.25, .1).publish();

        assertTrue(map.route(new Vec3(12.5, 1, 20.5), map.meeting()).getLast().distanceTo(new Vec3(20.25, 1, 20.25)) < .36);
    }

    @Test
    void aWalledInSpotHasNoRoute() throws Exception {
        var scene = new DirectionScene().fill(20, 1, 20, 26, 4, 26, STONE).fill(21, 1, 21, 25, 3, 25, AIR).meeting(38.5, 1, 24.5);
        var map = scene.publish();
        var route = map.guide(map.meeting(), 24);
        route.update(new Vec3(23.5, 1, 23.5), false, scene.terrain(map.field()), null);
        assertEquals(GuidedRoute.Status.UNREACHABLE, route.status());
    }

    @Test
    void aClosedIronDoorCountsAsOpen() throws Exception {
        var door = Blocks.IRON_DOOR.defaultBlockState().setValue(DoorBlock.FACING, net.minecraft.core.Direction.EAST);
        var scene = new DirectionScene().fill(24, 1, 0, 24, 4, 47, STONE)
            .block(24, 1, 24, door).block(24, 2, 24, door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER)).meeting(38.5, 1, 24.5);
        var map = scene.publish();
        var feet = new Vec3(12.5, 1, 24.5);

        assertTrue(passes(map.route(feet, map.meeting()), spot -> spot.x > 30));
        assertEquals(GuidedRoute.Status.FOLLOWING, settle(map.guide(map.meeting(), 24), scene, map.field(), feet).status());
    }

    private static GuidedRoute settle(GuidedRoute route, DirectionScene scene, WalkField field, Vec3 feet) {
        var terrain = scene.terrain(field);
        route.recheck();
        for (int update = 0; update < 200; update++) route.update(feet, false, terrain, null);
        return route;
    }

    @Test
    void aBlockPlacedDuringTheMatchIsWalkedAround() throws Exception {
        var scene = new DirectionScene().meeting(38.5, 1, 24.5);
        var map = scene.publish();
        var feet = new Vec3(20.5, 1, 24.5);
        var route = settle(map.guide(map.meeting(), 16), scene, map.field(), feet);
        assertEquals(GuidedRoute.Status.FOLLOWING, route.status());

        scene.fill(26, 1, 22, 26, 3, 27, STONE);
        settle(route, scene, map.field(), feet);
        assertEquals(GuidedRoute.Status.FOLLOWING, route.status());
        assertTrue(route.route().waypoints().stream().noneMatch(point -> point.x > 25.7 && point.x < 27.3 && point.z > 21.7 && point.z < 28.3));
        assertTrue(route.route().waypoints().stream().anyMatch(point -> point.x > 28));

        scene.fill(24, 1, 0, 24, 3, 47, STONE);
        settle(route, scene, map.field(), feet);
        assertEquals(GuidedRoute.Status.BLOCKED, route.status());
    }

    @Test
    void aDetourNeverLeadsUpALedge() throws Exception {
        var scene = platform(3, false);
        var map = scene.publish();
        var feet = new Vec3(20.5, 1, 23.5);
        var route = settle(map.guide(map.house(0), 24), scene, map.field(), feet);
        assertEquals(GuidedRoute.Status.FOLLOWING, route.status());
        scene.fill(22, 1, 22, 23, 4, 24, AIR);
        assertEquals(GuidedRoute.Status.BLOCKED, settle(route, scene, map.field(), feet).status());
    }

    @Test
    void aPlayerInTheAirKeepsTheRouteUntilTheyLand() throws Exception {
        var scene = platform(8, false);
        var map = scene.publish();
        var terrain = scene.terrain(map.field());
        var route = map.guide(map.meeting(), 24);
        route.update(new Vec3(27.5, 9, 23.5), false, terrain, null);
        long revision = route.revision();
        for (double y = 9; y > 1; y -= .5) route.update(new Vec3(26.5, y, 32), true, terrain, null);
        assertEquals(revision, route.revision());
        route.update(new Vec3(26.5, 1, 32), false, terrain, null);
        for (int update = 0; update < 20; update++) route.update(new Vec3(26.5, 1, 32), false, terrain, null);
        assertNotEquals(revision, route.revision());
    }

    private static List<String> hashes(DirectionScene.Published map, Predicate<DirectionTable.Piece> wanted) {
        return map.compiled().table().pieces().stream().filter(wanted).map(DirectionTable.Piece::hash).toList();
    }

    @Test
    void onlyChangedPiecesGetNewHashes() throws Exception {
        // The scene spans two regions, with their border at x = 64.
        java.util.function.Supplier<DirectionScene> scene = () -> new DirectionScene(40, 0).meeting(50.5, 1, 24.5);
        var original = scene.get().house(80.5, 1, 20.5).publish();
        assertEquals(original.compiled().table(), scene.get().house(80.5, 1, 20.5).publish().compiled().table());
        assertEquals(6, original.compiled().pieces().size());

        var moved = scene.get().house(80.5, 1, 30.5).publish();
        int house = original.destination(original.house(0));
        assertEquals(hashes(original, piece -> piece.map() != house), hashes(moved, piece -> piece.map() != house));
        assertNotEquals(hashes(original, piece -> piece.map() == house), hashes(moved, piece -> piece.map() == house));

        var changed = scene.get().house(80.5, 1, 20.5).fill(76, 1, 36, 77, 2, 37, STONE).publish();
        long west = WalkField.regionAt(50, 24);
        assertEquals(hashes(original, piece -> piece.region() == west), hashes(changed, piece -> piece.region() == west));
        assertNotEquals(hashes(original, piece -> piece.region() != west), hashes(changed, piece -> piece.region() != west));
    }

    @Test
    void everySpotLeadsToTheDestinationItClaims() throws Exception {
        var map = houseInWall().publish();
        for (var target : List.of(map.meeting(), map.house(0), map.house(1))) {
            var field = map.field();
            var directions = map.directions(target);
            var spots = new ArrayList<WalkField.Spot>();
            for (int x = 2; x < 46; x += 3) for (int z = 2; z < 46; z += 3) spots.addAll(field.around(new Vec3(x, 1, z)));
            for (var spot : spots) {
                if (!directions.leads(spot)) continue;
                var trace = RouteTrace.follow(field, directions, spot, 1000);
                assertEquals(RouteTrace.End.ARRIVED, trace.end(), () -> "From " + spot.position());
                assertTrue(target.target().contains(trace.spots().getLast().position().x, trace.spots().getLast().position().y,
                    trace.spots().getLast().position().z));
            }
        }
    }
}
