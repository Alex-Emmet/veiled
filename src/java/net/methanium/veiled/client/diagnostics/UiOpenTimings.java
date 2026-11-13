package net.methanium.veiled.client.diagnostics;

import java.util.*;
import java.util.function.LongSupplier;

public final class UiOpenTimings {
    public record Start(long monotonicNanos, long unixMillis) {}
    public static Start captureStart() { return new Start(System.nanoTime(), System.currentTimeMillis()); }
    public enum Milestone {
        REQUEST_SENT("input_to_request_nanos"), RESPONSE_ACCEPTED("input_to_response_nanos"),
        SCREEN_INSTALLED("input_to_screen_nanos"), BACKGROUND_EXTRACTED("input_to_background_nanos"),
        CONTENT_EXTRACTED("input_to_content_nanos"), MENU_BOUND("input_to_menu_nanos");
        private final String metric;
        Milestone(String metric) { this.metric = metric; }
    }
    private final LongSupplier clock;
    private final long started;
    private final EnumMap<Milestone, Long> marks = new EnumMap<>(Milestone.class);
    public UiOpenTimings() { this(System::nanoTime); }
    public UiOpenTimings(Start start) { clock = System::nanoTime; started = Objects.requireNonNull(start).monotonicNanos(); }
    UiOpenTimings(LongSupplier clock) { this.clock = Objects.requireNonNull(clock); started = clock.getAsLong(); }
    public void mark(Milestone milestone) {
        Objects.requireNonNull(milestone);
        if (marks.containsKey(milestone)) return;
        long elapsed = clock.getAsLong() - started;
        if (elapsed < 0) throw new IllegalStateException("Non-monotonic clock");
        marks.put(milestone, elapsed);
    }
    public Map<String, Long> measurements() {
        var result = new LinkedHashMap<String, Long>();
        marks.forEach((milestone, elapsed) -> result.put(milestone.metric, elapsed));
        addInterval(result, "request_to_response_nanos", Milestone.REQUEST_SENT, Milestone.RESPONSE_ACCEPTED);
        addInterval(result, "background_to_content_nanos", Milestone.BACKGROUND_EXTRACTED, Milestone.CONTENT_EXTRACTED);
        return Map.copyOf(result);
    }
    private void addInterval(Map<String, Long> result, String name, Milestone from, Milestone to) {
        Long start = marks.get(from), end = marks.get(to);
        if (start != null && end != null && end >= start) result.put(name, end - start);
    }
}
