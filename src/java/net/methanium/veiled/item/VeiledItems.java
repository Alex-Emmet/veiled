package net.methanium.veiled.item;

import java.util.UUID;

import net.methanium.veiled.Veiled;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

public final class VeiledItems {
    private VeiledItems() {}

    public static Item MENU;
    public static Item HAND;
    public static Item READY;

    public static void initialize() {
        if (MENU != null) return;
        MENU = register("menu", VeiledActionItem.Action.MENU);
        HAND = register("hand", VeiledActionItem.Action.HAND);
        READY = register("ready", VeiledActionItem.Action.READY);
    }

    public static boolean isControlItem(ItemStack stack) {
        return stack.is(MENU) || stack.is(HAND) || stack.is(READY);
    }

    private static Item register(String id, VeiledActionItem.Action action) {
        var key = ResourceKey.create(Registries.ITEM, Veiled.id(id));
        return Registry.register(
            BuiltInRegistries.ITEM,
            key,
            new VeiledActionItem(action, new Item.Properties().setId(key).stacksTo(1))
        );
    }

    public enum HotbarAction {
        INFORMATION,
        TOGGLE_HAND,
        READY,
        ABILITY,
        CONTEXTUAL
    }

    public record HotbarBinding(
        int slot,
        HotbarAction action,
        UUID abilityInstance
    ) {}
}
