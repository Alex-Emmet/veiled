package net.methanium.veiled.map;

import net.methanium.veiled.map.authoring.MapDraft;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PositionAnchor;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.model.position.PositionTarget;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class VerticalPlayBoundsTest {
    @Test void inclusiveBlocksAndRegionTolerance() {
        var bounds = new VerticalPlayBounds(-5, 5);
        assertTrue(bounds.contains(-5));
        assertTrue(bounds.contains(5));
        assertTrue(bounds.contains(6));
        assertFalse(bounds.contains(-5.01));
        assertFalse(bounds.contains(6.01));
        assertTrue(bounds.contains((PositionRegion) null));
        assertTrue(bounds.contains(new PositionRegion(new PositionTarget(new PositionAnchor(0, 0, 0, 0, 0), 1, 5))));
        assertFalse(bounds.contains(new PositionRegion(new PositionTarget(new PositionAnchor(0, -1, 0, 0, 0), 1, 5))));
        assertThrows(IllegalArgumentException.class, () -> new VerticalPlayBounds(5, 4));
    }

    @Test void expansionUsesFlooredMarkerMarginAndNeverShrinks() {
        var bounds = new VerticalPlayBounds(-20, 20);
        assertEquals(bounds, bounds.expandedTo(0));
        assertEquals(new VerticalPlayBounds(-20, 60), bounds.expandedTo(50.9));
        assertEquals(new VerticalPlayBounds(-61, 20), bounds.expandedTo(-50.1));
        assertEquals(new VerticalPlayBounds(-64, 319), new VerticalPlayBounds(-100, 400).clampedTo(-64, 319));
    }

    @Test void draftHistoryAndForkKeepExplicitBoundsAndMarkersOnlyExpand() {
        var draft = new MapDraft("test", "Test", "test", new CircularPlayArea(0, 0, 32));
        draft.setVerticalBounds(new VerticalPlayBounds(50, 70));
        var state = draft.snapshot();
        draft.setDaySpawn(new PositionRegion(0, 100, 0, 0, 0, 1));
        draft.expandVerticalBoundsFor(draft.daySpawn());
        assertEquals(new VerticalPlayBounds(50, 110), draft.verticalBounds());
        draft.setDaySpawn(new PositionRegion(0, 60, 0, 0, 0, 1));
        draft.expandVerticalBoundsFor(draft.daySpawn());
        assertEquals(new VerticalPlayBounds(50, 110), draft.verticalBounds());
        draft.restore(state);
        assertEquals(state.verticalBounds(), draft.verticalBounds());
        assertEquals(state.verticalBounds(), MapDraft.from(draft.build()).verticalBounds());
        assertEquals(state.verticalBounds(), MapDraft.fork("fork", draft.build()).verticalBounds());
    }
}
