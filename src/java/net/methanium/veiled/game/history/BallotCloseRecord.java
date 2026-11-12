package net.methanium.veiled.game.history;

import net.methanium.veiled.game.meeting.BoardUpdate;

public record BallotCloseRecord(long nominationId, Status status, BoardUpdate boardUpdate) {
    public enum Status { COMPLETED, INTERRUPTED_BY_MATCH_END }
}
