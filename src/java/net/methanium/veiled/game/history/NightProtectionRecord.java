package net.methanium.veiled.game.history;

import java.util.UUID;
import net.methanium.veiled.game.death.LethalAttackScope;

public record NightProtectionRecord(int round, long tick, UUID actor, UUID abilityInstanceId,
        String abilityId, UUID target, LethalAttackScope scope) {}
