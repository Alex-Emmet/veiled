package net.methanium.veiled.map.persistence;

import net.methanium.veiled.map.model.MapIds;

import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.cartography.model.CartographyReadLease;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.server.lobby.codec.LobbyMapReader;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.publication.MapValidationService;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.ArrayList;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import net.methanium.veiled.hosting.catalogue.archive.CartographyArchiveRef;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.map.validation.ValidationIssue;

public final class MapStore {
    public static final int MAX_DOCUMENT_BYTES = 32 * 1024 * 1024;

    public record MapLoadProblem(String id, String filename, Path path, MapDefinition parsed,
            List<ValidationIssue> issues, String reason) {
        public MapLoadProblem { issues = List.copyOf(issues); }
        public boolean hasParsedDefinition() { return parsed != null; }
    }
    public record LoadedMaps(List<MapDefinition> current, List<MapDefinition> legacy,
            List<MapDefinition> drafts, List<MapLoadProblem> problems,
            java.util.Map<MapDefinition, CartographyReadLease> draftBackings) {
        public LoadedMaps(List<MapDefinition> current, List<MapDefinition> legacy,
                List<MapDefinition> drafts, List<MapLoadProblem> problems) {
            this(current, legacy, drafts, problems, java.util.Map.of());
        }
    }
    public record PersistedMapIdentity(String mapId, String templateId, long revision,
            long artifactRevision, String filename) {}
    private static final Gson GSON = MapJson.create();
    private final MapValidationService validation;
    private final Path directory;
    private final boolean readOnly;

    public MapStore(Path directory) {
        this(directory, new MapValidationService());
    }

    public MapStore(Path directory, MapValidationService validation) {
        this(directory, validation, false);
    }

    private MapStore(Path directory, MapValidationService validation, boolean readOnly) {
        this.directory = java.util.Objects.requireNonNull(directory);
        this.validation = validation;
        this.readOnly = readOnly;
    }

    public static MapStore readOnly(Path directory, MapValidationService validation) {
        return new MapStore(directory, validation, true);
    }

    private void requireWritable() {
        if (readOnly) throw new IllegalStateException("Installed map sources are read-only");
    }

    static MapDefinition migrate(JsonObject json) {
        int schema = exactInt(json, "schemaVersion");
        if (schema < 2 || schema > MapDefinition.CURRENT_SCHEMA) {
            throw new com.google.gson.JsonParseException("Unsupported map schema: " + schema);
        }
        if (schema < 9) {
            json.addProperty("kind", MapKind.MATCH.name());
            json.add("spatial", GSON.toJsonTree(net.methanium.veiled.map.spatial.SpatialMetadata.EMPTY));
        }
        if (schema >= MapDefinition.HISTORICAL_SCHEMA && json.has("kind")
                && MapKind.LOBBY.name().equals(json.get("kind").getAsString())) {
            try {
                return decodeLobby(json, schema);
            } catch (IOException invalid) {
                throw new com.google.gson.JsonParseException("Invalid lobby metadata", invalid);
            }
        }
        if (schema < MapDefinition.PATH_SOURCE_SCHEMA) json.add("paths", GSON.toJsonTree(PathNetworkDefinition.EMPTY));
        if (schema == MapDefinition.PATH_SOURCE_SCHEMA) projectHistoricalPaths(json);
        if (schema == MapDefinition.CURRENT_SCHEMA) requireCurrentPaths(json.get("paths"));
        if (schema == 3) {
            var config = net.methanium.veiled.config.persistence.LegacyGameConfigMigration.fromTiming(GSON, json.get("gameDefaults"));
            json.addProperty("schemaVersion", MapDefinition.CURRENT_SCHEMA);
            json.add("gameDefaults", GSON.toJsonTree(config));
        } else if (schema == 2) {
            json.addProperty("schemaVersion", MapDefinition.CURRENT_SCHEMA);
            json.add("gameDefaults", GSON.toJsonTree(net.methanium.veiled.config.model.GameConfigs.standard()));
        }
        if (schema >= 2 && schema <= 4) {
            MapDefinition old = GSON.fromJson(json, MapDefinition.class);
            json.add("verticalBounds", GSON.toJsonTree(VerticalPlayBounds.aroundPositions(
                old.daySpawn(), old.meetingArea(), old.playerSlots(), old.executionPositions())));
            json.addProperty("schemaVersion", MapDefinition.CURRENT_SCHEMA);
        }
        if (schema >= 5 && schema < MapDefinition.CURRENT_SCHEMA) json.addProperty("schemaVersion", MapDefinition.CURRENT_SCHEMA);
        JsonObject standard = GSON.toJsonTree(net.methanium.veiled.config.model.GameConfigs.standard()).getAsJsonObject();
        JsonObject economyDefaults = standard.getAsJsonObject("economy").deepCopy();
        economyDefaults.remove("products");
        standard.remove("economy");
        if (json.has("gameDefaults") && json.get("gameDefaults").isJsonObject()) {
            JsonObject saved = json.getAsJsonObject("gameDefaults");
            migrateLegacyEconomyProducts(saved);
            fillMissing(saved, standard);
            if (!saved.has("economy")) {
                saved.add("economy", GSON.toJsonTree(net.methanium.veiled.game.items.economy.EconomyConfig.defaults()));
            } else if (saved.get("economy").isJsonObject()) {
                fillMissing(saved.getAsJsonObject("economy"), economyDefaults);
            }
            if (schema <= 4) migrateHistoricalPrices(saved);
        }
        return GSON.fromJson(json, MapDefinition.class);
    }

