package net.methanium.veiled.map;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.Consumer;

public final class MapEditorDocument {
    private final MapDraft draft;
    private final Deque<MapDraftState> undo = new ArrayDeque<>();
    private final Deque<MapDraftState> redo = new ArrayDeque<>();
    private final Deque<String> undoAuthors = new ArrayDeque<>();
    private final Deque<String> redoAuthors = new ArrayDeque<>();
    private boolean dirty;
    private long draftRevision;
    private long viewRevision;
    private long baseMapRevision;
    private boolean persisted;
    private MapDraftState cleanState;

    public MapEditorDocument(MapDraft draft) {
        this(draft, 0L, false);
    }

    public MapEditorDocument(MapDraft draft, long baseMapRevision, boolean persisted) {
        this.draft = draft;
        this.cleanState = draft.snapshot();
        this.baseMapRevision = baseMapRevision;
        this.persisted = persisted;
    }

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
        return mutate(mutation, "");
    }

    public String undoAuthor() { return undoAuthors.isEmpty() ? "" : undoAuthors.peek(); }

    public boolean mutate(Consumer<MapDraft> mutation, String author) {
        MapDraftState previous = draft.snapshot();
        mutation.accept(draft);
        MapDraftState current = draft.snapshot();
        if (current.equals(previous)) return false;
        undo.push(previous);
        undoAuthors.push(author);
        redo.clear();
        redoAuthors.clear();
        draftRevision++;
        viewRevision++;
        updateDirty();
        return true;
    }

    public boolean undo() {
        if (undo.isEmpty()) return false;
        redo.push(draft.snapshot());
        redoAuthors.push(undoAuthors.pop());
        draft.restore(undo.pop());
        draftRevision++;
        viewRevision++;
        updateDirty();
        return true;
    }

    public boolean redo() {
        if (redo.isEmpty()) return false;
        undo.push(draft.snapshot());
        undoAuthors.push(redoAuthors.pop());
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
        undoAuthors.clear();
        redoAuthors.clear();
        dirty = false;
        viewRevision++;
    }

    private void updateDirty() {
        dirty = !draft.snapshot().equals(cleanState);
    }
}
