package net.methanium.veiled.game.history.action;

import java.util.UUID;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;

public record AbilityDecisionRecord(UUID actor, UUID abilityInstanceId, String abilityId,
        DecisionKind kind, AbilityTarget target, AbilityTrigger trigger, ActionExecutionId executionId) implements net.methanium.veiled.game.history.HistoryFact {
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
