package net.methanium.veiled.map.model;

import net.methanium.veiled.config.model.GameConfig;

public final class MapCapacity {
    private MapCapacity() {}

    public static int executionSlots(MapDefinition map, GameConfig config) {
        return Math.min(config.configuredExecutionSlots(), map.executionPositions().size());
    }

    public static boolean supportsPlayers(MapDefinition map, int players) {
        return map.playerSlots().size() >= players;
    }
}
