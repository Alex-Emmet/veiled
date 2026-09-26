package net.methanium.veiled.map;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.AtomicMoveNotSupportedException;
import java.util.List;
import java.util.ArrayList;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import net.methanium.veiled.Veiled;

public final class MapStore {
    public record LoadedMaps(List<MapDefinition> current, List<MapDefinition> legacy) {}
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

    private static MapDefinition migrate(MapDefinition map) {
        if (map == null) throw new IllegalArgumentException("Missing map definition");
        return switch (map.schemaVersion()) {
            case 0, 1 -> map;
            case 2 -> new MapDefinition(MapDefinition.CURRENT_SCHEMA, map.id(), map.displayName(),
                map.worldTemplateId(), map.playArea(), map.daySpawn(), map.playerSlots(),
                map.executionPositions(), net.methanium.veiled.config.GameConfigs.standard(), map.revision());
            case MapDefinition.CURRENT_SCHEMA -> map;
            default -> throw new IllegalArgumentException("Unsupported map schema " + map.schemaVersion());
        };
    }

    public void save(
        MapDefinition map
    ) throws IOException {
        var report = validation.validateDefinition(map);
        if (!report.valid()) throw new IllegalArgumentException("Invalid map: " + report.issues());
        Files.createDirectories(
            directory
        );

        Path mapDirectory = directory.resolve(map.id());
        Files.createDirectories(mapDirectory);
        Path target = mapDirectory.resolve("map.json");

        Path temp =
            mapDirectory.resolve("map.json.tmp");

        Files.writeString(
            temp,
            GSON.toJson(map),
            StandardCharsets.UTF_8
        );

        try {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ignored) {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public LoadedMaps loadAll() throws IOException {
        Files.createDirectories(directory);

        try (var stream = Files.list(directory)) {
            List<MapDefinition> maps = new ArrayList<>();
            List<MapDefinition> legacy = new ArrayList<>();
            for (Path path : stream.filter(Files::isDirectory).sorted().toList()) {
                try {
                    MapDefinition map = readMap(path);
                    if (MapDefinitionMigration.isLegacyWorldReference(map)) {
                        legacy.add(map);
                        Veiled.LOGGER.warn("Loaded legacy map {} schema {}; migration required", map.id(), map.schemaVersion());
                        continue;
                    }
                    var report = validation.validateDefinition(map);
                    if (!report.valid()) Veiled.LOGGER.warn("Rejected map {}: {}", path, report.issues());
                    else maps.add(map);
                } catch (IOException | RuntimeException exception) {
                    Veiled.LOGGER.warn("Rejected map {}: {}", path, exception.getMessage());
                }
            }
            return new LoadedMaps(List.copyOf(maps), List.copyOf(legacy));
        }
    }

    private MapDefinition readMap(Path mapDirectory) throws IOException {
        Path mapFile = mapDirectory.resolve("map.json");
        if (!Files.isRegularFile(mapFile)) throw new IllegalArgumentException("Missing map.json");
        MapDefinition map = migrate(GSON.fromJson(
            Files.readString(mapFile, StandardCharsets.UTF_8), MapDefinition.class));
        String directoryId = mapDirectory.getFileName().toString();
        if (!directoryId.equals(map.id())) throw new IllegalArgumentException(
            "Map ID '" + map.id() + "' does not match directory '" + directoryId + "'");
        return map;
    }
}
