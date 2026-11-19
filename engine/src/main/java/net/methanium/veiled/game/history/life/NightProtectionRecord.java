package net.methanium.veiled.game.history.life;

import net.methanium.veiled.game.mechanics.death.rules.*;

import java.util.UUID;
import net.methanium.veiled.game.mechanics.death.rules.LethalAttackScope;

public record NightProtectionRecord(int round, long tick, UUID actor, UUID abilityInstanceId,
        String abilityId, UUID target, LethalAttackScope scope) implements net.methanium.veiled.game.history.HistoryFact {}
