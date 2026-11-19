package net.methanium.veiled.game.mechanics.ability.definition;

import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;

import net.methanium.veiled.game.mechanics.action.resolution.ResolutionAccumulator;
import net.methanium.veiled.game.mechanics.action.resolution.ResolutionContext;

@FunctionalInterface
public interface AbilityEffect {
    static AbilityEffect singlePlayerStatus(net.methanium.veiled.game.mechanics.status.StatusDefinition status, int duration) {
        return (context, intent, accumulator) -> {
            var target = (AbilityTarget.PlayerTarget) intent.target();
            accumulator.status(new net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication(intent.actorId(), target.playerId(), status, duration));
            return true;
        };
    }

    boolean resolve(
        ResolutionContext context,
        AbilityIntent intent,
        ResolutionAccumulator accumulator
    );
}