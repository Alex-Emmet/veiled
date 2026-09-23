package net.methanium.veiled.map;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.UUID;
import java.util.function.Consumer;

public final class MapEditorSession {
    private final UUID administrator;
    private final MapDraft draft;
    private final Deque<MapDraftState> undo = new ArrayDeque<>();
    private final Deque<MapDraftState> redo = new ArrayDeque<>();
    private boolean dirty;

    public MapEditorSession(UUID administrator, MapDraft draft) {
        this.administrator = administrator;
        this.draft = draft;
    }

    public UUID administrator() { return administrator; }
    public MapDraft draft() { return draft; }
    public boolean dirty() { return dirty; }

    public void mutate(Consumer<MapDraft> mutation) {
        MapDraftState previous = draft.snapshot();
        mutation.accept(draft);
        undo.push(previous);
        redo.clear();
        dirty = true;
    }

    public void undo() {
        if (undo.isEmpty()) return;
        redo.push(draft.snapshot());
        draft.restore(undo.pop());
        dirty = true;
    }

    public void redo() {
        if (redo.isEmpty()) return;
        undo.push(draft.snapshot());
        draft.restore(redo.pop());
        dirty = true;
    }
}
