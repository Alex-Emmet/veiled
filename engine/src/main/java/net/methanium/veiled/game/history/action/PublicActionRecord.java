package net.methanium.veiled.game.history.action;

import java.util.UUID;

import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;

public record PublicActionRecord(int round, long tick, UUID actor, String abilityId,
        AbilityTarget target) implements net.methanium.veiled.game.history.HistoryFact {}
