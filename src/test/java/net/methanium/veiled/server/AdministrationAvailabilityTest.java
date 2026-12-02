package net.methanium.veiled.server;

import net.methanium.veiled.server.runtime.*;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class AdministrationAvailabilityTest {
    @Test
    void failedStartCleanupBlocksWaitingOperationsAndStart() {
        var availability = new AdministrationAvailability(false, false, false, true,
            false, false, false, false, true, null, false, false);

        assertFalse(availability.canConfigureWaiting());
        assertFalse(availability.canOpenEditor());
        assertFalse(availability.canStartMatch());
        assertFalse(availability.canStopMatch());
    }

    @Test
    void editorLoadingAllowsCancelButNotOpenOrEdit() {
        var availability = new AdministrationAvailability(true, false, false, false,
            false, true, false, false, false, null, false, false);

        assertFalse(availability.canOpenEditor());
        assertFalse(availability.canModifyEditor());
        assertTrue(availability.canCancelEditor());
    }

    @Test
    void savingAllowsInspectionButNeitherMutationNorCancellation() {
        var availability = new AdministrationAvailability(true, false, false, false,
            true, false, false, false, false,
            net.methanium.veiled.map.authoring.MapEditorWorkspace.State.SAVING, false, false);
        assertTrue(availability.canInspectEditor());
        assertFalse(availability.canModifyEditor());
        assertFalse(availability.canCancelEditor());
        assertFalse(availability.canStartMatch());
        assertFalse(availability.canOpenPreview());
    }

    @Test
    void preparationAllowsStopAndCleanupRestoresWaiting() {
        var starting = new AdministrationAvailability(false, false, true, false,
            false, false, false, false, false, null, false, false);
        assertTrue(starting.canStopMatch());
        assertFalse(starting.canConfigureWaiting());
        assertFalse(starting.canOpenEditor());
        var waiting = new AdministrationAvailability(true, false, false, false,
            false, false, false, true, false, null, false, false);
        assertTrue(waiting.canConfigureWaiting());
        assertTrue(waiting.canOpenEditor());
        assertTrue(waiting.canStartMatch());
        assertFalse(waiting.canStopMatch());
    }

    @Test
    void previewConflictsWithEditorAndAnotherPreview() {
        var preview = new AdministrationAvailability(true, false, false, false,
            false, false, false, false, false, null, true, false);
        assertTrue(preview.canExitPreview());
        assertFalse(preview.canOpenPreview());
        assertFalse(preview.canOpenEditor());
    }
}
