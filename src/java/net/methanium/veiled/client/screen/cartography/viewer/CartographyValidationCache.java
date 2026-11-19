package net.methanium.veiled.client.screen.cartography.viewer;

import net.methanium.veiled.map.cartography.editing.*;
import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.validation.*;

import net.methanium.veiled.client.screen.*;

import java.util.*;

public final class CartographyValidationCache {
    private static String session;
    private static long revision = Long.MIN_VALUE;
    private static CartographyDefinition document;
    private static Set<String> invalidPages = Set.of();
    private CartographyValidationCache() {}

    public static synchronized Set<String> invalidPages(String sessionId, long documentRevision, CartographyDefinition book) {
        if (!Objects.equals(session, sessionId) || revision != documentRevision || document != book) {
            var invalid = new HashSet<String>();
            for (var issue : new CartographyValidator().validate(book).issues()) {
                var target = CartographyIssueTarget.resolve(book, issue.path());
                if (target != null) invalid.add(target.pageId());
            }
            session = sessionId; revision = documentRevision; document = book; invalidPages = Set.copyOf(invalid);
        }
        return invalidPages;
    }
}
