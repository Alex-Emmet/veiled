package net.methanium.veiled.map.authoring;

import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.map.runtime.EditorCaptureIdentity;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.infrastructure.navigation.storage.PathPreviewStore;
import net.methanium.veiled.infrastructure.world.api.EditorInspectionWorlds;
import net.methanium.veiled.map.navigation.CompiledPathPreview;
import net.methanium.veiled.map.authoring.progress.EditorSaveProgress;

import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.BiConsumer;
import net.methanium.veiled.server.runtime.VeiledOperationException;

public final class MapEditorWorkspace {
    public record Actor(UUID id, String name) {}
    public enum State { LOADING, READY, SAVING, CLOSING, FAILED }
    private final UUID id;
    private final MapEditorDocument document;
    private final Map<UUID, MapEditorSession> participants = new LinkedHashMap<>();
    private RuntimeMap runtime;
    private Actor lastActor;
    private boolean retainedForCheckpoint;
    private boolean publicationPending;
    private State state = State.LOADING;
    private EditorSaveState saveState = EditorSaveState.IDLE;
    private long stageStarted;
    private long savedWorldRevision;
    private CompilationDiagnostics compilationDiagnostics;
    private EditorCaptureIdentity previewCapture;
    private RuntimeMap previewRuntime;
    private long previewRepositoryRevision = -1;
    private PathPreviewStore pathPreview;
    private EditorInspectionWorlds previewWorker;
    private Executor previewOwner;
    private BiConsumer<PathPreviewStore, CompletableFuture<Void>> retirePreview;
    private final HashSet<CompletableFuture<CompiledPathPreview.Page>> previewReads = new HashSet<>();
    private long progressSequence;
    private net.methanium.veiled.map.authoring.progress.EditorSaveProgress progress;

    public record CompilationDiagnostics(long documentRevision, long worldRevision, long cartographyRevision,
            net.methanium.veiled.map.authoring.diagnostic.ValidationPass source,
            java.util.Set<net.methanium.veiled.map.authoring.diagnostic.ValidationPass> completed,
            List<net.methanium.veiled.map.validation.ValidationIssue> issues,
            net.methanium.veiled.map.validation.MapOpticalPaletteValidator.Report opticalCatalogue) {
        public CompilationDiagnostics { issues = List.copyOf(issues); completed = java.util.Set.copyOf(completed); }
        public boolean appliesTo(long documentRevision, long worldRevision) {
            return this.documentRevision == documentRevision && this.worldRevision == worldRevision;
        }
    }

    public void recordCompilationIssues(long documentRevision, long worldRevision,
            net.methanium.veiled.map.validation.MapCompilationException failure) {
        compilationDiagnostics = new CompilationDiagnostics(documentRevision, worldRevision, document.cartographyRevision(),
            failure.source(), failure.completed(), failure.issues(), null);
        document.refreshPresentation();
    }

    public void recordCompilationSuccess(long documentRevision, long worldRevision, boolean navigation,
            List<net.methanium.veiled.map.validation.ValidationIssue> navigationWarnings,
            net.methanium.veiled.map.validation.MapOpticalPaletteValidator.Report opticalCatalogue) {
        var completed = java.util.EnumSet.of(net.methanium.veiled.map.authoring.diagnostic.ValidationPass.TOPOLOGY,
            net.methanium.veiled.map.authoring.diagnostic.ValidationPass.ACOUSTIC_VALIDATION);
        if (navigation) completed.add(net.methanium.veiled.map.authoring.diagnostic.ValidationPass.NAVIGATION);
        var source = navigationWarnings.isEmpty() ? null : net.methanium.veiled.map.authoring.diagnostic.ValidationPass.NAVIGATION;
        var warnings = new java.util.ArrayList<>(navigationWarnings);
        if (opticalCatalogue != null) warnings.addAll(opticalCatalogue.warnings());
        compilationDiagnostics = new CompilationDiagnostics(documentRevision, worldRevision, document.cartographyRevision(),
            source, completed, warnings, opticalCatalogue);
        document.refreshPresentation();
    }
    public void installPathPreview(EditorCaptureIdentity capture, long repositoryRevision, PathPreviewStore preview,
            EditorInspectionWorlds worker, Executor owner, BiConsumer<PathPreviewStore, CompletableFuture<Void>> retire) {
        clearPathPreview();
        previewCapture = capture;
        previewRuntime = runtime;
        previewRepositoryRevision = repositoryRevision;
        previewWorker = worker;
        previewOwner = owner;
        retirePreview = retire;
        pathPreview = preview;
    }

