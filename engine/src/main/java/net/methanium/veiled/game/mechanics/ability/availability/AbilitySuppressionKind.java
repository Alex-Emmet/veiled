package net.methanium.veiled.game.mechanics.ability.availability;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.policy.ActionWindow;

public enum AbilitySuppressionKind {
    ACTIVE_NIGHT;

    public boolean matches(AbilityInstance ability) {
        return ability.definition().actionWindow() == ActionWindow.NIGHT
            && ability.definition().trigger() == AbilityTrigger.ACTIVE_NIGHT;
    }
}
