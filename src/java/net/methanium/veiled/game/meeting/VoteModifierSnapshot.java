package net.methanium.veiled.game.meeting;

@FunctionalInterface
public interface VoteModifierSnapshot {
    EffectiveVoteState modify(EffectiveVoteState input, VoteEvaluationContext context);
    default String id() { return "unspecified"; }

    static VoteModifierSnapshot named(String id, VoteModifierSnapshot snapshot) {
        if (snapshot instanceof FirstYesVoteRule) return snapshot;
        return new VoteModifierSnapshot() {
            @Override public String id() { return id; }
            @Override public EffectiveVoteState modify(EffectiveVoteState input, VoteEvaluationContext context) {
                return snapshot.modify(input, context);
            }
        };
    }

    static VoteModifierSnapshot identity() {
        return (input, context) -> input;
    }
}
