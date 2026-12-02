package net.methanium.veiled.game.items.document;

import java.util.List;
import java.util.UUID;

public record DocumentRecord(UUID id, Kind kind, String text, long revision, boolean editable,
        UUID parentNotebook, UUID author, List<UUID> signatures, UUID recipient) {
    public enum Kind { NOTEBOOK_PAGE, TORN_PAGE, LETTER, CONTRACT, LAST_WILL, PHOTOGRAPH }

    public DocumentRecord {
        if (id == null || kind == null || text == null || revision < 0 || signatures == null) {
            throw new IllegalArgumentException("Invalid document record");
        }
        signatures = List.copyOf(signatures);
    }

    public DocumentRecord edit(String nextText) {
        if (!editable) throw new IllegalStateException("Document is immutable");
        return new DocumentRecord(id, kind, nextText, revision + 1, true, parentNotebook, author, signatures, recipient);
    }

    public DocumentRecord detach(UUID nextAuthor) {
        return new DocumentRecord(id, Kind.TORN_PAGE, text, revision + 1, false, null, nextAuthor, signatures, recipient);
    }

    public DocumentRecord transform(Kind nextKind, UUID nextAuthor, UUID nextRecipient) {
        if (editable || kind != Kind.TORN_PAGE || nextKind == Kind.NOTEBOOK_PAGE || nextKind == Kind.TORN_PAGE
                || nextKind == Kind.PHOTOGRAPH) throw new IllegalStateException("Unsupported document transformation");
        return new DocumentRecord(id, nextKind, text, revision + 1, false, null, nextAuthor,
            List.of(nextAuthor), nextRecipient);
    }

    public DocumentRecord sign(UUID signer) {
        if (kind != Kind.CONTRACT || signatures.contains(signer) || signer.equals(author)) {
            throw new IllegalStateException("Contract cannot accept this signature");
        }
        var next = new java.util.ArrayList<>(signatures);
        next.add(signer);
        return new DocumentRecord(id, kind, text, revision + 1, false, null, author, next, recipient);
    }
}
