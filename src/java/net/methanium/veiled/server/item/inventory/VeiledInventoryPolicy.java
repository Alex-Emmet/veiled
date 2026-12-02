package net.methanium.veiled.server.item.inventory;

import net.methanium.veiled.server.item.*;

import net.methanium.veiled.server.*;

import net.methanium.veiled.item.VeiledItems;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ArmorSlot;
import net.minecraft.world.item.ItemStack;

public final class VeiledInventoryPolicy {
    public static final int HOTBAR_START = 0;
    public static final int HOTBAR_END = 9;

    private VeiledInventoryPolicy() {}

    public static boolean removedSlot(int slot) {
        return !visibleSlot(slot);
    }

    public static boolean allowedSlot(int slot) {
        return isHotbarSlot(slot) || slot == Inventory.SLOT_OFFHAND;
    }

    public static boolean isArmorSlot(int slot) {
        return slot >= 36 && slot < 40;
    }

    public static boolean visibleSlot(int slot) {
        return allowedSlot(slot) || isArmorSlot(slot);
    }

    private static EquipmentSlot equipmentFor(int slot) {
        return switch (slot) {
            case 36 -> EquipmentSlot.FEET;
            case 37 -> EquipmentSlot.LEGS;
            case 38 -> EquipmentSlot.CHEST;
            case 39 -> EquipmentSlot.HEAD;
            default -> throw new IllegalArgumentException("Not an armor slot: " + slot);
        };
    }

    public static boolean compatibleArmor(ServerPlayer player, int inventorySlot, ItemStack stack) {
        if (!isArmorSlot(inventorySlot) || stack.isEmpty() || stack.getCount() != 1) return false;
        // Current match item kinds are not equipment, even if a stack claims to be equippable.
        if (VeiledItems.kind(stack.getItem()) != null || stack.has(VeiledItems.ITEM_INSTANCE)) return false;
        var validator = new ArmorSlot(player.getInventory(), player, equipmentFor(inventorySlot),
            inventorySlot, 0, 0, null);
        return validator.mayPlace(stack);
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
            ItemStack stack = inventory.getItem(slot);
            if (stack.isEmpty()) continue;
            if (allowedSlot(slot)) continue;
            if (isArmorSlot(slot) && compatibleArmor(player, slot, stack)) continue;
            inventory.setItem(slot, ItemStack.EMPTY);
            changed = true;
        }
        if (changed) inventory.setChanged();
        return changed;
    }

    public static boolean isEmpty(ServerPlayer player) {
        return player.getInventory().isEmpty();
    }
}
