package net.methanium.veiled.client.screen;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.Slot;
import net.methanium.veiled.server.item.VeiledInventoryMenu;

final class HotbarMenuLayout {
    private final AbstractContainerMenu menu;
    private final List<Snapshot> originalSlots;
    private final int hotbarStart;
    private final int offhandIndex;

    HotbarMenuLayout(AbstractContainerMenu menu) {
        this.menu = menu;
        hotbarStart = menu instanceof VeiledInventoryMenu ? VeiledInventoryMenu.HOTBAR_START
            : InventoryMenu.USE_ROW_SLOT_START;
        offhandIndex = menu instanceof VeiledInventoryMenu ? VeiledInventoryMenu.OFFHAND_INDEX
            : InventoryMenu.SHIELD_SLOT;
        this.originalSlots = new ArrayList<>(menu.slots.size());
        for (Slot slot : menu.slots) {
            originalSlots.add(new Snapshot(slot, slot.x, slot.y));
        }
    }

    void apply(HumanoidArm mainArm) {
        for (int menuIndex = 0; menuIndex < originalSlots.size(); menuIndex++) {
            Slot original = originalSlots.get(menuIndex).slot();
            menu.slots.set(menuIndex, original);

            if (menuIndex >= hotbarStart && menuIndex < hotbarStart + 9) {
                int hotbarIndex = menuIndex - hotbarStart;
                move(original, HotbarLayout.hotbarSlotX(hotbarIndex), HotbarLayout.hotbarSlotY());
            } else if (menuIndex == offhandIndex) {
                move(original, HotbarLayout.offhandSlotX(mainArm), HotbarLayout.offhandSlotY());
            } else if (original.container instanceof net.minecraft.world.entity.player.Inventory
                    && original.getContainerSlot() >= 36 && original.getContainerSlot() < 40) {
                int equipmentIndex = original.getContainerSlot() - 36;
                move(original, HotbarLayout.armorSlotX(mainArm, equipmentIndex), HotbarLayout.armorSlotY());
            } else if (menu instanceof VeiledInventoryMenu veiledMenu && veiledMenu.isPopupSlot(menuIndex)) {
                menu.slots.set(menuIndex, original);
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
