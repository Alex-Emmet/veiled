package net.methanium.veiled.client.screen.cartography.workspace;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.model.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.model.MapProjection;
import net.methanium.veiled.map.cartography.model.WorldXZ;
import org.junit.jupiter.api.Test;

class CartographyCalibrationStateTest {
    @Test
    void storesPairedSamplesAndResetsPreview() {
        var state = new CartographyCalibrationState();
        var projection = new MapProjection(0, 0, 0, 0, 1, 1);
        var firstWorld = new WorldXZ(1, 2);
        var firstMap = new MapPoint(3, 4);

        state.addCalibration(firstWorld, firstMap, null);
        state.addCalibration(new WorldXZ(5, 6), new MapPoint(7, 8), projection);

        assertEquals(2, state.calibrationSamples().size());
        assertEquals(firstWorld, state.calibrationSamples().getFirst().world());
        assertEquals(firstMap, state.calibrationSamples().getFirst().map());
        assertEquals(projection, state.preview());

        state.addVerification(new WorldXZ(9, 10), new MapPoint(11, 12));
        assertEquals(1, state.verificationSamples().size());
        state.reset();
        assertTrue(state.calibrationSamples().isEmpty());
        assertTrue(state.verificationSamples().isEmpty());
        assertNull(state.preview());
    }

    @Test
    void advancedModeRequiresThreeSamplesAndResetKeepsMode() {
        var state = new CartographyCalibrationState();
        state.setAdvanced(true);
        assertTrue(state.advanced());
        assertEquals(3, state.requiredSamples());
        var projection = new MapProjection(0, 0, 0, 0, 1, 1);
        state.addCalibration(new WorldXZ(1, 1), new MapPoint(1, 1), null);
        state.addCalibration(new WorldXZ(2, 2), new MapPoint(2, 2), null);
        assertNull(state.preview());
        state.addCalibration(new WorldXZ(3, 3), new MapPoint(3, 3), projection);
        assertEquals(projection, state.preview());

        state.reset();
        assertTrue(state.advanced());
        assertFalse(state.hasWorld(new WorldXZ(1, 1)));
    }
}
