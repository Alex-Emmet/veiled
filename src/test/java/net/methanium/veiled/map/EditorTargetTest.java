package net.methanium.veiled.map;

import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.map.authoring.MapDraft;
import net.methanium.veiled.map.authoring.target.EditorTarget;
import net.methanium.veiled.map.authoring.target.EditorTargetKind;
import net.methanium.veiled.map.authoring.target.EditorTargets;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.server.runtime.VeiledOperationException;

class EditorTargetTest {
    @Test
    void targetsProduceStableValidationPaths() {
        assertEquals("daySpawn", EditorTarget.daySpawn().validationPath());
        assertEquals("meetingArea", EditorTarget.meetingArea().validationPath());
        assertEquals("playerSlots[2].house", new EditorTarget(EditorTargetKind.HOUSE, 2).validationPath());
        assertEquals("playerSlots[2].meetingSeat", new EditorTarget(EditorTargetKind.SEAT, 2).validationPath());
        assertEquals("executionPositions[1]", new EditorTarget(EditorTargetKind.EXECUTION, 1).validationPath());
    }

    @Test
    void staleIndexedTargetsFailAsEditorOperations() {
        MapDraft draft = new MapDraft("map", "Map", "map", new CircularPlayArea(0, 0, 10));
        draft.addPlayerSlot();
        assertThrows(VeiledOperationException.class,
            () -> EditorTargets.get(draft, new EditorTarget(EditorTargetKind.HOUSE, 2)));
        assertThrows(VeiledOperationException.class,
            () -> EditorTargets.get(draft, new EditorTarget(EditorTargetKind.EXECUTION, 0)));
    }
}
