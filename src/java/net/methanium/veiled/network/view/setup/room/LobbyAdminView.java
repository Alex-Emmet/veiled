package net.methanium.veiled.network.view.setup.room;

import net.methanium.veiled.config.model.LobbyStability;

import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public record LobbyAdminView(NextRestart nextRestart, long inventoryGeneration, Optional<String> installedRelease, Optional<String> readyRelease,
        Optional<String> stableRelease, Stability stability, boolean cleanupPending,
        PreparationStep preparationStep, Finalization finalization, Optional<LobbyDiagnosticView> operationalFailure,
        Optional<LobbyDiagnosticView> finalizationFailure, Optional<LobbyActionToken> actionToken, Set<LobbyAdminAction> actions) {
    public static final int MAX_RELEASE_ID = 255;
    public enum SelectionAvailability { AVAILABLE, OFFLINE_DECOMMISSION_REQUIRED, BUSY, RECONCILIATION_REQUIRED, UNREAD }

    public record NextRestart(boolean enabled, Optional<String> target, long stabilityMillis, SelectionAvailability availability,
            Optional<java.util.UUID> unresolvedOperation, long revision) {
        public NextRestart {
            target.ifPresent(LobbyAdminView::validateRelease);
            Objects.requireNonNull(availability);
            Objects.requireNonNull(unresolvedOperation);
            if (revision < 0 || enabled && target.isEmpty() || !LobbyStability.valid(stabilityMillis)
                    || (availability == SelectionAvailability.RECONCILIATION_REQUIRED) != unresolvedOperation.isPresent()) {
                throw new IllegalArgumentException("Invalid next-restart configuration");
            }
        }
    }

    public enum Stability { NOT_OBSERVED, OBSERVING, CHECKPOINTED }
    public enum PreparationStep { NONE, VERIFYING_ARTIFACTS, LOADING_CHUNKS, ATTACHING_SCENE, VALIDATING_WORLD }
    public enum Finalization { NOT_REQUIRED, PENDING, RUNNING, RETRY_WAIT, COMPLETE, ATTENTION_REQUIRED }

    public LobbyAdminView {
        Objects.requireNonNull(nextRestart);
        installedRelease.ifPresent(LobbyAdminView::validateRelease);
        readyRelease.ifPresent(LobbyAdminView::validateRelease);
        stableRelease.ifPresent(LobbyAdminView::validateRelease);
        Objects.requireNonNull(stability);
        Objects.requireNonNull(preparationStep);
        Objects.requireNonNull(finalization);
        Objects.requireNonNull(operationalFailure);
        Objects.requireNonNull(finalizationFailure);
        actions = Set.copyOf(actions);
        if (inventoryGeneration < 0 || actionToken.isPresent() != !actions.isEmpty() || actionToken.isPresent() && installedRelease.isEmpty()
                || cleanupPending && stableRelease.isEmpty()
                || readyRelease.isPresent() && !readyRelease.equals(installedRelease)
                || operationalFailure.filter(value -> value.reason() == LobbyDiagnosticView.Reason.FINALIZATION).isPresent()
                || finalizationFailure.filter(value -> value.reason() != LobbyDiagnosticView.Reason.FINALIZATION).isPresent()) {
            throw new IllegalArgumentException("Invalid lobby administration view");
        }
    }

    private static void validateRelease(String id) {
        if (id.length() > MAX_RELEASE_ID || !id.matches("[a-z0-9][a-z0-9._-]*"))
            throw new IllegalArgumentException("Invalid lobby release identity");
    }
}
