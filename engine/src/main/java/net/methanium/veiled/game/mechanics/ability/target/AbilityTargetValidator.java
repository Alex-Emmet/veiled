package net.methanium.veiled.game.mechanics.ability.target;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.participant.player.GamePlayer;

public final class AbilityTargetValidator {
    private AbilityTargetValidator() {}

    public static boolean valid(GameSession session, GamePlayer actor, AbilityInstance ability,
            TargetSpec spec, AbilityTarget target) {
        TargetValidationContext context = new TargetValidationContext(session, actor, ability, spec.lifeView());
        return TargetSpecValidator.valid(context, spec, target)
            && ability.definition().targetRule().valid(context, target);
    }

    public static boolean validAtResolution(GameSession session, GamePlayer actor, AbilityInstance ability,
            TargetSpec spec, AbilityTarget target, int selectedRound) {
        var context = new TargetValidationContext(session, actor, ability, spec.lifeView(),
            TargetCheckStage.RESOLUTION, selectedRound);
        return TargetSpecValidator.valid(context, spec, target)
            && ability.definition().targetRule().valid(context, target);
    }

    public static TargetFeasibility beginFeasibility(GameSession session, GamePlayer actor, AbilityInstance ability, TargetSpec spec) {
        return TargetFeasibility.begin(session, actor, ability, spec);
    }

    public static boolean hasLegalTarget(GameSession session, GamePlayer actor, AbilityInstance ability, TargetSpec spec) {
        var search = beginFeasibility(session, actor, ability, spec);
        return search.advance(new net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget(Long.MAX_VALUE))
            == TargetFeasibility.State.YES;
    }
}
