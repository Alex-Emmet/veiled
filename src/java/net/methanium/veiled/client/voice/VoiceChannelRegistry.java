package net.methanium.veiled.client.voice;

import de.maxhenkel.voicechat.api.events.ClientReceiveSoundEvent;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

public final class VoiceChannelRegistry {
    private record Entry(UUID speaker, long lastSeen) {}
    private final ConcurrentHashMap<UUID, Entry> channels = new ConcurrentHashMap<>();

    public void observe(ClientReceiveSoundEvent.EntitySound event) {
        if (event.getId() != null && event.getEntityId() != null)
            channels.put(event.getId(), new Entry(event.getEntityId(), System.nanoTime()));
    }

    public UUID speaker(UUID channel) {
        var entry = channel == null ? null : channels.get(channel);
        return entry == null ? null : entry.speaker();
    }

    public void prune(long maxIdleNanos) {
        long now = System.nanoTime();
        channels.entrySet().removeIf(entry -> now - entry.getValue().lastSeen() > maxIdleNanos);
    }

    public Set<UUID> activeSpeakers() {
        return channels.values().stream().map(Entry::speaker).collect(Collectors.toUnmodifiableSet());
    }

    public void clear() { channels.clear(); }
    public void forget(UUID channel) { if (channel != null) channels.remove(channel); }
}
