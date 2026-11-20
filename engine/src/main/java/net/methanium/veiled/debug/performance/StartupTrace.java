package net.methanium.veiled.debug.performance;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Relative monotonic spans only. Exports deliberately omit participant identities and failure messages. */
public final class StartupTrace {
    public record Span(PerformanceStage stage, long startOffsetNanos, long wallDurationNanos,
            StartupOutcome outcome, ObservedOperationIdentity identity) {
        public boolean success() { return outcome == StartupOutcome.COMPLETED; }
    }
    public record Snapshot(UUID matchId, long mapRevision, int participants, long wallDurationNanos,
            StartupOutcome outcome, List<Span> spans, Map<String, Long> counters,
            long startedUnixMillis, ObservedOperationIdentity identity, long omittedSpans) {
        public Snapshot { spans = List.copyOf(spans); counters = Map.copyOf(counters); }
        public boolean success() { return outcome == StartupOutcome.COMPLETED; }
    }
    private final PerformanceRegistry registry;
    private final UUID matchId;
    private final long revision;
    private final int participants;
    private final long startedUnixMillis = System.currentTimeMillis();
    private final long started = System.nanoTime();
    private final ObservedOperationIdentity identity = ObservedOperationIdentity.root();
    private record Active(long started, ObservedOperationIdentity identity) { }
    private long omittedSpans;
    private final EnumMap<PerformanceStage, Active> active = new EnumMap<>(PerformanceStage.class);
    private final EnumMap<PerformanceStage, PerformanceJfrEvent> events = new EnumMap<>(PerformanceStage.class);
    private final List<Span> spans = new ArrayList<>();
    private final Map<String, Long> counters = new LinkedHashMap<>();
    private boolean complete;
    private boolean success = true;
    public StartupTrace(PerformanceRegistry registry, UUID matchId, long revision, int participants) {
        this.registry = registry; this.matchId = matchId; this.revision = revision; this.participants = participants;
    }
    public ObservedOperationIdentity identity() { return identity; }

    public synchronized void begin(PerformanceStage stage) {
        if (complete || active.containsKey(stage)) return;
        active.put(stage, new Active(System.nanoTime(), identity.child()));
        var event = new PerformanceJfrEvent();
        event.stage = stage.name();
        event.begin();
        events.put(stage, event);
    }
    public synchronized void finish(PerformanceStage stage) { end(stage, StartupOutcome.COMPLETED); }
    public synchronized void fail(PerformanceStage stage, Throwable error) { end(stage, StartupOutcome.FAILED); success = false; }
    private void end(PerformanceStage stage, StartupOutcome outcome) {
        Active interval = active.remove(stage);
        if (interval == null || complete) return;
        long start = interval.started();
        long duration = System.nanoTime() - start;
        var event = events.remove(stage);
        event.outcome = outcome.name();
        event.end();
        if (event.shouldCommit()) event.commit();
        registry.recordWall(stage, duration);
        if (spans.size() < 256) spans.add(new Span(stage, start - started, duration, outcome, interval.identity()));
        else omittedSpans++;
    }
    public synchronized void counter(String name, long value) {
        if (!complete && counters.size() < 32) counters.put(name, value);
    }
    public synchronized void complete() { complete(true); }
    public synchronized void complete(boolean ok) {
        complete(ok ? StartupOutcome.COMPLETED : StartupOutcome.FAILED);
    }
    public synchronized void complete(StartupOutcome outcome) {
        if (complete) return;
        if (!success && outcome == StartupOutcome.COMPLETED) outcome = StartupOutcome.FAILED;
        for (var stage : List.copyOf(active.keySet())) end(stage, outcome);
        complete = true;
        registry.retain(new Snapshot(matchId, revision, participants, System.nanoTime() - started,
            outcome, spans, counters, startedUnixMillis, identity, omittedSpans));
    }
}
