package net.methanium.veiled.game.mechanics.action.effect.memory;

import java.util.UUID;

import net.methanium.veiled.game.knowledge.memory.MemoryKey;

public record RoleMemorySetEffect(UUID target, MemoryKey<?> key, Object value, RoleMemoryEffectPolicy policy) {
    public RoleMemorySetEffect {
        if (value != null && !key.type().isInstance(value)) throw new IllegalArgumentException("Wrong value type for " + key.id());
    }
}
