package net.methanium.veiled.game.effect;

import java.util.UUID;

public record ExecutionPardonEffect(CommittedEffectSource source, UUID target, int expiresAfterRound) {}
