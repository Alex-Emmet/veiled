package net.methanium.veiled.server;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

public final class VeiledInventoryPolicy {
    public static final int HOTBAR_START = 0;
    public static final int HOTBAR_END = 9;
    public static final int DISABLED_STORAGE_START = 9;
    public static final int DISABLED_STORAGE_END = 36;

    private VeiledInventoryPolicy() {}

    public static boolean removedSlot(int slot) {
        return slot >= DISABLED_STORAGE_START && slot < DISABLED_STORAGE_END;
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
        for (int slot = DISABLED_STORAGE_START; slot < DISABLED_STORAGE_END; slot++) {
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
