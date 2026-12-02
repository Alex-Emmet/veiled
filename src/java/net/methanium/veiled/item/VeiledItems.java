package net.methanium.veiled.item;

import java.util.EnumMap;
import java.util.Map;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.Item;
import net.minecraft.core.component.DataComponentType;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.game.items.item.definitions.ItemDefinitionRegistry;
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
    public static final DataComponentType<LanternObservation> LANTERN_OBSERVATION = Registry.register(
        BuiltInRegistries.DATA_COMPONENT_TYPE,
        Veiled.id("lantern_observation"),
        DataComponentType.<LanternObservation>builder()
            .networkSynchronized(LanternObservation.CODEC)
            .ignoreSwapAnimation()
            .build());

    private static final Map<ItemKind, Item> ITEMS = new EnumMap<>(ItemKind.class);
    private static final Map<String, Item> DEFINITIONS = new java.util.HashMap<>();
    private static final Map<Item, ItemKind> KINDS = new java.util.IdentityHashMap<>();

    static {
        var catalogue = ItemDefinitionRegistry.standard();
        for (var definition : catalogue.all()) registerDefinition(definition);
        for (ItemKind kind : ItemKind.values()) ITEMS.put(kind, DEFINITIONS.get(catalogue.require(kind).id()));
    }

    public static final Item NOTEBOOK = get("veiled:notebook");
    public static final Item TORN_PAGE = get("veiled:torn_page");
    public static final Item SEAL = get("veiled:seal");
    public static final Item LETTER = get("veiled:letter");
    public static final Item CONTRACT = get("veiled:contract");
    public static final Item LAST_WILL = get("veiled:last_will");
    public static final Item DOCUMENT_FOLDER = get("veiled:document_folder");
    public static final Item CAMERA = get("veiled:camera");
    public static final Item CAMERA_CASE = get("veiled:camera_case");
    public static final Item FILM_BW = get("veiled:film_bw");
    public static final Item FILM_COLOR = get("veiled:film_color");
    public static final Item LENS = get("veiled:lens_standard");
    public static final Item LENS_TELEPHOTO = get("veiled:lens_telephoto");
    public static final Item LENS_LONG = get("veiled:lens_long");
    public static final Item FLASHBULB = get("veiled:flashbulb");
    public static final Item CASSETTE = get("veiled:cassette");
    public static final Item PHOTOGRAPH = get("veiled:photograph");
    public static final Item CROWBAR = get("veiled:crowbar");
    public static final Item LOCKPICK = get("veiled:lockpick");
    public static final Item FINGERPRINT_POWDER = get("veiled:fingerprint_powder");
    public static final Item LANTERN = get("veiled:lantern");

    private static void registerDefinition(ItemDefinitionRegistry.ItemDefinition definition) {
        ResourceKey<Item> key = ResourceKey.create(Registries.ITEM, Identifier.parse(definition.id()));
        var presentation = definition.usePresentation();
        Item.Properties properties = new Item.Properties().setId(key)
            .stacksTo(presentation == ItemDefinitionRegistry.UsePresentation.STACK_COUNT ? 64 : 1);
        if (presentation == ItemDefinitionRegistry.UsePresentation.DAMAGE) properties.durability(definition.initialUses());
        Item item = switch (definition.kind()) {
            case LANTERN -> new net.minecraft.world.item.BlockItem(
                net.methanium.veiled.block.VeiledBlocks.LANTERN, properties.useBlockDescriptionPrefix());
            case PHOTOGRAPH -> new PhotographItem(properties);
            case CAMERA -> new CameraItem(properties);
            case INSTANT_DEVELOPER -> new InstantDeveloperItem(properties);
            default -> new Item(properties);
        };
        item = Registry.register(BuiltInRegistries.ITEM, key, item);
        DEFINITIONS.put(definition.id(), item);
        KINDS.put(item, definition.kind());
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
