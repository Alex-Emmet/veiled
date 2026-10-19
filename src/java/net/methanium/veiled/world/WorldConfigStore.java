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
            var scanMode = net.methanium.veiled.acoustic.AcousticScanMode.valueOf(values.getProperty("acousticScanMode", "BUDGETED"));
            var budget = new net.methanium.veiled.acoustic.AcousticCompilationBudget(
                Integer.parseInt(values.getProperty("acousticScanCellsPerTick", Integer.toString(VeiledWorldConfig.DEFAULT_SCAN_CELLS))),
                Long.parseLong(values.getProperty("acousticScanNanosPerTick", Long.toString(VeiledWorldConfig.DEFAULT_SCAN_NANOS))));
            PositionRegion spawn = new PositionRegion(
                Double.parseDouble(values.getProperty("lobbyX", Double.toString(defaultSpawn.x()))),
                Double.parseDouble(values.getProperty("lobbyY", Double.toString(defaultSpawn.y()))),
                Double.parseDouble(values.getProperty("lobbyZ", Double.toString(defaultSpawn.z()))),
                0, 0, 2);
            var defaults = VeiledWorldConfig.DEFAULT_TIMEOUTS;
            var timeouts = new PreparationTimeouts(
                Long.parseLong(values.getProperty("preparationCreateWorldTicks", Long.toString(defaults.createWorldTicks()))),
                Long.parseLong(values.getProperty("preparationChunkLoadTicks", Long.toString(defaults.chunkLoadTicks()))),
                Long.parseLong(values.getProperty("preparationAcousticTicks", Long.toString(defaults.acousticTicks()))),
                Long.parseLong(values.getProperty("preparationSessionTicks", Long.toString(defaults.sessionTicks()))));
            if (!Files.exists(path)) {
                Files.createDirectories(path.getParent());
                values.setProperty("lobbyLevelId", level);
                values.setProperty("newMapStemId", newMapStem);
                values.setProperty("acousticScanCellsPerTick", Integer.toString(budget.maxScanCells()));
                values.setProperty("acousticScanNanosPerTick", Long.toString(budget.scanNanosPerTick()));
                values.setProperty("acousticScanMode", scanMode.name());
                values.setProperty("lobbyX", Double.toString(spawn.x()));
                values.setProperty("lobbyY", Double.toString(spawn.y()));
                values.setProperty("lobbyZ", Double.toString(spawn.z()));
                values.setProperty("preparationCreateWorldTicks", Long.toString(timeouts.createWorldTicks()));
                values.setProperty("preparationChunkLoadTicks", Long.toString(timeouts.chunkLoadTicks()));
                values.setProperty("preparationAcousticTicks", Long.toString(timeouts.acousticTicks()));
                values.setProperty("preparationSessionTicks", Long.toString(timeouts.sessionTicks()));
                try (var writer = Files.newBufferedWriter(path)) {
                    values.store(writer, "Veiled permanent lobby");
                }
            }
            return new VeiledWorldConfig(level, spawn, newMapStem, budget, timeouts, scanMode);
        } catch (IOException | NumberFormatException exception) {
            throw new IllegalStateException("Could not load Veiled world configuration at " + path, exception);
        }
    }
}
