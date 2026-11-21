package net.methanium.veiled.tutorial;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;

record TutorialProgress(UUID playerId, String tutorialId, String contentVersion, Disposition disposition,
        Set<String> completedSteps, String checkpointId) {
    enum Disposition {
        IN_PROGRESS, PAUSED, COMPLETED, SKIPPED;

        boolean blocksAdmission() {
            return this == IN_PROGRESS || this == PAUSED;
        }
    }

    TutorialProgress {
        Objects.requireNonNull(playerId);
        Objects.requireNonNull(disposition);
        if (tutorialId == null || tutorialId.isBlank() || tutorialId.length() > 80
                || contentVersion == null || contentVersion.isBlank() || contentVersion.length() > 80
                || checkpointId == null || checkpointId.length() > 80) {
            throw new IllegalArgumentException("Invalid tutorial checkpoint identity");
        }
        completedSteps = Set.copyOf(completedSteps);
        if (completedSteps.size() > 1024 || completedSteps.stream().anyMatch(step -> step.isBlank() || step.length() > 80)) {
            throw new IllegalArgumentException("Invalid tutorial checkpoint steps");
        }
    }
}
