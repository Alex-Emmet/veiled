package net.methanium.veiled.map;

import net.methanium.veiled.map.authoring.MapEditorListener;
import net.methanium.veiled.map.authoring.MapEditorListeners;
import net.methanium.veiled.map.authoring.MapEditorStatus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

    @Test
    void failingListenerDoesNotBlockLaterCloseListener() {
        UUID administrator = UUID.randomUUID();
        UUID session = UUID.randomUUID();
        AtomicReference<UUID> observed = new AtomicReference<>();
        MapEditorListener broken = new MapEditorListener() {
            @Override public void closed(UUID id, UUID sessionId) {
                throw new IllegalStateException("network failure");
            }
        };
        MapEditorListener second = new MapEditorListener() {
            @Override public void closed(UUID id, UUID sessionId) { observed.set(sessionId); }
        };

        MapEditorListeners.combine(broken, second).closed(administrator, session);

        assertEquals(session, observed.get());
    }

    @Test
    void failingListenerDoesNotBlockLaterChangedListener() {
        UUID administrator = UUID.randomUUID();
        AtomicReference<Boolean> observed = new AtomicReference<>(false);
        MapEditorListener broken = new MapEditorListener() {
            @Override public void changed(UUID id, MapEditorStatus status) {
                throw new IllegalStateException("network failure");
            }
        };
        MapEditorListener second = new MapEditorListener() {
            @Override public void changed(UUID id, MapEditorStatus status) { observed.set(true); }
        };

        MapEditorListeners.combine(broken, second).changed(administrator, null);

        assertTrue(observed.get());
    }
}
