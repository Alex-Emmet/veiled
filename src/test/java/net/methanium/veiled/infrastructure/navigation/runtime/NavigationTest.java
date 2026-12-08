package net.methanium.veiled.infrastructure.navigation.runtime;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Set;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationObstacles;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
import net.methanium.veiled.infrastructure.navigation.geometry.WalkabilityEvaluator;
import net.methanium.veiled.infrastructure.navigation.search.AStarPathfinder;
import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class NavigationTest {
    private static final Vec3 ORIGIN = new Vec3(0.5, 0, 0.5);
    private static final Vec3 GOAL = new Vec3(3.25, 0, 0.5);
    private static final AABB FLOOR = new AABB(-4, -1, -4, 5, 0, 5);
    private static final Set<Long> LOADED = Set.of(ChunkPos.pack(-1, -1), ChunkPos.pack(-1, 0),
        ChunkPos.pack(0, -1), ChunkPos.pack(0, 0));

    @Test void rejoinRoutesAroundObstaclesAndPreservesResultsAcrossWorkSlices() {
        var geometry = geometry(List.of(FLOOR, new AABB(1.5, 0, 0, 2, 4, 1)), LOADED);
        var expected = AStarPathfinder.rejoin(geometry, null, Set.of(), ORIGIN, List.of(GOAL)).advance(192);
        var search = AStarPathfinder.rejoin(geometry, null, Set.of(), ORIGIN, List.of(GOAL));

        NavigationRoute sliced = search.advance(1);
        assertNull(sliced);
        for (int step = 1; step < 192 && sliced == null; step++) sliced = search.advance(1);
        assertEquals(expected, sliced);
        assertEquals(GOAL, expected.waypoints().getLast());
        assertTrue(expected.waypoints().stream().anyMatch(point -> point.z <= -0.3 || point.z >= 1.3));
        assertTrue(new WalkabilityEvaluator(geometry, 0.6, 1.8).valid(expected, ORIGIN));
    }

    @Test void rejoinRequiresLoadedGeometryAndAnAnchorWithinItsLocalBounds() {
        var unloaded = geometry(List.of(FLOOR), Set.of());
        assertEquals(NavigationRoute.EMPTY, AStarPathfinder.rejoin(unloaded, null, Set.of(), ORIGIN, List.of(GOAL)).advance(192));
        var loaded = geometry(List.of(FLOOR), LOADED);
        var remote = GOAL.add(5, 0, 0);
        assertEquals(NavigationRoute.EMPTY, AStarPathfinder.rejoin(loaded, null, Set.of(), ORIGIN, List.of(remote)).advance(192));
    }

    @Test void rejoinAvoidsDynamicallyBlockedAnchorAndKeepsTheAlternateAnchor() {
        var geometry = geometry(List.of(FLOOR), LOADED);
        var alternate = new Vec3(0.5, 0, 2.5);
        var route = AStarPathfinder.rejoin(geometry, null, Set.of(BlockPos.containing(GOAL)),
            ORIGIN, List.of(GOAL, alternate)).advance(192);
        assertEquals(alternate, route.waypoints().getLast());
    }

    @Test void evaluatorWalksBetweenHalfHeightStairSurfacesInBothDirections() {
        var geometry = geometry(List.of(FLOOR, new AABB(2, 0, -1, 3, 0.5, 2),
            new AABB(3, 0, -1, 4, 1, 2), new AABB(4, 0, -1, 5, 1.5, 2)), LOADED);
        var evaluator = new WalkabilityEvaluator(geometry, 0.6, 1.8);
        var steps = List.of(new Vec3(1.5, 0, .5), new Vec3(2.5, .5, .5),
            new Vec3(3.5, 1, .5), new Vec3(4.5, 1.5, .5));
        for (int step = 1; step < steps.size(); step++) {
            var lower = steps.get(step - 1);
            var upper = steps.get(step);
            assertTrue(evaluator.walk(lower, upper).isPresent());
            assertTrue(evaluator.walk(upper, lower).isPresent());
        }
    }

    private static NavigationSeedGeometry geometry(List<AABB> shapes, Set<Long> loaded) {
        return new NavigationSeedGeometry(new NavigationObstacles(shapes), Set.of(), Set.of(), Set.of(), loaded);
    }
}
