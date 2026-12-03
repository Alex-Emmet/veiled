package net.methanium.veiled.client.navigation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.Collections;
import java.util.List;
import java.util.Set;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationObstacles;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedValidator;
import net.methanium.veiled.infrastructure.navigation.graph.TraversalType;
import net.methanium.veiled.infrastructure.navigation.search.NavigationRoute;
import net.methanium.veiled.infrastructure.navigation.search.NavigationRouteProgress;
import net.methanium.veiled.infrastructure.navigation.path.GuidanceJourney.JourneyWindow;
import net.methanium.veiled.infrastructure.navigation.search.RouteWindow;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class ClientRoutePlaybackTest {
    private static final NavigationSeedGeometry FLOOR = new NavigationSeedGeometry(
        new NavigationObstacles(List.of(new AABB(0, 0, 0, 16, 1, 16))),
        Set.of(), Set.of(), Set.of(), Set.of(ChunkPos.pack(0, 0)));

    @Test void sidestepReusesTheRouteAtTheSameElevationAndChecksTheDoorAhead() {
        var playback = new ClientRoutePlayback();
        playback.route = route(point(1.5), point(2.5), point(4.5));
        playback.current = new JourneyWindow.Unproven(new RouteWindow(playback.route, 0, 0, true));
        playback.progress.moveTo(1, 0);
        var position = point(2.5).add(0, 0, .85);

        var join = playback.directRejoin(position, validator(position, Set.of()));
        assertEquals(1, join.waypoint());
        assertEquals(List.of(position, point(2.5), point(4.5)), playback.splice(join).waypoints());
        assertNull(playback.directRejoin(position, validator(position, Set.of(new BlockPos(3, 1, 1)))));
        assertNull(playback.directRejoin(position.add(0, 1, 0), validator(position.add(0, 1, 0), Set.of())));
    }

    @Test void skipsAheadIntoTheNextLoadedWindow() {
        var playback = new ClientRoutePlayback();
        playback.route = route(point(1.5), point(2.5), point(3.5));
        playback.current = new JourneyWindow.Unproven(new RouteWindow(playback.route, 0, 0, false));
        var next = new RouteWindow(route(point(2.5), point(3.5), point(5.5), point(7.5)), 1, 1, true);
        playback.next = new JourneyWindow.Unproven(next);
        var position = point(5.5).add(0, 0, .85);

        var join = playback.directRejoin(position, validator(position, Set.of()));
        assertSame(playback.next, join.window());
        var candidate = playback.splice(join);
        playback.repair(candidate, new NavigationRouteProgress(), join);
        assertEquals(List.of(position, point(5.5), point(7.5)), candidate.waypoints());
        assertSame(next, playback.current.geometry());
        assertNull(playback.next);
    }

    private static NavigationSeedValidator validator(Vec3 position, Set<BlockPos> blocked) {
        return new NavigationSeedValidator(position, false, FLOOR, null, blocked);
    }

    private static NavigationRoute route(Vec3... points) {
        return new NavigationRoute(List.of(points), Collections.nCopies(points.length - 1, TraversalType.WALK));
    }

    private static Vec3 point(double x) { return new Vec3(x, 1, 1.5); }
}
