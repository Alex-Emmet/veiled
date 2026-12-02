package net.methanium.veiled.client.screen.inventory;

import net.methanium.veiled.server.item.inventory.*;

import net.methanium.veiled.client.screen.SlotPositionAccess;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.Slot;
import net.methanium.veiled.server.item.inventory.InventoryChromeSlots;
import java.util.OptionalInt;

final class HotbarMenuLayout {
    private final AbstractContainerMenu menu;
    private final List<Snapshot> originalSlots;

    HotbarMenuLayout(AbstractContainerMenu menu) {
        this.menu = menu;
        this.originalSlots = new ArrayList<>(menu.slots.size());
        for (Slot slot : menu.slots) {
            originalSlots.add(new Snapshot(slot, slot.x, slot.y));
        }
    }

    void apply(HumanoidArm mainArm) {
        for (int menuIndex = 0; menuIndex < originalSlots.size(); menuIndex++) {
            Slot original = originalSlots.get(menuIndex).slot();
            menu.slots.set(menuIndex, original);

            OptionalInt hotbar = hotbarIndex(menu, menuIndex);
            OptionalInt armor = armorIndex(menu, menuIndex, original);
            if (hotbar.isPresent()) {
                move(original, HotbarLayout.hotbarSlotX(hotbar.getAsInt()), HotbarLayout.hotbarSlotY());
            } else if (offhandSlot(menu, menuIndex)) {
                move(original, HotbarLayout.offhandSlotX(mainArm), HotbarLayout.offhandSlotY());
            } else if (armor.isPresent()) {
                move(original, HotbarLayout.armorSlotX(mainArm, armor.getAsInt()), HotbarLayout.armorSlotY());
            } else if (menu instanceof InventoryChromeSlots slots && slots.retainPosition(menuIndex)) {
                menu.slots.set(menuIndex, original);
            } else {
                menu.slots.set(menuIndex, new VeiledInactiveSlot(original));
            }
        }
    }

    static OptionalInt hotbarIndex(AbstractContainerMenu menu, int index) {
        if (menu instanceof InventoryChromeSlots slots) return slots.hotbarIndex(index);
        return menu instanceof InventoryMenu && index >= InventoryMenu.USE_ROW_SLOT_START
                && index < InventoryMenu.USE_ROW_SLOT_END
            ? OptionalInt.of(index - InventoryMenu.USE_ROW_SLOT_START) : OptionalInt.empty();
    }

    private static boolean offhandSlot(AbstractContainerMenu menu, int index) {
        return menu instanceof InventoryChromeSlots slots ? slots.offhandSlot(index)
            : menu instanceof InventoryMenu && index == InventoryMenu.SHIELD_SLOT;
    }

    private static OptionalInt armorIndex(AbstractContainerMenu menu, int index, Slot slot) {
        if (menu instanceof InventoryChromeSlots slots) return slots.armorIndex(index);
        int containerSlot = slot.getContainerSlot();
        return menu instanceof InventoryMenu && slot.container instanceof net.minecraft.world.entity.player.Inventory
                && containerSlot >= 36 && containerSlot < 40
            ? OptionalInt.of(containerSlot - 36) : OptionalInt.empty();
    }

    void restore() {
        for (int menuIndex = 0; menuIndex < originalSlots.size(); menuIndex++) {
            Snapshot snapshot = originalSlots.get(menuIndex);
            menu.slots.set(menuIndex, snapshot.slot());
            move(snapshot.slot(), snapshot.x(), snapshot.y());
        }
    }

    private static void move(Slot slot, int x, int y) {
        ((SlotPositionAccess) (Object) slot).veiled$setPosition(x, y);
    }

    private record Snapshot(Slot slot, int x, int y) {}
}
