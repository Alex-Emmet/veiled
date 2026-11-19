package net.methanium.veiled.game.mechanics.meeting.voting.state;

@FunctionalInterface
public interface VoteModifierSnapshot {
    EffectiveVoteState modify(EffectiveVoteState input, VoteEvaluationContext context);
    default String id() { return "unspecified"; }
    default VoteChangeCause explainChange(EffectiveVoteState before, EffectiveVoteState after, VoteEvaluationContext context) {
        return new VoteChangeCause(id(), null, null, null);
    }

    static VoteModifierSnapshot named(String id, VoteModifierSnapshot snapshot) {
        if (snapshot instanceof FirstYesVoteRule) return snapshot;
        return new VoteModifierSnapshot() {
            @Override public String id() { return id; }
            @Override public EffectiveVoteState modify(EffectiveVoteState input, VoteEvaluationContext context) {
                return snapshot.modify(input, context);
            }
            @Override public VoteChangeCause explainChange(EffectiveVoteState before, EffectiveVoteState after,
                    VoteEvaluationContext context) {
                VoteChangeCause cause = snapshot.explainChange(before, after, context);
                return cause.reasonId().equals("unspecified") ? new VoteChangeCause(id, cause.sourcePlayer(),
                    cause.sourceRoleId(), cause.sourceAbilityId()) : cause;
            }
        };
    }

    static VoteModifierSnapshot identity() {
        return (input, context) -> input;
    }
}
