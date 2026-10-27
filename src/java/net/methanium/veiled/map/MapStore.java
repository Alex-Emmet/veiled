package net.methanium.veiled.map;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.ArrayList;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.methanium.veiled.Veiled;

public final class MapStore {
    public record LoadedMaps(List<MapDefinition> current, List<MapDefinition> legacy, List<MapDefinition> drafts) {}
    private static final Gson GSON =
        new GsonBuilder()
            .setPrettyPrinting()
            .create();
    private final MapValidationService validation;
    private final Path directory;

    public MapStore(Path directory) {
        this(directory, new MapValidationService());
    }

    public MapStore(Path directory, MapValidationService validation) {
        this.directory = java.util.Objects.requireNonNull(directory);
        this.validation = validation;
    }

    private record GameConfigV3(long morningTicks, long freeDayTicks, long meetingPositioningTicks,
            long meetingTicks, long postNominationMinimumTicks, long voterTurnMinTicks, long voterTurnMaxTicks,
            long returnHomeTicks, long nightMinimumTicks, long positionGraceTicks,
            int configuredExecutionSlots, int deadYesVoteLimit, long gameEndTicks,
            long nominationDelayTicks, long executionPositioningTicks, long executionIntervalTicks,
            long nightResolutionPromptTicks, long eventSplashTicks) {}

    private static MapDefinition migrate(JsonObject json) {
        int schema = json.get("schemaVersion").getAsInt();
        if (schema == 3) {
            GameConfigV3 old = GSON.fromJson(json.get("gameDefaults"), GameConfigV3.class);
            var b = net.methanium.veiled.config.GameConfigBuilder.from(
                net.methanium.veiled.config.GameConfigs.standard());
            b.morningTicks = old.morningTicks();
            b.freeDayTicks = old.freeDayTicks();
            b.meetingPositioningTicks = old.meetingPositioningTicks();
            b.meetingTicks = old.meetingTicks();
            b.postNominationMinimumTicks = old.postNominationMinimumTicks();
            b.voterTurnMinTicks = old.voterTurnMinTicks();
            b.voterTurnMaxTicks = old.voterTurnMaxTicks();
            b.voterTurnStepTicks = 5;
            b.returnHomeTicks = old.returnHomeTicks();
            b.nightMinimumTicks = old.nightMinimumTicks();
            b.positionCorrectionGraceTicks = 0;
            b.configuredExecutionSlots = old.configuredExecutionSlots();
            b.deadYesVoteLimit = old.deadYesVoteLimit();
            b.gameEndTicks = old.gameEndTicks();
            b.nominationDelayTicks = old.nominationDelayTicks();
            b.executionPositioningTicks = old.executionPositioningTicks();
            b.executionIntervalTicks = old.executionIntervalTicks();
            b.triggeredPromptTimeoutTicks = old.nightResolutionPromptTicks();
            b.eventSplashTicks = old.eventSplashTicks();
            var config = b.build();
            json.addProperty("schemaVersion", MapDefinition.CURRENT_SCHEMA);
            json.add("gameDefaults", GSON.toJsonTree(config));
        } else if (schema == 2) {
            json.addProperty("schemaVersion", MapDefinition.CURRENT_SCHEMA);
            json.add("gameDefaults", GSON.toJsonTree(net.methanium.veiled.config.GameConfigs.standard()));
        }
        if (json.has("gameDefaults") && json.get("gameDefaults").isJsonObject()) {
            JsonObject defaults = json.getAsJsonObject("gameDefaults");
            JsonObject standard = GSON.toJsonTree(net.methanium.veiled.config.GameConfigs.standard()).getAsJsonObject();
            for (String key : List.of("maxNominationsByPlayer", "maxNominationsOfPlayer",
                    "maxEarlyEndCallsByPlayer", "earlyEndVoteTicks", "defenderVoiceGain", "locatorBarMode",
                    "nominationReturnToSeatsTicks")) {
                if (!defaults.has(key)) defaults.add(key, standard.get(key));
            }
        }
        if (schema >= 2 && schema <= 4) {
            MapDefinition old = GSON.fromJson(json, MapDefinition.class);
            json.add("verticalBounds", GSON.toJsonTree(VerticalPlayBounds.aroundPositions(
                old.daySpawn(), old.meetingArea(), old.playerSlots(), old.executionPositions())));
            json.addProperty("schemaVersion", MapDefinition.CURRENT_SCHEMA);
        }
        return GSON.fromJson(json, MapDefinition.class);
    }

    public void save(
        MapDefinition map
    ) throws IOException {
        var report = validation.validateDefinition(map);
        if (!report.valid()) throw net.methanium.veiled.server.VeiledOperationException.validation("error.veiled.map.publish_blocked", report.issues());
        write(map, "map.json");
        // The atomic metadata rename has committed. Draft cleanup must not turn that into a failed save.
        try { Files.deleteIfExists(directory.resolve(map.id()).resolve("draft.json")); }
        catch (IOException cleanup) {
            Veiled.LOGGER.warn("Map {} committed, but obsolete draft cleanup failed", map.id(), cleanup);
        }
    }

    public void saveDraft(MapDefinition map) throws IOException {
        requireDraftStructure(map);
        write(map, "draft.json");
    }

