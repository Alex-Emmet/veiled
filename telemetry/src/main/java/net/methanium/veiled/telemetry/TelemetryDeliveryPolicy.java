package net.methanium.veiled.telemetry;

import io.sentry.SentryEnvelope;
import io.sentry.SentryItemType;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.function.LongSupplier;

final class TelemetryDeliveryPolicy {
    private static final Set<String> CATEGORIES = Set.of("error", "transaction", "attachment", "attachment_item",
        "session", "profile", "replay", "monitor", "default", "internal", "log_item", "log_byte",
        "trace_metric", "trace_metric_byte", "span");
    private final LongSupplier wallMillis, nanos, jitter;
    private volatile RetryDeadline globalLimit;
    private final Map<String, RetryDeadline> categoryLimits = new HashMap<>();
    private RetryDeadline storageLimit;

    TelemetryDeliveryPolicy(LongSupplier wallMillis, LongSupplier nanos, LongSupplier jitter) {
        this.wallMillis = wallMillis;
        this.nanos = nanos;
        this.jitter = jitter;
    }

    long globalDeadline() {
        RetryDeadline limit = globalLimit;
        long remaining = limit == null ? 0 : limit.remainingMillis(nanos.getAsLong());
        return remaining == 0 ? 0 : Math.addExact(wallMillis.getAsLong(), remaining);
    }

    boolean storageBlocked() { return RetryDeadline.remainingNanos(storageLimit, nanos.getAsLong()) != 0; }
    void storageFailure() { storageLimit = RetryDeadline.afterMillis(5000, nanos.getAsLong()); }
    void recoveryCooldown() { globalLimit = RetryDeadline.afterMillis(RetryDeadline.MAX_DELAY_MILLIS, nanos.getAsLong()); }

    RetryDeadline backoff(int attempts) {
        return RetryDeadline.afterMillis(Math.min(300000L, 1000L << Math.min(attempts, 8)) + jitter.getAsLong(), nanos.getAsLong());
    }

    static Set<String> categories(SentryEnvelope envelope) {
        var categories = new HashSet<String>();
        for (var item : envelope.getItems()) categories.addAll(quotaCategories(item.getHeader().getType()));
        return Set.copyOf(categories);
    }

    private static Set<String> quotaCategories(SentryItemType type) {
        return switch (type) {
            case Event -> Set.of("error");
            case Transaction -> Set.of("transaction");
            case Attachment -> Set.of("attachment", "attachment_item");
            case Session -> Set.of("session");
            case Profile, ProfileChunk -> Set.of("profile");
            case ReplayEvent, ReplayRecording, ReplayVideo -> Set.of("replay");
            case CheckIn -> Set.of("monitor");
            case Log -> Set.of("log_item", "log_byte");
            case TraceMetric -> Set.of("trace_metric", "trace_metric_byte");
            case Span -> Set.of("span");
            case ClientReport -> Set.of("internal");
            case UserFeedback, Feedback -> Set.of("default");
            case Unknown -> Set.of();
        };
    }

    long remainingDelayNanos(Set<String> categories, long now) {
        long remaining = RetryDeadline.remainingNanos(globalLimit, now);
        for (String category : categories)
            remaining = Math.max(remaining, RetryDeadline.remainingNanos(categoryLimits.get(category), now));
        return remaining;
    }

    private static long duration(double seconds) {
        if (!Double.isFinite(seconds) || seconds < 0) throw new IllegalArgumentException("Invalid rate limit");
        return (long) Math.min(seconds * 1000, RetryDeadline.MAX_DELAY_MILLIS);
    }

    private static RetryDeadline later(RetryDeadline existing, RetryDeadline incoming, long now) {
        return RetryDeadline.remainingNanos(existing, now) > RetryDeadline.remainingNanos(incoming, now) ? existing : incoming;
    }

    void response(int code, String rate, String retryAfter) {
        long now = nanos.getAsLong();
        if (rate != null) for (String limit : rate.split(",")) {
            try {
                String[] fields = limit.trim().split(":", -1);
                if (fields.length < 2) continue;
                var incoming = RetryDeadline.afterMillis(duration(Double.parseDouble(fields[0])), now);
                if (fields[1].isEmpty()) globalLimit = later(globalLimit, incoming, now);
                else for (var category : fields[1].split(";")) {
                    if (CATEGORIES.contains(category)) categoryLimits.merge(category, incoming, (a, b) -> later(a, b, now));
                }
            } catch (IllegalArgumentException ignored) { }
        }
        if (code == 429 && rate == null) {
            long delay = 60000;
            if (retryAfter != null) {
                try { delay = duration(Double.parseDouble(retryAfter)); }
                catch (IllegalArgumentException invalid) {
                    try {
                        long unix = ZonedDateTime.parse(retryAfter, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli();
                        delay = RetryDeadline.legacyRemaining(unix, wallMillis.getAsLong());
                    } catch (RuntimeException ignored) { }
                }
            }
            globalLimit = later(globalLimit, RetryDeadline.afterMillis(delay, now), now);
        }
    }

    void restore(Properties state) {
        String schema = state.getProperty("quotaSchema");
        if (schema != null && !schema.equals("2")) throw new UnsupportedSchema();
        long savedAt = schema == null ? 0 : read(state, "quotaSavedAt", null);
        long wall = wallMillis.getAsLong(), now = nanos.getAsLong();
        var restored = new HashMap<String, RetryDeadline>();
        for (String category : CATEGORIES) {
            var limit = restoreLimit(state, "rate." + category, savedAt, wall, now, schema != null);
            if (limit != null) restored.put(category, limit);
        }
        globalLimit = restoreLimit(state, "rateDeadline", savedAt, wall, now, schema != null);
        categoryLimits.clear();
        categoryLimits.putAll(restored);
    }

    private static RetryDeadline restoreLimit(Properties state, String key, long savedAt, long wall, long now, boolean versioned) {
        long absolute = read(state, key, "0");
        long remaining;
        if (versioned) {
            long saved = read(state, key + ".remaining", "0");
            if ((saved == 0 ? 0 : Math.addExact(savedAt, saved)) != absolute)
                throw new IllegalArgumentException("Inconsistent quota checkpoint");
            remaining = RetryDeadline.restoreRemaining(savedAt, saved, wall);
        } else remaining = RetryDeadline.legacyRemaining(absolute, wall);
        return remaining == 0 ? null : RetryDeadline.afterMillis(remaining, now);
    }

    private static long read(Properties state, String key, String fallback) {
        long value = Long.parseLong(state.getProperty(key, fallback));
        if (value < 0) throw new IllegalArgumentException("Negative quota checkpoint");
        return value;
    }

    void store(Properties state) {
        long wall = wallMillis.getAsLong(), now = nanos.getAsLong();
        state.setProperty("quotaSchema", "2");
        state.setProperty("quotaSavedAt", Long.toString(wall));
        storeLimit(state, "rateDeadline", globalLimit, wall, now);
        categoryLimits.forEach((category, limit) -> storeLimit(state, "rate." + category, limit, wall, now));
    }

    private static void storeLimit(Properties state, String key, RetryDeadline limit, long wall, long now) {
        long remaining = limit == null ? 0 : limit.remainingMillis(now);
        state.setProperty(key, Long.toString(remaining == 0 ? 0 : Math.addExact(wall, remaining)));
        state.setProperty(key + ".remaining", Long.toString(remaining));
    }

    static final class UnsupportedSchema extends IllegalArgumentException { }
}
