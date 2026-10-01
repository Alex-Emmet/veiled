package net.methanium.veiled.map;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.UUID;
import java.util.function.Consumer;

public final class MapEditorSession {
    private final UUID administrator;
    private final UUID sessionId = UUID.randomUUID();
    private final MapDraft draft;
    private final MapDraftState initialState;
    private final Deque<MapDraftState> undo = new ArrayDeque<>();
    private final Deque<MapDraftState> redo = new ArrayDeque<>();
    private boolean dirty;
    private long editorRevision;

    public MapEditorSession(UUID administrator, MapDraft draft) {
        this.administrator = administrator;
        this.draft = draft;
        this.initialState = draft.snapshot();
    }

    public UUID administrator() { return administrator; }
    public UUID sessionId() { return sessionId; }
    public MapDraft draft() { return draft; }
    public boolean dirty() { return dirty; }
    public boolean canUndo() { return !undo.isEmpty(); }
    public boolean canRedo() { return !redo.isEmpty(); }
    public long editorRevision() { return editorRevision; }
    public void refreshPresentation() { editorRevision++; }

    public boolean mutate(Consumer<MapDraft> mutation) {
        MapDraftState previous = draft.snapshot();
        mutation.accept(draft);
        MapDraftState current = draft.snapshot();
        if (current.equals(previous)) return false;
        undo.push(previous);
        redo.clear();
        editorRevision++;
        updateDirty();
        return true;
    }

    public boolean undo() {
        if (undo.isEmpty()) return false;
        redo.push(draft.snapshot());
        draft.restore(undo.pop());
        editorRevision++;
        updateDirty();
        return true;
    }

    public boolean redo() {
        if (redo.isEmpty()) return false;
        undo.push(draft.snapshot());
        draft.restore(redo.pop());
        editorRevision++;
        updateDirty();
        return true;
    }

    private void updateDirty() {
        dirty = !draft.snapshot().equals(initialState);
    }
}