    /** Recovery must inspect disk, even if a post-rename failure left the repository cache stale. */
    public List<MapDefinition> persistedDefinitions(String id) throws IOException {
        if (id == null || !id.matches("[a-z0-9_-]+")) throw new IllegalArgumentException("Invalid map ID");
        var definitions = new ArrayList<MapDefinition>();
        for (String filename : List.of("map.json", "draft.json")) {
            Path file = directory.resolve(id).resolve(filename);
            try { Files.readAttributes(file, java.nio.file.attribute.BasicFileAttributes.class); }
            catch (java.nio.file.NoSuchFileException missing) { continue; }
            var definition = readMap(directory.resolve(id), filename);
            if (filename.equals("draft.json")) requireDraftStructure(definition);
            else if (!validation.validateDefinition(definition).valid()) {
                throw new IOException("Invalid committed map metadata: " + file);
            }
            definitions.add(definition);
        }
        return List.copyOf(definitions);
    }

    private static void requireDraftStructure(MapDefinition map) {
        if (map.id() == null || !map.id().matches("[a-z0-9_-]+")
                || map.schemaVersion() != MapDefinition.CURRENT_SCHEMA
                || map.worldTemplateId() == null || !map.worldTemplateId().matches("[a-z0-9_-]+")
                || map.revision() < 1 || map.playArea() == null || map.verticalBounds() == null || map.gameDefaults() == null) {
            throw new IllegalArgumentException("Invalid map draft structure");
        }
        net.methanium.veiled.config.GameConfigValidator.validate(map.gameDefaults());
    }

    private void write(MapDefinition map, String filename) throws IOException {
        net.methanium.veiled.world.DurableFiles.createDirectories(
            directory
        );

        Path mapDirectory = directory.resolve(map.id());
        net.methanium.veiled.world.DurableFiles.createDirectories(mapDirectory);
        Path target = mapDirectory.resolve(filename);

        Path temp =
            mapDirectory.resolve(filename + ".tmp");

        Files.writeString(
            temp,
            GSON.toJson(map),
            StandardCharsets.UTF_8
        );

        net.methanium.veiled.world.DurableFiles.replace(temp, target);
    }

    public LoadedMaps loadAll() throws IOException {
        Files.createDirectories(directory);

        try (var stream = Files.list(directory)) {
            List<MapDefinition> maps = new ArrayList<>();
            List<MapDefinition> legacy = new ArrayList<>();
            List<MapDefinition> drafts = new ArrayList<>();
            for (Path path : stream.filter(Files::isDirectory).sorted().toList()) {
                if (Files.isRegularFile(path.resolve("draft.json"))) {
                    try {
                        MapDefinition draft = readMap(path, "draft.json");
                        requireDraftStructure(draft);
                        drafts.add(draft);
                    } catch (IOException | RuntimeException exception) {
                        Veiled.LOGGER.warn("Rejected draft {}: {}", path, exception.getMessage());
                    }
                }
                if (!Files.isRegularFile(path.resolve("map.json"))) continue;
                try {
                    MapDefinition map = readMap(path, "map.json");
                    if (MapDefinitionMigration.isLegacyWorldReference(map)) {
                        legacy.add(map);
                        Veiled.LOGGER.warn("Loaded legacy map {} schema {}; migration required", map.id(), map.schemaVersion());
                        continue;
                    }
                    var report = validation.validateDefinition(map);
                    // Older maps remain editable, but match validation requires an explicit meeting area.
                    boolean editable = report.issues().stream().noneMatch(issue ->
                        issue.severity() == net.methanium.veiled.map.validation.IssueSeverity.ERROR
                            && !issue.code().equals("map.meeting_area.missing"));
                    if (!editable) Veiled.LOGGER.warn("Rejected map {}: {}", path, report.issues());
                    else maps.add(map);
                } catch (IOException | RuntimeException exception) {
                    Veiled.LOGGER.warn("Rejected map {}: {}", path, exception.getMessage());
                }
            }
            return new LoadedMaps(List.copyOf(maps), List.copyOf(legacy), List.copyOf(drafts));
        }
    }

    public void delete(String id) throws IOException {
        if (!id.matches("[a-z0-9_-]+")) throw new IllegalArgumentException("Invalid map ID");
        Path mapDirectory = directory.resolve(id);
        Files.deleteIfExists(mapDirectory.resolve("map.json"));
        Files.deleteIfExists(mapDirectory.resolve("map.json.tmp"));
        Files.deleteIfExists(mapDirectory.resolve("draft.json"));
        Files.deleteIfExists(mapDirectory.resolve("draft.json.tmp"));
        if (Files.isDirectory(mapDirectory)) {
            try (var entries = Files.list(mapDirectory)) {
                if (entries.findAny().isEmpty()) Files.delete(mapDirectory);
            }
        }
    }

    private MapDefinition readMap(Path mapDirectory, String filename) throws IOException {
        Path mapFile = mapDirectory.resolve(filename);
        if (!Files.isRegularFile(mapFile)) throw new IllegalArgumentException("Missing map.json");
        MapDefinition map = migrate(JsonParser.parseString(
            Files.readString(mapFile, StandardCharsets.UTF_8)).getAsJsonObject());
        String directoryId = mapDirectory.getFileName().toString();
        if (!directoryId.equals(map.id())) throw new IllegalArgumentException(
            "Map ID '" + map.id() + "' does not match directory '" + directoryId + "'");
        return map;
    }
}
