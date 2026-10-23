package net.methanium.veiled.voice;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

public record MatchVoiceRoutingSnapshot(Set<UUID> participants, Set<UUID> ordinaryObservers,
        Set<UUID> adminObservers, Map<UUID, Set<UUID>> audible, Set<UUID> pendingSources) {
    public MatchVoiceRoutingSnapshot {
        participants = Set.copyOf(participants);
        ordinaryObservers = Set.copyOf(ordinaryObservers);
        adminObservers = Set.copyOf(adminObservers);
        audible = audible.entrySet().stream().collect(Collectors.toUnmodifiableMap(
            Map.Entry::getKey, e -> Set.copyOf(e.getValue())));
        pendingSources = Set.copyOf(pendingSources);
    }

    public static MatchVoiceRoutingSnapshot empty() {
        return new MatchVoiceRoutingSnapshot(Set.of(), Set.of(), Set.of(), Map.of(), Set.of());
    }
    public boolean associatedWithMatch(UUID id) {
        return participants.contains(id) || ordinaryObservers.contains(id) || adminObservers.contains(id);
    }
    public boolean maySpeak(UUID id) { return !ordinaryObservers.contains(id) && (participants.contains(id) || adminObservers.contains(id)); }
    public boolean mayHear(UUID id) { return associatedWithMatch(id); }
    public boolean canTransmit(UUID source, UUID target) {
        return maySpeak(source) && mayHear(target) && !pendingSources.contains(source)
            && audible.getOrDefault(source, Set.of()).contains(target);
    }
    public boolean canHear(UUID source, UUID target) { return canTransmit(source, target); }
}
