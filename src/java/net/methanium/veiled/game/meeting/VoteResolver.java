package net.methanium.veiled.game.meeting;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.player.GamePlayer;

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
            effective.put(lockedVote.voter(), state);
        }
        int yesCount = (int) effective.values().stream()
            .filter(value -> value == EffectiveVoteState.YES).count();
        int livingCount = (int) session.players().stream().filter(GamePlayer::alive).count();
        int requiredCount = (livingCount + 1) / 2;
        return new VoteProgress(effective, yesCount, livingCount, requiredCount, yesCount >= requiredCount);
    }
}
