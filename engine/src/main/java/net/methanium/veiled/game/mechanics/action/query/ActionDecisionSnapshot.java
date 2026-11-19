package net.methanium.veiled.game.mechanics.action.query;

import java.util.Optional;
import java.util.UUID;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.action.night.NightDecisionState;

public record ActionDecisionSnapshot(UUID abilityInstanceId, UUID selectionWindowId, NightDecisionState state,
        Optional<AbilityTarget> selectedTarget, boolean locked,
        net.methanium.veiled.game.mechanics.action.eligibility.InputEligibility inputEligibility) {
    public ActionDecisionSnapshot {
        selectedTarget = java.util.Objects.requireNonNull(selectedTarget);
        inputEligibility = java.util.Objects.requireNonNull(inputEligibility);
    }
}
