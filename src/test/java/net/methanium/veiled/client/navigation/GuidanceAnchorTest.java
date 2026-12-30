package net.methanium.veiled.client.navigation;

import static net.methanium.veiled.infrastructure.navigation.display.GuidanceLine.HEIGHT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.methanium.veiled.infrastructure.navigation.display.DisplayRoute;
import net.methanium.veiled.infrastructure.navigation.display.DisplayTerrain;
import net.methanium.veiled.infrastructure.navigation.display.GuidanceLine;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationObstacles;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class GuidanceAnchorTest {
    private static final AABB FLOOR = new AABB(0, -1, 0, 48, 0, 48);
    private static final double FRAME = 1 / 60.;

    private final GuidanceAnchor anchor = new GuidanceAnchor();
    private final List<AABB> blocks = new ArrayList<>(List.of(FLOOR));
    private GuidanceLine line;
    private double progress;
    private boolean corridorOnly;

    @Test void staysPutWithinItsLeashAndIsDraggedJustFarEnoughBeyond() {
        show(at(4, 4), at(40, 4));
        stand(at(4, 4), 1);
        var start = anchor.start();
        for (var step : List.of(at(5.9, 4), at(4, 5.9), at(2.6, 2.6), at(4, 4))) {
            walk(step, FRAME);
            assertEquals(start, anchor.start());
        }
        walk(at(10, 4), FRAME);
        assertEquals(8, anchor.start().x, 1e-6);
        assertEquals(HEIGHT, anchor.start().y, 1e-9);
    }

    @Test void frameRateDoesNotChangeWhereItEndsUp() {
        var ends = new ArrayList<Vec3>();
        for (double frame : new double[] {1 / 20., 1 / 240.}) {
            anchor.snap();
            show(at(4, 4), at(40, 4));
            stand(at(4, 4), .5);
            walk(at(12, 4), frame);
            walk(at(12, 12), frame);
            ends.add(anchor.start());
        }
        assertEquals(0, ends.getFirst().distanceTo(ends.getLast()), .03);
    }

    @Test void jumpsAndSingleStepsDoNotMoveIt() {
        show(at(4, 4), at(40, 4));
        stand(at(4, 4), .5);
        var start = anchor.start();
        for (double height : new double[] {.4, 1, 1.25, .8, .2}) update(at(4, 4).add(0, height, 0), false, FRAME);
        stand(new Vec3(4.5, .5, 4), 1);
        assertEquals(start, anchor.start());
    }

    @Test void snapsToThePlayerAfterATeleportOrReset() {
        show(at(4, 4), at(40, 4));
        stand(at(4, 4), .5);
        update(at(20, 6), true, FRAME);
        assertEquals(at(20, 6).add(0, HEIGHT, 0), anchor.start());
        walk(at(24, 6), FRAME);
        anchor.snap();
        update(at(24, 6), true, FRAME);
        assertEquals(at(24, 6).add(0, HEIGHT, 0), anchor.start());
    }

    @Test void movesTowardsThePlayerWhileAWallBlocksTheNextCorner() {
        blocks.add(new AABB(6, 0, 0, 7, 3, 4.6));
        show(at(4, 5.5), at(12, 5.5), at(12, 20));
        stand(at(4, 3.9), FRAME);
        walk(at(5.5, 5.5), FRAME);
        stand(at(5.5, 5.5), 1);
        assertTrue(terrain().open(anchor.start(), line.at(anchor.aim()).point()));
        var settled = anchor.start();
        stand(at(5.5, 5.5), 1);
        assertEquals(settled, anchor.start());
    }

    @Test void movesOnOnceTheFollowingCornerIsReachableAndSlidesAlongTheLine() {
        blocks.add(new AABB(10, 0, 0, 11, 3, 10));
        show(at(4, 5), at(10.5, 10.5), at(20, 5));
        double corner = line.knots().get(1).distance(), end = line.knots().get(2).distance();
        stand(at(4, 5), 1);
        assertEquals(corner, anchor.aim());

        walk(at(9.4, 9.9), FRAME);
        walk(at(10.6, 10.5), FRAME);
        double last = anchor.aim();
        for (int i = 0; i < 120; i++) {
            update(at(10.6, 10.5), true, FRAME);
            assertTrue(anchor.aim() >= last && anchor.aim() - last < (end - corner) * .2);
            last = anchor.aim();
        }
        assertEquals(end, last);
    }

    @Test void followsTheStepsInsteadOfSkippingTheFootOfAFlight() {
        for (int i = 0; i < 8; i++) blocks.add(new AABB(10 + i * .5, 0, 0, 30, (i + 1) * .5, 8));
        show(at(3, 4), at(9.6, 4), new Vec3(13.6, 4, 4), new Vec3(28, 4, 4));
        stand(at(3, 4), .5);
        walk(at(7, 4), FRAME);
        stand(at(7, 4), 1);
        assertEquals(line.knots().get(1).distance(), anchor.aim(), 1e-6);
        stand(at(9.4, 4), 2);
        assertEquals(line.knots().get(2).distance(), anchor.aim(), 1e-6);
    }

    @Test void staysInAnAuthoredCorridorAroundATurn() {
        corridorOnly = true;
        show(at(4, 4), at(12, 4), at(12, 30));
        stand(at(4, 4), .5);
        walk(at(12, 4), FRAME);
        stand(at(12, 4), 2);
        var start = anchor.start();
        var end = line.at(anchor.aim()).point();
        assertEquals(30, end.z, 1e-6);
        assertTrue(12 - start.lerp(end, (7 - start.z) / (end.z - start.z)).x < .6, start.toString());
        stand(at(12, 4), 1);
        assertEquals(start, anchor.start());
    }

    @Test void returnsToAPassedCornerOnlyAfterThePlayerTurnsAround() {
        blocks.add(new AABB(10, 0, 0, 11, 3, 10));
        show(at(4, 5), at(10.5, 11), at(20, 5));
        double corner = line.knots().get(1).distance(), end = line.knots().get(2).distance();
        stand(at(10.6, 11), 2);
        assertEquals(end, anchor.aim());
        progress = corner + .5;

        stand(at(9.6, 10.6), 2);
        assertEquals(end, anchor.aim());
        walk(at(6, 8), FRAME);
        stand(at(6, 8), 3);
        assertEquals(corner, anchor.aim());
    }

    @Test void continuesFromTheLandingAfterADrop() {
        blocks.add(new AABB(0, 0, 0, 10, 3, 48));
        var walk = TraversalType.WALK;
        show(new NavigationRoute(List.of(new Vec3(4, 3, 4), new Vec3(9.5, 3, 4), new Vec3(10.5, 0, 4), at(20, 4)), List.of(walk, TraversalType.JUMP, walk)));
        stand(new Vec3(4, 3, 4), .5);
        walk(new Vec3(9.8, 3, 4), FRAME);
        stand(new Vec3(9.8, 3, 4), 1);
        assertEquals(3, line.at(anchor.aim()).ground().y, "the line must still run over the edge");

        for (double y = 3; y > 0; y -= .2) update(new Vec3(10.6, y, 4), false, FRAME);
        update(at(10.6, 4), true, FRAME);
        assertEquals(at(10.6, 4).add(0, HEIGHT, 0), anchor.start());
        assertEquals(0, line.at(anchor.aim()).ground().y);
    }

    @Test void neverLeadsBackUpALedge() {
        blocks.add(new AABB(0, 0, 0, 10, 3, 48));
        show(new Vec3(4, 3, 4), new Vec3(4, 3, 40));
        stand(new Vec3(9, 3, 4), .5);
        update(new Vec3(10.5, 1, 4), false, FRAME);
        stand(at(10.5, 4), .5);
        assertNull(anchor.start());
    }

    @Test void shrinksTheHiddenRadiusUntilTheRouteShows() {
        show(at(4, 4), at(40, 4));
        stand(at(4, 4), 1);
        assertEquals(GuidanceAnchor.HIDDEN_RADIUS, anchor.hidden());

        blocks.addAll(List.of(new AABB(7, 0, 0, 8, 3, 20), new AABB(0, 0, 8, 6, 3, 9)));
        anchor.snap();
        show(at(4, 4), at(6.4, 4), at(6.4, 12), at(4, 12));
        stand(at(4, 4), 2);
        assertEquals(GuidanceAnchor.HIDDEN_RADIUS, anchor.hidden());
        blocks.add(new AABB(3, 0, 5, 6, 3, 6));
        stand(at(4, 4), 2);
        assertTrue(anchor.hidden() < 2, "radius " + anchor.hidden());
        stand(at(6.4, 5), 2);
        assertEquals(GuidanceAnchor.HIDDEN_RADIUS, anchor.hidden());
    }

    private void show(Vec3... corners) { show(new NavigationRoute(List.of(corners))); }

    private void show(NavigationRoute route) {
        line = GuidanceLine.raise(DisplayRoute.of(route), geometry());
        progress = 0;
        anchor.snap();
    }

    private Vec3 feet;

    private void stand(Vec3 position, double seconds) {
        for (double time = 0; time < seconds; time += FRAME) update(position, true, FRAME);
    }

    private void walk(Vec3 to, double frame) {
        var from = feet;
        int frames = (int) Math.ceil(from.distanceTo(to) / (4.3 * frame));
        for (int i = 1; i <= frames; i++) update(from.lerp(to, i / (double) frames), true, frame);
    }

    private void update(Vec3 position, boolean grounded, double seconds) {
        feet = position;
        anchor.update(seconds, new GuidanceAnchor.Guide(line, progress, Double.POSITIVE_INFINITY, corridorOnly),
            new GuidanceAnchor.Pose(position, position.add(0, 1.62, 0), grounded), terrain());
    }

    private NavigationSeedGeometry geometry() {
        var chunks = new java.util.HashSet<Long>();
        for (int x = 0; x < 3; x++) for (int z = 0; z < 3; z++) chunks.add(ChunkPos.pack(x, z));
        return new NavigationSeedGeometry(new NavigationObstacles(blocks), Set.of(), Set.of(), Set.of(), chunks);
    }

    private GuidanceAnchor.Surroundings terrain() {
        var walls = List.copyOf(blocks);
        var ground = new DisplayTerrain(geometry(), cell -> false, null, List.of());
        return new GuidanceAnchor.Surroundings() {
            @Override public boolean open(Vec3 from, Vec3 to) { return walls.stream().allMatch(wall -> wall.clip(from, to).isEmpty()); }
            @Override public boolean visible(Vec3 from, Vec3 to) { return open(from, to); }
            @Override public boolean walkable(Vec3 from, Vec3 to) { return ground.walkable(from, to); }
        };
    }

    private static Vec3 at(double x, double z) { return new Vec3(x, 0, z); }
}
