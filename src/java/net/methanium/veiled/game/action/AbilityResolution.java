package net.methanium.veiled.game.action;

import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityIntent;

public record AbilityResolution(
    AbilityInstance ability,
    AbilityIntent intent,
    ResolutionAccumulator effects,
    boolean successful,
    Integer selectedRound,
    net.methanium.veiled.game.MatchPhase selectedPhase,
    net.methanium.veiled.game.history.ActionExecutionId executionId,
    java.util.UUID selectedAbilityInstanceId,
    String selectedAbilityId
) {
    public AbilityResolution(AbilityInstance ability, AbilityIntent intent, ResolutionAccumulator effects, boolean successful,
            Integer selectedRound, net.methanium.veiled.game.MatchPhase selectedPhase,
            net.methanium.veiled.game.history.ActionExecutionId executionId) {
        this(ability, intent, effects, successful, selectedRound, selectedPhase, executionId,
            ability.instanceId(), ability.definition().id());
    }
    public AbilityResolution(AbilityInstance ability, AbilityIntent intent, ResolutionAccumulator effects, boolean successful,
            Integer selectedRound) {
        this(ability, intent, effects, successful, selectedRound, null,
            net.methanium.veiled.game.history.ActionExecutionId.create());
    }
    public AbilityResolution(AbilityInstance ability, AbilityIntent intent, ResolutionAccumulator effects, boolean successful) {
        this(ability, intent, effects, successful, null);
    }
}
