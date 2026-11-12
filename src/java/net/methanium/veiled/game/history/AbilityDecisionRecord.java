package net.methanium.veiled.game.history;

import java.util.UUID;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.ability.AbilityTrigger;

public record AbilityDecisionRecord(UUID actor, UUID abilityInstanceId, String abilityId,
        DecisionKind kind, AbilityTarget target, AbilityTrigger trigger, ActionExecutionId executionId) {
    public AbilityDecisionRecord(UUID actor, UUID abilityInstanceId, String abilityId,
            DecisionKind kind, AbilityTarget target, AbilityTrigger trigger) {
        this(actor, abilityInstanceId, abilityId, kind, target, trigger, null);
    }
    public AbilityDecisionRecord(UUID actor, UUID abilityInstanceId, String abilityId,
            DecisionKind kind, AbilityTarget target) {
        this(actor, abilityInstanceId, abilityId, kind, target, AbilityTrigger.ACTIVE_NIGHT);
    }

    public enum DecisionKind { SELECTED, PASSED }
}
