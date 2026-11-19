package net.methanium.veiled.client.screen.inventory;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.screen.inventory.HotbarLayout;

import net.minecraft.world.entity.HumanoidArm;

public record ItemPopupLayout(int x, int y, int width, int arrowX, int arrowY, int cellCount) {
    public static ItemPopupLayout forHotbarSlot(int screenWidth, int screenHeight, int slot, int visibleCells) {
        if (slot < 0 || slot >= HotbarLayout.SLOT_COUNT) throw new IllegalArgumentException("Invalid hotbar slot");
        int anchorX = HotbarLayout.x(screenWidth) + HotbarLayout.hotbarSlotX(slot) + 8;
        int anchorY = HotbarLayout.y(screenHeight) + HotbarLayout.hotbarSlotY();
        return anchored(screenWidth, anchorX, anchorY, visibleCells);
    }

    public static ItemPopupLayout forOffhand(int screenWidth, int screenHeight, HumanoidArm mainArm,
            int visibleCells) {
        int anchorX = HotbarLayout.x(screenWidth) + HotbarLayout.offhandSlotX(mainArm) + 8;
        int anchorY = HotbarLayout.y(screenHeight) + HotbarLayout.offhandSlotY();
        return anchored(screenWidth, anchorX, anchorY, visibleCells);
    }

    public int cellX(int index) {
        if (index < 0 || index >= cellCount) throw new IllegalArgumentException("Invalid popup cell");
        return x + 1 + index * 20;
    }

    public int cellY() { return y; }

    private static ItemPopupLayout anchored(int screenWidth, int anchorX, int anchorY, int cells) {
        if (cells < 1) throw new IllegalArgumentException("A popup must contain at least one cell");
        int width = 2 + 20 * cells;
        int popupX = Math.clamp(anchorX - width / 2, 0, Math.max(0, screenWidth - width));
        int popupY = anchorY - 26;
        return new ItemPopupLayout(popupX, popupY, width, anchorX - 4, popupY + 20, cells);
    }
}
