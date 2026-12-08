package net.methanium.veiled.client.atmosphere;

import java.lang.ref.WeakReference;
import java.util.concurrent.atomic.AtomicLong;
import jdk.jfr.Category;
import jdk.jfr.Event;
import jdk.jfr.Label;
import jdk.jfr.Name;

public final class RendererReloadDiagnostics {
    public record Progress(long operation, String trigger, String phase, long operationStartedNanos,
            long phaseStartedNanos, Thread owner) {}

    private static final AtomicLong OPERATIONS = new AtomicLong();
    private static volatile Progress progress;
    private static volatile long revision;
    private static PendingFrame pendingFrame;

    private RendererReloadDiagnostics() {}

    public static Progress progress() {
        return progress;
    }

    public static long revision() {
        return revision;
    }

    public static Scope reload(String trigger) {
        pendingFrame = null;
        return new Scope(null, OPERATIONS.incrementAndGet(), trigger, "reload", null);
    }

    public static void structuralOutcome(long operation, String failurePhase, String outcome) {
        var event = new StructuralOutcomeEvent();
        event.operation = operation;
        event.failurePhase = failurePhase;
        event.outcome = outcome;
        event.commit();
    }

    public static void preparedPipeline(Object pipeline) {
        var current = progress;
        if (current != null && current.owner() == Thread.currentThread()) {
            pendingFrame = new PendingFrame(new WeakReference<>(pipeline), current.operation(), current.trigger(),
                current.operationStartedNanos());
        }
    }

    public static void endPrimaryWorldRender(Object pipeline, boolean rendered) {
        var pending = pendingFrame;
        if (pending == null || pipeline == null || pending.pipeline().get() != pipeline) return;
        pendingFrame = null;

        var event = new FirstWorldRenderEvent();
        event.operation = pending.operation();
        event.trigger = pending.trigger();
        event.elapsedNanos = System.nanoTime() - pending.startedNanos();
        event.completed = rendered;
        event.commit();
    }

    public static Scope phase(String phase) {
        return phase(phase, null);
    }

    public static Scope phase(String phase, String program) {
        var current = progress;
        if (current == null || current.owner() != Thread.currentThread()) return null;
        return new Scope(current, current.operation(), current.trigger(), phase, program);
    }

    public static Scope rendererWork(String phase) {
        var stage = phase(phase);
        return stage != null ? stage : new Scope(null, OPERATIONS.incrementAndGet(), "world_pipeline", phase, null);
    }

    public static final class Scope implements AutoCloseable {
        private final Progress parent;
        private final StageEvent event;

        private Scope(Progress parent, long operation, String trigger, String phase, String program) {
            this.parent = parent;
            event = new StageEvent();
            event.operation = operation;
            event.trigger = trigger;
            event.phase = phase;
            event.program = program;
            long now = System.nanoTime();
            progress = new Progress(operation, trigger, phase, parent == null ? now : parent.operationStartedNanos(),
                now, Thread.currentThread());
            event.begin();
        }

        public void complete() {
            complete("returned");
        }

        public void complete(String outcome) {
            event.outcome = outcome;
        }

        @Override public void close() {
            if (parent == null) revision = event.operation;
            progress = parent;
            event.commit();
        }
    }

    @Name("veiled.RendererReloadStage")
    @Label("Veiled renderer reload stage")
    @Category({"Veiled", "Rendering"})
    private static final class StageEvent extends Event {
        long operation;
        String trigger;
        String phase;
        String program;
        String outcome = "threw";
    }

    private record PendingFrame(WeakReference<Object> pipeline, long operation, String trigger, long startedNanos) {}

    @Name("veiled.RendererStructuralOutcome")
    @Label("Renderer structural settings outcome")
    @Category({"Veiled", "Rendering"})
    private static final class StructuralOutcomeEvent extends Event {
        long operation;
        String failurePhase;
        String outcome;
    }

    @Name("veiled.RendererFirstWorldRender")
    @Label("First primary world render after pipeline preparation")
    @Category({"Veiled", "Rendering"})
    private static final class FirstWorldRenderEvent extends Event {
        long operation;
        String trigger;
        @jdk.jfr.Timespan(jdk.jfr.Timespan.NANOSECONDS) long elapsedNanos;
        boolean completed;
    }
}
