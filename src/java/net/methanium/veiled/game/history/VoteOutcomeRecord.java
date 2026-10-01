package net.methanium.veiled.game.history;

import java.util.List;
import java.util.UUID;

public record VoteOutcomeRecord(int round, long nominationId, long tick, UUID nominee,
        List<UUID> shownYes, List<UUID> effectiveYes, int yesVotes, int requiredVotes,
        Integer scoreRequiredForBoard, boolean qualified, int placementScore, boolean thresholdBypassed,
        List<QualificationBlockRecord> qualificationBlocks, VoteBoardRejectionReason rejectionReason) {
    public VoteOutcomeRecord {
        shownYes = List.copyOf(shownYes);
        effectiveYes = List.copyOf(effectiveYes);
        qualificationBlocks = List.copyOf(qualificationBlocks);
    }
}
