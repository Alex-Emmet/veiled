package net.methanium.veiled.infrastructure.world;

import net.methanium.veiled.infrastructure.world.preparation.PreparationLimits;
import net.methanium.veiled.infrastructure.world.preparation.PreparationTimeouts;
import net.methanium.veiled.infrastructure.world.runtime.RuntimeDimensionIds;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import net.methanium.veiled.map.model.position.PositionRegion;
import net.minecraft.server.level.ServerLevel;

public final class WorldConfigStore {
    private WorldConfigStore() {}

    public static VeiledWorldConfig load(Path path, ServerLevel fallback) {
        return load(path, fallback, null);
    }

    public static VeiledWorldConfig load(Path path, ServerLevel fallback, PositionRegion installedSpawn) {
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
            String fallbackId = fallback.dimension().identifier().toString();
            String level = installedSpawn != null ? fallbackId
                : values.getProperty("recoveryLevelId", values.getProperty("lobbyLevelId", fallbackId));
            if (RuntimeDimensionIds.isRuntime(level)) throw new IllegalArgumentException("Recovery destination cannot be disposable");
            String newMapStem = values.getProperty("newMapStemId", "minecraft:overworld");
            var scanMode = net.methanium.veiled.infrastructure.acoustic.compilation.AcousticScanMode.valueOf(values.getProperty("acousticScanMode", "BUDGETED"));
            var budget = new net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationBudget(
                Integer.parseInt(values.getProperty("acousticScanCellsPerTick", Integer.toString(VeiledWorldConfig.DEFAULT_SCAN_CELLS))),
                Long.parseLong(values.getProperty("acousticScanNanosPerTick", Long.toString(VeiledWorldConfig.DEFAULT_SCAN_NANOS))));
            PositionRegion spawn = installedSpawn != null ? installedSpawn : new PositionRegion(
                Double.parseDouble(values.getProperty("recoveryX", values.getProperty("lobbyX", Double.toString(defaultSpawn.x())))),
                Double.parseDouble(values.getProperty("recoveryY", values.getProperty("lobbyY", Double.toString(defaultSpawn.y())))),
                Double.parseDouble(values.getProperty("recoveryZ", values.getProperty("lobbyZ", Double.toString(defaultSpawn.z())))),
                Float.parseFloat(values.getProperty("recoveryYaw", "0")), Float.parseFloat(values.getProperty("recoveryPitch", "0")), 2);
            var defaults = VeiledWorldConfig.DEFAULT_TIMEOUTS;
            var timeouts = new PreparationTimeouts(
                timeout(values, "preparationCreateWorld", defaults.createWorldMillis()),
                timeout(values, "preparationChunkLoad", defaults.chunkLoadMillis()),
                timeout(values, "preparationAcoustic", defaults.acousticMillis()),
                timeout(values, "preparationSession", defaults.sessionMillis()),
                PreparationTimeouts.ActivePhaseClientStallPolicy.valueOf(values.getProperty(
                    "activePhaseClientStallPolicy", defaults.activePhaseClientStallPolicy().name())));
            String workerSetting = values.getProperty("geometryWorkers", "auto");
            int workers = workerSetting.equalsIgnoreCase("auto") ? PreparationLimits.defaultGeometryWorkers()
                : Integer.parseInt(workerSetting);
            String queueSetting = values.getProperty("geometryQueueCapacity", "auto");
            int queueCapacity = queueSetting.equalsIgnoreCase("auto") ? PreparationLimits.defaultGeometryQueueCapacity(workers)
                : Integer.parseInt(queueSetting);
            var limits = new PreparationLimits(Integer.parseInt(values.getProperty("preparationOutstandingChunks", "8")),
                Integer.parseInt(values.getProperty("preparationParticipantsPerTick", "2")),
                Long.parseLong(values.getProperty("preparationParticipantNanosPerTick", "2000000")),
                Integer.parseInt(values.getProperty("preparationBorderBlocksPerTick", "128")),
                Long.parseLong(values.getProperty("preparationBorderNanosPerTick", "2000000")),
                workers, queueCapacity,
                Integer.parseInt(values.getProperty("preparationChunkPageSize", "128")),
                Integer.parseInt(values.getProperty("preparationChunkCandidateBudget", "1024")),
                Integer.parseInt(values.getProperty("preparationChunkAdmittedPages", "1")),
                Integer.parseInt(values.getProperty("preparationChunkSubmissionsPerTick", "32")),
                Integer.parseInt(values.getProperty("preparationChunkCompletionsPerTick", "64")),
                Long.parseLong(values.getProperty("preparationChunkNanosPerTick", "2000000")),
                Integer.parseInt(values.getProperty("preparationChunkReleasesPerTick", "128")),
                Integer.parseInt(values.getProperty("maxEditorWorkspaces", Integer.toString(PreparationLimits.DEFAULT.maxEditorWorkspaces()))),
                Integer.parseInt(values.getProperty("preparationPortalUnitsPerTick", Integer.toString(PreparationLimits.DEFAULT.portalUnitsPerTick()))),
                Long.parseLong(values.getProperty("preparationPortalNanosPerTick", Long.toString(PreparationLimits.DEFAULT.portalNanosPerTick()))),
                Integer.parseInt(values.getProperty("preparationCaptureColumns", "32")));
            net.methanium.veiled.debug.performance.PerformanceRegistry.shared.detailed(
                Boolean.parseBoolean(values.getProperty("performanceDetailedTracing", "false")));
            boolean writeRecovery = installedSpawn == null && (!Files.exists(path) || !values.containsKey("recoveryLevelId"));
            if (writeRecovery) {
                values.setProperty("recoveryLevelId", level);
                values.setProperty("recoveryX", Double.toString(spawn.x()));
                values.setProperty("recoveryY", Double.toString(spawn.y()));
                values.setProperty("recoveryZ", Double.toString(spawn.z()));
                values.setProperty("recoveryYaw", Float.toString(spawn.yaw()));
                values.setProperty("recoveryPitch", Float.toString(spawn.pitch()));
            }
            if (!Files.exists(path)) {
                values.setProperty("newMapStemId", newMapStem);
                values.setProperty("acousticScanCellsPerTick", Integer.toString(budget.maxScanCells()));
                values.setProperty("acousticScanNanosPerTick", Long.toString(budget.scanNanosPerTick()));
                values.setProperty("acousticScanMode", scanMode.name());
                values.setProperty("preparationCreateWorldMillis", Long.toString(timeouts.createWorldMillis()));
                values.setProperty("preparationChunkLoadMillis", Long.toString(timeouts.chunkLoadMillis()));
                values.setProperty("preparationAcousticMillis", Long.toString(timeouts.acousticMillis()));
                values.setProperty("preparationSessionMillis", Long.toString(timeouts.sessionMillis()));
                values.setProperty("activePhaseClientStallPolicy", timeouts.activePhaseClientStallPolicy().name());
                values.setProperty("preparationChunkPageSize", Integer.toString(limits.chunkPageSize()));
                values.setProperty("preparationChunkCandidateBudget", Integer.toString(limits.chunkCandidateBudget()));
                values.setProperty("preparationChunkAdmittedPages", Integer.toString(limits.chunkAdmittedPages()));
                values.setProperty("preparationChunkSubmissionsPerTick", Integer.toString(limits.chunkSubmissionsPerTick()));
                values.setProperty("preparationChunkCompletionsPerTick", Integer.toString(limits.chunkCompletionsPerTick()));
                values.setProperty("preparationChunkNanosPerTick", Long.toString(limits.chunkNanosPerTick()));
                values.setProperty("preparationChunkReleasesPerTick", Integer.toString(limits.chunkReleasesPerTick()));
                values.setProperty("preparationCaptureColumns", Integer.toString(limits.captureColumns()));
                values.setProperty("preparationOutstandingChunks", Integer.toString(limits.outstandingChunks()));
                values.setProperty("preparationParticipantsPerTick", Integer.toString(limits.participantsPerTick()));
                values.setProperty("preparationParticipantNanosPerTick", Long.toString(limits.participantNanosPerTick()));
                values.setProperty("preparationBorderBlocksPerTick", Integer.toString(limits.borderBlocksPerTick()));
                values.setProperty("preparationBorderNanosPerTick", Long.toString(limits.borderNanosPerTick()));
                values.setProperty("preparationPortalUnitsPerTick", Integer.toString(limits.portalUnitsPerTick()));
                values.setProperty("preparationPortalNanosPerTick", Long.toString(limits.portalNanosPerTick()));
                values.setProperty("performanceDetailedTracing", "false");
                values.setProperty("navigationGraphSharing", "true");
                values.setProperty("navigationPublicationMode", "REQUIRED");
                values.setProperty("acousticSearchMode", "ASYNCHRONOUS_INDEXED");
                values.setProperty("geometryCacheSections", "1024");
                values.setProperty("artifactRetentionBytes", "0");
                values.setProperty("geometryWorkers", workerSetting);
                values.setProperty("geometryQueueCapacity", queueSetting);
                values.setProperty("maxEditorWorkspaces", Integer.toString(limits.maxEditorWorkspaces()));
            }
            if (writeRecovery) {
                DurableFiles.createDirectories(path.getParent());
                var staged = path.resolveSibling(path.getFileName() + ".tmp");
                try (var writer = Files.newBufferedWriter(staged)) {
                    values.store(writer, "Veiled world configuration");
                }
                DurableFiles.replace(staged, path);
            }
            return new VeiledWorldConfig(level, spawn, newMapStem, budget, timeouts, scanMode, limits,
                Boolean.parseBoolean(values.getProperty("navigationGraphSharing", "true")),
                net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode.valueOf(values.getProperty("navigationPublicationMode", "REQUIRED")),
                net.methanium.veiled.infrastructure.acoustic.runtime.AcousticSearchMode.valueOf(values.getProperty("acousticSearchMode", "ASYNCHRONOUS_INDEXED")),
                Integer.parseInt(values.getProperty("geometryCacheSections", "1024")),
                Long.parseLong(values.getProperty("artifactRetentionBytes", "0")),
                Long.parseLong(values.getProperty("shutdownBudgetMillis", Long.toString(VeiledWorldConfig.DEFAULT_SHUTDOWN_MILLIS))));
        } catch (IOException | NumberFormatException exception) {
            throw new IllegalStateException("Could not load Veiled world configuration at " + path, exception);
        }
    }

    private static long timeout(Properties values, String key, long fallback) {
        if (values.containsKey(key + "Millis")) return Long.parseLong(values.getProperty(key + "Millis"));
        if (values.containsKey(key + "Ticks")) return Math.multiplyExact(50, Long.parseLong(values.getProperty(key + "Ticks")));
        return fallback;
    }
}
