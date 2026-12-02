package net.methanium.veiled.map.cartography;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.validation.*;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class MapProjectionTest {
    @Test void affineCalibrationSupportsRotationShearAndInversion() {
        var expected = new MapProjection(100, -200, 50, 70, 0, 0.3, -2, 1.5);
        var world = java.util.List.of(new WorldXZ(100, -200), new WorldXZ(110, -200), new WorldXZ(105, -180));
        var map = world.stream().map(point -> expected.project(point.x(), point.z())).toList();
        var calibrated = MapProjection.calibrate(world, map);
        assertTrue(CartographyValidator.validProjection(calibrated));
        for (var point : java.util.List.of(new WorldXZ(-999, 222), new WorldXZ(105, -180))) {
            var restored = calibrated.unproject(expected.project(point.x(), point.z()));
            assertEquals(point.x(), restored.x(), 1e-8); assertEquals(point.z(), restored.z(), 1e-8);
        }
    }
    @Test void rejectsSingularUnstableAndCollinearCalibrations() {
        assertFalse(CartographyValidator.validProjection(new MapProjection(0, 0, 0, 0, 1, 1, 1, 1)));
        assertFalse(CartographyValidator.validProjection(new MapProjection(0, 0, 0, 0, 1, 1e-12)));
        assertThrows(IllegalArgumentException.class, () -> MapProjection.calibrate(
            java.util.List.of(new WorldXZ(0, 0), new WorldXZ(1, 1), new WorldXZ(2, 2)),
            java.util.List.of(new MapPoint(0, 0), new MapPoint(1, 0), new MapPoint(0, 1))));
    }
    @Test void negativeCoordinatesNonuniformInvertedAxesAndOriginRoundTrip() {
        MapProjection projection = new MapProjection(-10000, 20000, 100, 80, 2, -3);
        assertEquals(new MapPoint(120, 110), projection.project(-9990, 19990));
        assertEquals(new WorldXZ(-9990, 19990), projection.unproject(new MapPoint(120, 110)));
    }
    @Test void rejectsNonfiniteValuesAndZeroScales() {
        assertFalse(CartographyValidator.validProjection(new MapProjection(0, 0, 0, 0, 0, 1)));
        assertFalse(CartographyValidator.validProjection(new MapProjection(0, 0, 0, 0, 1, -0.0)));
        for (double invalid : new double[] {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            assertFalse(CartographyValidator.validProjection(new MapProjection(invalid, 0, 0, 0, 1, 1)));
            assertFalse(CartographyValidator.validProjection(new MapProjection(0, invalid, 0, 0, 1, 1)));
            assertFalse(CartographyValidator.validProjection(new MapProjection(0, 0, invalid, 0, 1, 1)));
            assertFalse(CartographyValidator.validProjection(new MapProjection(0, 0, 0, invalid, 1, 1)));
            assertFalse(CartographyValidator.validProjection(new MapProjection(0, 0, 0, 0, invalid, 1)));
            assertFalse(CartographyValidator.validProjection(new MapProjection(0, 0, 0, 0, 1, invalid)));
        }
    }
}
