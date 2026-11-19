package net.methanium.veiled.infrastructure.world.worker;

import java.util.concurrent.*;

public final class VeiledWorkerScheduler {
    public enum WorkerDomain { WORLD_IO, ARTIFACT_IO, GEOMETRY_COMPILATION, ACOUSTIC_RUNTIME }
    private VeiledWorkerScheduler() {}
    public static ThreadPoolExecutor boundedPool(WorkerDomain domain, int workers, int capacity) {
        if (workers < 1 || workers > 32 || capacity < 1 || capacity > 4096) throw new IllegalArgumentException("Invalid worker limits");
        var sequence = new java.util.concurrent.atomic.AtomicInteger();
        return new ThreadPoolExecutor(workers, workers, 0L, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(capacity), task -> {
            Thread thread = new Thread(task, "Veiled-" + domain + "-" + sequence.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        }, new ThreadPoolExecutor.AbortPolicy());
    }
}
