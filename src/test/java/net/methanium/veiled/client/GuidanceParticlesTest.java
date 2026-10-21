package net.methanium.veiled.client;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.map.PositionKind;
import net.methanium.veiled.navigation.NavigationRoute;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class GuidanceParticlesTest {
    @Test void largeBoundaryUsesParticleDistanceInsteadOfCenterDistance() {
        assertTrue(GuidanceParticles.visible(100, 0, 99, 0, 8));
        assertFalse(GuidanceParticles.visible(0, 100, 99, 0, 8));
        assertFalse(GuidanceParticles.visible(-100, 0, 99, 0, 8));
    }

    @Test void trailSamplesOnlyLocalSegmentsAtTheirActualElevation() {
        var route = new NavigationRoute(List.of(new Vec3(0, 0, 0), new Vec3(1, 0.5, 0),
            new Vec3(2, 1, 0), new Vec3(100, 1, 0)));
        var points = GuidanceParticles.localRoute(route, Vec3.ZERO, 2);
        assertFalse(points.isEmpty());
        assertTrue(points.stream().allMatch(point -> point.lengthSqr() <= 4));
        assertTrue(points.stream().anyMatch(point -> point.y > 0));
        assertFalse(GuidanceParticles.active(PositionKind.MEETING_SEAT, MatchPhase.RETURN_HOME));
        assertFalse(GuidanceParticles.active(PositionKind.FREE, MatchPhase.NIGHT_SELECTION));
    }
}
