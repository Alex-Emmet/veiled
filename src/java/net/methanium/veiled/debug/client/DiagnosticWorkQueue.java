package net.methanium.veiled.debug.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * A bounded, single-worker diagnostic queue. Control work replaces pending work,
 * never interrupts an operation already claimed by the worker, and never runs on
 * a submitting thread. Discarded futures are completed outside the queue lock.
 */
public final class DiagnosticWorkQueue {
    public static final String REJECTED = "Diagnostics queue is full or stopping; operation was not run.";
    public static final String DISCARDED = "Diagnostics operation discarded because a newer control or shutdown superseded it.";
    public static final String FAILED = "Diagnostics operation failed; no upload is guaranteed.";

    private final Object submissionLock = new Object();
    private final Runnable onDropped;
    private final ThreadPoolExecutor executor;
    private final int capacity;
    private boolean stopping;
    private boolean terminalSubmitted;

    public DiagnosticWorkQueue(int capacity, Runnable onDropped) {
        if (capacity <= 0 || capacity > Integer.MAX_VALUE - 2) throw new IllegalArgumentException("Invalid queue capacity");
        this.onDropped = Objects.requireNonNull(onDropped);
        this.capacity = capacity;
        executor = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(capacity + 2), operation -> {
                Thread thread = new Thread(operation, "Veiled-Client-Diagnostics");
                thread.setDaemon(true);
                return thread;
            }, new ThreadPoolExecutor.AbortPolicy());
    }

    public CompletableFuture<String> submit(Callable<String> operation) {
        Work work = new Work(operation);
        boolean accepted;
        synchronized (submissionLock) {
            accepted = !stopping && executor.getQueue().size() < capacity && execute(work);
        }
        if (!accepted) reject(work);
        return work.result;
    }

    /** Reserve a final crash record independently of ordinary evidence and shutdown cleanup. */
    public CompletableFuture<String> terminal(Callable<String> operation) {
        Work work = new Work(operation);
        boolean accepted;
        synchronized (submissionLock) {
            accepted = !stopping && !terminalSubmitted && execute(work);
            if (accepted) terminalSubmitted = true;
        }
        if (!accepted) reject(work);
        return work.result;
    }

    /**
     * Atomically supersede all work still in the queue and enqueue this control.
     * Each control must carry the complete current cleanup intent, because a
     * later control can supersede it before the worker claims it.
     */
    public CompletableFuture<String> control(Callable<String> operation) {
        return replacePending(operation, false);
    }

    /** Close admission and run final cleanup after every accepted operation. */
    public CompletableFuture<String> shutdown(Callable<String> operation) {
        Work work = new Work(operation);
        boolean accepted;
        synchronized (submissionLock) {
            accepted = !stopping;
            if (accepted) {
                stopping = true;
                // Ordinary submissions cannot consume this reserved queue slot.
                accepted = execute(work);
                executor.shutdown();
            }
        }
        if (!accepted) reject(work);
        return work.result;
    }

    private CompletableFuture<String> replacePending(Callable<String> operation, boolean shutdown) {
        Work work = new Work(operation);
        List<Runnable> discarded = new ArrayList<>();
        boolean accepted;
        synchronized (submissionLock) {
            if (stopping) {
                accepted = false;
            } else {
                if (shutdown) stopping = true;
                executor.getQueue().drainTo(discarded);
                // Enqueue before completing discarded futures: their callbacks
                // may submit more work or request another control operation.
                accepted = execute(work);
                if (shutdown) executor.shutdown();
            }
        }
        completeDiscarded(discarded);
        if (!accepted) reject(work);
        return work.result;
    }

    /** Called only while holding submissionLock. */
    private boolean execute(Work work) {
        try {
            executor.execute(work);
            return true;
        } catch (RejectedExecutionException rejected) {
            return false;
        }
    }

    private void completeDiscarded(List<Runnable> discarded) {
        // Complete every removed future before invoking optional accounting.
        // Accounting failures must not strand another discarded operation.
        for (Runnable operation : discarded) ((Work) operation).result.complete(DISCARDED);
        for (int i = 0; i < discarded.size(); i++) dropped();
    }

    private void reject(Work work) {
        work.result.complete(REJECTED);
        dropped();
    }

    @SuppressWarnings("removal")
    private void dropped() {
        try {
            onDropped.run();
        } catch (VirtualMachineError | ThreadDeath fatal) {
            throw fatal;
        } catch (Throwable ignored) {
            // The optional counter cannot mask a completed operation result.
        }
    }

    private final class Work implements Runnable {
        private final Callable<String> operation;
        private final CompletableFuture<String> result = new CompletableFuture<>();

        private Work(Callable<String> operation) {
            this.operation = Objects.requireNonNull(operation);
        }

        @Override public void run() {
            try {
                result.complete(operation.call());
            } catch (Exception | LinkageError failure) {
                result.complete(FAILED);
                dropped();
            } catch (Error fatal) {
                // Preserve JVM-fatal errors and other unhandled Errors while
                // still terminating the future observed by the caller.
                result.completeExceptionally(fatal);
                try { onDropped.run(); }
                catch (Throwable ignored) { /* Preserve the original fatal error. */ }
                throw fatal;
            }
        }
    }
}
