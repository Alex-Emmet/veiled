package net.methanium.veiled.telemetry;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Values and attachments must already be projected through the caller's privacy allowlist. */
public record TelemetryIncident(UUID id, long unixMillis, String category, Level level,
        Map<String, String> context, TelemetryNumbers numbers, List<String> grouping, List<Failure> failures, byte[] attachment) {
    public TelemetryIncident(UUID id, long unixMillis, String category, Level level,
            Map<String, String> context, List<Failure> failures, byte[] attachment) {
        this(id, unixMillis, category, level, context, TelemetryNumbers.EMPTY, List.of(), failures, attachment);
    }
    public enum Level { INFO, WARNING, ERROR }
    public record Frame(String className, String method, String fileName, int line) {}
    public record Failure(String type, List<Frame> frames) {
        public Failure {
            frames = List.copyOf(frames);
            if (type == null || type.length() > 256 || frames.size() > 128) throw new IllegalArgumentException("Invalid failure");
            for (var frame : frames) {
                if (frame.className() == null || frame.className().length() > 256 || frame.method() == null || frame.method().length() > 256
                        || (frame.fileName() != null && (frame.fileName().length() > 256 || frame.fileName().contains("/") || frame.fileName().contains("\\"))))
                    throw new IllegalArgumentException("Invalid failure frame");
            }
        }
    }
    public TelemetryIncident {
        if (id == null || category == null || !category.matches("[a-zA-Z0-9_.-]{1,80}") || level == null)
            throw new IllegalArgumentException("Invalid incident");
        context = Map.copyOf(context); failures = List.copyOf(failures);
        java.util.Objects.requireNonNull(numbers);
        grouping = List.copyOf(grouping);
        if (grouping.size() > 8 || grouping.stream().anyMatch(value -> !value.equals("{{ default }}")
                && !value.matches("[A-Za-z0-9_.:-]{1,160}"))) throw new IllegalArgumentException("Invalid grouping");
        for (var key : numbers.attributes().keySet()) {
            if (context.containsKey(key)) throw new IllegalArgumentException("Duplicate measurement key");
        }
        attachment = attachment == null ? null : attachment.clone();
        if (context.size() + numbers.integers().size() + numbers.decimals().size() > 128 || failures.size() > 16 || (attachment != null && attachment.length > 1024 * 1024))
            throw new IllegalArgumentException("Incident exceeds limits");
        context.forEach((key, value) -> {
            if (!key.matches("[A-Za-z0-9_.-]{1,80}") || value.length() > 4096) throw new IllegalArgumentException("Invalid incident context");
        });
    }
    @Override public byte[] attachment() { return attachment == null ? null : attachment.clone(); }
    public static TelemetryIncident info(String category, Map<String, String> context) {
        return new TelemetryIncident(UUID.randomUUID(), System.currentTimeMillis(), category, Level.INFO, context, List.of(), null);
    }
    public static TelemetryIncident info(String category, Map<String, String> context, TelemetryNumbers numbers) {
        return new TelemetryIncident(UUID.randomUUID(), System.currentTimeMillis(), category, Level.INFO,
            context, numbers, List.of(), List.of(), null);
    }
}