    public PathPreviewStore pathPreview(long geometryRevision, long repositoryRevision) {
        if (previewCapture != null && (previewRuntime != runtime || previewCapture.documentRevision() != document.draftRevision()
                || previewCapture.pathSourceRevision() != document.pathSourceRevision()
                || previewCapture.geometryRevision() != geometryRevision || previewRepositoryRevision != repositoryRevision)) clearPathPreview();
        return pathPreview;
    }

    public CompletableFuture<CompiledPathPreview.Page> readPathPreview(PathPreviewStore preview,
            CompiledPathPreview.Cell cell, long sequence) {
        if (preview == null || preview != pathPreview) throw new IllegalStateException("Path preview has changed");
        var read = previewWorker.submitArtifact(net.methanium.veiled.debug.performance.PerformanceStage.NAVIGATION_ARTIFACT_READ,
            () -> preview.read(cell, sequence));
        if (!read.isDone()) {
            previewReads.add(read);
            read.whenCompleteAsync((ignored, failure) -> previewReads.remove(read), previewOwner);
        }
        return read.copy();
    }

    public void clearPathPreview() {
        if (pathPreview == null) return;
        var preview = pathPreview;
        var retire = retirePreview;
        pathPreview = null;
        previewCapture = null;
        previewRuntime = null;
        previewWorker = null;
        previewOwner = null;
        retirePreview = null;

        // The private read results settle after the worker returns, even when the read fails.
        CompletableFuture<Void> readersFinished = CompletableFuture.allOf(previewReads.toArray(CompletableFuture[]::new))
            .handle((ignored, failure) -> null);
        previewReads.clear();
        retire.accept(preview, readersFinished);
    }

    public CompilationDiagnostics compilationDiagnostics() { return compilationDiagnostics; }

    public List<net.methanium.veiled.map.validation.ValidationIssue> compilationIssues(long documentRevision, long worldRevision) {
        return compilationDiagnostics != null && compilationDiagnostics.appliesTo(documentRevision, worldRevision)
            ? compilationDiagnostics.issues() : List.of();
    }

    public void clearCompilationIssues() {
        compilationDiagnostics = null;
        document.refreshPresentation();
    }

    public MapEditorWorkspace(UUID id, MapEditorDocument document) {
        this.id = id;
        this.document = document;
    }

    public UUID id() { return id; }
    public String mapId() { return document.draft().id(); }
    public String templateId() { return document.draft().worldTemplateId(); }
    public MapEditorDocument document() { return document; }
    public RuntimeMap runtime() { return runtime; }
    public State state() { return state; }
    public EditorSaveState saveState() { return saveState; }
    public long saveStageElapsedNanos() { return System.nanoTime() - stageStarted; }
    public Collection<MapEditorSession> participants() { return List.copyOf(participants.values()); }
    public net.methanium.veiled.map.authoring.progress.EditorSaveProgress progress() { return progress; }
    public void restoreProgress(net.methanium.veiled.map.authoring.progress.EditorSaveProgress retained) {
        if (progress != null && progress.operationId().equals(retained.operationId())) return;
        progress = retained;
        progressSequence = Math.max(progressSequence, retained.sequence());
        document.refreshPresentation();
    }
    public void beginProgress(UUID operation, net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Purpose purpose,
            net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Origin origin) {
        progress = new net.methanium.veiled.map.authoring.progress.EditorSaveProgress(operation, ++progressSequence, purpose, origin,
            net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase.PREPARING,
            net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Outcome.RUNNING,
            net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Finalization.NOT_TERMINAL, null);
    }
    public boolean progressPhase(UUID operation, EditorSaveProgress.Phase phase, EditorSaveProgress.Units compilation) {
        if (progress == null || !progress.operationId().equals(operation)
                || progress.outcome() != EditorSaveProgress.Outcome.RUNNING
                || progress.phase() == phase && java.util.Objects.equals(progress.compilation(), compilation)) return false;
        progress = new EditorSaveProgress(operation, ++progressSequence, progress.purpose(), progress.origin(),
            phase, progress.outcome(), progress.finalization(), null, compilation);
        return true;
    }
    public void finishProgress(UUID operation, net.methanium.veiled.map.publication.PublicationOutcome outcome) {
        if (progress == null || !progress.operationId().equals(operation)
                || progress.outcome() != net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Outcome.RUNNING
                    && progress.finalization() != net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Finalization.RECOVERY_REQUIRED) return;
        var complete = net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Finalization.COMPLETE;
        var recovery = net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Finalization.RECOVERY_REQUIRED;
        net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Outcome state;
        net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Finalization finalization;
        Long revision = null;
        if (outcome instanceof net.methanium.veiled.map.publication.PublicationOutcome.Committed committed) {
            revision = committed.receipt().definition().revision();
            finalization = committed.finalization() == net.methanium.veiled.map.publication.PublicationOutcome.Finalization.COMPLETE ? complete : recovery;
            state = finalization == complete ? net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Outcome.SUCCEEDED
                : net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Outcome.COMMITTED_WITH_PROBLEM;
        } else if (outcome instanceof net.methanium.veiled.map.publication.PublicationOutcome.NotCommitted rejected) {
            finalization = rejected.finalization() == net.methanium.veiled.map.publication.PublicationOutcome.Finalization.COMPLETE ? complete : recovery;
            state = net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Outcome.FAILED;
        } else {
            finalization = recovery;
            state = net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Outcome.RECONCILIATION_REQUIRED;
        }
        progress = new net.methanium.veiled.map.authoring.progress.EditorSaveProgress(operation, ++progressSequence, progress.purpose(), progress.origin(),
            progress.phase(), state, finalization, revision);
    }

