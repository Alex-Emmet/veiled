package net.methanium.veiled.client.screen;

import net.minecraft.world.entity.HumanoidArm;

final class HotbarLayout {
    static final int WIDTH = 182;
    static final int HEIGHT = 22;
    static final int SLOT_COUNT = 9;
    static final int SLOT_SIZE = 20;
    static final int SLOT_X = 3;
    static final int SLOT_Y = 3;
    static final int OFFHAND_FRAME_WIDTH = 29;
    static final int OFFHAND_FRAME_HEIGHT = 24;
<<<<<<< HEAD
    static final int CONTEXT_CONTROL_HEIGHT = 20;
    static final int CONTEXT_CONTROL_GAP = 4;
    static final int DIAGRAM_BOTTOM_GAP = 4;
=======
    static final int ABILITY_SIZE = 18;
    static final int ABILITY_GAP = 2;
    static final int ABILITY_BAR_GAP = 4;
>>>>>>> 74996015f896eff36e5c3dc0d71f9f6f9a01ffac

    private static final int OFFHAND_FRAME_LEFT_X = -29;
    private static final int OFFHAND_FRAME_RIGHT_X = WIDTH;
    private static final int OFFHAND_SLOT_LEFT_X = -26;
    private static final int OFFHAND_SLOT_RIGHT_X = WIDTH + 10;

    private HotbarLayout() {}

    static int x(int screenWidth) {
        return screenWidth / 2 - WIDTH / 2;
    }

    static int y(int screenHeight) {
        return screenHeight - HEIGHT;
    }

    static int abilityY(int screenHeight) {
<<<<<<< HEAD
        return y(screenHeight) - 18 - 4;
    }

    static int contextY(int screenHeight) {
        return abilityY(screenHeight) - CONTEXT_CONTROL_GAP - CONTEXT_CONTROL_HEIGHT;
    }

    static int diagramBottom(int screenHeight) {
        return contextY(screenHeight) - DIAGRAM_BOTTOM_GAP;
=======
        return y(screenHeight) - ABILITY_SIZE - ABILITY_BAR_GAP;
    }

    static int abilityX(int screenWidth, int count, int index) {
        int total = count * ABILITY_SIZE + Math.max(0, count - 1) * ABILITY_GAP;
        return screenWidth / 2 - total / 2 + index * (ABILITY_SIZE + ABILITY_GAP);
>>>>>>> 74996015f896eff36e5c3dc0d71f9f6f9a01ffac
    }

    static int hotbarSlotX(int slot) {
        if (slot < 0 || slot >= SLOT_COUNT) {
            throw new IllegalArgumentException("Invalid hotbar slot: " + slot);
        }
        return SLOT_X + slot * SLOT_SIZE;
    }

    static int hotbarSlotY() {
        return SLOT_Y;
    }

    static boolean offhandOnLeft(HumanoidArm mainArm) {
        return mainArm == HumanoidArm.RIGHT;
    }

    static int offhandSlotX(HumanoidArm mainArm) {
        return offhandOnLeft(mainArm) ? OFFHAND_SLOT_LEFT_X : OFFHAND_SLOT_RIGHT_X;
    }

    static int offhandSlotY() {
        return SLOT_Y;
    }

    static int offhandFrameX(HumanoidArm mainArm) {
        return offhandOnLeft(mainArm) ? OFFHAND_FRAME_LEFT_X : OFFHAND_FRAME_RIGHT_X;
    }

    static int offhandFrameY() {
        return -1;
    }

    static boolean containsInventoryChrome(
        double mouseX,
        double mouseY,
        int hotbarX,
        int hotbarY,
        HumanoidArm mainArm
    ) {
        if (mouseX >= hotbarX - 1 && mouseX < hotbarX + WIDTH + 1
                && mouseY >= hotbarY - 1 && mouseY < hotbarY + HEIGHT + 1) {
            return true;
        }

        int offhandX = hotbarX + offhandFrameX(mainArm);
        int offhandY = hotbarY + offhandFrameY();
        return mouseX >= offhandX && mouseX < offhandX + OFFHAND_FRAME_WIDTH
            && mouseY >= offhandY && mouseY < offhandY + OFFHAND_FRAME_HEIGHT;
    }
}
