package net.methanium.veiled.game.history;

import java.util.Set;
import java.util.UUID;

import net.methanium.veiled.game.death.AttackKind;

public record NightProtectionRecord(int round, long tick, UUID actor, UUID abilityInstanceId,
        String abilityId, UUID target, Set<AttackKind> blockedKinds) {
    public NightProtectionRecord {
        blockedKinds = Set.copyOf(blockedKinds);
    }
}
