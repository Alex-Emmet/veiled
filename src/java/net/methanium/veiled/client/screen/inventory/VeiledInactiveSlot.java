package net.methanium.veiled.client.screen.inventory;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

final class VeiledInactiveSlot extends Slot {
    private static final int HIDDEN_COORDINATE = -10_000;

    VeiledInactiveSlot(Slot original) {
        super(original.container, original.getContainerSlot(), HIDDEN_COORDINATE, HIDDEN_COORDINATE);
        this.index = original.index;
    }

    @Override
    public boolean isActive() {
        return false;
    }

    @Override
    public boolean mayPlace(ItemStack stack) {
        return false;
    }

    @Override
    public boolean mayPickup(Player player) {
        return false;
    }
}
