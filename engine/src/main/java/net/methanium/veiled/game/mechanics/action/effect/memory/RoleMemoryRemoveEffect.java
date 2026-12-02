package net.methanium.veiled.game.mechanics.action.effect.memory;

import java.util.UUID;

import net.methanium.veiled.game.knowledge.memory.MemoryKey;

public record RoleMemoryRemoveEffect(UUID target, MemoryKey<?> key, RoleMemoryEffectPolicy policy) {}
