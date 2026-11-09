package net.methanium.veiled.debug.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Bounded, in-memory client timing history. Ordinary writes allocate no objects.
 * All timestamps belong to the same monotonic clock, normally System.nanoTime().
 * Signed origins and wrap are supported by subtracting timestamps; as with
 * nanoTime, individual elapsed intervals must not exceed Long.MAX_VALUE.
 * This class performs no I/O and retains no game objects, strings, or exceptions.
 */
public final class ClientFlightRecorder {
    public static final int BASELINE_WARMUP_INTERVALS = 8;
    private static final int BASELINE_SMOOTHING_DIVISOR = 16;
    private static final DiagnosticStage[] STAGES = DiagnosticStage.values();

    public record Frame(long startedNanos, long durationNanos, DiagnosticWorkload workload) {
        public Frame(long startedNanos, long durationNanos) { this(startedNanos, durationNanos, DiagnosticWorkload.WORLD); }
    }
    public record Span(DiagnosticStage stage, long startedNanos, long durationNanos, long units) {}

    /** Oldest retained insertion first; both lists are immutable detached copies. */
    public record Snapshot(List<Frame> frames, List<Span> spans) {
        public Snapshot {
            frames = List.copyOf(frames);
            spans = List.copyOf(spans);
        }
    }

    /** The baseline is the estimate before the reported interval was observed. */
    public record Stall(long intervalNanos, long baselineNanos, Snapshot snapshot) {}

    private final long[] frameStarts;
    private final long[] frameDurations;
    private final int[] frameWorkloads;
    private final int[] spanStages;
    private final long[] spanStarts;
    private final long[] spanDurations;
    private final long[] spanUnits;
    private final long slowFrameNanos;
    private final double relativeMultiplier;
    private final long cooldownNanos;
    private final int maxAutomaticReports;

    private int frameNext;
    private int frameCount;
    private int spanNext;
    private int spanCount;
    private boolean hasPreviousFrame;
    private long previousFrameNanos;
    private DiagnosticWorkload previousFrameWorkload;
    private int baselineSamples;
    private long baselineNanos;
    private boolean hasPreviousReport;
    private long previousReportNanos;
    private int automaticReports;

    public ClientFlightRecorder(int frameCapacity, int spanCapacity, long slowFrameNanos,
                               double relativeMultiplier, long cooldownNanos, int maxAutomaticReports) {
        if (frameCapacity <= 0 || spanCapacity <= 0)
            throw new IllegalArgumentException("Timing capacities must be positive");
        if (slowFrameNanos <= 0)
            throw new IllegalArgumentException("The slow-frame threshold must be positive");
        if (!Double.isFinite(relativeMultiplier) || relativeMultiplier < 1.0)
            throw new IllegalArgumentException("The relative multiplier must be finite and at least one");
        if (cooldownNanos < 0 || maxAutomaticReports < 0)
            throw new IllegalArgumentException("Report limits must be nonnegative");
        frameStarts = new long[frameCapacity];
        frameDurations = new long[frameCapacity];
        frameWorkloads = new int[frameCapacity];
        spanStages = new int[spanCapacity];
        spanStarts = new long[spanCapacity];
        spanDurations = new long[spanCapacity];
        spanUnits = new long[spanCapacity];
        this.slowFrameNanos = slowFrameNanos;
        this.relativeMultiplier = relativeMultiplier;
        this.cooldownNanos = cooldownNanos;
        this.maxAutomaticReports = maxAutomaticReports;
    }

    /** Invalid samples are ignored. A negative start is a valid nanoTime origin. */
    public synchronized void span(DiagnosticStage stage, long startedNanos, long durationNanos, long units) {
        if (stage == null || durationNanos <= 0 || units < 0) return;
        spanStages[spanNext] = stage.ordinal();
        spanStarts[spanNext] = startedNanos;
        spanDurations[spanNext] = durationNanos;
        spanUnits[spanNext] = units;
        spanNext = advance(spanNext, spanStarts.length);
        if (spanCount < spanStarts.length) spanCount++;
    }

    /**
     * Observe a completed frame boundary. Both ends of a recorded interval must
     * be eligible. Call with false for a title screen, loading, pause, or lost
     * focus; resuming first anchors the clock, then warms a fresh baseline.
     * An incident requires both the absolute and relative thresholds. Samples
     * that meet them never train the baseline, including rate-limited samples.
     * Suppressed incidents are consumed here, never queued for later replay.
     */
    public Optional<Stall> frame(long nowNanos, boolean eligible) {
        return frame(nowNanos, eligible, DiagnosticWorkload.WORLD);
    }

