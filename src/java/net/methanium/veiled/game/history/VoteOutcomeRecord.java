package net.methanium.veiled.game.history;

import java.util.List;
import java.util.UUID;

public record VoteOutcomeRecord(long sequence, int round, long tick, UUID nominee,
        List<UUID> shownYes, List<UUID> effectiveYes, int yesVotes, int requiredVotes,
        int qualificationScore, boolean qualified, int placementScore, boolean thresholdBypassed,
        List<UUID> qualificationBlockSources) {
    public VoteOutcomeRecord(long sequence, int round, long tick, UUID nominee, List<UUID> shownYes,
            List<UUID> effectiveYes, int yesVotes, int requiredVotes, int qualificationScore, boolean qualified) {
        this(sequence, round, tick, nominee, shownYes, effectiveYes, yesVotes, requiredVotes,
            qualificationScore, qualified, yesVotes, false, List.of());
    }
    public VoteOutcomeRecord {
        shownYes = List.copyOf(shownYes);
        effectiveYes = List.copyOf(effectiveYes);
        qualificationBlockSources = List.copyOf(qualificationBlockSources);
    }
}
