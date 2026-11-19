package net.methanium.veiled.infrastructure.world.runtime;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicInteger;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

final class RuntimeTickTracker {
    private static final ConcurrentMap<ResourceKey<Level>, AtomicInteger> WATCHES =
        new ConcurrentHashMap<>();

    static {
        ServerTickEvents.END_LEVEL_TICK.register(level -> {
            AtomicInteger counter = WATCHES.get(level.dimension());
            if (counter != null) counter.incrementAndGet();
        });
    }

    private RuntimeTickTracker() {}

    static Watch watch(ResourceKey<Level> key) {
        AtomicInteger counter = new AtomicInteger();
        AtomicInteger previous = WATCHES.putIfAbsent(key, counter);
        if (previous != null) throw new IllegalStateException("Already watching level " + key.identifier());
        return new Watch(key, counter);
    }

    record Watch(ResourceKey<Level> key, AtomicInteger counter) implements AutoCloseable {
        int ticks() {
            return counter.get();
        }

        @Override
        public void close() {
            WATCHES.remove(key, counter);
        }
    }
}
