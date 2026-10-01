package net.methanium.veiled.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.config.GameConfigs;
import net.methanium.veiled.map.CircularPlayArea;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.MapEditorStatus;
import net.methanium.veiled.map.PlayerSlot;
import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.map.validation.ValidationReport;

class MapEditorViewProjectorTest {
    @Test
    void projectionPreservesSlotIndicesAndNullablePositions() {
        PositionRegion first = new PositionRegion(1, 2, 3, 0, 0, 2);
        PositionRegion second = new PositionRegion(4, 5, 6, 90, -30, 3);
        MapDefinition definition = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "test", "Test", "test",
            new CircularPlayArea(0, 0, 20), first,
            List.of(new PlayerSlot(first, second), new PlayerSlot(first, null)),
            List.of(second), GameConfigs.standard(), 0, second);
        MapEditorStatus status = new MapEditorStatus(UUID.randomUUID(), UUID.randomUUID(), 8,
            true, true, false, definition, new ValidationReport(List.of()), "playerSlots[0].meetingSeat");

        var view = MapEditorViewProjector.project(status, "veiled:editor_test");

        assertEquals("veiled:editor_test", view.levelId());
        assertEquals(8, view.revision());
        assertEquals(90, view.meetingArea().yaw());
        assertEquals(-30, view.meetingArea().pitch());
        assertEquals(3, view.meetingArea().radius());
        assertEquals(true, view.dirty());
        assertEquals(true, view.canUndo());
        assertEquals(false, view.canRedo());
        assertEquals("playerSlots[0].meetingSeat", view.selectedMarker());
        assertEquals(0, view.slots().get(0).index());
        assertEquals(1, view.slots().get(1).index());
        assertNotNull(view.slots().get(0).house());
        assertNotNull(view.slots().get(0).seat());
        assertNotNull(view.slots().get(1).house());
        assertNull(view.slots().get(1).seat());
    }
}
