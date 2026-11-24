package net.methanium.veiled.map.authoring;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.validation.*;

import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.validation.CartographySizeBudget;
import net.methanium.veiled.map.cartography.validation.CartographyValidator;

public final class MapEditorDocument {
    private interface RetainedHistory {
        long bytes();
        long sequence();
    }

    private record HistoryEntry(
        MapDraftState state,
        String author,
        long bytes,
        long sequence
    ) implements RetainedHistory {}

    private record CartographySnapshot(
        CartographyDefinition definition,
        long bytes,
        long sequence
    ) implements RetainedHistory {}

    private final MapDraft draft;
    private final Deque<HistoryEntry> undo = new ArrayDeque<>();
    private final Deque<HistoryEntry> redo = new ArrayDeque<>();
    private final Deque<CartographySnapshot> cartographyUndo = new ArrayDeque<>();
    private final Deque<CartographySnapshot> cartographyRedo = new ArrayDeque<>();
    private final long historyBudget;
    private long historyBytes;
    private long nextHistorySequence;
    private boolean dirty;
    private long draftRevision;
    private long pathSourceRevision;
    private long positionalGeneration;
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
    public MapDraftState snapshot() { return draft.snapshot(); }
    public boolean dirty() { return dirty; }
    public boolean canUndo() { return !undo.isEmpty(); }
    public boolean canRedo() { return !redo.isEmpty(); }
    public long draftRevision() { return draftRevision; }
    public long pathSourceRevision() { return pathSourceRevision; }
    public long positionalGeneration() { return positionalGeneration; }
    void positionalStructureChanged() { positionalGeneration++; }
    public long cartographyRevision() { return cartographyRevision; }
    public long viewRevision() { return viewRevision; }
    public long baseMapRevision() { return baseMapRevision; }
    public boolean persisted() { return persisted; }
    public void refreshPresentation() { viewRevision++; }

    public void initializeNormalized(UnaryOperator<MapDraft> normalizer) {
        if (draftRevision != 0 || dirty || !undo.isEmpty() || !redo.isEmpty())
            throw new IllegalStateException("Document has already been edited");
        MapDraft candidate = draft.isolatedCopy();
        MapDraft normalized = Objects.requireNonNull(normalizer.apply(candidate));
        var previousPaths = draft.paths();
        draft.restore(normalized.snapshot());
        if (!previousPaths.equals(draft.paths())) pathSourceRevision++;
        cleanState = draft.snapshot();
        dirty = false;
    }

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
        Objects.requireNonNull(mutation);

        MapDraftState previous = draft.snapshot();
        MapDraft candidate = draft.isolatedCopy();
        mutation.accept(candidate);
        MapDraftState next = candidate.snapshot();

        if (next.equals(previous)) return false;

        boolean cartographyChanged = !Objects.equals(previous.cartography(), next.cartography());
        long previousBytes = HistorySizes.fullState(previous);
        long previousCartographyBytes = cartographyChanged
            ? HistorySizes.cartography(previous.cartography())
            : 0L;

        draft.restore(next);
        if (!previous.paths().equals(next.paths())) pathSourceRevision++;
        if (cartographyChanged) {
            pushCartography(cartographyUndo, previous.cartography(), previousCartographyBytes);
            clearHistory(cartographyRedo);
            cartographyRevision++;
        }
        push(undo, previous, author, previousBytes);
        clearHistory(redo);
        trimHistory();
        draftRevision++;
        viewRevision++;
        updateDirty();
        return true;
    }

    public boolean undo() { return moveHistory(undo, redo); }
    public boolean redo() { return moveHistory(redo, undo); }

    private boolean moveHistory(Deque<HistoryEntry> from, Deque<HistoryEntry> to) {
        if (from.isEmpty()) return false;
        HistoryEntry entry = from.pop();
        historyBytes -= entry.bytes();
        push(to, draft.snapshot(), entry.author());
        CartographyDefinition previousCartography = draft.cartography();
        var previousPaths = draft.paths();
        draft.restore(entry.state());
        if (!previousPaths.equals(draft.paths())) pathSourceRevision++;
        positionalGeneration++;
        if (!Objects.equals(previousCartography, draft.cartography())) {
            clearHistory(cartographyUndo);
            clearHistory(cartographyRedo);
            cartographyRevision++;
        }
        trimHistory();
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

        MapDraftState previous = draft.snapshot();
        CartographyDefinition current = draft.cartography();
        CartographySnapshot entry = from.pop();
        historyBytes -= entry.bytes();
        pushCartography(to, current);
        draft.setCartography(entry.definition());

        push(undo, previous, "");
        clearHistory(redo);
        trimHistory();
        draftRevision++;
        cartographyRevision++;
        viewRevision++;
        updateDirty();
        return true;
    }

    public void markSaved(long revision) {
        baseMapRevision = revision;
        persisted = true;
        cleanState = draft.snapshot();
        clearHistory(undo);
        clearHistory(redo);
        clearHistory(cartographyUndo);
        clearHistory(cartographyRedo);
        historyBytes = 0;
        dirty = false;
        viewRevision++;
    }

    public void markSaved(long revision, MapDraftState savedState) {
        if (draft.snapshot().equals(savedState)) {
            markSaved(revision);
            return;
        }
        baseMapRevision = revision;
        persisted = true;
        cleanState = savedState;
        updateDirty();
        viewRevision++;
    }

    private void updateDirty() {
        dirty = !draft.snapshot().equals(cleanState);
    }

    private void push(Deque<HistoryEntry> history, MapDraftState state, String author) {
        push(history, state, author, HistorySizes.fullState(state));
    }

    private void push(Deque<HistoryEntry> history, MapDraftState state, String author, long bytes) {
        history.push(new HistoryEntry(state, author, bytes, nextHistorySequence++));
        historyBytes += bytes;
    }

    private void pushCartography(
            Deque<CartographySnapshot> history,
            CartographyDefinition definition
    ) {
        pushCartography(history, definition, HistorySizes.cartography(definition));
    }

    private void pushCartography(
            Deque<CartographySnapshot> history,
            CartographyDefinition definition,
            long bytes
    ) {
        history.push(new CartographySnapshot(definition, bytes, nextHistorySequence++));
        historyBytes += bytes;
    }

    private void clearHistory(Deque<? extends RetainedHistory> history) {
        while (!history.isEmpty()) {
            historyBytes -= history.removeFirst().bytes();
        }
    }

    private void trimHistory() {
        while (historyBytes > historyBudget) {
            List<Deque<? extends RetainedHistory>> histories = List.of(
                undo,
                redo,
                cartographyUndo,
                cartographyRedo
            );

            Deque<? extends RetainedHistory> oldest = histories.stream()
                .filter(history -> !history.isEmpty())
                .min(Comparator.comparingLong(history -> history.peekLast().sequence()))
                .orElse(null);

            if (oldest == null) break;
            historyBytes -= oldest.removeLast().bytes();
        }
    }
}
