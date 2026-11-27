package net.methanium.veiled.map.authoring;

import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import net.methanium.veiled.map.authoring.HistorySizes.CartographyHistory.CartographyLease;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.validation.CartographyValidator;

public final class MapEditorDocument {
    record CartographyInput(long revision, MapDraftState current, MapDraftState clean) {}
    record CartographyChange(MapDraftState replacement, boolean dirty) {}

    private interface RetainedHistory {
        long bytes();
        long sequence();
        CartographyLease cartography();
    }

    private record HistoryEntry(
        MapDraftState state,
        String author,
        long bytes,
        long sequence,
        CartographyLease cartography
    ) implements RetainedHistory {}

    private record CartographySnapshot(
        CartographyLease cartography,
        long sequence
    ) implements RetainedHistory {
        @Override public long bytes() { return 64; }
    }

    private final MapDraft draft;
    private final Deque<HistoryEntry> undo = new ArrayDeque<>();
    private final Deque<HistoryEntry> redo = new ArrayDeque<>();
    private final Deque<CartographySnapshot> cartographyUndo = new ArrayDeque<>();
    private final Deque<CartographySnapshot> cartographyRedo = new ArrayDeque<>();
    private final HistorySizes.CartographyHistory cartographyHistory = new HistorySizes.CartographyHistory();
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
        draft.resolveLegacyApproaches();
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
    }

    public boolean mutate(Consumer<MapDraft> mutation) {
        return mutate(mutation, "");
    }

    public String undoAuthor() { return undo.isEmpty() ? "" : undo.peek().author(); }
    public long historyBytes() { return Math.addExact(historyBytes, cartographyHistory.bytes()); }

    public boolean mutate(Consumer<MapDraft> mutation, String author) {
        Objects.requireNonNull(mutation);

        MapDraftState previous = draft.snapshot();
        MapDraft candidate = draft.isolatedCopy();
        mutation.accept(candidate);
        MapDraftState next = candidate.snapshot();

        if (next.equals(previous)) return false;

        commitMutation(previous, next, author, !Objects.equals(previous.cartography(), next.cartography()));
        updateDirty();
        return true;
    }

    CartographyInput captureCartography() {
        return new CartographyInput(draftRevision, draft.snapshot(), cleanState);
    }

    boolean owns(CartographyInput input) {
        return draftRevision == input.revision() && cleanState == input.clean();
    }

    void commitCartography(CartographyInput input, CartographyChange change, String author) {
        if (!owns(input)) throw new IllegalStateException("Cartography input changed before commit");
        commitMutation(input.current(), change.replacement(), author, true);
        dirty = change.dirty();
    }

    private void commitMutation(MapDraftState previous, MapDraftState next, String author, boolean cartographyChanged) {
        long bytes = HistorySizes.draft(previous);
        var previousCartography = cartographyChanged ? retain(previous.cartography()) : null;
        var previousHistory = retain(previous, author, bytes);

        draft.restore(next);
        if (!previous.paths().equals(next.paths())) pathSourceRevision++;
        if (cartographyChanged) {
            push(cartographyUndo, previousCartography);
            clearHistory(cartographyRedo);
        }
        push(undo, previousHistory);
        clearHistory(redo);
        recordHistoryChange(cartographyChanged);
    }

    private void recordHistoryChange(boolean cartographyChanged) {
        trimHistory();
        draftRevision++;
        if (cartographyChanged) cartographyRevision++;
        viewRevision++;
    }

    public boolean undo() { return moveHistory(undo, redo); }
    public boolean redo() { return moveHistory(redo, undo); }

    private boolean moveHistory(Deque<HistoryEntry> from, Deque<HistoryEntry> to) {
        if (from.isEmpty()) return false;
        var current = draft.snapshot();
        var replacement = retain(current, from.peek().author(), HistorySizes.draft(current));
        HistoryEntry entry = from.pop();
        push(to, replacement);
        CartographyDefinition previousCartography = draft.cartography();
        var previousPaths = draft.paths();
        draft.restore(entry.state());
        release(entry);
        if (!previousPaths.equals(draft.paths())) pathSourceRevision++;
        positionalGeneration++;
        boolean cartographyChanged = !Objects.equals(previousCartography, draft.cartography());
        if (cartographyChanged) {
            clearHistory(cartographyUndo);
            clearHistory(cartographyRedo);
        }
        recordHistoryChange(cartographyChanged);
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
        long bytes = HistorySizes.draft(previous);
        var replacementCartography = retain(previous.cartography());
        var replacementHistory = retain(previous, "", bytes);
        CartographySnapshot entry = from.pop();
        push(to, replacementCartography);
        draft.setCartography(entry.cartography().definition());
        release(entry);

        push(undo, replacementHistory);
        clearHistory(redo);
        recordHistoryChange(true);
        updateDirty();
        return true;
    }

    public void markSaved(long revision) {
        markSaved(revision, draft.snapshot());
    }

    public void markSaved(long revision, MapDraftState savedState) {
        cleanState = Objects.requireNonNull(savedState);
        baseMapRevision = revision;
        persisted = true;
        updateDirty();
        viewRevision++;
    }

    void discardHistory() {
        clearHistory(undo);
        clearHistory(redo);
        clearHistory(cartographyUndo);
        clearHistory(cartographyRedo);
        historyBytes = 0;
    }

    private void updateDirty() {
        dirty = !draft.snapshot().equals(cleanState);
    }

    private HistoryEntry retain(MapDraftState state, String author, long bytes) {
        return new HistoryEntry(state, author, bytes, nextHistorySequence++, cartographyHistory.retain(state.cartography()));
    }

    private CartographySnapshot retain(CartographyDefinition definition) {
        return new CartographySnapshot(cartographyHistory.retain(definition), nextHistorySequence++);
    }

    private <T extends RetainedHistory> void push(Deque<T> history, T entry) {
        history.push(entry);
        historyBytes += entry.bytes();
    }

    private void release(RetainedHistory entry) {
        historyBytes -= entry.bytes();
        entry.cartography().close();
    }

    private void clearHistory(Deque<? extends RetainedHistory> history) {
        while (!history.isEmpty()) {
            release(history.removeFirst());
        }
    }

    private void trimHistory() {
        while (historyBytes() > historyBudget) {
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
            release(oldest.removeLast());
        }
    }
}
