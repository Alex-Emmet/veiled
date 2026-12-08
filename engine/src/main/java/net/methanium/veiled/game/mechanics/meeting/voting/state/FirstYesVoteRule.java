package net.methanium.veiled.game.mechanics.meeting.voting.state;

import java.util.UUID;
import net.methanium.veiled.game.history.semantics.RuleCommitmentFact;

/** Immutable lock snapshot. Consumption is committed only when the nomination settles. */
public record FirstYesVoteRule(UUID source, UUID affectedVoter, String id, String abilityId,
        int meetingRound, int priority) implements VoteModifierSnapshot, RuleCommitmentFact {
    @Override
    public EffectiveVoteState modify(EffectiveVoteState input, VoteEvaluationContext context) {
        return input;
    }
}
