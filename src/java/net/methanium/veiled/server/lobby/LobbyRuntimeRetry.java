package net.methanium.veiled.server.lobby;

import java.util.concurrent.TimeUnit;

final class LobbyRuntimeRetry {
    private int failures;

    void failed() {
        failures = Math.min(7, failures + 1);
    }

    void resetAfterStableHealth() {
        failures = 0;
    }

    long delay() {
        return delay(failures);
    }

    static long delay(int failures) {
        return TimeUnit.MILLISECONDS.toNanos(Math.min(30_000L, 250L << failures));
    }
}
