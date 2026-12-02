package net.methanium.veiled.server;

import net.methanium.veiled.server.connection.*;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ParticipantInitializationQueueTest {
    @Test void initializesInBatchesAndReconnectRequiresInitializationAgain() {
        var ids = java.util.stream.IntStream.range(0, 5).mapToObj(i -> UUID.randomUUID()).toList();
        var initialized = new ArrayList<UUID>();
        var queue = new ParticipantInitializationQueue(ids, initialized::add);
        assertFalse(queue.step(2, Long.MAX_VALUE));
        assertEquals(ids.subList(0, 2), initialized);
        assertFalse(queue.step(2, Long.MAX_VALUE));
        assertTrue(queue.step(2, Long.MAX_VALUE));
        assertEquals(ids, initialized);
        queue.reinitialize(ids.getFirst());
        queue.reinitialize(ids.getFirst());
        assertFalse(queue.initialized(ids.getFirst()));
        assertTrue(queue.step(2, Long.MAX_VALUE));
        assertEquals(6, initialized.size());
        assertEquals(5, queue.completed());
    }
}
