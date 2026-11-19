package net.methanium.veiled.server.setup;

import net.methanium.veiled.server.*;

import java.util.*;
import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;

public final class PublicReferenceProjector {
    private final Map<ReferenceKey, PublicReferenceDocument> documents = new HashMap<>();

    public PublicReferenceDocument project(ReferenceKey key, BookReferenceView book, PublicMatchSettingsView settings,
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

    public void retain(Set<ReferenceKey> keys) { documents.keySet().retainAll(keys); }
    public PublicReferenceDocument get(ReferenceKey key) { return documents.get(key); }
}
