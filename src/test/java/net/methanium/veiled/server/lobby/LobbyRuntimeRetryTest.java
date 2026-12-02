package net.methanium.veiled.server.lobby;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class LobbyRuntimeRetryTest {
    @Test
    void immediateTickFailuresReachTheExistingCap() {
        var retry = new LobbyRuntimeRetry();
        long[] expectedMillis = {500, 1000, 2000, 4000, 8000, 16000, 30000, 30000};

        for (long delay : expectedMillis) {
            retry.failed();
            assertEquals(TimeUnit.MILLISECONDS.toNanos(delay), retry.delay());
        }
    }

    @Test
    void stableHealthResetsTheFailureDelay() {
        var retry = new LobbyRuntimeRetry();
        retry.failed();
        retry.failed();
        assertEquals(TimeUnit.MILLISECONDS.toNanos(1000), retry.delay());

        retry.resetAfterStableHealth();
        retry.failed();
        assertEquals(TimeUnit.MILLISECONDS.toNanos(500), retry.delay());
    }
}
