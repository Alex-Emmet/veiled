package net.methanium.veiled.client;

import net.methanium.veiled.item.VeiledMenuTypes;
import net.methanium.veiled.mixin.client.MenuScreensAccessor;
import net.methanium.veiled.client.screen.VeiledScreen;
import net.minecraft.client.gui.screens.MenuScreens;

public final class VeiledMenuScreens {
    private VeiledMenuScreens() {}

    public static void register() {
        MenuScreensAccessor.<net.methanium.veiled.server.item.VeiledInventoryMenu, VeiledScreen>veiled$register(
            VeiledMenuTypes.INVENTORY,
            (menu, inventory, title) -> new VeiledScreen(menu, inventory.player, title));
    }
}
