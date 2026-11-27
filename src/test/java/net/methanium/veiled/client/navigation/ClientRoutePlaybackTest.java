package net.methanium.veiled.client.navigation;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import net.methanium.veiled.infrastructure.navigation.search.NavigationRoute;
import net.methanium.veiled.infrastructure.navigation.search.RouteWindow;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

final class ClientRoutePlaybackTest {
    @Test void advancesOnlyWhenTheFollowingWindowContainsCurrentProgress() {
        var playback = new ClientRoutePlayback();
        playback.current = new RouteWindow(new NavigationRoute(List.of(point(0), point(1), point(2))), 10, 10, false);
        playback.route = playback.current.route();
        playback.next = new RouteWindow(new NavigationRoute(List.of(point(1), point(2), point(3))), 11, 11, true);
        assertFalse(playback.advance(point(0)));
        playback.progress.moveTo(1, .5);
        assertTrue(playback.advance(point(1.5)));
        assertEquals(11, playback.current.startSegment());
        assertEquals(0, playback.progress.segmentIndex());
        assertEquals(.5, playback.progress.fraction());
        assertNull(playback.next);
        playback.clear();
        assertEquals(NavigationRoute.EMPTY, playback.route);
        assertNull(playback.current);
    }

    @Test void acceptsAZeroSegmentTerminalWindowAtTheSameGlobalPosition() {
        var playback = new ClientRoutePlayback();
        playback.current = new RouteWindow(new NavigationRoute(List.of(point(0))), 5, 5, false);
        playback.route = playback.current.route();
        playback.next = new RouteWindow(new NavigationRoute(List.of(point(0))), 5, 5, true);
        assertTrue(playback.advance(point(0)));
        assertTrue(playback.current.last());
        assertEquals(0, playback.progress.segmentIndex());
    }

    @Test void reportsPendingCoverageWithoutInventingATail() {
        var playback = new ClientRoutePlayback();
        playback.current = new RouteWindow(new NavigationRoute(List.of(point(0), point(1))), 0, 0, false);
        playback.route = playback.current.route();
        playback.progress.moveTo(0, 1);
        assertTrue(playback.continuationPending());
        assertEquals(point(1), playback.route.waypoints().getLast());
    }

    private static Vec3 point(double x) { return new Vec3(x, 1, 2); }
}
