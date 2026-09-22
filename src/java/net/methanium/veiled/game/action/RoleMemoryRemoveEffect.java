package net.methanium.veiled.game.action;

import java.util.UUID;

import net.methanium.veiled.game.memory.MemoryKey;

public record RoleMemoryRemoveEffect(UUID target, MemoryKey<?> key, RoleMemoryEffectPolicy policy) {}
