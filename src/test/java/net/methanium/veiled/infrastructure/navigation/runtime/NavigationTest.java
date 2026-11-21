package net.methanium.veiled.infrastructure.navigation.runtime;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import static org.junit.jupiter.api.Assertions.*;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.map.model.position.PositionKind;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.position.PositionAssignments;
import net.methanium.veiled.position.PositionTransition;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class NavigationTest {
    private final NavigationSettings settings = new NavigationSettings(10, 6, 4000, 5, 20, 8);
    private final Vec3 start = new Vec3(0.5, 0, 0.5);
    private final PositionRegion destination = new PositionRegion(5.5, 0, 0.5, 0, 0, 0.2);

    private static final class World implements WorldCollisionAdapter {
        final List<AABB> shapes = new ArrayList<>(List.of(new AABB(-12, -1, -12, 12, 0, 12)));
        int reads;
        double loadedMaxX = 12;
        public boolean loaded(AABB bounds) { return bounds.maxX < loadedMaxX && bounds.minX > -12 && bounds.minZ > -12 && bounds.maxZ < 12; }
        public List<AABB> collisions(AABB bounds) {
            reads++;
            return shapes.stream().filter(shape -> shape.intersects(bounds)).toList();
        }
        WalkabilityEvaluator evaluator() { return new WalkabilityEvaluator(this, 0.6, 1.8); }
    }

    @Test void routesAroundWallInsteadOfThroughIt() {
        World world = new World();
        world.shapes.add(new AABB(2, 0, -1, 3, 4, 2));
        var route = new AStarPathfinder(settings).find(world.evaluator(), start, destination);
        assertFalse(route.waypoints().isEmpty());
        assertTrue(route.waypoints().stream().anyMatch(point -> point.z < -1 || point.z > 2));
        assertTrue(world.evaluator().valid(route, start));
        assertTrue(destination.target().contains(route.waypoints().getLast().x, route.waypoints().getLast().y, route.waypoints().getLast().z));
    }

    @Test void routesThroughOpenDoorButNotClosedDoorUnderCeiling() {
        World world = new World();
        world.shapes.add(new AABB(2, 0, -12, 3, 4, 0));
        world.shapes.add(new AABB(2, 0, 1, 3, 4, 12));
        world.shapes.add(new AABB(-12, 2, -12, 12, 3, 12));
        // Open door panel sits along the side of the doorway.
        world.shapes.add(new AABB(2, 0, 0, 3, 2, 0.1875));
        assertFalse(new AStarPathfinder(settings).find(world.evaluator(), start, destination).waypoints().isEmpty());
        world.shapes.add(new AABB(2, 0, 0, 2.1875, 2, 1));
        assertEquals(NavigationRoute.EMPTY, new AStarPathfinder(settings).find(world.evaluator(), start, destination));
    }

    @Test void followsHalfHeightStairsAndJumpsOntoFullBlocks() {
        World world = new World();
        world.shapes.add(new AABB(2, 0, -1, 3, 0.5, 2));
        world.shapes.add(new AABB(3, 0, -1, 4, 1, 2));
        world.shapes.add(new AABB(4, 0, -1, 7, 1.5, 2));
        for (var pair : List.of(List.of(new Vec3(1.5, 0, .5), new Vec3(2.5, .5, .5)),
                List.of(new Vec3(2.5, .5, .5), new Vec3(3.5, 1, .5)),
                List.of(new Vec3(3.5, 1, .5), new Vec3(4.5, 1.5, .5)))) {
            assertTrue(world.evaluator().walk(pair.getFirst(), pair.getLast()).isPresent());
            assertTrue(world.evaluator().walk(pair.getLast(), pair.getFirst()).isPresent());
        }
        var goal = new PositionRegion(5.5, 1.5, 0.5, 0, 0, 0.2);
        var route = new AStarPathfinder(settings).find(world.evaluator(), start, goal);
        assertFalse(route.waypoints().isEmpty());
        assertEquals(1.5, route.waypoints().getLast().y);
        assertTrue(world.evaluator().valid(route, start));
        assertFalse(world.evaluator().passage(start, new Vec3(0.5, 1, 1.5)).size() > 0);
        world.shapes.add(new AABB(0, 0, 1, 1, 1, 2));
        assertFalse(world.evaluator().passage(start, new Vec3(0.5, 1, 1.5)).isEmpty());
    }

    @Test void choosesReachableRegionEdgeWhenCenterIsBlocked() {
        World world = new World();
        world.shapes.add(new AABB(5, 0, 0, 6, 4, 1));
        var goal = new PositionRegion(5.5, 0, 0.5, 0, 0, 2);
        var route = new AStarPathfinder(settings).find(world.evaluator(), start, goal);
        assertFalse(route.waypoints().isEmpty());
        Vec3 end = route.waypoints().getLast();
        assertTrue(goal.target().contains(end.x, end.y, end.z));
        assertNotEquals(goal.x(), end.x);
    }

    @Test void respectsUnloadedChunksAndSearchBounds() {
        World world = new World();
        world.loadedMaxX = 2;
        assertEquals(NavigationRoute.EMPTY, new AStarPathfinder(settings).find(world.evaluator(), start, destination));
        var bounded = new NavigationSettings(1, 1, 10, 1, 2, 8);
        assertEquals(NavigationRoute.EMPTY, new AStarPathfinder(bounded).find(new World().evaluator(), start, destination));
    }

    @Test void cachesRoutesDeliversPrivatelyAndRecalculatesAfterDeviationAndObstruction() {
        World world = new World();
        var updates = new ArrayList<UUID>();
        var service = new NavigationService(settings, (id, route) -> updates.add(id));
        UUID player = UUID.randomUUID(), other = UUID.randomUUID();
        var request = new NavigationService.Request(PositionKind.HOUSE, destination, MatchPhase.RETURN_HOME, 200);
        service.update(player, request, start, world.evaluator(), 0);
        var original = service.route(player);
        assertFalse(original.waypoints().isEmpty());
        assertEquals(List.of(player), updates);
        int reads = world.reads;
        service.update(player, request, start, world.evaluator(), 1);
        assertEquals(reads, world.reads);
        service.update(player, request, start, world.evaluator(), 5);
        assertEquals(List.of(player), updates);
        assertEquals(NavigationRoute.EMPTY, service.route(other));
        service.update(player, request, new Vec3(0.5, 0, 4.5), world.evaluator(), 10);
        assertNotEquals(original, service.route(player));
        world.shapes.add(new AABB(2, 0, -12, 3, 5, 12));
        service.update(player, request, start, world.evaluator(), 15);
        assertEquals(NavigationRoute.EMPTY, service.route(player));
        reads = world.reads;
        service.update(player, request, start, world.evaluator(), 20);
        assertEquals(reads, world.reads);
        world.shapes.removeLast();
        service.update(player, request, start, world.evaluator(), 35);
        assertFalse(service.route(player).waypoints().isEmpty());
        service.update(player, null, start, world.evaluator(), 36);
        assertEquals(NavigationRoute.EMPTY, service.route(player));
        assertTrue(updates.stream().allMatch(player::equals));
    }

    @Test void nightConfinementAndCancelledTransitionsNeverRequestNavigation() {
        var assignment = PositionAssignments.containAfterArrival(PositionKind.HOUSE, destination);
        assertNotNull(NavigationService.request(assignment, new PositionTransition(100), MatchPhase.RETURN_HOME));
        assertNull(NavigationService.request(assignment, new PositionTransition(100), MatchPhase.NIGHT_SELECTION));
        assertNull(NavigationService.request(assignment, null, MatchPhase.RETURN_HOME));
        var hard = PositionAssignments.hardRoom(PositionKind.HOUSE, destination, new net.methanium.veiled.spatial.geometry.AcousticRoomId(1));
        // Immediate containment never carries a travel transition.
        assertNull(NavigationService.request(hard, null, MatchPhase.RETURN_HOME));
    }

    @Test void destinationChangesRecalculateImmediatelyAndArrivalClearsTheRoute() {
        World world = new World();
        var updates = new ArrayList<NavigationRoute>();
        var service = new NavigationService(settings, (id, route) -> updates.add(route));
        UUID player = UUID.randomUUID();
        var request = new NavigationService.Request(PositionKind.MEETING_SEAT, destination, MatchPhase.MEETING, 100);
        service.update(player, request, start, world.evaluator(), 0);
        var second = new PositionRegion(0.5, 0, 5.5, 0, 0, 0.2);
        var changed = new NavigationService.Request(PositionKind.EXECUTION_SLOT, second, MatchPhase.MEETING, 100);
        service.update(player, changed, start, world.evaluator(), 1);
        assertEquals(2, updates.size());
        var last = service.route(player).waypoints().getLast();
        assertTrue(second.target().contains(last.x, last.y, last.z));
        service.update(player, changed, last, world.evaluator(), 2);
        assertEquals(NavigationRoute.EMPTY, updates.getLast());
        assertEquals(NavigationRoute.EMPTY, service.route(player));
    }
}
