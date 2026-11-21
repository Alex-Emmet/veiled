package net.methanium.veiled.client.session;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class ClientCleanupScopeTest {
    @Test void staleCallbackAndThrowingCleanupDoNotAffectReplacement() {
        var events = new ArrayList<String>();
        var previous = new ClientCleanupScope(() -> {}, (owner, failure) -> events.add(owner));
        var replacement = new ClientCleanupScope(() -> {}, (owner, failure) -> fail(failure));
        Runnable oldCallback = () -> {
            if (previous.active()) events.add("stale result");
        };
        previous.own("remaining", () -> events.add("remaining"));
        previous.own("failed cleanup", () -> {
            assertFalse(previous.active());
            throw new IllegalStateException("fixture");
        });
        previous.close();
        previous.close();
        oldCallback.run();
        assertEquals(List.of("failed cleanup", "remaining"), events);
        assertTrue(replacement.active());
    }
}
