package net.methanium.veiled.game.mechanics.ability.availability;

@FunctionalInterface
public interface AbilityAvailabilityRule {
    boolean available(AbilityAvailabilityContext context);
}
