package net.methanium.veiled.client.screen.inventory;

import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;

public final class HotbarScreenTestAccess {
    private HotbarScreenTestAccess() {}

    public static int x(int width) { return HotbarLayout.x(width); }
    public static int y(int height) { return HotbarLayout.y(height); }
    public static int hotbarSlotX(int slot) { return HotbarLayout.hotbarSlotX(slot); }
    public static int hotbarSlotY() { return HotbarLayout.hotbarSlotY(); }
    public static int offhandSlotX(net.minecraft.world.entity.HumanoidArm arm) { return HotbarLayout.offhandSlotX(arm); }
    public static int offhandSlotY() { return HotbarLayout.offhandSlotY(); }

    public static void clickSlot(HotbarInventoryScreen<?> screen, Slot slot, int index, int button, ContainerInput input) {
        screen.slotClicked(slot, index, button, input);
    }
}
