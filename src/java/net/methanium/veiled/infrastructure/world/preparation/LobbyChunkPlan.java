package net.methanium.veiled.infrastructure.world.preparation;

import java.util.HashSet;
import java.util.Set;
import java.util.function.Supplier;

record LobbyChunkPlan(Set<Long> validation, Set<Long> residency, Supplier<Set<Long>> backgroundChunks) {
    LobbyChunkPlan {
        validation = Set.copyOf(validation);
        residency = Set.copyOf(residency);
    }

    Set<Long> beforeAdmission() {
        var required = new HashSet<>(validation);
        required.addAll(residency);
        return required;
    }

    Set<Long> background() {
        var remaining = new HashSet<>(backgroundChunks.get());
        remaining.removeAll(validation);
        remaining.removeAll(residency);
        return remaining;
    }
}
