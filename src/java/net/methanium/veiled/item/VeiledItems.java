package net.methanium.veiled.item;

import net.methanium.veiled.game.items.item.model.*;

import java.util.EnumMap;
import java.util.Map;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.Item;
import net.minecraft.core.component.DataComponentType;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.game.items.item.model.ItemKind;

public final class VeiledItems {
    private VeiledItems() {}

    public static final DataComponentType<String> ITEM_INSTANCE = Registry.register(
        BuiltInRegistries.DATA_COMPONENT_TYPE,
        Veiled.id("item_instance"),
        DataComponentType.<String>builder()
            .persistent(com.mojang.serialization.Codec.STRING)
            .networkSynchronized(ByteBufCodecs.STRING_UTF8)
            .build());
    public static final DataComponentType<Long> ITEM_REVISION = Registry.register(
        BuiltInRegistries.DATA_COMPONENT_TYPE,
        Veiled.id("item_revision"),
        DataComponentType.<Long>builder()
            .persistent(com.mojang.serialization.Codec.LONG)
            .networkSynchronized(ByteBufCodecs.VAR_LONG)
            .build());
    public static final DataComponentType<String> ITEM_DEFINITION = Registry.register(
        BuiltInRegistries.DATA_COMPONENT_TYPE,
        Veiled.id("item_definition"),
        DataComponentType.<String>builder()
            .persistent(com.mojang.serialization.Codec.STRING)
            .networkSynchronized(ByteBufCodecs.STRING_UTF8)
            .build());

    private static final Map<ItemKind, Item> ITEMS = new EnumMap<>(ItemKind.class);
    private static final Map<String, Item> DEFINITIONS = new java.util.HashMap<>();
    private static final Map<Item, ItemKind> KINDS = new java.util.IdentityHashMap<>();

    public static final Item GRIMOIRE = register(ItemKind.GRIMOIRE, "grimoire");
    public static final Item NOTEBOOK = register(ItemKind.NOTEBOOK, "notebook");
    public static final Item TORN_PAGE = register(ItemKind.TORN_PAGE, "torn_page");
    public static final Item SEAL = register(ItemKind.SEAL, "seal");
    public static final Item LETTER = register(ItemKind.LETTER, "letter");
    public static final Item CONTRACT = register(ItemKind.CONTRACT, "contract");
    public static final Item LAST_WILL = register(ItemKind.LAST_WILL, "last_will");
    public static final Item DOCUMENT_FOLDER = register(ItemKind.DOCUMENT_FOLDER, "document_folder");
    public static final Item CAMERA = register(ItemKind.CAMERA, "camera");
    public static final Item CAMERA_CASE = register(ItemKind.CAMERA_CASE, "camera_case");
    public static final Item FILM_BW = register(ItemKind.FILM_BW, "film_bw");
    public static final Item FILM_COLOR = register(ItemKind.FILM_COLOR, "film_color");
    public static final Item LENS = register(ItemKind.LENS, "lens_standard");
    public static final Item LENS_TELEPHOTO = register(ItemKind.LENS, "lens_telephoto");
    public static final Item LENS_LONG = register(ItemKind.LENS, "lens_long");
    public static final Item FLASHBULB = register(ItemKind.FLASHBULB, "flashbulb");
    public static final Item CASSETTE = register(ItemKind.CASSETTE, "cassette");
    public static final Item PHOTOGRAPH = register(ItemKind.PHOTOGRAPH, "photograph");
    public static final Item CROWBAR = register(ItemKind.CROWBAR, "crowbar");
    public static final Item LOCKPICK = register(ItemKind.LOCKPICK, "lockpick");
    public static final Item FINGERPRINT_POWDER = register(ItemKind.FINGERPRINT_POWDER, "fingerprint_powder");
    public static final Item LANTERN = register(ItemKind.LANTERN, "lantern");

    private static Item register(ItemKind kind, String name) {
        ResourceKey<Item> key = ResourceKey.create(Registries.ITEM, Veiled.id(name));
        Item.Properties properties = new Item.Properties().setId(key)
            .stacksTo(kind == ItemKind.FILM_BW || kind == ItemKind.FILM_COLOR ? 64 : 1);
        if (kind == ItemKind.CROWBAR) properties.durability(5);
        if (kind == ItemKind.LOCKPICK) properties.durability(10);
        Item item = switch (kind) {
            case LANTERN -> new net.minecraft.world.item.BlockItem(
                net.methanium.veiled.block.VeiledBlocks.LANTERN, properties.useBlockDescriptionPrefix());
            case PHOTOGRAPH -> new PhotographItem(properties);
            case CAMERA -> new CameraItem(properties);
            default -> new Item(properties);
        };
        item = Registry.register(BuiltInRegistries.ITEM, key, item);
        ITEMS.putIfAbsent(kind, item);
        DEFINITIONS.put("veiled:" + name, item);
        KINDS.put(item, kind);
        return item;
    }

    public static Item get(ItemKind kind) {
        Item item = ITEMS.get(kind);
        if (item == null) throw new IllegalArgumentException("No Minecraft item for " + kind);
        return item;
    }

    public static Item get(String definitionId) {
        Item item = DEFINITIONS.get(definitionId);
        if (item == null) throw new IllegalArgumentException("No Minecraft item for definition " + definitionId);
        return item;
    }

    public static ItemKind kind(Item item) {
        return KINDS.get(item);
    }

    public static void initialize() {}
}
