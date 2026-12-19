package net.methanium.veiled.server.lobby.content;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.release.LobbyContentRequirements;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopologyCodec;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationMetadata;
import net.methanium.veiled.item.VeiledItems;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.LongTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.resources.RegistryDataLoader;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;

public record HostContentSnapshot(Map<EntryKey, Definition> definitions, Map<String, String> providers,
        Map<String, EmbeddedData> embeddedData, String acousticSemantics, String navigationSemantics) {
    public record EntryKey(String registry, String id) {}
    public record Definition(String digest, String provider, Set<EntryKey> dependencies, BlockStates blockStates) {
        public Definition {
            Objects.requireNonNull(digest);
            dependencies = Set.copyOf(dependencies);
        }

        public Definition(String digest, String provider, Set<EntryKey> dependencies) {
            this(digest, provider, dependencies, null);
        }
    }
    public record BlockStates(Map<String, String> defaults, Map<String, Set<String>> properties,
            Map<Map<String, String>, EntryKey> fluids) {
        public BlockStates {
            defaults = Map.copyOf(defaults);
            properties = properties.entrySet().stream().collect(Collectors.toUnmodifiableMap(Map.Entry::getKey,
                entry -> Set.copyOf(entry.getValue())));
            fluids = fluids.entrySet().stream().collect(Collectors.toUnmodifiableMap(entry -> Map.copyOf(entry.getKey()),
                Map.Entry::getValue));
        }
    }
    public record EmbeddedData(String provider, LobbyContentProvider.EmbeddedDataReader reader) {}

    public HostContentSnapshot {
        definitions = Map.copyOf(definitions);
        providers = Map.copyOf(providers);
        embeddedData = Map.copyOf(embeddedData);
        Objects.requireNonNull(acousticSemantics);
        Objects.requireNonNull(navigationSemantics);
    }

    public static HostContentSnapshot capture(MinecraftServer server) {
        if (!server.isSameThread()) throw new IllegalStateException("Capture lobby content on the server thread");
        var loader = FabricLoader.getInstance();
        var providers = new HashMap<String, String>();
        var owners = new HashMap<EntryKey, String>();
        var embedded = new HashMap<String, EmbeddedData>();
        for (var mod : loader.getAllMods()) {
            var metadata = mod.getMetadata();
            var declaration = metadata.getCustomValue("veiled:map-content");
            providers.put(metadata.getId(), declaration == null
                ? "version:" + metadata.getVersion().getFriendlyString() : "behavior:" + declaration.getAsString());
        }
        String veiled = "veiled";
        for (String id : List.of("veiled:room_border", "veiled:lantern")) owners.put(new EntryKey("block", id), veiled);
        owners.put(new EntryKey("item", "veiled:room_border"), veiled);
        BuiltInRegistries.ITEM.entrySet().forEach(entry -> {
            if (VeiledItems.kind(entry.getValue()) != null) owners.put(new EntryKey("item", entry.getKey().identifier().toString()), veiled);
        });
        for (String id : List.of("veiled:item_definition", "veiled:item_instance", "veiled:item_revision")) {
            owners.put(new EntryKey("data_component_type", id), veiled);
        }
        embedded.put("veiled:item_definition", new EmbeddedData(veiled, (tag, refs) -> {
            if (!(tag instanceof StringTag definition)) throw new IOException("Invalid Veiled item definition");
            refs.require("item", definition.value());
        }));
        embedded.put("veiled:item_instance", new EmbeddedData(veiled, (tag, refs) -> {
            if (!(tag instanceof StringTag)) throw new IOException("Invalid Veiled item instance");
        }));
        embedded.put("veiled:item_revision", new EmbeddedData(veiled, (tag, refs) -> {
            if (!(tag instanceof LongTag)) throw new IOException("Invalid Veiled item revision");
        }));
        for (var container : loader.getEntrypointContainers(LobbyContentProvider.ENTRYPOINT, LobbyContentProvider.class)) {
            var provider = container.getProvider().getMetadata().getId();
            var extension = container.getEntrypoint();
            extension.registryEntries().forEach((registry, ids) -> ids.forEach(id -> {
                var key = new EntryKey(registry, id);
                String previous = owners.putIfAbsent(key, provider);
                if (previous != null && !previous.equals(provider)) {
                    throw new IllegalStateException("Several map content providers claim " + key);
                }
            }));
            extension.embeddedData().forEach((id, reader) -> {
                if (embedded.putIfAbsent(id, new EmbeddedData(provider, reader)) != null) {
                    throw new IllegalStateException("Several map content providers claim embedded data " + id);
                }
            });
        }

        var definitions = new HashMap<EntryKey, Definition>();
        for (var registry : List.of(BuiltInRegistries.BLOCK_ENTITY_TYPE,
                BuiltInRegistries.FLUID, BuiltInRegistries.DATA_COMPONENT_TYPE, BuiltInRegistries.POINT_OF_INTEREST_TYPE,
                BuiltInRegistries.POTION, BuiltInRegistries.SOUND_EVENT, BuiltInRegistries.PARTICLE_TYPE,
                BuiltInRegistries.VILLAGER_PROFESSION, BuiltInRegistries.VILLAGER_TYPE, BuiltInRegistries.STRUCTURE_PIECE,
                BuiltInRegistries.MEMORY_MODULE_TYPE)) {
            captureRegistry(definitions, owners, registry,
                value -> value.getClass().isHidden() ? "" : value.getClass().getName(), value -> Set.of());
        }
        captureRegistry(definitions, owners, BuiltInRegistries.ENTITY_TYPE,
            type -> type.getDescriptionId() + "|" + type.getWidth() + "|" + type.getHeight() + "|"
                + type.getDimensions().eyeHeight() + "|" + type.getDimensions().fixed() + "|"
                + type.canSerialize() + "|" + type.fireImmune(),
            value -> Set.of());
        captureRegistry(definitions, owners, BuiltInRegistries.ATTRIBUTE,
            value -> value.getClass().getName() + "|" + value.getDefaultValue() + "|" + value.isClientSyncable(), value -> Set.of());
        captureRegistry(definitions, owners, BuiltInRegistries.MOB_EFFECT,
            value -> value.getClass().getName() + "|" + value.getColor() + "|" + value.isInstantaneous(), value -> Set.of());
        var registries = server.registryAccess();
        var ops = RegistryOps.create(JsonOps.INSTANCE, registries);
        captureRegistry(definitions, owners, BuiltInRegistries.ITEM,
            item -> DataComponentMap.CODEC.encodeStart(ops, item.components()).result()
                .map(json -> item.getClass().getName() + "\n" + sortedJson(json)).orElse(null),
            item -> item.components().keySet().stream().map(component -> new EntryKey("data_component_type",
                BuiltInRegistries.DATA_COMPONENT_TYPE.getKey(component).toString())).collect(Collectors.toUnmodifiableSet()));
        for (var block : BuiltInRegistries.BLOCK.entrySet()) {
            var key = new EntryKey("block", block.getKey().identifier().toString());
            definitions.put(key, new Definition(digest(key, blockDescription(block.getValue())),
                provider(key, owners), Set.of(), blockStates(block.getValue())));
        }
        for (var registry : RegistryDataLoader.WORLD_REGISTRIES) {
            if (LobbyContentRequirements.supportsRegistry(registry.key().identifier().getPath())) {
                captureDataRegistry(definitions, owners, registries, ops, registry);
            }
        }
        var reloadableRegistries = server.reloadableRegistries().lookup();
        var reloadableOps = RegistryOps.create(JsonOps.INSTANCE, reloadableRegistries);
        for (var registry : RegistryDataLoader.RELOADABLE_REGISTRIES) {
            if (LobbyContentRequirements.supportsRegistry(registry.key().identifier().getPath())) {
                captureDataRegistry(definitions, owners, reloadableRegistries, reloadableOps, registry);
            }
        }

        definitions.replaceAll((key, definition) -> {
            if (definition.provider() != null) return definition;
            String namespace = key.id().substring(0, key.id().indexOf(':'));
            if (!providers.containsKey(namespace)) return definition;
            return new Definition(definition.digest(), namespace, definition.dependencies(), definition.blockStates());
        });

        return new HostContentSnapshot(definitions, providers, embedded, AcousticTopologyCodec.SEMANTICS,
            NavigationMetadata.compilationSemantics(
                net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile.INDEXED_CORRIDOR_ENVELOPE_FORMAT));
    }

    private static <T> void captureRegistry(Map<EntryKey, Definition> target, Map<EntryKey, String> owners,
            Registry<T> registry, Function<T, String> description, Function<T, Set<EntryKey>> dependencies) {
        String name = registry.key().identifier().getPath();
        for (var entry : registry.entrySet()) {
            var key = new EntryKey(name, entry.getKey().identifier().toString());
            String encoded = description.apply(entry.getValue());
            if (encoded == null) continue;
            target.put(key, new Definition(digest(key, encoded), provider(key, owners), dependencies.apply(entry.getValue())));
        }
    }

    private static String provider(EntryKey key, Map<EntryKey, String> owners) {
        var explicit = owners.get(key);
        return explicit == null && key.id().startsWith("minecraft:") ? "" : explicit;
    }

    private static String digest(EntryKey key, String encoded) {
        return PackageHashes.sha256((key.registry() + "\n" + key.id() + "\n" + encoded).getBytes(StandardCharsets.UTF_8));
    }

    private static <T> void captureDataRegistry(Map<EntryKey, Definition> definitions, Map<EntryKey, String> owners,
            HolderLookup.Provider registries, RegistryOps<JsonElement> ops, RegistryDataLoader.RegistryData<T> data) {
        String registry = data.key().identifier().getPath();
        registries.lookupOrThrow(data.key()).listElements().forEach(entry -> {
            var key = new EntryKey(registry, entry.key().identifier().toString());
            data.elementCodec().encodeStart(ops, entry.value()).result().ifPresent(encoded ->
                definitions.put(key, new Definition(digest(key, sortedJson(encoded).toString()), provider(key, owners), Set.of())));
        });
    }

    private static String blockDescription(Block block) {
        var properties = block.getStateDefinition().getProperties().stream().map(HostContentSnapshot::propertyDefinition)
            .sorted().collect(Collectors.joining(";"));
        var states = block.getStateDefinition().getPossibleStates().stream()
            .map(state -> state + "|" + state.canOcclude() + "|" + state.getLightEmission() + "|" + state.isAir()
                + "|" + state.isSolidRender() + "|" + state.hasLargeCollisionShape() + "|" + state.hasBlockEntity()
                + "|" + BuiltInRegistries.FLUID.getKey(state.getFluidState().getType()))
            .sorted().collect(Collectors.joining("\n"));
        return block.getClass().getName() + "\n" + block.defaultBlockState() + "\n" + properties + "\n" + states;
    }

    private static BlockStates blockStates(Block block) {
        var properties = new HashMap<String, Set<String>>();
        for (var property : block.getStateDefinition().getProperties()) {
            properties.put(property.getName(), values(property));
        }
        var fluids = new HashMap<Map<String, String>, EntryKey>();
        for (BlockState state : block.getStateDefinition().getPossibleStates()) {
            var fluid = state.getFluidState();
            if (!fluid.isEmpty()) {
                fluids.put(values(state), new EntryKey("fluid", BuiltInRegistries.FLUID.getKey(fluid.getType()).toString()));
            }
        }
        return new BlockStates(values(block.defaultBlockState()), properties, fluids);
    }

    private static Map<String, String> values(BlockState state) {
        return state.getValues().collect(Collectors.toUnmodifiableMap(value -> value.property().getName(), Property.Value::valueName));
    }

    private static <T extends Comparable<T>> Set<String> values(Property<T> property) {
        return property.getPossibleValues().stream().map(property::getName).collect(Collectors.toUnmodifiableSet());
    }

    public Definition require(EntryKey key) throws IOException {
        var definition = definitions.get(key);
        if (definition == null) throw new IOException("Missing lobby content entry " + key);
        if (definition.provider() == null) throw new IOException("Unresolved lobby content provider for " + key);
        return definition;
    }

    public boolean sameCapabilitiesAs(HostContentSnapshot other) {
        return definitions.equals(other.definitions) && providers.equals(other.providers)
            && acousticSemantics.equals(other.acousticSemantics) && navigationSemantics.equals(other.navigationSemantics)
            && embeddedData.keySet().equals(other.embeddedData.keySet())
            && embeddedData.entrySet().stream().allMatch(entry ->
                entry.getValue().provider().equals(other.embeddedData.get(entry.getKey()).provider()));
    }

    private static <T extends Comparable<T>> String propertyDefinition(Property<T> property) {
        return property.getName() + "=" + property.getPossibleValues().stream().map(property::getName).sorted()
            .collect(Collectors.joining(","));
    }

    private static JsonElement sortedJson(JsonElement value) {
        if (value instanceof JsonObject object) {
            var sorted = new JsonObject();
            new TreeMap<>(object.asMap()).forEach((key, child) -> sorted.add(key, sortedJson(child)));
            return sorted;
        }
        if (value instanceof JsonArray array) {
            var sorted = new JsonArray(array.size());
            array.forEach(child -> sorted.add(sortedJson(child)));
            return sorted;
        }
        return value;
    }
}
