package net.methanium.veiled.client;

import net.methanium.veiled.client.setup.*;

import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.network.payload.documents.BookReferencePayload;
import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;

class ClientBookReferenceStateTest {
    private final UUID epoch = UUID.randomUUID();
    @AfterEach void clear() { ClientBookReferenceState.clear(); }

    @Test void rejectsOlderRevisionsAndConflictingDuplicates() {
        authorize(null, null);
        var initial = payload(BookReferencePayload.WAITING, 2, null);
        assertTrue(ClientBookReferenceState.update(initial));
        assertFalse(ClientBookReferenceState.update(payload(BookReferencePayload.WAITING, 1, null)));
        assertFalse(ClientBookReferenceState.update(initial));
        assertFalse(ClientBookReferenceState.update(payload(BookReferencePayload.WAITING, 2, "changed")));
        assertSame(initial.view(), ClientBookReferenceState.view());
        assertTrue(ClientBookReferenceState.update(payload(BookReferencePayload.WAITING, 3, "changed")));
    }

    @Test void acceptsSettingsOnlyChangesAndKeepsCompleteResultDocuments() {
        UUID match = UUID.randomUUID();
        authorize(match, null);
        var active = payload(match, 100, "7m");
        assertTrue(ClientBookReferenceState.update(active));
        var waiting = payload(BookReferencePayload.WAITING, 0, "5m");
        assertTrue(ClientBookReferenceState.update(waiting));
        assertSame(active.view(), ClientBookReferenceState.view());
        authorize(null, match);
        assertSame(waiting.view(), ClientBookReferenceState.view());
        assertEquals(active.settings(), ClientBookReferenceState.settingsForMatch(match));
        assertTrue(ClientBookReferenceState.update(payload(BookReferencePayload.WAITING, 1, "6m")));
        assertEquals("6m", ClientBookReferenceState.settingsForMatch(null).entries().getFirst().effectiveValue());
        assertEquals("7m", ClientBookReferenceState.settingsForMatch(match).entries().getFirst().effectiveValue());
    }

    @Test void requiresControlHandshakeAndRejectsOldEpochAndUnpermittedScopes() {
        var waiting = payload(BookReferencePayload.WAITING, 0, null);
        assertFalse(ClientBookReferenceState.update(waiting));
        authorize(null, null);
        assertTrue(ClientBookReferenceState.update(waiting));
        assertFalse(ClientBookReferenceState.update(payload(UUID.randomUUID(), 10, null)));
        ClientBookReferenceState.authorize(room(UUID.randomUUID(), null, null));
        assertFalse(ClientBookReferenceState.update(waiting));
        assertNull(ClientBookReferenceState.view());
    }

    @Test void evictsAbandonedMatchScopes() {
        UUID match = UUID.randomUUID(); authorize(match, null);
        ClientBookReferenceState.update(payload(match, 0, "7m"));
        authorize(UUID.randomUUID(), null);
        assertNull(ClientBookReferenceState.documentForMatch(match));
    }

    private void authorize(UUID match, UUID result) { ClientBookReferenceState.authorize(room(epoch, match, result)); }
    static RoomView room(UUID epoch, UUID match, UUID result) {
        return new RoomView(epoch, 1, WaitingMode.PUBLIC_LOBBY, match == null ? RoomStage.WAITING : RoomStage.MATCH_ACTIVE,
            match == null ? PlayerSurface.PUBLIC_LOBBY : PlayerSurface.ACTIVE_PARTICIPANT,
            new SetupCapabilities(true, true, false, false), 0, 0, 0, 0, List.of(), new RoomStartStatus(false, List.of()), match, result);
    }
    private BookReferencePayload payload(UUID scope, long revision, String timing) {
        var book = new BookReferenceView(0, new RosterConfigurationView(5, 0, 1, 1), List.of(), List.of(), List.of(), List.of());
        var settings = timing == null ? null : new PublicMatchSettingsView(scope,
            List.of(new PublicMatchSettingsView.Entry("freeDayTicks", timing, timing, timing)));
        return new BookReferencePayload(new PublicReferenceDocument(new ReferenceKey(epoch, scope), revision,
            new PublicReferenceContent(book, settings, List.of())));
    }
}
