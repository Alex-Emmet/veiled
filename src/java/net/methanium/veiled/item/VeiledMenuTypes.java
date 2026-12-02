package net.methanium.veiled.item;

import net.methanium.veiled.server.item.inventory.*;

import net.fabricmc.fabric.api.menu.v1.ExtendedMenuType;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.server.item.inventory.VeiledInventoryMenu;
import net.methanium.veiled.server.item.inventory.ObserverInventoryMenu;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.Registry;
import net.minecraft.core.UUIDUtil;

public final class VeiledMenuTypes {
    public static final ExtendedMenuType<VeiledInventoryMenu, java.util.UUID> INVENTORY =
        Registry.register(BuiltInRegistries.MENU, Veiled.id("inventory"),
            new ExtendedMenuType<>(VeiledInventoryMenu::new, UUIDUtil.STREAM_CODEC));
    public static final ExtendedMenuType<ObserverInventoryMenu, ObserverInventoryMenu.OpeningData> OBSERVER_INVENTORY =
        Registry.register(BuiltInRegistries.MENU, Veiled.id("observer_inventory"),
            new ExtendedMenuType<>(ObserverInventoryMenu::new, ObserverInventoryMenu.OpeningData.CODEC));

    private VeiledMenuTypes() {}

    public static void initialize() {}
}
