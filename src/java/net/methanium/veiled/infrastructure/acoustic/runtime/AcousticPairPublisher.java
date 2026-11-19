package net.methanium.veiled.infrastructure.acoustic.runtime;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.search.AcousticFieldKey;
import net.methanium.veiled.infrastructure.acoustic.search.IndexedAcousticDistanceField;

final class AcousticPairPublisher {
    private AcousticPairPublisher() {}

    static AcousticVoiceSnapshot build(Set<UUID> participants, Set<UUID> observers, Set<UUID> admins,
            Map<AcousticListeningProfile, Map<UUID, AcousticLocation>> locations,
            Map<AcousticFieldKey, IndexedAcousticDistanceField> fields,
            BiFunction<AcousticLocation, AcousticListeningProfile, AcousticFieldKey> fieldKey,
            AcousticMode mode, AcousticTopology topology) {
        Map<UUID, Set<UUID>> audible = new HashMap<>();
        Set<AcousticSourceProfile> pending = new HashSet<>();
        for (var profile : AcousticListeningProfile.values()) {
            if (profile == AcousticListeningProfile.OBSERVER && observers.isEmpty() && admins.isEmpty()) continue;
            var located = locations.get(profile);
            located.forEach((speaker, source) -> {
                if (profile == AcousticListeningProfile.PARTICIPANT && !participants.contains(speaker) && !admins.contains(speaker)) return;
                if (!participants.contains(speaker) && !observers.contains(speaker) && !admins.contains(speaker)) return;
                var field = fields.get(fieldKey.apply(source, profile));
                if (field == null) { pending.add(new AcousticSourceProfile(speaker, profile)); return; }
                located.forEach((listener, target) -> {
                    boolean observer = observers.contains(listener) || admins.contains(listener);
                    if (speaker.equals(listener) || observer != (profile == AcousticListeningProfile.OBSERVER)) return;
                    if (source.medium() != target.medium()) return;
                    if (profile.requiresSameNightRoom() && mode == AcousticMode.NIGHT) {
                        var room = topology.nightRooms().roomAt(source.pos());
                        if (room == null || !room.equals(topology.nightRooms().roomAt(target.pos()))) return;
                    }
                    if (field.costAt(target.pos()) <= profile.maxCost())
                        audible.computeIfAbsent(speaker, ignored -> new HashSet<>()).add(listener);
                });
            });
        }
        return new AcousticVoiceSnapshot(participants, audible, pending);
    }
}
