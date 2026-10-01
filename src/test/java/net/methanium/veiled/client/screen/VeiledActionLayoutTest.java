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
            UiRect slot = VeiledActionLayout.actionSlot(rail, 7, index);
            assertTrue(slot.left() >= rail.left());
            assertTrue(slot.right() <= rail.right());
        }
    }
}
