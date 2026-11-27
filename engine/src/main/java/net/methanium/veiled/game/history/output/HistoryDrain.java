package net.methanium.veiled.game.history.output;

import java.util.concurrent.CompletableFuture;

public record HistoryDrain(CompletableFuture<Void> outputCompletion, CompletableFuture<Void> workerFinished,
        CompletableFuture<Void> resourcesReleased) {
    public HistoryDrain(CompletableFuture<Void> outputCompletion, CompletableFuture<Void> workerFinished) {
        this(outputCompletion, workerFinished, workerFinished);
    }
}
