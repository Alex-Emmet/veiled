package net.methanium.veiled.telemetry;

import io.sentry.ISerializer;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.LongSupplier;

final class TelemetryDeliveryPolicy {
    private final ISerializer serializer;
    private final LongSupplier wallMillis;
    private volatile long rateDeadline;
    private final Map<String, Long> categoryDeadlines = new HashMap<>();
    private static final Set<String> CATEGORIES = Set.of("error", "transaction", "attachment", "session", "profile",
        "replay", "monitor", "default", "internal", "log_item", "trace_metric", "span");
    TelemetryDeliveryPolicy(ISerializer serializer, LongSupplier wallMillis) {
        this.serializer = serializer;
        this.wallMillis = wallMillis;
    }

    long globalDeadline() { return rateDeadline; }

    void storageFailure() {
        rateDeadline = Math.max(rateDeadline, wallMillis.getAsLong() + 5000);
    }

    long backoff(int attempts) {
        return wallMillis.getAsLong() + Math.min(300000L, 1000L << Math.min(attempts, 8)) + ThreadLocalRandom.current().nextLong(500);
    }

    long limitedUntil(byte[] bytes) throws IOException {
        var envelope = serializer.deserializeEnvelope(new ByteArrayInputStream(bytes));
        if (envelope == null) throw new IOException("Invalid envelope");
        long until = rateDeadline;
        for (var item : envelope.getItems()) {
            String category = switch (item.getHeader().getType()) {
                case Event -> "error";
                case Transaction -> "transaction";
                case Attachment -> "attachment";
                case Session -> "session";
                case Profile, ProfileChunk -> "profile";
                case ReplayEvent, ReplayRecording, ReplayVideo -> "replay";
                case CheckIn -> "monitor";
                case Log -> "log_item";
                case TraceMetric -> "trace_metric";
                case Span -> "span";
                case ClientReport -> "internal";
                case UserFeedback, Feedback -> "default";
                case Unknown -> "unknown";
            };
            until = Math.max(until, categoryDeadlines.getOrDefault(category, 0L));
        }
        return until;
    }

    private long deadline(double seconds) {
        if (!Double.isFinite(seconds) || seconds < 0) throw new IllegalArgumentException();
        return wallMillis.getAsLong() + (long)(Math.min(seconds, 86400 * 7) * 1000);
    }
    void response(int code, String rate, String retryAfter) {
        if (rate != null) for (String limit : rate.split(",")) {
            try {
                String[] fields = limit.trim().split(":", -1);
                if (fields.length < 2) continue;
                long until = deadline(Double.parseDouble(fields[0]));
                if (fields[1].isEmpty()) rateDeadline = Math.max(rateDeadline, until);
                else for (var category : fields[1].split(";")) {
                    if (CATEGORIES.contains(category)) categoryDeadlines.merge(category, until, Math::max);
                }
            }
            catch (RuntimeException ignored) { }
        }
        if (code == 429 && rate == null) {
            long until;
            try { until = deadline(Double.parseDouble(retryAfter)); }
            catch (RuntimeException invalid) {
                try { until = ZonedDateTime.parse(retryAfter, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli(); }
                catch (RuntimeException ignored) { until = wallMillis.getAsLong() + 60000; }
            }
            rateDeadline = Math.max(rateDeadline, until);
        }
    }

    void restore(Properties state) {
            rateDeadline = Math.max(0, Long.parseLong(state.getProperty("rateDeadline", "0")));
            for (var category : CATEGORIES) {
                long until = Long.parseLong(state.getProperty("rate." + category, "0"));
                if (until < 0) throw new IllegalArgumentException("Invalid category limit");
                if (until > 0) categoryDeadlines.put(category, until);
            }
    }

    void store(Properties state) {
        state.setProperty("rateDeadline", Long.toString(rateDeadline));
        categoryDeadlines.forEach((category, until) -> state.setProperty("rate." + category, Long.toString(until)));
    }
}
