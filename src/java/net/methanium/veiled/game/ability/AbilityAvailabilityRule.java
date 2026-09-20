package net.methanium.veiled.game.ability;

@FunctionalInterface
public interface AbilityAvailabilityRule {
    boolean available(AbilityAvailabilityContext context);
}
