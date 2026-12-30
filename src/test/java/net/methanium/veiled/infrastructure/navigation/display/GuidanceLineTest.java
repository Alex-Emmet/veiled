package net.methanium.veiled.infrastructure.navigation.display;

import static net.methanium.veiled.infrastructure.navigation.display.GuidanceLine.HEIGHT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationObstacles;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class GuidanceLineTest {
    @Test void followsTheCornersAtOneHeight() {
        var corners = List.of(new Vec3(1, 0, 1), new Vec3(9, 0, 1), new Vec3(9, 0, 9));
        assertEquals(corners.stream().map(corner -> corner.add(0, HEIGHT, 0)).toList(), points(raise(new NavigationRoute(corners))));
    }

    @Test void runsToTheEdgeAndThenStraightDown() {
        var platform = new AABB(0, 0, 0, 5, 3, 4);
        for (var drop : List.of(TraversalType.JUMP, TraversalType.WALK)) {
            var line = GuidanceLine.raise(DisplayRoute.of(new NavigationRoute(
                List.of(new Vec3(1, 3, 1), new Vec3(5, 3, 1), new Vec3(7, 0, 1), new Vec3(12, 0, 1)),
                List.of(TraversalType.WALK, drop, TraversalType.WALK))), world(platform));
            assertEquals(List.of(new Vec3(1, 3 + HEIGHT, 1), new Vec3(5, 3 + HEIGHT, 1), new Vec3(5.25, 3 + HEIGHT, 1),
                new Vec3(5.25, HEIGHT, 1), new Vec3(7, HEIGHT, 1), new Vec3(12, HEIGHT, 1)), points(line));
        }
    }

    @Test void landsBetweenConsecutiveJumps() {
        var jump = TraversalType.JUMP;
        var line = GuidanceLine.raise(DisplayRoute.of(new NavigationRoute(
            List.of(new Vec3(1, 4, 1), new Vec3(4, 2, 1), new Vec3(8, 0, 1)), List.of(jump, jump))),
            world(new AABB(0, 0, 0, 1.5, 4, 4), new AABB(3, 0, 0, 5, 2, 4)));
        assertTrue(points(line).contains(new Vec3(4, 2 + HEIGHT, 1)), points(line).toString());
    }

    @Test void jumpArcsBecomeOneTurnAndKeepTheirDistances() {
        var jump = TraversalType.JUMP;
        var display = DisplayRoute.of(new NavigationRoute(List.of(new Vec3(1, 0, 1), new Vec3(1.5, 1.2, 1), new Vec3(2, 1, 1), new Vec3(6, 1, 1)),
            List.of(jump, jump, TraversalType.WALK)));
        var line = GuidanceLine.raise(display, world());
        assertEquals(List.of(new Vec3(1, HEIGHT, 1), new Vec3(1, 1 + HEIGHT, 1), new Vec3(2, 1 + HEIGHT, 1), new Vec3(6, 1 + HEIGHT, 1)), points(line));
        assertEquals(display.distance(2, 0), line.knots().get(2).distance(), 1e-9);
        assertEquals(new Vec3(4, 1 + HEIGHT, 1), line.at(display.distance(2, .5)).point());
    }

    @Test void ducksUnderALowCeilingOnly() {
        var ceiling = new AABB(6, 1.3, 0, 7, 2, 4);
        var line = GuidanceLine.raise(DisplayRoute.of(new NavigationRoute(List.of(new Vec3(1, 0, 1), new Vec3(12, 0, 1)))), world(ceiling));
        for (double distance = 0; distance <= 11; distance += .1) {
            var point = line.at(distance).point();
            assertTrue(!ceiling.inflate(GuidanceLine.HALF_WIDTH).contains(point), point.toString());
        }
        assertEquals(HEIGHT, line.at(0).point().y);
        assertEquals(HEIGHT, line.at(11).point().y);
        assertTrue(line.knots().size() <= 6, line.knots().toString());
    }

    private static List<Vec3> points(GuidanceLine line) { return line.knots().stream().map(GuidanceLine.Knot::point).toList(); }

    private static GuidanceLine raise(NavigationRoute route) { return GuidanceLine.raise(DisplayRoute.of(route), world()); }

    private static NavigationSeedGeometry world(AABB... boxes) {
        return new NavigationSeedGeometry(new NavigationObstacles(List.of(boxes)), Set.of(), Set.of(), Set.of(), Set.of(ChunkPos.pack(0, 0)));
    }
}
