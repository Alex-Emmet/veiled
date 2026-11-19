package net.methanium.veiled.server.item.inventory;

import net.methanium.veiled.server.item.*;

import net.methanium.veiled.item.VeiledItems;
import net.methanium.veiled.server.observer.ObserverToolkitService.Binding;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

public final class ObserverReferenceMutationPolicy {
    private ObserverReferenceMutationPolicy() {}

    public static boolean reference(ItemStack stack, Binding binding) {
        return !stack.isEmpty() && (stack.is(VeiledItems.GRIMOIRE)
            || "veiled:grimoire".equals(stack.get(VeiledItems.ITEM_DEFINITION))
            || binding.itemId().toString().equals(stack.get(VeiledItems.ITEM_INSTANCE)));
    }

    public static boolean containerClick(ServerPlayer player, Binding binding, ServerboundContainerClickPacket packet) {
        var menu = player.containerMenu;
        if (packet.containerId() != menu.containerId) return false;
        if (reference(menu.getCarried(), binding)) return true;
        int index = packet.slotNum();
        Slot slot = index >= 0 && index < menu.slots.size() ? menu.getSlot(index) : null;
        if (slot != null && (reserved(player, binding, slot) || reference(slot.getItem(), binding))) return true;
        var input = packet.containerInput();
        if (input == ContainerInput.SWAP) {
            int target = packet.buttonNum() == 40 ? Inventory.SLOT_OFFHAND : packet.buttonNum();
            if (target >= 0 && target < player.getInventory().getContainerSize()
                    && (target == binding.slot() || reference(player.getInventory().getItem(target), binding))) return true;
        }
        if (input == ContainerInput.QUICK_MOVE || input == ContainerInput.PICKUP_ALL || input == ContainerInput.QUICK_CRAFT) {
            ItemStack moving = input == ContainerInput.QUICK_MOVE && slot != null ? slot.getItem() : menu.getCarried();
            for (Slot candidate : menu.slots) {
                if (reference(candidate.getItem(), binding) && input == ContainerInput.PICKUP_ALL
                        && !moving.isEmpty() && ItemStack.isSameItemSameComponents(moving, candidate.getItem())) return true;
                if (reserved(player, binding, candidate) && !moving.isEmpty() && candidate.mayPlace(moving)
                        && (candidate.getItem().isEmpty()
                            || ItemStack.isSameItemSameComponents(moving, candidate.getItem())
                                && candidate.getItem().getCount() < candidate.getMaxStackSize(moving))) return true;
            }
        }
        return false;
    }

    public static boolean reserved(ServerPlayer player, Binding binding, Slot slot) {
        return slot.container == player.getInventory() && slot.getContainerSlot() == binding.slot();
    }
}
