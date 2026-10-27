package net.methanium.veiled.game.meeting;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import net.methanium.veiled.game.GameSession;

public final class VoteResolver {
    public VoteProgress resolveProgress(GameSession session, VoteSession vote) {
        Map<UUID, LockedVote> locked = vote.lockedVotes();
        VoteEvaluationContext context = new VoteEvaluationContext(session, vote.nominee(), locked);
        Map<UUID, EffectiveVoteState> effective = new LinkedHashMap<>();
        for (LockedVote lockedVote : locked.values()) {
            EffectiveVoteState state = lockedVote.baseYes()
                ? EffectiveVoteState.YES : EffectiveVoteState.NO;
            for (VoteModifierSnapshot modifier : lockedVote.modifierSnapshots()) {
                if (modifier instanceof FirstYesVoteRule) continue;
                state = modifier.modify(state, context);
            }
            if (session.participation().devoured(session.player(lockedVote.voter()))) state = EffectiveVoteState.NO;
            if (state == EffectiveVoteState.YES) {
                for (FirstYesVoteRule rule : firstYesRules(lockedVote)) {
                    if (session.voteEffects().consumed(rule)) continue;
                    state = EffectiveVoteState.NO;
                    break;
                }
            }
            effective.put(lockedVote.voter(), state);
        }
        int yesCount = (int) effective.values().stream()
            .filter(value -> value == EffectiveVoteState.YES).count();
        int livingCount = VoteThresholds.livingPlayers(session);
        int requiredCount = VoteThresholds.requiredYes(livingCount);
        return new VoteProgress(effective, yesCount, livingCount, requiredCount, yesCount >= requiredCount);
    }

    public java.util.List<FirstYesVoteRule> consumedBy(GameSession session, VoteSession vote, LockedVote locked) {
        var context = new VoteEvaluationContext(session, vote.nominee(), vote.lockedVotes());
        var state = locked.baseYes() ? EffectiveVoteState.YES : EffectiveVoteState.NO;
        for (var modifier : locked.modifierSnapshots()) {
            if (!(modifier instanceof FirstYesVoteRule)) state = modifier.modify(state, context);
        }
        if (session.participation().devoured(session.player(locked.voter())) || state != EffectiveVoteState.YES)
            return java.util.List.of();
        return firstYesRules(locked).stream().filter(rule -> !session.voteEffects().consumed(rule)).limit(1).toList();
    }

    private java.util.List<FirstYesVoteRule> firstYesRules(LockedVote vote) {
        return vote.modifierSnapshots().stream().filter(FirstYesVoteRule.class::isInstance)
            .map(FirstYesVoteRule.class::cast).sorted(java.util.Comparator.comparingInt(FirstYesVoteRule::priority)
                .thenComparing(FirstYesVoteRule::id)).toList();
    }
}
