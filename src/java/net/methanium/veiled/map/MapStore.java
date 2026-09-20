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

        Path target =
            directory.resolve(
                map.id() + ".json"
            );

        Path temp =
            directory.resolve(
                map.id() + ".json.tmp"
            );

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
                .filter(path -> path.getFileName().toString().endsWith(".json"))
                .forEach(path -> {
                    try {
                        MapDefinition map = GSON.fromJson(
                            Files.readString(path, StandardCharsets.UTF_8), MapDefinition.class);
                        if (map == null || map.id() == null || map.id().isBlank()) {
                            LOGGER.warning("Rejected map " + path + ": missing map ID");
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