    public void ready(RuntimeMap runtime) {
        if (state != State.LOADING) throw new IllegalStateException("Workspace already prepared");
        this.runtime = runtime;
        state = State.READY;
    }

    public MapEditorSession attach(UUID administrator) {
        requireEditable();
        var session = new MapEditorSession(administrator, this);
        if (participants.putIfAbsent(administrator, session) != null) throw new IllegalStateException("Editor already attached");
        document.refreshPresentation();
        return session;
    }

    void recordActor(Actor actor) { lastActor = actor; }
    public Actor lastActor() { return lastActor; }
    public boolean retainedForCheckpoint() { return retainedForCheckpoint; }
    public void retainForCheckpoint() { retainedForCheckpoint = true; }
    public void releaseCheckpointRetention() { retainedForCheckpoint = false; }

    public boolean requiresCheckpoint(long revision, net.methanium.veiled.map.runtime.EditorContentEvidence evidence) {
        return !document.persisted() || hasUnsavedChanges(revision)
            || evidence != net.methanium.veiled.map.runtime.EditorContentEvidence.TRACKED;
    }

    public void retainForPublication() { publicationPending = true; }
    public void releasePublicationRetention() { publicationPending = false; }

    boolean canForget() {
        return participants.isEmpty() && state != State.SAVING && !retainedForCheckpoint && !publicationPending && !requiresReconciliation();
    }

    boolean requiresReconciliation() {
        return progress != null && progress.finalization() == EditorSaveProgress.Finalization.RECOVERY_REQUIRED;
    }

    public void detach(UUID administrator) {
        participants.remove(administrator);
        document.refreshPresentation();
    }

    public void requireEditable() {
        if (state == State.SAVING) throw VeiledOperationException.translated("error.veiled.map.workspace_saving");
        if (state != State.READY) throw new IllegalStateException("Workspace is not editable: " + state);
    }

    public void beginSave() {
        requireEditable();
        state = State.SAVING;
        saveState = EditorSaveState.PREPARING;
        stageStarted = System.nanoTime();
        document.refreshPresentation();
    }

    public void saveStage(EditorSaveState next) {
        if (state != State.SAVING) throw new IllegalStateException("Workspace is not saving");
        if (saveState == next) return;
        net.methanium.veiled.Veiled.LOGGER.info("Map {} stage {} completed in {} ms", mapId(), saveState, saveStageElapsedNanos() / 1_000_000.0);
        saveState = next;
        stageStarted = System.nanoTime();
    }

    public void endSave() {
        saveStage(EditorSaveState.IDLE);
        state = State.READY;
        document.refreshPresentation();
    }

    public boolean hasUnsavedChanges(long worldRevision) {
        return document.dirty() || hasWorldChanges(worldRevision);
    }

    public boolean hasWorldChanges(long worldRevision) { return worldRevision != savedWorldRevision; }

    public void markSaved(long revision, long worldRevision, MapDraftState savedState) {
        document.markSaved(revision, savedState);
        savedWorldRevision = worldRevision;
    }

    public void markSaved(long revision, long worldRevision) {
        document.markSaved(revision);
        savedWorldRevision = worldRevision;
    }
}
