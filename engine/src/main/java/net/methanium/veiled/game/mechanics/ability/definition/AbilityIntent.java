package net.methanium.veiled.game.mechanics.ability.definition;

import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;

import java.util.UUID;

public record AbilityIntent(
    UUID actorId,
    UUID abilityInstanceId,
    AbilityTarget target
) {}