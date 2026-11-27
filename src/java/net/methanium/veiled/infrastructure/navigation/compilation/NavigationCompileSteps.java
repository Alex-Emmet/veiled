package net.methanium.veiled.infrastructure.navigation.compilation;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayDeque;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import net.methanium.veiled.infrastructure.lifecycle.RetainedDisposal;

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
    private final java.util.function.Consumer<AutoCloseable> cleanupAdmission;
    private boolean failing;

    NavigationCompileSteps(Executor cpu, Executor io, Runnable checkpoint) {
        this(cpu, io, checkpoint, null);
    }

    NavigationCompileSteps(Executor cpu, Executor io, Runnable checkpoint,
            java.util.function.Consumer<AutoCloseable> cleanupAdmission) {
        this.cleanupAdmission = cleanupAdmission;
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
        if (!owned.contains(resource)) throw new IllegalStateException("Navigation stage does not own this resource");
        try {
            resource.close();
            transfer(resource);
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
            while (!queued.isEmpty() && !failing && !finished.isDone()) {
                checkpoint.run();
                queued.removeFirst().run();
            }
        } catch (Throwable failure) {
            fail(failure instanceof UncheckedIOException unchecked ? unchecked.getCause() : failure);
        } finally {
            inline.remove();
        }
    }

    private synchronized void fail(Throwable failure) {
        if (failing || finished.isDone()) return;
        failing = true;
        var disposal = new RetainedDisposal(owned);
        owned.clear();
        try {
            io.execute(() -> {
                try {
                    disposal.close();
                } catch (IOException cleanup) {
                    if (cleanup != failure) failure.addSuppressed(cleanup);
                    disposal.retainAfterFailure(failure, cleanupAdmission);
                }
                finished.completeExceptionally(failure);
            });
        } catch (RuntimeException rejected) {
            if (rejected != failure) failure.addSuppressed(rejected);
            disposal.retainAfterFailure(failure, cleanupAdmission);
            finished.completeExceptionally(failure);
        }
    }
}
