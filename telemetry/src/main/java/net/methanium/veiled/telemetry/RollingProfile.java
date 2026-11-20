package net.methanium.veiled.telemetry;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;

/** Raw JFR stays local. Only bounded counts and curated application stack signatures leave the process. */
final class RollingProfile implements AutoCloseable {
    private final Recording recording;
    private final Path snapshot;
    private java.time.Instant summarizedThrough = java.time.Instant.EPOCH;

    RollingProfile(Path directory, TelemetryLimits limits) throws java.io.IOException {
        Files.createDirectories(directory);
        snapshot = directory.resolve("profile-" + UUID.randomUUID() + ".jfr");
        // A crashed snapshot has no owner. Never keep it indefinitely between process starts.
        try (var files = Files.newDirectoryStream(directory, "profile-*.jfr")) {
            for (var file : files) {
                if (Files.isRegularFile(file, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                        && System.currentTimeMillis() - Files.getLastModifiedTime(file).toMillis() > limits.profileAgeMillis())
                    Files.deleteIfExists(file);
            }
        }
        recording = new Recording();
        try {
            recording.setName("veiled-process");
            recording.setMaxSize(limits.profileBytes()); recording.setMaxAge(Duration.ofMillis(limits.profileAgeMillis()));
            recording.enable("jdk.ExecutionSample").withPeriod(Duration.ofMillis(limits.profilePeriodMillis()));
            recording.enable("jdk.NativeMethodSample").withPeriod(Duration.ofMillis(limits.profilePeriodMillis()));
            recording.enable("jdk.GarbageCollection");
            recording.start();
        } catch (RuntimeException | LinkageError failure) { recording.close(); throw failure; }
    }

    record Summary(TelemetryObservation observation, long fromMillis, long throughMillis, byte[] evidence) {
        Summary { evidence = evidence == null ? null : evidence.clone(); }
        @Override public byte[] evidence() { return evidence == null ? null : evidence.clone(); }
        boolean overlaps(long unixMillis) { return unixMillis >= fromMillis && unixMillis < throughMillis; }
    }

    Summary summary(Map<Long, String> threadRoles) {
        try {
            var through = java.time.Instant.now();
            recording.dump(snapshot);
            long samples = 0, gcCount = 0, gcNanos = 0, omittedStacks = 0;
            var stacks = new LinkedHashMap<String, Long>();
            var errors = new LinkedHashMap<String, Long>();
            try (var events = new RecordingFile(snapshot)) {
                while (events.hasMoreEvents()) {
                    if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
                    var event = events.readEvent();
                    if (event.getEndTime().isBefore(summarizedThrough) || !event.getEndTime().isBefore(through)) continue;
                    String type = event.getEventType().getName();
                    if (type.equals("jdk.GarbageCollection")) { gcCount++; gcNanos += event.getDuration().toNanos(); continue; }
                    if (!type.equals("jdk.ExecutionSample") && !type.equals("jdk.NativeMethodSample")) continue;
                    samples++;
                    var stack = event.getStackTrace();
                    if (stack == null) continue;
                    var thread = event.getThread("sampledThread");
                    String role = thread == null ? "unknown" : threadRoles.getOrDefault(thread.getJavaThreadId(), "unknown");
                    var signature = new StringBuilder(role);
                    int retained = 0;
                    for (var frame : stack.getFrames()) {
                        var method = frame.getMethod();
                        if (!method.getType().getName().startsWith("net.methanium.veiled.")) continue;
                        signature.append('/').append(safeIdentifier(method.getType().getName())).append('.').append(safeIdentifier(method.getName()));
                        if (++retained == 8) break;
                    }
                    if (retained == 0) continue;
                    String key = signature.toString();
                    if (stacks.containsKey(key) || stacks.size() < 64) stacks.merge(key, 1L, Long::sum);
                    else {
                        // Space-Saving retains late heavy hitters without an unbounded stack dictionary.
                        var smallest = stacks.entrySet().stream().min(Map.Entry.comparingByValue()).orElseThrow();
                        long error = smallest.getValue();
                        errors.remove(smallest.getKey()); stacks.remove(smallest.getKey());
                        stacks.put(key, error + 1); errors.put(key, error); omittedStacks++;
                    }
                }
            }
            var encoded = new StringBuilder("{\"stacks\":{");
            boolean first = true;
            for (var entry : stacks.entrySet()) {
                if (!first) encoded.append(',');
                first = false;
                encoded.append('"').append(entry.getKey()).append("\":{\"estimated_samples\":").append(entry.getValue())
                    .append(",\"maximum_overcount\":").append(errors.getOrDefault(entry.getKey(), 0L)).append('}');
            }
            encoded.append("}}");
            long fromMillis = summarizedThrough.equals(java.time.Instant.EPOCH) ? recording.getStartTime().toEpochMilli() : summarizedThrough.toEpochMilli();
            summarizedThrough = through;
            var observation = TelemetryObservation.info("process.profile.summary",
                Map.of("coverage", "disjoint_retained_events", "stack_summary_schema", "space_saving_64_v1"),
                new TelemetryNumbers(Map.of("samples", samples, "gc_count", gcCount, "gc_duration_nanos", gcNanos,
                    "stack_replacements", omittedStacks, "interval_start_ms", fromMillis, "interval_end_ms", through.toEpochMilli()), Map.of()));
            return new Summary(observation, fromMillis, through.toEpochMilli(), encoded.toString().getBytes(StandardCharsets.UTF_8));
        } catch (java.io.IOException | RuntimeException | LinkageError failure) {
            return new Summary(TelemetryObservation.info("process.profile.unavailable", Map.of("reason", "SUMMARY_FAILED")), 0, 0, null);
        } finally {
            try { Files.deleteIfExists(snapshot); } catch (java.io.IOException ignored) { }
        }
    }

    private static String safeIdentifier(String value) {
        String safe = value.replaceAll("[^A-Za-z0-9_.$<>/;\\[\\]-]", "_");
        return safe.substring(0, Math.min(160, safe.length()));
    }
    @Override public void close() {
        recording.close();
        try { Files.deleteIfExists(snapshot); } catch (java.io.IOException ignored) { }
    }
}
