package net.methanium.veiled.server;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

public final class VeiledInventoryPolicy {
    public static final int HOTBAR_START = 0;
    public static final int HOTBAR_END = 9;
    public static final int REMOVED_START = 9;
    public static final int REMOVED_END = 36;

    private VeiledInventoryPolicy() {}

    public static boolean removedSlot(int slot) {
        return slot >= REMOVED_START && slot < REMOVED_END;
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

    public static void clearUpperInventory(ServerPlayer player) {
        clearUpperInventory(player.getInventory());
    }

    public static void clearUpperInventory(Inventory inventory) {
        var items = inventory.getNonEquipmentItems();
        for (int slot = REMOVED_START; slot < REMOVED_END; slot++) items.set(slot, ItemStack.EMPTY);
        inventory.setChanged();
    }

    public static boolean enforceUpperInventory(ServerPlayer player) {
        Inventory inventory = player.getInventory();
        var items = inventory.getNonEquipmentItems();
        boolean changed = false;
        for (int slot = REMOVED_START; slot < REMOVED_END; slot++) {
            if (!items.get(slot).isEmpty()) {
                items.set(slot, ItemStack.EMPTY);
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
