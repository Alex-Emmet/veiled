package net.methanium.veiled.game.meeting;

@FunctionalInterface
public interface VoteModifierSnapshot {
    EffectiveVoteState modify(EffectiveVoteState input, VoteEvaluationContext context);

    static VoteModifierSnapshot identity() {
        return (input, context) -> input;
    }
}
