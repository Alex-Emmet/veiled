package net.methanium.veiled.client.screen.inventory;

import net.methanium.veiled.client.screen.*;


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class VeiledScreenLayoutTest {
    @Test
    void tableAreasDependOnlyOnTheWindow() {
        for (int[] size : new int[][] {{320, 240}, {426, 240}, {480, 270}, {640, 360}, {854, 480}, {1280, 720}}) {
            var layout = VeiledScreenLayout.calculate(size[0], size[1]);
            assertFalse(layout.compact());
            assertEquals(size[0] / 2.0, (layout.table().left() + layout.table().right()) / 2.0, 1);
            assertTrue(layout.table().bottom() < HotbarLayout.chromeTop(size[1]));
            if (layout.split()) assertTrue(layout.actions().right() < layout.notes().left());
            else assertEquals(layout.table(), layout.notes());
        }
    }

    @Test
    void onlyWideTablesSplit() {
        assertFalse(VeiledScreenLayout.calculate(480, 270).split());
        assertTrue(VeiledScreenLayout.calculate(640, 360).split());
    }

    @Test
    void shortWindowsUseTheActionSelector() {
        var layout = VeiledScreenLayout.calculate(320, 110);
        assertTrue(layout.compact());
        assertEquals(20, layout.actions().height());
        assertTrue(layout.actions().bottom() <= 110);
    }

    @Test
    void actionsAreExcludedFromDiagramInteraction() {
        var layout = VeiledScreenLayout.calculate(480, 270);
        assertFalse(layout.isDiagramInteractionPoint(240, 120));
        assertTrue(layout.isDiagramInteractionPoint(40, 120));
        assertFalse(layout.isDiagramInteractionPoint(240, 260));
    }
}
