package net.methanium.veiled.map.runtime;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.infrastructure.acoustic.compilation.MapCompilationResult;
import net.methanium.veiled.infrastructure.navigation.storage.PathPreviewStore;
import net.methanium.veiled.infrastructure.world.preparation.MatchPreparationStage;
import net.methanium.veiled.infrastructure.world.preparation.PreparationTrace;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.map.authoring.MapDraftState;
import net.methanium.veiled.map.authoring.MapEditorWorkspace;
import net.methanium.veiled.map.authoring.progress.EditorSaveProgress;
import net.methanium.veiled.map.persistence.ImmutableMapPublication;
import net.methanium.veiled.map.persistence.MapRepository.PersistedDefinition;
import net.methanium.veiled.map.persistence.MapSaveRequest;
import net.methanium.veiled.map.persistence.PathSourceRepository.Revision;
import net.methanium.veiled.map.publication.PublicationOutcome;
import net.methanium.veiled.map.validation.ValidationReport;

final class EditorPublicationOperation {
    final MapSaveRequest request;
    final RuntimeMap runtime;
    final Revision draftSource;
    final MapDraftState savedState;
    final UUID operation;
    final String initiatorName;
    final PreparationTrace trace;
    final IoCancellation cancellation = new IoCancellation();

    CompletableFuture<ValidationReport> terrainValidation;
    CompletableFuture<MapCompilationResult> compilation;
    CompletableFuture<Void> result;
    ImmutableMapPublication immutablePublication;
    PublicationOutcome outcome;
    PersistedDefinition adopted;
    EditorSaveProgress retainedProgress;
    volatile PathPreviewStore pathPreview;

    boolean timedOut;
    long lastProgressNanos = System.nanoTime();
    long completedUnits;
    MatchPreparationStage lastPreparationStage;

    EditorPublicationOperation(MapSaveRequest request, RuntimeMap runtime, Revision draftSource,
            MapDraftState savedState, UUID operation, String initiatorName) {
        this.request = request;
        this.runtime = runtime;
        this.draftSource = draftSource;
        this.savedState = savedState;
        this.operation = operation;
        this.initiatorName = initiatorName;
        trace = new PreparationTrace(operation);
    }

    boolean reconciliationRequired() {
        return switch (outcome) {
            case null -> false;
            case PublicationOutcome.Unresolved unresolved -> true;
            case PublicationOutcome.Committed committed -> committed.finalization() == PublicationOutcome.Finalization.RECOVERY_REQUIRED;
            case PublicationOutcome.NotCommitted rejected -> rejected.finalization() == PublicationOutcome.Finalization.RECOVERY_REQUIRED;
        };
    }

    boolean matchesDocument(MapEditorWorkspace workspace) {
        var document = workspace.document();
        var capture = request.capture();
        return capture.workspaceId().equals(workspace.id()) && workspace.runtime() == runtime
            && capture.runtimeId().equals(runtime.runtimeId()) && document.draftRevision() == capture.documentRevision()
            && document.pathSourceRevision() == capture.pathSourceRevision() && document.cartographyRevision() == capture.cartographyRevision()
            && document.draft().cartography() == request.definition().cartography();
    }
}
