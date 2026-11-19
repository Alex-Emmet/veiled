package net.methanium.veiled.item;

import net.minecraft.world.item.ItemStack;

public final class ItemThrowState {
    private ItemThrowState() {}

    public static boolean sameStack(ItemStack expected, ItemStack current) {
        return !expected.isEmpty() && !current.isEmpty() && expected.getItem() == current.getItem()
            && expected.getCount() == current.getCount() && expected.getComponents().equals(current.getComponents());
    }
}
