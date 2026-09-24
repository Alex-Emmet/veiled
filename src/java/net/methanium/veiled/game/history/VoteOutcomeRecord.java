package net.methanium.veiled.game.history;

import java.util.List;
import java.util.UUID;

public record VoteOutcomeRecord(long sequence, int round, long tick, UUID nominee,
        List<UUID> shownYes, List<UUID> effectiveYes, int yesVotes, int requiredVotes,
        int qualificationScore, boolean qualified) {
    public VoteOutcomeRecord {
        shownYes = List.copyOf(shownYes);
        effectiveYes = List.copyOf(effectiveYes);
    }
}
