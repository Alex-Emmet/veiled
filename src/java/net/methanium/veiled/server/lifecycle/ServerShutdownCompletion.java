package net.methanium.veiled.server.lifecycle;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;

public final class ServerShutdownCompletion {
    private final CompletableFuture<Void> settled;

    public ServerShutdownCompletion(CompletableFuture<Void> settled) {
        this.settled = Objects.requireNonNull(settled);
    }

    public CompletableFuture<Void> settled() { return settled.copy(); }

    public boolean isSettled() {
        return settled.isDone() && !settled.isCompletedExceptionally();
    }
}
