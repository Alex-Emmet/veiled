package net.methanium.veiled.server.lobby.content;

import net.methanium.veiled.hosting.catalogue.archive.PackageLimits;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.hosting.catalogue.release.LobbyContentRequirements;
import net.methanium.veiled.hosting.catalogue.release.LobbyContentRequirements.ProviderRequirement;
import net.methanium.veiled.hosting.catalogue.release.LobbyContentRequirements.RegistryRequirement;
import net.methanium.veiled.infrastructure.world.storage.CancellationInputStream;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.storage.SimpleRegionStorage;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

public final class PublicationContentScanner {
    private enum RegionKind {
        TERRAIN("region", DataFixTypes.CHUNK),
        ENTITIES("entities", DataFixTypes.ENTITY_CHUNK),
        POINTS_OF_INTEREST("poi", DataFixTypes.POI_CHUNK);

        private final String directory;
        private final DataFixTypes dataFixType;

        RegionKind(String directory, DataFixTypes dataFixType) {
            this.directory = directory;
            this.dataFixType = dataFixType;
        }

        static RegionKind named(String name) throws IOException {
            for (var value : values()) {
                if (value.directory.equals(name)) return value;
            }
            throw new IOException("Unknown dimension content directory " + name);
        }
    }

    private static final Set<String> VANILLA_DIMENSION_STATE = Set.of(
        "minecraft/chunk_tickets.dat", "minecraft/raids.dat", "minecraft/world_border.dat");
    private static final Set<String> OPAQUE_FIELDS = Set.of("custom_data", "PublicBukkitValues",
        "ForgeCaps", "ForgeData", "fabric:attachments", "neoforge:attachments");
    private static final Set<String> STRUCTURAL_TEXT = Set.of("CustomName", "custom_name", "name", "Name",
        "author", "title", "pages", "messages", "filtered_messages", "text", "Tags");
    private final HostContentSnapshot host;
    private final IoCancellation cancellation;
    private final PackageLimits limits;
    private final Map<String, List<HostContentSnapshot.EntryKey>> entriesById = new HashMap<>();
    private final Map<String, RegistryRequirement> entries = new TreeMap<>();
    private final Map<String, ProviderRequirement> providers = new TreeMap<>();
    private long filesScanned;
    private long chunksScanned;
    private long terrainChunksScanned;
    private long scannedBytes;
    private long decodedBytes;

    public PublicationContentScanner(HostContentSnapshot host, IoCancellation cancellation, PackageLimits limits) {
        this.host = host;
        this.cancellation = cancellation;
        this.limits = limits;
        host.definitions().keySet().forEach(key ->
            entriesById.computeIfAbsent(key.id(), ignored -> new ArrayList<>()).add(key));
    }

    public LobbyContentRequirements scan(Path authoringTemplate, Path runtimeTemplate) throws IOException {
        return scan(authoringTemplate, runtimeTemplate, host.navigationSemantics());
    }

    public LobbyContentRequirements scan(Path authoringTemplate, Path runtimeTemplate, String navigationSemantics) throws IOException {
        scanDimension(authoringTemplate.resolve("dimension"));
        scanDimension(runtimeTemplate.resolve("dimension"));
        return new LobbyContentRequirements(LobbyContentRequirements.SCHEMA, List.copyOf(entries.values()),
            List.copyOf(providers.values()), host.acousticSemantics(), navigationSemantics);
    }

