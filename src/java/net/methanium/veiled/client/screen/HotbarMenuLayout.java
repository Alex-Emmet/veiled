package net.methanium.veiled.client.screen;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.Slot;

final class HotbarMenuLayout {
    private final InventoryMenu menu;
    private final List<Snapshot> originalSlots;

    HotbarMenuLayout(InventoryMenu menu) {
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

            if (menuIndex >= InventoryMenu.USE_ROW_SLOT_START
                    && menuIndex < InventoryMenu.USE_ROW_SLOT_END) {
                int hotbarIndex = menuIndex - InventoryMenu.USE_ROW_SLOT_START;
                move(original, HotbarLayout.hotbarSlotX(hotbarIndex), HotbarLayout.hotbarSlotY());
            } else if (menuIndex == InventoryMenu.SHIELD_SLOT) {
                move(original, HotbarLayout.offhandSlotX(mainArm), HotbarLayout.offhandSlotY());
            } else {
                menu.slots.set(menuIndex, new VeiledInactiveSlot(original));
            }
        }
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