    private static int exactInt(JsonObject json, String field) {
        try {
            return Math.toIntExact(StrictJson.integer(json, field));
        } catch (IOException | ArithmeticException invalid) {
            throw new com.google.gson.JsonParseException("Invalid integer: " + field, invalid);
        }
    }

    private static void migrateLegacyEconomyProducts(JsonObject gameDefaults) {
        if (!gameDefaults.has("economy") || !gameDefaults.get("economy").isJsonObject()) return;
        JsonObject economy = gameDefaults.getAsJsonObject("economy");
        if (!economy.has("products") || !economy.get("products").isJsonObject()) return;
        JsonObject products = economy.getAsJsonObject("products");
        if (products.entrySet().stream().noneMatch(entry -> entry.getValue().isJsonObject()
                && entry.getValue().getAsJsonObject().has("price"))) return;

        for (var entry : new ArrayList<>(products.entrySet())) {
            if (!entry.getValue().isJsonObject()) continue;
            JsonObject product = entry.getValue().getAsJsonObject();
            if (!product.has("price") || !product.has("stockPolicy")) continue;
            JsonObject migrated = new JsonObject();
            String id = product.has("id") ? product.get("id").getAsString() : entry.getKey();
            migrated.addProperty("id", id);
            migrated.add("definitionId", product.get("definitionId"));
            migrated.add("kind", product.get("kind"));
            JsonObject price = new JsonObject();
            if (product.get("price").isJsonPrimitive()) {
                price.addProperty("amount", exactInt(product, "price"));
            } else {
                price = product.getAsJsonObject("price").deepCopy();
            }
            migrated.add("pricePolicy", price);

            JsonObject oldStock = product.getAsJsonObject("stockPolicy");
            JsonObject stock = new JsonObject();
            stock.addProperty("baseInitial", exactInt(oldStock, "initialStock"));
            stock.addProperty("extraPerPlayerBlock", 0);
            stock.addProperty("playersPerBlock", 1);
            stock.addProperty("maximumStock", exactInt(oldStock, "maximumStock"));
            stock.addProperty("minimumRestock", exactInt(oldStock, "minimumRestock"));
            stock.addProperty("maximumRestock", exactInt(oldStock, "maximumRestock"));
            stock.addProperty("restockEveryDays", 1);
            migrated.add("stockPolicy", stock);

            String kind = product.get("kind").getAsString().toLowerCase(java.util.Locale.ROOT);
            String group = switch (kind) {
                case "notebook", "seal", "document_folder" -> "documents";
                case "camera", "film_bw", "film_color" -> "photography";
                case "lens" -> "lenses";
                case "camera_case" -> "camera_accessories";
                case "crowbar", "lockpick" -> "tools";
                case "lantern" -> "lighting";
                default -> "investigation";
            };
            migrated.addProperty("offerGroup", group);
            boolean alwaysOffered = false;
            JsonObject offerPolicy = product.has("offerPolicy") && product.get("offerPolicy").isJsonObject()
                ? product.getAsJsonObject("offerPolicy") : null;
            if (offerPolicy != null && offerPolicy.has("alwaysOffered")
                    && offerPolicy.get("alwaysOffered").isJsonArray()) {
                for (var offered : offerPolicy.getAsJsonArray("alwaysOffered")) {
                    if (offered.isJsonPrimitive() && offered.getAsString().equals(product.get("kind").getAsString())) {
                        alwaysOffered = true;
                        break;
                    }
                }
            }
            migrated.addProperty("alwaysOffered", alwaysOffered);
            migrated.addProperty("variantWeight", 1);
            migrated.addProperty("maxPerBuyerPerDay", 1);
            products.add(entry.getKey(), migrated);
        }
    }

