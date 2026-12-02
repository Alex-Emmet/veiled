package net.methanium.veiled.game.mechanics.action.intent;

import net.methanium.veiled.game.mechanics.death.life.*;

import java.util.UUID;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.event.GameEvent;

public record LockedNightAction(UUID actor, AbilityInstance ability, AbilityIntent intent, GameEvent event,
        int selectedRound, int resolveRound, int ownerRoleGeneration, long selectionSequence,
        net.methanium.veiled.game.mechanics.ability.target.TargetSpec selectionSpec, NightSelection selection,
        net.methanium.veiled.game.history.action.ActionExecutionId executionId,
        net.methanium.veiled.game.mechanics.death.life.LifeBoundary ownerLife) {
    public LockedNightAction { java.util.Objects.requireNonNull(ownerLife, "ownerLife"); }
    public LockedNightAction(UUID actor, AbilityInstance ability, AbilityIntent intent, GameEvent event,
            int selectedRound, int resolveRound, int ownerRoleGeneration, long selectionSequence,
            net.methanium.veiled.game.mechanics.ability.target.TargetSpec selectionSpec, NightSelection selection,
            net.methanium.veiled.game.mechanics.death.life.LifeBoundary ownerLife) {
        this(actor, ability, intent, event, selectedRound, resolveRound, ownerRoleGeneration, selectionSequence,
            selectionSpec, selection, net.methanium.veiled.game.history.action.ActionExecutionId.create(), ownerLife);
    }
}
