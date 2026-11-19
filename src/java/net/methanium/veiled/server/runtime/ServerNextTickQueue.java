package net.methanium.veiled.server.runtime;

import net.methanium.veiled.server.*;

import java.util.ArrayDeque;
import java.util.Objects;
import java.util.Queue;

import net.minecraft.server.MinecraftServer;
import net.methanium.veiled.debug.performance.*;

public final class ServerNextTickQueue {
    public enum Kind { EDITOR_PREPARATION, OTHER }
    private record Task(Kind kind, long submitted, Runnable operation) {}
    private Queue<Task> next = new ArrayDeque<>();
    private final String owner = java.util.UUID.randomUUID().toString();
    private volatile long oldestSubmitted;

    public long oldestAgeNanos() { long oldest = oldestSubmitted; return oldest == 0 ? 0 : Math.max(0, System.nanoTime() - oldest); }

    public void schedule(MinecraftServer server, Runnable task) {
        schedule(server, Kind.OTHER, task);
    }

    public void schedule(MinecraftServer server, Kind kind, Runnable task) {
        requireServerThread(server);
        next.add(new Task(Objects.requireNonNull(kind), System.nanoTime(), Objects.requireNonNull(task)));
        count(PerformanceCounter.SERVER_NEXT_TICK_SUBMITTED);
        update();
    }

    public void runScheduled(MinecraftServer server) {
        requireServerThread(server);
        Queue<Task> ready = next;
        next = new ArrayDeque<>();
        Task task;
        while ((task = ready.poll()) != null) {
            long started = System.nanoTime();
            try { PerformanceRegistry.shared.recordQueueWait(task.kind() == Kind.EDITOR_PREPARATION
                ? PerformanceStage.SERVER_EDITOR_PREPARATION_WAIT : PerformanceStage.SERVER_NEXT_TICK_WAIT, started - task.submitted()); }
            catch (RuntimeException | LinkageError ignored) { }
            try {
                task.operation().run();
                count(PerformanceCounter.SERVER_NEXT_TICK_COMPLETED);
            } catch (Throwable failure) {
                count(PerformanceCounter.SERVER_NEXT_TICK_FAILED);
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
        int size = next.size();
        next.clear();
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
