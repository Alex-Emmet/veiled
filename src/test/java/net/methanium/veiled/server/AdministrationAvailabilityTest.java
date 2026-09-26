package net.methanium.veiled.server;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class AdministrationAvailabilityTest {
    @Test
    void failedStartCleanupBlocksWaitingOperationsAndStart() {
        var availability = new AdministrationAvailability(false, false, false, true,
            false, false, false, false, true);

        assertFalse(availability.canConfigureWaiting());
        assertFalse(availability.canOpenEditor());
        assertFalse(availability.canStart());
        assertFalse(availability.canStop());
    }

    @Test
    void editorLoadingAllowsCancelButNotOpenOrEdit() {
        var availability = new AdministrationAvailability(true, false, false, false,
            false, true, false, false, false);

        assertFalse(availability.canOpenEditor());
        assertFalse(availability.canUseEditor());
        assertTrue(availability.canCancelEditor());
    }
}
