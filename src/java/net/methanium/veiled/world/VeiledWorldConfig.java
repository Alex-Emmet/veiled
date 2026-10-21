package net.methanium.veiled.world;

import net.methanium.veiled.map.PositionRegion;

public record VeiledWorldConfig(String lobbyLevelId, PositionRegion lobbySpawn, String newMapStemId,
        net.methanium.veiled.acoustic.AcousticCompilationBudget acousticBudget, PreparationTimeouts preparationTimeouts,
        net.methanium.veiled.acoustic.AcousticScanMode acousticScanMode, PreparationLimits preparationLimits,
        boolean navigationGraphSharing) {
    public VeiledWorldConfig(String lobbyLevelId, PositionRegion lobbySpawn, String newMapStemId,
            net.methanium.veiled.acoustic.AcousticCompilationBudget acousticBudget, PreparationTimeouts timeouts,
            net.methanium.veiled.acoustic.AcousticScanMode mode, PreparationLimits limits) {
        this(lobbyLevelId, lobbySpawn, newMapStemId, acousticBudget, timeouts, mode, limits, true);
    }
    public static final int DEFAULT_SCAN_CELLS = 10_000;
    public static final long DEFAULT_SCAN_NANOS = 10_000_000;
    public static final PreparationTimeouts DEFAULT_TIMEOUTS = new PreparationTimeouts(120000, 120000, 600000, 60000);

    public VeiledWorldConfig(String lobbyLevelId, PositionRegion lobbySpawn, String newMapStemId,
            net.methanium.veiled.acoustic.AcousticCompilationBudget acousticBudget, PreparationTimeouts preparationTimeouts,
            net.methanium.veiled.acoustic.AcousticScanMode mode) {
        this(lobbyLevelId, lobbySpawn, newMapStemId, acousticBudget, preparationTimeouts, mode, PreparationLimits.DEFAULT);
    }

    public VeiledWorldConfig(String lobbyLevelId, PositionRegion lobbySpawn, String newMapStemId,
            net.methanium.veiled.acoustic.AcousticCompilationBudget acousticBudget, PreparationTimeouts preparationTimeouts) {
        this(lobbyLevelId, lobbySpawn, newMapStemId, acousticBudget, preparationTimeouts,
            net.methanium.veiled.acoustic.AcousticScanMode.BUDGETED);
    }

    public VeiledWorldConfig(String lobbyLevelId, PositionRegion lobbySpawn, String newMapStemId,
            net.methanium.veiled.acoustic.AcousticCompilationBudget acousticBudget) {
        this(lobbyLevelId, lobbySpawn, newMapStemId, acousticBudget, DEFAULT_TIMEOUTS);
    }

    public VeiledWorldConfig(String lobbyLevelId, PositionRegion lobbySpawn, String newMapStemId) {
        this(lobbyLevelId, lobbySpawn, newMapStemId, new net.methanium.veiled.acoustic.AcousticCompilationBudget(
            DEFAULT_SCAN_CELLS, DEFAULT_SCAN_NANOS));
    }
}
