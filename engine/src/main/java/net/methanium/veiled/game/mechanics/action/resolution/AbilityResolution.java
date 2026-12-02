package net.methanium.veiled.game.mechanics.action.resolution;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;

public record AbilityResolution(
    AbilityInstance ability,
    AbilityIntent intent,
    ResolutionAccumulator effects,
    boolean successful,
    Integer selectedRound,
    net.methanium.veiled.game.session.state.MatchPhase selectedPhase,
    net.methanium.veiled.game.history.action.ActionExecutionId executionId,
    java.util.UUID selectedAbilityInstanceId,
    String selectedAbilityId
) {
    public net.methanium.veiled.game.history.action.ActionResolutionRecord history(
            GameSession session, net.methanium.veiled.game.history.action.ActionResolutionStatus status,
            java.util.List<Long> committedFactIds) {
        return new net.methanium.veiled.game.history.action.ActionResolutionRecord(
            executionId, intent.actorId(), selectedAbilityInstanceId, selectedAbilityId,
            selectedRound == null ? session.round() : selectedRound,
            selectedPhase == null ? session.phase() : selectedPhase, status, committedFactIds);
    }

    public AbilityResolution(AbilityInstance ability, AbilityIntent intent, ResolutionAccumulator effects, boolean successful,
            Integer selectedRound, net.methanium.veiled.game.session.state.MatchPhase selectedPhase,
            net.methanium.veiled.game.history.action.ActionExecutionId executionId) {
        this(ability, intent, effects, successful, selectedRound, selectedPhase, executionId,
            ability.instanceId(), ability.definition().id());
    }
    public AbilityResolution(AbilityInstance ability, AbilityIntent intent, ResolutionAccumulator effects, boolean successful,
            Integer selectedRound) {
        this(ability, intent, effects, successful, selectedRound, null,
            net.methanium.veiled.game.history.action.ActionExecutionId.create());
    }
    public AbilityResolution(AbilityInstance ability, AbilityIntent intent, ResolutionAccumulator effects, boolean successful) {
        this(ability, intent, effects, successful, null);
    }
}
