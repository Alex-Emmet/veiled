package net.methanium.veiled.game.mechanics.meeting.board;

public sealed interface BoardUpdate permits BoardUpdate.Rejected, BoardUpdate.Added, BoardUpdate.Replaced {
    enum RejectionReason { NOMINEE_NOT_LIVING, PASSING_THRESHOLD_NOT_MET, QUALIFICATION_BLOCKED,
        ALREADY_ON_BOARD, PLACEMENT_SCORE_TOO_LOW }
    record Rejected(RejectionReason reason, Integer requiredPlacementScore) implements BoardUpdate {}
    record Added(BoardEntry entry) implements BoardUpdate {}
    record Replaced(BoardEntry removed, BoardEntry added) implements BoardUpdate {}
}
