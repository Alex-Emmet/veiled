package net.methanium.veiled.game.action;

import java.util.function.BinaryOperator;
import net.methanium.veiled.game.memory.MemoryKey;
import net.methanium.veiled.game.memory.RuntimeMemory;

// Cumulative effects read committed memory at application time, not the stage snapshot.
public sealed interface MatchMemoryEffect<T> {
    void apply(RuntimeMemory memory);

    record Set<T>(MemoryKey<T> key, T value) implements MatchMemoryEffect<T> {
        @Override public void apply(RuntimeMemory memory) { memory.set(key, value); }
    }

    record Increment(MemoryKey<Integer> key, int amount) implements MatchMemoryEffect<Integer> {
        @Override public void apply(RuntimeMemory memory) {
            memory.set(key, memory.getOrDefault(key, 0) + amount);
        }
    }

    record Merge<T>(MemoryKey<T> key, T value, BinaryOperator<T> merge) implements MatchMemoryEffect<T> {
        @Override public void apply(RuntimeMemory memory) {
            memory.set(key, memory.get(key).map(previous -> merge.apply(previous, value)).orElse(value));
        }
    }
}
