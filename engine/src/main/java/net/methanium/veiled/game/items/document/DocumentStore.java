package net.methanium.veiled.game.items.document;

import net.methanium.veiled.game.items.item.transaction.PreparedItemCompanion;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class DocumentStore {
    private final Map<UUID, DocumentRecord> documents = new HashMap<>();
    private final Map<UUID, NotebookState> notebooks = new HashMap<>();
    private final Map<UUID, UUID> physicalDocuments = new HashMap<>();

    public NotebookState createNotebook(UUID itemId) {
        if (notebooks.containsKey(itemId)) throw new IllegalStateException("Notebook already initialized");
        List<UUID> pages = new ArrayList<>(20);
        for (int i = 0; i < 20; i++) {
            UUID pageId = UUID.randomUUID();
            pages.add(pageId);
            documents.put(pageId, new DocumentRecord(pageId, DocumentRecord.Kind.NOTEBOOK_PAGE,
                "", 0, true, itemId, null, List.of(), null));
        }
        NotebookState state = new NotebookState(itemId, pages);
        notebooks.put(itemId, state);
        return state;
    }

    public NotebookState notebook(UUID itemId) {
        NotebookState state = notebooks.get(itemId);
        if (state == null) throw new IllegalArgumentException("Unknown notebook");
        return state;
    }

    public boolean hasNotebook(UUID itemId) { return notebooks.containsKey(itemId); }

    public DocumentRecord require(UUID documentId) {
        DocumentRecord document = documents.get(documentId);
        if (document == null) throw new IllegalArgumentException("Unknown document");
        return document;
    }

    public DocumentRecord notebookPage(UUID itemId, int index) {
        if (index < 0 || index >= 20) throw new IllegalArgumentException("Invalid notebook page");
        UUID pageId = notebook(itemId).pageIds().get(index);
        return pageId == null ? null : require(pageId);
    }

    public DocumentRecord edit(UUID documentId, long revision, String text) {
        DocumentRecord document = require(documentId);
        if (document.revision() != revision) throw new StaleDocumentRevisionException();
        DocumentRecord edited = document.edit(text);
        documents.put(documentId, edited);
        return edited;
    }

    public DocumentRecord detach(UUID documentId, UUID author) {
        DocumentRecord detached = require(documentId).detach(author);
        documents.put(documentId, detached);
        return detached;
    }

    public void replaceNotebook(NotebookState state) {
        if (!notebooks.containsKey(state.itemId())) throw new IllegalArgumentException("Unknown notebook");
        notebooks.put(state.itemId(), state);
    }

    public PreparedItemCompanion prepareNotebookTearOut(NotebookState nextNotebook, DocumentRecord detachedPage,
            UUID itemId, long expectedPageRevision) {
        NotebookState current = notebooks.get(nextNotebook.itemId());
        DocumentRecord currentPage = documents.get(detachedPage.id());
        if (current == null || currentPage == null || physicalDocuments.containsKey(itemId)
                || !current.pageIds().contains(detachedPage.id()) || detachedPage.editable()
                || detachedPage.kind() != DocumentRecord.Kind.TORN_PAGE
                || currentPage.revision() != expectedPageRevision
                || detachedPage.revision() != expectedPageRevision + 1) {
            throw new IllegalStateException("Notebook page changed before tear-out");
        }
        return new PreparedItemCompanion() {
            @Override public void validateCurrent() {
                if (notebooks.get(nextNotebook.itemId()) != current || documents.get(detachedPage.id()) != currentPage
                        || physicalDocuments.containsKey(itemId)) {
                    throw new IllegalStateException("Notebook page changed before tear-out");
                }
            }

            @Override public void applyPrepared() {
                notebooks.put(nextNotebook.itemId(), nextNotebook);
                documents.put(detachedPage.id(), detachedPage);
                physicalDocuments.put(itemId, detachedPage.id());
            }
        };
    }

    public void attachPhysicalItem(UUID itemId, UUID documentId) {
        require(documentId);
        if (physicalDocuments.putIfAbsent(itemId, documentId) != null) {
            throw new IllegalStateException("Physical document already linked");
        }
    }

    public UUID documentForItem(UUID itemId) {
        UUID documentId = physicalDocuments.get(itemId);
        if (documentId == null) throw new IllegalArgumentException("Item is not a document");
        return documentId;
    }

    public DocumentRecord transform(UUID documentId, DocumentRecord.Kind kind, UUID author, UUID recipient) {
        DocumentRecord transformed = require(documentId).transform(kind, author, recipient);
        documents.put(documentId, transformed);
        return transformed;
    }

    public PreparedItemCompanion prepareTransform(long expectedRevision, DocumentRecord proposed) {
        DocumentRecord current = require(proposed.id());
        if (current.revision() != expectedRevision) throw new StaleDocumentRevisionException();
        return new PreparedItemCompanion() {
            @Override public void validateCurrent() {
                if (documents.get(proposed.id()) != current) throw new StaleDocumentRevisionException();
            }

            @Override public void applyPrepared() {
                documents.put(proposed.id(), proposed);
            }
        };
    }

    public DocumentRecord sign(UUID documentId, UUID signer) {
        DocumentRecord signed = require(documentId).sign(signer);
        documents.put(documentId, signed);
        return signed;
    }

    public PreparedItemCompanion prepareSignatureAndAttach(long expectedRevision, DocumentRecord proposed,
            UUID physicalItemId, UUID documentId) {
        DocumentRecord current = require(documentId);
        if (!documentId.equals(proposed.id()) || current.revision() != expectedRevision) {
            throw new StaleDocumentRevisionException();
        }
        if (physicalDocuments.containsKey(physicalItemId)) {
            throw new IllegalStateException("Physical document already linked");
        }
        return new PreparedItemCompanion() {
            @Override public void validateCurrent() {
                if (documents.get(documentId) != current) throw new StaleDocumentRevisionException();
                if (physicalDocuments.containsKey(physicalItemId)) {
                    throw new IllegalStateException("Physical document already linked");
                }
            }

            @Override public void applyPrepared() {
                documents.put(documentId, proposed);
                physicalDocuments.put(physicalItemId, documentId);
            }
        };
    }
}
