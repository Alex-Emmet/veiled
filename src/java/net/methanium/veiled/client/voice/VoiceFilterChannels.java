package net.methanium.veiled.client.voice;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

abstract class VoiceFilterChannels<C> {
    private final ConcurrentHashMap<UUID, C> channels = new ConcurrentHashMap<>();
    private final Supplier<C> create;

    VoiceFilterChannels(Supplier<C> create) {
        this.create = create;
    }

    final C channel(UUID id) {
        return channels.computeIfAbsent(id, ignored -> create.get());
    }

    final void retain(Set<UUID> active) {
        channels.keySet().retainAll(active);
    }

    final void forget(UUID id) {
        if (id != null) channels.remove(id);
    }

    final void clear() {
        channels.clear();
    }
}