    public Optional<Stall> frame(long nowNanos, boolean eligible, DiagnosticWorkload workload) {
        RawSnapshot retained;
        long interval;
        long incidentBaseline;
        synchronized (this) {
            if (!eligible || workload == null) {
                resetContinuity();
                return Optional.empty();
            }
            if (hasPreviousFrame && previousFrameWorkload != workload) resetContinuity();
            if (!hasPreviousFrame) {
                previousFrameNanos = nowNanos;
                previousFrameWorkload = workload;
                hasPreviousFrame = true;
                return Optional.empty();
            }
            long startedNanos = previousFrameNanos;
            interval = nowNanos - startedNanos;
            previousFrameNanos = nowNanos;
            if (interval <= 0) {
                // Duplicate/reversed clocks cannot become a giant positive stall.
                baselineSamples = 0;
                baselineNanos = 0;
                return Optional.empty();
            }
            frameStarts[frameNext] = startedNanos;
            frameDurations[frameNext] = interval;
            frameWorkloads[frameNext] = workload.ordinal();
            frameNext = advance(frameNext, frameStarts.length);
            if (frameCount < frameStarts.length) frameCount++;

            boolean stalled = baselineSamples >= BASELINE_WARMUP_INTERVALS
                && interval >= slowFrameNanos
                && (double) interval / baselineNanos >= relativeMultiplier;
            if (!stalled) {
                learnBaseline(interval);
                return Optional.empty();
            }
            if (automaticReports >= maxAutomaticReports) return Optional.empty();
            if (hasPreviousReport) {
                long elapsed = nowNanos - previousReportNanos;
                if (elapsed < 0 || elapsed < cooldownNanos) return Optional.empty();
            }
            incidentBaseline = baselineNanos;
            previousReportNanos = nowNanos;
            hasPreviousReport = true;
            automaticReports++;
            retained = capture();
        }
        // Only bounded primitive array copies occur while holding the monitor.
        return Optional.of(new Stall(interval, incidentBaseline, retained.snapshot()));
    }

    public Snapshot snapshot() {
        RawSnapshot retained;
        synchronized (this) {
            retained = capture();
        }
        return retained.snapshot();
    }

    /** Retains history and session report limits, but excludes the inactive gap. */
    public synchronized void suspend() {
        resetContinuity();
    }

    private void resetContinuity() {
        hasPreviousFrame = false;
        baselineSamples = 0;
        baselineNanos = 0;
    }

    private void learnBaseline(long interval) {
        if (baselineSamples < BASELINE_WARMUP_INTERVALS) {
            baselineSamples++;
            baselineNanos += (interval - baselineNanos) / baselineSamples;
        } else {
            baselineNanos += (interval - baselineNanos) / BASELINE_SMOOTHING_DIVISOR;
        }
    }

    private RawSnapshot capture() {
        return new RawSnapshot(copy(frameStarts, frameNext, frameCount),
            copy(frameDurations, frameNext, frameCount),
            copy(frameWorkloads, frameNext, frameCount),
            copy(spanStages, spanNext, spanCount), copy(spanStarts, spanNext, spanCount),
            copy(spanDurations, spanNext, spanCount), copy(spanUnits, spanNext, spanCount));
    }

    private static int advance(int index, int capacity) {
        return index + 1 == capacity ? 0 : index + 1;
    }

    private static long[] copy(long[] source, int next, int count) {
        long[] result = new long[count];
        int start = next - count;
        if (start < 0) start += source.length;
        int first = Math.min(count, source.length - start);
        System.arraycopy(source, start, result, 0, first);
        System.arraycopy(source, 0, result, first, count - first);
        return result;
    }

    private static int[] copy(int[] source, int next, int count) {
        int[] result = new int[count];
        int start = next - count;
        if (start < 0) start += source.length;
        int first = Math.min(count, source.length - start);
        System.arraycopy(source, start, result, 0, first);
        System.arraycopy(source, 0, result, first, count - first);
        return result;
    }

    private record RawSnapshot(long[] frameStarts, long[] frameDurations, int[] frameWorkloads, int[] spanStages,
                               long[] spanStarts, long[] spanDurations, long[] spanUnits) {
        Snapshot snapshot() {
            var frames = new ArrayList<Frame>(frameStarts.length);
            for (int i = 0; i < frameStarts.length; i++)
                frames.add(new Frame(frameStarts[i], frameDurations[i], DiagnosticWorkload.values()[frameWorkloads[i]]));
            var spans = new ArrayList<Span>(spanStarts.length);
            for (int i = 0; i < spanStarts.length; i++)
                spans.add(new Span(STAGES[spanStages[i]], spanStarts[i], spanDurations[i], spanUnits[i]));
            return new Snapshot(frames, spans);
        }
    }
}
