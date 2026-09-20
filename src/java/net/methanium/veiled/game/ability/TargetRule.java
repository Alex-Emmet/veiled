package net.methanium.veiled.game.ability;

@FunctionalInterface
public interface TargetRule {
    boolean valid(TargetValidationContext context, AbilityTarget target);
}
