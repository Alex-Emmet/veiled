package net.methanium.veiled.server.runtime;

import java.util.ArrayDeque;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import net.methanium.veiled.debug.performance.PerformanceCounter;
import net.methanium.veiled.debug.performance.PerformanceGauge;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.diagnostic.ServerDiagnostics.EditorPreparation;
import net.minecraft.server.MinecraftServer;

public final class ServerNextTickQueue {
    public enum Kind { EDITOR_PREPARATION, OTHER }

    private static final Kind[] KINDS = Kind.values();
    private static final int MAX_PENDING = 256;
    private static final int MAX_PER_TICK = 16;
    private static final int OPERATIONS_PER_SLICE = 32;
    private static final long NANOS_PER_TICK = 2_000_000L;

    private record Task(Kind kind, long submitted, Predicate<ResolutionWorkBudget> operation, Runnable discard,
            EditorPreparation editor) {}

    private final java.util.List<ArrayDeque<Task>> queues = java.util.Arrays.stream(KINDS)
        .map(ignored -> new ArrayDeque<Task>()).toList();
    private final String owner = UUID.randomUUID().toString();
    private final LongSupplier clock;
    private volatile Long oldestSubmitted;
    private int nextKind;
    private int pending;
    private boolean running;
    private boolean closed;

    public ServerNextTickQueue() {
        this(System::nanoTime);
    }

    ServerNextTickQueue(LongSupplier clock) {
        this.clock = Objects.requireNonNull(clock);
    }

    public long oldestAgeNanos() {
        Long oldest = oldestSubmitted;
        return oldest == null ? 0 : Math.max(0, clock.getAsLong() - oldest);
    }

    public void schedule(MinecraftServer server, Runnable callback) {
        schedule(server, Kind.OTHER, callback);
    }

    public void schedule(MinecraftServer server, Kind kind, Runnable callback) {
        schedule(server, kind, callback, () -> {});
    }

    public void schedule(MinecraftServer server, Kind kind, Runnable callback, Runnable discard) {
        scheduleCallback(server, kind, callback, discard, null);
    }

    public void scheduleEditorPreparation(MinecraftServer server, EditorPreparation editor, Runnable callback,
            Runnable discard) {
        scheduleCallback(server, Kind.EDITOR_PREPARATION, callback, discard, Objects.requireNonNull(editor));
    }

    private void scheduleCallback(MinecraftServer server, Kind kind, Runnable callback, Runnable discard,
            EditorPreparation editor) {
        Objects.requireNonNull(callback);
        schedule(server, kind, budget -> {
            if (!budget.trySpend()) return false;
            callback.run();
            return true;
        }, discard, editor);
    }

    private void schedule(MinecraftServer server, Kind kind, Predicate<ResolutionWorkBudget> operation,
            Runnable discard, EditorPreparation editor) {
        requireServerThread(server);
        admit(kind, operation, discard, editor);
    }

    void admitWork(Kind kind, ExactWork<Void> work) {
        admit(kind, work::advance, work::cancel, null);
    }

    private void admit(Kind kind, Predicate<ResolutionWorkBudget> operation, Runnable discard,
            EditorPreparation editor) {
        var task = new Task(Objects.requireNonNull(kind), clock.getAsLong(), operation, Objects.requireNonNull(discard), editor);
        if (closed || pending >= MAX_PENDING) {
            discard(task);
            throw new RejectedExecutionException("Veiled next-tick queue is unavailable");
        }
        queues.get(kind.ordinal()).addLast(task);
        pending++;
        count(PerformanceCounter.SERVER_NEXT_TICK_SUBMITTED);
        update();
    }

    public void runScheduled(MinecraftServer server) {
        requireServerThread(server);
        dispatch(server);
    }

