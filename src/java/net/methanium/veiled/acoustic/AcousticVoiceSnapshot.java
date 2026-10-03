package net.methanium.veiled.acoustic;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

public record AcousticVoiceSnapshot(Set<UUID> participants, Map<UUID, Set<UUID>> audible) {
    public AcousticVoiceSnapshot {
        participants = Set.copyOf(participants);
        audible = audible.entrySet().stream().collect(Collectors.toUnmodifiableMap(Map.Entry::getKey,
            entry -> Set.copyOf(entry.getValue())));
    }
    public static AcousticVoiceSnapshot empty() { return new AcousticVoiceSnapshot(Set.of(), Map.of()); }
    public boolean canHear(UUID speaker, UUID listener) { return audible.getOrDefault(speaker, Set.of()).contains(listener); }
}
