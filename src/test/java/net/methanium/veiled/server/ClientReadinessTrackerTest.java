package net.methanium.veiled.server;

import net.methanium.veiled.server.connection.*;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ClientReadinessTrackerTest {
    @Test void identicalDependenciesPreserveAcknowledgementAndDisconnectClearsBinding() {
        UUID match = UUID.randomUUID(), player = UUID.randomUUID(), context = UUID.randomUUID();
        Object connection = new Object();
        var tracker = new ClientReadinessTracker(match, Set.of(player));
        var dependencies = new ClientReadinessTracker.Dependencies(connection, context, 2, 3, "portal-4");
        assertTrue(tracker.bind(player, dependencies));
        long token = tracker.request(player);
        assertTrue(tracker.accept(player, match, token, true, true, true, true));

        var identical = new ClientReadinessTracker.Dependencies(connection, context, 2, 3, new String("portal-4"));
        assertTrue(tracker.matches(player, identical));
        assertFalse(tracker.bind(player, identical));
        assertEquals(token, tracker.token(player).longValue());
        assertTrue(tracker.acknowledged(player));

        tracker.forget(player);
        assertFalse(tracker.matches(player, dependencies));
        assertNull(tracker.token(player));
        assertFalse(tracker.acknowledged(player));
    }

    @Test void changedDependenciesRevokeAcknowledgementAndOldToken() {
        UUID match = UUID.randomUUID(), player = UUID.randomUUID(), context = UUID.randomUUID();
        Object connection = new String("connection");
        var original = new ClientReadinessTracker.Dependencies(connection, context, 2, 3, "portal-4");
        var replacements = List.of(
            new ClientReadinessTracker.Dependencies(new String("connection"), context, 2, 3, "portal-4"),
            new ClientReadinessTracker.Dependencies(connection, UUID.randomUUID(), 2, 3, "portal-4"),
            new ClientReadinessTracker.Dependencies(connection, context, 5, 3, "portal-4"),
            new ClientReadinessTracker.Dependencies(connection, context, 2, 5, "portal-4"),
            new ClientReadinessTracker.Dependencies(connection, context, 2, 3, "portal-5"));
        for (var replacement : replacements) {
            var tracker = new ClientReadinessTracker(match, Set.of(player));
            assertTrue(tracker.bind(player, original));
            long token = tracker.request(player);
            assertTrue(tracker.accept(player, match, token, true, true, true, true));

            assertFalse(tracker.matches(player, replacement));
            assertTrue(tracker.bind(player, replacement));
            assertFalse(tracker.acknowledged(player));
            assertNull(tracker.token(player));
            assertTrue(tracker.matches(player, replacement));
            assertFalse(tracker.accept(player, match, token, true, true, true, true));
            long next = tracker.request(player);
            assertNotEquals(token, next);
            assertTrue(tracker.accept(player, match, next, true, true, true, true));
        }
    }

    @Test void dependenciesRejectMissingOwnershipAndNegativeRevisions() {
        UUID context = UUID.randomUUID();
        Object connection = new Object();
        assertThrows(NullPointerException.class, () -> new ClientReadinessTracker.Dependencies(null, context, 0, 0, "portal"));
        assertThrows(NullPointerException.class, () -> new ClientReadinessTracker.Dependencies(connection, null, 0, 0, "portal"));
        assertThrows(NullPointerException.class, () -> new ClientReadinessTracker.Dependencies(connection, context, 0, 0, null));
        assertThrows(IllegalArgumentException.class, () -> new ClientReadinessTracker.Dependencies(connection, context, -1, 0, "portal"));
        assertThrows(IllegalArgumentException.class, () -> new ClientReadinessTracker.Dependencies(connection, context, 0, -1, "portal"));
    }

    @Test void acknowledgementsRequireCurrentMatchTokenInitializationConnectionRuntimeAndStage() {
        UUID match = UUID.randomUUID(), player = UUID.randomUUID();
        var tracker = new ClientReadinessTracker(match, Set.of(player));
        long token = tracker.request(player);
        assertFalse(tracker.accept(player, UUID.randomUUID(), token, true, true, true, true));
        assertFalse(tracker.accept(UUID.randomUUID(), match, token, true, true, true, true));
        assertFalse(tracker.accept(player, match, token + 1, true, true, true, true));
        assertFalse(tracker.accept(player, match, token, false, true, true, true));
        assertFalse(tracker.accept(player, match, token, true, false, true, true));
        assertFalse(tracker.accept(player, match, token, true, true, false, true));
        assertFalse(tracker.accept(player, match, token, true, true, true, false));
        assertFalse(tracker.acknowledged(player));
        assertTrue(tracker.accept(player, match, token, true, true, true, true));
        assertFalse(tracker.accept(player, match, token, true, true, true, true));
        tracker.forget(player);
        long next = tracker.request(player);
        assertNotEquals(token, next);
        assertFalse(tracker.accept(player, match, token, true, true, true, true));
        assertTrue(tracker.accept(player, match, next, true, true, true, true));
        assertThrows(IllegalArgumentException.class, () -> tracker.request(UUID.randomUUID()));
    }
}
