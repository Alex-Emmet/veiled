package net.methanium.veiled.client.screen;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class VeiledActionLayoutTest {
    @Test
    void contextControlsDoNotOverlap() {
        UiRect rail = new UiRect(8, 52, 88, 210);
        UiRect first = VeiledActionLayout.contextSlot(rail, 4, 0);
        UiRect second = VeiledActionLayout.contextSlot(rail, 4, 1);
        assertTrue(first.bottom() <= second.top());
    }

    @Test
    void actionSlotsStayInsideRail() {
        UiRect rail = new UiRect(8, 52, 88, 210);
        for (int index = 0; index < 7; index++) {
            UiRect slot = VeiledActionLayout.actionSlot(rail, 3, index);
            assertTrue(slot.left() >= rail.left());
            assertTrue(slot.right() <= rail.right());
        }
    }

    @Test
    void everyPageSlotAndContextControlFitsVertically() {
        for (int height : new int[] { 110, 158, 220, 400 }) {
            UiRect rail = new UiRect(8, 52, 88, 52 + height);
            for (int count = 0; count <= 4; count++) {
                var grid = VeiledActionLayout.calculateGrid(rail, count);
                for (int i = 0; i < grid.pageSize(); i++) {
                    var slot = VeiledActionLayout.actionSlot(grid.bounds(), grid.columns(), i);
                    assertTrue(slot.top() >= grid.bounds().top());
                    assertTrue(slot.bottom() <= grid.bounds().bottom());
                    assertTrue(slot.left() >= rail.left());
                    assertTrue(slot.right() <= rail.right());
                }
                for (int i = 0; i < count; i++) {
                    var slot = VeiledActionLayout.contextSlot(rail, count, i);
                    assertTrue(slot.top() >= rail.top());
                    assertTrue(slot.bottom() <= rail.bottom());
                    if (grid.pageSize() > 0) assertTrue(grid.bounds().bottom() + 20 <= slot.top());
                }
            }
        }
    }

    @Test
    void shortRailsRequestCompactPresentationInsteadOfClipping() {
        UiRect rail = new UiRect(8, 52, 88, 100);
        org.junit.jupiter.api.Assertions.assertFalse(VeiledActionLayout.contextFits(rail, 4));
        org.junit.jupiter.api.Assertions.assertEquals(0, VeiledActionLayout.calculateGrid(rail, 4).pageSize());
        org.junit.jupiter.api.Assertions.assertTrue(VeiledActionLayout.contextFits(rail, 1));
    }
}
