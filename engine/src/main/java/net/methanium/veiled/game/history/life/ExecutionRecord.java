package net.methanium.veiled.game.history.life;

import net.methanium.veiled.game.history.role.RoleSnapshot;

import java.util.UUID;

public record ExecutionRecord(int round, long tick, UUID player, RoleSnapshot executedRole, long deathBatchId, Long nominationId) implements net.methanium.veiled.game.history.HistoryFact {
    public boolean died() { return deathBatchId >= 0; }
    public static ExecutionRecord prevented(int round, long tick, UUID player, RoleSnapshot role, Long nominationId) {
        return new ExecutionRecord(round, tick, player, role, -1L, nominationId);
    }

    public static ExecutionRecord successful(int round, long tick, UUID player, RoleSnapshot role,
            long deathBatchId, Long nominationId) {
        if (deathBatchId < 0) throw new IllegalArgumentException("Successful execution requires a death batch");
        return new ExecutionRecord(round, tick, player, role, deathBatchId, nominationId);
    }
}
