package net.methanium.veiled.game.ability;

import net.methanium.veiled.game.action.ResolutionAccumulator;
import net.methanium.veiled.game.action.ResolutionContext;

@FunctionalInterface
public interface AbilityEffect {
    boolean resolve(
        ResolutionContext context,
        AbilityIntent intent,
        ResolutionAccumulator accumulator
    );
}