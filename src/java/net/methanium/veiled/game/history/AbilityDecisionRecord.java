package net.methanium.veiled.game.history;

import java.util.UUID;
import net.methanium.veiled.game.ability.AbilityTarget;

public record AbilityDecisionRecord(UUID actor, UUID abilityInstanceId, String abilityId,
        DecisionKind kind, AbilityTarget target) {
    public enum DecisionKind { SELECTED, PASSED }
}
