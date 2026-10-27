package net.methanium.veiled.game.action;

import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityIntent;

public record AbilityResolution(
    AbilityInstance ability,
    AbilityIntent intent,
    ResolutionAccumulator effects,
    boolean successful,
    Integer selectedRound
) {
    public AbilityResolution(AbilityInstance ability, AbilityIntent intent, ResolutionAccumulator effects, boolean successful) {
        this(ability, intent, effects, successful, null);
    }
}
