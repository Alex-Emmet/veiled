package net.methanium.veiled.server;

import java.util.*;
import net.methanium.veiled.network.view.*;

final class PublicReferenceProjector {
    private final Map<ReferenceKey, PublicReferenceDocument> documents = new HashMap<>();

    PublicReferenceDocument project(ReferenceKey key, BookReferenceView book, PublicMatchSettingsView settings,
            List<String> issueKeys) {
        // The legacy role-book revision is not part of complete-document semantic equality.
        var stableBook = new BookReferenceView(0, book.baseRoster(), book.availableRoleIds(), book.guaranteedRoleIds(),
            book.publicRoleRules(), book.roles());
        var content = new PublicReferenceContent(stableBook, settings, issueKeys);
        var previous = documents.get(key);
        if (previous != null && previous.content().equals(content)) return previous;
        var document = new PublicReferenceDocument(key, previous == null ? 0 : previous.revision() + 1, content);
        documents.put(key, document);
        return document;
    }

    void retain(Set<ReferenceKey> keys) { documents.keySet().retainAll(keys); }
    PublicReferenceDocument get(ReferenceKey key) { return documents.get(key); }
}
