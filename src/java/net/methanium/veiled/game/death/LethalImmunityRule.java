package net.methanium.veiled.game.death;

import net.methanium.veiled.game.action.LethalAttempt;

@FunctionalInterface
public interface LethalImmunityRule {
    boolean blocks(LethalImmunityContext context, LethalAttempt attempt);
}
