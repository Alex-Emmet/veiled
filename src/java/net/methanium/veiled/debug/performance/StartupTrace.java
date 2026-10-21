package net.methanium.veiled.debug.performance;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Relative monotonic spans only. Exports deliberately omit participant identities and failure messages. */
public final class StartupTrace {
    public record Span(PerformanceStage stage, long startOffsetNanos, long wallDurationNanos, boolean success) {}
    public record Snapshot(UUID matchId, long mapRevision, int participants, long wallDurationNanos,
            boolean success, List<Span> spans, Map<String, Long> counters) {
        public Snapshot { spans = List.copyOf(spans); counters = Map.copyOf(counters); }
    }
    private final PerformanceRegistry registry;
    private final UUID matchId;
    private final long revision;
    private final int participants;
    private final long started = System.nanoTime();
    private final EnumMap<PerformanceStage, Long> active = new EnumMap<>(PerformanceStage.class);
    private final EnumMap<PerformanceStage, PerformanceJfrEvent> events = new EnumMap<>(PerformanceStage.class);
    private final List<Span> spans = new ArrayList<>();
    private final Map<String, Long> counters = new LinkedHashMap<>();
    private boolean complete;
    private boolean success = true;
    public StartupTrace(PerformanceRegistry registry, UUID matchId, long revision, int participants) {
        this.registry = registry; this.matchId = matchId; this.revision = revision; this.participants = participants;
    }
    public synchronized void begin(PerformanceStage stage) {
        if (complete || active.containsKey(stage)) return;
        active.put(stage, System.nanoTime());
        var event = new PerformanceJfrEvent();
        event.stage = stage.name();
        event.begin();
        events.put(stage, event);
    }
    public synchronized void finish(PerformanceStage stage) { end(stage, true); }
    public synchronized void fail(PerformanceStage stage, Throwable error) { end(stage, false); success = false; }
    private void end(PerformanceStage stage, boolean ok) {
        Long start = active.remove(stage);
        if (start == null || complete) return;
        long duration = System.nanoTime() - start;
        var event = events.remove(stage);
        event.outcome = ok ? "success" : "failure";
        event.end();
        if (event.shouldCommit()) event.commit();
        registry.recordWall(stage, duration);
        if (registry.detailed() && spans.size() < 256) spans.add(new Span(stage, start - started, duration, ok));
    }
    public synchronized void counter(String name, long value) {
        if (!complete && counters.size() < 32) counters.put(name, value);
    }
    public synchronized void complete() { complete(true); }
    public synchronized void complete(boolean ok) {
        if (complete) return;
        for (var stage : List.copyOf(active.keySet())) end(stage, ok);
        complete = true;
        registry.retain(new Snapshot(matchId, revision, participants, System.nanoTime() - started,
            success && ok, spans, counters));
    }
}
