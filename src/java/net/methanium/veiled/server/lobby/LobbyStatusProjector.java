package net.methanium.veiled.server.lobby;

import java.util.Optional;
import net.methanium.veiled.network.view.setup.room.LobbyAdminView;
import net.methanium.veiled.network.view.setup.room.LobbyAdminView.PreparationStep;
import net.methanium.veiled.network.view.setup.room.LobbyAdminView.Finalization;
import net.methanium.veiled.network.view.setup.room.LobbyAdminView.Stability;
import net.methanium.veiled.network.view.setup.room.LobbyDiagnosticView;
import net.methanium.veiled.network.view.setup.room.LobbyStatusView;
import net.methanium.veiled.network.view.setup.room.LobbyStatusView.Destination;
import net.methanium.veiled.network.view.setup.room.LobbyStatusView.Lifecycle;
import net.methanium.veiled.network.view.setup.room.LobbyStatusView.TutorialAdmission;
import net.methanium.veiled.server.runtime.VeiledPermissions;
import net.methanium.veiled.tutorial.TutorialOrchestrator;
import net.minecraft.server.level.ServerPlayer;

public final class LobbyStatusProjector {
    private final PublicLobbyCoordinator lobby;
    private final LobbyAdministrationService administration;
    private final TutorialOrchestrator tutorials;
    private final LobbyReleaseAdministration releases;

    public LobbyStatusProjector(PublicLobbyCoordinator lobby, LobbyAdministrationService administration, TutorialOrchestrator tutorials,
            LobbyReleaseAdministration releases) {
        this.lobby = lobby;
        this.administration = administration;
        this.tutorials = tutorials;
        this.releases = releases;
    }

    public LobbyStatusView view(ServerPlayer viewer, LobbyAvailability availability) {
        var destination = switch (availability.destination()) {
            case FALLBACK -> Destination.FALLBACK;
            case PUBLIC_LOBBY -> Destination.PUBLIC_LOBBY;
            case RECOVERY -> Destination.RECOVERY;
            case UNAVAILABLE -> Destination.UNAVAILABLE;
        };
        var status = availability.status();
        var lifecycle = switch (status.lifecycle()) {
            case DISABLED -> Lifecycle.DISABLED;
            case PREPARING -> Lifecycle.PREPARING;
            case READY -> Lifecycle.READY;
            case CLEANING -> Lifecycle.CLEANING;
            case RETRY_WAIT -> Lifecycle.RETRY_WAIT;
            case RECOVERY_REQUIRED -> Lifecycle.RECOVERY_REQUIRED;
            case STOPPING -> Lifecycle.STOPPING;
            case STOPPED -> Lifecycle.STOPPED;
        };
        var admin = VeiledPermissions.canAdminister(viewer.createCommandSourceStack())
            ? Optional.of(adminView(status)) : Optional.<LobbyAdminView>empty();
        return new LobbyStatusView(destination, lifecycle, status.generation(), tutorialAdmission(viewer), admin);
    }

    private TutorialAdmission tutorialAdmission(ServerPlayer viewer) {
        if (!lobby.enabled()) return TutorialAdmission.NOT_REQUIRED;
        var id = viewer.getUUID();
        return switch (tutorials.status(id)) {
            case LOADING -> TutorialAdmission.LOADING;
            case WRITING -> TutorialAdmission.WRITING;
            case STORAGE_UNAVAILABLE -> TutorialAdmission.STORAGE_UNAVAILABLE;
            case INVALID_CHECKPOINT -> TutorialAdmission.INVALID_CHECKPOINT;
            case UNSUPPORTED -> TutorialAdmission.UNSUPPORTED;
            case COMPLETED, SKIPPED -> TutorialAdmission.READY;
            default -> tutorials.blocksAdmission(id) ? TutorialAdmission.INCOMPLETE : TutorialAdmission.READY;
        };
    }

    private LobbyAdminView adminView(LobbyStatus status) {
        var assessment = administration.assess();
        var step = status.stage() == null ? PreparationStep.NONE : switch (status.stage()) {
            case VERIFYING_ARTIFACTS -> PreparationStep.VERIFYING_ARTIFACTS;
            case LOADING_CHUNKS -> PreparationStep.LOADING_CHUNKS;
            case VALIDATING_WORLD -> PreparationStep.VALIDATING_WORLD;
            case ATTACHING_SCENE -> PreparationStep.ATTACHING_SCENE;
        };
        var finalization = switch (lobby.finalizationStatus()) {
            case NOT_REQUIRED -> Finalization.NOT_REQUIRED;
            case PENDING -> Finalization.PENDING;
            case RUNNING -> Finalization.RUNNING;
            case RETRY_WAIT -> Finalization.RETRY_WAIT;
            case COMPLETE -> Finalization.COMPLETE;
            case ATTENTION_REQUIRED -> Finalization.ATTENTION_REQUIRED;
        };
        var operational = Optional.ofNullable(lobby.operationalDiagnostic()).map(LobbyStatusProjector::diagnostic);
        var durable = Optional.ofNullable(lobby.finalizationDiagnostic()).map(LobbyStatusProjector::diagnostic);
        var token = Optional.ofNullable(assessment.token()).filter(value ->
            !assessment.actions().isEmpty() && value.preparationGeneration() == status.generation());
        var stability = switch (status.stability()) {
            case NOT_OBSERVED -> Stability.NOT_OBSERVED;
            case OBSERVING -> Stability.OBSERVING;
            case CHECKPOINTED -> Stability.CHECKPOINTED;
        };
        return new LobbyAdminView(releases.nextRestart(), releases.inventory().generation(), release(status.installedRelease()), release(status.readyRelease()),
            release(status.stableRelease()), stability, lobby.cleanupPending(), step, finalization, operational, durable, token, token.isPresent() ? assessment.actions() : java.util.Set.of());
    }

    private static LobbyDiagnosticView diagnostic(PublicLobbyCoordinator.Diagnostic value) {
        var reason = switch (value.reason()) {
            case ARTIFACT_VERIFICATION -> LobbyDiagnosticView.Reason.ARTIFACT_VERIFICATION;
            case PREPARATION -> LobbyDiagnosticView.Reason.PREPARATION;
            case CLEANUP -> LobbyDiagnosticView.Reason.CLEANUP;
            case FINALIZATION -> LobbyDiagnosticView.Reason.FINALIZATION;
            case CAPACITY_BUSY -> LobbyDiagnosticView.Reason.CAPACITY_BUSY;
            case CAPACITY_LIMIT -> LobbyDiagnosticView.Reason.CAPACITY_LIMIT;
        };
        return new LobbyDiagnosticView(reason, Optional.of(value.incidentId()));
    }

    private static Optional<String> release(String id) {
        return Optional.ofNullable(id).filter(value -> !value.isEmpty());
    }
}
