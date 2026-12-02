package net.methanium.veiled.server.admin;

import static org.junit.jupiter.api.Assertions.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class NextMatchRoleAssignmentsTest {
    @Test void consumingOlderSnapshotPreservesReplacement() {
        var store = new NextMatchRoleAssignments();
        var player = UUID.randomUUID();
        store.set(player, "monk");
        var captured = store.snapshot();
        store.clear(player);
        store.set(player, "monk");
        assertFalse(store.consume(captured));
        assertEquals("monk", store.snapshot().roleIds().get(player));
    }
    @Test void successfulConsumptionRemovesOnlyCapturedMatchingEntries() {
        var store = new NextMatchRoleAssignments();
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        store.set(first, "monk");
        var captured = store.snapshot();
        store.set(second, "soldier");
        assertTrue(store.consume(captured));
        assertFalse(store.snapshot().entries().containsKey(first));
        assertEquals("soldier", store.snapshot().roleIds().get(second));
        assertFalse(store.consume(captured));
    }
}
