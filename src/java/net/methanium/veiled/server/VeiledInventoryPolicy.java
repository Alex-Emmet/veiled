package net.methanium.veiled.server;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

public final class VeiledInventoryPolicy {
    public static final int HOTBAR_START = 0;
    public static final int HOTBAR_END = 9;

    private VeiledInventoryPolicy() {}

    public static boolean removedSlot(int slot) {
        return !allowedSlot(slot);
    }

    public static boolean allowedSlot(int slot) {
        return isHotbarSlot(slot) || slot == Inventory.SLOT_OFFHAND;
    }

    public static boolean isHotbarSlot(int slot) {
        return slot >= HOTBAR_START && slot < HOTBAR_END;
    }

    public static void clearHotbar(ServerPlayer player) {
        Inventory inventory = player.getInventory();
        for (int slot = HOTBAR_START; slot < HOTBAR_END; slot++) {
            inventory.setItem(slot, ItemStack.EMPTY);
        }
        inventory.setChanged();
    }

    public static void clear(ServerPlayer player) {
        player.getInventory().clearContent();
    }

    public static boolean enforceRestrictedStorage(ServerPlayer player) {
        Inventory inventory = player.getInventory();
        boolean changed = false;
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            if (allowedSlot(slot)) continue;
            if (!inventory.getItem(slot).isEmpty()) {
                inventory.setItem(slot, ItemStack.EMPTY);
                changed = true;
            }
        }
        if (changed) inventory.setChanged();
        return changed;
    }

    public static boolean isEmpty(ServerPlayer player) {
        return player.getInventory().isEmpty();
    }
}
