package net.methanium.veiled.acoustic;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

public record AcousticVoiceSnapshot(Set<UUID> participants, Map<UUID, Set<UUID>> audible, Set<UUID> pendingSources) {
    public AcousticVoiceSnapshot(Set<UUID> participants, Map<UUID, Set<UUID>> audible) { this(participants, audible, Set.of()); }
    public AcousticVoiceSnapshot {
        participants = Set.copyOf(participants);
        pendingSources = Set.copyOf(pendingSources);
        audible = audible.entrySet().stream().collect(Collectors.toUnmodifiableMap(Map.Entry::getKey,
            entry -> Set.copyOf(entry.getValue())));
    }
    public static AcousticVoiceSnapshot empty() { return new AcousticVoiceSnapshot(Set.of(), Map.of()); }
    public boolean canHear(UUID speaker, UUID listener) { return audible.getOrDefault(speaker, Set.of()).contains(listener); }
}
