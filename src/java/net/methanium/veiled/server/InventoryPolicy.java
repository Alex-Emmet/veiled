package net.methanium.veiled.server;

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
        if (isEmpty(player)) return false;
        clear(player);
        return true;
    }
}
