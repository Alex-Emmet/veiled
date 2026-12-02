package net.methanium.veiled.infrastructure.voice;

import java.util.*;
import java.util.concurrent.atomic.AtomicLongArray;
import net.methanium.veiled.telemetry.*;

/** Fixed cumulative counters. Audio callbacks never lock, allocate events, or call the SDK. */
public final class VoiceTelemetry {
    public enum Interval { SOLVE_QUEUE, SOLVE_EXECUTION, SOLVE_APPLY, ENDPOINT_AGE, GEOMETRY_AGE, AUDIO_CALLBACK }
    public enum Decision {
        MICROPHONE_ALLOWED, MICROPHONE_MUTED, MICROPHONE_NON_TRANSMITTING, MICROPHONE_MISSING_ENDPOINT_DENY,
        MICROPHONE_ALLOWED_MISSING_CONTRIBUTION, MICROPHONE_ALLOWED_STALE_CONTRIBUTION, MICROPHONE_ALLOWED_PENDING_ACOUSTICS,
        MUTED, NON_TRANSMITTING, MISSING_ENDPOINT_ALLOW, MISSING_ENDPOINT_DENY, ROOM_ALLOW, ROOM_DENY, NON_PROXIMITY_ALLOW,
        NON_PROXIMITY_DENY, PROXIMITY_ALLOW, PROXIMITY_DENY,
        SOLVE_ACCEPTED, SOLVE_STALE_GENERATION, SOLVE_STALE_GEOMETRY, SOLVE_ABSENT_SPEAKER,
        SOLVE_CANCELLED, SOLVE_FAILED
    }
    private static final AtomicLongArray decisions = new AtomicLongArray(Decision.values().length * 2);
    private static final AtomicLongArray durations = new AtomicLongArray(Interval.values().length * 65);
    private static final long[] previousDecisions = new long[decisions.length()];
    private static final long[] previousDurations = new long[durations.length()];
    private VoiceTelemetry() {}

    public static void count(Decision decision, boolean scoped) {
        decisions.incrementAndGet(decision.ordinal() * 2 + (scoped ? 1 : 0));
    }
    public static void record(Interval interval, long nanos) {
        if (nanos < 0) return;
        int offset = interval.ordinal() * 65;
        durations.addAndGet(offset, nanos);
        int bucket = Math.min(63, nanos == 0 ? 0 : 64 - Long.numberOfLeadingZeros(nanos));
        durations.incrementAndGet(offset + 1 + bucket);
    }

    public static synchronized List<TelemetryObservation> drain() {
        var result = new ArrayList<TelemetryObservation>();
        for (var decision : Decision.values()) for (int scope = 0; scope < 2; scope++) {
            int index = decision.ordinal() * 2 + scope;
            long current = decisions.get(index), delta = current - previousDecisions[index];
            previousDecisions[index] = current;
            if (delta != 0) result.add(TelemetryObservation.info("voice.decision.window",
                Map.of("decision", decision.name(), "scope", scope == 1 ? "scoped" : "legacy_or_client"),
                new TelemetryNumbers(Map.of("count", delta), Map.of())));
        }
        for (var interval : Interval.values()) {
            var numbers = new HashMap<String, Long>();
            int offset = interval.ordinal() * 65;
            long sum = durations.get(offset);
            numbers.put("sum_nanos", sum - previousDurations[offset]); previousDurations[offset] = sum;
            long count = 0;
            for (int bucket = 0; bucket < 64; bucket++) {
                int index = offset + 1 + bucket;
                long current = durations.get(index), delta = current - previousDurations[index];
                previousDurations[index] = current; count += delta;
                numbers.put("duration_bucket_" + bucket, delta);
            }
            numbers.put("count", count);
            if (count != 0 || numbers.get("sum_nanos") != 0) result.add(TelemetryObservation.info("voice.interval.window",
                Map.of("interval", interval.name(), "histogram_schema", "log2_ns_v1", "boundary", "approximate_cumulative"),
                new TelemetryNumbers(numbers, Map.of())));
        }
        return result;
    }
}
