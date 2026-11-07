package net.methanium.veiled.client;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.network.view.BookReferenceView;
import net.methanium.veiled.network.view.RosterConfigurationView;
import net.methanium.veiled.network.payload.documents.BookReferencePayload;

class ClientBookReferenceStateTest {
    @AfterEach
    void clear() { ClientBookReferenceState.clear(); }

    @Test
    void rejectsOlderRevisionsAndDeduplicatesRefreshes() {
        var initial = view(2);
        assertTrue(ClientBookReferenceState.update(new BookReferencePayload(BookReferencePayload.WAITING, initial, null)));
        assertFalse(ClientBookReferenceState.update(new BookReferencePayload(BookReferencePayload.WAITING, view(1), null)));
        assertSame(initial, ClientBookReferenceState.view());
        var same = view(2);
        assertFalse(ClientBookReferenceState.update(new BookReferencePayload(BookReferencePayload.WAITING, same, null)));
        assertSame(initial, ClientBookReferenceState.view());
        assertTrue(ClientBookReferenceState.update(new BookReferencePayload(BookReferencePayload.WAITING, view(3), null)));
        ClientBookReferenceState.clear();
        assertNull(ClientBookReferenceState.view());
        assertTrue(ClientBookReferenceState.role("chef").isEmpty());
    }

    private static BookReferenceView view(long revision) {
        return new BookReferenceView(revision, new RosterConfigurationView(5, 0, 1, 1), List.of(), List.of(), List.of(), List.of());
    }

    @Test
    void matchesIdentityAndRetainsThePreviousMatchAfterReturningToWaiting() {
        var match = java.util.UUID.randomUUID();
        var reference = view(4);
        ClientBookReferenceState.update(new BookReferencePayload(match, reference, null));
        assertSame(reference, ClientBookReferenceState.viewForMatch(match));
        assertNull(ClientBookReferenceState.viewForMatch(null));
        assertNull(ClientBookReferenceState.viewForMatch(java.util.UUID.randomUUID()));
        var waiting = view(5);
        ClientBookReferenceState.update(new BookReferencePayload(BookReferencePayload.WAITING, waiting, null));
        assertSame(reference, ClientBookReferenceState.viewForMatch(match));
        assertSame(waiting, ClientBookReferenceState.viewForMatch(null));
        assertFalse(ClientBookReferenceState.update(new BookReferencePayload(match, reference, null)));
    }
}
