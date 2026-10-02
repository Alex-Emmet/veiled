package net.methanium.veiled.game.history;

import java.util.UUID;

public record ExecutionRecord(int round, long tick, UUID player, RoleSnapshot executedRole, long deathBatchId, Long nominationId) {
    public boolean died() { return deathBatchId >= 0; }
    public ExecutionRecord(int round, long tick, UUID player, RoleSnapshot executedRole, long deathBatchId) {
        this(round, tick, player, executedRole, deathBatchId, null);
    }
    public ExecutionRecord(int round, long tick, UUID player, RoleSnapshot executedRole) {
        this(round, tick, player, executedRole, -1L, null);
    }
    public ExecutionRecord(int round, long tick, UUID player) {
        this(round, tick, player, null, -1L);
    }
}
