package net.methanium.veiled.game.mechanics.action.effect.life;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication;

import java.util.UUID;

import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.mechanics.death.model.AttackKind;

public record ScheduledLethalCommitment(UUID target, int resolveRound, ResolutionStep resolveStep,
        AttackKind attackKind, LethalPolicy policy, StatusApplication prerequisite) {
    public ScheduledLethalCommitment(UUID target, int resolveRound, ResolutionStep resolveStep,
            AttackKind attackKind, LethalPolicy policy) {
        this(target, resolveRound, resolveStep, attackKind, policy, null);
    }
}
