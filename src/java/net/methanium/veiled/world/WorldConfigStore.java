package net.methanium.veiled.world;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import net.methanium.veiled.map.PositionRegion;
import net.minecraft.server.level.ServerLevel;

public final class WorldConfigStore {
    private WorldConfigStore() {}

    public static VeiledWorldConfig load(Path path, ServerLevel fallback) {
        Properties values = new Properties();
        try {
            if (Files.exists(path)) {
                try (var reader = Files.newBufferedReader(path)) { values.load(reader); }
            }
            var block = fallback.getRespawnData().pos();
            PositionRegion defaultSpawn = new PositionRegion(
                block.getX() + 0.5,
                block.getY(),
                block.getZ() + 0.5,
                0, 0, 2);
            String level = values.getProperty("lobbyLevelId", fallback.dimension().identifier().toString());
            String newMapStem = values.getProperty("newMapStemId", "minecraft:overworld");
            PositionRegion spawn = new PositionRegion(
                Double.parseDouble(values.getProperty("lobbyX", Double.toString(defaultSpawn.x()))),
                Double.parseDouble(values.getProperty("lobbyY", Double.toString(defaultSpawn.y()))),
                Double.parseDouble(values.getProperty("lobbyZ", Double.toString(defaultSpawn.z()))),
                0, 0, 2);
            if (!Files.exists(path)) {
                Files.createDirectories(path.getParent());
                values.setProperty("lobbyLevelId", level);
                values.setProperty("newMapStemId", newMapStem);
                values.setProperty("lobbyX", Double.toString(spawn.x()));
                values.setProperty("lobbyY", Double.toString(spawn.y()));
                values.setProperty("lobbyZ", Double.toString(spawn.z()));
                try (var writer = Files.newBufferedWriter(path)) {
                    values.store(writer, "Veiled permanent lobby");
                }
            }
            return new VeiledWorldConfig(level, spawn, newMapStem);
        } catch (IOException | NumberFormatException exception) {
            throw new IllegalStateException("Could not load Veiled world configuration at " + path, exception);
        }
    }
}
