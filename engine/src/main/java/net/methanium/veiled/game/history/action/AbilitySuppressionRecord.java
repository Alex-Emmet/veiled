package net.methanium.veiled.game.history.action;

import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.game.mechanics.status.StatusExpiry;

public record AbilitySuppressionRecord(int round, UUID source, String sourceAbilityId, UUID target,
        Set<UUID> suppressedAbilityInstances, StatusExpiry expiry) implements net.methanium.veiled.game.history.HistoryFact {
    public AbilitySuppressionRecord { suppressedAbilityInstances = Set.copyOf(suppressedAbilityInstances); }
}
