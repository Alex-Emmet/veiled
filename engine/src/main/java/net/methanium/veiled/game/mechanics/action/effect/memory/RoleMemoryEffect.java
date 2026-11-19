package net.methanium.veiled.game.mechanics.action.effect.memory;

import java.util.UUID;

import net.methanium.veiled.game.knowledge.memory.MemoryKey;

public sealed interface RoleMemoryEffect permits RoleMemoryEffect.Set, RoleMemoryEffect.Remove {
    UUID target();

    record Set<T>(UUID target, MemoryKey<T> key, T value) implements RoleMemoryEffect {}
    record Remove(UUID target, MemoryKey<?> key) implements RoleMemoryEffect {}
}
