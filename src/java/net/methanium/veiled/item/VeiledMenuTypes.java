package net.methanium.veiled.item;

import net.fabricmc.fabric.api.menu.v1.ExtendedMenuType;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.server.item.VeiledInventoryMenu;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.Registry;
import net.minecraft.network.codec.ByteBufCodecs;

public final class VeiledMenuTypes {
    public static final ExtendedMenuType<VeiledInventoryMenu, Boolean> INVENTORY =
        Registry.register(BuiltInRegistries.MENU, Veiled.id("inventory"),
            new ExtendedMenuType<>((containerId, inventory, ignored) ->
                new VeiledInventoryMenu(containerId, inventory), ByteBufCodecs.BOOL));

    private VeiledMenuTypes() {}

    public static void initialize() {}
}
