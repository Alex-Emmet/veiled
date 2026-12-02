package net.methanium.veiled.client.screen.cartography.support;

import net.methanium.veiled.client.screen.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;

public final class CartographyEditorJobs implements AutoCloseable {
    private final Consumer<Runnable> dispatch;
    private final ThreadPoolExecutor executor;
    private final Map<String, java.util.concurrent.Future<?>> running = new HashMap<>();
    private final Map<String, Long> generations = new HashMap<>();
    private boolean closed;

    public CartographyEditorJobs(Minecraft minecraft) {
        this(minecraft::execute, new ThreadPoolExecutor(
            1,
            1,
            0L,
            TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(4),
            Thread.ofPlatform().name("veiled-cartography-worker-", 0).daemon(true).factory(),
            new ThreadPoolExecutor.AbortPolicy()
        ));
    }

    public CartographyEditorJobs(Consumer<Runnable> dispatch, ThreadPoolExecutor executor) {
        this.dispatch = dispatch;
        this.executor = executor;
    }

    public <T> void submit(String kind, Supplier<T> computation, BiConsumer<T, Throwable> completed) {
        if (closed) {
            completed.accept(null, new RejectedExecutionException("Cartography editor jobs are closed"));
            return;
        }

        long generation = generations.merge(kind, 1L, Long::sum);
        cancelRunning(kind);
        try {
            var future = executor.submit(() -> {
                T result = null;
                Throwable failure = null;
                try {
                    result = computation.get();
                } catch (Throwable caught) {
                    failure = caught;
                }

                T value = result;
                Throwable problem = failure;
                dispatch.accept(() -> {
                    if (closed) return;
                    if (!Objects.equals(generations.get(kind), generation)) return;
                    running.remove(kind);
                    completed.accept(value, problem);
                });
            });
            running.put(kind, future);
        } catch (RejectedExecutionException failure) {
            completed.accept(null, failure);
        }
    }

    public void cancel(String kind) {
        generations.merge(kind, 1L, Long::sum);
        cancelRunning(kind);
    }

    public void cancelAll() {
        for (String kind : new ArrayList<>(running.keySet())) cancel(kind);
    }

    private void cancelRunning(String kind) {
        var future = running.remove(kind);
        if (future == null) return;
        future.cancel(true);
        executor.purge();
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        cancelAll();
        executor.shutdownNow();
    }
}
