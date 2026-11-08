package net.methanium.veiled.tutorial;

import java.util.*;

public record TutorialProgress(UUID playerId, String tutorialId, String contentVersion,
        TutorialDisposition disposition, Set<String> completedSteps, String checkpointId) {
    public TutorialProgress {
        Objects.requireNonNull(playerId); Objects.requireNonNull(disposition);
        if (tutorialId == null || tutorialId.isBlank() || contentVersion == null || contentVersion.isBlank()
                || checkpointId == null || tutorialId.length() > 80 || contentVersion.length() > 80 || checkpointId.length() > 80)
            throw new IllegalArgumentException("Invalid tutorial checkpoint identity");
        completedSteps = Set.copyOf(completedSteps);
        if (completedSteps.size() > 1024 || completedSteps.stream().anyMatch(value -> value.isBlank() || value.length() > 80))
            throw new IllegalArgumentException("Invalid completed tutorial steps");
    }
}
