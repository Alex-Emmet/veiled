package net.methanium.veiled.item;

import net.fabricmc.fabric.api.menu.v1.ExtendedMenuType;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.server.item.VeiledInventoryMenu;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.Registry;
import net.minecraft.core.UUIDUtil;

public final class VeiledMenuTypes {
    public static final ExtendedMenuType<VeiledInventoryMenu, java.util.UUID> INVENTORY =
        Registry.register(BuiltInRegistries.MENU, Veiled.id("inventory"),
            new ExtendedMenuType<>(VeiledInventoryMenu::new, UUIDUtil.STREAM_CODEC));

    private VeiledMenuTypes() {}

    public static void initialize() {}
}
