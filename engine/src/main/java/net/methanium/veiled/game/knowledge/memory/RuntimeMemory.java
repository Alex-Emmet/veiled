package net.methanium.veiled.game.knowledge.memory;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

public final class RuntimeMemory {
    private final Map<MemoryKey<?>, Object> values = new HashMap<>();

    public void copyFrom(RuntimeMemory source) { values.putAll(source.values); }

    public <T> void set(MemoryKey<T> key, T value) {
        if (value != null && !key.type().isInstance(value)) {
            throw new IllegalArgumentException("Wrong value type for " + key.id());
        }
        values.put(key, value);
    }

    public <T> Optional<T> get(MemoryKey<T> key) {
        Object value = values.get(key);
        return value == null ? Optional.empty() : Optional.of(key.type().cast(value));
    }

    public <T> T getOrDefault(MemoryKey<T> key, T defaultValue) {
        return get(key).orElse(defaultValue);
    }

    public void remove(MemoryKey<?> key) {
        values.remove(key);
    }

    public void clear() {
        values.clear();
    }
}
