package net.methanium.veiled.game.action;

import java.util.UUID;

import net.methanium.veiled.game.ability.ResolutionStep;
import net.methanium.veiled.game.death.AttackKind;

public record ScheduledLethalCommitment(UUID target, int resolveRound, ResolutionStep resolveStep,
        AttackKind attackKind, LethalPolicy policy, StatusApplication prerequisite) {
    public ScheduledLethalCommitment(UUID target, int resolveRound, ResolutionStep resolveStep,
            AttackKind attackKind, LethalPolicy policy) {
        this(target, resolveRound, resolveStep, attackKind, policy, null);
    }
}
