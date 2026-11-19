package net.methanium.veiled.server.item.inventory;

import net.methanium.veiled.server.item.*;

import java.util.OptionalInt;

public interface InventoryChromeSlots {
    OptionalInt hotbarIndex(int menuSlot);
    boolean offhandSlot(int menuSlot);
    OptionalInt armorIndex(int menuSlot);
    boolean retainPosition(int menuSlot);
}
