package net.methanium.veiled.server.match;

import java.util.*;
import net.methanium.veiled.debug.performance.*;
import net.methanium.veiled.telemetry.*;

/** Bounded process windows. Context identities remain log correlation, not metric dimensions. */
public final class MovementCorrectionWindows {
    private record Key(UUID context, MinecraftMovementPort.Operation operation,
            net.methanium.veiled.position.CorrectionReason reason, MinecraftMovementPort.NightRejection rejection) {}
    private static final class Window {
        long count;
        final long[] distances = new long[6];
    }
    private static final Map<Key, Window> windows = new HashMap<>();
    private static final double[] DISTANCE_BOUNDS = {0.1, 0.5, 1, 5, 20};
    private MovementCorrectionWindows() {}

    static synchronized void record(UUID context, MinecraftMovementPort.Correction correction) {
        try {
            var key = new Key(context, correction.operation(), correction.reason(), correction.nightRejection());
            var window = windows.get(key);
            if (window == null) {
                if (windows.size() == 512) { PerformanceRegistry.shared.add(PerformanceCounter.MOVEMENT_WINDOW_DROPPED, 1); return; }
                windows.put(key, window = new Window());
            }
            window.count++;
            // Pulls change velocity, not position. Their zero is not a displacement sample.
            if (correction.operation() != MinecraftMovementPort.Operation.PULL) {
                int bucket = 0;
                for (double bound : DISTANCE_BOUNDS) {
                    if (correction.displacement() <= bound) break;
                    bucket++;
                }
                window.distances[bucket]++;
            }
        } catch (RuntimeException | LinkageError ignored) { }
    }

    public static synchronized List<TelemetryObservation> drain() {
        var result = new ArrayList<TelemetryObservation>();
        windows.forEach((key, window) -> {
            var numbers = new HashMap<String, Long>(); numbers.put("count", window.count);
            for (int i = 0; i < window.distances.length; i++) numbers.put("displacement_bucket_" + i, window.distances[i]);
            result.add(TelemetryObservation.info("server.movement.window", Map.of("context_id", key.context().toString(),
                "operation", key.operation().name(), "reason", key.reason().name(), "night_rejection", key.rejection().name(),
                "displacement_histogram_schema", "metres_0.1_0.5_1_5_20_v1"), new TelemetryNumbers(numbers, Map.of())));
        });
        windows.clear();
        return result;
    }
}
