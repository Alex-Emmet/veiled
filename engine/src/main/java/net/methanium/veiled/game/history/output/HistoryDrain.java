package net.methanium.veiled.game.history.output;

import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

public record HistoryDrain(CompletableFuture<Void> outputCompletion, CompletableFuture<Void> workerFinished,
        CompletableFuture<Void> resourcesReleased, Supplier<Throwable> resourceFailure) {
    public HistoryDrain(CompletableFuture<Void> outputCompletion, CompletableFuture<Void> workerFinished,
            CompletableFuture<Void> resourcesReleased) {
        this(outputCompletion, workerFinished, resourcesReleased, () -> null);
    }

    public HistoryDrain(CompletableFuture<Void> outputCompletion, CompletableFuture<Void> workerFinished) {
        this(outputCompletion, workerFinished, workerFinished);
    }
}
