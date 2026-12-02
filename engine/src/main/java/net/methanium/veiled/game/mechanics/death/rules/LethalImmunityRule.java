package net.methanium.veiled.game.mechanics.death.rules;

import net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt;

@FunctionalInterface
public interface LethalImmunityRule {
    boolean blocks(LethalImmunityContext context, LethalAttempt attempt);
}
