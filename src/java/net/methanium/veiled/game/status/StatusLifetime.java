package net.methanium.veiled.game.status;

import net.methanium.veiled.game.ability.ResolutionStep;

public sealed interface StatusLifetime {
    record DefinitionDefault() implements StatusLifetime {}
    record EndOfDay(int round) implements StatusLifetime {}
    record AfterNightStep(int round, ResolutionStep step) implements StatusLifetime {}
    record SourceDeath() implements StatusLifetime {}
}
