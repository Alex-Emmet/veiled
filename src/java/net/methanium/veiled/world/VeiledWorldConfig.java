package net.methanium.veiled.world;

import net.methanium.veiled.map.PositionRegion;

public record VeiledWorldConfig(String lobbyLevelId, PositionRegion lobbySpawn, String newMapStemId,
        net.methanium.veiled.acoustic.AcousticCompilationBudget acousticBudget) {
    // Conservative starting values; tune these per-server using actual map preparation profiles.
    public static final int DEFAULT_SCAN_CELLS = 4096;
    public static final int DEFAULT_ROOM_CELLS = 8192;

    public VeiledWorldConfig(String lobbyLevelId, PositionRegion lobbySpawn, String newMapStemId) {
        this(lobbyLevelId, lobbySpawn, newMapStemId, new net.methanium.veiled.acoustic.AcousticCompilationBudget(
            DEFAULT_SCAN_CELLS, DEFAULT_ROOM_CELLS));
    }
}
