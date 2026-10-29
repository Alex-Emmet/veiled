package net.methanium.veiled.map;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.ArrayDeque;
import java.util.function.Consumer;
import net.methanium.veiled.map.cartography.CartographyDefinition;
import net.methanium.veiled.map.cartography.CartographySizeBudget;
import net.methanium.veiled.map.cartography.CartographyValidator;

public final class MapEditorDocument {
    private final MapDraft draft;
    private record HistoryEntry(MapDraftState state, String author, long bytes) {}
    private final Deque<HistoryEntry> undo = new ArrayDeque<>();
    private final Deque<HistoryEntry> redo = new ArrayDeque<>();
    private record CartographySnapshot(CartographyDefinition definition) {}
    private final Deque<CartographySnapshot> cartographyUndo = new ArrayDeque<>();
    private final Deque<CartographySnapshot> cartographyRedo = new ArrayDeque<>();
    private static final int CARTOGRAPHY_HISTORY_LIMIT = 64;
    private final long historyBudget;
    private long historyBytes;
    private boolean dirty;
    private long draftRevision;
    private long cartographyRevision;
    private long viewRevision;
    private long baseMapRevision;
    private boolean persisted;
    private MapDraftState cleanState;
    private final CartographySizeBudget cartographySize = new CartographySizeBudget();

    public MapEditorDocument(MapDraft draft) {
        this(draft, 0L, false);
    }

    public MapEditorDocument(MapDraft draft, long baseMapRevision, boolean persisted) {
        this(draft, baseMapRevision, persisted, Long.getLong("veiled.cartography.historyBytes", 64L * 1024 * 1024));
    }

    public MapEditorDocument(MapDraft draft, long baseMapRevision, boolean persisted, long historyBudget) {
        if (historyBudget < 0) throw new IllegalArgumentException("Negative history budget");
        this.historyBudget = historyBudget;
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
    public long cartographyRevision() { return cartographyRevision; }
    public long viewRevision() { return viewRevision; }
    public long baseMapRevision() { return baseMapRevision; }
    public boolean persisted() { return persisted; }
    public void refreshPresentation() { viewRevision++; }

    public void validateCartographyMutation(CartographyDefinition replacement) {
        CartographyValidator.requireValidMutation(draft.cartography(), replacement);
        cartographySize.requireWithinLimit(replacement);
    }

    public boolean mutate(Consumer<MapDraft> mutation) {
        return mutate(mutation, "");
    }

    public String undoAuthor() { return undo.isEmpty() ? "" : undo.peek().author(); }
    public long historyBytes() { return historyBytes; }

    public boolean mutate(Consumer<MapDraft> mutation, String author) {
        MapDraftState previous = draft.snapshot();
        mutation.accept(draft);
        MapDraftState current = draft.snapshot();
        if (current.equals(previous)) return false;
        if (!java.util.Objects.equals(current.cartography(), previous.cartography())) {
            cartographyUndo.push(new CartographySnapshot(previous.cartography()));
            trimCartographyHistory(cartographyUndo);
            cartographyRedo.clear();
            cartographyRevision++;
        }
        push(undo, previous, author);
        for (var entry : redo) historyBytes -= entry.bytes();
        redo.clear();
        trimHistory();
        draftRevision++;
        viewRevision++;
        updateDirty();
        return true;
    }

    public boolean undo() {
        if (undo.isEmpty()) return false;
        var entry = undo.pop(); historyBytes -= entry.bytes();
        push(redo, draft.snapshot(), entry.author());
        var previous = draft.cartography();
        draft.restore(entry.state());
        trimHistory();
        if (!java.util.Objects.equals(previous, draft.cartography())) {
            cartographyUndo.clear(); cartographyRedo.clear(); cartographyRevision++;
        }
        draftRevision++;
        viewRevision++;
        updateDirty();
        return true;
    }

    public boolean redo() {
        if (redo.isEmpty()) return false;
        var entry = redo.pop(); historyBytes -= entry.bytes();
        push(undo, draft.snapshot(), entry.author());
        var previous = draft.cartography();
        draft.restore(entry.state());
        trimHistory();
        if (!java.util.Objects.equals(previous, draft.cartography())) {
            cartographyUndo.clear(); cartographyRedo.clear(); cartographyRevision++;
        }
        draftRevision++;
        viewRevision++;
        updateDirty();
        return true;
    }

    public boolean undoCartography() { return moveCartography(cartographyUndo, cartographyRedo); }
    public boolean redoCartography() { return moveCartography(cartographyRedo, cartographyUndo); }
    public boolean canUndoCartography() { return !cartographyUndo.isEmpty(); }
    public boolean canRedoCartography() { return !cartographyRedo.isEmpty(); }

    private boolean moveCartography(Deque<CartographySnapshot> from, Deque<CartographySnapshot> to) {
        if (from.isEmpty()) return false;
        var previous = draft.snapshot();
        var current = draft.cartography();
        var replacement = from.pop().definition();
        to.push(new CartographySnapshot(current));
        trimCartographyHistory(to);
        draft.setCartography(replacement);
        push(undo, previous, "");
        for (var entry : redo) historyBytes -= entry.bytes();
        redo.clear();
        trimHistory();
        draftRevision++;
        cartographyRevision++;
        viewRevision++;
        updateDirty();
        return true;
    }

    private static void trimCartographyHistory(Deque<CartographySnapshot> history) {
        while (history.size() > CARTOGRAPHY_HISTORY_LIMIT) history.removeLast();
    }

    public void markSaved(long revision) {
        baseMapRevision = revision;
        persisted = true;
        cleanState = draft.snapshot();
        undo.clear();
        redo.clear();
        cartographyUndo.clear(); cartographyRedo.clear();
        historyBytes = 0;
        dirty = false;
        viewRevision++;
    }

    private void updateDirty() {
        dirty = !draft.snapshot().equals(cleanState);
    }

    private void push(Deque<HistoryEntry> history, MapDraftState state, String author) {
        // Conservative retained-size estimate. Shared immutable objects are counted per entry.
        long bytes = 2048L + state.displayName().length() * 2L
            + state.playerSlots().size() * 512L + state.executionPositions().size() * 256L;
        if (state.cartography() != null) for (var page : state.cartography().pages()) {
            bytes += 1024L + page.displayName().length() * 2L + page.worldRegions().size() * 512L;
            for (var tile : page.drawing().pixels().tiles()) bytes += 96L + tile.encodedBytes();
            for (var element : page.drawing().elements()) if (element instanceof net.methanium.veiled.map.cartography.MapElement.Label label)
                bytes += 256L + label.text().length() * 2L;
            for (var hotspot : page.hotspots()) bytes += 512L + hotspot.label().length() * 2L + hotspot.polygon().size() * 64L;
        }
        history.push(new HistoryEntry(state, author, bytes)); historyBytes += bytes;
    }

    private void trimHistory() {
        while (historyBytes > historyBudget && (!undo.isEmpty() || !redo.isEmpty())) {
            var removed = !undo.isEmpty() ? undo.removeLast() : redo.removeLast();
            historyBytes -= removed.bytes();
        }
    }
}
