package net.methanium.veiled.network.view.setup.room;

import java.util.Objects;
import java.util.Optional;

public record LobbyStatusView(Destination destination, Lifecycle lifecycle, long preparationGeneration,
        TutorialAdmission tutorialAdmission, Optional<LobbyAdminView> administration) {
    public enum Destination { FALLBACK, PUBLIC_LOBBY, RECOVERY, UNAVAILABLE }
    public enum Lifecycle { DISABLED, PREPARING, READY, CLEANING, RETRY_WAIT, RECOVERY_REQUIRED, STOPPING, STOPPED }
    public enum TutorialAdmission { NOT_REQUIRED, READY, INCOMPLETE, LOADING, WRITING, STORAGE_UNAVAILABLE, INVALID_CHECKPOINT, UNSUPPORTED }

    public LobbyStatusView {
        Objects.requireNonNull(destination);
        Objects.requireNonNull(lifecycle);
        Objects.requireNonNull(tutorialAdmission);
        Objects.requireNonNull(administration);
        boolean valid = switch (destination) {
            case FALLBACK -> lifecycle == Lifecycle.DISABLED && tutorialAdmission == TutorialAdmission.NOT_REQUIRED;
            case PUBLIC_LOBBY -> lifecycle == Lifecycle.READY;
            case RECOVERY -> switch (lifecycle) {
                case PREPARING, CLEANING, RETRY_WAIT, RECOVERY_REQUIRED -> true;
                default -> false;
            };
            case UNAVAILABLE -> lifecycle != Lifecycle.READY;
        };
        if (!valid || preparationGeneration < 0) throw new IllegalArgumentException("Invalid lobby status");
        administration.ifPresent(admin -> {
            if (admin.actions().contains(LobbyAdminAction.RETRY_PREPARATION)
                    && lifecycle != Lifecycle.RETRY_WAIT && lifecycle != Lifecycle.RECOVERY_REQUIRED
                    || admin.actions().contains(LobbyAdminAction.RECHECK_PREPARATION) && lifecycle != Lifecycle.RECOVERY_REQUIRED
                    || admin.actions().contains(LobbyAdminAction.RECONCILE_FINALIZATION)
                        && admin.finalization() != LobbyAdminView.Finalization.RETRY_WAIT
                        && admin.finalization() != LobbyAdminView.Finalization.ATTENTION_REQUIRED
                    || (lifecycle == Lifecycle.STOPPING || lifecycle == Lifecycle.STOPPED) && !admin.actions().isEmpty()) {
                throw new IllegalArgumentException("Lobby actions disagree with lobby status");
            }
        });
        administration.flatMap(LobbyAdminView::actionToken).ifPresent(token -> {
            if (token.preparationGeneration() != preparationGeneration)
                throw new IllegalArgumentException("Lobby action generation differs from the current status");
        });
    }
}
