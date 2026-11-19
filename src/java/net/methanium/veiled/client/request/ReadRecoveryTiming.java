package net.methanium.veiled.client.request;

import java.time.Duration;
import java.util.Objects;

public record ReadRecoveryTiming(Duration retryInterval, Duration joinLookupDeadline,
        Duration catalogueDeadline, Duration setupSnapshotDeadline) {
    public static final ReadRecoveryTiming DEFAULT = new ReadRecoveryTiming(
        Duration.ofSeconds(2), Duration.ofSeconds(15), Duration.ofSeconds(30), Duration.ofSeconds(5));

    public ReadRecoveryTiming {
        for (var duration : new Duration[] { retryInterval, joinLookupDeadline, catalogueDeadline, setupSnapshotDeadline }) {
            Objects.requireNonNull(duration);
            if (duration.isNegative() || duration.isZero() || duration.compareTo(Duration.ofMinutes(5)) > 0)
                throw new IllegalArgumentException("Read recovery duration outside scheduling policy");
        }
    }
}
