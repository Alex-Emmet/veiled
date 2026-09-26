package net.methanium.veiled.game.history;

import java.util.UUID;

public record ExecutionRecord(int round, long tick, UUID player, RoleSnapshot executedRole, long deathBatchId) {
    public ExecutionRecord(int round, long tick, UUID player, RoleSnapshot executedRole) {
        this(round, tick, player, executedRole, -1L);
    }
    public ExecutionRecord(int round, long tick, UUID player) {
        this(round, tick, player, null, -1L);
    }
}
