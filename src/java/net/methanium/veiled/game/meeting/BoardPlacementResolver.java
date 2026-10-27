package net.methanium.veiled.game.meeting;

import java.util.ArrayList;

import net.methanium.veiled.game.GameSession;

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
