package net.methanium.veiled.map;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.AtomicMoveNotSupportedException;
import java.util.List;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.logging.Logger;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.map.validation.MapDefinitionValidator;
import net.methanium.veiled.map.validation.MapGeometryValidator;

public final class MapStore {
    private static final Logger LOGGER = Logger.getLogger(MapStore.class.getName());
    private static final Gson GSON =
        new GsonBuilder()
            .setPrettyPrinting()
            .create();
    private static final MapDefinitionValidator VALIDATOR = new MapDefinitionValidator();
    private static final MapGeometryValidator GEOMETRY_VALIDATOR = new MapGeometryValidator();

    private final Path directory =
        FabricLoader.getInstance()
            .getConfigDir()
            .resolve("veiled")
            .resolve("maps");

    public void save(
        MapDefinition map
    ) throws IOException {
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

    public List<MapDefinition> loadAll() throws IOException {
        Files.createDirectories(directory);

        try (var stream = Files.list(directory)) {
            List<MapDefinition> maps = new ArrayList<>();
            Set<String> ids = new HashSet<>();
            stream
                .filter(Files::isDirectory)
                .forEach(path -> {
                    try {
                        Path mapFile = path.resolve("map.json");
                        MapDefinition map = GSON.fromJson(
                            Files.readString(mapFile, StandardCharsets.UTF_8), MapDefinition.class);
                        var definition = VALIDATOR.validate(map);
                        var geometry = GEOMETRY_VALIDATOR.validate(map);
                        if (!definition.valid() || !geometry.valid()) {
                            LOGGER.warning("Rejected map " + path + ": " + definition.issues() + geometry.issues());
                        } else if (!ids.add(map.id())) {
                            LOGGER.warning("Rejected map " + path + ": duplicate map ID '" + map.id() + "'");
                        } else {
                            maps.add(map);
                        }
                    } catch (IOException | RuntimeException exception) {
                        LOGGER.warning("Rejected map " + path + ": " + exception.getMessage());
                    }
                });
            return List.copyOf(maps);
        }
    }
}
