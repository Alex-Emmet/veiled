package net.methanium.veiled.infrastructure.acoustic.runtime;

import net.methanium.veiled.spatial.acoustic.AcousticVoiceMix;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

public record AcousticVoiceSnapshot(Set<UUID> participants, Map<UUID, Set<UUID>> audible,
        Set<AcousticSourceProfile> pendingProfiles, Map<UUID, Map<UUID, AcousticVoiceMix>> mixes, int terminalDistance) {
    public AcousticVoiceSnapshot(Set<UUID> participants, Map<UUID, Set<UUID>> audible,
            Set<AcousticSourceProfile> pendingProfiles, Map<UUID, Map<UUID, AcousticVoiceMix>> mixes) {
        this(participants, audible, pendingProfiles, mixes, mixes.values().stream().flatMap(row -> row.values().stream())
            .mapToInt(AcousticVoiceMix::outerCost).max().orElse(0));
    }
    public AcousticVoiceSnapshot(Set<UUID> participants, Map<UUID, Set<UUID>> audible, Set<AcousticSourceProfile> pendingProfiles) {
        this(participants, audible, pendingProfiles, Map.of());
    }
    public AcousticVoiceSnapshot(Set<UUID> participants, Map<UUID, Set<UUID>> audible) { this(participants, audible, Set.of()); }
    public AcousticVoiceSnapshot {
        mixes = mixes.entrySet().stream().collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, entry -> Map.copyOf(entry.getValue())));
        participants = Set.copyOf(participants);
        pendingProfiles = Set.copyOf(pendingProfiles);
        audible = audible.entrySet().stream().collect(Collectors.toUnmodifiableMap(Map.Entry::getKey,
            entry -> Set.copyOf(entry.getValue())));
    }
    public static AcousticVoiceSnapshot empty() { return new AcousticVoiceSnapshot(Set.of(), Map.of()); }
    public boolean pending(UUID source, AcousticListeningProfile profile) {
        return pendingProfiles.contains(new AcousticSourceProfile(source, profile));
    }
    public Set<UUID> pendingSources() {
        return pendingProfiles.stream().map(AcousticSourceProfile::source).collect(Collectors.toUnmodifiableSet());
    }
    public boolean terminal() { return terminalDistance > 0; }
    public boolean canHear(UUID speaker, UUID listener) { return audible.getOrDefault(speaker, Set.of()).contains(listener); }
}
