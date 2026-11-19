package net.methanium.veiled.server.runtime;

import net.methanium.veiled.server.*;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

public final class InventoryPolicy {
    private InventoryPolicy() {}

    public static boolean isEmpty(ServerPlayer player) {
        var inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            if (!inventory.getItem(slot).isEmpty()) return false;
        }
        return true;
    }

    public static void clear(ServerPlayer player) {
        player.closeContainer();
        var inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            inventory.setItem(slot, ItemStack.EMPTY);
        }
        inventory.setSelectedSlot(0);
        inventory.setChanged();
    }

    public static boolean enforce(ServerPlayer player) {
        boolean changed = false;
        if (player.containerMenu != player.inventoryMenu) {
            player.closeContainer();
            changed = true;
        }

        // Closing a menu can return items to the player's inventory.
        var inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            if (inventory.getItem(slot).isEmpty()) continue;
            inventory.setItem(slot, ItemStack.EMPTY);
            changed = true;
        }
        for (var slot : player.inventoryMenu.slots) {
            if (slot.getItem().isEmpty()) continue;
            slot.container.setItem(slot.getContainerSlot(), ItemStack.EMPTY);
            changed = true;
        }
        if (!player.inventoryMenu.getCarried().isEmpty()) {
            player.inventoryMenu.setCarried(ItemStack.EMPTY);
            changed = true;
        }
        if (inventory.getSelectedSlot() != 0) {
            inventory.setSelectedSlot(0);
            changed = true;
        }
        if (changed) {
            inventory.setChanged();
            player.inventoryMenu.broadcastChanges();
        }
        return changed;
    }
}
