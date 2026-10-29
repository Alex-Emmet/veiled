package net.methanium.veiled.map;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.server.VeiledOperationException;

public final class MapEditorWorkspace {
    public enum State { LOADING, READY, SAVING, CLOSING, FAILED }
    private final UUID id;
    private final MapEditorDocument document;
    private final Map<UUID, MapEditorSession> participants = new LinkedHashMap<>();
    private RuntimeMap runtime;
    private State state = State.LOADING;
    private EditorSaveState saveState = EditorSaveState.IDLE;
    private long stageStarted;
    private long savedWorldRevision;
    private CompilationDiagnostics compilationDiagnostics;

    public record CompilationDiagnostics(long documentRevision, long worldRevision,
            List<net.methanium.veiled.map.validation.ValidationIssue> issues) {
        public CompilationDiagnostics { issues = List.copyOf(issues); }
        public boolean appliesTo(long documentRevision, long worldRevision) {
            return this.documentRevision == documentRevision && this.worldRevision == worldRevision;
        }
    }

    public void recordCompilationIssues(long documentRevision, long worldRevision,
            List<net.methanium.veiled.map.validation.ValidationIssue> issues) {
        compilationDiagnostics = new CompilationDiagnostics(documentRevision, worldRevision, issues);
        document.refreshPresentation();
    }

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
        if (runtime.level() != null) runtime.level().players().forEach(player -> player.closeContainer());
        state = State.SAVING;
        EditorWorldMutationTracker.protect(runtime.level());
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
        EditorWorldMutationTracker.unprotect(runtime.level());
        state = State.READY;
        document.refreshPresentation();
    }

    public boolean hasUnsavedChanges(long worldRevision) {
        return document.dirty() || hasWorldChanges(worldRevision);
    }

    public boolean hasWorldChanges(long worldRevision) { return worldRevision != savedWorldRevision; }

    public void markSaved(long revision, long worldRevision) {
        document.markSaved(revision);
        savedWorldRevision = worldRevision;
    }
}
