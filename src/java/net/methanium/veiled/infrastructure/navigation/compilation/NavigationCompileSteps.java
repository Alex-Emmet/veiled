package net.methanium.veiled.infrastructure.navigation.compilation;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayDeque;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;

final class NavigationCompileSteps<T> {
    @FunctionalInterface
    interface Step {
        void run() throws IOException;
    }

    @FunctionalInterface
    interface Result<V> {
        void accept(V value) throws IOException;
    }

    private final Executor cpu;
    private final Executor io;
    private final Runnable checkpoint;
    private final ArrayDeque<AutoCloseable> owned = new ArrayDeque<>();
    private final ThreadLocal<ArrayDeque<Step>> inline = new ThreadLocal<>();
    private final CompletableFuture<T> finished = new CompletableFuture<>();

    NavigationCompileSteps(Executor cpu, Executor io, Runnable checkpoint) {
        this.cpu = cpu;
        this.io = io;
        this.checkpoint = checkpoint;
    }

    void io(Step step) { submit(io, step); }
    void cpu(Step step) { submit(cpu, step); }

    <V extends AutoCloseable> V own(V resource) {
        owned.addFirst(resource);
        return resource;
    }

    void close(AutoCloseable resource) throws IOException {
        transfer(resource);
        try {
            resource.close();
        } catch (IOException | RuntimeException failure) {
            throw failure;
        } catch (Exception failure) {
            throw new IOException("Could not close navigation stage resource", failure);
        }
    }

    void transfer(AutoCloseable resource) {
        if (!owned.remove(resource)) throw new IllegalStateException("Navigation stage does not own this resource");
    }

    void complete(T result) {
        if (!owned.isEmpty()) throw new IllegalStateException("Navigation stage still owns resources");
        finished.complete(result);
    }

    CompletableFuture<T> result() { return finished.copy(); }

    T synchronousResult() throws IOException {
        try {
            return finished.join();
        } catch (CompletionException failure) {
            switch (failure.getCause()) {
                case IOException ioFailure -> throw ioFailure;
                case RuntimeException runtime -> throw runtime;
                case Error error -> throw error;
                default -> throw failure;
            }
        }
    }

    private void submit(Executor executor, Step step) {
        try {
            executor.execute(() -> run(step));
        } catch (RuntimeException failure) {
            fail(failure);
        }
    }

    private void run(Step step) {
        var queued = inline.get();
        if (queued != null) {
            queued.addLast(step);
            return;
        }

        // Direct executors use the same transitions without growing the call stack.
        queued = new ArrayDeque<>();
        inline.set(queued);
        queued.addLast(step);
        try {
            while (!queued.isEmpty() && !finished.isDone()) {
                checkpoint.run();
                queued.removeFirst().run();
            }
        } catch (Throwable failure) {
            fail(failure instanceof UncheckedIOException unchecked ? unchecked.getCause() : failure);
        } finally {
            inline.remove();
        }
    }

    private void fail(Throwable failure) {
        while (!owned.isEmpty()) ResourceCleanup.closeAfterFailure(owned.removeFirst(), failure);
        finished.completeExceptionally(failure);
    }
}
