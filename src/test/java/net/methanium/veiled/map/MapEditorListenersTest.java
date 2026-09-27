package net.methanium.veiled.map;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

class MapEditorListenersTest {
    @Test
    void combinedListenerForwardsCloseToViewPublisher() {
        UUID administrator = UUID.randomUUID();
        UUID session = UUID.randomUUID();
        AtomicReference<UUID> closedSession = new AtomicReference<>();
        MapEditorListener viewPublisher = new MapEditorListener() {
            @Override
            public void closed(UUID id, UUID sessionId) {
                if (administrator.equals(id)) closedSession.set(sessionId);
            }
        };

        MapEditorListeners.combine(viewPublisher).closed(administrator, session);

        assertEquals(session, closedSession.get());
    }
}
