package net.methanium.veiled.debug.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

/** Standalone deterministic checks; no Minecraft runtime or test dependency. */
public final class ClientFlightRecorderCheck {
    private static int passed;

    public static void main(String[] arguments) throws InterruptedException {
        run("constructor validation", ClientFlightRecorderCheck::constructorValidation);
        run("bounded spans and invalid samples", ClientFlightRecorderCheck::spanBounds);
        run("bounded frames and detached snapshots", ClientFlightRecorderCheck::frameBounds);
        run("baseline warmup and adaptation", ClientFlightRecorderCheck::baselineWarmup);
        run("absolute and relative thresholds", ClientFlightRecorderCheck::thresholdConjunction);
        run("cooldown and no replay", ClientFlightRecorderCheck::cooldownAndNoReplay);
        run("session caps survive suspension", ClientFlightRecorderCheck::sessionCaps);
        run("inactive gaps and fresh warmup", ClientFlightRecorderCheck::inactiveGaps);
        run("invalid frame intervals", ClientFlightRecorderCheck::invalidIntervals);
        run("negative origins and clock wrap", ClientFlightRecorderCheck::clockWrap);
        run("snapshot defensive copies", ClientFlightRecorderCheck::snapshotCopies);
        concurrentSnapshots();
        passed++;
        System.out.println("ClientFlightRecorder checks passed: " + passed);
    }

    private static void constructorValidation() {
        illegal(() -> new ClientFlightRecorder(0, 1, 100, 2, 0, 1));
        illegal(() -> new ClientFlightRecorder(1, 0, 100, 2, 0, 1));
        illegal(() -> new ClientFlightRecorder(1, 1, 0, 2, 0, 1));
        illegal(() -> new ClientFlightRecorder(1, 1, 100, 0.9, 0, 1));
        illegal(() -> new ClientFlightRecorder(1, 1, 100, Double.NaN, 0, 1));
        illegal(() -> new ClientFlightRecorder(1, 1, 100, Double.POSITIVE_INFINITY, 0, 1));
        illegal(() -> new ClientFlightRecorder(1, 1, 100, 2, -1, 1));
        illegal(() -> new ClientFlightRecorder(1, 1, 100, 2, 0, -1));
        var recorder = new ClientFlightRecorder(1, 1, 100, 1, 0, 0);
        long now = warm(recorder, 0, 10);
        empty(recorder.frame(now + 100, true), "zero cap must disable automatic incidents");
        equal(1, recorder.snapshot().frames().size(), "zero cap must still retain frames");
    }

    private static void spanBounds() {
        var recorder = recorder(3, 3, 100, 2, 0, 1);
        for (int i = 1; i <= 5; i++)
            recorder.span(DiagnosticStage.VOICE_CAPTURE, -i, i, i - 1);
        recorder.span(null, 0, 1, 0);
        recorder.span(DiagnosticStage.VOICE_TICK, 0, 0, 0);
        recorder.span(DiagnosticStage.VOICE_TICK, 0, -1, 0);
        recorder.span(DiagnosticStage.VOICE_TICK, 0, 1, -1);
        var spans = recorder.snapshot().spans();
        equal(3, spans.size(), "span ring capacity");
        for (int i = 0; i < spans.size(); i++) {
            var span = spans.get(i);
            equal(i + 3, span.durationNanos(), "oldest retained span first");
            equal(-(i + 3), span.startedNanos(), "negative start must be retained");
            equal(i + 2, span.units(), "span fields remain paired");
            require(span.stage() == DiagnosticStage.VOICE_CAPTURE, "stage must match span");
        }
    }