    void dispatch(MinecraftServer server) {
        if (running || pending == 0) return;
        running = true;
        long tickStarted = clock.getAsLong();
        int[] eligible = queues.stream().mapToInt(ArrayDeque::size).toArray();
        try {
            for (int dispatched = 0; !closed && dispatched < MAX_PER_TICK
                    && clock.getAsLong() - tickStarted < NANOS_PER_TICK; dispatched++) {
                int kind = nextEligibleKind(eligible);
                if (kind < 0) break;

                eligible[kind]--;
                nextKind = (kind + 1) % KINDS.length;
                var queue = queues.get(kind);
                var task = queue.removeFirst();
                long started = clock.getAsLong();
                boolean yielded = runSlice(server, task, tickStarted, started);
                if (yielded && !closed) {
                    queue.addLast(new Task(task.kind(), clock.getAsLong(), task.operation(), task.discard(), task.editor()));
                } else {
                    pending--;
                    if (yielded) discard(task);
                }
            }
        } finally {
            running = false;
            update();
        }
    }

    private int nextEligibleKind(int[] eligible) {
        for (int offset = 0; offset < KINDS.length; offset++) {
            int kind = (nextKind + offset) % KINDS.length;
            if (eligible[kind] > 0) return kind;
        }
        return -1;
    }

    private boolean runSlice(MinecraftServer server, Task task, long tickStarted, long started) {
        boolean editor = task.kind() == Kind.EDITOR_PREPARATION;
        var execution = editor ? PerformanceStage.SERVER_EDITOR_PREPARATION_EXECUTION : PerformanceStage.SERVER_NEXT_TICK_EXECUTION;
        try {
            PerformanceRegistry.shared.recordQueueWait(editor ? PerformanceStage.SERVER_EDITOR_PREPARATION_WAIT
                : PerformanceStage.SERVER_NEXT_TICK_WAIT, started - task.submitted());
        } catch (RuntimeException | LinkageError ignored) { }

        try {
            var budget = new ResolutionWorkBudget(OPERATIONS_PER_SLICE,
                () -> !closed && clock.getAsLong() - tickStarted < NANOS_PER_TICK);
            if (!task.operation().test(budget)) return true;
            count(PerformanceCounter.SERVER_NEXT_TICK_COMPLETED);
        } catch (Throwable failure) {
            discard(task);
            count(PerformanceCounter.SERVER_NEXT_TICK_FAILED);
            if (task.editor() != null) ServerRuntime.recordEditorPreparationFailure(server, failure, task.editor());
            else ServerRuntime.recordFailure(server, execution, failure, null);
            net.methanium.veiled.Veiled.LOGGER.error("Failure in next-tick task", failure);
        } finally {
            long finished = clock.getAsLong();
            if (started - tickStarted < NANOS_PER_TICK && finished - tickStarted > NANOS_PER_TICK) {
                count(PerformanceCounter.SERVER_NEXT_TICK_OVERRUN);
            }
            try { PerformanceRegistry.shared.record(execution, finished - started); }
            catch (RuntimeException | LinkageError ignored) { }
        }
        return false;
    }

    public int size() {
        return pending;
    }

    public int clear(MinecraftServer server) {
        requireServerThread(server);
        return close();
    }

    int close() {
        closed = true;
        int cleared = 0;
        for (var queue : queues) {
            Task task;
            while ((task = queue.pollFirst()) != null) {
                pending--;
                cleared++;
                discard(task);
            }
        }
        try { PerformanceRegistry.shared.add(PerformanceCounter.SERVER_NEXT_TICK_CLEARED, cleared); }
        catch (RuntimeException | LinkageError ignored) { }
        update();
        return cleared;
    }

    private static void discard(Task task) {
        try {
            task.discard().run();
        } catch (RuntimeException | LinkageError failure) {
            net.methanium.veiled.Veiled.LOGGER.error("Failure discarding next-tick task", failure);
        }
    }

    private void update() {
        long now = clock.getAsLong();
        Long oldest = null;
        for (var queue : queues) {
            var head = queue.peekFirst();
            if (head != null && (oldest == null || now - head.submitted() > now - oldest)) oldest = head.submitted();
        }
        oldestSubmitted = oldest;
        try { PerformanceRegistry.shared.gauge(PerformanceGauge.SERVER_NEXT_TICK_PENDING, owner, pending); }
        catch (RuntimeException | LinkageError ignored) { }
    }

    private static void count(PerformanceCounter counter) {
        try { PerformanceRegistry.shared.add(counter, 1); }
        catch (RuntimeException | LinkageError ignored) { }
    }

    private static void requireServerThread(MinecraftServer server) {
        if (!server.isSameThread()) throw new IllegalStateException("Operation must run on Minecraft server thread");
    }
}
