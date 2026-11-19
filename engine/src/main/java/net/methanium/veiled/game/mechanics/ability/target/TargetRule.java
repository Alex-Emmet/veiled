package net.methanium.veiled.game.mechanics.ability.target;

@FunctionalInterface
public interface TargetRule {
    boolean valid(TargetValidationContext context, AbilityTarget target);
}
