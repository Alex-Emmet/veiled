package net.methanium.veiled.server.match;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicInteger;
import net.methanium.veiled.server.runtime.RetryPolicy;
import org.junit.jupiter.api.Test;

final class OutputDeliveryAttemptsTest {
    @Test void oneFailedSubmissionDoesNotBlockAnotherRecipient() {
        var attempts = new OutputDeliveryAttempts<String>();
        var submissions = new AtomicInteger();
        long tick = 100;
        assertFalse(attempts.submit("failed", tick, () -> {
            submissions.incrementAndGet();
            throw new IllegalStateException("Output unavailable");
        }));
        assertTrue(attempts.submit("healthy", tick, submissions::incrementAndGet));
        long retry = tick + RetryPolicy.ancillaryDelay(1);
        assertFalse(attempts.submit("failed", retry - 1, submissions::incrementAndGet));
        assertEquals(2, submissions.get());
        assertTrue(attempts.submit("failed", retry, submissions::incrementAndGet));
        assertEquals(3, submissions.get());
    }
}
