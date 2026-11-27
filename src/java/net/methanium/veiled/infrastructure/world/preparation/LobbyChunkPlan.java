package net.methanium.veiled.infrastructure.world.preparation;

import java.util.HashSet;
import java.util.Set;
import net.methanium.veiled.map.model.geometry.PlayArea;

record LobbyChunkPlan(Set<Long> validation, Set<Long> residency, PlayArea area, Set<Long> backgroundMarkers) {
    LobbyChunkPlan(Set<Long> validation, Set<Long> residency, PlayArea area) {
        this(validation, residency, area, Set.of());
    }

    LobbyChunkPlan(Set<Long> validation, Set<Long> residency, Set<Long> backgroundMarkers) {
        this(validation, residency, null, backgroundMarkers);
    }

    LobbyChunkPlan {
        validation = Set.copyOf(validation);
        residency = Set.copyOf(residency);
        backgroundMarkers = Set.copyOf(backgroundMarkers);
    }

    Set<Long> beforeAdmission() {
        var required = new HashSet<>(validation);
        required.addAll(residency);
        return required;
    }

    ChunkPlanReader backgroundReader(ChunkPlanIdentity identity) {
        return new GeometryChunkPlanReader(identity, Set.of(), Set.of(), backgroundMarkers, area, beforeAdmission());
    }
}
