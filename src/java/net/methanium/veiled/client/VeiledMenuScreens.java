package net.methanium.veiled.client;

import net.methanium.veiled.item.VeiledMenuTypes;
import net.methanium.veiled.mixin.client.MenuScreensAccessor;
import net.methanium.veiled.client.screen.VeiledScreen;
import net.methanium.veiled.client.screen.BookAndLetterScreen;
import net.methanium.veiled.server.item.VeiledInventoryMenu;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.MenuType;

public final class VeiledMenuScreens {
    private VeiledMenuScreens() {}

    public static void register() {
        MenuScreensAccessor.<VeiledInventoryMenu, VeiledScreen>veiled$register(
            VeiledMenuTypes.INVENTORY,
            new MenuScreens.ScreenConstructor<>() {
                @Override
                public VeiledScreen create(VeiledInventoryMenu menu, Inventory inventory, Component title) {
                    return new VeiledScreen(menu, inventory.player, title);
                }

                @Override
                public void fromPacket(Component title, MenuType<VeiledInventoryMenu> type, Minecraft client, int containerId) {
                    if (ClientVeiledInventory.takeBookRequest()) {
                        client.player.containerMenu = type.create(containerId, client.player.getInventory());
                        client.gui.setScreen(new BookAndLetterScreen(client.player));
                    } else {
                        MenuScreens.ScreenConstructor.super.fromPacket(title, type, client, containerId);
                    }
                }
            });
    }
}