    private static void fillMissing(JsonObject target, JsonObject defaults) {
        for (var entry : defaults.entrySet()) {
            String key = entry.getKey();
            var fallback = entry.getValue();
            if (!target.has(key)) {
                target.add(key, fallback.deepCopy());
                continue;
            }
            var existing = target.get(key);
            if (existing.isJsonObject() && fallback.isJsonObject()) {
                fillMissing(existing.getAsJsonObject(), fallback.getAsJsonObject());
            }
        }
    }

    private static void migrateHistoricalPrices(JsonObject gameDefaults) {
        var economy = gameDefaults.getAsJsonObject("economy");
        if (economy == null || !economy.has("products") || !economy.get("products").isJsonObject()) return;
        for (var value : economy.getAsJsonObject("products").entrySet()) {
            if (value.getValue().isJsonObject()) migrateFixedPrice(value.getValue().getAsJsonObject());
        }
    }

    private static void migrateFixedPrice(JsonObject product) {
        if (!product.has("price") || !product.get("price").isJsonObject()) return;
        JsonObject price = product.getAsJsonObject("price");
        if (!price.has("type") && price.has("amount")) price.addProperty("type", "fixed");
    }

    public void save(
        MapDefinition map
    ) throws IOException {
        requireWritable();
        var report = validation.validateDefinition(map);
        if (!report.valid()) throw new MapStorageException(MapStorageException.Kind.INVALID_CONTENT, map.id(), null, report.issues(), null);
        write(map, "map.json");
        // The atomic metadata rename has committed. Draft cleanup must not turn that into a failed save.
        try { Files.deleteIfExists(directory.resolve(map.id()).resolve("draft.json")); }
        catch (IOException cleanup) {
            Veiled.LOGGER.warn("Map {} committed, but obsolete draft cleanup failed", map.id(), cleanup);
        }
    }

    public void saveDraft(MapDefinition map) throws IOException {
        requireWritable();
        requireDraftStructure(map);
        write(map, "draft.json");
    }

    /** Recovery must inspect disk, even if a post-rename failure left the repository cache stale. */
    public List<MapDefinition> persistedDefinitions(String id) throws IOException {
        return persistedDefinitions(id, null);
    }

    private List<MapDefinition> persistedDefinitions(String id, java.util.IdentityHashMap<MapDefinition, CartographyReadLease> backings)
            throws IOException {
        MapIds.require(id);
        var definitions = new ArrayList<MapDefinition>();
        for (String filename : List.of("map.json", "draft.json")) {
            Path file = directory.resolve(id).resolve(filename);
            try { Files.readAttributes(file, java.nio.file.attribute.BasicFileAttributes.class); }
            catch (java.nio.file.NoSuchFileException missing) { continue; }
            var definition = backings == null ? readMap(directory.resolve(id), filename)
                : readOwnedMap(directory.resolve(id), filename, backings);
            if (filename.equals("draft.json")) requireDraftStructure(definition);
            else if (!validation.validateDefinition(definition).valid()) {
                throw new IOException("Invalid committed map metadata: " + file);
            }
            definitions.add(definition);
        }
        return List.copyOf(definitions);
    }

    boolean matchesPersistedDefinition(MapDefinition expected) throws IOException {
        var backings = new java.util.IdentityHashMap<MapDefinition, CartographyReadLease>();
        try {
            return persistedDefinitions(expected.id(), backings).stream().anyMatch(expected::equals);
        } finally {
            backings.values().forEach(CartographyReadLease::retire);
        }
    }

