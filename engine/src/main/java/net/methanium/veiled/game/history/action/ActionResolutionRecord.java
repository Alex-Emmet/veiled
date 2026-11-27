package net.methanium.veiled.game.history.action;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.session.state.MatchPhase;

public record ActionResolutionRecord(ActionExecutionId executionId, UUID actor, UUID abilityInstanceId,
        String abilityId, int selectedRound, MatchPhase selectedPhase, ActionResolutionStatus status,
        List<Long> committedEffectFactIds, ActionInterruption interruption) implements net.methanium.veiled.game.history.HistoryFact {
    public ActionResolutionRecord(ActionExecutionId executionId, UUID actor, UUID abilityInstanceId, String abilityId,
            int selectedRound, MatchPhase selectedPhase, ActionResolutionStatus status, List<Long> committedEffectFactIds) {
        this(executionId, actor, abilityInstanceId, abilityId, selectedRound, selectedPhase, status, committedEffectFactIds, null);
    }

    public ActionResolutionRecord {
        committedEffectFactIds = List.copyOf(committedEffectFactIds);
        if ((status == ActionResolutionStatus.INTERRUPTED) != (interruption != null))
            throw new IllegalArgumentException("Interrupted action status must match its interruption metadata");
    }
}
