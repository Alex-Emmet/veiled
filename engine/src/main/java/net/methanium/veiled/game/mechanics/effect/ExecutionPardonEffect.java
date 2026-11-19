package net.methanium.veiled.game.mechanics.effect;

import java.util.UUID;

public record ExecutionPardonEffect(CommittedEffectSource source, UUID target, int expiresAfterRound) {}
