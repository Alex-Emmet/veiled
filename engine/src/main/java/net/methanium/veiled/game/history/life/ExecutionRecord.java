package net.methanium.veiled.game.history.life;

import net.methanium.veiled.game.history.HistoryFact;
import net.methanium.veiled.game.history.meeting.BallotRef;
import net.methanium.veiled.game.history.role.RoleSnapshot;

import java.util.Objects;
import java.util.UUID;

public record ExecutionRecord(int round, long tick, UUID player, RoleSnapshot executedRole, long deathBatchId,
        ExecutionOrigin origin) implements HistoryFact {
    public ExecutionRecord {
        Objects.requireNonNull(origin);
    }

    public boolean died() { return deathBatchId >= 0; }

    public Long nominationId() {
        return origin.ballot() == null ? null : origin.ballot().nominationId();
    }

    public static ExecutionRecord prevented(int round, long tick, UUID player, RoleSnapshot role, Long nominationId) {
        return preventedWithOrigin(round, tick, player, role,
            new ExecutionOrigin(round, tick, nominationId == null ? null : new BallotRef(round, nominationId)));
    }

    public static ExecutionRecord preventedWithOrigin(
            int round, long tick, UUID player, RoleSnapshot role, ExecutionOrigin origin) {
        return new ExecutionRecord(round, tick, player, role, -1L, origin);
    }

    public static ExecutionRecord successful(int round, long tick, UUID player, RoleSnapshot role,
            long deathBatchId, Long nominationId) {
        return successfulWithOrigin(round, tick, player, role, deathBatchId,
            new ExecutionOrigin(round, tick, nominationId == null ? null : new BallotRef(round, nominationId)));
    }

    public static ExecutionRecord successfulWithOrigin(int round, long tick, UUID player, RoleSnapshot role,
            long deathBatchId, ExecutionOrigin origin) {
        if (deathBatchId < 0) throw new IllegalArgumentException("Successful execution requires a death batch");
        return new ExecutionRecord(round, tick, player, role, deathBatchId, origin);
    }
}
