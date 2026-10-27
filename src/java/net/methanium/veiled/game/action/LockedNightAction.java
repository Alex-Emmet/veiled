package net.methanium.veiled.game.action;

import java.util.UUID;
import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityIntent;
import net.methanium.veiled.game.event.GameEvent;

public record LockedNightAction(UUID actor, AbilityInstance ability, AbilityIntent intent, GameEvent event,
        int selectedRound, int resolveRound, int ownerRoleGeneration, long selectionSequence,
        net.methanium.veiled.game.ability.TargetSpec selectionSpec) {}
