package net.methanium.veiled.client;

import net.methanium.veiled.item.VeiledMenuTypes;
import net.methanium.veiled.mixin.client.MenuScreensAccessor;
import net.methanium.veiled.client.screen.VeiledScreen;
import net.methanium.veiled.server.item.VeiledInventoryMenu;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

public final class VeiledMenuScreens {
    private VeiledMenuScreens() {}

    public static void register() {
        MenuScreensAccessor.<VeiledInventoryMenu, AbstractContainerScreen<VeiledInventoryMenu>>veiled$register(
            VeiledMenuTypes.INVENTORY,
            new MenuScreens.ScreenConstructor<>() {
                @Override
                public VeiledScreen create(VeiledInventoryMenu menu, Inventory inventory, Component title) {
                    return new VeiledScreen(menu, inventory.player, title);
                }
            });
    }
}