    public List<PersistedMapIdentity> persistedIdentities(String id) throws IOException {
        if (id == null || !id.matches("[a-z0-9_-]+")) throw new IllegalArgumentException("Invalid map ID");
        List<PersistedMapIdentity> identities = new ArrayList<>();
        for (String filename : List.of("map.json", "draft.json")) {
            Path file = directory.resolve(id).resolve(filename);
            if (!Files.isRegularFile(file)) continue;
            JsonObject json;
            try {
                json = StrictJson.read(file, MAX_DOCUMENT_BYTES);
            } catch (RuntimeException failure) {
                throw new IOException("Cannot inspect map identity in " + file, failure);
            }
            if (!json.has("id") || !json.get("id").isJsonPrimitive()
                    || !json.getAsJsonPrimitive("id").isString() || !id.equals(json.get("id").getAsString())
                    || !json.has("worldTemplateId") || !json.get("worldTemplateId").isJsonPrimitive()
                    || !json.getAsJsonPrimitive("worldTemplateId").isString()) {
                throw new IOException("Incomplete or mismatched map identity in " + file);
            }
            long revision = StrictJson.integer(json, "revision");
            long artifactRevision = json.has("artifactRevision") ? StrictJson.integer(json, "artifactRevision") : revision;
            if (revision < 1 || artifactRevision < 1) throw new IOException("Invalid persisted map revision in " + file);
            identities.add(new PersistedMapIdentity(id, json.get("worldTemplateId").getAsString(), revision, artifactRevision, filename));
        }
        return List.copyOf(identities);
    }

    private static void requireDraftStructure(MapDefinition map) {
        if (!MapIds.valid(map.id())
                || map.schemaVersion() != MapDefinition.CURRENT_SCHEMA
                || map.worldTemplateId() == null || !map.worldTemplateId().matches("[a-z0-9_-]+")
                || map.revision() < 1 || map.playArea() == null || map.verticalBounds() == null) {
            throw new IllegalArgumentException("Invalid map draft structure");
        }
        if (map.kind() == MapKind.MATCH) {
            net.methanium.veiled.config.validation.GameConfigValidator.validate(map.gameDefaults());
        }
    }

    private void write(MapDefinition map, String filename) throws IOException {
        net.methanium.veiled.infrastructure.world.storage.DurableFiles.createDirectories(
            directory
        );

        Path mapDirectory = directory.resolve(map.id());
        net.methanium.veiled.infrastructure.world.storage.DurableFiles.createDirectories(mapDirectory);
        Path target = mapDirectory.resolve(filename);

        Path temp =
            mapDirectory.resolve(filename + ".tmp");

        var reference = MapCartographyFiles.install(map, mapDirectory);
        Files.writeString(
            temp,
            GSON.toJson(MapCartographyFiles.metadata(map, reference)),
            StandardCharsets.UTF_8
        );

        net.methanium.veiled.infrastructure.world.storage.DurableFiles.replace(temp, target);
    }

    public LoadedMaps loadAll() throws IOException {
        return loadAll(null);
    }

    LoadedMaps loadOwnedDrafts() throws IOException {
        var backings = new java.util.IdentityHashMap<MapDefinition, CartographyReadLease>();
        try {
            return loadAll(backings);
        } catch (IOException | RuntimeException | Error failure) {
            backings.values().forEach(CartographyReadLease::retire);
            throw failure;
        }
    }

