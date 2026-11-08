package net.methanium.veiled.spatial;

import static org.junit.jupiter.api.Assertions.*;
import java.util.Optional;
import org.junit.jupiter.api.Test;

final class SpatialContextCursorTest {
    private static SpatialContextView lobby(SpatialContextId id) {
        return new SpatialContextView(id, SpatialContextKind.PUBLIC_LOBBY,
            "veiled:runtime/test_lobby", "test_lobby", 2, 1);
    }

    @Test void oldContextCannotReturnAfterTransitionClear() {
        var cursor = new SpatialContextCursor();
        var id = SpatialContextId.create();
        var active = new SpatialContextUpdate(1, Optional.of(lobby(id)));
        assertEquals(SpatialContextCursor.Acceptance.CHANGED, cursor.accept(active));
        assertEquals(SpatialContextCursor.Acceptance.CHANGED, cursor.accept(new SpatialContextUpdate(2, Optional.empty())));
        assertEquals(SpatialContextCursor.Acceptance.STALE, cursor.accept(active));
        assertTrue(cursor.context().isEmpty());
        assertFalse(cursor.matches(id, 1));
    }

    @Test void equalSequenceCannotReplaceDifferentContext() {
        var cursor = new SpatialContextCursor();
        var first = new SpatialContextUpdate(1, Optional.of(lobby(SpatialContextId.create())));
        cursor.accept(first);
        assertEquals(SpatialContextCursor.Acceptance.DUPLICATE, cursor.accept(first));
        assertEquals(SpatialContextCursor.Acceptance.CONFLICT,
            cursor.accept(new SpatialContextUpdate(1, Optional.of(lobby(SpatialContextId.create())))));
        assertEquals(first.context(), cursor.context());
    }

    @Test void onlyDisconnectResetsOrdering() {
        var cursor = new SpatialContextCursor();
        cursor.accept(new SpatialContextUpdate(10, Optional.empty()));
        var nextConnection = new SpatialContextUpdate(0, Optional.of(lobby(SpatialContextId.create())));
        assertEquals(SpatialContextCursor.Acceptance.STALE, cursor.accept(nextConnection));
        cursor.disconnected();
        assertEquals(SpatialContextCursor.Acceptance.CHANGED, cursor.accept(nextConnection));
    }

    @Test void revisionAndIdentityContractsRejectInvalidEnvelopes() {
        var id = SpatialContextId.create();
        assertThrows(IllegalArgumentException.class, () -> new SpatialContextUpdate(-1, Optional.empty()));
        assertThrows(IllegalArgumentException.class, () -> new SpatialContextView(id, SpatialContextKind.MATCH, "world", "map", 1, 2));
        assertThrows(IllegalArgumentException.class, () -> new SpatialContextView(id, SpatialContextKind.MATCH, "", "map", 1, 1));
        assertNotEquals(id, SpatialContextId.create());
    }
}
