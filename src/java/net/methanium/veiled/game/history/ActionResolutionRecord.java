package net.methanium.veiled.game.history;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.MatchPhase;

public record ActionResolutionRecord(ActionExecutionId executionId, UUID actor, UUID abilityInstanceId,
        String abilityId, int selectedRound, MatchPhase selectedPhase, ActionResolutionStatus status,
        List<Long> committedEffectFactIds) {
    public ActionResolutionRecord { committedEffectFactIds = List.copyOf(committedEffectFactIds); }
}
