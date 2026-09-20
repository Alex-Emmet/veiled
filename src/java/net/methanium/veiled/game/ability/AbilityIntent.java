package net.methanium.veiled.game.ability;

import java.util.UUID;

public record AbilityIntent(
    UUID actorId,
    UUID abilityInstanceId,
    AbilityTarget target
) {}