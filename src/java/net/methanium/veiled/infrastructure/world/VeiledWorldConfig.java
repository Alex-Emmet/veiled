package net.methanium.veiled.infrastructure.world;

import net.methanium.veiled.infrastructure.world.preparation.PreparationLimits;
import net.methanium.veiled.infrastructure.world.preparation.PreparationTimeouts;

import net.methanium.veiled.map.model.position.PositionRegion;

public record VeiledWorldConfig(String lobbyLevelId, PositionRegion lobbySpawn, String newMapStemId,
        net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationBudget acousticBudget, PreparationTimeouts preparationTimeouts,
        net.methanium.veiled.infrastructure.acoustic.compilation.AcousticScanMode acousticScanMode, PreparationLimits preparationLimits,
        boolean navigationGraphSharing, net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode navigationPublicationMode,
        net.methanium.veiled.infrastructure.acoustic.runtime.AcousticSearchMode acousticSearchMode, int geometryCacheSections, long artifactRetentionBytes, long shutdownBudgetMillis) {
    public static final long DEFAULT_SHUTDOWN_MILLIS = 30_000;

    public VeiledWorldConfig(String lobbyLevelId, PositionRegion lobbySpawn, String newMapStemId,
            net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationBudget acousticBudget,
            PreparationTimeouts timeouts, net.methanium.veiled.infrastructure.acoustic.compilation.AcousticScanMode mode,
            PreparationLimits limits, boolean sharing,
            net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode publicationMode,
            net.methanium.veiled.infrastructure.acoustic.runtime.AcousticSearchMode searchMode, int geometryCacheSections,
            long artifactRetentionBytes) {
        this(lobbyLevelId, lobbySpawn, newMapStemId, acousticBudget, timeouts, mode, limits, sharing, publicationMode,
            searchMode, geometryCacheSections, artifactRetentionBytes, DEFAULT_SHUTDOWN_MILLIS);
    }

    public VeiledWorldConfig(String lobbyLevelId, PositionRegion lobbySpawn, String newMapStemId,
            net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationBudget acousticBudget, PreparationTimeouts timeouts,
            net.methanium.veiled.infrastructure.acoustic.compilation.AcousticScanMode mode, PreparationLimits limits, boolean sharing,
            net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode publicationMode,
            net.methanium.veiled.infrastructure.acoustic.runtime.AcousticSearchMode searchMode, int geometryCacheSections) {
        this(lobbyLevelId, lobbySpawn, newMapStemId, acousticBudget, timeouts, mode, limits, sharing, publicationMode,
            searchMode, geometryCacheSections, 0);
    }
    public VeiledWorldConfig {
        if (shutdownBudgetMillis <= 0 || shutdownBudgetMillis > net.methanium.veiled.server.lifecycle.ShutdownDeadline.MAX_BUDGET.toMillis()) {
            throw new IllegalArgumentException("Shutdown budget must be between 1 and 300000 ms");
        }
        if (artifactRetentionBytes < 0) throw new IllegalArgumentException("Artifact retention bytes must be nonnegative");
        java.util.Objects.requireNonNull(navigationPublicationMode);
        java.util.Objects.requireNonNull(acousticSearchMode);
        if (geometryCacheSections <= 0) throw new IllegalArgumentException("Geometry cache sections must be positive");
    }
    public VeiledWorldConfig(String lobbyLevelId, PositionRegion lobbySpawn, String newMapStemId,
            net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationBudget acousticBudget, PreparationTimeouts timeouts,
            net.methanium.veiled.infrastructure.acoustic.compilation.AcousticScanMode mode, PreparationLimits limits, boolean sharing,
            net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode publicationMode) {
        this(lobbyLevelId, lobbySpawn, newMapStemId, acousticBudget, timeouts, mode, limits, sharing, publicationMode,
            net.methanium.veiled.infrastructure.acoustic.runtime.AcousticSearchMode.ASYNCHRONOUS_INDEXED, 1024);
    }
    public VeiledWorldConfig(String lobbyLevelId, PositionRegion lobbySpawn, String newMapStemId,
            net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationBudget acousticBudget, PreparationTimeouts timeouts,
            net.methanium.veiled.infrastructure.acoustic.compilation.AcousticScanMode mode, PreparationLimits limits, boolean sharing) {
        this(lobbyLevelId, lobbySpawn, newMapStemId, acousticBudget, timeouts, mode, limits, sharing,
            net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode.REQUIRED);
    }
    public VeiledWorldConfig(String lobbyLevelId, PositionRegion lobbySpawn, String newMapStemId,
            net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationBudget acousticBudget, PreparationTimeouts timeouts,
            net.methanium.veiled.infrastructure.acoustic.compilation.AcousticScanMode mode, PreparationLimits limits) {
        this(lobbyLevelId, lobbySpawn, newMapStemId, acousticBudget, timeouts, mode, limits, true);
    }
    public VeiledWorldConfig withArtifactRetentionBytes(long bytes) {
        return new VeiledWorldConfig(lobbyLevelId, lobbySpawn, newMapStemId, acousticBudget, preparationTimeouts,
            acousticScanMode, preparationLimits, navigationGraphSharing, navigationPublicationMode, acousticSearchMode,
            geometryCacheSections, bytes, shutdownBudgetMillis);
    }
    public static final int DEFAULT_SCAN_CELLS = 65_536;
    public static final long DEFAULT_SCAN_NANOS = 10_000_000;
    public static final PreparationTimeouts DEFAULT_TIMEOUTS = new PreparationTimeouts(120000, 120000, 600000, 60000);

    public VeiledWorldConfig(String lobbyLevelId, PositionRegion lobbySpawn, String newMapStemId,
            net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationBudget acousticBudget, PreparationTimeouts preparationTimeouts,
            net.methanium.veiled.infrastructure.acoustic.compilation.AcousticScanMode mode) {
        this(lobbyLevelId, lobbySpawn, newMapStemId, acousticBudget, preparationTimeouts, mode, PreparationLimits.DEFAULT);
    }

    public VeiledWorldConfig(String lobbyLevelId, PositionRegion lobbySpawn, String newMapStemId,
            net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationBudget acousticBudget, PreparationTimeouts preparationTimeouts) {
        this(lobbyLevelId, lobbySpawn, newMapStemId, acousticBudget, preparationTimeouts,
            net.methanium.veiled.infrastructure.acoustic.compilation.AcousticScanMode.BUDGETED);
    }

    public VeiledWorldConfig(String lobbyLevelId, PositionRegion lobbySpawn, String newMapStemId,
            net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationBudget acousticBudget) {
        this(lobbyLevelId, lobbySpawn, newMapStemId, acousticBudget, DEFAULT_TIMEOUTS);
    }

    public VeiledWorldConfig(String lobbyLevelId, PositionRegion lobbySpawn, String newMapStemId) {
        this(lobbyLevelId, lobbySpawn, newMapStemId, new net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationBudget(
            DEFAULT_SCAN_CELLS, DEFAULT_SCAN_NANOS));
    }
}
