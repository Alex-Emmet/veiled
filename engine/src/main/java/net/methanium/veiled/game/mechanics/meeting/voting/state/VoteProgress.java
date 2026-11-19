package net.methanium.veiled.game.mechanics.meeting.voting.state;

import java.util.Map;
import java.util.UUID;

public record VoteProgress(Map<UUID, EffectiveVoteState> effectiveVotes, int yesCount, int livingCount,
        int requiredCount, boolean qualified) {
    public VoteProgress {
        effectiveVotes = Map.copyOf(effectiveVotes);
    }

    public static VoteProgress empty() {
        return new VoteProgress(Map.of(), 0, 0, 0, false);
    }

    public boolean effectiveYes(UUID player) {
        return effectiveVotes.get(player) == EffectiveVoteState.YES;
    }
}
