package net.methanium.veiled.game.history.meeting;

import net.methanium.veiled.game.mechanics.meeting.board.BoardUpdate;

public record BallotCloseRecord(long nominationId, Status status, BoardUpdate boardUpdate) implements net.methanium.veiled.game.history.HistoryFact {
    public enum Status { COMPLETED, INTERRUPTED_BY_MATCH_END }
}
