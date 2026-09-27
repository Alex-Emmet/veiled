package net.methanium.veiled.server;

public record CommandVisibility(
        boolean waitingOperational,
        boolean canStart,
        boolean canStop,
        boolean pendingCleanup,
        boolean canCleanupMapRuntimes,
        boolean canMigrateMapWorld,
        boolean canForceNight,
        boolean canEnableRole,
        boolean canDisableRole,
        boolean canClearConfig) {}
