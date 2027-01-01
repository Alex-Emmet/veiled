package net.methanium.veiled.server;

import net.methanium.veiled.server.setup.*;

import static org.junit.jupiter.api.Assertions.*;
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
import org.junit.jupiter.api.Test;

class PublicReferenceProjectorTest {
    @Test void versionsCompleteSemanticContentRatherThanRoleBookRevision() {
        var projector = new PublicReferenceProjector();
        var key = new ReferenceKey(UUID.randomUUID(), UUID.randomUUID());
        var first = projector.project(key, book(12), settings(key, "7m"), List.of());
        assertSame(first, projector.project(key, book(30), settings(key, "7m"), List.of()));
        var changed = projector.project(key, book(30), settings(key, "8m"), List.of());
        assertEquals(first.revision() + 1, changed.revision());
        assertEquals(first.content().book(), changed.content().book());
        var unresolved = projector.project(key, book(30), null, List.of("letter.veiled.rules.unresolved"));
        assertEquals(changed.revision() + 1, unresolved.revision());
    }

    @Test void scopesHaveIndependentRevisionsAndCanBeEvicted() {
        var projector = new PublicReferenceProjector();
        UUID epoch = UUID.randomUUID();
        var active = new ReferenceKey(epoch, UUID.randomUUID());
        var waiting = new ReferenceKey(epoch, new UUID(0, 0));
        projector.project(active, book(100), settings(active, "7m"), List.of());
        var document = projector.project(waiting, book(1), settings(waiting, "6m"), List.of());
        assertEquals(0, document.revision());
        projector.retain(Set.of(waiting));
        assertNull(projector.get(active));
        assertSame(document, projector.get(waiting));
    }

    private static BookReferenceView book(long revision) {
        return new BookReferenceView(revision, new RosterConfigurationView(5, 0, 1, 1), List.of(), List.of(), List.of(), List.of());
    }
    private static PublicMatchSettingsView settings(ReferenceKey key, String timing) {
        return new PublicMatchSettingsView(key.matchId(), List.of(new PublicMatchSettingsView.Entry("freeDayTicks", timing, timing, timing)));
    }
}
