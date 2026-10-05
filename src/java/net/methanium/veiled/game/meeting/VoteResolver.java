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
                state = modifier.modify(state, context);
            }
            if (session.participation().devoured(session.player(lockedVote.voter()))) state = EffectiveVoteState.NO;
            effective.put(lockedVote.voter(), state);
        }
        int yesCount = (int) effective.values().stream()
            .filter(value -> value == EffectiveVoteState.YES).count();
        int livingCount = VoteThresholds.livingPlayers(session);
        int requiredCount = VoteThresholds.requiredYes(livingCount);
        return new VoteProgress(effective, yesCount, livingCount, requiredCount, yesCount >= requiredCount);
    }
}
