package net.methanium.veiled.client.screen.inventory;

import net.methanium.veiled.client.screen.*;


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.world.entity.HumanoidArm;
import org.junit.jupiter.api.Test;

class ItemPopupLayoutTest {
    @Test
    void hotbarPopupStaysClampedAndArrowTracksEverySourceSlot() {
        for (int slot = 0; slot < 9; slot++) {
            ItemPopupLayout layout = ItemPopupLayout.forHotbarSlot(320, 240, slot, 3);
            int sourceX = HotbarLayout.x(320) + HotbarLayout.hotbarSlotX(slot) + 8;
            int sourceY = HotbarLayout.y(240) + HotbarLayout.hotbarSlotY();
            assertEquals(62, layout.width());
            assertEquals(sourceX - 4, layout.arrowX());
            assertEquals(sourceY - 6, layout.arrowY());
            assertTrue(layout.x() >= 0 && layout.x() + layout.width() <= 320);
        }
    }

    @Test
    void offhandPopupKeepsItsSourceAnchorWhenTheFrameMovesSides() {
        var left = ItemPopupLayout.forOffhand(320, 240, HumanoidArm.RIGHT, 1);
        var right = ItemPopupLayout.forOffhand(320, 240, HumanoidArm.LEFT, 1);

        assertEquals(22, left.width());
        assertEquals(HotbarLayout.x(320) + HotbarLayout.offhandSlotX(HumanoidArm.RIGHT) + 4, left.arrowX());
        assertEquals(HotbarLayout.x(320) + HotbarLayout.offhandSlotX(HumanoidArm.LEFT) + 4, right.arrowX());
    }
}