    private static void frameBounds() {
        var recorder = recorder(3, 1, 1000, 2, 0, 1);
        long now = -100;
        empty(recorder.frame(now, true), "first frame only anchors the clock");
        for (int i = 0; i < 7; i++) {
            now += 10;
            empty(recorder.frame(now, true), "steady frames must not report");
        }
        var before = recorder.snapshot();
        equal(3, before.frames().size(), "frame ring capacity");
        for (int i = 0; i < 3; i++) {
            equal(-60 + i * 10, before.frames().get(i).startedNanos(), "frame insertion order");
            equal(10, before.frames().get(i).durationNanos(), "frame interval");
        }
        recorder.frame(now + 10, true);
        equal(-60, before.frames().get(0).startedNanos(), "snapshot must not share ring storage");
        equal(-50, recorder.snapshot().frames().get(0).startedNanos(), "subsequent snapshot advances");
        unsupported(() -> before.frames().clear());
        unsupported(() -> before.spans().add(new ClientFlightRecorder.Span(DiagnosticStage.CLIENT_TICK, 0, 1, 0)));
    }

    private static void baselineWarmup() {
        var recorder = recorder(32, 1, 100, 2, 0, 3);
        long now = 0;
        recorder.frame(now, true);
        for (int i = 1; i < ClientFlightRecorder.BASELINE_WARMUP_INTERVALS; i++) {
            now += 10;
            empty(recorder.frame(now, true), "warmup interval");
        }
        now += 1000;
        empty(recorder.frame(now, true), "warmup must finish before classification");
        now += 1000;
        var first = present(recorder.frame(now, true), "post-warmup incident");
        require(first.baselineNanos() > 0 && first.baselineNanos() < 1000,
            "baseline must represent prior intervals");
        equal(1000, first.intervalNanos(), "incident interval");
        equal(1000, last(first.snapshot().frames()).durationNanos(), "incident included in snapshot");

        var adaptive = recorder(32, 1, 100, 2, 0, 3);
        long stable = warm(adaptive, 0, 10);
        stable += 26;
        empty(adaptive.frame(stable, true), "ordinary interval updates baseline");
        var adapted = present(adaptive.frame(stable + 100, true), "adapted baseline incident");
        equal(11, adapted.baselineNanos(), "bounded EWMA update");
        var repeated = present(adaptive.frame(stable + 200, true), "repeated incident");
        equal(11, repeated.baselineNanos(), "stalls must not train the baseline");
    }

    private static void thresholdConjunction() {
        var relativeOnly = recorder(32, 1, 100, 2, 0, 3);
        long now = warm(relativeOnly, 0, 10);
        empty(relativeOnly.frame(now + 50, true), "relative threshold alone is insufficient");

        var absoluteOnly = recorder(32, 1, 150, 3, 0, 3);
        now = warm(absoluteOnly, 0, 100);
        empty(absoluteOnly.frame(now + 200, true), "absolute threshold alone is insufficient");

        var boundary = recorder(32, 1, 20, 2, 0, 3);
        now = warm(boundary, 0, 10);
        present(boundary.frame(now + 20, true), "both inclusive threshold boundaries");
    }

    private static void cooldownAndNoReplay() {
        var recorder = recorder(64, 1, 100, 2, 500, 3);
        long now = warm(recorder, 0, 10);
        now += 100;
        present(recorder.frame(now, true), "first incident");
        now += 100;
        empty(recorder.frame(now, true), "cooldown suppresses incident");
        for (int i = 0; i < 50; i++) {
            now += 10;
            empty(recorder.frame(now, true), "suppressed incident must not replay after cooldown");
        }
        now += 100;
        var next = present(recorder.frame(now, true), "new incident after cooldown");
        equal(10, next.baselineNanos(), "suppressed stalls must not distort baseline");
        empty(recorder.frame(now, true), "same boundary must not report twice");

        var boundary = recorder(32, 1, 100, 2, 100, 3);
        now = warm(boundary, 0, 10);
        present(boundary.frame(now + 100, true), "first cooldown boundary incident");
        present(boundary.frame(now + 200, true), "cooldown is inclusive at elapsed limit");
    }

    private static void sessionCaps() {
        var recorder = recorder(32, 1, 100, 2, 0, 1);
        long now = warm(recorder, 0, 10);
        present(recorder.frame(now + 100, true), "first capped incident");
        empty(recorder.frame(now + 200, true), "session cap");
        recorder.suspend();
        now = warm(recorder, 10000, 10);
        empty(recorder.frame(now + 100, true), "suspension must not re-arm session cap");

        var cooldown = recorder(32, 1, 100, 2, 1000, 3);
        now = warm(cooldown, 0, 10);
        present(cooldown.frame(now + 100, true), "first incident before suspend");
        cooldown.suspend();
        now = warm(cooldown, now + 110, 10);
        empty(cooldown.frame(now + 100, true), "suspension must preserve cooldown");
    }

