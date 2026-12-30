package net.methanium.veiled.infrastructure.world.worker;

import java.util.ArrayDeque;
import java.util.Objects;
import java.util.concurrent.*;

public final class VeiledWorkerScheduler {
    public enum WorkerDomain { WORLD_IO, ARTIFACT_IO, GEOMETRY_COMPILATION, ACOUSTIC_RUNTIME }
    private VeiledWorkerScheduler() {}

    public static final class PartitionWindow {
        private final Executor cpu;
        private final Executor io;
        private final int slots;
        private final int queueCapacity;
        private final ArrayDeque<CompletableFuture<Reservation>> waiting = new ArrayDeque<>();
        private boolean reserved;

        public PartitionWindow(Executor cpu, Executor io, int slots, int queueCapacity) {
            if (slots < 1 || queueCapacity < 1) throw new IllegalArgumentException("Invalid partition allowance");
            this.cpu = Objects.requireNonNull(cpu);
            this.io = Objects.requireNonNull(io);
            this.slots = slots;
            this.queueCapacity = queueCapacity;
        }

        public Executor cpu() { return cpu; }
        public Executor io() { return io; }
        public int slots() { return slots; }

        public synchronized CompletableFuture<Reservation> reserve() {
            if (!reserved) {
                reserved = true;
                return CompletableFuture.completedFuture(new Reservation());
            }
            if (waiting.size() == queueCapacity)
                return CompletableFuture.failedFuture(new RejectedExecutionException("Partition admission queue is full"));
            var next = new CompletableFuture<Reservation>();
            waiting.addLast(next);
            return next.copy();
        }

        public final class Reservation implements AutoCloseable {
            private boolean released;

            private Reservation() {}

            public int slots() { return slots; }

            @Override
            public void close() {
                CompletableFuture<Reservation> next;
                synchronized (PartitionWindow.this) {
                    if (released) return;
                    released = true;
                    next = waiting.pollFirst();
                    if (next == null) reserved = false;
                }
                if (next != null) next.complete(new Reservation());
            }
        }
    }

    public static final class CaptureCredits {
        private final Semaphore batches;
        private final long bytesPerBatch;

        public CaptureCredits(int batches, long bytesPerBatch) {
            if (batches < 1 || bytesPerBatch < 1) throw new IllegalArgumentException("Invalid capture allowance");
            this.batches = new Semaphore(batches);
            this.bytesPerBatch = bytesPerBatch;
        }

        public Reservation tryReserve() {
            return batches.tryAcquire() ? new Reservation() : null;
        }

        public long bytesPerBatch() { return bytesPerBatch; }

        public final class Reservation implements AutoCloseable {
            private final java.util.concurrent.atomic.AtomicBoolean released = new java.util.concurrent.atomic.AtomicBoolean();

            @Override
            public void close() {
                if (released.compareAndSet(false, true)) batches.release();
            }
        }
    }

    public static ThreadPoolExecutor boundedPool(WorkerDomain domain, int workers, int capacity) {
        if (workers < 1 || (domain != WorkerDomain.GEOMETRY_COMPILATION && workers > 32) || capacity < 1 || capacity > 4096)
            throw new IllegalArgumentException("Invalid worker limits");
        var sequence = new java.util.concurrent.atomic.AtomicInteger();
        return new ThreadPoolExecutor(workers, workers, 0L, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(capacity), task -> {
            Thread thread = new Thread(task, "Veiled-" + domain + "-" + sequence.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        }, new ThreadPoolExecutor.AbortPolicy());
    }
}
