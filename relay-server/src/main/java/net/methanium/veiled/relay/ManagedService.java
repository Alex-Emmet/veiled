package net.methanium.veiled.relay;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

interface ManagedService extends AutoCloseable {
    CompletionStage<Void> termination();
    boolean ready();
    @Override void close();

    default CompletableFuture<Void> requestStop() {
        var stopped = new CompletableFuture<Void>();
        Thread.ofPlatform().daemon().name("relay-local-service-stop").start(() -> {
            try {
                close();
                awaitLocalStop();
                stopped.complete(null);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                stopped.completeExceptionally(interrupted);
            } catch (RuntimeException | LinkageError failure) {
                stopped.completeExceptionally(failure);
            }
        });
        return stopped;
    }

    default void awaitLocalStop() throws InterruptedException { }

    static void awaitTermination(ExecutorService worker) throws InterruptedException {
        while (!worker.awaitTermination(1, TimeUnit.SECONDS)) {
            // The process close owner bounds its wait independently of worker termination.
        }
    }
}
