package net.methanium.veiled.client.screen.inventory;

import net.methanium.veiled.client.screen.*;


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class VeiledScreenLayoutTest {
    @Test
    void tableAreasDependOnlyOnTheWindowAndSeatCount() {
        for (int[] size : new int[][] {{320, 240}, {426, 240}, {480, 270}, {640, 360}, {854, 480}, {1280, 720}}) for (int seats : new int[] {5, 12, 16}) {
            var layout = VeiledScreenLayout.calculate(size[0], size[1], seats);
            assertFalse(layout.compact());
            assertEquals(size[0] / 2.0, (layout.table().left() + layout.table().right()) / 2.0, 1);
            assertTrue(layout.table().bottom() < HotbarLayout.chromeTop(size[1]));
        }
    }

    @Test
    void cardRowsStayInsideTheRim() {
        assertNull(VeiledScreenLayout.calculate(426, 240, 10).rows());
        for (int[] size : new int[][] {{480, 270}, {512, 288}, {640, 360}, {854, 480}, {1280, 720}}) for (int seats : new int[] {5, 12, 16, 20}) {
            var rows = VeiledScreenLayout.calculate(size[0], size[1], seats).rows();
            var cards = rows.row(rows.cards(), rows.cardHeight());
            assertTrue(rows.cardLeft(0) >= cards.left());
            assertTrue(rows.cardLeft(2) + rows.cardWidth() <= cards.right());
            assertTrue(rows.row(rows.foot(), TableRows.FOOT_HEIGHT).width() >= 150);
            assertTrue(rows.cards() + rows.cardHeight() < rows.foot());
        }
    }

    @Test
    void shortWindowsUseTheActionSelector() {
        var layout = VeiledScreenLayout.calculate(320, 110, 10);
        assertTrue(layout.compact());
        assertEquals(20, layout.actions().height());
        assertTrue(layout.actions().bottom() <= 110);
    }

    @Test
    void actionsAreExcludedFromDiagramInteraction() {
        var layout = VeiledScreenLayout.calculate(480, 270, 10);
        assertFalse(layout.isDiagramInteractionPoint(240, 120));
        assertTrue(layout.isDiagramInteractionPoint(40, 120));
        assertFalse(layout.isDiagramInteractionPoint(240, 260));
    }
}
