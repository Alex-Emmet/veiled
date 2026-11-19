package net.methanium.veiled.game.history.action;

import net.methanium.veiled.game.session.state.*;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.session.state.MatchPhase;

public record ActionResolutionRecord(ActionExecutionId executionId, UUID actor, UUID abilityInstanceId,
        String abilityId, int selectedRound, MatchPhase selectedPhase, ActionResolutionStatus status,
        List<Long> committedEffectFactIds) implements net.methanium.veiled.game.history.HistoryFact {
    public ActionResolutionRecord { committedEffectFactIds = List.copyOf(committedEffectFactIds); }
}