    private LoadedMaps loadAll(java.util.IdentityHashMap<MapDefinition, CartographyReadLease> draftBackings) throws IOException {
        if (!readOnly) Files.createDirectories(directory);
        else if (!Files.isDirectory(directory)) throw new IOException("Missing installed map directory");

        try (var stream = Files.list(directory)) {
            List<MapDefinition> maps = new ArrayList<>();
            List<MapDefinition> legacy = new ArrayList<>();
            List<MapDefinition> drafts = new ArrayList<>();
            List<MapLoadProblem> problems = new ArrayList<>();
            for (Path path : stream.filter(Files::isDirectory).sorted().toList()) {
                Path draftFile = path.resolve("draft.json");
                if (Files.isRegularFile(draftFile)) {
                    MapDefinition parsedDraft = null;
                    try {
                        parsedDraft = draftBackings == null ? readMap(path, "draft.json") : readOwnedMap(path, "draft.json", draftBackings);
                        requireDraftStructure(parsedDraft);
                        drafts.add(parsedDraft);
                    } catch (IOException | RuntimeException exception) {
                        problems.add(new MapLoadProblem(path.getFileName().toString(), "draft.json", draftFile,
                            parsedDraft, List.of(), exception.toString()));
                        Veiled.LOGGER.warn("Map draft could not be loaded: {}", draftFile, exception);
                    }
                }
                Path file = path.resolve("map.json");
                if (!Files.isRegularFile(file)) continue;
                MapDefinition parsed = null;
                try {
                    parsed = readMap(path, "map.json");
                    MapDefinition map = parsed;
                    if (MapDefinitionMigration.isLegacyWorldReference(map)) {
                        legacy.add(map);
                        Veiled.LOGGER.warn("Loaded legacy map {} schema {}; migration required", map.id(), map.schemaVersion());
                        continue;
                    }
                    var report = validation.validateDefinition(map);
                    // Older maps remain editable, but match validation requires an explicit meeting area.
                    boolean editable = report.issues().stream().noneMatch(issue ->
                        issue.severity() == IssueSeverity.ERROR
                            && !issue.code().equals("map.meeting_area.missing"));
                    if (editable) maps.add(map);
                    else {
                        problems.add(new MapLoadProblem(map.id(), "map.json", file, map, report.issues(),
                            "Definition validation failed"));
                        Veiled.LOGGER.warn("Map metadata failed validation: {}: {}", file, report.issues());
                    }
                } catch (IOException | RuntimeException exception) {
                    problems.add(new MapLoadProblem(path.getFileName().toString(), "map.json", file,
                        parsed, List.of(), exception.toString()));
                    Veiled.LOGGER.warn("Map metadata could not be loaded: {}", file, exception);
                }
            }
            return new LoadedMaps(List.copyOf(maps), List.copyOf(legacy), List.copyOf(drafts), List.copyOf(problems),
                draftBackings == null ? java.util.Map.of() : java.util.Collections.unmodifiableMap(draftBackings));
        }
    }

    public void delete(String id) throws IOException {
        requireWritable();
        if (!id.matches("[a-z0-9_-]+")) throw new IllegalArgumentException("Invalid map ID");
        Path mapDirectory = directory.resolve(id);
        Files.deleteIfExists(mapDirectory.resolve("map.json"));
        Files.deleteIfExists(mapDirectory.resolve("map.json.tmp"));
        Files.deleteIfExists(mapDirectory.resolve("draft.json"));
        Files.deleteIfExists(mapDirectory.resolve("draft.json.tmp"));
        net.methanium.veiled.infrastructure.world.storage.FileTreeOps.deleteTree(mapDirectory.resolve("cartography"));
        if (Files.isDirectory(mapDirectory)) {
            try (var entries = Files.list(mapDirectory)) {
                if (entries.findAny().isEmpty()) Files.delete(mapDirectory);
            }
        }
    }

