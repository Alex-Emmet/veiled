package net.methanium.veiled.client.screen;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Collections;
import net.methanium.veiled.client.CartographyEditClient.SubmissionTicket;

final class CartographyEditorForms {
    record FormKey(String pageId, String section, String objectId) {}

    static final class FormDraft {
        private final Map<String, String> initialValues = new HashMap<>();
        private final Map<String, String> values = new HashMap<>();
        private Object baselineObject;
        private long baselineRevision;
        private boolean conflict;
        private boolean objectMissing;
        private SubmissionTicket pending;

        private FormDraft(Object baselineObject, long baselineRevision) {
            this.baselineObject = baselineObject;
            this.baselineRevision = baselineRevision;
        }

        Map<String, String> values() { return pending == null ? values : Collections.unmodifiableMap(values); }
        String value(String field) { return values.get(field); }
        void setValue(String field, String value) {
            if (pending != null) throw new IllegalStateException("Cannot edit a pending form");
            values.put(field, value);
        }
        void registerField(String field, String initialValue) {
            initialValues.putIfAbsent(field, initialValue);
            values.putIfAbsent(field, initialValue);
        }
        boolean pending() { return pending != null; }
        void beginSubmission(SubmissionTicket ticket) {
            if (pending != null) throw new IllegalStateException("Form already has a pending submission");
            pending = Objects.requireNonNull(ticket);
        }
        void finishSubmission() { pending = null; }
        boolean dirty() {
            return initialValues.entrySet().stream()
                .anyMatch(entry -> !Objects.equals(entry.getValue(), values.get(entry.getKey())));
        }
        boolean conflicted() { return conflict; }
        boolean objectMissing() { return objectMissing; }
    }

    private final Map<FormKey, FormDraft> drafts = new HashMap<>();

    FormDraft open(FormKey key, Object baselineObject, long revision) {
        FormDraft draft = drafts.computeIfAbsent(key, ignored -> new FormDraft(baselineObject, revision));
        observeServer(key, baselineObject, revision);
        return draft;
    }

    FormDraft draft(FormKey key) { return drafts.get(key); }

    boolean dirty(FormKey key) {
        FormDraft draft = drafts.get(key);
        return draft != null && draft.dirty();
    }

    boolean anyDirty() { return drafts.values().stream().anyMatch(FormDraft::dirty); }
    List<FormKey> dirtyKeys() {
        return drafts.entrySet().stream()
            .filter(entry -> entry.getValue().dirty() || entry.getValue().pending())
            .map(Map.Entry::getKey)
            .toList();
    }
    boolean anyConflicted() { return drafts.values().stream().anyMatch(FormDraft::conflicted); }
    boolean conflicted(FormKey key) {
        FormDraft draft = drafts.get(key);
        return draft != null && draft.conflicted();
    }

    void observeServer(FormKey key, Object currentObject, long revision) {
        observeServer(key, currentObject, revision, currentObject == null);
    }

    void observeServer(FormKey key, Object currentObject, long revision, boolean objectMissing) {
        FormDraft draft = drafts.get(key);
        if (draft == null || draft.pending() || revision <= draft.baselineRevision) return;
        if (!Objects.equals(draft.baselineObject, currentObject)) {
            if (draft.dirty()) {
                draft.conflict = true;
                draft.objectMissing = objectMissing;
            } else {
                draft.baselineObject = currentObject;
                draft.baselineRevision = revision;
                draft.initialValues.clear();
                draft.values.clear();
                draft.conflict = false;
                draft.objectMissing = objectMissing;
            }
        } else {
            draft.baselineRevision = revision;
        }
    }

    void keepLocal(FormKey key, Object currentObject, long revision) {
        FormDraft draft = require(key);
        draft.baselineObject = currentObject;
        draft.baselineRevision = revision;
        draft.conflict = false;
        draft.objectMissing = currentObject == null;
    }

    void reload(FormKey key, Object currentObject, long revision) {
        FormDraft draft = require(key);
        draft.baselineObject = currentObject;
        draft.baselineRevision = revision;
        draft.initialValues.clear();
        draft.values.clear();
        draft.conflict = false;
        draft.objectMissing = currentObject == null;
    }

    void beginSubmission(FormKey key, SubmissionTicket ticket) { require(key).beginSubmission(ticket); }

    void accept(FormKey key) {
        FormDraft draft = require(key);
        draft.finishSubmission();
        drafts.remove(key);
    }

    void reject(FormKey key, Object currentObject, long revision, boolean objectMissing) {
        FormDraft draft = require(key);
        draft.finishSubmission();
        observeServer(key, currentObject, revision, objectMissing);
    }

    void reject(FormKey key) { require(key).finishSubmission(); }

    void discard(FormKey key) {
        FormDraft draft = drafts.get(key);
        if (draft == null) return;
        if (draft.pending()) throw new IllegalStateException("Cannot discard a pending submission");
        drafts.remove(key);
    }

    void discardUnsubmitted() {
        drafts.entrySet().removeIf(entry -> !entry.getValue().pending());
    }

    void remove(FormKey key) { discard(key); }

    private FormDraft require(FormKey key) {
        FormDraft draft = drafts.get(key);
        if (draft == null) throw new IllegalStateException("Unknown cartography form: " + key);
        return draft;
    }
}
