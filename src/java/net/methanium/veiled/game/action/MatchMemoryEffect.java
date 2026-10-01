package net.methanium.veiled.game.action;

import net.methanium.veiled.game.memory.MemoryKey;
import net.methanium.veiled.game.memory.RuntimeMemory;

/** Match-scoped state survives player death and role replacement. */
public record MatchMemoryEffect<T>(MemoryKey<T> key, T value) {
    public void apply(RuntimeMemory memory) { memory.set(key, value); }
}
