package net.methanium.veiled.infrastructure.navigation.display;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.methanium.veiled.infrastructure.navigation.storage.NavigationFixtures;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationBoundaryClearance;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class DisplayRouteBuilderTest {
    private static final AABB FLOOR = new AABB(0, -1, 0, 32, 0, 32);
    private static final AABB WALL = new AABB(8, 0, 0, 9, 3, 10);
    private static final NavigationRoute AROUND_WALL = path(at(2.5, 5.5), at(7.5, 10.5), at(9.5, 10.5), at(14.5, 5.5));

    @Test void openGroundBecomesOneLeg() {
        var shown = build(path(at(2.5, 2.5), at(8.5, 8.5), at(20.5, 8.5)), terrain(FLOOR));
        assertEquals(List.of(at(2.5, 2.5), at(20.5, 8.5)), shown.route().waypoints());
    }

    @Test void bendsOnlyAtTheCornersOfAWall() {
        var corners = build(AROUND_WALL, terrain(FLOOR, WALL)).route().waypoints();
        assertTrue(corners.size() <= 4, corners.toString());
        for (var bend : corners.subList(1, corners.size() - 1))
            assertTrue(bend.x >= 7 && bend.x <= 10 && bend.z >= 10 && bend.z <= 11, corners.toString());
    }

    @Test void overshootingBendIsPulledBackToTheWall() {
        var path = path(at(1.5, 10.5), at(12.5, 10.5), at(16.5, 6.5));
        var corners = build(path, terrain(FLOOR, WALL)).route().waypoints();
        assertEquals(3, corners.size(), corners.toString());
        assertTrue(corners.get(1).x <= 10, corners.toString());
    }

    @Test void keepsSlopeChanges() {
        var boxes = new ArrayList<>(List.of(FLOOR));
        for (int i = 0; i < 8; i++) boxes.add(new AABB(8 + i * .5, 0, 0, 16, (i + 1) * .25, 8));
        var points = new ArrayList<Vec3>();
        for (double x = 2; x <= 15; x += .5) points.add(new Vec3(x, Math.clamp((x - 7.5) / 2, 0, 2), 2.5));
        var shown = build(new NavigationRoute(points), terrain(boxes.toArray(AABB[]::new)));
        assertEquals(List.of(new Vec3(2, 0, 2.5), new Vec3(7.5, 0, 2.5), new Vec3(11.5, 2, 2.5), new Vec3(15, 2, 2.5)),
            shown.route().waypoints());
    }

    @Test void keepsStairTopAndBottom() {
        var boxes = new ArrayList<>(List.of(FLOOR));
        for (int i = 0; i < 8; i++) boxes.add(new AABB(8 + i * .5, 0, 0, 20, (i + 1) * .5, 8));
        var points = new ArrayList<>(List.of(new Vec3(2.5, 0, 2.5), new Vec3(5, 0, 2.5)));
        for (int i = 0; i < 8; i++) {
            points.add(new Vec3(7.7 + i * .5, i * .5, 2.5));
            points.add(new Vec3(7.7 + i * .5, (i + 1) * .5, 2.5));
        }
        points.add(new Vec3(16.5, 4, 2.5));
        var expected = List.of(points.getFirst(), points.get(2), points.get(17), points.getLast());
        var terrain = terrain(boxes.toArray(AABB[]::new));
        assertEquals(expected, build(new NavigationRoute(points), terrain).route().waypoints());
        assertEquals(expected.reversed(), build(new NavigationRoute(points.reversed()), terrain).route().waypoints());
    }

    @Test void keepsLadderEnds() {
        var points = List.of(at(2.5, 2.5), at(5.5, 2.5), new Vec3(5.5, 1, 2.5), new Vec3(5.5, 2, 2.5),
            new Vec3(5.5, 3, 2.5), new Vec3(6.5, 3, 2.5), new Vec3(9.5, 3, 2.5));
        var climb = TraversalType.CLIMB;
        var walk = TraversalType.WALK;
        var shown = build(new NavigationRoute(points, List.of(walk, climb, climb, climb, climb, walk)),
            terrain(FLOOR, new AABB(6, 0, 0, 12, 3, 8)));
        assertEquals(List.of(points.get(0), points.get(1), points.get(4), points.get(5), points.get(6)), shown.route().waypoints());
        assertEquals(List.of(walk, climb, climb, walk), shown.route().segments());
    }

    @Test void keepsJumps() {
        var points = List.of(at(2.5, 2.5), at(5, 2.5), at(7.5, 2.5), new Vec3(8.5, 1, 2.5), at(9.5, 2.5), at(12, 2.5), at(15.5, 2.5));
        var jump = TraversalType.JUMP;
        var walk = TraversalType.WALK;
        var shown = build(new NavigationRoute(points, List.of(walk, walk, jump, jump, walk, walk)),
            terrain(new AABB(0, -1, 0, 8, 0, 8), new AABB(9, -1, 0, 32, 0, 8)));
        assertEquals(List.of(points.get(0), points.get(2), points.get(3), points.get(4), points.get(6)), shown.route().waypoints());
    }

    @Test void dropKeepsItsEdgeAndLanding() {
        var ledge = new AABB(0, 0, 0, 8, 2, 16);
        var points = List.of(new Vec3(2.5, 2, 2.5), new Vec3(5, 2, 4.5), new Vec3(8.3, 2, 4.5), new Vec3(8.3, 0, 4.5), at(12, 4.5), at(15.5, 8.5));
        for (var drop : List.of(TraversalType.JUMP, TraversalType.WALK)) {
            var types = new ArrayList<>(Collections.nCopies(5, TraversalType.WALK));
            types.set(2, drop);
            var corners = build(new NavigationRoute(points, types), terrain(FLOOR, ledge)).route().waypoints();
            int edge = corners.indexOf(points.get(2));
            assertTrue(edge > 0, corners.toString());
            assertEquals(points.get(3), corners.get(edge + 1));
        }
    }

    @Test void neverAddsADropThePathWentAround() {
        var trench = terrain(new AABB(0, -1, 0, 8, 0, 32), new AABB(10, -1, 0, 32, 0, 32),
            new AABB(8, -1, 12, 10, 0, 32), new AABB(8, -2, 0, 10, -.5, 12));
        var corners = build(path(at(4.5, 6.5), at(4.5, 13.5), at(13.5, 13.5), at(13.5, 6.5)), trench).route().waypoints();
        assertTrue(corners.size() > 2, corners.toString());
        for (int i = 1; i < corners.size(); i++)
            for (double t = 0; t <= 1; t += .01) {
                var feet = corners.get(i - 1).lerp(corners.get(i), t);
                assertFalse(feet.x > 8.3 && feet.x < 9.7 && feet.z < 11.7, corners.toString());
            }
    }

    @Test void keepsTheDoorOnThePathAndAvoidsOthers() {
        var near = new BlockPos(8, 0, 5);
        var far = new BlockPos(8, 0, 12);
        var boxes = new AABB[] {FLOOR, new AABB(8, 0, 0, 9, 3, 5), new AABB(8, 0, 6, 9, 3, 12), new AABB(8, 0, 13, 9, 3, 32)};
        var path = path(at(2.5, 12.5), at(6.5, 12.5), at(6.5, 5.5), at(10.5, 5.5), at(10.5, 12.5), at(14.5, 12.5));
        var corners = build(path, terrain(Set.of(near, near.above(), far, far.above()), List.of(), 2, boxes)).route().waypoints();
        assertTrue(corners.contains(at(8.5, 5.5)), corners.toString());
    }

    @Test void keepsRoadBends() {
        var path = path(at(2.5, 2.5), at(12.5, 2.5), at(12.5, 12.5));
        var bend = at(12.5, 2.5);
        var shown = build(path, Set.of(bend), terrain(FLOOR), null);
        assertEquals(List.of(at(2.5, 2.5), bend, at(12.5, 12.5)), shown.route().waypoints());
    }

    @Test void keepingTurnsStillStraightensStairs() {
        var boxes = new ArrayList<>(List.of(FLOOR));
        for (int i = 0; i < 4; i++) boxes.add(new AABB(8 + i * .5, 0, 0, 20, (i + 1) * .5, 20));
        var points = new ArrayList<>(List.of(at(2.5, 2.5), at(2.5, 4.5), at(5, 4.5)));
        for (int i = 0; i < 4; i++) {
            points.add(new Vec3(7.7 + i * .5, i * .5, 4.5));
            points.add(new Vec3(7.7 + i * .5, (i + 1) * .5, 4.5));
        }
        points.add(new Vec3(14.5, 2, 4.5));
        var path = new NavigationRoute(points);
        assertEquals(Set.of(at(2.5, 4.5)), DisplayRouteBuilder.turns(path));
        var corners = build(path, DisplayRouteBuilder.turns(path), terrain(boxes.toArray(AABB[]::new)), null).route().waypoints();
        assertEquals(List.of(points.get(0), points.get(1), points.get(3), points.get(10), points.getLast()), corners);
    }

    @Test void aGentlyCurvingRoadKeepsBends() {
        var points = IntStream.rangeClosed(0, 30).mapToObj(index -> {
            double angle = Math.toRadians(index * 3);
            return at(80 * Math.sin(angle), 80 * Math.cos(angle));
        }).toList();
        assertTrue(DisplayRouteBuilder.turns(new NavigationRoute(points)).size() >= 6);
    }

    @Test void turnsIgnoreGridStepsAlongADiagonal() {
        var points = new ArrayList<>(List.of(at(2.5, 2.5)));
        for (double step = 0; step < 5; step += .5) {
            points.add(at(3.5 + 2 * step, 2.5 + step));
            points.add(at(3.5 + 2 * step, 3 + step));
        }
        points.add(at(12.5, 13.5));
        assertEquals(Set.of(at(12.5, 7)), DisplayRouteBuilder.turns(new NavigationRoute(points)));
    }

    @Test void shortcutsStayOutOfAvoidedAreasAndTheBoundary() {
        var path = path(at(4.5, 4.5), at(4.5, 14.5), at(14.5, 14.5));
        var house = new AABB(7, 0, 7, 11, 4, 11);
        var avoiding = build(path, terrain(Set.of(), List.of(house), 2, FLOOR)).route().waypoints();
        assertTrue(avoiding.size() > 2);
        for (int i = 1; i < avoiding.size(); i++)
            assertTrue(house.clip(avoiding.get(i - 1).add(0, 1, 0), avoiding.get(i).add(0, 1, 0)).isEmpty(), avoiding.toString());

        var inside = terrain(FLOOR);
        var bounded = new DisplayTerrain(inside.world(), inside.doors(),
            NavigationBoundaryClearance.compile(new CircularPlayArea(4.5, 14.5, 7)), feet -> false);
        assertTrue(build(path(at(4.5, 4.5), at(4.5, 14.5), at(14.5, 14.5)), bounded).route().waypoints().size() > 2);
    }

    @Test void keepsOriginalPointsInUnloadedChunks() {
        var path = path(at(2.5, 2.5), at(24.5, 2.5));
        var corners = build(path, terrain(Set.of(), List.of(), 1, FLOOR)).route().waypoints();
        var unloaded = path.waypoints().stream().filter(point -> point.x >= 16).toList();
        assertEquals(unloaded, corners.subList(corners.size() - unloaded.size(), corners.size()));
        assertTrue(corners.size() <= unloaded.size() + 2, corners.toString());
    }

    @Test void aNewPathToTheSameCornersDoesNotMoveTheLine() {
        var terrain = terrain(FLOOR, WALL);
        var first = build(AROUND_WALL, terrain);
        var corners = first.route().waypoints();
        var bend = corners.get(1);
        var direction = bend.subtract(corners.getFirst()).normalize();
        for (double side : new double[] {-2, -1, 1, 2}) {
            var beside = corners.getFirst().lerp(bend, .4).add(-direction.z * side, 0, direction.x * side);
            var points = new ArrayList<>(List.of(beside));
            points.addAll(AROUND_WALL.waypoints().subList(AROUND_WALL.waypoints().indexOf(at(7.5, 10.5)), AROUND_WALL.waypoints().size()));
            var next = build(new NavigationRoute(points), Set.of(), terrain, first);
            assertEquals(corners, next.route().waypoints());
            assertEquals(first.startDistance() + corners.getFirst().distanceTo(bend) * .4, next.distance(0, 0), 1e-6);
        }

        var away = build(path(at(2.5, 14.5), at(7.5, 10.5), at(9.5, 10.5), at(14.5, 5.5)), Set.of(), terrain, first);
        assertEquals(at(2.5, 14.5), away.route().waypoints().getFirst());
    }

    @Test void seeingPastABendDoesNotMoveTheLine() {
        var beside = at(6.5, 11.5);
        var terrain = terrain(FLOOR, WALL);
        var first = build(AROUND_WALL, terrain);
        var next = path(beside, at(9.5, 10.5), at(14.5, 5.5));
        var corners = first.route().waypoints();
        assertFalse(build(next, terrain).route().waypoints().contains(corners.get(1)));

        var kept = build(next, Set.of(), terrain, first);
        assertEquals(corners, kept.route().waypoints());
        double last = kept.distance(0, 0);
        for (int i = 0; i < next.segments().size(); i++) {
            assertTrue(kept.distance(i, 1) > last);
            last = kept.distance(i, 1);
        }
        assertEquals(first.legStart(corners.size() - 1), last, 1e-6);
    }

    @Test void aKeptLineLeavesAHouseTheNewPathAvoids() {
        var first = build(AROUND_WALL, terrain(FLOOR, WALL));
        var bend = first.route().waypoints().get(1);
        var house = new AABB(bend, bend).inflate(.3, 2, .3);
        var next = path(at(6.5, 11.5), at(9.5, 10.5), at(14.5, 5.5));
        assertFalse(build(next, Set.of(), terrain(Set.of(), List.of(house), 2, FLOOR, WALL), first).route().waypoints().contains(bend));
    }

    @Test void removingTheWallStraightensTheLine() {
        var first = build(AROUND_WALL, terrain(FLOOR, WALL));
        var straight = path(at(2.5, 5.5), at(14.5, 5.5));
        assertEquals(List.of(at(2.5, 5.5), at(14.5, 5.5)), build(straight, Set.of(), terrain(FLOOR), first).route().waypoints());
    }

    @Test void standingBesideAStepDoesNotMoveTheLine() {
        var terrain = terrain(FLOOR, new AABB(8, 0, 0, 12, .5, 32));
        var first = build(overStep(2.5, 6.5), terrain);
        assertEquals(List.of(at(2.5, 6.5), at(7.7, 6.5), new Vec3(7.7, .5, 6.5), new Vec3(12.3, .5, 6.5), at(12.3, 6.5), at(16.5, 6.5)),
            first.route().waypoints());
        for (double z : new double[] {5, 6, 7, 8}) {
            var points = new ArrayList<>(overStep(4.5, z).waypoints());
            points.set(points.size() - 1, at(16.5, 6.5));
            assertEquals(first.route().waypoints(),
                build(new NavigationRoute(points), Set.of(), terrain, first).route().waypoints());
        }
    }

    @Test void climbingOffCenterDoesNotMoveTheLine() {
        var climb = TraversalType.CLIMB;
        var walk = TraversalType.WALK;
        var top = new Vec3(5.5, 3, 2.5);
        var exit = new Vec3(6.5, 3, 2.5);
        var end = new Vec3(9.5, 3, 2.5);
        var terrain = terrain(FLOOR, new AABB(6, 0, 0, 12, 3, 8));
        var first = build(new NavigationRoute(List.of(at(2.5, 2.5), at(5.5, 2.5), top, exit, end), List.of(walk, climb, climb, walk)), terrain);
        var next = new NavigationRoute(List.of(new Vec3(5.6, 1.4, 2.6), new Vec3(5.5, 2, 2.5), top, exit, end), List.of(climb, climb, climb, walk));
        var kept = build(next, Set.of(), terrain, first);
        assertEquals(first.route().waypoints().subList(1, 5), kept.route().waypoints());
        assertEquals(3 + 1.4, kept.distance(0, 0), 1e-6);
    }

    @Test void shortcutCannotClipABlockBetweenSamples() {
        var path = path(at(2.5, 2.5), at(2.5, 12.5), at(12.5, 12.5));
        var post = new AABB(7.81, 0, 7.19, 8, 2, 7.215);
        assertTrue(build(path, terrain(FLOOR, post)).route().waypoints().size() > 2);
    }

    @Test void retainsOnlyCornersThatDoNotMoveRequiredPoints() {
        var firstPath = path(at(2.5, 2.5), at(8.5, 2.5), at(15.5, 2.5));
        var first = build(firstPath, Set.of(at(8.5, 2.5)), terrain(FLOOR), null);
        var next = path(at(2.5, 2.5), at(9, 2.5), at(16, 2.5));
        var replacement = build(next, Set.of(at(9, 2.5)), terrain(FLOOR), first);
        assertEquals(List.of(at(2.5, 2.5), at(9, 2.5), at(16, 2.5)), replacement.route().waypoints());

        var sameBend = path(at(2.5, 2.5), at(8.5, 2.5), at(16, 2.5));
        var longer = build(sameBend, Set.of(at(8.5, 2.5)), terrain(FLOOR), first);
        assertEquals(at(16, 2.5), longer.route().waypoints().getLast());
    }

    @Test void distancesContinueAfterAPassedCornerIsDropped() {
        var bends = Set.of(at(10.5, 2.5), at(10.5, 12.5));
        var path = path(at(2.5, 2.5), at(10.5, 2.5), at(10.5, 12.5), at(20.5, 12.5));
        var first = build(path, bends, terrain(FLOOR), null);
        int from = path.waypoints().indexOf(at(10.5, 6.5));
        var rest = new NavigationRoute(path.waypoints().subList(from, path.waypoints().size()));
        var next = build(rest, bends, terrain(FLOOR), first);
        assertEquals(first.route().waypoints().subList(1, 4), next.route().waypoints());
        assertEquals(first.distance(from, .5), next.distance(0, .5), 1e-6);
    }

    @Test void mapsOriginalPositionsToDisplayDistances() {
        var path = path(at(2.5, 2.5), at(8.5, 8.5), at(20.5, 8.5));
        var shown = build(path, terrain(FLOOR));
        double last = 0;
        for (int i = 0; i < path.segments().size(); i++) {
            assertEquals(last, shown.distance(i, 0), 1e-9);
            assertTrue(shown.distance(i, .5) > last);
            last = shown.distance(i, 1);
        }
        assertEquals(at(2.5, 2.5).distanceTo(at(20.5, 8.5)), last, 1e-6);
        assertEquals(last, shown.legStart(1), 1e-6);
    }

    @Test void smallBudgetsReachTheSameRoute() {
        var builder = new DisplayRouteBuilder(AROUND_WALL, Set.of(), terrain(FLOOR, WALL), null);
        int calls = 1;
        while (!builder.advance(16)) calls++;
        assertTrue(calls > 4);
        assertEquals(build(AROUND_WALL, terrain(FLOOR, WALL)), builder.result());
    }

    private static DisplayRoute build(NavigationRoute path, DisplayTerrain terrain) {
        return build(path, Set.of(), terrain, null);
    }

    private static DisplayRoute build(NavigationRoute path, Set<Vec3> kept, DisplayTerrain terrain, DisplayRoute previous) {
        var builder = new DisplayRouteBuilder(path, kept, terrain, previous);
        assertTrue(builder.advance(Integer.MAX_VALUE));
        return builder.result();
    }

    private static DisplayTerrain terrain(AABB... boxes) { return terrain(Set.of(), List.of(), 2, boxes); }

    private static DisplayTerrain terrain(Set<BlockPos> doors, List<AABB> avoided, int chunks, AABB... boxes) {
        var loaded = new HashSet<Long>();
        for (int x = 0; x < chunks; x++) for (int z = 0; z < 2; z++) loaded.add(ChunkPos.pack(x, z));
        var world = new NavigationFixtures.BoxWorld(List.of(boxes), loaded);
        return new DisplayTerrain(world, doors::contains, null, feet -> avoided.stream().anyMatch(area -> area.contains(feet)));
    }

    private static NavigationRoute overStep(double x, double z) {
        return new NavigationRoute(List.of(at(x, z), at(6, z), at(7.7, z), new Vec3(7.7, .5, z), new Vec3(10, .5, z),
            new Vec3(12.3, .5, z), at(12.3, z), at(16.5, z)));
    }

    /** Walks between the given points in half-block steps along each axis. */
    private static NavigationRoute path(Vec3... corners) {
        var points = new ArrayList<>(List.of(corners[0]));
        for (int i = 1; i < corners.length; i++) {
            var delta = corners[i].subtract(corners[i - 1]);
            int steps = (int) Math.round(Math.max(Math.abs(delta.x), Math.abs(delta.z)) * 2);
            for (int step = 1; step <= steps; step++) points.add(corners[i - 1].lerp(corners[i], step / (double) steps));
        }
        return new NavigationRoute(points);
    }

    private static Vec3 at(double x, double z) { return new Vec3(x, 0, z); }
}
