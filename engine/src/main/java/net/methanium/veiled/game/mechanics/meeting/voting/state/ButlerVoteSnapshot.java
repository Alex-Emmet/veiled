package net.methanium.veiled.game.mechanics.meeting.voting.state;

import java.util.UUID;

public record ButlerVoteSnapshot(UUID master) implements VoteModifierSnapshot {
    @Override public String id() { return "butler_master"; }

    @Override public EffectiveVoteState modify(EffectiveVoteState input, VoteEvaluationContext context) {
        if (input == EffectiveVoteState.NO) return input;
        return switch (context.baseVote(master)) {
            case UNLOCKED -> EffectiveVoteState.PENDING;
            case NO -> EffectiveVoteState.NO;
            case YES -> EffectiveVoteState.YES;
        };
    }

    @Override public VoteChangeCause explainChange(EffectiveVoteState before, EffectiveVoteState after,
            VoteEvaluationContext context) {
        return new VoteChangeCause(after == EffectiveVoteState.PENDING ? "master_unlocked" : "master_without_base_yes",
            master, null, "butler_pick_master");
    }
}
