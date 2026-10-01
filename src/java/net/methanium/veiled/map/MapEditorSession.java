package net.methanium.veiled.map;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.UUID;
import java.util.function.Consumer;

public final class MapEditorSession {
    private final UUID administrator;
    private final UUID sessionId = UUID.randomUUID();
    private final MapDraft draft;
    private final Deque<MapDraftState> undo = new ArrayDeque<>();
    private final Deque<MapDraftState> redo = new ArrayDeque<>();
    private boolean dirty;
    private long draftRevision;
    private long viewRevision;
    private long baseMapRevision;
    private boolean persisted;
    private MapDraftState cleanState;

    public MapEditorSession(UUID administrator, MapDraft draft) {
        this(administrator, draft, 0L, false);
    }

    public MapEditorSession(UUID administrator, MapDraft draft, long baseMapRevision, boolean persisted) {
        this.administrator = administrator;
        this.draft = draft;
        this.cleanState = draft.snapshot();
        this.baseMapRevision = baseMapRevision;
        this.persisted = persisted;
    }

    public UUID administrator() { return administrator; }
    public UUID sessionId() { return sessionId; }
    public MapDraft draft() { return draft; }
    public boolean dirty() { return dirty; }
    public boolean canUndo() { return !undo.isEmpty(); }
    public boolean canRedo() { return !redo.isEmpty(); }
    public long draftRevision() { return draftRevision; }
    public long viewRevision() { return viewRevision; }
    public long baseMapRevision() { return baseMapRevision; }
    public boolean persisted() { return persisted; }
    public void refreshPresentation() { viewRevision++; }

    public boolean mutate(Consumer<MapDraft> mutation) {
        MapDraftState previous = draft.snapshot();
        mutation.accept(draft);
        MapDraftState current = draft.snapshot();
        if (current.equals(previous)) return false;
        undo.push(previous);
        redo.clear();
        draftRevision++;
        viewRevision++;
        updateDirty();
        return true;
    }

    public boolean undo() {
        if (undo.isEmpty()) return false;
        redo.push(draft.snapshot());
        draft.restore(undo.pop());
        draftRevision++;
        viewRevision++;
        updateDirty();
        return true;
    }

    public boolean redo() {
        if (redo.isEmpty()) return false;
        undo.push(draft.snapshot());
        draft.restore(redo.pop());
        draftRevision++;
        viewRevision++;
        updateDirty();
        return true;
    }

    public void markSaved(long revision) {
        baseMapRevision = revision;
        persisted = true;
        cleanState = draft.snapshot();
        undo.clear();
        redo.clear();
        dirty = false;
        viewRevision++;
    }

    private void updateDirty() {
        dirty = !draft.snapshot().equals(cleanState);
    }
}
