package net.methanium.veiled.client.screen.inventory;

import net.minecraft.world.entity.HumanoidArm;

final class HotbarLayout {
    static final int WIDTH = 182;
    static final int HEIGHT = 22;
    public static final int SLOT_COUNT = 9;
    static final int SLOT_SIZE = 20;
    static final int SLOT_X = 3;
    static final int SLOT_Y = 3;
    static final int OFFHAND_FRAME_WIDTH = 29;
    static final int OFFHAND_FRAME_HEIGHT = 24;
    static final int ARMOR_FRAME_WIDTH = 82;
    static final int ARMOR_FRAME_HEIGHT = 22;
    static final int ARMOR_SLOT_COUNT = 4;
    // Visible space between the hotbar and each side inventory.
    static final int SIDE_GAP = 8;

    private static final int OFFHAND_FRAME_LEFT_X = -30;
    private static final int OFFHAND_FRAME_RIGHT_X = WIDTH;
    private static final int OFFHAND_SLOT_LEFT_X = -27;
    private static final int OFFHAND_SLOT_RIGHT_X = WIDTH + 10;

    private HotbarLayout() {}

    public static int x(int screenWidth) {
        return screenWidth / 2 - WIDTH / 2;
    }

    public static int y(int screenHeight) {
        return screenHeight - HEIGHT;
    }

    public static int chromeTop(int screenHeight) {
        return y(screenHeight) - 1;
    }

    public static int hotbarSlotX(int slot) {
        if (slot < 0 || slot >= SLOT_COUNT) {
            throw new IllegalArgumentException("Invalid hotbar slot: " + slot);
        }
        return SLOT_X + slot * SLOT_SIZE;
    }

    public static int hotbarSlotY() {
        return SLOT_Y;
    }

    static boolean offhandOnLeft(HumanoidArm mainArm) {
        return mainArm == HumanoidArm.RIGHT;
    }

    public static int offhandSlotX(HumanoidArm mainArm) {
        return offhandOnLeft(mainArm) ? OFFHAND_SLOT_LEFT_X : OFFHAND_SLOT_RIGHT_X;
    }

    public static int offhandSlotY() {
        return SLOT_Y;
    }

    static int offhandFrameX(HumanoidArm mainArm) {
        return offhandOnLeft(mainArm) ? OFFHAND_FRAME_LEFT_X : OFFHAND_FRAME_RIGHT_X;
    }

    static int offhandFrameY() {
        return -1;
    }

    static int armorFrameX(HumanoidArm mainArm) {
        return offhandOnLeft(mainArm) ? WIDTH + SIDE_GAP : -ARMOR_FRAME_WIDTH - SIDE_GAP;
    }

    static int armorFrameY() {
        return 0;
    }

    static int armorSlotX(HumanoidArm mainArm, int equipmentIndex) {
        if (equipmentIndex < 0 || equipmentIndex >= ARMOR_SLOT_COUNT) {
            throw new IllegalArgumentException("Invalid armor equipment index: " + equipmentIndex);
        }
        // Boots are always nearest the hotbar.
        int visualIndex = offhandOnLeft(mainArm) ? equipmentIndex : ARMOR_SLOT_COUNT - 1 - equipmentIndex;
        return armorFrameX(mainArm) + SLOT_X + visualIndex * SLOT_SIZE;
    }

    static int armorSlotY() {
        return SLOT_Y;
    }

    public static int chromeLeft(HumanoidArm mainArm) {
        return offhandOnLeft(mainArm) ? offhandFrameX(mainArm) : armorFrameX(mainArm);
    }

    public static int chromeRight(HumanoidArm mainArm) {
        return offhandOnLeft(mainArm) ? armorFrameX(mainArm) + ARMOR_FRAME_WIDTH
            : offhandFrameX(mainArm) + OFFHAND_FRAME_WIDTH;
    }

    static boolean containsInventoryChrome(
        double mouseX,
        double mouseY,
        int hotbarX,
        int hotbarY,
        HumanoidArm mainArm
    ) {
        if (inside(mouseX, mouseY, hotbarX - 1, hotbarY - 1, WIDTH + 2, HEIGHT + 2)) {
            return true;
        }

        if (inside(mouseX, mouseY, hotbarX + offhandFrameX(mainArm), hotbarY + offhandFrameY(),
                OFFHAND_FRAME_WIDTH, OFFHAND_FRAME_HEIGHT)) {
            return true;
        }
        return inside(mouseX, mouseY, hotbarX + armorFrameX(mainArm), hotbarY + armorFrameY(),
            ARMOR_FRAME_WIDTH, ARMOR_FRAME_HEIGHT);
    }

    private static boolean inside(double mouseX, double mouseY, int x, int y, int width, int height) {
        return mouseX >= x && mouseX < x + width && mouseY >= y && mouseY < y + height;
    }
}
