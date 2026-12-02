package net.methanium.veiled.telemetry;

import java.nio.file.Path;
import java.util.UUID;
import java.util.regex.Pattern;

final class SpoolNameCodec {
    private static final String UUID_PATTERN = "([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})";
    private static final Pattern LEGACY = Pattern.compile("([0-9]+)-" + UUID_PATTERN + "-([0-9]+)(?:-([0-9]+))?\\.env");
    private static final Pattern CURRENT = Pattern.compile("v2-([0-9]+)-" + UUID_PATTERN
        + "-(TERMINAL|ERROR|ROUTINE)-([0-9]+)-([0-9]+)-([0-9]+)-([0-9]+)\\.env");

    record Metadata(long created, UUID id, DeliveryPriority priority, int attempts, long retryAt, long savedAt, long remaining) {
        RetryDeadline deadline(long wall, long now) {
            long delay = priority == null ? RetryDeadline.legacyRemaining(retryAt, wall)
                : RetryDeadline.restoreRemaining(savedAt, remaining, wall);
            return delay == 0 ? null : RetryDeadline.afterMillis(delay, now);
        }

        String name() {
            return "v2-" + created + "-" + id + "-" + priority + "-" + attempts + "-" + retryAt + "-" + savedAt + "-" + remaining + ".env";
        }
    }

    static Metadata checkpoint(long created, UUID id, DeliveryPriority priority, int attempts, RetryDeadline deadline, long wall, long nanos) {
        long remaining = deadline == null ? 0 : deadline.remainingMillis(nanos);
        return new Metadata(created, id, priority, attempts, remaining == 0 ? 0 : Math.addExact(wall, remaining), wall, remaining);
    }

    static Metadata decode(Path path) {
        String name = path.getFileName().toString();
        var current = CURRENT.matcher(name);
        if (current.matches()) {
            long retryAt = Long.parseLong(current.group(5));
            long savedAt = Long.parseLong(current.group(6));
            long remaining = Long.parseLong(current.group(7));
            if (remaining > RetryDeadline.MAX_DELAY_MILLIS || retryAt != (remaining == 0 ? 0 : Math.addExact(savedAt, remaining)))
                throw new IllegalArgumentException("Inconsistent spool checkpoint");
            return new Metadata(Long.parseLong(current.group(1)), UUID.fromString(current.group(2)),
                DeliveryPriority.valueOf(current.group(3)), Integer.parseInt(current.group(4)), retryAt, savedAt, remaining);
        }
        var legacy = LEGACY.matcher(name);
        if (legacy.matches()) return new Metadata(Long.parseLong(legacy.group(1)), UUID.fromString(legacy.group(2)), null,
            Integer.parseInt(legacy.group(3)), legacy.group(4) == null ? 0 : Long.parseLong(legacy.group(4)), 0, 0);
        return null;
    }
}
