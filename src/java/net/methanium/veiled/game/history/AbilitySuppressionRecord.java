package net.methanium.veiled.game.history;

import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.game.status.StatusExpiry;

public record AbilitySuppressionRecord(int round, UUID source, String sourceAbilityId, UUID target,
        Set<UUID> suppressedAbilityInstances, StatusExpiry expiry) {
    public AbilitySuppressionRecord { suppressedAbilityInstances = Set.copyOf(suppressedAbilityInstances); }
}
