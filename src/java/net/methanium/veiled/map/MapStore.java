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

public final class MapStore {
    private static final Logger LOGGER = Logger.getLogger(MapStore.class.getName());
    private static final Gson GSON =
        new GsonBuilder()
            .setPrettyPrinting()
            .create();
    private final MapValidationService validation;

    public MapStore() {
        this(new MapValidationService());
    }

    public MapStore(MapValidationService validation) {
        this.validation = validation;
    }

    private final Path directory =
        FabricLoader.getInstance()
            .getConfigDir()
            .resolve("veiled")
            .resolve("maps");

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
                        var report = validation.validateDefinition(map);
                        if (!report.valid()) {
                            LOGGER.warning("Rejected map " + path + ": " + report.issues());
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
