package net.methanium.veiled.game.history.action;

import java.util.UUID;
import net.methanium.veiled.game.history.FactContext;
import net.methanium.veiled.game.history.HistoryFact;
import net.methanium.veiled.game.mechanics.choice.ChoiceEffectDue;
import net.methanium.veiled.game.mechanics.choice.ChoiceRecoveryReason;
import net.methanium.veiled.game.mechanics.prompt.PromptAnswer;

public record DeferredChoiceCommitted(UUID choiceId, UUID owner, UUID abilityInstanceId, String abilityId,
        PromptAnswer answer, ChoiceInputOrigin origin, ChoiceRecoveryReason recoveryReason,
        ActionExecutionId executionId, FactContext selectedAt, ChoiceEffectDue effectDue) implements HistoryFact {}
