package net.methanium.veiled.presentation.journal.analysis;

import java.util.Optional;
import java.util.List;
import net.methanium.veiled.game.history.meeting.VoteRecord;
import net.methanium.veiled.game.history.meeting.VoteOutcomeRecord;

final class VoteCounterfactuals {
    private VoteCounterfactuals() {}

    static Optional<Boolean> wouldQualifyWithout(VoteRecord vote, VoteOutcomeRecord outcome) {
        if (!vote.effectiveYes()) return Optional.of(outcome.qualified());
        return wouldQualifyWithout(List.of(vote), outcome);
    }

    static Optional<Boolean> wouldQualifyWithout(List<VoteRecord> votes, VoteOutcomeRecord outcome) {
        if (outcome.thresholdBypassed() || !outcome.qualificationBlocks().isEmpty()
                || outcome.scoreRequiredForBoard() == null) return Optional.empty();
        long removed = votes.stream().filter(VoteRecord::effectiveYes).count();
        return Optional.of(outcome.yesVotes() - removed >= outcome.scoreRequiredForBoard());
    }
}
