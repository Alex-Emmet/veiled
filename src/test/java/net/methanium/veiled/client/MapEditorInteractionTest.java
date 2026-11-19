package net.methanium.veiled.client;

import net.methanium.veiled.client.editor.*;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class MapEditorInteractionTest {
    @Test
    void rightClickIsConsumedOnlyForActiveEditorPointing() {
        assertFalse(MapEditorInteraction.consumesUse(false, true, true, true, false));
        assertFalse(MapEditorInteraction.consumesUse(true, false, true, true, false));
        assertFalse(MapEditorInteraction.consumesUse(true, true, false, true, false));
        assertFalse(MapEditorInteraction.consumesUse(true, true, true, false, false));
        assertFalse(MapEditorInteraction.consumesUse(true, true, true, true, true));
        assertTrue(MapEditorInteraction.consumesUse(true, true, true, true, false));
    }
}
