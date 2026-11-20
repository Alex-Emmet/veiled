package net.methanium.veiled.telemetry;

import java.time.Duration;
import java.util.Objects;

public record WatchdogPolicy(Duration serverUnresponsiveAfter, Duration clientUnresponsiveAfter, Duration pollInterval) {
    public static final WatchdogPolicy DEFAULT = new WatchdogPolicy(Duration.ofSeconds(60), Duration.ofSeconds(5), Duration.ofSeconds(1));

    public WatchdogPolicy {
        requirePositive(serverUnresponsiveAfter);
        requirePositive(clientUnresponsiveAfter);
        requirePositive(pollInterval);
    }

    private static void requirePositive(Duration value) {
        Objects.requireNonNull(value);
        if (value.isNegative() || value.isZero()) throw new IllegalArgumentException("Watchdog duration must be positive");
        value.toNanos();
    }
}
