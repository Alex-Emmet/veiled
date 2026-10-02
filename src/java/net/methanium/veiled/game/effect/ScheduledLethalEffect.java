package net.methanium.veiled.game.effect;

import java.util.UUID;

import net.methanium.veiled.game.ability.ResolutionStep;
import net.methanium.veiled.game.action.LethalPolicy;
import net.methanium.veiled.game.death.AttackKind;

public record ScheduledLethalEffect(CommittedEffectSource source, UUID target, int resolveRound,
        ResolutionStep resolveStep, AttackKind attackKind, LethalPolicy policy) {}
