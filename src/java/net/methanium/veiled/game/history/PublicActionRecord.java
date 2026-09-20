package net.methanium.veiled.game.history;

import java.util.UUID;

import net.methanium.veiled.game.ability.AbilityTarget;

public record PublicActionRecord(int round, long tick, UUID actor, String abilityId,
        AbilityTarget target) {}
