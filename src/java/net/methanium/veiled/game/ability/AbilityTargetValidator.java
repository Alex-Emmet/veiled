package net.methanium.veiled.game.ability;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.player.GamePlayer;

public final class AbilityTargetValidator {
    private AbilityTargetValidator() {}

    public static boolean valid(GameSession session, GamePlayer actor, AbilityInstance ability,
            TargetSpec spec, AbilityTarget target) {
        TargetValidationContext context = new TargetValidationContext(session, actor, ability, spec.lifeView());
        return TargetSpecValidator.valid(context, spec, target)
            && ability.definition().targetRule().valid(context, target);
    }
}