    private static void inactiveGaps() {
        var recorder = recorder(32, 1, 100, 2, 0, 3);
        warm(recorder, 0, 10);
        int retained = recorder.snapshot().frames().size();
        empty(recorder.frame(100000, false), "inactive boundary");
        empty(recorder.frame(200000, false), "continued inactivity");
        empty(recorder.frame(300000, true), "resume must only anchor clock");
        equal(retained, recorder.snapshot().frames().size(), "inactive gap is not a frame");
        long now = 300100;
        empty(recorder.frame(now, true), "resumption requires fresh warmup");
        for (int i = 1; i < ClientFlightRecorder.BASELINE_WARMUP_INTERVALS; i++) {
            now += 10;
            empty(recorder.frame(now, true), "fresh warmup interval");
        }
        present(recorder.frame(now + 1000, true), "fresh baseline after inactivity");
        for (var frame : recorder.snapshot().frames())
            require(frame.durationNanos() <= 1000, "inactive gap must not enter frame history");
        recorder.suspend();
        empty(recorder.frame(1000000, true), "explicit suspend excludes gap");
        empty(recorder.frame(1001000, true), "explicit suspend clears baseline");
    }

    private static void invalidIntervals() {
        var recorder = recorder(32, 1, 100, 2, 0, 3);
        long now = warm(recorder, 0, 10);
        int retained = recorder.snapshot().frames().size();
        empty(recorder.frame(now, true), "zero interval");
        empty(recorder.frame(now - 1, true), "reversed interval");
        equal(retained, recorder.snapshot().frames().size(), "invalid intervals are not retained");
        now--;
        for (int i = 0; i < ClientFlightRecorder.BASELINE_WARMUP_INTERVALS; i++) {
            now += 10;
            empty(recorder.frame(now, true), "invalid clock requires fresh warmup");
        }
        present(recorder.frame(now + 100, true), "clock can recover after invalid samples");

        var overflow = recorder(1, 1, 100, 2, 0, 1);
        overflow.frame(Long.MIN_VALUE + 1, true);
        empty(overflow.frame(Long.MAX_VALUE - 1, true), "ambiguous overlong interval");
        equal(0, overflow.snapshot().frames().size(), "overflowed negative duration is ignored");
    }

    private static void clockWrap() {
        var recorder = recorder(32, 1, 100, 2, 100, 3);
        long now = warm(recorder, Long.MAX_VALUE - 200, 10);
        now += 100;
        present(recorder.frame(now, true), "incident before clock wraps");
        long started = now;
        now += 100;
        require(now < 0, "test must cross the signed clock boundary");
        var wrapped = present(recorder.frame(now, true), "wrapped clock and cooldown");
        equal(100, wrapped.intervalNanos(), "wrapped elapsed interval");
        equal(started, last(wrapped.snapshot().frames()).startedNanos(), "wrapped frame start");

        var negative = recorder(32, 1, 100, 2, 0, 1);
        now = warm(negative, -1000, 10);
        var incident = present(negative.frame(now + 100, true), "negative clock origin");
        equal(now, last(incident.snapshot().frames()).startedNanos(), "negative incident start");
    }

    private static void snapshotCopies() {
        var frames = new ArrayList<ClientFlightRecorder.Frame>();
        var spans = new ArrayList<ClientFlightRecorder.Span>();
        frames.add(new ClientFlightRecorder.Frame(-1, 1));
        spans.add(new ClientFlightRecorder.Span(DiagnosticStage.PHOTO_PREPARE, -1, 1, 0));
        var snapshot = new ClientFlightRecorder.Snapshot(frames, spans);
        frames.clear();
        spans.clear();
        equal(1, snapshot.frames().size(), "caller frame list must be copied");
        equal(1, snapshot.spans().size(), "caller span list must be copied");
    }

