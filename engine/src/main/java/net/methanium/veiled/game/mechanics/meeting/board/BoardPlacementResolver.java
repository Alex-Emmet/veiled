package net.methanium.veiled.game.mechanics.meeting.board;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.meeting.VoteSession;

import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteProgress;

import java.util.ArrayList;

import net.methanium.veiled.game.session.state.GameSession;

public final class BoardPlacementResolver {
    public BoardPlacementResolution resolve(GameSession session, VoteSession vote) {
        VoteProgress progress = vote.progress();
        var effects = vote.nomination().placementEffects();
        boolean bypass = effects.stream().anyMatch(BoardPlacementEffect::bypassOrdinaryThreshold);
        int placementScore = progress.yesCount();
        for (BoardPlacementEffect effect : effects) {
            placementScore = Math.max(placementScore,
                progress.requiredCount() + effect.requiredCountFloorOffset());
        }
        var blocks = new ArrayList<BoardQualificationBlock>();
        for (var owner : session.playersBySeat()) {
            if (owner.role() == null) continue;
            var context = new BoardQualificationContext(session, owner, vote.nomination(), vote, progress);
            for (var binding : owner.role().functionalDefinition().boardQualificationRules()) {
                if (binding.active(session, owner)) binding.modifier().block(context).ifPresent(blocks::add);
            }
        }
        int required = progress.requiredCount() + vote.nomination().additionalRequiredYes();
        return new BoardPlacementResolution(progress.yesCount() >= required, bypass, placementScore, blocks, effects, required);
    }
}