    public void quarantineDelete(String id, String quarantineId) throws IOException {
        requireWritable();
        if (id == null || !id.matches("[a-z0-9_-]+") || quarantineId == null
                || !quarantineId.matches("[a-f0-9-]+")) throw new IllegalArgumentException("Invalid map deletion identity");
        Path source = directory.resolve(id);
        Path recovery = directory.resolveSibling("map-recovery").resolve("deletions").resolve(quarantineId);
        Path target = recovery.resolve(id);
        if (Files.exists(target) && !Files.exists(source)) return;
        if (!Files.isDirectory(source)) throw new IOException("Map metadata directory is missing: " + source);
        if (Files.exists(target)) throw new IOException("Map deletion quarantine already exists: " + target);
        net.methanium.veiled.infrastructure.world.storage.DurableFiles.createDirectories(recovery);
        try {
            Files.move(source, target, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException unsupported) {
            Files.move(source, target);
        }
        net.methanium.veiled.infrastructure.world.storage.DurableFiles.forceDirectory(directory);
        net.methanium.veiled.infrastructure.world.storage.DurableFiles.forceDirectory(recovery);
    }

    public boolean metadataDirectoryExists(String id) {
        return Files.isDirectory(directory.resolve(id));
    }

    public boolean deletionQuarantineExists(String id, String quarantineId) {
        if (quarantineId == null || !quarantineId.matches("[a-f0-9-]+")) return false;
        return Files.isDirectory(directory.resolveSibling("map-recovery").resolve("deletions")
            .resolve(quarantineId).resolve(id));
    }

    private Path deletionQuarantine(String quarantineId) {
        return directory.resolveSibling("map-recovery").resolve("deletions").resolve(quarantineId);
    }

    boolean checkedDeletionMetadataExists(String id) throws IOException {
        return checkedDirectoryExists(directory.resolve(id));
    }

    boolean checkedDeletionQuarantineExists(String id, String quarantineId) throws IOException {
        return checkedDirectoryExists(deletionQuarantine(quarantineId).resolve(id));
    }

    void confirmDeletionMove(String quarantineId) throws IOException {
        net.methanium.veiled.infrastructure.world.storage.DurableFiles.forceDirectory(directory);
        net.methanium.veiled.infrastructure.world.storage.DurableFiles.forceDirectory(deletionQuarantine(quarantineId));
    }

    private static boolean checkedDirectoryExists(Path path) throws IOException {
        try {
            var attributes = Files.readAttributes(path, java.nio.file.attribute.BasicFileAttributes.class,
                java.nio.file.LinkOption.NOFOLLOW_LINKS);
            if (!attributes.isDirectory()) throw new IOException("Unexpected file at " + path);
            return true;
        } catch (java.nio.file.NoSuchFileException absent) {
            return false;
        }
    }

    public void removeDeletionQuarantine(String id, String quarantineId) throws IOException {
        requireWritable();
        if (quarantineId == null || !quarantineId.matches("[a-f0-9-]+")) return;
        Path recovery = deletionQuarantine(quarantineId);
        Path target = recovery.resolve(id);
        if (checkedDirectoryExists(target)) {
            net.methanium.veiled.infrastructure.world.storage.FileTreeOps.deleteTree(target);
        }
        if (checkedDirectoryExists(recovery)) {
            net.methanium.veiled.infrastructure.world.storage.DurableFiles.forceDirectory(recovery);
        }
    }

    public static MapDefinition decodeInstalled(JsonObject json) throws IOException {
        if (MapCartographyFiles.reference(json) != null) throw new IOException("Map cartography archive path required");
        return decodeInstalledMetadata(json);
    }

    private static MapDefinition decodeInstalledMetadata(JsonObject json) throws IOException {
        long schema = StrictJson.integer(json, "schemaVersion");
        if (!MapDefinition.supportsInstalledSchema(schema) || StrictJson.integer(json, "artifactRevision") <= 0) {
            throw new IOException("Unsupported installed map metadata");
        }
        if (json.has("kind") && MapKind.LOBBY.name().equals(json.get("kind").getAsString())) {
            return decodeLobby(json, schema);
        }
        if (schema == MapDefinition.HISTORICAL_SCHEMA) {
            json = json.deepCopy();
            json.addProperty("schemaVersion", MapDefinition.CURRENT_SCHEMA);
            json.add("paths", GSON.toJsonTree(PathNetworkDefinition.EMPTY));
        } else if (schema == MapDefinition.PATH_SOURCE_SCHEMA) {
            json = json.deepCopy();
            projectHistoricalPaths(json);
            json.addProperty("schemaVersion", MapDefinition.CURRENT_SCHEMA);
        } else {
            requireCurrentPaths(json.get("paths"));
        }
        return GSON.fromJson(json, MapDefinition.class);
    }

    private static void projectHistoricalPaths(JsonObject json) {
        json.add("paths", GSON.toJsonTree(historicalPaths(json.get("paths"))));
    }

    private static MapDefinition decodeLobby(JsonObject json, long schema) throws IOException {
        if (schema == MapDefinition.HISTORICAL_SCHEMA) return LobbyMapReader.editable(json, PathNetworkDefinition.EMPTY);

        var common = json.deepCopy();
        var source = common.remove("paths");
        var paths = schema == MapDefinition.PATH_SOURCE_SCHEMA ? historicalPaths(source)
            : GSON.fromJson(requireCurrentPaths(source), PathNetworkDefinition.class);
        return LobbyMapReader.editable(common, paths);
    }

    private static PathNetworkDefinition historicalPaths(com.google.gson.JsonElement source) {
        if (source == null || !source.isJsonObject()) throw new com.google.gson.JsonParseException("Missing historical paths");
        var paths = source.getAsJsonObject();
        if (!paths.keySet().equals(java.util.Set.of("points", "links")))
            throw new com.google.gson.JsonParseException("Invalid historical path fields");
        for (var entry : paths.getAsJsonArray("points")) {
            var point = entry.getAsJsonObject();
            for (var name : java.util.List.of("x", "y", "z")) {
                var coordinate = point.get(name);
                if (coordinate == null || !coordinate.isJsonPrimitive() || !coordinate.getAsJsonPrimitive().isNumber())
                    throw new com.google.gson.JsonParseException("Invalid historical path coordinate " + name);
            }
        }
        return GSON.fromJson(paths, PathSourceV1.class).runtimeProjection();
    }

    private static JsonObject requireCurrentPaths(com.google.gson.JsonElement source) {
        if (source == null || !source.isJsonObject() || !source.getAsJsonObject().has("destinationBindings"))
            throw new com.google.gson.JsonParseException("Current path source requires destination bindings");
        return source.getAsJsonObject();
    }

    private MapDefinition readOwnedMap(Path directory, String file, java.util.IdentityHashMap<MapDefinition, CartographyReadLease> backings)
            throws IOException {
        var json = StrictJson.read(directory.resolve(file), MAX_DOCUMENT_BYTES);
        var reference = MapCartographyFiles.reference(json);
        var metadata = decodeMetadata(json, directory.getFileName().toString(), readOnly);
        if (reference == null) return metadata;

        var backing = MapCartographyFiles.open(metadata, reference, directory);
        try {
            var definition = metadata.withCartography(backing.document());
            backings.put(definition, backing);
            return definition;
        } catch (RuntimeException | Error failure) {
            backing.retire();
            throw failure;
        }
    }

    private MapDefinition readMap(Path mapDirectory, String filename) throws IOException {
        Path mapFile = mapDirectory.resolve(filename);
        if (!Files.isRegularFile(mapFile)) throw new IllegalArgumentException("Missing map.json");
        return decodeSource(StrictJson.read(mapFile, MAX_DOCUMENT_BYTES), mapDirectory.getFileName().toString(),
            readOnly, mapDirectory);
    }

    static MapDefinition decodeSource(JsonObject json, String directoryId, boolean installed) throws IOException {
        return decodeSource(json, directoryId, installed, null);
    }

    public static MapDefinition decodeSource(JsonObject json, String directoryId, boolean installed, Path directory)
            throws IOException {
        var reference = MapCartographyFiles.reference(json);
        if (reference != null && directory == null) throw new IOException("Map cartography archive path required");
        return MapCartographyFiles.resolve(decodeMetadata(json, directoryId, installed), reference, directory);
    }

    public record OpenedSource(MapDefinition metadata, CartographyReadLease cartography,
            java.util.concurrent.CompletableFuture<Void> firstReleaseAttempt) {
        public MapDefinition definition() { return metadata.withCartography(cartography.document()); }
        @Override public java.util.concurrent.CompletableFuture<Void> firstReleaseAttempt() { return firstReleaseAttempt.copy(); }
    }

    public static OpenedSource openSource(JsonObject json, String directoryId, boolean installed, Path directory,
            java.util.function.Consumer<java.util.concurrent.CompletableFuture<Void>> failedOpenRelease) throws IOException {
        var reference = MapCartographyFiles.reference(json);
        if (reference != null && directory == null) throw new IOException("Map cartography archive path required");
        return MapCartographyFiles.openSource(decodeMetadata(json, directoryId, installed), reference, directory, failedOpenRelease);
    }

    public static MapDefinition decodeMetadata(JsonObject json, String directoryId, boolean installed) throws IOException {
        if (MapCartographyFiles.reference(json) != null) {
            json = json.deepCopy();
            json.addProperty("schemaVersion", MapDefinition.CURRENT_SCHEMA);
            json.remove(CartographyArchiveRef.FIELD);
        }
        MapDefinition map = installed ? decodeInstalledMetadata(json) : migrate(json);
        if (!directoryId.equals(map.id())) throw new IllegalArgumentException(
            "Map ID '" + map.id() + "' does not match directory '" + directoryId + "'");
        return map;
    }
}