    private static void concurrentSnapshots() throws InterruptedException {
        var recorder = recorder(16, 16, 1000000, 2, 0, 1);
        var start = new CountDownLatch(1);
        var failure = new AtomicReference<Throwable>();
        List<Thread> workers = new ArrayList<>();
        for (int producer = 0; producer < 2; producer++) {
            int offset = producer * 256;
            workers.add(worker(start, failure, () -> {
                for (int i = 0; i < 256; i++) {
                    long units = offset + i;
                    recorder.span(DiagnosticStage.VOICE_CAPTURE, -(units + 1), units + 1, units);
                }
            }));
        }
        workers.add(worker(start, failure, () -> {
            for (int i = 0; i < 256; i++)
                empty(recorder.frame(i * 10L, true), "steady concurrent frames");
        }));
        workers.add(worker(start, failure, () -> {
            for (int i = 0; i < 256; i++) validateConcurrentSnapshot(recorder.snapshot());
        }));
        workers.forEach(Thread::start);
        start.countDown();
        for (Thread worker : workers) {
            worker.join(5000);
            require(!worker.isAlive(), "concurrent check must terminate");
        }
        if (failure.get() != null) throw new AssertionError("concurrent snapshot consistency", failure.get());
        var snapshot = recorder.snapshot();
        validateConcurrentSnapshot(snapshot);
        equal(16, snapshot.frames().size(), "concurrent frame bound");
        equal(16, snapshot.spans().size(), "concurrent span bound");
    }

    private static Thread worker(CountDownLatch start, AtomicReference<Throwable> failure, Runnable operation) {
        return new Thread(() -> {
            try {
                start.await();
                operation.run();
            } catch (Throwable caught) {
                failure.compareAndSet(null, caught);
            }
        });
    }

    private static void validateConcurrentSnapshot(ClientFlightRecorder.Snapshot snapshot) {
        require(snapshot.frames().size() <= 16 && snapshot.spans().size() <= 16, "concurrent capacity bound");
        for (var frame : snapshot.frames()) equal(10, frame.durationNanos(), "untorn concurrent frame");
        for (var span : snapshot.spans()) {
            equal(span.units() + 1, span.durationNanos(), "untorn span duration and units");
            equal(-span.durationNanos(), span.startedNanos(), "untorn span start");
            require(span.stage() == DiagnosticStage.VOICE_CAPTURE, "untorn span stage");
        }
    }

    private static ClientFlightRecorder recorder(int frames, int spans, long absolute, double relative,
                                                 long cooldown, int reports) {
        return new ClientFlightRecorder(frames, spans, absolute, relative, cooldown, reports);
    }

    private static long warm(ClientFlightRecorder recorder, long start, long interval) {
        empty(recorder.frame(start, true), "warmup anchor");
        long now = start;
        for (int i = 0; i < ClientFlightRecorder.BASELINE_WARMUP_INTERVALS; i++) {
            now += interval;
            empty(recorder.frame(now, true), "warmup interval");
        }
        return now;
    }

    private static ClientFlightRecorder.Frame last(List<ClientFlightRecorder.Frame> frames) {
        return frames.get(frames.size() - 1);
    }

    private static void run(String name, Runnable check) {
        try {
            check.run();
            passed++;
        } catch (AssertionError failure) {
            throw new AssertionError(name, failure);
        }
    }

    private static void empty(Optional<ClientFlightRecorder.Stall> value, String message) {
        require(value.isEmpty(), message);
    }

    private static ClientFlightRecorder.Stall present(Optional<ClientFlightRecorder.Stall> value, String message) {
        require(value.isPresent(), message);
        return value.orElseThrow();
    }

    private static void equal(long expected, long actual, String message) {
        if (expected != actual) throw new AssertionError(message + ": expected " + expected + ", got " + actual);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void illegal(Runnable operation) {
        try {
            operation.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("invalid constructor argument was accepted");
    }

    private static void unsupported(Runnable operation) {
        try {
            operation.run();
        } catch (UnsupportedOperationException expected) {
            return;
        }
        throw new AssertionError("snapshot list was mutable");
    }
}