    private void scanDimension(Path dimension) throws IOException {
        if (!Files.isDirectory(dimension.resolve("region"), LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Lobby template has no terrain region directory " + dimension);
        }
        long previousTerrainChunks = terrainChunksScanned;
        try (var paths = Files.newDirectoryStream(dimension)) {
            for (var folder : paths) {
                cancellation.check();
                if (!Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) {
                    throw new IOException("Unknown dimension content file " + folder);
                }
                String name = folder.getFileName().toString();
                if (name.equals("data")) scanSavedData(folder);
                else scanFolder(folder, RegionKind.named(name));
            }
        }
        if (terrainChunksScanned == previousTerrainChunks) throw new IOException("Lobby template has no stored terrain " + dimension);
    }

    private void scanFolder(Path folder, RegionKind kind) throws IOException {
        var external = new HashSet<Path>();
        var regions = new ArrayList<Path>();
        try (var paths = Files.newDirectoryStream(folder)) {
            for (var file : paths) {
                cancellation.check();
                accountFile(file);
                var name = file.getFileName().toString();
                if (LobbyRegionReader.REGION.matcher(name).matches()) regions.add(file);
                else if (LobbyRegionReader.EXTERNAL.matcher(name).matches()) external.add(file);
                else throw new IOException("Unknown lobby region content " + file);
            }
        }
        for (var region : regions) {
            try {
                LobbyRegionReader.scan(region, external, cancellation, (chunk, bytes) -> scanChunk(kind, chunk, bytes));
            } catch (IOException incomplete) {
                throw new IOException("Could not establish lobby content for " + region + ": " + incomplete.getMessage(), incomplete);
            }
        }
        if (!external.isEmpty()) throw new IOException("Unattributed external region chunks in " + folder);
    }

    private void scanSavedData(Path folder) throws IOException {
        try (var paths = Files.walk(folder, 8)) {
            for (Path file : (Iterable<Path>) paths::iterator) {
                cancellation.check();
                if (Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS)) {
                    if (folder.relativize(file).getNameCount() == 8) throw new IOException("Dimension saved data nesting limit");
                    continue;
                }
                accountFile(file);
                String name = PackagePaths.relative(folder, file);
                // World loading copies terrain directories, so these vanilla administrative records are unused.
                if (VANILLA_DIMENSION_STATE.contains(name)) continue;

                String key = "saved_data/" + name;
                if (!host.embeddedData().containsKey(key)) throw new IOException("Unresolved lobby saved data " + name);
                try (var input = new CancellationInputStream(Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS), cancellation::check)) {
                    scanEmbedded(key, NbtIo.readCompressed(input, new NbtAccounter(NbtAccounter.DEFAULT_NBT_QUOTA, 64)));
                } catch (net.minecraft.nbt.NbtAccounterException | net.minecraft.nbt.ReportedNbtException invalid) {
                    throw new IOException("Invalid or oversized lobby saved data " + name, invalid);
                }
            }
        } catch (UncheckedIOException unreadable) {
            throw unreadable.getCause();
        }
    }

    public record Progress(long filesScanned, long recordsScanned, long terrainRecordsScanned,
            long storedBytes, long decodedBytes) {}

    public Progress progress() {
        return new Progress(filesScanned, chunksScanned, terrainChunksScanned, scannedBytes, decodedBytes);
    }

    private static long account(long current, long increment) throws IOException {
        try {
            return Math.addExact(current, increment);
        } catch (ArithmeticException overflow) {
            throw new IOException("Lobby content scan accounting overflow", overflow);
        }
    }

    private void accountFile(Path file) throws IOException {
        filesScanned = account(filesScanned, 1);
        if (filesScanned > limits.maximumFiles() || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Lobby storage file limit or invalid file " + file + ": " + progress());
        }
        long size = Files.size(file);
        scannedBytes = account(scannedBytes, size);
        if (size > limits.maximumFileBytes() || scannedBytes > limits.maximumExpandedBytes()) {
            throw new IOException("Lobby storage byte limit " + file + ": " + progress());
        }
    }

    private void scanChunk(RegionKind kind, CompoundTag chunk, long bytes) throws IOException {
        decodedBytes = account(decodedBytes, bytes);
        chunksScanned = account(chunksScanned, 1);
        if (decodedBytes > limits.maximumExpandedBytes()) {
            throw new IOException("Lobby region decoded byte limit: " + progress());
        }
        chunk = upgradeChunk(kind, chunk);

        switch (kind) {
            case TERRAIN -> {
                scanTerrain(chunk);
                terrainChunksScanned = account(terrainChunksScanned, 1);
            }
            case ENTITIES -> {
                scanContents(list(chunk, "Entities"), "entity_type");
                scanPayload(chunk, Set.of("Entities"));
            }
            case POINTS_OF_INTEREST -> {
                var sections = compound(chunk, "Sections");
                for (var section : sections.keySet()) {
                    var data = compound(sections, section);
                    for (Tag record : list(data, "Records")) {
                        var point = compound(record);
                        require("point_of_interest_type", string(point, "type"));
                        scanPayload(point, Set.of("type"));
                    }
                    scanPayload(data, Set.of("Records"));
                }
                scanPayload(chunk, Set.of("Sections"));
            }
        }
    }

    private static CompoundTag upgradeChunk(RegionKind kind, CompoundTag chunk) throws IOException {
        int version = NbtUtils.getDataVersion(chunk);
        int current = SharedConstants.getCurrentVersion().dataVersion().version();
        if (version == current) return chunk;
        if (version <= 0 || version > current) {
            throw new IOException("Unsupported lobby chunk data version " + version);
        }

        try {
            if (kind == RegionKind.TERRAIN) {
                var context = ChunkMap.getChunkDataFixContextTag(Level.OVERWORLD,
                    Optional.of(Identifier.withDefaultNamespace("noise")));
                SimpleRegionStorage.injectDatafixingContext(chunk, context);
            }
            var upgraded = kind.dataFixType.updateToCurrentVersion(DataFixers.getDataFixer(), chunk, version);
            upgraded.remove("__context");
            return NbtUtils.addDataVersion(upgraded, current);
        } catch (RuntimeException failure) {
            throw new IOException("Could not upgrade lobby chunk from data version " + version, failure);
        }
    }

    private void scanTerrain(CompoundTag chunk) throws IOException {
        for (var entry : list(chunk, "sections")) {
            var section = compound(entry);
            if (section.contains("block_states")) {
                for (Tag state : palette(compound(section, "block_states"), 4096)) scanBlockState(state);
            } else {
                scanBlockState(StringTag.valueOf("minecraft:air"));
            }
            if (section.contains("biomes")) {
                for (Tag biome : palette(compound(section, "biomes"), 64)) {
                    if (!(biome instanceof StringTag id)) throw new IOException("Unsupported inline biome");
                    require("worldgen/biome", id.value());
                }
            } else {
                require("worldgen/biome", "minecraft:plains");
            }
            scanPayload(section, Set.of("block_states", "biomes"));
        }
        for (Tag tick : list(chunk, "block_ticks")) require("block", string(compound(tick), "i"));
        for (Tag tick : list(chunk, "fluid_ticks")) require("fluid", string(compound(tick), "i"));
        scanContents(list(chunk, "entities"), "entity_type");
        scanContents(list(chunk, "block_entities"), "block_entity_type");
        if (chunk.contains("structures")) {
            var structures = compound(chunk, "structures");
            for (String field : List.of("starts", "References")) {
                if (!structures.contains(field)) continue;
                var records = compound(structures, field);
                for (String structure : records.keySet()) {
                    require("worldgen/structure", structure);
                    if (!field.equals("starts")) continue;

                    var start = compound(records, structure);
                    for (Tag piece : list(start, "Children")) {
                        var payload = compound(piece);
                        require("worldgen/structure_piece", string(payload, "id"));
                        scanPayload(payload, Set.of("id"));
                    }
                    scanPayload(start, Set.of("id", "Children"));
                }
            }
            scanPayload(structures, Set.of("starts", "References"));
        }
        scanPayload(chunk, Set.of("sections", "block_ticks", "fluid_ticks", "entities", "block_entities", "structures", "Status"));
    }

    private void scanBlockState(Tag tag) throws IOException {
        String block;
        CompoundTag properties = null;
        if (tag instanceof StringTag id) {
            block = id(id.value());
        } else {
            var state = compound(tag);
            block = id(string(state, "id"));
            if (state.contains("properties")) properties = compound(state, "properties");
            if (state.keySet().stream().anyMatch(key -> !key.equals("id") && !key.equals("properties"))) {
                throw new IOException("Unknown block state field for " + block);
            }
        }
        require("block", block);
        var states = host.require(new HostContentSnapshot.EntryKey("block", block)).blockStates();
        if (states == null && properties == null) return;
        if (states == null) throw new IOException("Block state properties are unavailable for " + block);

        var values = new HashMap<>(states.defaults());
        if (properties != null) {
            for (String name : properties.keySet()) {
                String value = string(properties, name);
                if (!states.properties().getOrDefault(name, Set.of()).contains(value)) {
                    throw new IOException("Unknown property " + name + "=" + value + " for " + block);
                }
                values.put(name, value);
            }
        }
        var fluid = states.fluids().get(values);
        if (fluid != null) require(fluid.registry(), fluid.id());
    }

    private static ListTag palette(CompoundTag container, int limit) throws IOException {
        var palette = asList(container.get("palette"));
        if (palette.isEmpty() || palette.size() > limit
                || container.keySet().stream().anyMatch(key -> !key.equals("palette") && !key.equals("data"))) {
            throw new IOException("Invalid region palette");
        }
        return palette;
    }

    private void scanContents(ListTag list, String registry) throws IOException {
        for (Tag value : list) scanTypedContent(compound(value), registry);
    }

    private void scanTypedContent(CompoundTag content, String registry) throws IOException {
        String id = id(string(content, "id"));
        require(registry, id);
        var definition = host.require(new HostContentSnapshot.EntryKey(registry, id));
        if (definition.provider().isEmpty()) scanPayload(content, Set.of("id"));
        else scanEmbedded(registry + "/" + id, content);
    }

    private void scanPayload(CompoundTag content, Set<String> excluded) throws IOException {
        cancellation.check();
        for (String name : content.keySet()) {
            if (excluded.contains(name)) continue;

            Tag value = content.get(name);
            if (name.equals("Passengers")) {
                scanContents(asList(value), "entity_type");
            } else if (name.equals("attributes") && value instanceof ListTag attributes) {
                for (Tag attribute : attributes) require("attribute", string(compound(attribute), "id"));
            } else if (name.equals("active_effects")) {
                for (Tag effect : asList(value)) require("mob_effect", string(compound(effect), "id"));
            } else if (name.equals("LootTable")) {
                require("loot_table", string(content, name));
            } else if ((name.equals("entity") || name.equals("entity_data"))
                    && value instanceof CompoundTag entity && entity.contains("id")) {
                scanTypedContent(entity, "entity_type");
            } else if ((name.equals("Item") || name.equals("item")) && value instanceof CompoundTag stack && stack.contains("id")) {
                scanStack(stack);
            } else if (name.equals("components")) {
                scanComponents(compound(value));
            } else if (OPAQUE_FIELDS.contains(name) || host.embeddedData().containsKey(name)) {
                scanEmbedded(name, value);
            } else {
                if (LobbyContentRequirements.validId(name) && !requireKnownReferences(name)) {
                    throw new IOException("Unresolved embedded lobby content " + name);
                }
                scanValue(value, STRUCTURAL_TEXT.contains(name));
            }
        }
    }

    private void scanComponents(CompoundTag value) throws IOException {
        for (String key : value.keySet()) {
            String id = id(key.startsWith("!") ? key.substring(1) : key);
            require("data_component_type", id);
            if (key.startsWith("!")) continue;
            var data = value.get(key);
            if (!id.startsWith("minecraft:") || id.equals("minecraft:custom_data")) scanEmbedded(id, data);
            else if (id.equals("minecraft:block_entity_data")) scanTypedContent(compound(data), "block_entity_type");
            else if (id.equals("minecraft:entity_data")) scanTypedContent(compound(data), "entity_type");
            else scanValue(data, false);
        }
    }

    private void scanEmbedded(String name, Tag data) throws IOException {
        if (data instanceof CompoundTag compound && compound.isEmpty() || data instanceof ListTag list && list.isEmpty()) {
            return;
        }
        var extension = host.embeddedData().get(name);
        if (extension == null) throw new IOException("Unresolved embedded lobby content " + name);
        requireProvider(extension.provider());
        extension.reader().scan(data, this::require);
    }

    private void scanValue(Tag value, boolean text) throws IOException {
        cancellation.check();
        if (value instanceof CompoundTag compound) {
            var type = compound.getString("id");
            if (type.isPresent() && (compound.contains("count") || compound.contains("components"))
                    && Set.of("id", "count", "components").containsAll(compound.keySet())) {
                scanStack(compound);
            } else if (type.isPresent() && compound.contains("properties")) {
                scanBlockState(compound);
            } else {
                scanPayload(compound, Set.of());
            }
        } else if (value instanceof ListTag list) {
            for (Tag entry : list) scanValue(entry, text);
        } else if (!text && value instanceof StringTag string && LobbyContentRequirements.validId(string.value())) {
            if (!requireKnownReferences(string.value()) && !string.value().startsWith("minecraft:")) {
                throw new IOException("Unresolved lobby content reference " + string.value());
            }
        }
    }

    private void scanStack(CompoundTag stack) throws IOException {
        require("item", string(stack, "id"));
        scanPayload(stack, Set.of("id"));
    }

    private boolean requireKnownReferences(String id) throws IOException {
        var candidates = entriesById.get(id);
        if (candidates == null) return false;
        for (var entry : candidates) require(entry.registry(), entry.id());
        return true;
    }

    private void require(String registry, String rawId) throws IOException {
        String id = id(rawId);
        String key = registry + ":" + id;
        if (entries.containsKey(key)) return;

        var definition = host.require(new HostContentSnapshot.EntryKey(registry, id));
        if (entries.size() == LobbyContentRequirements.MAX_ENTRIES) throw new IOException("Lobby content entry limit");
        entries.put(key, new RegistryRequirement(registry, id, definition.digest()));
        if (!definition.provider().isEmpty()) requireProvider(definition.provider());
        for (var dependency : definition.dependencies()) require(dependency.registry(), dependency.id());
    }

    private void requireProvider(String provider) throws IOException {
        String contract = host.providers().get(provider);
        if (contract == null) throw new IOException("Missing lobby content provider " + provider);
        if (!providers.containsKey(provider) && providers.size() == LobbyContentRequirements.MAX_PROVIDERS) {
            throw new IOException("Lobby content provider limit");
        }
        providers.putIfAbsent(provider, new ProviderRequirement(provider, contract));
    }

    private static String id(String value) throws IOException {
        String canonical = value.contains(":") ? value : "minecraft:" + value;
        if (!LobbyContentRequirements.validId(canonical)) throw new IOException("Invalid lobby content ID " + value);
        return canonical;
    }

    private static String string(CompoundTag value, String field) throws IOException {
        return value.getString(field).orElseThrow(() -> new IOException("Invalid content field " + field));
    }

    private static ListTag list(CompoundTag value, String field) throws IOException {
        return value.contains(field) ? asList(value.get(field)) : new ListTag();
    }

    private static ListTag asList(Tag value) throws IOException {
        if (value instanceof ListTag list) return list;
        throw new IOException("Expected embedded content list");
    }

    private static CompoundTag compound(CompoundTag source, String field) throws IOException {
        return compound(source.get(field));
    }

    private static CompoundTag compound(Tag value) throws IOException {
        if (value instanceof CompoundTag compound) return compound;
        throw new IOException("Expected embedded content object");
    }
}
