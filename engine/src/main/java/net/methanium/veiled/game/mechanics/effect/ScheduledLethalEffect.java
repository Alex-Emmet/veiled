package net.methanium.veiled.game.mechanics.effect;

import net.methanium.veiled.game.mechanics.death.model.*;

import java.util.UUID;

import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalPolicy;
import net.methanium.veiled.game.mechanics.death.model.AttackKind;

public record ScheduledLethalEffect(CommittedEffectSource source, UUID target, int resolveRound,
        ResolutionStep resolveStep, AttackKind attackKind, LethalPolicy policy) {}
