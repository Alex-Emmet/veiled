package net.methanium.veiled.client;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.network.view.BookReferenceView;
import net.methanium.veiled.network.view.RosterConfigurationView;

class ClientBookReferenceStateTest {
    @AfterEach
    void clear() { ClientBookReferenceState.clear(); }

    @Test
    void rejectsOlderRevisionsAndAcceptsSameRevisionRefreshes() {
        var initial = view(2);
        assertTrue(ClientBookReferenceState.update(initial));
        assertFalse(ClientBookReferenceState.update(view(1)));
        assertSame(initial, ClientBookReferenceState.view());
        var same = view(2);
        assertTrue(ClientBookReferenceState.update(same));
        assertSame(same, ClientBookReferenceState.view());
        assertTrue(ClientBookReferenceState.update(view(3)));
        ClientBookReferenceState.clear();
        assertNull(ClientBookReferenceState.view());
        assertTrue(ClientBookReferenceState.role("chef").isEmpty());
    }

    private static BookReferenceView view(long revision) {
        return new BookReferenceView(revision, new RosterConfigurationView(5, 0, 1, 1), List.of(), List.of(), List.of(), List.of());
    }
}
