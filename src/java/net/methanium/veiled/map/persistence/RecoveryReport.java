package net.methanium.veiled.map.persistence;

import java.util.Map;
import java.util.Set;

public record RecoveryReport(Set<String> recoveredMaps, Set<String> abandonedArtifacts, Map<String, String> blockedMaps) {
    public RecoveryReport {
        recoveredMaps = Set.copyOf(recoveredMaps);
        abandonedArtifacts = Set.copyOf(abandonedArtifacts);
        blockedMaps = Map.copyOf(blockedMaps);
    }
}
