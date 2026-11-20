package net.methanium.veiled.server.runtime;

import net.methanium.veiled.server.*;

import java.util.ArrayDeque;
import java.util.Objects;
import java.util.Queue;
import java.util.concurrent.RejectedExecutionException;

import net.minecraft.server.MinecraftServer;
import net.methanium.veiled.debug.performance.*;
import net.methanium.veiled.server.diagnostic.ServerDiagnostics.EditorPreparation;

public final class ServerNextTickQueue {
    public enum Kind { EDITOR_PREPARATION, OTHER }
    private static final int MAX_PENDING = 256;
    private static final int MAX_PER_TICK = 16;
    private record Task(Kind kind, long submitted, Runnable operation, Runnable discard, EditorPreparation editor) {}
    private final Queue<Task> next = new ArrayDeque<>();
    private boolean closed;
    private final String owner = java.util.UUID.randomUUID().toString();
    private volatile long oldestSubmitted;

    public long oldestAgeNanos() { long oldest = oldestSubmitted; return oldest == 0 ? 0 : Math.max(0, System.nanoTime() - oldest); }

    public void schedule(MinecraftServer server, Runnable task) {
        schedule(server, Kind.OTHER, task);
    }

    public void schedule(MinecraftServer server, Kind kind, Runnable task) {
        schedule(server, kind, task, () -> {});
    }

    public void schedule(MinecraftServer server, Kind kind, Runnable task, Runnable discard) {
        schedule(server, kind, task, discard, null);
    }

    public void scheduleEditorPreparation(MinecraftServer server, EditorPreparation editor, Runnable task, Runnable discard) {
        schedule(server, Kind.EDITOR_PREPARATION, task, discard, Objects.requireNonNull(editor));
    }

    private void schedule(MinecraftServer server, Kind kind, Runnable task, Runnable discard, EditorPreparation editor) {
        requireServerThread(server);
        if (closed || next.size() >= MAX_PENDING) {
            throw new RejectedExecutionException("Veiled next-tick queue is unavailable");
        }
        next.add(new Task(Objects.requireNonNull(kind), System.nanoTime(), Objects.requireNonNull(task),
            Objects.requireNonNull(discard), editor));
        count(PerformanceCounter.SERVER_NEXT_TICK_SUBMITTED);
        update();
    }

    public void runScheduled(MinecraftServer server) {
        requireServerThread(server);
        int budget = Math.min(next.size(), MAX_PER_TICK);
        for (int index = 0; index < budget && !next.isEmpty(); index++) {
            Task task = next.remove();
            long started = System.nanoTime();
            try { PerformanceRegistry.shared.recordQueueWait(task.kind() == Kind.EDITOR_PREPARATION
                ? PerformanceStage.SERVER_EDITOR_PREPARATION_WAIT : PerformanceStage.SERVER_NEXT_TICK_WAIT, started - task.submitted()); }
            catch (RuntimeException | LinkageError ignored) { }
            try {
                task.operation().run();
                count(PerformanceCounter.SERVER_NEXT_TICK_COMPLETED);
            } catch (Throwable failure) {
                count(PerformanceCounter.SERVER_NEXT_TICK_FAILED);
                if (task.editor() != null) ServerRuntime.recordEditorPreparationFailure(server, failure, task.editor());
                else ServerRuntime.recordFailure(server, task.kind() == Kind.EDITOR_PREPARATION
                    ? PerformanceStage.SERVER_EDITOR_PREPARATION_EXECUTION : PerformanceStage.SERVER_NEXT_TICK_EXECUTION, failure, null);
                net.methanium.veiled.Veiled.LOGGER.error("Failure in next-tick task", failure);
            } finally {
                try { PerformanceRegistry.shared.record(task.kind() == Kind.EDITOR_PREPARATION
                    ? PerformanceStage.SERVER_EDITOR_PREPARATION_EXECUTION : PerformanceStage.SERVER_NEXT_TICK_EXECUTION, System.nanoTime() - started); }
                catch (RuntimeException | LinkageError ignored) { }
            }
        }
        update();
    }

    public int size() {
        return next.size();
    }

    public int clear(MinecraftServer server) {
        requireServerThread(server);
        closed = true;
        int size = next.size();
        Task task;
        while ((task = next.poll()) != null) {
            try {
                task.discard().run();
            } catch (RuntimeException | LinkageError failure) {
                net.methanium.veiled.Veiled.LOGGER.error("Failure discarding next-tick task", failure);
            }
        }
        try { PerformanceRegistry.shared.add(PerformanceCounter.SERVER_NEXT_TICK_CLEARED, size); }
        catch (RuntimeException | LinkageError ignored) { }
        update();
        return size;
    }

    private void update() {
        oldestSubmitted = next.isEmpty() ? 0 : next.peek().submitted();
        try { PerformanceRegistry.shared.gauge(PerformanceGauge.SERVER_NEXT_TICK_PENDING, owner, next.size()); }
        catch (RuntimeException | LinkageError ignored) { }
    }
    private static void count(PerformanceCounter counter) {
        try { PerformanceRegistry.shared.add(counter, 1); } catch (RuntimeException | LinkageError ignored) { }
    }

    private static void requireServerThread(MinecraftServer server) {
        if (!server.isSameThread()) {
            throw new IllegalStateException("Operation must run on Minecraft server thread");
        }
    }
}
