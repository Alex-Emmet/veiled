package net.methanium.veiled.game.mechanics.action.effect.memory;

import java.util.UUID;

import net.methanium.veiled.game.knowledge.memory.MemoryKey;

public sealed interface AbilityMemoryEffect permits AbilityMemoryEffect.Set, AbilityMemoryEffect.Remove {
    UUID owner();
    UUID abilityInstanceId();

    record Set<T>(UUID owner, UUID abilityInstanceId, MemoryKey<T> key, T value)
            implements AbilityMemoryEffect {}
    record Remove(UUID owner, UUID abilityInstanceId, MemoryKey<?> key)
            implements AbilityMemoryEffect {}
}
